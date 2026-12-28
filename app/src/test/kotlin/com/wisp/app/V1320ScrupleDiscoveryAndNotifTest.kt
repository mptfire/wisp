package com.wisp.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.MetadataFetcher
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationTimeframe
import com.wisp.app.viewmodel.NotificationsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1320ScrupleDiscoveryAndNotifTest {

    private fun hex(seed: Int): String = seed.toString(16).padStart(64, '0')

    @Test
    fun notificationRepositoryIngestsKind9322ScrupleTipsForNotesAndProfiles() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val me = hex(1)
        val sender = hex(2)
        val other = hex(3)
        val targetNoteId = hex(42)
        val fedId = hex(99)

        val repo = NotificationRepository(app, me)
        repo.clear(clearPersisted = true)

        val noteTip = NostrEvent(
            id = hex(100),
            pubkey = sender,
            created_at = 1_798_500_000L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQtesttoken1",
                recipientPubkey = me,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 10_000L,
                targetEventId = targetNoteId
            ),
            content = "nice post!",
            sig = "0".repeat(128)
        )
        val profileTip = NostrEvent(
            id = hex(101),
            pubkey = sender,
            created_at = 1_798_500_050L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQtesttoken2",
                recipientPubkey = me,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 25_000L
            ),
            content = "profile tip",
            sig = "0".repeat(128)
        )
        val wrongRecipientTip = NostrEvent(
            id = hex(102),
            pubkey = sender,
            created_at = 1_798_500_060L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQtesttoken3",
                recipientPubkey = other,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 5_000L
            ),
            content = "not for me",
            sig = "0".repeat(128)
        )
        val selfTip = NostrEvent(
            id = hex(103),
            pubkey = me,
            created_at = 1_798_500_070L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQtesttoken4",
                recipientPubkey = me,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 5_000L
            ),
            content = "self",
            sig = "0".repeat(128)
        )

        repo.addEvent(noteTip, me, source = "notif")
        repo.addEvent(profileTip, me, source = "notif")
        repo.addEvent(wrongRecipientTip, me, source = "notif")
        repo.addEvent(selfTip, me, source = "notif")
        repo.refreshSplits()

        val items = repo.flatNotifications.value
        assertEquals(2, items.size)
        val profileItem = items.first { it.id == "scruple:${profileTip.id}" }
        val noteItem = items.first { it.id == "scruple:${noteTip.id}" }

        assertEquals(NotificationType.SCRUPLE_TIP, profileItem.type)
        assertEquals(25_000L, profileItem.scrupleGrains)
        assertEquals(0L, profileItem.zapSats)
        assertEquals("", profileItem.referencedEventId)
        assertEquals("profile tip", profileItem.zapMessage)

        assertEquals(NotificationType.SCRUPLE_TIP, noteItem.type)
        assertEquals(10_000L, noteItem.scrupleGrains)
        assertEquals(targetNoteId, noteItem.referencedEventId)
        assertEquals("nice post!", noteItem.zapMessage)

        // Filter and summary classification
        assertEquals(NotificationFilter.ZAPS, NotificationsViewModel.filterForType(NotificationType.SCRUPLE_TIP))
        val summary = NotificationsViewModel.computeSummaryForItems(
            items = items,
            timeframe = NotificationTimeframe.ALL,
            nowSec = 1_798_500_100L
        )
        assertEquals(2, summary.zapCount)
        assertEquals(0L, summary.zapSats)
    }

    @Test
    fun metadataFetcherRetriesScrupleConfigMissAfterTtlAndOnForce() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val relayPool = Mockito.mock(RelayPool::class.java)
        val outboxRouter = Mockito.mock(OutboxRouter::class.java)
        val subManager = Mockito.mock(SubscriptionManager::class.java)
        val profileRepo = ProfileRepository(app)
        val fetcher = MetadataFetcher(
            relayPool = relayPool,
            outboxRouter = outboxRouter,
            subManager = subManager,
            profileRepo = profileRepo,
            eventRepo = Mockito.mock(EventRepository::class.java),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            processingContext = Dispatchers.Unconfined
        )

        val topRelayMessages = mutableListOf<String>()
        val ephemeralTargets = mutableListOf<String>()
        Mockito.`when`(relayPool.sendToTopRelays(anyStr(), Mockito.anyInt())).thenAnswer { inv ->
            topRelayMessages.add(inv.getArgument(0))
            1
        }
        Mockito.`when`(
            relayPool.sendToRelayOrEphemeral(
                anyStr(),
                anyStr(),
                Mockito.anyBoolean(),
                Mockito.anyBoolean(),
                Mockito.anyBoolean(),
                Mockito.anyBoolean()
            )
        ).thenAnswer { inv ->
            ephemeralTargets.add(inv.getArgument(0))
            true
        }

        val target = Keys.generate().pubkey.toHex()
        // Trigger immediate flush (>=80 batch size) by padding with 79 dummy pubkeys
        val batch = (1..79).map { hex(200 + it) } + target
        val t0 = 1_000_000L

        fetcher.requestScrupleConfigs(batch, nowMs = t0)
        assertEquals(1, topRelayMessages.size)
        assertTrue("Expected wss://relay.ditto.pub in discovery targets", "wss://relay.ditto.pub" in ephemeralTargets)
        assertTrue(
            "Expected canonical Fire Wisp relay in discovery targets",
            RelayConfig.CANONICAL_FIREWISP_RELAY in ephemeralTargets
        )

        // Within TTL window -> deduped (no second flush)
        fetcher.requestScrupleConfigs(batch, nowMs = t0 + 30_000L)
        assertEquals(1, topRelayMessages.size)

        // After TTL expiry -> retried cleanly without clearing app cache
        fetcher.requestScrupleConfigs(batch, nowMs = t0 + MetadataFetcher.SCRUPLE_CONFIG_RETRY_TTL_MS + 1L)
        assertEquals(2, topRelayMessages.size)

        // Explicit force=true bypasses TTL immediately
        fetcher.requestScrupleConfigs(batch, force = true, nowMs = t0 + MetadataFetcher.SCRUPLE_CONFIG_RETRY_TTL_MS + 2L)
        assertEquals(3, topRelayMessages.size)
    }

    private fun anyStr(): String {
        Mockito.anyString()
        return ""
    }

    @Test
    fun metadataOnlyRelayHelperStripsMetadataRelaysFromKind10022Tags() {
        assertTrue(RelayConfig.isMetadataOnlyRelay("wss://purplepag.es"))
        assertTrue(RelayConfig.isMetadataOnlyRelay("wss://purplepag.es/"))
        assertTrue(RelayConfig.isMetadataOnlyRelay("wss://indexer.coracle.social"))
        assertFalse(RelayConfig.isMetadataOnlyRelay("wss://relay.firewisp.de"))
        assertFalse(RelayConfig.isMetadataOnlyRelay("wss://relay.primal.net"))
        assertFalse(RelayConfig.isMetadataOnlyRelay("wss://relay.ditto.pub"))
    }
}
