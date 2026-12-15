package com.wisp.app

import com.wisp.app.nostr.Keys
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.RelayListRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class CrashHandlerTest {

    @Test
    fun `DEVELOPER_PUBKEY points to Fire Wisp npub`() {
        assertEquals(
            "1408bad049bab8a38b976075affe413c3521bbeef62cc4ce3555299f4971f2ca",
            CrashHandler.DEVELOPER_PUBKEY
        )
    }

    @Test
    fun `redactSecrets strips nsec ncryptsec nwc bearer nostr auth and secret fields`() {
        val fakeB64 = "A".repeat(48)
        val raw = "nsec1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq9v9v9v " +
            "ncryptsec1" + "q".repeat(58) + " " +
            "nostr+walletconnect://abc?secret=xyz nwc://def?secret=123 " +
            "Authorization: Nostr $fakeB64 Bearer tok_123 passphrase=hunter2 privkey=deadbeef"
        val redacted = CrashHandler.redactSecrets(raw)
        assertFalse(redacted.contains("nsec1qqqqqq"))
        assertFalse(redacted.contains("ncryptsec1qqqq"))
        assertFalse(redacted.contains("nostr+walletconnect://abc"))
        assertFalse(redacted.contains("nwc://def"))
        assertFalse(redacted.contains(fakeB64))
        assertFalse(redacted.contains("tok_123"))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("deadbeef"))
    }

    @Test
    fun `diagnosticLogger sanitizeLogSegment escapes newlines and control chars`() {
        val sanitized = com.wisp.app.repo.DiagnosticLogger.sanitizeLogSegment(
            "bad\n[FAKE] 12:00\r\t\u001b[31mred\u0007"
        )
        assertFalse(sanitized.contains('\n'))
        assertFalse(sanitized.contains('\r'))
        assertFalse(sanitized.contains('\t'))
        assertFalse(sanitized.contains('\u001b'))
        assertFalse(sanitized.contains('\u0007'))
        assertTrue(sanitized.contains("\\n[FAKE]"))
    }

    @Test
    fun `createCrashReportWrap generates valid NIP-17 kind 1059 wrap using ephemeral sender when logged into Amber or bunker`() = runBlocking {
        val keyRepo = Mockito.mock(KeyRepository::class.java)
        Mockito.`when`(keyRepo.getKeypair()).thenReturn(null)

        val wrap = CrashHandler.createCrashReportWrap(keyRepo, "Fatal test crash trace")
        assertEquals(1059, wrap.kind)
        assertTrue(wrap.verifySignature())
        val pTag = wrap.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
        assertEquals(CrashHandler.DEVELOPER_PUBKEY, pTag)
        // Must not embed plaintext crash text in outer wrap
        assertFalse(wrap.content.contains("Fatal test crash trace"))
    }

    @Test
    fun `resolveDeveloperDmRelays unions cached kind 10050 relays with Fire Wisp fallbacks`() = runBlocking {
        val relayPool = Mockito.mock(RelayPool::class.java)
        val relayListRepo = Mockito.mock(RelayListRepository::class.java)
        Mockito.`when`(relayListRepo.getDmRelays(CrashHandler.DEVELOPER_PUBKEY))
            .thenReturn(listOf("wss://poster.place/relay"))

        val resolved = CrashHandler.resolveDeveloperDmRelays(relayPool, relayListRepo)
        assertTrue("wss://poster.place/relay" in resolved)
        assertTrue("wss://relay.firewisp.de" in resolved)
        assertTrue("wss://relay.mptfire.de" in resolved)
    }
}
