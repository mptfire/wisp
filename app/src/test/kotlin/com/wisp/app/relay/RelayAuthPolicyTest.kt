package com.wisp.app.relay

import com.wisp.app.nostr.Nip11
import com.wisp.app.nostr.RelayInfo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RelayAuthPolicyTest {

    @Before
    fun clearNip11Cache() {
        Nip11.clearCache()
    }

    @Test
    fun trustedRelaysRespectAuthConfigAndIgnoreWhenDisabled() {
        assertEquals(
            AuthChallengeDecision.AUTO_AUTH,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = true,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = false,
                paymentRequired = true
            )
        )
        assertEquals(
            AuthChallengeDecision.IGNORE,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = true,
                relayAuthConfigured = false,
                userApproved = true,
                needsApproval = true,
                paymentRequired = false
            )
        )
    }

    @Test
    fun paywalledUntrustedRelaysSuppressPromptUnlessAlreadyApproved() {
        assertEquals(
            AuthChallengeDecision.SUPPRESS_PAYWALL,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = false,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = true,
                paymentRequired = true
            )
        )
        assertEquals(
            AuthChallengeDecision.PROMPT,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = false,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = true,
                paymentRequired = false
            )
        )
        assertEquals(
            AuthChallengeDecision.AUTO_AUTH,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = false,
                relayAuthConfigured = true,
                userApproved = true,
                needsApproval = true,
                paymentRequired = true
            )
        )
        assertEquals(
            AuthChallengeDecision.IGNORE,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = false,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = false,
                paymentRequired = false
            )
        )
    }

    @Test
    fun nip11CacheRespectsPositive6hAndNegative5mTtl() = runTest {
        val calls = AtomicInteger(0)
        val paidInfo = RelayInfo(name = "Paid", icon = null, description = null, paymentRequired = true)

        val t0 = 1_000_000L
        val first = Nip11.fetchRelayInfoCached("wss://paid.example/", nowMs = t0) {
            calls.incrementAndGet()
            paidInfo
        }
        assertEquals(true, first?.paymentRequired)
        assertEquals(1, calls.get())

        val hitWithin6h = Nip11.fetchRelayInfoCached("wss://paid.example", nowMs = t0 + 5 * 3600_000L) {
            calls.incrementAndGet()
            null
        }
        assertEquals(true, hitWithin6h?.paymentRequired)
        assertEquals(1, calls.get())

        val expiredAfter6h = Nip11.fetchRelayInfoCached("wss://paid.example", nowMs = t0 + 6 * 3600_000L + 1) {
            calls.incrementAndGet()
            paidInfo.copy(paymentRequired = false)
        }
        assertEquals(false, expiredAfter6h?.paymentRequired)
        assertEquals(2, calls.get())

        // Negative result cached briefly (5m)
        val negCalls = AtomicInteger(0)
        assertNull(Nip11.fetchRelayInfoCached("wss://down.example", nowMs = t0) {
            negCalls.incrementAndGet()
            null
        })
        assertNull(Nip11.fetchRelayInfoCached("wss://down.example", nowMs = t0 + 60_000L) {
            negCalls.incrementAndGet()
            paidInfo
        })
        assertEquals(1, negCalls.get())
        assertEquals(true, Nip11.fetchRelayInfoCached("wss://down.example", nowMs = t0 + 5 * 60_000L + 1) {
            negCalls.incrementAndGet()
            paidInfo
        }?.paymentRequired)
        assertEquals(2, negCalls.get())
    }

    @Test
    fun torToggleReplacesCachedGeneralAndShortTimeoutClients() {
        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
        val clearGeneral = HttpClientFactory.getGeneralClient()
        val clearShort = HttpClientFactory.getShortTimeoutClient()

        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Pending)
        try {
            val torGeneral = HttpClientFactory.getGeneralClient()
            val torShort = HttpClientFactory.getShortTimeoutClient()
            assertNotSame(clearGeneral, torGeneral)
            assertNotSame(clearShort, torShort)
            assertTrue(HttpClientFactory.isTorActive())
        } finally {
            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
            assertFalse(HttpClientFactory.isTorActive())
        }
    }

    @Test
    fun deniedUntrustedRelaysAreIgnoredAndPaywallMessagesDetected() {
        assertEquals(
            AuthChallengeDecision.IGNORE,
            RelayAuthPolicy.decideAuthChallengeAction(
                trusted = false,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = true,
                paymentRequired = false,
                userDenied = true
            )
        )
        assertTrue(RelayPool.isPaywallOrRestrictedAuthMessage("restricted: payment required to publish"))
        assertTrue(RelayPool.isPaywallOrRestrictedAuthMessage("Paywall active: membership needed"))
        assertTrue(RelayPool.isPaywallOrRestrictedAuthMessage("blocked: pubkey not on whitelist"))
        assertTrue(RelayPool.isPaywallOrRestrictedAuthMessage("auth-required: you are not authorized"))
        assertFalse(RelayPool.isPaywallOrRestrictedAuthMessage("auth-required: please sign challenge"))
    }
}
