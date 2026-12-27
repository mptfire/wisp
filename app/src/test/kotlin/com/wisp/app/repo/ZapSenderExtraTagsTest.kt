package com.wisp.app.repo

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class ZapSenderExtraTagsTest {

    private var fetchCalls = 0

    @Before
    fun setUp() {
        fetchCalls = 0
        BlockClockRepository.resetForTest {
            fetchCalls++
            """{"height":978525,"hash":"00000000000000000001b4119e9181ccdb308cbb8d1e8cf742dad8ded46e9e74"}"""
        }
    }

    @After
    fun tearDown() {
        BlockClockRepository.resetForTest()
    }

    @Test
    fun publicZap_includesClientAndBlockHeightWhenEnabled() = runBlocking {
        val callerTags = listOf(listOf("poll_option", "0"))
        val tags = ZapSender.buildZapExtraTags(
            extraTags = callerTags,
            isAnonymous = false,
            isPrivate = false,
            clientTagEnabled = true,
            blockHeightTagEnabled = true
        )

        assertEquals(
            listOf(
                listOf("client", "Fire Wisp"),
                listOf("poll_option", "0"),
                listOf("blockheight", "978525")
            ),
            tags
        )
        assertEquals(1, fetchCalls)
    }

    @Test
    fun publicZap_omitsClientAndBlockHeightWhenDisabled() = runBlocking {
        val callerTags = listOf(listOf("poll_option", "1"))
        val tags = ZapSender.buildZapExtraTags(
            extraTags = callerTags,
            isAnonymous = false,
            isPrivate = false,
            clientTagEnabled = false,
            blockHeightTagEnabled = false
        )

        assertEquals(callerTags, tags)
        assertEquals(0, fetchCalls)
    }

    @Test
    fun anonymousZap_stripsClientAndBlockHeightEvenWhenGloballyEnabled() = runBlocking {
        val callerTags = listOf(listOf("poll_option", "2"))
        val tags = ZapSender.buildZapExtraTags(
            extraTags = callerTags,
            isAnonymous = true,
            isPrivate = false,
            clientTagEnabled = true,
            blockHeightTagEnabled = true
        )

        assertEquals(callerTags, tags)
        assertFalse(tags.any { it.firstOrNull() == "client" })
        assertFalse(tags.any { it.firstOrNull()?.equals("blockheight", ignoreCase = true) == true })
        assertEquals(0, fetchCalls)
    }

    @Test
    fun privateZap_stripsClientAndBlockHeightEvenWhenGloballyEnabled() = runBlocking {
        val callerTags = listOf(listOf("poll_option", "3"))
        val tags = ZapSender.buildZapExtraTags(
            extraTags = callerTags,
            isAnonymous = false,
            isPrivate = true,
            clientTagEnabled = true,
            blockHeightTagEnabled = true
        )

        assertEquals(callerTags, tags)
        assertFalse(tags.any { it.firstOrNull() == "client" })
        assertFalse(tags.any { it.firstOrNull()?.equals("blockheight", ignoreCase = true) == true })
        assertEquals(0, fetchCalls)
    }
}
