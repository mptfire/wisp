package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.nostr.Blossom
import com.wisp.app.nostr.EncryptedMedia
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.SafeHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class BlossomBlobItem(
    val url: String,
    val sha256: String,
    val mimeType: String? = null,
    val size: Long = 0L,
    val uploaded: Long = 0L
)

class BlossomRepository(
    private val context: Context,
    pubkeyHex: String? = null,
    private val clientProvider: (() -> OkHttpClient)? = null
) {
    private var activePubkey = pubkeyHex
    private var prefs: SharedPreferences =
        context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val keyRepo = KeyRepository(context)

    private val _servers = MutableStateFlow(loadServers())
    val servers: StateFlow<List<String>> = _servers
    private val mediaEndpointUnsupported = ConcurrentHashMap.newKeySet<String>()

    // Strong reference to prevent GC — syncs flow when prefs change from any instance
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "blossom_servers") _servers.value = loadServers()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private val httpClient: OkHttpClient
        get() {
            clientProvider?.let { return it() }
            val (connectSec, readSec, writeSec) = uploadTimeoutsSeconds()
            return com.wisp.app.relay.HttpClientFactory.createHttpClient(
                connectTimeoutSeconds = connectSec,
                readTimeoutSeconds = readSec,
                writeTimeoutSeconds = writeSec,
                followRedirects = false
            ).newBuilder()
                .followSslRedirects(false)
                .build()
        }

    fun updateFromEvent(event: NostrEvent) {
        if (event.kind != Blossom.KIND_SERVER_LIST) return
        val urls = Blossom.parseServerList(event)
        saveBlossomServers(urls)
    }

    fun saveBlossomServers(urls: List<String>) {
        val sanitized = urls.mapNotNull { raw ->
            val trimmed = raw.trim()
            val parsed = trimmed.toHttpUrlOrNull()
            if (parsed != null && parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty()) trimmed else null
        }.distinct()
        val list = sanitized.ifEmpty { listOf(Blossom.DEFAULT_SERVER) }
        prefs.edit().putString("blossom_servers", json.encodeToString(list)).apply()
        _servers.value = list
    }

    private fun validateHttpsServer(server: String): String {
        val trimmed = server.trim().trimEnd('/')
        val normalized = if (trimmed.equals("https://nostr.build", ignoreCase = true)) {
            "https://blossom.band"
        } else {
            trimmed
        }
        val parsed = normalized.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Blossom server URL")
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw IllegalArgumentException("Blossom server must use HTTPS")
        }
        return normalized
    }

    // In-memory reset only. `prefs` is shared with KeyRepository
    // (`wisp_prefs_{pubkey}`), so `prefs.edit().clear()` would also wipe
    // `relays`, `dm_relays`, etc. `reload(newPubkey)` below
    // repoints to the new account's file.
    fun clear() {
        mediaEndpointUnsupported.clear()
        _servers.value = listOf(Blossom.DEFAULT_SERVER)
    }

    fun reload(pubkeyHex: String?) {
        clear()
        activePubkey = pubkeyHex
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        prefs = context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        _servers.value = loadServers()
    }

    fun refreshFromPrefs() {
        _servers.value = loadServers()
    }

    private fun loadServers(): List<String> = readServersFromPrefs(context, activePubkey)

    suspend fun uploadMedia(
        fileBytes: ByteArray,
        mimeType: String,
        ext: String,
        signer: NostrSigner? = null
    ): String = withContext(Dispatchers.IO) {
        val sha256Hex = Blossom.sha256Hex(fileBytes)
        suspend fun getMediaAuthHeader(server: String): String = if (signer != null) {
            Blossom.createMediaAuth(signer, sha256Hex, server)
        } else {
            val keypair = keyRepo.getKeypair() ?: throw IllegalStateException("Not logged in")
            Blossom.createMediaAuth(keypair.privkey, keypair.pubkey, sha256Hex, server)
        }
        suspend fun getUploadAuthHeader(server: String): String = if (signer != null) {
            Blossom.createUploadAuth(signer, sha256Hex, server)
        } else {
            val keypair = keyRepo.getKeypair() ?: throw IllegalStateException("Not logged in")
            Blossom.createUploadAuth(keypair.privkey, keypair.pubkey, sha256Hex, server)
        }
        val mediaType = mimeType.toMediaType()
        val body = fileBytes.toRequestBody(mediaType)

        // Configured user servers only (fail closed — never silently fall back to third-party servers).
        // nostr.build uses blossom.band for their Blossom endpoint — substitute transparently.
        val candidates = loadServers().map { url ->
            if (url.trimEnd('/').equals("https://nostr.build", ignoreCase = true)) {
                "https://blossom.band"
            } else url
        }.distinct()

        var lastException: Exception? = null
        for (server in candidates) {
            try {
                return@withContext uploadToServer(
                    server, body, ::getMediaAuthHeader, mimeType, sha256Hex, ::getUploadAuthHeader
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
            }
        }
        throw lastException ?: Exception("Upload failed: no servers configured")
    }

    /**
     * File-backed media upload that computes SHA-256 and streams the HTTP PUT body
     * in chunks without loading large videos into a heap [ByteArray].
     */
    suspend fun uploadMediaFile(
        file: File,
        mimeType: String,
        ext: String,
        signer: NostrSigner? = null
    ): String = withContext(Dispatchers.IO) {
        val sha256Hex = sha256HexFile(file)
        suspend fun getMediaAuthHeader(server: String): String = if (signer != null) {
            Blossom.createMediaAuth(signer, sha256Hex, server)
        } else {
            val keypair = keyRepo.getKeypair() ?: throw IllegalStateException("Not logged in")
            Blossom.createMediaAuth(keypair.privkey, keypair.pubkey, sha256Hex, server)
        }
        suspend fun getUploadAuthHeader(server: String): String = if (signer != null) {
            Blossom.createUploadAuth(signer, sha256Hex, server)
        } else {
            val keypair = keyRepo.getKeypair() ?: throw IllegalStateException("Not logged in")
            Blossom.createUploadAuth(keypair.privkey, keypair.pubkey, sha256Hex, server)
        }
        val body = file.asRequestBody(mimeType.toMediaType())

        val candidates = loadServers().map { url ->
            if (url.trimEnd('/').equals("https://nostr.build", ignoreCase = true)) {
                "https://blossom.band"
            } else url
        }.distinct()

        var lastException: Exception? = null
        for (server in candidates) {
            try {
                return@withContext uploadToServer(
                    server, body, ::getMediaAuthHeader, mimeType, sha256Hex, ::getUploadAuthHeader
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
            }
        }
        throw lastException ?: Exception("Upload failed: no servers configured")
    }

    /**
     * Lists uploaded blobs for [pubkeyHex] on a configured Blossom server via BUD-02 `GET /list/<pubkey>`.
     */
    suspend fun listBlobs(
        serverUrl: String,
        pubkeyHex: String,
        signer: NostrSigner? = null
    ): List<BlossomBlobItem> = withContext(Dispatchers.IO) {
        val normalizedServer = validateHttpsServer(serverUrl)
        val listUrl = "$normalizedServer/list/${pubkeyHex.lowercase()}"
        val authHeader = runCatching {
            if (signer != null) {
                Blossom.createListAuth(signer, normalizedServer)
            } else {
                keyRepo.getKeypair()?.let { kp -> Blossom.createListAuth(kp.privkey, kp.pubkey, normalizedServer) }
            }
        }.getOrNull()

        val reqBuilder = Request.Builder().url(listUrl).get()
        if (!authHeader.isNullOrBlank()) {
            reqBuilder.header("Authorization", authHeader)
        }
        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("List blobs failed: HTTP ${response.code}")
            }
            val body = SafeHttp.readUtf8Capped(response.body, SafeHttp.DEFAULT_MAX_JSON_BYTES)
                ?: return@withContext emptyList()
            parseListBlobsJson(body, normalizedServer)
        }
    }

    private fun sha256HexFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65_536)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Returns the served HTTPS URL after verifying the server's descriptor.
     * BUD-05 `/media` uses `t=media` auth; if unsupported or rejected
     * (400/401/404/405/501), falls back to BUD-02 `/upload` with its own
     * `t=upload` auth and verifies that the descriptor's `sha256` matches
     * [expectedSha256Hex] (fail-closed).
     */
    private sealed class EndpointAttempt {
        data class Success(val url: String) : EndpointAttempt()
        data class Unsupported(val statusCode: Int) : EndpointAttempt()
    }

    private suspend fun uploadToServer(
        server: String,
        body: okhttp3.RequestBody,
        getMediaAuthHeader: suspend (String) -> String,
        mimeType: String,
        expectedSha256Hex: String,
        getUploadAuthHeader: suspend (String) -> String
    ): String {
        val normalizedServer = validateHttpsServer(server)
        val serverKey = normalizedServer.lowercase()
        var mediaRejectedAuthDependent = false
        if (!mediaEndpointUnsupported.contains(serverKey)) {
            val mediaUrl = "$normalizedServer/media"
            when (
                val attempt = uploadToEndpoint(
                    url = mediaUrl,
                    body = body,
                    authHeader = getMediaAuthHeader(normalizedServer),
                    mimeType = mimeType,
                    expectedSha256Hex = null,
                    unsupportedStatusCodes = setOf(400, 401, 404, 405, 501)
                )
            ) {
                is EndpointAttempt.Success -> return attempt.url
                is EndpointAttempt.Unsupported -> {
                    // Cache permanent endpoint-unsupported responses immediately so
                    // retries after a transient /upload failure never re-prompt
                    // external signers for /media. Keep 400/401 deferred until
                    // /upload succeeds so auth failures aren't misclassified.
                    if (attempt.statusCode in setOf(404, 405, 501)) {
                        mediaEndpointUnsupported.add(serverKey)
                    } else {
                        mediaRejectedAuthDependent = true
                    }
                }
            }
        }

        val uploadUrl = "$normalizedServer/upload"
        val uploadedUrl = when (
            val attempt = uploadToEndpoint(
                url = uploadUrl,
                body = body,
                authHeader = getUploadAuthHeader(normalizedServer),
                mimeType = mimeType,
                expectedSha256Hex = expectedSha256Hex
            )
        ) {
            is EndpointAttempt.Success -> attempt.url
            is EndpointAttempt.Unsupported -> throw Exception("Upload failed: unsupported /upload endpoint")
        }
        if (mediaRejectedAuthDependent) {
            mediaEndpointUnsupported.add(serverKey)
        }
        return uploadedUrl
    }

    private fun uploadToEndpoint(
        url: String,
        body: okhttp3.RequestBody,
        authHeader: String,
        mimeType: String,
        expectedSha256Hex: String?,
        unsupportedStatusCodes: Set<Int> = emptySet()
    ): EndpointAttempt {
        val request = Request.Builder()
            .url(url)
            .put(body)
            .header("Authorization", authHeader)
            .header("Content-Type", mimeType)
            .build()

        return httpClient.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> {
                    val responseBody = SafeHttp.readUtf8Capped(response.body, SafeHttp.DEFAULT_MAX_JSON_BYTES)
                        ?: throw Exception("Empty or oversized response")
                    val root = json.parseToJsonElement(responseBody) as? kotlinx.serialization.json.JsonObject
                        ?: throw Exception("Malformed upload response")
                    val urlField = root["url"]
                        ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                        ?: throw Exception("No url in response")
                    if (!urlField.startsWith("https://", ignoreCase = true)) {
                        throw Exception("Blossom returned non-HTTPS URL")
                    }
                    if (expectedSha256Hex != null) {
                        val serverSha256 = root["sha256"]
                            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                            ?.lowercase()?.trim()
                        if (serverSha256.isNullOrBlank() || serverSha256 != expectedSha256Hex.lowercase()) {
                            throw Exception("Blossom sha256 missing or mismatch")
                        }
                    }
                    EndpointAttempt.Success(urlField)
                }
                response.code in unsupportedStatusCodes -> EndpointAttempt.Unsupported(response.code)
                else -> throw Exception(buildUploadError(response))
            }
        }
    }

    data class EncryptedUploadResult(
        val url: String,
        val keyHex: String,
        val nonceHex: String,
        val originalSha256Hex: String,
        val encryptedSha256Hex: String,
        val originalSize: Long
    )

    /**
     * Encrypt a file with AES-256-GCM and upload the encrypted blob to Blossom.
     * Always uses /upload (not /media) since media processing would corrupt the ciphertext.
     */
    suspend fun uploadEncryptedMedia(
        fileBytes: ByteArray,
        mimeType: String,
        signer: NostrSigner? = null
    ): EncryptedUploadResult = withContext(Dispatchers.IO) {
        val encrypted = EncryptedMedia.encryptFile(fileBytes)
        val sha256Hex = encrypted.encryptedSha256Hex
        val body = encrypted.encryptedBytes.toRequestBody("application/octet-stream".toMediaType())

        val candidates = loadServers().map { url ->
            if (url.trimEnd('/').equals("https://nostr.build", ignoreCase = true)) {
                "https://blossom.band"
            } else url
        }.distinct()

        val errors = mutableListOf<String>()
        var sawUnsupportedMediaType = false
        var lastException: Exception? = null
        for (server in candidates) {
            try {
                val normalizedServer = validateHttpsServer(server)
                val authHeader = if (signer != null) {
                    Blossom.createUploadAuth(signer, sha256Hex, normalizedServer)
                } else {
                    val keypair = keyRepo.getKeypair() ?: throw IllegalStateException("Not logged in")
                    Blossom.createUploadAuth(keypair.privkey, keypair.pubkey, sha256Hex, normalizedServer)
                }
                val url = uploadToServerRaw(normalizedServer, body, authHeader, sha256Hex)
                return@withContext EncryptedUploadResult(
                    url = url,
                    keyHex = encrypted.keyHex,
                    nonceHex = encrypted.nonceHex,
                    originalSha256Hex = encrypted.originalSha256Hex,
                    encryptedSha256Hex = encrypted.encryptedSha256Hex,
                    originalSize = fileBytes.size.toLong()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                val msg = e.message ?: e.javaClass.simpleName
                if (msg.contains("HTTP 415")) sawUnsupportedMediaType = true
                val host = server.toHttpUrlOrNull()?.host ?: server
                errors.add("$host: $msg")
            }
        }
        if (errors.isNotEmpty()) {
            val hint = if (sawUnsupportedMediaType) {
                " — your configured Blossom server rejects encrypted binary uploads (HTTP 415); add a server that supports encrypted blobs (e.g. https://blossom.ditto.pub) in Settings → Media Servers."
            } else ""
            throw Exception("${errors.joinToString("; ")}$hint", lastException)
        }
        throw lastException ?: Exception("Upload failed: no servers configured")
    }

    /**
     * Upload directly to /upload endpoint only (no /media fallback).
     * Used for encrypted blobs where media processing would corrupt the data.
     */
    private fun uploadToServerRaw(
        server: String,
        body: okhttp3.RequestBody,
        authHeader: String,
        expectedSha256Hex: String
    ): String {
        val url = validateHttpsServer(server) + "/upload"
        val request = Request.Builder()
            .url(url)
            .put(body)
            .header("Authorization", authHeader)
            .header("Content-Type", "application/octet-stream")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (response.isSuccessful) {
                val responseBody = SafeHttp.readUtf8Capped(response.body, SafeHttp.DEFAULT_MAX_JSON_BYTES)
                    ?: throw Exception("Empty or oversized response")
                val root = json.parseToJsonElement(responseBody) as? kotlinx.serialization.json.JsonObject
                    ?: throw Exception("Malformed upload response")
                val urlField = root["url"]
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                    ?: throw Exception("No url in response")
                if (!urlField.startsWith("https://", ignoreCase = true)) {
                    throw Exception("Blossom returned non-HTTPS URL")
                }
                val serverSha256 = root["sha256"]
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                    ?.lowercase()?.trim()
                if (serverSha256.isNullOrBlank() || serverSha256 != expectedSha256Hex.lowercase()) {
                    throw Exception("Blossom sha256 missing or mismatch")
                }
                return urlField
            }
            throw Exception(buildUploadError(response))
        }
    }

    private fun buildUploadError(response: okhttp3.Response): String {
        val xReason = response.header("X-Reason")?.trim()?.takeIf { it.isNotEmpty() }
        val bodyReason = if (xReason == null) {
            SafeHttp.readUtf8Capped(response.body, 512)?.trim()?.takeIf { it.isNotEmpty() }
        } else null
        val reason = xReason ?: bodyReason ?: response.message.trim().takeIf { it.isNotEmpty() }
        return if (reason != null) {
            "Upload failed (HTTP ${response.code}): $reason"
        } else {
            "Upload failed: HTTP ${response.code}"
        }
    }

    internal fun clearMediaEndpointCacheForInstance() {
        mediaEndpointUnsupported.clear()
    }

    companion object {
        // Kept for compatibility with existing tests; cache is now instance-scoped per account.
        internal fun clearMediaEndpointCacheForTest() = Unit

        internal fun uploadTimeoutsSeconds(
            torEnabled: Boolean = TorPreferences.isEnabled()
        ): Triple<Long, Long, Long> =
            if (torEnabled) Triple(60L, 120L, 120L) else Triple(30L, 60L, 60L)

        private fun prefsName(pubkeyHex: String?): String =
            if (pubkeyHex != null) "wisp_prefs_$pubkeyHex" else "wisp_prefs"

        private val serversJson = Json { ignoreUnknownKeys = true }
        private val hex64Regex = Regex("^[0-9a-f]{64}$", RegexOption.IGNORE_CASE)

        internal fun parseListBlobsJson(rawJson: String, serverBaseUrl: String): List<BlossomBlobItem> {
            val arr = runCatching {
                serversJson.parseToJsonElement(rawJson) as? kotlinx.serialization.json.JsonArray
            }.getOrNull() ?: return emptyList()
            val cleanBase = serverBaseUrl.trimEnd('/')
            return arr.mapNotNull { elem ->
                val obj = elem as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val sha = (obj["sha256"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                    ?.lowercase().orEmpty()
                val rawUrl = (obj["url"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                val resolvedUrl = when {
                    !rawUrl.isNullOrBlank() -> rawUrl
                    hex64Regex.matches(sha) -> "$cleanBase/$sha"
                    else -> return@mapNotNull null
                }
                val httpUrl = resolvedUrl.toHttpUrlOrNull() ?: return@mapNotNull null
                if (!httpUrl.isHttps) return@mapNotNull null
                val mime = (obj["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                val size = (obj["size"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                val uploaded = (obj["uploaded"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                BlossomBlobItem(
                    url = resolvedUrl,
                    sha256 = sha,
                    mimeType = mime,
                    size = size,
                    uploaded = uploaded
                )
            }.sortedByDescending { it.uploaded }.distinctBy { it.url }
        }

        /**
         * The account's configured Blossom servers straight from its prefs
         * file — for readers without a repository instance (the BUD-10
         * resolver), so an account switch is picked up without constructing
         * anything.
         */
        fun readServersFromPrefs(context: Context, pubkeyHex: String?): List<String> {
            val prefs = context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)
            val str = prefs.getString("blossom_servers", null) ?: return listOf(Blossom.DEFAULT_SERVER)
            return try {
                serversJson.decodeFromString<List<String>>(str).ifEmpty { listOf(Blossom.DEFAULT_SERVER) }
            } catch (_: Exception) {
                listOf(Blossom.DEFAULT_SERVER)
            }
        }
    }
}
