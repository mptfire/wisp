package com.wisp.app

import android.app.Application
import android.os.Process
import android.view.Window
import android.view.WindowManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.wisp.app.translate.SlimtTranslationEngine
import com.wisp.app.ui.component.SecureWindowRegistry
import com.wisp.app.ui.component.WispPlaybackService
import com.wisp.app.ui.util.MediaCompressor
import com.wisp.app.ui.util.MediaUploadHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class P3SecurityHardeningTest {

    @Test
    fun mediaCompressorSniffsMagicMimeAndFailsClosedOnCorruptImage() = runBlocking {
        assertEquals("image/jpeg", MediaCompressor.sniffImageMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("image/png", MediaCompressor.sniffImageMime(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("image/gif", MediaCompressor.sniffImageMime("GIF89a".toByteArray()))
        assertNull(MediaCompressor.sniffImageMime("plain-text".toByteArray()))

        // Corrupt image claimed as application/octet-stream with JPEG magic must fail closed rather than returning raw bytes
        val corruptJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x00, 0x01, 0x02)
        val err = runCatching {
            MediaCompressor.compressForProfile(corruptJpeg, "application/octet-stream")
        }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException)
    }

    @Test
    fun mediaUploadHelperEnforcesStreamByteCaps() {
        val okBytes = "hello-wisp".toByteArray()
        assertEquals(okBytes.toList(), MediaUploadHelper.readStreamCapped(ByteArrayInputStream(okBytes), 64).toList())

        assertThrows(IOException::class.java) {
            MediaUploadHelper.readStreamCapped(ByteArrayInputStream(ByteArray(128)), 64)
        }

        val out = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            MediaUploadHelper.copyStreamCapped(ByteArrayInputStream(ByteArray(128)), out, 64L)
        }
    }

    @Test
    @UnstableApi
    fun playbackServiceRejectsUntrustedExternalController() {
        val service = Robolectric.setupService(WispPlaybackService::class.java)

        val selfController = Mockito.mock(MediaSession.ControllerInfo::class.java)
        Mockito.`when`(selfController.packageName).thenReturn(service.packageName)
        Mockito.`when`(selfController.uid).thenReturn(Process.myUid())
        assertTrue(service.isTrustedController(selfController))

        val rogueController = Mockito.mock(MediaSession.ControllerInfo::class.java)
        Mockito.`when`(rogueController.packageName).thenReturn("com.evil.SpyApp")
        Mockito.`when`(rogueController.uid).thenReturn(Process.myUid() + 10_000)
        Mockito.`when`(rogueController.isTrusted).thenReturn(false)
        assertFalse(service.isTrustedController(rogueController))
        assertNull(service.onGetSession(rogueController))
    }

    @Test
    fun slimtTranslationEngineValidatesMinCacheAndCancelsAfterClose() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            SlimtTranslationEngine(maxCachedModels = 1)
        }
        val engine = SlimtTranslationEngine(maxCachedModels = 2)
        engine.evictPair("nonexistent")
        engine.close()

        val err = runCatching {
            engine.translate(File("/tmp"), "deen", "Hallo Welt")
        }.exceptionOrNull()
        assertTrue(err is CancellationException)
    }

    @Test
    fun secureWindowRegistryRefCountsFlagSecureAcrossNestedDialogs() {
        val window = Mockito.mock(Window::class.java)
        SecureWindowRegistry.acquire(window)
        SecureWindowRegistry.acquire(window)
        Mockito.verify(window, Mockito.times(1)).addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        // Closing nested dialog must NOT clear FLAG_SECURE while parent screen still holds it
        SecureWindowRegistry.release(window)
        Mockito.verify(window, Mockito.never()).clearFlags(WindowManager.LayoutParams.FLAG_SECURE)

        // Closing parent finally clears FLAG_SECURE
        SecureWindowRegistry.release(window)
        Mockito.verify(window, Mockito.times(1)).clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
