package com.wisp.app.repo

import android.content.Context
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.TorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Privacy-preserving Bitcoin block-height clock for NIP-XX `["blockheight", "<height>"]`
 * and optional `["blockheight", "<height>", "<blockhash>"]` tagging.
 * Uses Tor-aware [HttpClientFactory.getShortTimeoutClient] with zero cookies/referrer and fails
 * open (omits the tag cleanly) when offline or during Tor bootstrap.
 */
object BlockClockRepository {
    data class BlockTip(val height: Long, val hash: String? = null)

    private const val ENDPOINT = "https://firewisp.de/api/block-height"
    private const val TIP_ENDPOINT = "https://firewisp.de/api/block-tip"
    private const val FRESH_TTL_MS = 90_000L
    private const val STALE_TTL_MS = 10 * 60_000L
    private const val FAILURE_COOLDOWN_MS = 15_000L
    private const val MIN_BLOCK_HEIGHT = 100_000L
    private const val MAX_BLOCK_HEIGHT = 99_999_999L

    private val BLOCK_HEIGHT_REGEX = Regex("^\\d{6,8}$")
    private val BLOCK_HASH_REGEX = Regex("^[0-9a-f]{64}$")
    private val json = Json { ignoreUnknownKeys = true }
    private val fetchMutex = Mutex()
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshInFlight = AtomicBoolean(false)

    @Volatile private var prefs: InterfacePreferences? = null
    @Volatile private var cachedHeight: Long? = null
    private val _blockHeightFlow = MutableStateFlow<Long?>(null)
    val blockHeightFlow: StateFlow<Long?> = _blockHeightFlow.asStateFlow()
    @Volatile private var cachedHash: String? = null
    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var lastFailureAtMs: Long = 0L
    @Volatile private var customFetcher: (suspend () -> String?)? = null

    fun refreshIfStale() {
        if (!isEnabled()) return
        val now = System.currentTimeMillis()
        val current = cachedHeight
        if (current != null && _blockHeightFlow.value == null) {
            _blockHeightFlow.value = current
        }
        if (current != null && now - cachedAtMs < FRESH_TTL_MS) return
        if (lastFailureAtMs > 0L && now - lastFailureAtMs < FAILURE_COOLDOWN_MS) return
        if (TorPreferences.isEnabled() && TorManager.state.value !is TorManager.State.On) return
        triggerBackgroundRefresh()
    }

    fun init(context: Context) {
        prefs = InterfacePreferences(context.applicationContext)
    }

    fun isEnabled(): Boolean = prefs?.isBlockHeightTagEnabled() ?: true

    fun setEnabled(enabled: Boolean) {
        prefs?.setBlockHeightTagEnabled(enabled)
        _blockHeightFlow.value = if (enabled) cachedHeight else null
    }

    fun parseBlockHeight(raw: String?): Long? {
        val trimmed = raw?.trim() ?: return null
        if (!BLOCK_HEIGHT_REGEX.matches(trimmed)) return null
        val parsed = trimmed.toLongOrNull() ?: return null
        return if (parsed in MIN_BLOCK_HEIGHT..MAX_BLOCK_HEIGHT) parsed else null
    }

    fun parseBlockHash(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        return if (BLOCK_HASH_REGEX.matches(trimmed)) trimmed else null
    }

    fun parseBlockTip(raw: String?): BlockTip? {
        val plain = parseBlockHeight(raw)
        if (plain != null) return BlockTip(plain, null)
        val trimmed = raw?.trim() ?: return null
        if (!trimmed.startsWith("{")) return null
        return try {
            val obj = json.parseToJsonElement(trimmed) as? JsonObject ?: return null
            val heightElem = obj["height"] as? JsonPrimitive ?: return null
            val heightStr = heightElem.contentOrNull ?: return null
            val height = parseBlockHeight(heightStr) ?: return null
            val hashElem = obj["hash"] as? JsonPrimitive
            val hash = if (hashElem != null && hashElem.isString) {
                parseBlockHash(hashElem.contentOrNull)
            } else {
                null
            }
            BlockTip(height, hash)
        } catch (_: Exception) {
            null
        }
    }

    fun extractEventBlockTip(tags: List<List<String>>): BlockTip? {
        for (tag in tags) {
            if (tag.size < 2) continue
            val key = tag[0].lowercase(Locale.US)
            if (key == "blockheight" || key == "block_height") {
                val parsed = parseBlockHeight(tag[1])
                if (parsed != null) {
                    val hash = tag.getOrNull(2)?.let { parseBlockHash(it) }
                    return BlockTip(parsed, hash)
                }
            }
        }
        return null
    }

    fun extractEventBlockHeight(tags: List<List<String>>): Long? =
        extractEventBlockTip(tags)?.height

    fun formatBlockHeight(height: Long): String =
        NumberFormat.getIntegerInstance(Locale.US).format(height)

    fun getCachedBlockHeight(): Long? {
        val current = cachedHeight ?: return null
        return if (System.currentTimeMillis() - cachedAtMs < STALE_TTL_MS) current else null
    }

    fun prewarmDeferred(scope: CoroutineScope, delayMs: Long = 3_500L) {
        scope.launch(Dispatchers.IO) {
            if (delayMs > 0L) delay(delayMs)
            if (!isEnabled()) return@launch
            if (TorPreferences.isEnabled() && TorManager.state.value !is TorManager.State.On) return@launch
            refreshNowInternal()
        }
    }

    private fun triggerBackgroundRefresh() {
        if (!refreshInFlight.compareAndSet(false, true)) return
        refreshScope.launch {
            try {
                refreshNowInternal()
            } finally {
                refreshInFlight.set(false)
            }
        }
    }

    suspend fun getBlockTipForTag(): BlockTip? {
        val now = System.currentTimeMillis()
        val current = cachedHeight
        val currentHash = cachedHash
        if (current != null && now - cachedAtMs < FRESH_TTL_MS) {
            return BlockTip(current, currentHash)
        }
        if (current != null && now - cachedAtMs < STALE_TTL_MS) {
            if (lastFailureAtMs == 0L || now - lastFailureAtMs >= FAILURE_COOLDOWN_MS) {
                triggerBackgroundRefresh()
            }
            return BlockTip(current, currentHash)
        }
        if (lastFailureAtMs > 0L && now - lastFailureAtMs < FAILURE_COOLDOWN_MS) {
            return null
        }

        return refreshNowInternal()
    }

    suspend fun getBlockHeightForTag(): Long? = getBlockTipForTag()?.height

    private suspend fun refreshNowInternal(): BlockTip? {
        return fetchMutex.withLock {
            val innerNow = System.currentTimeMillis()
            val innerCurrent = cachedHeight
            val innerHash = cachedHash
            if (innerCurrent != null && innerNow - cachedAtMs < FRESH_TTL_MS) {
                return@withLock BlockTip(innerCurrent, innerHash)
            }
            if (lastFailureAtMs > 0L && innerNow - lastFailureAtMs < FAILURE_COOLDOWN_MS) {
                return@withLock innerCurrent?.takeIf { innerNow - cachedAtMs < STALE_TTL_MS }
                    ?.let { BlockTip(it, innerHash) }
            }

            val parsed = try {
                val testFetcher = customFetcher
                if (testFetcher != null) {
                    parseBlockTip(testFetcher())
                } else {
                    fetchOverHttp()
                }
            } catch (_: Exception) {
                null
            }

            if (parsed != null) {
                val nextTip = when {
                    innerCurrent == null || parsed.height > innerCurrent -> {
                        cachedHeight = parsed.height
                        _blockHeightFlow.value = parsed.height
                        cachedHash = parsed.hash
                        cachedAtMs = System.currentTimeMillis()
                        parsed
                    }
                    parsed.height == innerCurrent -> {
                        val mergedHash = parsed.hash ?: innerHash
                        _blockHeightFlow.value = innerCurrent
                        cachedHash = mergedHash
                        cachedAtMs = System.currentTimeMillis()
                        BlockTip(innerCurrent, mergedHash)
                    }
                    else -> BlockTip(innerCurrent, innerHash)
                }
                lastFailureAtMs = 0L
                nextTip
            } else {
                lastFailureAtMs = System.currentTimeMillis()
                innerCurrent?.takeIf { System.currentTimeMillis() - cachedAtMs < STALE_TTL_MS }
                    ?.let { BlockTip(it, innerHash) }
            }
        }
    }

    suspend fun appendBlockHeightTagIfEnabled(
        tags: List<List<String>>,
        enabled: Boolean = isEnabled(),
        includeHash: Boolean = true
    ): List<List<String>> {
        if (!enabled) return tags
        if (tags.any {
                it.isNotEmpty() && (
                    it[0].equals("blockheight", ignoreCase = true) ||
                        it[0].equals("block_height", ignoreCase = true)
                    )
            }
        ) {
            return tags
        }
        val tip = getBlockTipForTag() ?: return tags
        val tag = if (includeHash && tip.hash != null) {
            listOf("blockheight", tip.height.toString(), tip.hash)
        } else {
            listOf("blockheight", tip.height.toString())
        }
        return tags + listOf(tag)
    }

    private suspend fun fetchUrl(url: String, accept: String): BlockTip? = withContext(Dispatchers.IO) {
        val client = HttpClientFactory.getShortTimeoutClient()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", accept)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            parseBlockTip(response.body?.string()?.take(256))
        }
    }

    private suspend fun fetchOverHttp(): BlockTip? {
        return fetchUrl(TIP_ENDPOINT, "application/json, text/plain")
            ?: fetchUrl(ENDPOINT, "text/plain")
    }

    internal fun seedStaleForTest(height: Long, ageMs: Long, hash: String? = null) {
        cachedHeight = height
        _blockHeightFlow.value = height
        cachedHash = hash
        cachedAtMs = System.currentTimeMillis() - ageMs
        lastFailureAtMs = 0L
    }

    internal fun resetForTest(fetcher: (suspend () -> String?)? = null) {
        cachedHeight = null
        _blockHeightFlow.value = null
        cachedHash = null
        cachedAtMs = 0L
        lastFailureAtMs = 0L
        customFetcher = fetcher
        prefs = null
    }
}
