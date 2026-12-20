package com.wisp.app.repo

import com.wisp.app.nostr.SafeHttp
import com.wisp.app.relay.HttpClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

enum class LiveProbeResult {
    LIVE,
    ENDED,
    OFFLINE,
    UNKNOWN
}

/**
 * Opt-in HLS liveness checker for live stream cards.
 * Uses Tor-aware OkHttpClient by default, bounded concurrency, 8s call timeout,
 * 64 KiB response cap, cancellable execution, and a 45s TTL cache so repeated
 * checks never hammer stream origins or hang on malicious slow-drip bodies.
 */
class HlsLivenessProbe(
    private val fetchUrl: suspend (String) -> HttpProbeResponse? = { url -> defaultFetch(url, headOnly = false) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val fetchUrlWithMode: (suspend (String, Boolean) -> HttpProbeResponse?)? = null
) {
    data class HttpProbeResponse(val code: Int, val body: String)

    private val cache = ConcurrentHashMap<String, Pair<Long, LiveProbeResult>>()

    suspend fun probe(streamUrl: String, headOnly: Boolean = false): LiveProbeResult {
        val normalized = streamUrl.trim()
        if (normalized.isEmpty()) return LiveProbeResult.UNKNOWN

        val cacheKey = if (headOnly) "HEAD|$normalized" else normalized
        val now = clockMs()
        val cached = cache[cacheKey]
        if (cached != null && now - cached.first < cacheTtlMs) {
            return cached.second
        }

        val response = try {
            when {
                fetchUrlWithMode != null -> fetchUrlWithMode.invoke(normalized, headOnly)
                headOnly -> defaultFetch(normalized, headOnly = true)
                else -> fetchUrl(normalized)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        val result = classifyResponse(response)
        cache[cacheKey] = now to result
        return result
    }

    suspend fun probeAll(
        streams: List<LiveStream>,
        concurrency: Int = DEFAULT_CONCURRENCY,
        headOnly: Boolean = false
    ): Map<String, LiveProbeResult> = coroutineScope {
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        streams.map { stream ->
            async {
                val url = stream.activity.streamingUrl
                val result = if (url.isNullOrBlank()) {
                    LiveProbeResult.UNKNOWN
                } else {
                    semaphore.withPermit { probe(url, headOnly = headOnly) }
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
        const val MAX_PLAYLIST_BYTES = 64 * 1024
        const val PROBE_CALL_TIMEOUT_SECONDS = 8L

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

        internal suspend fun fetchWithClient(
            client: okhttp3.OkHttpClient,
            url: String,
            headOnly: Boolean = false,
            torActive: Boolean = HttpClientFactory.isTorActive(),
            skipDnsGuardForTest: Boolean = false
        ): HttpProbeResponse? = withContext(Dispatchers.IO) {
            fun validateHttpsMediaUrl(raw: String): String? {
                val parsed = raw.trim().toHttpUrlOrNull() ?: return null
                if (!parsed.isHttps) return null
                return SafeHttp.validateMediaUrl(parsed.toString(), torActive = torActive)
            }

            var currentUrl = validateHttpsMediaUrl(url) ?: return@withContext null
            val baseGuarded = if (skipDnsGuardForTest) {
                client.newBuilder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .callTimeout(PROBE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .build()
            } else {
                SafeHttp.createGuardedMediaClient(
                    baseClient = client,
                    torActive = torActive,
                    maxRedirects = 0
                ).newBuilder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .callTimeout(PROBE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .build()
            }

            for (hop in 0..3) {
                val request = Request.Builder()
                    .url(currentUrl)
                    .apply { if (headOnly) head() else get() }
                    .build()
                val call = baseGuarded.newCall(request)
                val step = suspendCancellableCoroutine<Pair<HttpProbeResponse, String?>?> { cont ->
                    cont.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) cont.resume(null)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            response.use { resp ->
                                val location = if (resp.code in listOf(301, 302, 303, 307, 308)) {
                                    resp.header("Location")
                                } else null
                                val text = if (headOnly || location != null) {
                                    ""
                                } else {
                                    SafeHttp.readUtf8Capped(resp.body, MAX_PLAYLIST_BYTES).orEmpty()
                                }
                                if (cont.isActive) {
                                    cont.resume(HttpProbeResponse(code = resp.code, body = text) to location)
                                }
                            }
                        }
                    })
                } ?: return@withContext null

                val (probeResp, redirectLocation) = step
                if (redirectLocation != null) {
                    if (hop == 3) return@withContext null
                    val resolved = currentUrl.toHttpUrlOrNull()?.resolve(redirectLocation)?.toString()
                        ?: return@withContext null
                    currentUrl = validateHttpsMediaUrl(resolved) ?: return@withContext null
                    continue
                }
                return@withContext probeResp
            }
            null
        }

        private suspend fun defaultFetch(url: String, headOnly: Boolean): HttpProbeResponse? =
            fetchWithClient(HttpClientFactory.getShortTimeoutClient(), url, headOnly = headOnly)
    }
}
