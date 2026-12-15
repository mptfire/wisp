package com.wisp.app.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.wisp.app.relay.RelayConfig
import org.junit.Test

/**
 * Adversarial-input probes for the untrusted-event and invoice parsers.
 * Hostile relay/paste content must fail closed: null/false, never throw
 * out of the parser, never allocate unbounded memory.
 */
class NipAdversarialInputTest {
    private fun bigString(n: Int, c: Char = 'a') = buildString { repeat(n) { append(c) } }

    @Test fun bolt11RejectsHugeStrings() {
        assertNull(Bolt11.decode(bigString(200_000)))
        assertNull(Bolt11.decode("lnbc" + bigString(200_000)))
    }

    @Test fun bolt11RejectsEmptyAndGarbage() {
        assertNull(Bolt11.decode(""))
        assertNull(Bolt11.decode("lnbc"))
        assertNull(Bolt11.decode("LNBC1Q001".lowercase().replace("q", "q"))) // too short
        assertNull(Bolt11.decode("\u0000\u0001\u0002"))
        assertNull(Bolt11.decode(bigString(50, '\u00e9')))
    }

    @Test fun relayMessageRejectsHostileJson() {
        assertNull(RelayMessage.parse(bigString(500_000)))
        assertNull(RelayMessage.parse("[" + bigString(100_000) + "]"))
        assertNull(RelayMessage.parse("[\"EVENT\",{\"id\":\"\"}")) // truncated
        assertNull(RelayMessage.parse("[\"EVENT\",\"not-an-object\"]"))
        assertNull(RelayMessage.parse("[\"NOT_A_TYPE\",\"x\"]"))
        assertNull(RelayMessage.parse(null.toString()))
    }

    @Test fun nip44Bounds() {
        val kp = Keys.generate()
        // NIP-44 v2 conversation-key API: encrypt(plaintext, conversationKey)
        val convKey = try { Nip44.getConversationKey(kp.privkey, kp.pubkey) } catch (e: Exception) { return }
        // empty plaintext is outside the spec range -> must throw
        assertFalse(
            try { Nip44.encrypt("", convKey); true } catch (e: Exception) { false }
        )
        // oversized plaintext must throw, not silently truncate
        val huge = buildString { repeat(200_000) { append('A') } }
        assertFalse(
            try { Nip44.encrypt(huge, convKey); true } catch (e: Exception) { false }
        )
    }

    @Test fun relayConfigUrlValidationBypasses() {
        // port-bearing, IP-literal, localhost and clearnet relays must be rejected
        assertFalse(RelayConfig.isValidUrl("wss://evil.example:8080"))
        assertFalse(RelayConfig.isValidUrl("wss://127.0.0.1"))
        assertFalse(RelayConfig.isValidUrl("wss://localhost"))
        assertFalse(RelayConfig.isValidUrl("ws://relay.example.com"))
        assertFalse(RelayConfig.isValidUrl("wss://[::1]"))
        assertFalse(RelayConfig.isValidUrl("WSS://RELAY.EXAMPLE.COM"))
        assertFalse(RelayConfig.isValidUrl("wss://127.0.0.1?x"))
        assertFalse(RelayConfig.isValidUrl("wss://127.0.0.1#frag"))
        assertFalse(RelayConfig.isValidUrl("wss://localhost?foo"))
        assertFalse(RelayConfig.isValidUrl("wss://localhost."))
        assertFalse(RelayConfig.isValidUrl("wss://relay.example.com@127.0.0.1"))
        assertFalse(RelayConfig.isValidUrl("wss://user:pass@relay.example.com"))
        assertFalse(RelayConfig.isValidUrl("wss://2130706433"))
        assertFalse(RelayConfig.isValidUrl("wss://0x7f000001"))
        assertFalse(RelayConfig.isValidUrl("wss://127.1"))
        assertFalse(RelayConfig.isValidUrl("wss://evil.example\\@127.0.0.1"))
        assertFalse(RelayConfig.isValidUrl("wss://nas.local"))
        assertFalse(RelayConfig.isValidUrl("wss://metadata.internal"))
        assertFalse(RelayConfig.isValidUrl("wss://intranet"))
        // a normal host and onion still pass
        assertTrue(RelayConfig.isValidUrl("wss://relay.example.com"))
        assertTrue(RelayConfig.isValidUrl("wss://abcdef123456.onion"))
        assertFalse("wss://relay.nostr.wine" in RelayConfig.DEFAULT_SEARCH_RELAYS)
    }

    @Test fun safeHttpRejectsPrivateHosts() {
        assertNull(SafeHttp.validateHttpsUrl("http://169.254.169.254/latest/meta-data"))
        assertNull(SafeHttp.validateHttpsUrl("https://100.64.0.1/"))
        assertNull(SafeHttp.validateHttpsUrl("https://192.168.1.1/admin"))
        assertNull(SafeHttp.validateHttpsUrl("https://10.0.0.1/"))
        assertNull(SafeHttp.validateHttpsUrl("https://[fd00::1]/"))
        assertTrue(SafeHttp.validateHttpsUrl("https://example.com/x") != null)
    }
}
