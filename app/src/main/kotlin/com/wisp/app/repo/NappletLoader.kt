package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.nostr.SafeHttp
import com.wisp.app.nostr.toHex
import java.security.MessageDigest
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

const val KIND_NAPPLET_NAMED_MANIFEST = 35129
const val KIND_NAPP_MULTI_FILE_MANIFEST = 35130
private const val DEFAULT_NAPPLET_RELAY = "wss://relay.firewisp.de"
private const val DEFAULT_NAPPLET_BLOSSOM = "https://firewisp.blossom.rtard.de"
private const val MAX_NAPPLET_BUNDLE_BYTES = 10 * 1024 * 1024 // 10 MiB per-file hard cap
private const val MAX_NAPP_TOTAL_BYTES = 25 * 1024 * 1024 // 25 MiB multi-file bundle cap
private const val MAX_NAPP_FILES = 256
private const val NAPPLET_USER_AGENT = "FireWisp/1.3"

data class NappAssetEntry(
    val path: String,
    val sha256Hex: String,
    val mimeType: String
)

data class NappletManifest(
    val dTag: String,
    val authorPubkey: String,
    val title: String,
    val sha256Hex: String,
    val blossomServers: List<String>,
    val kind: Int = KIND_NAPPLET_NAMED_MANIFEST,
    val assets: Map<String, NappAssetEntry> = emptyMap()
)

data class LoadedNapplet(
    val dTag: String,
    val title: String,
    val sha256Hex: String,
    val html: String,
    val fromOfflineCache: Boolean,
    val assetFiles: Map<String, Pair<File, String>> = emptyMap()
)

enum class NappletPromptPolicy {
    /** Full-screen player: explicit confirmation dialogs allowed for signing/publish. */
    FULLSCREEN,
    /** Inline feed "Run Here" policy: all interactive capability prompts auto-denied. */
    INLINE_SUPPRESSED
}

/**
 * Per-account + per-napplet native key-value store (isolates saves between games and accounts).
 */
class NappletStorageStore(
    private val prefs: SharedPreferences
) {
    fun get(key: String): String? = prefs.getString(key, null)

    fun set(key: String, value: String) {
        if (key.length > 256 || value.length > 512 * 1024) return
        prefs.edit().putString(key, value).apply()
    }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun keys(): List<String> = prefs.all.keys.sorted()

    fun allEntriesJson(): String {
        val obj = JSONObject()
        prefs.all.forEach { (k, v) ->
            if (v is String) obj.put(k, v)
        }
        return obj.toString()
    }

    companion object {
        private const val INDEX_PREFS = "wisp_napplet_storage_index"

        private fun sanitize(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9_-]"), "_").take(48).ifEmpty { "default" }

        fun open(context: Context, accountPubkeyHex: String?, dTag: String): NappletStorageStore {
            val acctKey = accountPubkeyHex?.take(16)?.lowercase() ?: "guest"
            val name = "wisp_napplet_${sanitize(acctKey)}_${sanitize(dTag)}"
            val index = context.getSharedPreferences(INDEX_PREFS, Context.MODE_PRIVATE)
            val existing = index.getStringSet(acctKey, emptySet()) ?: emptySet()
            if (name !in existing) {
                index.edit().putStringSet(acctKey, existing + name).apply()
            }
            return NappletStorageStore(context.getSharedPreferences(name, Context.MODE_PRIVATE))
        }

        fun clearForAccount(context: Context, accountPubkeyHex: String?) {
            val acctKey = accountPubkeyHex?.take(16)?.lowercase() ?: "guest"
            val index = context.getSharedPreferences(INDEX_PREFS, Context.MODE_PRIVATE)
            val names = index.getStringSet(acctKey, emptySet()).orEmpty()
            names.forEach { name ->
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply()
            }
            index.edit().remove(acctKey).apply()
        }
    }
}

/**
 * Native Android NIP-5D loader:
 * 1. Decodes `naddr` (kind 35129) and fetches the signed manifest via RelayPool (Tor-aware).
 * 2. Serves locally cached verified bundles immediately offline when SHA-256 matches `x`.
 * 3. Downloads missing bundles via Tor-aware OkHttp with explicit FireWisp User-Agent,
 *    verifies SHA-256(bytes) == `x` fail-closed, and caches locally.
 */
object NappletLoader {
    private val sha256HexRegex = Regex("^[0-9a-f]{64}$")

    internal fun isSupportedManifestKind(kind: Int): Boolean =
        kind == KIND_NAPPLET_NAMED_MANIFEST || kind == KIND_NAPP_MULTI_FILE_MANIFEST

    internal fun normalizeNappPath(raw: String): String? {
        val cleaned = raw.trim().replace('\\', '/').removePrefix("./").removePrefix("/")
        if (cleaned.isEmpty() || cleaned.length > 256) return null
        val segments = cleaned.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return cleaned
    }

    internal fun inferMimeType(path: String, explicitMime: String? = null): String {
        val trimmed = explicitMime?.trim()?.lowercase()?.takeIf { it.contains('/') }
        if (trimmed != null) return trimmed
        return when (path.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "json", "webmanifest" -> "application/json"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "mp4" -> "video/mp4"
            "wasm" -> "application/wasm"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    internal fun isValidManifestEvent(
        event: NostrEvent,
        expectedAuthorHex: String,
        expectedDTag: String,
        expectedKind: Int = KIND_NAPPLET_NAMED_MANIFEST,
        verifySig: (NostrEvent) -> Boolean = { it.verifySignature() }
    ): Boolean {
        if (!isSupportedManifestKind(event.kind) || event.kind != expectedKind) return false
        if (!event.pubkey.equals(expectedAuthorHex, ignoreCase = true)) return false
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)?.trim().orEmpty()
        if (dTag != expectedDTag) return false
        return verifySig(event)
    }

    internal fun parseManifest(event: NostrEvent): NappletManifest? {
        if (!isSupportedManifestKind(event.kind)) return null
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)?.trim().orEmpty()
        if (dTag.isEmpty()) return null
        val title = event.tags.firstOrNull { it.size >= 2 && it[0] == "title" }?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: dTag
        val servers = event.tags
            .filter { it.size >= 2 && it[0] == "server" }
            .mapNotNull { SafeHttp.validateHttpsUrl(it[1].trim())?.trimEnd('/') }
            .ifEmpty { listOf(DEFAULT_NAPPLET_BLOSSOM) }
            .distinct()

        if (event.kind == KIND_NAPP_MULTI_FILE_MANIFEST) {
            val assets = LinkedHashMap<String, NappAssetEntry>()
            for (tag in event.tags) {
                if (tag.size >= 3 && tag[0] == "path") {
                    val relPath = normalizeNappPath(tag[1]) ?: continue
                    val sha = tag[2].trim().lowercase()
                    if (!sha256HexRegex.matches(sha)) continue
                    val mime = inferMimeType(relPath, tag.getOrNull(3))
                    assets[relPath] = NappAssetEntry(relPath, sha, mime)
                    if (assets.size > MAX_NAPP_FILES) return null
                }
            }
            val indexEntry = assets["index.html"] ?: return null
            return NappletManifest(
                dTag = dTag,
                authorPubkey = event.pubkey.lowercase(),
                title = title,
                sha256Hex = indexEntry.sha256Hex,
                blossomServers = servers,
                kind = KIND_NAPP_MULTI_FILE_MANIFEST,
                assets = assets
            )
        }

        val xHex = event.tags.firstOrNull { it.size >= 2 && it[0] == "x" }?.get(1)?.trim()?.lowercase().orEmpty()
        if (!sha256HexRegex.matches(xHex)) return null
        return NappletManifest(
            dTag = dTag,
            authorPubkey = event.pubkey.lowercase(),
            title = title,
            sha256Hex = xHex,
            blossomServers = servers,
            kind = KIND_NAPPLET_NAMED_MANIFEST
        )
    }

    internal fun verifyBundleBytes(bytes: ByteArray, expectedSha256Hex: String): Boolean {
        val expected = expectedSha256Hex.trim().lowercase()
        if (!sha256HexRegex.matches(expected)) return false
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHex() == expected
    }

    private fun cacheDir(context: Context): File = File(context.cacheDir, "napplets").apply { mkdirs() }

    internal fun manifestCacheFileName(authorPubkey: String, dTag: String): String {
        val safeAuthor = authorPubkey.lowercase().replace(Regex("[^a-f0-9]"), "").take(16).ifEmpty { "unknown" }
        val safeDTag = dTag.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifEmpty { "default" }
        return "manifest_${safeAuthor}_${safeDTag}.json"
    }

    private fun manifestCacheFile(context: Context, authorPubkey: String, dTag: String): File =
        File(cacheDir(context), manifestCacheFileName(authorPubkey, dTag))

    private fun bundleCacheFile(context: Context, sha256Hex: String): File =
        File(cacheDir(context), "$sha256Hex.html")

    private fun blobCacheFile(context: Context, sha256Hex: String): File =
        File(cacheDir(context), "$sha256Hex.blob")

    private fun saveCachedManifest(context: Context, manifest: NappletManifest) {
        runCatching {
            val obj = JSONObject().apply {
                put("kind", manifest.kind)
                put("dTag", manifest.dTag)
                put("authorPubkey", manifest.authorPubkey)
                put("title", manifest.title)
                put("sha256Hex", manifest.sha256Hex)
                put("servers", JSONArray(manifest.blossomServers))
                if (manifest.assets.isNotEmpty()) {
                    val arr = JSONArray()
                    manifest.assets.values.forEach { a ->
                        arr.put(JSONObject().apply {
                            put("path", a.path)
                            put("sha256Hex", a.sha256Hex)
                            put("mimeType", a.mimeType)
                        })
                    }
                    put("assets", arr)
                }
            }
            manifestCacheFile(context, manifest.authorPubkey, manifest.dTag).writeText(obj.toString())
        }
    }

    private fun readCachedManifest(context: Context, authorPubkey: String, dTag: String): NappletManifest? = runCatching {
        val f = manifestCacheFile(context, authorPubkey, dTag)
        if (!f.isFile) return null
        val obj = JSONObject(f.readText())
        val kind = obj.optInt("kind", KIND_NAPPLET_NAMED_MANIFEST)
        if (!isSupportedManifestKind(kind)) return null
        val sha = obj.getString("sha256Hex").lowercase()
        if (!sha256HexRegex.matches(sha)) return null
        val cachedAuthor = obj.optString("authorPubkey").lowercase()
        if (!cachedAuthor.equals(authorPubkey, ignoreCase = true)) return null
        val arr = obj.optJSONArray("servers")
        val servers = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    SafeHttp.validateHttpsUrl(arr.optString(i))?.trimEnd('/')?.let { add(it) }
                }
            }
        }.ifEmpty { listOf(DEFAULT_NAPPLET_BLOSSOM) }
        val assetsMap = LinkedHashMap<String, NappAssetEntry>()
        val assetsArr = obj.optJSONArray("assets")
        if (assetsArr != null) {
            for (i in 0 until assetsArr.length()) {
                val item = assetsArr.optJSONObject(i) ?: continue
                val p = normalizeNappPath(item.optString("path")) ?: continue
                val s = item.optString("sha256Hex").lowercase()
                if (!sha256HexRegex.matches(s)) continue
                val m = inferMimeType(p, item.optString("mimeType"))
                assetsMap[p] = NappAssetEntry(p, s, m)
            }
        }
        if (kind == KIND_NAPP_MULTI_FILE_MANIFEST && "index.html" !in assetsMap) return null
        NappletManifest(
            dTag = obj.getString("dTag"),
            authorPubkey = cachedAuthor,
            title = obj.optString("title", dTag),
            sha256Hex = sha,
            blossomServers = servers,
            kind = kind,
            assets = assetsMap
        )
    }.getOrNull()

    private fun downloadVerifiedBlob(
        context: Context,
        guardedClient: OkHttpClient,
        servers: List<String>,
        expectedSha256Hex: String,
        targetFile: File
    ): Pair<File, Boolean> {
        if (targetFile.isFile) {
            val cachedBytes = targetFile.readBytes()
            if (verifyBundleBytes(cachedBytes, expectedSha256Hex)) {
                return targetFile to true
            } else {
                targetFile.delete()
            }
        }
        var lastErr: Throwable? = null
        for (server in servers) {
            val bundleUrl = "$server/$expectedSha256Hex"
            val safeUrl = SafeHttp.validateHttpsUrl(bundleUrl) ?: continue
            try {
                val resp = SafeHttp.executeGuardedGet(
                    baseClient = guardedClient,
                    rawUrl = safeUrl,
                    headers = mapOf(
                        "User-Agent" to NAPPLET_USER_AGENT,
                        "Accept" to "*/*"
                    )
                ) ?: throw IllegalStateException("Blocked or invalid Blossom URL/redirect")
                resp.use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Blossom HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty napplet asset")
                    val bytes = body.byteStream().use { input ->
                        com.wisp.app.ui.util.MediaUploadHelper.readStreamCapped(input, MAX_NAPPLET_BUNDLE_BYTES)
                    }
                    if (!verifyBundleBytes(bytes, expectedSha256Hex)) {
                        throw SecurityException("SHA-256 verification failed for asset $expectedSha256Hex")
                    }
                    val tmp = File(cacheDir(context), "${expectedSha256Hex}.${System.nanoTime()}.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(targetFile)) {
                        targetFile.writeBytes(bytes)
                        tmp.delete()
                    }
                    return targetFile to false
                }
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        throw (lastErr ?: IllegalStateException("Failed to fetch verified asset $expectedSha256Hex from Blossom"))
    }

    suspend fun loadByNaddr(
        context: Context,
        naddr: String,
        fallbackTitle: String,
        relayPool: RelayPool,
        httpClient: OkHttpClient = HttpClientFactory.getDownloadClient()
    ): Result<LoadedNapplet> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = Nip19.decodeNostrUri("nostr:$naddr") as? NostrUriData.AddressRef
                ?: throw IllegalArgumentException("Invalid napplet address")
            val expectedKind = decoded.kind
                ?: throw IllegalArgumentException("Missing napplet manifest kind")
            if (!isSupportedManifestKind(expectedKind) || decoded.author.isNullOrBlank() || decoded.dTag.isBlank()) {
                throw IllegalArgumentException("Unsupported napplet manifest kind ($expectedKind)")
            }
            val expectedAuthor = decoded.author.lowercase()

            // 1. Fetch latest manifest from relays (falls back to offline cached manifest)
            val relays = (
                decoded.relays.mapNotNull { RelayConfig.publicationUrl(it.trim()) } +
                    listOf(DEFAULT_NAPPLET_RELAY) +
                    relayPool.getReadRelayUrls().take(2)
                ).distinct()
            var latestEvent: NostrEvent? = null
            val filter = Filter(
                kinds = listOf(expectedKind),
                authors = listOf(expectedAuthor),
                dTags = listOf(decoded.dTag),
                limit = 1
            )
            runCatching {
                relayPool.queryRelays(
                    urls = relays,
                    subId = "napplet-${decoded.dTag.take(12)}",
                    filters = listOf(filter),
                    timeoutMs = if (HttpClientFactory.isTorActive()) 9_000L else 4_500L
                ) { re ->
                    if (isValidManifestEvent(re.event, expectedAuthor, decoded.dTag, expectedKind)) {
                        val prev = latestEvent
                        if (prev == null || re.event.created_at > prev.created_at) {
                            latestEvent = re.event
                        }
                    }
                }
            }

            val manifest = (latestEvent ?: fetchManifestDirect(relays, expectedAuthor, decoded.dTag, expectedKind))
                ?.let { parseManifest(it) }
                ?.also { saveCachedManifest(context, it) }
                ?: readCachedManifest(context, expectedAuthor, decoded.dTag)
                ?: throw IllegalStateException("Could not load napplet manifest from relays (check connection)")

            val guardedClient = if (HttpClientFactory.isTorActive()) {
                httpClient
            } else {
                httpClient.newBuilder().dns(SafeHttp.ssrfGuardingDns()).build()
            }

            // 2. Multi-file kind 35130 NAPP bundle: verify & cache every declared path asset
            if (manifest.kind == KIND_NAPP_MULTI_FILE_MANIFEST && manifest.assets.isNotEmpty()) {
                val semaphore = Semaphore(6)
                val totalBytes = java.util.concurrent.atomic.AtomicLong(0L)
                var allOffline = true
                val resolvedAssets = coroutineScope {
                    manifest.assets.values.map { entry ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                val target = blobCacheFile(context, entry.sha256Hex)
                                val (file, fromCache) = downloadVerifiedBlob(
                                    context = context,
                                    guardedClient = guardedClient,
                                    servers = manifest.blossomServers,
                                    expectedSha256Hex = entry.sha256Hex,
                                    targetFile = target
                                )
                                val sum = totalBytes.addAndGet(file.length())
                                if (sum > MAX_NAPP_TOTAL_BYTES) {
                                    throw SecurityException("NAPP bundle exceeds 25 MiB total cap")
                                }
                                Triple(entry.path, file to entry.mimeType, fromCache)
                            }
                        }
                    }.awaitAll()
                }
                val assetMap = LinkedHashMap<String, Pair<File, String>>(resolvedAssets.size)
                for ((path, pair, fromCache) in resolvedAssets) {
                    if (!fromCache) allOffline = false
                    assetMap[path] = pair
                }
                val indexFile = assetMap["index.html"]?.first
                    ?: throw IllegalStateException("Multi-file NAPP missing index.html")
                return@runCatching LoadedNapplet(
                    dTag = manifest.dTag,
                    title = fallbackTitle.ifBlank { manifest.title },
                    sha256Hex = manifest.sha256Hex,
                    html = indexFile.readBytes().toString(Charsets.UTF_8),
                    fromOfflineCache = allOffline,
                    assetFiles = assetMap
                )
            }

            // 3. Single-file kind 35129 Napplet: offline-first cache hit or verified Blossom download
            val (file, fromCache) = downloadVerifiedBlob(
                context = context,
                guardedClient = guardedClient,
                servers = manifest.blossomServers,
                expectedSha256Hex = manifest.sha256Hex,
                targetFile = bundleCacheFile(context, manifest.sha256Hex)
            )
            LoadedNapplet(
                dTag = manifest.dTag,
                title = fallbackTitle.ifBlank { manifest.title },
                sha256Hex = manifest.sha256Hex,
                html = file.readBytes().toString(Charsets.UTF_8),
                fromOfflineCache = fromCache
            )
        }
    }

    /**
     * Direct single-shot Tor-aware WebSocket fallback when RelayPool skips an ephemeral
     * query due to active subscription capacity limits.
     */
    private suspend fun fetchManifestDirect(
        relays: List<String>,
        authorHex: String,
        dTag: String,
        expectedKind: Int = KIND_NAPPLET_NAMED_MANIFEST
    ): NostrEvent? {
        val timeoutMs = if (HttpClientFactory.isTorActive()) 10_000L else 5_000L
        val wsClient = HttpClientFactory.getRelayClient()
        for (relayUrl in relays.take(3)) {
            val result = CompletableDeferred<NostrEvent?>()
            val subId = "nap-${dTag.take(10)}"
            val filterJson = JSONObject().apply {
                put("kinds", JSONArray().put(expectedKind))
                put("authors", JSONArray().put(authorHex))
                put("#d", JSONArray().put(dTag))
                put("limit", 1)
            }
            val reqMsg = JSONArray().put("REQ").put(subId).put(filterJson).toString()
            var best: NostrEvent? = null
            var ws: WebSocket? = null
            try {
                val request = Request.Builder().url(relayUrl).build()
                ws = wsClient.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(reqMsg)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return
                        val kindTag = arr.optString(0)
                        val msgSubId = arr.optString(1)
                        if (msgSubId != subId) return
                        if (kindTag == "EVENT" && arr.length() >= 3) {
                            val evObj = arr.optJSONObject(2) ?: return
                            val ev = runCatching { NostrEvent.fromJson(evObj.toString()) }.getOrNull() ?: return
                            if (isValidManifestEvent(ev, authorHex, dTag, expectedKind)) {
                                if (best == null || ev.created_at > best!!.created_at) {
                                    best = ev
                                }
                            }
                        } else if (kindTag == "EOSE") {
                            result.complete(best)
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        result.complete(best)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        result.complete(best)
                    }
                })
                val found = withTimeoutOrNull(timeoutMs) { result.await() } ?: best
                if (found != null) return found
            } catch (_: Throwable) {
                // try next relay
            } finally {
                runCatching { ws?.close(1000, "done") }
            }
        }
        return null
    }
}

/**
 * Pure-Kotlin NIP-5D / NAP JSON envelope dispatcher.
 * Enforces capability sandboxing, per-account storage isolation, theme/identity reads,
 * and NIP-5D PromptPolicy gating for signing & outbox publishing requests.
 */
class NappletProtocolDispatcher(
    private val storage: NappletStorageStore,
    private val isDarkTheme: () -> Boolean,
    private val pubkeyHexProvider: () -> String?,
    private val displayNameProvider: () -> String?,
    private val relayUrlsProvider: () -> List<String>,
    private val promptPolicy: NappletPromptPolicy = NappletPromptPolicy.FULLSCREEN,
    private val onSignEventRequested: ((reqId: String?, eventJson: JSONObject, publishToOutbox: Boolean) -> Unit)? = null
) {
    private fun themeObject(): JSONObject {
        val dark = isDarkTheme()
        val colors = JSONObject().apply {
            put("background", if (dark) "#0E0E11" else "#FAF6F0")
            put("surface", if (dark) "#17171C" else "#FFFFFF")
            put("primary", if (dark) "#F59E0B" else "#D97706")
            put("accent", if (dark) "#F59E0B" else "#D97706")
            put("text", if (dark) "#F5F2EB" else "#1C1917")
            put("muted", if (dark) "#A8A29E" else "#57534E")
            put("border", if (dark) "#2E2B28" else "#E7E0D6")
        }
        return JSONObject().apply {
            put("mode", if (dark) "dark" else "light")
            put("colorScheme", if (dark) "dark" else "light")
            put("colors", colors)
            put("tokens", colors)
            put("values", JSONObject())
        }
    }

    fun handleEnvelope(rawJson: String): String? {
        val msg = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val type = msg.optString("type", "")
        val id = if (msg.has("id") && !msg.isNull("id")) msg.opt("id") else null
        val payload = msg.optJSONObject("payload") ?: msg

        fun reply(replyType: String, body: JSONObject = JSONObject()): String {
            val out = JSONObject()
            out.put("type", replyType)
            if (id != null) out.put("id", id)
            out.put("payload", body)
            // Mirror common flat fields for shims reading top-level properties
            val keys = body.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!out.has(k)) out.put(k, body.get(k))
            }
            return out.toString()
        }

        return when (type) {
            "napplet.hello", "shell.ready" -> {
                val pk = pubkeyHexProvider()
                reply(
                    "shell.init",
                    JSONObject().apply {
                        put("theme", themeObject())
                        put("capabilities", JSONArray(listOf("shell", "storage", "theme", "identity", "keys", "outbox", "gamepad")))
                        put("identity", JSONObject().apply {
                            put("mode", if (pk != null) "user" else "anonymous")
                            put("pubkey", pk ?: "")
                        })
                    }
                )
            }
            "theme.get", "napplet.theme" -> {
                reply("theme.get.result", themeObject())
            }
            "storage.get" -> {
                val key = payload.optString("key", "")
                val value = if (key.isNotEmpty()) storage.get(key) else null
                reply("storage.get.result", JSONObject().apply {
                    put("key", key)
                    put("value", value ?: JSONObject.NULL)
                })
            }
            "storage.set" -> {
                val key = payload.optString("key", "")
                val value = payload.optString("value", "")
                if (key.isNotEmpty()) storage.set(key, value)
                reply("storage.set.result", JSONObject().put("ok", key.isNotEmpty()))
            }
            "storage.remove" -> {
                val key = payload.optString("key", "")
                if (key.isNotEmpty()) storage.remove(key)
                reply("storage.remove.result", JSONObject().put("ok", true))
            }
            "storage.keys" -> {
                reply("storage.keys.result", JSONObject().put("keys", JSONArray(storage.keys())))
            }
            "identity.getPublicKey" -> {
                val pk = pubkeyHexProvider()
                reply("identity.getPublicKey.result", JSONObject().put("pubkey", pk ?: JSONObject.NULL))
            }
            "identity.getProfile" -> {
                val pk = pubkeyHexProvider()
                reply("identity.getProfile.result", JSONObject().apply {
                    put("pubkey", pk ?: JSONObject.NULL)
                    put("name", displayNameProvider() ?: "")
                })
            }
            "identity.getRelays", "outbox.resolveRelays" -> {
                reply("${type}.result", JSONObject().put("relays", JSONArray(relayUrlsProvider())))
            }
            "outbox.query" -> {
                reply("outbox.query.result", JSONObject().put("events", JSONArray()))
            }
            "outbox.getEvent" -> {
                reply("outbox.getEvent.result", JSONObject().put("event", JSONObject.NULL))
            }
            "keys.signEvent", "outbox.publish" -> {
                val publishToOutbox = type == "outbox.publish"
                if (promptPolicy == NappletPromptPolicy.INLINE_SUPPRESSED || pubkeyHexProvider() == null || onSignEventRequested == null) {
                    reply(
                        "${type}.error",
                        JSONObject().put(
                            "error",
                            if (promptPolicy == NappletPromptPolicy.INLINE_SUPPRESSED) {
                                "Open full screen to sign events"
                            } else {
                                "Guest mode: sign in to publish scores"
                            }
                        )
                    )
                } else {
                    val eventObj = payload.optJSONObject("event") ?: payload
                    onSignEventRequested.invoke(id?.toString(), eventObj, publishToOutbox)
                    null // asynchronous reply once user approves or denies confirmation dialog
                }
            }
            else -> reply(
                "${type.ifEmpty { "nap" }}.error",
                JSONObject().put("error", "Capability denied or unsupported: $type")
            )
        }
    }
}
