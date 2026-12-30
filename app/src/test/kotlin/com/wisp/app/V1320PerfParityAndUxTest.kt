package com.wisp.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.ml.DeterministicSpamFilter
import com.wisp.app.nostr.DmMessage
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip17
import com.wisp.app.nostr.Nip44
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.MuteRepository
import com.wisp.app.ui.component.formatBlockTiles
import com.wisp.app.ui.screen.formatDmListPreview
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V1320PerfParityAndUxTest {

    @Test
    fun nip10IsReplyExcludesStandaloneQuotesAndQuoteMarker() {
        val kp = Keys.generate()
        val targetId = "a".repeat(64)

        val standaloneQuoteWithLegacyETag = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 1,
            content = "Check this out nostr:nevent1qqs...",
            tags = listOf(listOf("q", targetId), listOf("e", targetId, "wss://relay.firewisp.de"))
        )
        assertFalse("Standalone quote with legacy e-tag must not be dropped as reply", Nip10.isReply(standaloneQuoteWithLegacyETag))

        val explicitQuoteMarker = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 1,
            content = "Quote marker test",
            tags = listOf(listOf("e", targetId, "wss://relay.firewisp.de", "quote"))
        )
        assertFalse("Explicit quote marker e-tag must not be treated as reply", Nip10.isReply(explicitQuoteMarker))

        val realReply = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 1,
            content = "Actual reply",
            tags = listOf(listOf("e", targetId, "wss://relay.firewisp.de", "reply"))
        )
        assertTrue("Real reply must still be detected", Nip10.isReply(realReply))
    }

    @Test
    fun nip17UnwrapAcceptsOptionalIdAndNullSigFromOtherClients() {
        val sender = Keys.generate()
        val recipient = Keys.generate()
        val now = System.currentTimeMillis() / 1000L

        // Build rumor JSON omitting "id" and carrying explicit "sig": null with uppercase pubkey
        val rumorJson = """{"pubkey":"${sender.pubkey.toHex().uppercase()}","created_at":$now,"kind":14,"tags":[["p","${recipient.pubkey.toHex()}"]],"content":"Hello from another client","sig":null}"""
        val sealConvKey = Nip44.getConversationKey(sender.privkey, recipient.pubkey)
        val encryptedRumor = Nip44.encrypt(rumorJson, sealConvKey)
        val seal = NostrEvent.create(
            privkey = sender.privkey,
            pubkey = sender.pubkey,
            kind = 13,
            content = encryptedRumor,
            tags = emptyList(),
            createdAt = now
        )
        val ephemeral = Keys.generate()
        val wrapConvKey = Nip44.getConversationKey(ephemeral.privkey, recipient.pubkey)
        val encryptedSeal = Nip44.encrypt(seal.toJson(), wrapConvKey)
        val giftWrap = NostrEvent.create(
            privkey = ephemeral.privkey,
            pubkey = ephemeral.pubkey,
            kind = 1059,
            content = encryptedSeal,
            tags = listOf(listOf("p", recipient.pubkey.toHex())),
            createdAt = now
        )

        val unwrapped = Nip17.unwrapGiftWrap(recipient.privkey, giftWrap)
        assertNotNull("Valid NIP-17 rumor without id and with sig:null must unwrap", unwrapped)
        assertEquals("Hello from another client", unwrapped!!.content)
        assertEquals(sender.pubkey.toHex().lowercase(), unwrapped.pubkey)

        // Forged non-empty sig must still be rejected
        val badRumorJson = """{"pubkey":"${sender.pubkey.toHex()}","created_at":$now,"kind":14,"tags":[["p","${recipient.pubkey.toHex()}"]],"content":"Signed rumor","sig":"deadbeef"}"""
        val badSeal = NostrEvent.create(
            privkey = sender.privkey,
            pubkey = sender.pubkey,
            kind = 13,
            content = Nip44.encrypt(badRumorJson, sealConvKey),
            tags = emptyList(),
            createdAt = now
        )
        val badWrap = NostrEvent.create(
            privkey = ephemeral.privkey,
            pubkey = ephemeral.pubkey,
            kind = 1059,
            content = Nip44.encrypt(badSeal.toJson(), wrapConvKey),
            tags = listOf(listOf("p", recipient.pubkey.toHex())),
            createdAt = now
        )
        assertNull("Non-empty rumor sig must remain rejected", Nip17.unwrapGiftWrap(recipient.privkey, badWrap))
    }

    @Test
    fun showRepliesInFeedDefaultsOffAndTogglesOnCleanly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = InterfacePreferences(ctx)
        prefs.reset()
        assertFalse("Feed replies toggle must default OFF", prefs.isShowFeedReplies())

        val author = Keys.generate()
        val eventRepo = EventRepository().apply {
            currentUserPubkey = author.pubkey.toHex()
            showRepliesInFeed = prefs.isShowFeedReplies()
        }
        val root = NostrEvent.create(author.privkey, author.pubkey, kind = 1, content = "Root post", tags = emptyList())
        val reply = NostrEvent.create(
            author.privkey,
            author.pubkey,
            kind = 1,
            content = "Reply post",
            tags = listOf(listOf("e", root.id, "", "reply"))
        )
        eventRepo.addEvent(root)
        eventRepo.addEvent(reply)
        eventRepo.flushFeedSync()
        assertTrue(eventRepo.feed.value.any { it.id == root.id })
        assertFalse("Reply must be excluded while showRepliesInFeed=false", eventRepo.feed.value.any { it.id == reply.id })

        eventRepo.applyShowRepliesInFeed(true)
        eventRepo.flushFeedSync()
        assertTrue("Reply must appear after enabling showRepliesInFeed", eventRepo.feed.value.any { it.id == reply.id })
    }

    @Test
    fun pinnedPollsOnlyKeepActiveAndCapAtTwo() {
        val me = Keys.generate()
        val now = 1_800_000_000L
        val repo = EventRepository().apply { currentUserPubkey = me.pubkey.toHex() }

        val active1 = NostrEvent.create(
            me.privkey, me.pubkey, kind = Nip88.KIND_POLL, content = "Active 1",
            tags = listOf(listOf("option", "0", "A"), listOf("endsAt", (now + 3600).toString())),
            createdAt = now - 10
        )
        val active2 = NostrEvent.create(
            me.privkey, me.pubkey, kind = Nip88.KIND_POLL, content = "Active 2",
            tags = listOf(listOf("option", "0", "A"), listOf("endsAt", (now + 7200).toString())),
            createdAt = now - 20
        )
        val active3 = NostrEvent.create(
            me.privkey, me.pubkey, kind = Nip88.KIND_POLL, content = "Active 3",
            tags = listOf(listOf("option", "0", "A"), listOf("endsAt", (now + 9600).toString())),
            createdAt = now - 30
        )
        val endedJustNow = NostrEvent.create(
            me.privkey, me.pubkey, kind = Nip88.KIND_POLL, content = "Ended poll",
            tags = listOf(listOf("option", "0", "A"), listOf("endsAt", (now - 60).toString())),
            createdAt = now - 40
        )
        val ancientUndated = NostrEvent.create(
            me.privkey, me.pubkey, kind = Nip88.KIND_POLL, content = "Old undated poll",
            tags = listOf(listOf("option", "0", "A")),
            createdAt = now - 72 * 3600L
        )
        listOf(active1, active2, active3, endedJustNow, ancientUndated).forEach { repo.cacheEvent(it) }

        val pinned = repo.getOwnRecentPolls(me.pubkey.toHex(), nowSec = now)
        assertEquals("At most 2 active polls should pin", 2, pinned.size)
        assertEquals(listOf(active1.id, active2.id), pinned.map { it.id })
    }

    @Test
    fun purgeAllMutedPreservesTrustedRepostShield() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val me = Keys.generate()
        val friend = Keys.generate()
        val mutedAuthor = Keys.generate()

        val contactRepo = ContactRepository(ctx, me.pubkey.toHex())
        val muteRepo = MuteRepository(ctx, me.pubkey.toHex())
        val repo = EventRepository(muteRepo = muteRepo).apply {
            currentUserPubkey = me.pubkey.toHex()
            this.contactRepo = contactRepo
        }

        val followEvent = NostrEvent.create(
            me.privkey, me.pubkey, kind = 3, content = "",
            tags = listOf(listOf("p", friend.pubkey.toHex()))
        )
        contactRepo.updateFromEvent(followEvent)

        val mutedNote = NostrEvent.create(mutedAuthor.privkey, mutedAuthor.pubkey, kind = 1, content = "Muted content", tags = emptyList())
        val friendRepost = NostrEvent.create(
            friend.privkey, friend.pubkey, kind = 6, content = mutedNote.toJson(),
            tags = listOf(listOf("e", mutedNote.id), listOf("p", mutedAuthor.pubkey.toHex()))
        )
        repo.addEvent(friendRepost)
        repo.flushFeedSync()
        assertTrue(repo.feed.value.any { it.id == mutedNote.id })

        muteRepo.blockUser(mutedAuthor.pubkey.toHex())
        repo.purgeAllMuted()
        repo.flushFeedSync()

        assertTrue(
            "Trusted repost of muted/blocked note must survive purgeAllMuted behind reveal shield",
            repo.feed.value.any { it.id == mutedNote.id }
        )
        assertEquals(EventRepository.FilteredContentReason.BLOCKED, repo.getContentFilterReason(mutedNote))
    }

    @Test
    fun meteredDataSavingOnlyEngagesWhenBothEnabledAndMetered() {
        assertFalse(InterfacePreferences.computeEffectiveDataSaving(prefEnabled = true, isMeteredNetwork = false))
        assertFalse(InterfacePreferences.computeEffectiveDataSaving(prefEnabled = false, isMeteredNetwork = true))
        assertTrue(InterfacePreferences.computeEffectiveDataSaving(prefEnabled = true, isMeteredNetwork = true))
    }

    @Test
    fun deterministicSpamFilterAlignsHashtagThresholdWithWeb() {
        val stranger = Keys.generate()
        val sixHashtags = NostrEvent.create(
            stranger.privkey, stranger.pubkey, kind = 1, content = "Legit note with 6 tags",
            tags = (1..6).map { listOf("t", "tag$it") }
        )
        val res6 = DeterministicSpamFilter.evaluate(sixHashtags)
        assertFalse("6 hashtags alone (+35) must not exceed 60 spam threshold", res6.isSpam)
        assertEquals(35, res6.score)

        val tenHashtags = NostrEvent.create(
            stranger.privkey, stranger.pubkey, kind = 1, content = "Spam note with 10 tags",
            tags = (1..10).map { listOf("t", "tag$it") }
        )
        val res10 = DeterministicSpamFilter.evaluate(tenHashtags)
        assertTrue("10+ hashtags (+70) must still trigger spam", res10.isSpam)
    }

    @Test
    fun blockTilesAndDmListPreviewsFormatCleanly() {
        assertEquals(listOf('9', '8', '2', '2', '1', '6'), formatBlockTiles(982216L))
        assertEquals(listOf('1', '0', '0', '0', '0', '0', '0'), formatBlockTiles(1_000_000L))

        val sharedNote = DmMessage(
            id = "m1", senderPubkey = "aa".repeat(32),
            content = "nostr:nevent1qqsqqqqlfc48vadxjjt852x676e7kgtypc",
            createdAt = 100L,
            giftWrapId = "gw1"
        )
        assertEquals("You: Shared a note", formatDmListPreview(sharedNote, isSelf = true))
        assertEquals("Shared a note", formatDmListPreview(sharedNote, isSelf = false))

        val imgMsg = DmMessage(
            id = "m2", senderPubkey = "aa".repeat(32),
            content = "https://blossom.example.invalid/pic.png",
            createdAt = 101L,
            giftWrapId = "gw2"
        )
        assertEquals("You: Sent an image", formatDmListPreview(imgMsg, isSelf = true))
    }

    @Test
    fun relayPoolSharedGeneralAndDmRelaySurvivesIndependentRemoval() = runTest {
        val pool = RelayPool()
        val sharedUrl = "wss://relay.example.invalid"
        val otherUrl = "wss://other.example.invalid"

        pool.updateRelays(listOf(RelayConfig(sharedUrl, read = true, write = true)))
        pool.updateDmRelays(listOf(sharedUrl))
        assertTrue(sharedUrl in pool.getRelayUrls())
        assertTrue(sharedUrl in pool.getDmRelayUrls())

        // Removing sharedUrl from general relays must NOT drop it from dmRelays
        pool.updateRelays(listOf(RelayConfig(otherUrl, read = true, write = true)))
        assertTrue(sharedUrl in pool.getDmRelayUrls())
        assertFalse(sharedUrl in pool.getRelayUrls())

        pool.disconnectAll()
    }
}
