package com.wisp.app.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlossomListTest {

    @Test
    fun `parseListBlobsJson accepts valid https blobs, derives fallback url from sha256, sorts newest first, and drops non-https`() {
        val hexA = "a".repeat(64)
        val hexB = "b".repeat(64)
        val raw = """
            [
              {"sha256":"$hexA","size":1234,"type":"image/jpeg","uploaded":1700000100},
              {"url":"https://cdn.example.com/$hexB.png","sha256":"$hexB","size":555,"type":"image/png","uploaded":1700000200},
              {"url":"http://127.0.0.1/$hexA","sha256":"$hexA","size":10,"type":"image/png","uploaded":1700000900}
            ]
        """.trimIndent()

        val parsed = BlossomRepository.parseListBlobsJson(raw, "https://blossom.example.com/")
        assertEquals(2, parsed.size)
        assertEquals("https://cdn.example.com/$hexB.png", parsed[0].url)
        assertEquals("https://blossom.example.com/$hexA", parsed[1].url)
        assertTrue(parsed[0].uploaded > parsed[1].uploaded)
    }

    @Test
    fun `parseListBlobsJson deduplicates repeated URLs keeping newest uploaded entry`() {
        val hex = "c".repeat(64)
        val raw = """
            [
              {"url":"https://blossom.primal.net/$hex.gif","sha256":"$hex","size":500,"type":"image/gif","uploaded":1700000100},
              {"url":"https://blossom.primal.net/$hex.gif","sha256":"$hex","size":500,"type":"image/gif","uploaded":1700000500}
            ]
        """.trimIndent()

        val parsed = BlossomRepository.parseListBlobsJson(raw, "https://blossom.primal.net/")
        assertEquals(1, parsed.size)
        assertEquals(1700000500L, parsed[0].uploaded)
    }
}
