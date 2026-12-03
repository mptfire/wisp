package com.wisp.app.repo

import android.content.Context
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.TorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Privacy-preserving Bitcoin block-height clock for NIP-01 `["blockheight", "<height>"]` tagging.
 * Uses Tor-aware [HttpClientFactory.getShortTimeoutClient] with zero cookies/referrer and fails
 * open (omits the tag cleanly) when offline or during Tor bootstrap.
 */
object BlockClockRepository {
    private const val ENDPOINT = "https://firewisp.de/api/block-height"
    private const val FRESH_TTL_MS = 90_000L
    private const val STALE_TTL_MS = 10 * 60_000L
    private const val FAILURE_COOLDOWN_MS = 15_000L
    private const val MIN_BLOCK_HEIGHT = 100_000L
    private const val MAX_BLOCK_HEIGHT = 99_999_999L

    private val BLOCK_HEIGHT_REGEX = Regex("^\\d{6,8}$")
    private val fetchMutex = Mutex()
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshInFlight = AtomicBoolean(false)

    @Volatile private var prefs: InterfacePreferences? = null
    @Volatile private var cachedHeight: Long? = null
    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var lastFailureAtMs: Long = 0L
    @Volatile private var customFetcher: (suspend () -> String?)? = null

    fun init(context: Context) {
        prefs = InterfacePreferences(context.applicationContext)
    }

    fun isEnabled(): Boolean = prefs?.isBlockHeightTagEnabled() ?: true

    fun setEnabled(enabled: Boolean) {
        prefs?.setBlockHeightTagEnabled(enabled)
    }

    fun parseBlockHeight(raw: String?): Long? {
        val trimmed = raw?.trim() ?: return null
        if (!BLOCK_HEIGHT_REGEX.matches(trimmed)) return null
        val parsed = trimmed.toLongOrNull() ?: return null
        return if (parsed in MIN_BLOCK_HEIGHT..MAX_BLOCK_HEIGHT) parsed else null
    }

    fun extractEventBlockHeight(tags: List<List<String>>): Long? {
        for (tag in tags) {
            if (tag.size < 2) continue
            val key = tag[0].lowercase(Locale.US)
            if (key == "blockheight" || key == "block_height") {
                val parsed = parseBlockHeight(tag[1])
                if (parsed != null) return parsed
            }
        }
        return null
    }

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

    suspend fun getBlockHeightForTag(): Long? {
        val now = System.currentTimeMillis()
        val current = cachedHeight
        if (current != null && now - cachedAtMs < FRESH_TTL_MS) {
            return current
        }
        if (current != null && now - cachedAtMs < STALE_TTL_MS) {
            if (lastFailureAtMs == 0L || now - lastFailureAtMs >= FAILURE_COOLDOWN_MS) {
                triggerBackgroundRefresh()
            }
            return current
        }
        if (lastFailureAtMs > 0L && now - lastFailureAtMs < FAILURE_COOLDOWN_MS) {
            return null
        }

        return refreshNowInternal()
    }

    private suspend fun refreshNowInternal(): Long? {
        return fetchMutex.withLock {
            val innerNow = System.currentTimeMillis()
            val innerCurrent = cachedHeight
            if (innerCurrent != null && innerNow - cachedAtMs < FRESH_TTL_MS) {
                return@withLock innerCurrent
            }
            if (lastFailureAtMs > 0L && innerNow - lastFailureAtMs < FAILURE_COOLDOWN_MS) {
                return@withLock innerCurrent?.takeIf { innerNow - cachedAtMs < STALE_TTL_MS }
            }

            val raw = try {
                val testFetcher = customFetcher
                if (testFetcher != null) {
                    testFetcher()
                } else {
                    fetchOverHttp()
                }
            } catch (_: Exception) {
                null
            }

            val parsed = parseBlockHeight(raw)
            if (parsed != null) {
                cachedHeight = parsed
                cachedAtMs = System.currentTimeMillis()
                lastFailureAtMs = 0L
                parsed
            } else {
                lastFailureAtMs = System.currentTimeMillis()
                innerCurrent?.takeIf { System.currentTimeMillis() - cachedAtMs < STALE_TTL_MS }
            }
        }
    }

    suspend fun appendBlockHeightTagIfEnabled(
        tags: List<List<String>>,
        enabled: Boolean = isEnabled()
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
        val height = getBlockHeightForTag() ?: return tags
        return tags + listOf(listOf("blockheight", height.toString()))
    }

    private suspend fun fetchOverHttp(): String? = withContext(Dispatchers.IO) {
        val client = HttpClientFactory.getShortTimeoutClient()
        val request = Request.Builder()
            .url(ENDPOINT)
            .get()
            .header("Accept", "text/plain")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            response.body?.string()?.take(32)
        }
    }

    internal fun seedStaleForTest(height: Long, ageMs: Long) {
        cachedHeight = height
        cachedAtMs = System.currentTimeMillis() - ageMs
        lastFailureAtMs = 0L
    }

    internal fun resetForTest(fetcher: (suspend () -> String?)? = null) {
        cachedHeight = null
        cachedAtMs = 0L
        lastFailureAtMs = 0L
        customFetcher = fetcher
        prefs = null
    }
}
