package com.wisp.app.repo

import com.wisp.app.nostr.NostrEvent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BlockClockRepositoryTest {

    @After
    fun tearDown() {
        BlockClockRepository.resetForTest()
    }

    @Test
    fun parseBlockHeight_validatesBoundsAndFormat() {
        assertEquals(978525L, BlockClockRepository.parseBlockHeight("978525"))
        assertEquals(1000000L, BlockClockRepository.parseBlockHeight(" 1000000\n"))
        assertEquals(99999999L, BlockClockRepository.parseBlockHeight("99999999"))

        assertNull(BlockClockRepository.parseBlockHeight(null))
        assertNull(BlockClockRepository.parseBlockHeight(""))
        assertNull(BlockClockRepository.parseBlockHeight("99999"))
        assertNull(BlockClockRepository.parseBlockHeight("100000000"))
        assertNull(BlockClockRepository.parseBlockHeight("978,525"))
        assertNull(BlockClockRepository.parseBlockHeight("<html>502</html>"))
        assertNull(BlockClockRepository.parseBlockHeight("{\"height\":978525}"))
        assertNull(BlockClockRepository.parseBlockHeight("-978525"))
    }

    @Test
    fun extractEventBlockHeight_handlesVariantsAndRejectsBadTags() {
        assertEquals(
            978241L,
            BlockClockRepository.extractEventBlockHeight(listOf(listOf("blockheight", "978241")))
        )
        assertEquals(
            1000000L,
            BlockClockRepository.extractEventBlockHeight(listOf(listOf("BLOCK_HEIGHT", "1000000")))
        )
        assertNull(BlockClockRepository.extractEventBlockHeight(listOf(listOf("blockheight", "<script>"))))
        assertNull(BlockClockRepository.extractEventBlockHeight(listOf(listOf("blockheight", "42"))))
        assertNull(BlockClockRepository.extractEventBlockHeight(listOf(listOf("t", "bitcoin"))))

        val ev = NostrEvent.createUnsigned(
            pubkeyHex = "a".repeat(64),
            kind = 1,
            content = "gm",
            tags = listOf(listOf("blockheight", "978525"))
        )
        assertEquals(978525L, ev.blockHeight())
    }

    @Test
    fun formatBlockHeight_usesPlainGroupingWithoutBitcoinSymbol() {
        val formatted = BlockClockRepository.formatBlockHeight(978525L)
        assertEquals("978,525", formatted)
        assertFalse(formatted.contains('\u20BF'))
        assertEquals("1,000,000", BlockClockRepository.formatBlockHeight(1000000L))
    }

    @Test
    fun appendBlockHeightTagIfEnabled_cachesFetchAndSkipsWhenDisabledOrDuplicate() = runTest {
        var calls = 0
        BlockClockRepository.resetForTest {
            calls++
            "978526\n"
        }

        val disabled = BlockClockRepository.appendBlockHeightTagIfEnabled(listOf(listOf("t", "btc")), enabled = false)
        assertEquals(listOf(listOf("t", "btc")), disabled)
        assertEquals(0, calls)

        val stamped = BlockClockRepository.appendBlockHeightTagIfEnabled(listOf(listOf("t", "btc")), enabled = true)
        assertEquals(listOf(listOf("t", "btc"), listOf("blockheight", "978526")), stamped)
        assertEquals(1, calls)

        val cached = BlockClockRepository.appendBlockHeightTagIfEnabled(emptyList(), enabled = true)
        assertEquals(listOf(listOf("blockheight", "978526")), cached)
        assertEquals(1, calls)

        val existing = BlockClockRepository.appendBlockHeightTagIfEnabled(
            listOf(listOf("blockheight", "978000")),
            enabled = true
        )
        assertEquals(listOf(listOf("blockheight", "978000")), existing)
        assertEquals(1, calls)
    }

    @Test
    fun appendBlockHeightTagIfEnabled_failsOpenOnFetchError() = runTest {
        BlockClockRepository.resetForTest {
            throw java.io.IOException("offline")
        }
        val base = listOf(listOf("client", "Wisp"))
        val out = BlockClockRepository.appendBlockHeightTagIfEnabled(base, enabled = true)
        assertEquals(base, out)
    }

    @Test
    fun getCachedBlockHeight_andStaleWhileRevalidate_returnImmediatelyWithoutBlocking() = runTest {
        var calls = 0
        var delayGate = true
        BlockClockRepository.resetForTest {
            calls++
            if (delayGate) {
                kotlinx.coroutines.delay(50)
            }
            "978600"
        }
        assertNull(BlockClockRepository.getCachedBlockHeight())

        // Seed cache older than FRESH_TTL_MS (90s) but within STALE_TTL_MS (10m)
        BlockClockRepository.seedStaleForTest(978550L, ageMs = 120_000L)
        assertEquals(978550L, BlockClockRepository.getCachedBlockHeight())

        val startMs = System.currentTimeMillis()
        val immediate = BlockClockRepository.getBlockHeightForTag()
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(978550L, immediate)
        assert(elapsedMs < 40L) { "Expected non-blocking stale return, took ${elapsedMs}ms" }

        // Wait briefly for background refresh to update cached value
        val deadline = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < deadline && BlockClockRepository.getCachedBlockHeight() == 978550L) {
            Thread.sleep(20)
        }
        delayGate = false
        assertEquals(978600L, BlockClockRepository.getCachedBlockHeight())
        assertEquals(1, calls)
    }

    @Test
    fun parseBlockTip_extractsOptionalHashAndEmitsThirdElement() = runTest {
        val validHash = "00000000000000000001b4119e9181ccdb308cbb8d1e8cf742dad8ded46e9e74"
        assertEquals(validHash, BlockClockRepository.parseBlockHash(validHash))
        assertNull(BlockClockRepository.parseBlockHash(validHash.uppercase()))
        assertNull(BlockClockRepository.parseBlockHash("bad-hash"))

        assertEquals(
            BlockClockRepository.BlockTip(978662L, validHash),
            BlockClockRepository.parseBlockTip("""{"height":978662,"hash":"$validHash"}""")
        )
        assertEquals(
            BlockClockRepository.BlockTip(978662L, null),
            BlockClockRepository.parseBlockTip("""{"height":978662,"hash":"bad"}""")
        )
        assertEquals(
            BlockClockRepository.BlockTip(978662L, null),
            BlockClockRepository.parseBlockTip("978662\n")
        )
        assertNull(BlockClockRepository.parseBlockTip("<html>502</html>"))

        val ev = NostrEvent.createUnsigned(
            pubkeyHex = "a".repeat(64),
            kind = 1,
            content = "gm",
            tags = listOf(listOf("blockheight", "978662", validHash))
        )
        assertEquals(978662L, ev.blockHeight())
        assertEquals(validHash, ev.blockHash())

        BlockClockRepository.resetForTest { """{"height":978662,"hash":"$validHash"}""" }
        val withHash = BlockClockRepository.appendBlockHeightTagIfEnabled(emptyList(), enabled = true)
        assertEquals(listOf(listOf("blockheight", "978662", validHash)), withHash)

        val heightOnly = BlockClockRepository.appendBlockHeightTagIfEnabled(
            emptyList(),
            enabled = true,
            includeHash = false
        )
        assertEquals(listOf(listOf("blockheight", "978662")), heightOnly)
    }
}
