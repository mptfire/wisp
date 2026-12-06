package com.wisp.app.repo

import com.wisp.app.nostr.Nip53
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class HlsLivenessProbeTest {

    @Test
    fun `200 live media playlist without ENDLIST classifies as LIVE`() = runTest {
        val probe = HlsLivenessProbe(
            fetchUrl = {
                HlsLivenessProbe.HttpProbeResponse(
                    code = 200,
                    body = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nseg1.ts\n"
                )
            }
        )
        assertEquals(LiveProbeResult.LIVE, probe.probe("https://example.com/live/index.m3u8"))
    }

    @Test
    fun `200 media playlist with ENDLIST classifies as ENDED`() = runTest {
        val probe = HlsLivenessProbe(
            fetchUrl = {
                HlsLivenessProbe.HttpProbeResponse(
                    code = 200,
                    body = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nseg1.ts\n#EXT-X-ENDLIST\n"
                )
            }
        )
        assertEquals(LiveProbeResult.ENDED, probe.probe("https://example.com/vod/index.m3u8"))
    }

    @Test
    fun `404 or 410 classifies as OFFLINE`() = runTest {
        val probe404 = HlsLivenessProbe(
            fetchUrl = { HlsLivenessProbe.HttpProbeResponse(code = 404, body = "") }
        )
        val probe410 = HlsLivenessProbe(
            fetchUrl = { HlsLivenessProbe.HttpProbeResponse(code = 410, body = "") }
        )
        assertEquals(LiveProbeResult.OFFLINE, probe404.probe("https://example.com/404.m3u8"))
        assertEquals(LiveProbeResult.OFFLINE, probe410.probe("https://example.com/410.m3u8"))
    }

    @Test
    fun `network failure or 5xx fails open as UNKNOWN`() = runTest {
        val probeNull = HlsLivenessProbe(fetchUrl = { null })
        val probe503 = HlsLivenessProbe(
            fetchUrl = { HlsLivenessProbe.HttpProbeResponse(code = 503, body = "") }
        )
        assertEquals(LiveProbeResult.UNKNOWN, probeNull.probe("https://example.com/timeout.m3u8"))
        assertEquals(LiveProbeResult.UNKNOWN, probe503.probe("https://example.com/err.m3u8"))
    }

    @Test
    fun `caches result within 45s TTL and refreshes after expiry`() = runTest {
        val calls = AtomicInteger(0)
        var now = 1_000L
        val probe = HlsLivenessProbe(
            fetchUrl = {
                calls.incrementAndGet()
                HlsLivenessProbe.HttpProbeResponse(code = 200, body = "#EXTM3U\n#EXTINF:4.0,\na.ts\n")
            },
            clockMs = { now }
        )
        assertEquals(LiveProbeResult.LIVE, probe.probe("https://example.com/stream.m3u8"))
        now += 30_000L
        assertEquals(LiveProbeResult.LIVE, probe.probe("https://example.com/stream.m3u8"))
        assertEquals(1, calls.get())

        now += 20_000L
        assertEquals(LiveProbeResult.LIVE, probe.probe("https://example.com/stream.m3u8"))
        assertEquals(2, calls.get())
    }

    @Test
    fun `probeAll maps each stream aTagValue to its result`() = runTest {
        val probe = HlsLivenessProbe(
            fetchUrl = { url ->
                when {
                    url.contains("dead") -> HlsLivenessProbe.HttpProbeResponse(404, "")
                    url.contains("done") -> HlsLivenessProbe.HttpProbeResponse(200, "#EXTM3U\n#EXT-X-ENDLIST")
                    else -> HlsLivenessProbe.HttpProbeResponse(200, "#EXTM3U\n#EXTINF:2,\n1.ts")
                }
            }
        )
        val mkStream = { dTag: String, url: String ->
            LiveStream(
                activity = Nip53.LiveActivity(
                    dTag = dTag,
                    hostPubkey = "a".repeat(64),
                    streamerPubkey = null,
                    title = dTag,
                    summary = null,
                    image = null,
                    status = "live",
                    streamingUrl = url,
                    participants = emptyList(),
                    relayHints = emptyList(),
                    createdAt = 100L
                ),
                aTagValue = "30311:${"a".repeat(64)}:$dTag"
            )
        }
        val streams = listOf(
            mkStream("s1", "https://example.com/live.m3u8"),
            mkStream("s2", "https://example.com/dead.m3u8"),
            mkStream("s3", "https://example.com/done.m3u8")
        )
        val results = probe.probeAll(streams, concurrency = 2)
        assertEquals(LiveProbeResult.LIVE, results[streams[0].aTagValue])
        assertEquals(LiveProbeResult.OFFLINE, results[streams[1].aTagValue])
        assertEquals(LiveProbeResult.ENDED, results[streams[2].aTagValue])
    }
}
