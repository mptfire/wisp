package com.wisp.app.repo

import com.wisp.app.relay.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

enum class LiveProbeResult {
    LIVE,
    ENDED,
    OFFLINE,
    UNKNOWN
}

/**
 * Opt-in HLS liveness checker for live stream cards.
 * Uses Tor-aware OkHttpClient by default, bounded concurrency, and a 45s TTL cache
 * so repeated checks never hammer stream origins.
 */
class HlsLivenessProbe(
    private val fetchUrl: suspend (String) -> HttpProbeResponse? = { url -> defaultFetch(url) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS
) {
    data class HttpProbeResponse(val code: Int, val body: String)

    private val cache = ConcurrentHashMap<String, Pair<Long, LiveProbeResult>>()

    suspend fun probe(streamUrl: String): LiveProbeResult {
        val normalized = streamUrl.trim()
        if (normalized.isEmpty()) return LiveProbeResult.UNKNOWN

        val now = clockMs()
        val cached = cache[normalized]
        if (cached != null && now - cached.first < cacheTtlMs) {
            return cached.second
        }

        val response = runCatching { fetchUrl(normalized) }.getOrNull()
        val result = classifyResponse(response)
        cache[normalized] = now to result
        return result
    }

    suspend fun probeAll(
        streams: List<LiveStream>,
        concurrency: Int = DEFAULT_CONCURRENCY
    ): Map<String, LiveProbeResult> = coroutineScope {
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        streams.map { stream ->
            async {
                val url = stream.activity.streamingUrl
                val result = if (url.isNullOrBlank()) {
                    LiveProbeResult.UNKNOWN
                } else {
                    semaphore.withPermit { probe(url) }
                }
                stream.aTagValue to result
            }
        }.awaitAll().toMap()
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MS = 45_000L
        const val DEFAULT_CONCURRENCY = 4

        internal fun classifyResponse(response: HttpProbeResponse?): LiveProbeResult {
            if (response == null) return LiveProbeResult.UNKNOWN
            return when (response.code) {
                404, 410 -> LiveProbeResult.OFFLINE
                in 200..299 -> {
                    val body = response.body
                    val isPlaylist = body.contains("#EXTM3U")
                    val hasEndList = body.contains("#EXT-X-ENDLIST")
                    val isMasterPlaylist = body.contains("#EXT-X-STREAM-INF")
                    if (isPlaylist && hasEndList && !isMasterPlaylist) {
                        LiveProbeResult.ENDED
                    } else {
                        LiveProbeResult.LIVE
                    }
                }
                else -> LiveProbeResult.UNKNOWN
            }
        }

        private val probeClient: OkHttpClient by lazy {
            HttpClientFactory.createHttpClient(
                connectTimeoutSeconds = 4,
                readTimeoutSeconds = 5
            )
        }

        private suspend fun defaultFetch(url: String): HttpProbeResponse? = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).get().build()
            probeClient.newCall(request).execute().use { resp ->
                val text = resp.body?.string()?.take(64 * 1024).orEmpty()
                HttpProbeResponse(code = resp.code, body = text)
            }
        }
    }
}
