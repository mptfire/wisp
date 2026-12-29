package com.wisp.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.repo.KeyRepository
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayHealthTracker
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.viewmodel.UserProfileViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * JVM regression suite for Wave 2 feed, outbox, relay-health, zap, profile, and follow-sync fixes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1320Wave2FeedAndSyncTest {

    private fun anyStr(): String {
        Mockito.anyString()
        return ""
    }

    @Test
    fun bug1_cacheEventMustNotPreventSubsequentAddEventFromInsertingIntoFeed() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val author = Keys.generate()
        val now = System.currentTimeMillis() / 1000L

        val note = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 1,
            content = "Fresh note seen on profile/quote/notif before feed-N arrives",
            tags = emptyList(),
            createdAt = now
        )
        val controlNote = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 1,
            content = "Control note delivered directly on feed-N",
            tags = emptyList(),
            createdAt = now - 5L
        )

        eventRepo.cacheEvent(note)
        eventRepo.addEvent(controlNote)
        eventRepo.addEvent(note)
        Thread.sleep(150)

        assertTrue(eventRepo.feed.value.any { it.id == controlNote.id })
        assertTrue(
            "Note cached by non-feed sub must still enter feed when addEvent() runs",
            eventRepo.feed.value.any { it.id == note.id }
        )
    }

    @Test
    fun bug2_outboxRouterMustNotDropNonPoolScoreboardAuthorsOrSendDuplicateSubId() {
        val poolRelay1 = "wss://pool1.example.invalid"
        val poolRelay2 = "wss://pool2.example.invalid"
        val nonPoolRelay = "wss://nonpool31.example.invalid"

        val relayPool = Mockito.mock(RelayPool::class.java)
        Mockito.`when`(relayPool.getRelayUrls()).thenReturn(listOf(poolRelay1, poolRelay2))
        Mockito.`when`(relayPool.getPinnedRelayUrls()).thenReturn(setOf(poolRelay1))
        Mockito.`when`(relayPool.connectedCount).thenReturn(MutableStateFlow(2))

        val sentByRelay = mutableMapOf<String, MutableList<String>>()
        Mockito.`when`(relayPool.sendToRelay(anyStr(), anyStr())).thenAnswer { inv ->
            val url = inv.getArgument<String>(0)
            val msg = inv.getArgument<String>(1)
            if (url == poolRelay1 || url == poolRelay2) {
                sentByRelay.getOrPut(url) { mutableListOf() }.add(msg)
                true
            } else {
                false
            }
        }

        val relayListRepo = Mockito.mock(RelayListRepository::class.java)
        val authorA = Keys.generate().pubkey.toHex()
        val authorB = Keys.generate().pubkey.toHex()
        Mockito.`when`(relayListRepo.getWriteRelays(authorA)).thenReturn(null)
        Mockito.`when`(relayListRepo.getWriteRelays(authorB)).thenReturn(listOf(poolRelay1))

        val scoreBoard = Mockito.mock(RelayScoreBoard::class.java)
        Mockito.`when`(scoreBoard.getRelaysForAuthors(listOf(authorA))).thenReturn(
            mapOf(nonPoolRelay to listOf(authorA))
        )

        val router = OutboxRouter(relayPool, relayListRepo, relayScoreBoard = scoreBoard)
        val targeted = router.subscribeByAuthors(
            subId = "feed-1",
            authors = listOf(authorA, authorB),
            Filter(kinds = listOf(1), limit = 50),
            indexerRelays = listOf(poolRelay1)
        )

        assertFalse("Non-pool scoreboard relay must not be targeted", nonPoolRelay in targeted)
        assertTrue(
            "authorA must fall back to a real pool relay",
            sentByRelay.values.flatten().any { authorA in it }
        )
        assertEquals(
            "poolRelay1 must receive exactly ONE REQ for subId='feed-1'",
            1,
            sentByRelay[poolRelay1].orEmpty().size
        )
    }

    @Test
    fun relayHealthTrackerEvictsDeadRelayAfterConsecutiveConnectionFailures() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tracker = RelayHealthTracker(app, Keys.generate().pubkey.toHex())
        val deadRelay = "wss://dead-timeout.example.invalid"
        var badChangedCallbacks = 0
        tracker.onBadRelaysChanged = { badChangedCallbacks++ }

        tracker.onConnectionFailure(deadRelay, "SocketTimeoutException")
        tracker.onConnectionFailure(deadRelay, "SocketTimeoutException")
        assertFalse("2 failures should not evict yet", tracker.isBad(deadRelay))

        tracker.onConnectionFailure(deadRelay, "SocketTimeoutException")
        assertTrue("3 consecutive non-HTTP failures must evict dead relay", tracker.isBad(deadRelay))
        assertEquals(1, badChangedCallbacks)

        // Clearing + connecting resets failure streak cleanly
        tracker.clearBadRelay(deadRelay)
        assertFalse(tracker.isBad(deadRelay))
        tracker.onConnectionFailure(deadRelay, "UnknownHostException")
        tracker.onRelayConnected(deadRelay)
        tracker.onConnectionFailure(deadRelay, "UnknownHostException")
        assertFalse("Successful connect must reset consecutive failure streak", tracker.isBad(deadRelay))
    }

    @Test
    fun postEoseNotesBufferBehindNewNotesPillAndFlushOnReset() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val author = Keys.generate()
        val now = System.currentTimeMillis() / 1000L

        val initialNote = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 1,
            content = "Initial EOSE note",
            tags = emptyList(),
            createdAt = now - 60L
        )
        eventRepo.addEvent(initialNote)
        Thread.sleep(120)
        assertEquals(1, eventRepo.feed.value.size)

        eventRepo.enableNewNoteCounting()

        val liveNote = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 1,
            content = "Live note arriving after EOSE",
            tags = emptyList(),
            createdAt = now
        )
        eventRepo.addEvent(liveNote)
        Thread.sleep(120)

        assertEquals("Live note should buffer behind pill without shifting current feed", 1, eventRepo.feed.value.size)
        assertEquals("New notes badge must reflect buffered note count", 1, eventRepo.newNoteCount.value)

        eventRepo.resetNewNoteCount()
        assertEquals("Flushing pending notes must insert liveNote at top of feed", 2, eventRepo.feed.value.size)
        assertEquals(liveNote.id, eventRepo.feed.value.first().id)
        assertEquals(0, eventRepo.newNoteCount.value)
    }

    @Test
    fun nonBlockingZapResolutionReturnsImmediatelyWhenUncached() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val walletKey = Keys.generate()
        val recipient = Keys.generate()
        val now = System.currentTimeMillis() / 1000L

        val receipt = NostrEvent.create(
            privkey = walletKey.privkey,
            pubkey = walletKey.pubkey,
            kind = 9735,
            content = "",
            tags = listOf(listOf("p", recipient.pubkey.toHex())),
            createdAt = now
        )

        val startMs = System.currentTimeMillis()
        val sender = eventRepo.resolveZapSenderCachedOrNull(receipt)
        val amount = eventRepo.zapAmountSatsCachedOrZero(receipt)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertNull(sender.first)
        assertEquals(0L, amount)
        assertTrue("Non-blocking zap check took ${elapsedMs}ms (must be < 250ms)", elapsedMs < 250L)
    }

    @Test
    fun userProfileViewModelSeedsCachedNotesImmediately() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profileRepo = ProfileRepository(app)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val contactRepo = ContactRepository(app, Keys.generate().pubkey.toHex())
        val relayPool = RelayPool()
        val author = Keys.generate()
        val now = System.currentTimeMillis() / 1000L

        val cachedPost = NostrEvent.create(
            privkey = author.privkey,
            pubkey = author.pubkey,
            kind = 1,
            content = "Already in EventRepository cache",
            tags = emptyList(),
            createdAt = now - 10L
        )
        eventRepo.cacheEvent(cachedPost)

        KeyRepository.resetCacheForTest()
        val encPrefs = app.getSharedPreferences("test_enc_wave2_profile", Context.MODE_PRIVATE)
        val vm = Mockito.mockConstruction(MasterKey.Builder::class.java) { builder, _ ->
            Mockito.`when`(builder.setKeyScheme(Mockito.any())).thenReturn(builder)
            Mockito.`when`(builder.build()).thenReturn(Mockito.mock(MasterKey::class.java))
        }.use {
            Mockito.mockStatic(EncryptedSharedPreferences::class.java).use { enc ->
                enc.`when`<SharedPreferences> {
                    EncryptedSharedPreferences.create(
                        Mockito.any<Context>(), Mockito.anyString(), Mockito.any<MasterKey>(),
                        Mockito.any<EncryptedSharedPreferences.PrefKeyEncryptionScheme>(),
                        Mockito.any<EncryptedSharedPreferences.PrefValueEncryptionScheme>()
                    )
                }.thenReturn(encPrefs)
                UserProfileViewModel(app)
            }
        }
        try {
            vm.loadProfile(
                pubkey = author.pubkey.toHex(),
                eventRepo = eventRepo,
                contactRepo = contactRepo,
                relayPool = relayPool
            )

            assertTrue("Root notes must seed immediately from cache", vm.rootNotes.value.any { it.id == cachedPost.id })
            assertTrue("Feed entries must seed immediately from cache", vm.feedEntries.value.isNotEmpty())
        } finally {
            relayPool.disconnectAll()
            KeyRepository.resetCacheForTest()
        }
    }

    @Test
    fun contactRepositoryRejectsFutureDatedKind3Events() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val owner = Keys.generate()
        val friend = Keys.generate()
        val contactRepo = ContactRepository(app, owner.pubkey.toHex())
        val now = System.currentTimeMillis() / 1000L

        val validList = NostrEvent.create(
            privkey = owner.privkey,
            pubkey = owner.pubkey,
            kind = 3,
            content = "",
            tags = listOf(listOf("p", friend.pubkey.toHex())),
            createdAt = now
        )
        contactRepo.updateFromEvent(validList)
        assertEquals(1, contactRepo.getFollowList().size)

        val futurePoison = NostrEvent.create(
            privkey = owner.privkey,
            pubkey = owner.pubkey,
            kind = 3,
            content = "",
            tags = emptyList(),
            createdAt = now + 86_400L // +1 day in the future
        )
        contactRepo.updateFromEvent(futurePoison)
        assertEquals("Future-dated kind:3 must be rejected", 1, contactRepo.getFollowList().size)
    }
}
