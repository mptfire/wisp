package com.wisp.app.nostr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class Nip13Test {

    @Test
    fun countLeadingZeroBits_byteArrayMatchesHexString() {
        val samples = listOf(
            "00000000",
            "000080ff",
            "00000f12",
            "ff000000",
            "10000000",
            "01abcdef"
        )
        for (prefix in samples) {
            val hex = prefix.padEnd(64, 'a')
            val bytes = hex.hexToByteArray()
            assertEquals(
                "Mismatch for $hex",
                Nip13.countLeadingZeroBits(hex),
                Nip13.countLeadingZeroBits(bytes)
            )
        }
        assertEquals(256, Nip13.countLeadingZeroBits(ByteArray(32)))
    }

    @Test
    fun mine_producesCanonicalEventIdMatchingComputeId() = runTest {
        val pubkey = "a".repeat(64)
        val tags = listOf(
            listOf("t", "firewisp"),
            listOf("quote\"tag", "line1\nline2\\end")
        )
        val content = "Hello \"Fire Wisp\" \uD83D\uDD25\nbackslash=\\ tab=\t"
        val createdAt = 1_796_256_160L

        for (difficulty in listOf(8, 12, 16)) {
            val result = Nip13.mine(
                pubkeyHex = pubkey,
                kind = 1,
                content = content,
                tags = tags,
                targetDifficulty = difficulty,
                createdAt = createdAt
            )
            assertEquals(createdAt, result.createdAt)
            val id = NostrEvent.computeId(pubkey, createdAt, 1, result.tags, content)
            val actualBits = Nip13.countLeadingZeroBits(id)
            assertTrue("Expected >= $difficulty bits, got $actualBits ($id)", actualBits >= difficulty)

            val event = NostrEvent(
                id = id,
                pubkey = pubkey,
                created_at = createdAt,
                kind = 1,
                tags = result.tags,
                content = content,
                sig = ""
            )
            assertTrue(Nip13.verifyDifficulty(event) >= difficulty)
        }
    }

    @Test
    fun mine_withEmptyTagsProducesValidCanonicalEvent() = runTest {
        val pubkey = "b".repeat(64)
        val createdAt = 1_796_256_200L
        val result = Nip13.mine(
            pubkeyHex = pubkey,
            kind = 7,
            content = "+",
            tags = emptyList(),
            targetDifficulty = 12,
            createdAt = createdAt
        )
        val id = NostrEvent.computeId(pubkey, createdAt, 7, result.tags, "+")
        val rawHash = MessageDigest.getInstance("SHA-256").digest(
            "[0,\"$pubkey\",$createdAt,7,[[\"nonce\",\"${result.tags[0][1]}\",\"12\"]],\"+\"]".toByteArray(Charsets.UTF_8)
        ).toHex()
        assertEquals(rawHash, id)
        assertTrue(Nip13.countLeadingZeroBits(id) >= 12)
    }

    @Test
    fun mine_respectsCancellation() = runTest {
        val job = launch(Dispatchers.Default) {
            Nip13.mine(
                pubkeyHex = "c".repeat(64),
                kind = 1,
                content = "cancel me",
                tags = emptyList(),
                targetDifficulty = 32,
                createdAt = 1_796_256_300L
            )
        }
        delay(25)
        job.cancel(CancellationException("cancelled"))
        job.join()
        assertTrue(job.isCancelled)
    }
}
