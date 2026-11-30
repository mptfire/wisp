package com.wisp.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NSpamFeaturesTest {

    @Test
    fun `countEmojis handles ASCII BMP symbols and supplementary emoji without JDK 21 regex properties`() {
        assertEquals(0, NSpamFeatures.countEmojis("hello world 123!"))
        assertEquals(4, NSpamFeatures.countEmojis("☀✅✨❤"))
        assertEquals(3, NSpamFeatures.countEmojis("🚀🔥👍"))
    }

    @Test
    fun `extractFeatures computes emoji count and ratio cleanly`() {
        val features = NSpamFeatures.extractFeatures(
            listOf(NoteInput("Check this out 🚀🔥✅", emptyList(), 1_700_000_000L))
        )
        val structOffset = NSpamFeatures.N_CHAR + NSpamFeatures.N_WORD
        assertEquals(3f, features[structOffset + 10], 0.0001f)
        assertTrue(features[structOffset + 11] > 0f)
    }
}
