package com.wisp.app.ui.component

import android.app.Application
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.repo.InterfacePreferences
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
}
