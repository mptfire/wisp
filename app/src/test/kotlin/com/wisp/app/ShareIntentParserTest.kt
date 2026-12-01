package com.wisp.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.viewmodel.ComposeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ShareIntentParserTest {

    @Test
    fun parsesYouTubeShareTextAndDeduplicatesSubject() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Ali Campbell - I Want You")
            putExtra(Intent.EXTRA_TEXT, "https://youtu.be/20t-IZZztOk")
        }
        val parsed = ShareIntentParser.parse(intent)
        assertNotNull(parsed)
        assertEquals("Ali Campbell - I Want You\nhttps://youtu.be/20t-IZZztOk", parsed!!.text)
        assertTrue(parsed.mediaUris.isEmpty())

        val duplicateIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Same title")
            putExtra(Intent.EXTRA_TEXT, "Same title https://youtu.be/20t-IZZztOk")
        }
        val parsedDup = ShareIntentParser.parse(duplicateIntent)
        assertEquals("Same title https://youtu.be/20t-IZZztOk", parsedDup?.text)
    }

    @Test
    fun acceptsContentUrisAndRejectsFileUris() {
        val safeUri = Uri.parse("content://media/external/images/media/42")
        val safeIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, safeUri)
        }
        val parsedSafe = ShareIntentParser.parse(safeIntent)
        assertNotNull(parsedSafe)
        assertEquals(listOf(safeUri), parsedSafe!!.mediaUris)

        val evilUri = Uri.parse("file:///data/data/de.rtard.wisp/shared_prefs/wisp_keys.xml")
        val evilIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, evilUri)
        }
        assertNull(ShareIntentParser.parse(evilIntent))
    }

    @Test
    fun parsesMultipleSharedImagesAndCapsList() {
        val uris = ArrayList((1..12).map { Uri.parse("content://media/external/images/$it") })
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        val parsed = ShareIntentParser.parse(intent)
        assertNotNull(parsed)
        assertEquals(10, parsed!!.mediaUris.size)
    }

    @Test
    fun ignoresNonShareIntents() {
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("nostr:npub1test"))
        assertNull(ShareIntentParser.parse(viewIntent))
    }

    @Test
    fun rejectsSelfAppProviderAndPrivateDataDirectoryUris() {
        val selfProvider = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://de.rtard.wisp.fileprovider/files/wisp_keys.xml"))
        }
        assertNull(ShareIntentParser.parse(selfProvider, "de.rtard.wisp"))

        val traversalUri = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://evil.provider/../../data/data/de.rtard.wisp/files/secret"))
        }
        assertNull(ShareIntentParser.parse(traversalUri, "de.rtard.wisp"))

        assertFalse(
            ShareIntentParser.isSafeSharedUri(
                Uri.parse("content://other.provider/data/user/0/de.rtard.wisp/shared_prefs/wisp_keys.xml"),
                "de.rtard.wisp"
            )
        )
    }

    @Test
    fun applySharedContentStagesMediaWithoutUploadingBeforeSend() {
        val app = RuntimeEnvironment.getApplication() as Application
        Mockito.mockConstruction(MasterKey.Builder::class.java) { builder, _ ->
            Mockito.`when`(builder.setKeyScheme(Mockito.any())).thenReturn(builder)
            Mockito.`when`(builder.build()).thenReturn(Mockito.mock(MasterKey::class.java))
        }.use {
            Mockito.mockStatic(EncryptedSharedPreferences::class.java).use { enc ->
                enc.`when`<SharedPreferences> {
                    EncryptedSharedPreferences.create(
                        Mockito.any<Context>(),
                        Mockito.anyString(),
                        Mockito.any<MasterKey>(),
                        Mockito.any<EncryptedSharedPreferences.PrefKeyEncryptionScheme>(),
                        Mockito.any<EncryptedSharedPreferences.PrefValueEncryptionScheme>()
                    )
                }.thenAnswer { inv ->
                    app.getSharedPreferences("stub_enc_share_${inv.getArgument<String>(1)}", Context.MODE_PRIVATE)
                }

                val vm = ComposeViewModel(app, SavedStateHandle())
                val sharedUri = Uri.parse("content://media/external/images/media/99")

                vm.applySharedContent(
                    text = "Check this photo",
                    mediaUris = listOf(sharedUri),
                    contentResolver = app.contentResolver,
                    signer = null
                )

                assertEquals("Check this photo", vm.content.value.text)
                assertEquals(1, vm.pendingSharedMedia.value.size)
                assertEquals(sharedUri, vm.pendingSharedMedia.value.first().uri)
                assertTrue(vm.uploadedUrls.value.isEmpty())
                assertNull(vm.uploadProgress.value)
                assertNull(vm.error.value)
            }
        }
    }
}
