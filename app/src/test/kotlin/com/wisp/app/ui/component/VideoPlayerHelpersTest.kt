package com.wisp.app.ui.component

import android.app.Application
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import com.wisp.app.nostr.SafeHttp
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.VideoCache
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.viewmodel.LiveStreamViewModel
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VideoPlayerHelpersTest {

    @Test
    fun playbackSpeed_cyclesThroughAllWebParitySteps() {
        assertEquals(1.25f, VideoPlaybackSpeed.nextSpeed(1f), 0.001f)
        assertEquals(1.5f, VideoPlaybackSpeed.nextSpeed(1.25f), 0.001f)
        assertEquals(2f, VideoPlaybackSpeed.nextSpeed(1.5f), 0.001f)
        assertEquals(0.75f, VideoPlaybackSpeed.nextSpeed(2f), 0.001f)
        assertEquals(1f, VideoPlaybackSpeed.nextSpeed(0.75f), 0.001f)

        assertEquals("1x", VideoPlaybackSpeed.formatLabel(1f))
        assertEquals("1.25x", VideoPlaybackSpeed.formatLabel(1.25f))
        assertEquals("1.5x", VideoPlaybackSpeed.formatLabel(1.5f))
        assertEquals("2x", VideoPlaybackSpeed.formatLabel(2f))
        assertEquals("0.75x", VideoPlaybackSpeed.formatLabel(0.75f))
    }

    @Test
    fun exoBufferDurations_scaleUpForTorAndStartSnappyOnClearnet() {
        val clearnet = HttpClientFactory.exoBufferDurationsMs(torEnabled = false)
        val tor = HttpClientFactory.exoBufferDurationsMs(torEnabled = true)
        assertArrayEquals(intArrayOf(15_000, 35_000, 1_000, 2_000), clearnet)
        assertArrayEquals(intArrayOf(20_000, 50_000, 2_500, 5_000), tor)
        assertTrue(tor[2] > clearnet[2])
        assertTrue(tor[3] > clearnet[3])
    }

    @Test
    fun interfacePreferences_persistsAndResetsVideoMuteAndMobileDataSaving() {
        val app = RuntimeEnvironment.getApplication() as Application
        val prefs = InterfacePreferences(app)
        prefs.reset()

        assertTrue(prefs.isVideoMutedByDefault())
        assertFalse(prefs.isMobileDataSaving())

        prefs.setVideoMutedByDefault(false)
        prefs.setMobileDataSaving(true)
        assertFalse(prefs.isVideoMutedByDefault())
        assertTrue(prefs.isMobileDataSaving())

        prefs.reset()
        assertTrue(prefs.isVideoMutedByDefault())
        assertFalse(prefs.isMobileDataSaving())
    }

    @Test
    fun formatVideoClock_formatsSecondsMinutesAndHours() {
        assertEquals("0:00", formatVideoClock(-500L))
        assertEquals("0:00", formatVideoClock(0L))
        assertEquals("0:05", formatVideoClock(5_000L))
        assertEquals("1:05", formatVideoClock(65_000L))
        assertEquals("1:02:03", formatVideoClock(3_723_000L))
    }

    @Test
    fun computeDoubleTapSeekMs_clampsWithinClipBounds() {
        assertEquals(0L, computeDoubleTapSeekMs(3_000L, 60_000L, -10_000L))
        assertEquals(60_000L, computeDoubleTapSeekMs(55_000L, 60_000L, 10_000L))
        assertEquals(35_000L, computeDoubleTapSeekMs(25_000L, 60_000L, 10_000L))
        assertEquals(15_000L, computeDoubleTapSeekMs(25_000L, 60_000L, -10_000L))
        assertEquals(0L, computeDoubleTapSeekMs(3_000L, -1L, -10_000L))
        assertEquals(13_000L, computeDoubleTapSeekMs(3_000L, 0L, 10_000L))
    }

    @Test
    fun classifyTapSeekZone_splitsLeftCenterRightAndHandlesZeroWidth() {
        assertEquals(TapSeekZone.LEFT, classifyTapSeekZone(10f, 100f))
        assertEquals(TapSeekZone.CENTER, classifyTapSeekZone(50f, 100f))
        assertEquals(TapSeekZone.RIGHT, classifyTapSeekZone(90f, 100f))
        assertEquals(TapSeekZone.CENTER, classifyTapSeekZone(10f, 0f))
        assertEquals(TapSeekZone.CENTER, classifyTapSeekZone(10f, -50f))
    }

    @Test
    fun videoCache_rejectsPrivateContextSignedUrlsAndHlsAndClearsDisk() {
        assertTrue(VideoCache.isCacheEligible("https://cdn.example.com/media/clip.mp4"))
        assertFalse(VideoCache.isCacheEligible("https://cdn.example.com/media/clip.mp4", allowDiskCache = false))
        assertFalse(VideoCache.isCacheEligible("https://cdn.example.com/media/clip.mp4?token=secret"))
        assertFalse(VideoCache.isCacheEligible("https://cdn.example.com/live/stream.m3u8"))
        assertFalse(VideoCache.isCacheEligible("https://cdn.example.com/live/stream", mime = "application/vnd.apple.mpegurl"))
        assertFalse(VideoCache.isCacheEligible("https://cdn.example.com/live/stream", isLiveStream = true))
        assertFalse(VideoCache.isCacheEligible("https://user:pass@cdn.example.com/media/clip.mp4"))

        val app = RuntimeEnvironment.getApplication() as Application
        val cacheDir = File(app.cacheDir, "video_cache").apply { mkdirs() }
        val sentinel = File(cacheDir, "cached_dm_clip.exo").apply { writeText("secret-dm-bytes") }
        assertTrue(sentinel.exists())

        VideoCache.clear(app)
        assertFalse(sentinel.exists())
        assertFalse(cacheDir.exists())
    }

    @Test
    fun buildVideoMediaItem_preservesHlsMimeForLiveAndExtensionlessHls() {
        val live = HttpClientFactory.buildVideoMediaItem("https://stream.example.com/feed/123", isLiveStream = true)
        assertEquals(MimeTypes.APPLICATION_M3U8, live.localConfiguration?.mimeType)

        val hlsByExt = HttpClientFactory.buildVideoMediaItem("https://cdn.example.com/video/master.m3u8?foo=1")
        assertEquals(MimeTypes.APPLICATION_M3U8, hlsByExt.localConfiguration?.mimeType)

        val hlsByMime = HttpClientFactory.buildVideoMediaItem(
            url = "https://cdn.example.com/video/noext",
            mime = "application/x-mpegURL"
        )
        assertEquals(MimeTypes.APPLICATION_M3U8, hlsByMime.localConfiguration?.mimeType)
    }

    @Test
    fun safeHttpMediaGuard_blocksPrivateTargetsAndPreservesTorRemoteDns() {
        assertNull(SafeHttp.validateMediaUrl("http://127.0.0.1/clip.mp4", torActive = false))
        assertNull(SafeHttp.validateMediaUrl("http://192.168.1.50/clip.mp4", torActive = false))
        assertNull(SafeHttp.validateMediaUrl("http://localhost:8080/clip.mp4", torActive = false))
        assertNull(SafeHttp.validateMediaUrl("http://169.254.169.254/latest", torActive = false))
        assertNull(SafeHttp.validateMediaUrl("https://user:pass@cdn.example.com/clip.mp4", torActive = false))
        assertNull(SafeHttp.validateMediaUrl("http://relaytestabcdef.onion/live.m3u8", torActive = false))
        assertNotNull(SafeHttp.validateMediaUrl("http://relaytestabcdef.onion/live.m3u8", torActive = true))
        assertNotNull(SafeHttp.validateMediaUrl("https://cdn.example.com:8443/live.m3u8", torActive = false))

        val base = OkHttpClient()
        val clearnetClient = SafeHttp.createGuardedMediaClient(
            baseClient = base,
            torActive = false,
            dnsDelegate = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        )
        val blockedLiteral = runCatching {
            clearnetClient.newCall(Request.Builder().url("http://127.0.0.1:9999/clip.mp4").build()).execute()
        }.exceptionOrNull()
        assertTrue(blockedLiteral is IOException)

        val blockedDnsRebind = runCatching {
            clearnetClient.newCall(Request.Builder().url("https://rebind.example.com/clip.mp4").build()).execute()
        }.exceptionOrNull()
        assertTrue(blockedDnsRebind is IOException)

        val localDnsCalled = AtomicBoolean(false)
        SafeHttp.createGuardedMediaClient(
            baseClient = base,
            torActive = true,
            dnsDelegate = {
                localDnsCalled.set(true)
                listOf(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)))
            }
        )
        assertFalse(localDnsCalled.get())
    }

    @Test
    fun liveRetryGateAndAudioBoostAndEmojiTags_behaveSafely() {
        assertTrue(shouldRetryLivePlayback(isAlive = true, userPaused = false, isVisible = true, playerMatches = true))
        assertFalse(shouldRetryLivePlayback(isAlive = false, userPaused = false, isVisible = true, playerMatches = true))
        assertFalse(shouldRetryLivePlayback(isAlive = true, userPaused = true, isVisible = true, playerMatches = true))
        assertFalse(shouldRetryLivePlayback(isAlive = true, userPaused = false, isVisible = false, playerMatches = true))
        assertFalse(shouldRetryLivePlayback(isAlive = true, userPaused = false, isVisible = true, playerMatches = false))

        val boost = VideoAudioBoost()
        assertFalse(boost.apply(0, true))
        assertFalse(boost.apply(C.AUDIO_SESSION_ID_UNSET, true))
        assertFalse(boost.apply(42, false))

        val tags = LiveStreamViewModel.buildEmojiTags(
            content = "gm :fire_wisp: :unknown: :fire_wisp: !",
            resolvedEmojis = mapOf("fire_wisp" to "https://cdn.example.com/fw.png", "other" to "https://cdn.example.com/o.png")
        )
        assertEquals(listOf(listOf("emoji", "fire_wisp", "https://cdn.example.com/fw.png")), tags)
    }

    @Test
    fun liveChatAsciiEmoticonConversion_convertsStandardTokensAndPreservesUrls() {
        val convertedSpace = convertAsciiEmoticonOnSpace(TextFieldValue(":) ", TextRange(3)))
        assertEquals("\uD83D\uDE42 ", convertedSpace.text)

        val convertedHeart = convertAsciiEmoticonOnSpace(TextFieldValue("gm <3 ", TextRange(6)))
        assertEquals("gm \u2764\uFE0F ", convertedHeart.text)

        val untouchedUrl = convertAsciiEmoticonOnSpace(TextFieldValue("https://example.com/:) ", TextRange(23)))
        assertEquals("https://example.com/:) ", untouchedUrl.text)

        assertEquals(
            "gm \uD83D\uDE42 \uD83D\uDE04 \u2764\uFE0F",
            convertTrailingAsciiEmoticons("gm :) :D <3")
        )
        assertEquals(
            "https://firewisp.de/:) \uD83D\uDE42",
            convertTrailingAsciiEmoticons("https://firewisp.de/:) :)")
        )
    }

    @Test
    fun videoVolume_clampsPersistsAndRestoresOnUnmute() {
        val app = RuntimeEnvironment.getApplication() as Application
        val prefs = InterfacePreferences(app)
        prefs.reset()

        assertEquals(1.0f, prefs.getVideoVolume(), 0.001f)
        prefs.setVideoVolume(1.7f)
        assertEquals(1.0f, prefs.getVideoVolume(), 0.001f)
        prefs.setVideoVolume(-0.3f)
        assertEquals(0.0f, prefs.getVideoVolume(), 0.001f)
        prefs.setVideoVolume(0.42f)
        assertEquals(0.42f, prefs.getVideoVolume(), 0.001f)

        PipController.initMuteFromPrefs(app)
        assertEquals(0.42f, PipController.globalVolume.value, 0.001f)

        // Setting volume > 0 unmutes; setting to 0 mutes; unmuting from 0 restores 0.5f
        PipController.setGlobalMuted(app, true)
        assertEquals(0f, VideoVolumeHelper.effectivePlayerVolume(true, 0.42f), 0.001f)
        PipController.setGlobalVolume(app, 0.65f)
        assertFalse(PipController.globalMuted.value)
        assertEquals(0.65f, prefs.getVideoVolume(), 0.001f)

        PipController.setGlobalVolume(app, 0f)
        assertTrue(PipController.globalMuted.value)
        PipController.setGlobalMuted(app, false)
        assertFalse(PipController.globalMuted.value)
        assertEquals(0.5f, PipController.globalVolume.value, 0.001f)
        assertEquals(0.5f, prefs.getVideoVolume(), 0.001f)

        prefs.reset()
        assertEquals(1.0f, prefs.getVideoVolume(), 0.001f)
    }
}
