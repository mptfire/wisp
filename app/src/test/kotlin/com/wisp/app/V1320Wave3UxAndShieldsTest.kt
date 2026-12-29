package com.wisp.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.DmMessage
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.DmRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.MuteRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.ui.component.MediaSettings
import com.wisp.app.ui.screen.normalizeChatHubTab
import com.wisp.app.viewmodel.NotificationDisplayRow
import com.wisp.app.viewmodel.NotificationsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * JVM regression suite for Wave 3 UX & shields:
 * - Trusted repost & quoted-note tap-to-reveal shields
 * - Ended-poll historical vote tally & pinned own-poll lookup + grouped VOTE notifications
 * - Auto-load videos (muted by default) + Mobile Data Saver + PiP overrides
 * - 2-tab Chat hub normalization, per-conversation DM unread tracking, and swipe-to-dismiss replay safety
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1320Wave3UxAndShieldsTest {

    @Test
    fun bug3_addPollVoteAcceptsValidHistoricalVotesAfterPollClosesAndRejectsPostCloseVotes() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val pollAuthor = Keys.generate()
        val voter1 = Keys.generate()
        val voter2 = Keys.generate()
        val now = System.currentTimeMillis() / 1000L
        val endsAt = now - 60L

        val poll = NostrEvent.create(
            privkey = pollAuthor.privkey,
            pubkey = pollAuthor.pubkey,
            kind = Nip88.KIND_POLL,
            content = "Next race track?",
            tags = listOf(
                listOf("option", "opt1", "Prague"),
                listOf("option", "opt2", "Venice"),
                listOf("endsAt", endsAt.toString())
            ),
            createdAt = endsAt - 86_400L
        )
        val validVoteBeforeClose = NostrEvent.create(
            privkey = voter1.privkey,
            pubkey = voter1.pubkey,
            kind = Nip88.KIND_POLL_RESPONSE,
            content = "",
            tags = listOf(listOf("e", poll.id), listOf("response", "opt1")),
            createdAt = endsAt - 300L
        )
        val lateVoteAfterClose = NostrEvent.create(
            privkey = voter2.privkey,
            pubkey = voter2.pubkey,
            kind = Nip88.KIND_POLL_RESPONSE,
            content = "",
            tags = listOf(listOf("e", poll.id), listOf("response", "opt2")),
            createdAt = endsAt + 15L
        )

        eventRepo.addEvent(poll)
        eventRepo.addEvent(validVoteBeforeClose)
        eventRepo.addEvent(lateVoteAfterClose)

        assertEquals(1, eventRepo.getPollTotalVotes(poll.id))
        assertEquals(1, eventRepo.getPollVoteCounts(poll.id)["opt1"])
        assertNull(eventRepo.getPollVoteCounts(poll.id)["opt2"])
    }

    @Test
    fun bug4_trustedRepostOfBlockedAuthorSurfacesBehindShieldAndBlockedQuotePeeksRaw() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val me = Keys.generate()
        val trustedFriend = Keys.generate()
        val blockedBot = Keys.generate()
        val contactRepo = ContactRepository(app, me.pubkey.toHex())
        val muteRepo = MuteRepository(app, me.pubkey.toHex())
        val eventRepo = EventRepository(profileRepo = profileRepo, muteRepo = muteRepo)
        eventRepo.contactRepo = contactRepo
        eventRepo.currentUserPubkey = me.pubkey.toHex()
        val now = System.currentTimeMillis() / 1000L

        contactRepo.updateFromEvent(
            NostrEvent.create(
                privkey = me.privkey,
                pubkey = me.pubkey,
                kind = 3,
                content = "",
                tags = listOf(listOf("p", trustedFriend.pubkey.toHex())),
                createdAt = now - 60L
            )
        )
        muteRepo.loadFromEvent(
            NostrEvent.create(
                privkey = me.privkey,
                pubkey = me.pubkey,
                kind = 10000,
                content = "",
                tags = listOf(listOf("p", blockedBot.pubkey.toHex())),
                createdAt = now - 60L
            )
        )

        val inner = NostrEvent.create(
            privkey = blockedBot.privkey,
            pubkey = blockedBot.pubkey,
            kind = 1,
            content = "Blocked author post shared by trusted friend",
            tags = emptyList(),
            createdAt = now - 30L
        )
        val repost = NostrEvent.create(
            privkey = trustedFriend.privkey,
            pubkey = trustedFriend.pubkey,
            kind = 6,
            content = inner.toJson(),
            tags = listOf(listOf("e", inner.id), listOf("p", blockedBot.pubkey.toHex())),
            createdAt = now
        )

        eventRepo.addEvent(repost)
        Thread.sleep(150)

        assertTrue(
            "Trusted friend's repost of blocked note must remain in feed behind shield",
            eventRepo.feed.value.any { it.id == inner.id }
        )
        assertEquals(
            EventRepository.FilteredContentReason.BLOCKED,
            eventRepo.getContentFilterReason(inner)
        )
        assertNull("Normal peekEvent still hides blocked author", eventRepo.peekEvent(inner.id))
        assertNotNull("peekRawEvent resolves blocked quote so UI renders shield instead of spinner", eventRepo.peekRawEvent(inner.id))
    }

    @Test
    fun ownRecentPollsAndGroupedVoteNotificationsWork() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val me = Keys.generate()
        val now = System.currentTimeMillis() / 1000L

        val openPoll = NostrEvent.create(
            privkey = me.privkey,
            pubkey = me.pubkey,
            kind = Nip88.KIND_POLL,
            content = "24h feature poll",
            tags = listOf(
                listOf("option", "a", "Yes"),
                listOf("option", "b", "No"),
                listOf("endsAt", (now + 86_400L).toString())
            ),
            createdAt = now - 60L
        )
        val expiredOldPoll = NostrEvent.create(
            privkey = me.privkey,
            pubkey = me.pubkey,
            kind = Nip88.KIND_POLL,
            content = "Old poll from last week",
            tags = listOf(
                listOf("option", "a", "Yes"),
                listOf("endsAt", (now - 7 * 86_400L).toString())
            ),
            createdAt = now - 8 * 86_400L
        )
        eventRepo.cacheEvent(openPoll)
        eventRepo.cacheEvent(expiredOldPoll)

        val pinned = eventRepo.getOwnRecentPolls(me.pubkey.toHex(), nowSec = now)
        assertEquals(listOf(openPoll.id), pinned.map { it.id })

        val vote1 = FlatNotificationItem(
            id = "v1", type = NotificationType.VOTE, actorPubkey = "1".repeat(64),
            referencedEventId = openPoll.id, timestamp = now - 20L
        )
        val vote2 = FlatNotificationItem(
            id = "v2", type = NotificationType.VOTE, actorPubkey = "2".repeat(64),
            referencedEventId = openPoll.id, timestamp = now - 10L
        )
        val rows = NotificationsViewModel.groupNotificationsByNote(listOf(vote1, vote2))
        assertEquals(1, rows.size)
        val grouped = rows.first() as NotificationDisplayRow.GroupedNoteActivity
        assertEquals(2, grouped.votes.size)
    }

    @Test
    fun interfacePreferencesDefaultVideoAutoPlayOnAndMuted() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("wisp_settings", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = InterfacePreferences(app)
        assertTrue("Auto-load videos must default ON", prefs.isVideoAutoPlay())
        assertTrue("Videos must default muted", prefs.isVideoMutedByDefault())

        val settings = MediaSettings(videoAutoPlay = prefs.isVideoAutoPlay())
        assertTrue(settings.effectiveFor(mobileDataSaving = false, pipActive = false).videoAutoPlay)
        assertFalse(settings.effectiveFor(mobileDataSaving = true, pipActive = false).videoAutoPlay)
        assertFalse(settings.effectiveFor(mobileDataSaving = false, pipActive = true).videoAutoPlay)
    }

    @Test
    fun chatHubNormalizesLegacyChatRoomsTabAndDmUnreadAndSwipeDismissPersistSafely() {
        assertEquals(0, normalizeChatHubTab(0))
        assertEquals("Legacy Chat Rooms tab (1) must normalize to DMs (0)", 0, normalizeChatHubTab(1))
        assertEquals(2, normalizeChatHubTab(2))

        val app = ApplicationProvider.getApplicationContext<Application>()
        val me = Keys.generate().pubkey.toHex()
        val peer1 = Keys.generate().pubkey.toHex()
        val peer2 = Keys.generate().pubkey.toHex()
        val conv1 = DmRepository.conversationKey(listOf(me, peer1))
        val conv2 = DmRepository.conversationKey(listOf(me, peer2))
        val now = System.currentTimeMillis() / 1000L

        val repo = DmRepository(context = app, pubkeyHex = me)
        val msg1 = DmMessage(
            id = "m1", senderPubkey = peer1, content = "Hello 1",
            createdAt = now - 30L, giftWrapId = "gw1", participants = listOf(peer1)
        )
        val msg2 = DmMessage(
            id = "m2", senderPubkey = peer2, content = "Hello 2",
            createdAt = now - 20L, giftWrapId = "gw2", participants = listOf(peer2)
        )
        repo.addMessage(msg1, conv1)
        repo.addMessage(msg2, conv2)

        assertEquals(setOf(conv1, conv2), repo.unreadConversationKeys.value)
        assertTrue(repo.hasUnreadDms.value)

        // Opening conv1 clears only conv1 unread, leaving conv2 highlighted
        repo.markConversationRead(conv1)
        assertEquals(setOf(conv2), repo.unreadConversationKeys.value)
        assertTrue(repo.hasUnreadDms.value)

        // Swiping away conv2 removes it and suppresses old/replayed messages
        repo.dismissConversation(conv2)
        assertEquals(listOf(conv1), repo.conversationList.value.map { it.conversationKey })
        assertFalse(repo.hasUnreadDms.value)

        // Replayed older wrap for conv2 must stay suppressed
        val replayOld = DmMessage(
            id = "m2-replay", senderPubkey = peer2, content = "Old replay",
            createdAt = now - 25L, giftWrapId = "gw2-replay", participants = listOf(peer2)
        )
        repo.addMessage(replayOld, conv2)
        assertEquals(1, repo.conversationList.value.size)

        // Own newly sent message in the same second re-opens dismissed conversation cleanly
        val ownFresh = DmMessage(
            id = "m2-own", senderPubkey = me, content = "Hey again",
            createdAt = now, giftWrapId = "gw2-own", participants = listOf(peer2), rumorId = "rumor-own-1"
        )
        repo.addMessage(ownFresh, conv2)
        assertTrue("Own message must re-open dismissed thread", repo.conversationList.value.any { it.conversationKey == conv2 })
        repo.addReaction(conv2, "rumor-own-1", com.wisp.app.nostr.DmReaction(peer2, "🔥", now + 1L))
        assertTrue(repo.dmNotifications.value.any { it.referencedEventId == "rumor-own-1" })

        // Dismissing again must prune DM_REACTION notifications keyed by rumorId too
        repo.dismissConversation(conv2)
        assertFalse(repo.dmNotifications.value.any { it.referencedEventId == "rumor-own-1" })

        // Brand-new incoming message arriving AFTER dismissal re-opens conv2 as unread
        val freshAfterDismiss = DmMessage(
            id = "m2-new", senderPubkey = peer2, content = "Fresh ping",
            createdAt = now + 60L, giftWrapId = "gw2-new", participants = listOf(peer2)
        )
        repo.addMessage(freshAfterDismiss, conv2)
        assertTrue(repo.conversationList.value.any { it.conversationKey == conv2 })
        assertTrue(conv2 in repo.unreadConversationKeys.value)
    }
}
