package com.wisp.app.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipAspectRatioTest {

    @Test
    fun `standard 16 by 9 aspect ratio is preserved within bounds`() {
        val (w, h) = computePipAspectRatio(16f / 9f)
        val ratio = w.toFloat() / h.toFloat()
        assertEquals(1.778f, ratio, 0.002f)
    }

    @Test
    fun `ultra tall portrait aspect ratio clamps to Android lower bound`() {
        val (w, h) = computePipAspectRatio(0.2f)
        val ratio = w.toFloat() / h.toFloat()
        assertTrue("Expected ratio >= 0.419, got $ratio", ratio >= 0.419f)
        assertEquals(420, w)
        assertEquals(1000, h)
    }

    @Test
    fun `ultra wide aspect ratio clamps to Android upper bound`() {
        val (w, h) = computePipAspectRatio(4.5f)
        val ratio = w.toFloat() / h.toFloat()
        assertTrue("Expected ratio <= 2.39, got $ratio", ratio <= 2.39f)
        assertEquals(2380, w)
        assertEquals(1000, h)
    }

    @Test
    fun `invalid zero or NaN aspect ratio falls back to 16 by 9`() {
        assertEquals(1778 to 1000, computePipAspectRatio(0f))
        assertEquals(1778 to 1000, computePipAspectRatio(-1f))
        assertEquals(1778 to 1000, computePipAspectRatio(Float.NaN))
    }
}
