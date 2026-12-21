package com.wisp.app

import android.app.Application
import android.content.Context
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.Nip46
import com.wisp.app.nostr.Nip46Signer
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NotificationType
import com.wisp.app.relay.RelayHealthTracker
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.RelayHintStore
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.viewmodel.NotificationDisplayRow
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1316ReliabilityPerfTest {

    private val app: Application
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun `clearLegacyNotificationFilterPrefs removes stale filter keys without touching notif_sound_enabled`() {
        val prefs = app.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("enabled_notif_types", setOf("REACTIONS"))
            .putString("notification_filter", "ZAPS")
            .putBoolean("notif_sound_enabled", false)
            .commit()

        NotificationsViewModel.clearLegacyNotificationFilterPrefs(prefs)

        assertFalse(prefs.contains("enabled_notif_types"))
        assertFalse(prefs.contains("notification_filter"))
        assertTrue(prefs.contains("notif_sound_enabled"))
        assertFalse(prefs.getBoolean("notif_sound_enabled", true))
    }

    @Test
    fun `filterFlatNotifications retains group-chat notifications when summary filter is active and chatRooms enabled`() {
        val groupReaction = FlatNotificationItem(
            id = "gr1",
            type = NotificationType.REACTION,
            actorPubkey = "aa".repeat(32),
            referencedEventId = "ev1",
            timestamp = 200L,
            groupChatId = "group-1"
        )
        val regularZap = FlatNotificationItem(
            id = "z1",
            type = NotificationType.ZAP,
            actorPubkey = "bb".repeat(32),
            referencedEventId = "ev2",
            timestamp = 100L,
            zapSats = 500L
        )

        val withChatOn = NotificationsViewModel.filterFlatNotifications(
            scoped = listOf(groupReaction, regularZap),
            chatEnabled = true,
            summarySelected = setOf(NotificationFilter.REACTIONS)
        )
        assertEquals(listOf("gr1"), withChatOn.map { it.id })

        val withChatOff = NotificationsViewModel.filterFlatNotifications(
            scoped = listOf(groupReaction, regularZap),
            chatEnabled = false,
            summarySelected = setOf(NotificationFilter.REACTIONS)
        )
        assertTrue(withChatOff.isEmpty())

        val unfiltered = NotificationsViewModel.filterFlatNotifications(
            scoped = listOf(groupReaction, regularZap),
            chatEnabled = true,
            summarySelected = emptySet()
        )
        assertEquals(listOf("gr1", "z1"), unfiltered.map { it.id })
    }

    @Test
    fun `groupNotificationsByNote aggregates zaps reposts reactions per note and leaves non-groupable rows single`() {
        val mergedDup = FlatNotificationItem(
            id = "z1-dup",
            type = NotificationType.ZAP,
            actorPubkey = "a1".repeat(32),
            referencedEventId = "note-1",
            timestamp = 150L,
            zapSats = 100L
        )
        val zap1 = FlatNotificationItem(
            id = "z1",
            type = NotificationType.ZAP,
            actorPubkey = "a1".repeat(32),
            referencedEventId = "note-1",
            timestamp = 200L,
            zapSats = 200L,
            mergedZaps = listOf(mergedDup)
        )
        val zap2 = FlatNotificationItem(
            id = "z2",
            type = NotificationType.ZAP,
            actorPubkey = "a2".repeat(32),
            referencedEventId = "note-1",
            timestamp = 250L,
            zapSats = 1_000L
        )
        val repost1 = FlatNotificationItem(
            id = "rp1",
            type = NotificationType.REPOST,
            actorPubkey = "a3".repeat(32),
            referencedEventId = "note-1",
            timestamp = 260L
        )
        val react1 = FlatNotificationItem(
            id = "rx1",
            type = NotificationType.REACTION,
            actorPubkey = "a4".repeat(32),
            referencedEventId = "note-1",
            timestamp = 240L,
            emoji = "+"
        )
        val singleNoteReact = FlatNotificationItem(
            id = "rx-single",
            type = NotificationType.REACTION,
            actorPubkey = "a5".repeat(32),
            referencedEventId = "note-2",
            timestamp = 300L
        )
        val profileZap = FlatNotificationItem(
            id = "pz1",
            type = NotificationType.PROFILE_ZAP,
            actorPubkey = "a6".repeat(32),
            referencedEventId = "note-1",
            timestamp = 220L,
            zapSats = 500L
        )
        val dmReaction = FlatNotificationItem(
            id = "dmr1",
            type = NotificationType.DM_REACTION,
            actorPubkey = "a7".repeat(32),
            referencedEventId = "note-1",
            timestamp = 210L
        )
        val groupReaction = FlatNotificationItem(
            id = "gr1",
            type = NotificationType.REACTION,
            actorPubkey = "a8".repeat(32),
            referencedEventId = "note-1",
            timestamp = 205L,
            groupChatId = "grp"
        )
        val pollZap = FlatNotificationItem(
            id = "pollz1",
            type = NotificationType.ZAP,
            actorPubkey = "a9".repeat(32),
            referencedEventId = "note-1",
            timestamp = 202L,
            zapSats = 21L,
            zapPollOptionIndex = 0
        )
        val reply = FlatNotificationItem(
            id = "rep1",
            type = NotificationType.REPLY,
            actorPubkey = "aa".repeat(32),
            referencedEventId = "note-1",
            timestamp = 270L,
            replyEventId = "rep-ev-1"
        )

        val rows = NotificationsViewModel.groupNotificationsByNote(
            listOf(zap1, zap2, repost1, react1, singleNoteReact, profileZap, dmReaction, groupReaction, pollZap, reply)
        )

        // Newest-first ordering check
        assertEquals(rows.map { it.latestTimestamp }.sortedDescending(), rows.map { it.latestTimestamp })

        val grouped = rows.filterIsInstance<NotificationDisplayRow.GroupedNoteActivity>()
        assertEquals(1, grouped.size)
        val g = grouped.single()
        assertEquals("note-1", g.referencedEventId)
        assertEquals(260L, g.latestTimestamp)
        assertEquals(2, g.zaps.size)
        assertEquals(1_300L, g.totalZapSats) // 1000 + (200 + 100 merged)
        assertEquals(listOf("z2", "z1"), g.zaps.map { it.id }) // highest sats first
        assertEquals(1, g.reposts.size)
        assertEquals(1, g.reactions.size)

        val singleIds = rows.filterIsInstance<NotificationDisplayRow.Single>().map { it.item.id }.toSet()
        assertEquals(setOf("rx-single", "pz1", "dmr1", "gr1", "pollz1", "rep1"), singleIds)
    }

    @Test
    fun `InterfacePreferences persists and resets notifications grouped flag`() {
        val prefs = InterfacePreferences(app)
        prefs.reset()
        assertFalse(prefs.isNotificationsGrouped())

        prefs.setNotificationsGrouped(true)
        assertTrue(InterfacePreferences(app).isNotificationsGrouped())

        prefs.reset()
        assertFalse(InterfacePreferences(app).isNotificationsGrouped())
    }

    @Test
    fun `RelayHealthTracker RelayHintStore and RelayScoreBoard support deferred IO ensureLoaded parity`() {
        val pubkey = "11".repeat(32)
        val author = "22".repeat(32)
        val badUrl = "wss://dead.example.com"
        val hintUrl = "wss://hint.example.com"
        val scoredUrl = "wss://scored.example.com"

        // 1. RelayHealthTracker
        val eagerHealth = RelayHealthTracker(app, pubkey, eagerLoad = true)
        eagerHealth.clear(clearPersisted = true)
        eagerHealth.onServerError(badUrl, 503)

        val lazyHealth = RelayHealthTracker(app, pubkey, eagerLoad = false)
        assertFalse(lazyHealth.isBad(badUrl))
        lazyHealth.ensureLoaded()
        lazyHealth.ensureLoaded() // idempotent
        assertTrue(lazyHealth.isBad(badUrl))

        // 2. RelayHintStore
        val eagerHints = RelayHintStore(app, eagerLoad = true)
        eagerHints.clear()
        eagerHints.addHint(author, hintUrl)
        eagerHints.flush()

        val lazyHints = RelayHintStore(app, eagerLoad = false)
        assertTrue(lazyHints.getHints(author).isEmpty())
        lazyHints.ensureLoaded()
        lazyHints.ensureLoaded()
        assertEquals(setOf(hintUrl), lazyHints.getHints(author))

        // 3. RelayScoreBoard
        val contactRepo = ContactRepository(app, pubkey)
        contactRepo.clear(clearPersisted = true)
        contactRepo.updateFromEvent(
            NostrEvent(
                id = "c1".repeat(32),
                pubkey = pubkey,
                created_at = 100L,
                kind = 3,
                tags = listOf(listOf("p", author)),
                content = "",
                sig = "00".repeat(64)
            )
        )
        val relayListRepo = RelayListRepository(app)
        relayListRepo.updateFromEvent(
            NostrEvent(
                id = "r1".repeat(32),
                pubkey = author,
                created_at = 100L,
                kind = 10002,
                tags = listOf(listOf("r", scoredUrl)),
                content = "",
                sig = "00".repeat(64)
            )
        )
        val eagerScore = RelayScoreBoard(app, relayListRepo, contactRepo, pubkey, eagerLoad = true)
        eagerScore.recompute()
        assertTrue(eagerScore.hasScoredRelays())

        val lazyScore = RelayScoreBoard(app, relayListRepo, contactRepo, pubkey, eagerLoad = false)
        assertFalse(lazyScore.hasScoredRelays())
        lazyScore.ensureLoaded()
        lazyScore.ensureLoaded()
        assertTrue(lazyScore.hasScoredRelays())
        assertEquals(listOf(scoredUrl), lazyScore.getScoredRelays().map { it.url })
    }

    @Test
    fun `Nip46Signer constructs without eagerly initializing secp256k1`() {
        // Zero privkey would throw inside Keys.xOnlyPubkey/secp256k1 if invoked eagerly.
        val session = Nip46.BunkerSession(
            userPubkeyHex = "03".repeat(32),
            remoteSignerPubkeyHex = "02".repeat(32),
            clientPrivkeyHex = "00".repeat(32),
            relays = listOf("wss://relay.example.com"),
            useNip04 = false
        )
        val signer = Nip46Signer(session)
        assertEquals("03".repeat(32), signer.pubkeyHex)
        assertEquals(1, signer.statusFlow.value.totalRelays)
    }
}
