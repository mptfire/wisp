package com.wisp.app.ui.component

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class AsciiEmoticonsTest {

    @Test
    fun `convertAsciiEmoticonOnSpace converts emoticons on trailing space and skips URLs and code`() {
        val converted = convertAsciiEmoticonOnSpace(TextFieldValue("gm :) ", TextRange(6)))
        assertEquals("gm \uD83D\uDE42 ", converted.text)

        val heart = convertAsciiEmoticonOnSpace(TextFieldValue("btc <3 ", TextRange(7)))
        assertEquals("btc \u2764\uFE0F ", heart.text)

        val url = convertAsciiEmoticonOnSpace(TextFieldValue("https://example.com/:) ", TextRange(23)))
        assertEquals("https://example.com/:) ", url.text)

        val codeSpan = convertAsciiEmoticonOnSpace(TextFieldValue("`:)` ", TextRange(5)))
        assertEquals("`:)` ", codeSpan.text)
    }
}
