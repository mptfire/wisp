package com.wisp.app.repo

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.ml.NSpamClassifier
import com.wisp.app.ml.NSpamWeights
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.relay.SubscriptionManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RelayFeedSpamFilterTest {

    private val myPk = "1".repeat(64)
    private val qualifiedPk = "2".repeat(64)
    private val reposterInWotPk = "3".repeat(64)
    private val strangerPk = "4".repeat(64)
    private val stranger2Pk = "5".repeat(64)

    private fun setupRepos(wotEnabled: Boolean = false, spamEnabled: Boolean = true): Triple<EventRepository, SafetyPreferences, ExtendedNetworkRepository> {
        val ctx = ApplicationProvider.getApplicationContext<Application>()

        // Clear any leftover prefs between test runs
        ctx.getSharedPreferences("wisp_safety_$myPk", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("wisp_extended_network_$myPk", Context.MODE_PRIVATE).edit().clear().commit()

        val cache = ExtendedNetworkCache(
            qualifiedPubkeys = setOf(qualifiedPk, reposterInWotPk),
            firstDegreePubkeys = setOf(myPk),
            computedAtEpoch = System.currentTimeMillis() / 1000L,
            stats = NetworkStats(firstDegreeCount = 1, totalSecondDegree = 2, qualifiedCount = 2, relaysCovered = 1)
        )
        ctx.getSharedPreferences("wisp_extended_network_$myPk", Context.MODE_PRIVATE)
            .edit()
            .putString("cache", Json.encodeToString(cache))
            .commit()

        val contactRepo = Mockito.mock(ContactRepository::class.java)
        Mockito.`when`(contactRepo.isFollowing(Mockito.anyString())).thenReturn(false)

        val extRepo = ExtendedNetworkRepository(
            context = ctx,
            contactRepo = contactRepo,
            muteRepo = Mockito.mock(MuteRepository::class.java),
            relayListRepo = Mockito.mock(RelayListRepository::class.java),
            relayPool = Mockito.mock(RelayPool::class.java),
            subManager = Mockito.mock(SubscriptionManager::class.java),
            relayScoreBoard = Mockito.mock(RelayScoreBoard::class.java),
            pubkeyHex = myPk,
            socialGraphDb = Mockito.mock(SocialGraphDb::class.java)
        )

        val safetyPrefs = SafetyPreferences(ctx, myPk).apply {
            setWotFilterEnabled(wotEnabled)
            setSpamFilterEnabled(spamEnabled)
        }

        val eventRepo = EventRepository().apply {
            currentUserPubkey = myPk
            this.contactRepo = contactRepo
            this.safetyPrefs = safetyPrefs
            this.extendedNetworkRepo = extRepo
            this.spamAuthorCache = SpamAuthorCache()
            this.spamClassifier = NSpamClassifier(NSpamWeights.loadFromAssets(ctx))
        }

        return Triple(eventRepo, safetyPrefs, extRepo)
    }

    private fun note(
        id: String,
        pubkey: String,
        kind: Int = 1,
        tags: List<List<String>> = emptyList(),
        content: String = "hello world",
        createdAt: Long = 1_700_000_000L
    ) = NostrEvent(
        id = id,
        pubkey = pubkey,
        created_at = createdAt,
        kind = kind,
        tags = tags,
        content = content,
        sig = "00".repeat(64)
    )

    @Test
    fun `wot enabled drops out-of-network notes and reposts while keeping own and qualified notes`() {
        val (eventRepo, _, _) = setupRepos(wotEnabled = true, spamEnabled = false)

        val ownNote = note("a".repeat(64), myPk, content = "own note", createdAt = 1_700_000_010L)
        val qualifiedNote = note("b".repeat(64), qualifiedPk, content = "trusted peer note", createdAt = 1_700_000_009L)
        val strangerNote = note("c".repeat(64), strangerPk, content = "stranger note", createdAt = 1_700_000_008L)

        val embeddedStranger = note("d".repeat(64), stranger2Pk, content = "reposted spammer", createdAt = 1_700_000_007L)
        val kind6RepostOfStranger = note(
            id = "e".repeat(64),
            pubkey = reposterInWotPk,
            kind = 6,
            content = embeddedStranger.toJson(),
            createdAt = 1_700_000_011L
        )

        eventRepo.addRelayFeedEvent(ownNote)
        eventRepo.addRelayFeedEvent(qualifiedNote)
        eventRepo.addRelayFeedEvent(strangerNote)
        eventRepo.addRelayFeedEvent(kind6RepostOfStranger)

        val ids = eventRepo.relayFeedSnapshot().map { it.id }
        assertEquals(listOf(ownNote.id, qualifiedNote.id), ids)
    }

    @Test
    fun `stranger notes with more than five hashtag t-tags are dropped while own notes are kept`() {
        val (eventRepo, _, _) = setupRepos(wotEnabled = false, spamEnabled = true)
        val sixHashtags = (1..6).map { listOf("t", "tag$it") }

        val strangerBot = note("1a".repeat(32), strangerPk, tags = sixHashtags, content = "buy crypto now", createdAt = 1_700_000_010L)
        val ownTaggedNote = note("1b".repeat(32), myPk, tags = sixHashtags, content = "my tagged post", createdAt = 1_700_000_011L)

        eventRepo.addRelayFeedEvent(strangerBot)
        eventRepo.addRelayFeedEvent(ownTaggedNote)

        val ids = eventRepo.relayFeedSnapshot().map { it.id }
        assertEquals(listOf(ownTaggedNote.id), ids)
    }

    @Test
    fun `untrusted stranger burst is capped at two notes while own pubkey is uncapped`() {
        val (eventRepo, _, _) = setupRepos(wotEnabled = false, spamEnabled = false)

        for (i in 1..5) {
            eventRepo.addRelayFeedEvent(
                note("2$i".padEnd(64, '0'), strangerPk, content = "stranger post $i", createdAt = 1_700_000_000L + i)
            )
            eventRepo.addRelayFeedEvent(
                note("3$i".padEnd(64, '0'), myPk, content = "own post $i", createdAt = 1_700_000_010L + i)
            )
        }

        val snapshot = eventRepo.relayFeedSnapshot()
        assertEquals(2, snapshot.count { it.pubkey == strangerPk })
        assertEquals(5, snapshot.count { it.pubkey == myPk })
    }

    @Test
    fun `nspam cached score drops stranger relay notes and reposts and refilterSafety prunes existing items`() {
        val (eventRepo, safetyPrefs, _) = setupRepos(wotEnabled = false, spamEnabled = true)
        eventRepo.spamAuthorCache!!.put(strangerPk, score = 0.60f, noteCount = 1)

        val flaggedNote = note("4a".repeat(32), strangerPk, content = "gm", createdAt = 1_700_000_010L)
        val embeddedFlagged = note("4b".repeat(32), strangerPk, content = "free sats", createdAt = 1_700_000_009L)
        val flaggedRepost = note(
            id = "4c".repeat(32),
            pubkey = reposterInWotPk,
            kind = 6,
            content = embeddedFlagged.toJson(),
            createdAt = 1_700_000_011L
        )
        val unflaggedStranger2 = note("4d".repeat(32), stranger2Pk, content = "ordinary stranger note", createdAt = 1_700_000_012L)
        val trustedNote = note("4e".repeat(32), qualifiedPk, content = "qualified peer note", createdAt = 1_700_000_013L)

        eventRepo.addRelayFeedEvent(flaggedNote)
        eventRepo.addRelayFeedEvent(flaggedRepost)
        eventRepo.addRelayFeedEvent(unflaggedStranger2)
        eventRepo.addRelayFeedEvent(trustedNote)

        val beforeToggleIds = eventRepo.relayFeedSnapshot().map { it.id }
        assertTrue(flaggedNote.id !in beforeToggleIds)
        assertTrue(embeddedFlagged.id !in beforeToggleIds)
        assertEquals(listOf(trustedNote.id, unflaggedStranger2.id), beforeToggleIds)

        // Toggling WoT on immediately prunes already-inserted stranger notes via refilterSafety()
        safetyPrefs.setWotFilterEnabled(true)
        eventRepo.refilterSafety()

        val afterToggleIds = eventRepo.relayFeedSnapshot().map { it.id }
        assertEquals(listOf(trustedNote.id), afterToggleIds)
    }

    @Test
    fun `relayFeedWotOnly drops out-of-network relay notes even when global wotFilterEnabled is false`() {
        val (eventRepo, _, _) = setupRepos(wotEnabled = false, spamEnabled = true)
        eventRepo.relayFeedWotOnly = true

        val ownNote = note("5a".repeat(32), myPk, content = "own note", createdAt = 1_700_000_010L)
        val qualifiedNote = note("5b".repeat(32), qualifiedPk, content = "qualified peer note", createdAt = 1_700_000_009L)
        val strangerNote = note("5c".repeat(32), strangerPk, content = "stranger note", createdAt = 1_700_000_008L)

        eventRepo.addRelayFeedEvent(ownNote)
        eventRepo.addRelayFeedEvent(qualifiedNote)
        eventRepo.addRelayFeedEvent(strangerNote)

        assertEquals(listOf(ownNote.id, qualifiedNote.id), eventRepo.relayFeedSnapshot().map { it.id })

        // Disabling relayFeedWotOnly allows new stranger notes to enter
        eventRepo.relayFeedWotOnly = false
        val newStrangerNote = note("5d".repeat(32), stranger2Pk, content = "stranger 2 note", createdAt = 1_700_000_007L)
        eventRepo.addRelayFeedEvent(newStrangerNote)

        assertEquals(
            listOf(ownNote.id, qualifiedNote.id, newStrangerNote.id),
            eventRepo.relayFeedSnapshot().map { it.id }
        )
    }
}
