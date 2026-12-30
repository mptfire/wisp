package com.wisp.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for the R3 adversarial-diff-audit remediation (commit after ce5afb63).
 * Covers R3-7 (debounced save survives clear), R3-9 (kind:16 wrappers in eventCache),
 * R3-8 (setUserStatus statusFlow publish), R3-6 (read-only general write flag),
 * R3-3 (DM template subscription leak). R3-1/R3-2 are structural/UI fixes verified by
 * code review + handset smoke (deadlock stress tests are too flaky for CI value).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class R3RemediationRegressionTest {

    private fun app(): Context = ApplicationProvider.getApplicationContext()

    // ── R3-7: pending 10s debounced save must not survive clear()/reload() ──

    @Test
    fun clearCancelsPendingDebouncedSave() {
        val ctx = app()
        val board = RelayScoreBoard(
            ctx,
            RelayListRepository(ctx),
            ContactRepository(ctx, Keys.generate().pubkey.toHex()),
            null
        )
        val followedPubkey = Keys.generate().pubkey.toHex()
        board.addAuthor(followedPubkey)  // seeds cachedFollowSet (no relay list → hint fallback path)
        board.addHintRelays(followedPubkey, listOf("wss://hint.relay.invalid"))
        assertTrue("scheduleDebouncedSave should be pending after addHintRelays", board.pendingSaveActive())
        board.clear()
        assertFalse("clear() must cancel the pending debounced save (R3-7)", board.pendingSaveActive())
    }

    @Test
    fun reloadCancelsPendingDebouncedSave() {
        val ctx = app()
        val board = RelayScoreBoard(
            ctx,
            RelayListRepository(ctx),
            ContactRepository(ctx, Keys.generate().pubkey.toHex()),
            null
        )
        val followedPubkey = Keys.generate().pubkey.toHex()
        board.addAuthor(followedPubkey)
        board.addHintRelays(followedPubkey, listOf("wss://hint.relay.invalid"))
        assertTrue(board.pendingSaveActive())
        board.reload(Keys.generate().pubkey.toHex())
        assertFalse("reload() must cancel the pending debounced save (R3-7)", board.pendingSaveActive())
    }

    // ── R3-9: repost wrappers (kind 6 / 16) must not consume eventCache slots ──

    @Test
    fun addEventDoesNotCacheRepostWrappers() {
        val repo = EventRepository()
        val author = Keys.generate()
        val inner = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 1,
            content = "inner note",
            tags = emptyList()
        )
        val wrapper6 = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 6,
            content = inner.toJson(),
            tags = listOf(listOf("e", inner.id))
        )
        val wrapper16 = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 16,
            content = inner.toJson(),
            tags = listOf(listOf("e", inner.id))
        )
        repo.addEvent(wrapper6)
        repo.addEvent(wrapper16)
        assertNull("kind:6 wrapper must stay out of eventCache", repo.peekRawEvent(wrapper6.id))
        assertNull("kind:16 wrapper must stay out of eventCache (R3-9)", repo.peekRawEvent(wrapper16.id))
    }

    // ── R3-8: optimistic setUserStatus must wake statusFlow collectors ──

    @Test
    fun setUserStatusPublishesToStatusFlow() {
        val repo = EventRepository()
        val pk = Keys.generate().pubkey.toHex()
        val got = mutableListOf<String?>()
        runBlocking {
            val collector = launch(Dispatchers.IO) {
                repo.statusFlow(pk).take(2).toList(got)
            }
            delay(200)
            repo.setUserStatus(pk, "optimistic-status")
            withTimeoutOrNull(3_000L) { collector.join() }
                ?: fail("statusFlow did not publish after setUserStatus (R3-8)")
        }
        assertEquals(listOf<String?>(null, "optimistic-status"), got)
    }

    // ── R3-6: shared DM relay instance must respect the general pool's read-only flag ──

    @Test
    fun sharedDmRelayKeepsGeneralReadOnlyFlag() {
        val ctx = app()
        val prefs = ctx.getSharedPreferences("r3_shared_dm_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val pool = RelayPool(prefs)
        val url = "wss://dm-shared-r3.invalid"
        pool.updateDmRelays(listOf(url))
        // Reuse path: same URL joins the general pool marked read-only.
        pool.updateRelays(listOf(RelayConfig(url, read = true, write = false)))
        assertTrue(
            "read-only general relay must not be published to via the shared DM instance (R3-6)",
            url !in pool.getWriteRelayUrls()
        )
        // And a normal write-enabled relay stays publishable.
        pool.updateRelays(listOf(
            RelayConfig(url, read = true, write = false),
            RelayConfig("wss://general-write-r3.invalid", read = true, write = true)
        ))
        assertTrue(
            "wss://general-write-r3.invalid" in pool.getWriteRelayUrls()
        )
    }

    // ── R3-3: DM-only relays must not inherit feed subscriptions from a shared first DM relay ──

    @Test
    fun dmRelayTemplateSubsDoNotInheritFeedSubscriptions() {
        val ctx = app()
        val prefs = ctx.getSharedPreferences("r3_template_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val pool = RelayPool(prefs)
        val sharedUrl = "wss://dm-shared-t.invalid"
        val newUrl = "wss://dm-new-t.invalid"
        pool.updateDmRelays(listOf(sharedUrl))
        // Seed a feed-style REQ on the first DM relay (shared instance scenario).
        pool.registerSubForTest(
            sharedUrl,
            "feed-1",
            """["REQ","feed-1",{"kinds":[1],"limit":50}]"""
        )
        // Re-run updateDmRelays with a NEW second DM relay — pre-fix this copied feed-1 onto it.
        pool.updateDmRelays(listOf(sharedUrl, newUrl))
        val subs = pool.activeSubsForTest(newUrl)
        assertTrue(
            "new DM-only relay must not inherit feed subscriptions from a shared first DM relay (R3-3)",
            subs.isNullOrEmpty() || "feed-1" !in subs
        )
    }
}
