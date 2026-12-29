package com.wisp.app.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Nip46RpcBudgetTest {

    @Test
    fun reservesUpToLimitThenReportsWaitUntilWindowSlides() {
        val budget = Nip46RpcBudget(windowMs = 60_000L)
        val t0 = 1_000_000L
        repeat(3) { assertEquals(0L, budget.reserveOrWaitMs(limit = 3, nowMs = t0 + it)) }

        val wait = budget.reserveOrWaitMs(limit = 3, nowMs = t0 + 10_000L)
        assertTrue("wait=$wait", wait in 1L..60_000L)
        assertEquals(50_000L - 0L, wait)

        // After the oldest slot ages out of the window a new request is admitted.
        assertEquals(0L, budget.reserveOrWaitMs(limit = 3, nowMs = t0 + 60_000L))
    }

    @Test
    fun decryptTrafficLeavesHeadroomForSigning() {
        assertTrue(Nip46RpcBudget.limitFor("nip44_decrypt") < Nip46RpcBudget.limitFor("sign_event"))
        assertTrue(Nip46RpcBudget.limitFor("sign_event") < 120)

        val budget = Nip46RpcBudget(windowMs = 60_000L)
        val now = 5_000_000L
        repeat(Nip46RpcBudget.LOW_PRIORITY_LIMIT) {
            assertEquals(0L, budget.reserveOrWaitMs(Nip46RpcBudget.limitFor("nip44_decrypt"), now))
        }
        // Decrypts are now throttled, but AUTH-style signing is still admitted.
        assertTrue(budget.reserveOrWaitMs(Nip46RpcBudget.limitFor("nip44_decrypt"), now) > 0L)
        assertEquals(0L, budget.reserveOrWaitMs(Nip46RpcBudget.limitFor("sign_event"), now))
    }
}
