package com.wisp.app.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CachedRichTextParserTest {

    @Test
    fun `LRU cache hits return same parsed segments as direct parseContent`() {
        CachedRichTextParser.clear()
        val sample = "Check https://firewisp.de #nostr and :fire:!"
        val emojiMap = mapOf("fire" to "https://firewisp.de/fire.png")

        val direct = parseContent(sample, emojiMap = emojiMap, trimBlankLines = true)
        val firstCached = CachedRichTextParser.getOrParse(sample, emojiMap = emojiMap, trimBlankLines = true)
        val secondCached = CachedRichTextParser.getOrParse(sample, emojiMap = emojiMap, trimBlankLines = true)

        assertEquals(direct, firstCached)
        assertSame(firstCached, secondCached)
    }
}
