package com.wisp.app.ui.component

import android.app.Application
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SpotifyPreviewAndEmojiTest {

    @Test
    fun `buildSpotifyOembedUrl accepts public spotify links and rejects SSRF targets`() {
        val trackUrl = "https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT"
        assertEquals(
            "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F4cOdK2wGLETKBW3PvgPWqT",
            buildSpotifyOembedUrl(trackUrl)
        )
        assertNull(buildSpotifyOembedUrl("https://127.0.0.1/track/123"))
        assertNull(buildSpotifyOembedUrl("https://example.com/track/123"))
        assertNull(buildSpotifyOembedUrl("https://evil.example.com/?q=open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT"))
        assertNull(buildSpotifyOembedUrl("http://open.spotify.com/track/123")) // non-HTTPS link rejected by spotifyRegex
        assertNull(buildSpotifyOembedUrl("file:///etc/passwd"))
    }

    @Test
    fun `fetchSpotifyOembed validates thumbnail URL through SafeHttp and strips unsafe artwork`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val json = """{"title":"Track Title","author_name":"Artist","thumbnail_url":"http://192.168.1.10/cover.jpg"}"""
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val result = fetchSpotifyOembed("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT", client)
        assertNotNull(result)
        assertTrue(result!!.isSpotify)
        assertEquals("Track Title", result.title)
        assertEquals("Artist", result.description)
        assertEquals("Spotify", result.siteName)
        assertNull(result.image)
    }

    @Test
    fun `fetchSpotifyOembed preserves safe https artwork`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val json = """{"title":"Episode 1","provider_name":"Spotify","thumbnail_url":"https://i.scdn.co/image/abc123"}"""
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val result = fetchSpotifyOembed("https://open.spotify.com/episode/5xyz", client)
        assertNotNull(result)
        assertEquals("https://i.scdn.co/image/abc123", result!!.image)
    }

    @Test
    fun `detectEmojiAutocomplete requires start of text or leading whitespace`() {
        val atStart = TextFieldValue(":fi", TextRange(3))
        assertEquals(EmojiAutocompleteState(0, "fi"), detectEmojiAutocomplete(atStart))

        val afterSpace = TextFieldValue("gm :fir", TextRange(7))
        assertEquals(EmojiAutocompleteState(3, "fir"), detectEmojiAutocomplete(afterSpace))

        val afterNewline = TextFieldValue("hi\n:yo", TextRange(6))
        assertEquals(EmojiAutocompleteState(3, "yo"), detectEmojiAutocomplete(afterNewline))

        val insideUrl = TextFieldValue("https://example.com", TextRange(8))
        assertNull(detectEmojiAutocomplete(insideUrl))

        val insideNostr = TextFieldValue("nostr:npub1abc", TextRange(10))
        assertNull(detectEmojiAutocomplete(insideNostr))
    }
}
