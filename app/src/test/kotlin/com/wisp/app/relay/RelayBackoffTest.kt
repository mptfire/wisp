package com.wisp.app.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayBackoffTest {

    @Test
    fun `calculateReconnectDelayMs doubles exponentially from 3s to 60s`() {
        val mid = 0.5 // zero jitter
        assertEquals(3_000L, Relay.calculateReconnectDelayMs(attempt = 0, jitterRandom = mid))
        assertEquals(6_000L, Relay.calculateReconnectDelayMs(attempt = 1, jitterRandom = mid))
        assertEquals(12_000L, Relay.calculateReconnectDelayMs(attempt = 2, jitterRandom = mid))
        assertEquals(24_000L, Relay.calculateReconnectDelayMs(attempt = 3, jitterRandom = mid))
        assertEquals(48_000L, Relay.calculateReconnectDelayMs(attempt = 4, jitterRandom = mid))
        assertEquals(60_000L, Relay.calculateReconnectDelayMs(attempt = 5, jitterRandom = mid))
        assertEquals(60_000L, Relay.calculateReconnectDelayMs(attempt = 99, jitterRandom = mid))
    }

    @Test
    fun `calculateReconnectDelayMs respects jitter bounds and storm cooldown floor`() {
        val minJitter = Relay.calculateReconnectDelayMs(attempt = 0, jitterRandom = 0.0)
        val maxJitter = Relay.calculateReconnectDelayMs(attempt = 0, jitterRandom = 1.0)
        assertTrue(minJitter in 2_550L..3_000L)
        assertTrue(maxJitter in 3_000L..3_450L)

        val cooledDown = Relay.calculateReconnectDelayMs(
            attempt = 0,
            cooldownRemainingMs = 300_000L,
            jitterRandom = 0.5
        )
        assertEquals(300_000L, cooledDown)
    }

    @Test
    fun `shouldResetBackoffAfterSession ignores rapid open-then-kick cycles`() {
        assertFalse(Relay.shouldResetBackoffAfterSession(connectedAtMs = 0L, endedAtMs = 60_000L))
        assertFalse(Relay.shouldResetBackoffAfterSession(connectedAtMs = 1_000L, endedAtMs = 1_080L))
        assertFalse(
            Relay.shouldResetBackoffAfterSession(
                connectedAtMs = 1_000L,
                endedAtMs = 1_000L + Relay.STABLE_CONNECTION_MS - 1L
            )
        )
        assertTrue(
            Relay.shouldResetBackoffAfterSession(
                connectedAtMs = 1_000L,
                endedAtMs = 1_000L + Relay.STABLE_CONNECTION_MS
            )
        )
    }

    @Test
    fun `failureCooldownMs enforces long cooldowns on permanent HTTP, 429, and repeated DNS errors`() {
        assertEquals(
            Relay.PERMANENT_HTTP_COOLDOWN_MS,
            Relay.failureCooldownMs(httpCode = 200, isDnsFailure = false, consecutiveDnsFailures = 0)
        )
        assertEquals(
            Relay.PERMANENT_HTTP_COOLDOWN_MS,
            Relay.failureCooldownMs(httpCode = 404, isDnsFailure = false, consecutiveDnsFailures = 0)
        )
        assertEquals(
            Relay.PERMANENT_HTTP_COOLDOWN_MS,
            Relay.failureCooldownMs(httpCode = 410, isDnsFailure = false, consecutiveDnsFailures = 0)
        )
        assertEquals(
            Relay.RATE_LIMIT_COOLDOWN_MS,
            Relay.failureCooldownMs(httpCode = 429, isDnsFailure = false, consecutiveDnsFailures = 0)
        )
        assertEquals(
            0L,
            Relay.failureCooldownMs(httpCode = null, isDnsFailure = true, consecutiveDnsFailures = 2)
        )
        assertEquals(
            Relay.DNS_FAILURE_COOLDOWN_MS,
            Relay.failureCooldownMs(httpCode = null, isDnsFailure = true, consecutiveDnsFailures = 3)
        )
        assertEquals(
            0L,
            Relay.failureCooldownMs(httpCode = 502, isDnsFailure = false, consecutiveDnsFailures = 0)
        )
    }
}
