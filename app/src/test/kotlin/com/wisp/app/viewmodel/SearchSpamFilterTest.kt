package com.wisp.app.viewmodel

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.ml.NSpamClassifier
import com.wisp.app.ml.NSpamWeights
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ExtendedNetworkCache
import com.wisp.app.repo.ExtendedNetworkRepository
import com.wisp.app.repo.NetworkStats
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.repo.SafetyPreferences
import com.wisp.app.repo.SocialGraphDb
import com.wisp.app.repo.SpamAuthorCache
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SearchSpamFilterTest {

    private val myPk = "1".repeat(64)
    private val followedPk = "2".repeat(64)
    private val wotPk = "3".repeat(64)
    private val strangerPk = "4".repeat(64)
    private val stranger2Pk = "5".repeat(64)

    private fun setupEnv(): Triple<EventRepository, SafetyPreferences, ContactRepository> {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("wisp_safety_$myPk", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("wisp_extended_network_$myPk", Context.MODE_PRIVATE).edit().clear().commit()

        val cache = ExtendedNetworkCache(
            qualifiedPubkeys = setOf(wotPk),
            firstDegreePubkeys = setOf(myPk, followedPk),
            computedAtEpoch = System.currentTimeMillis() / 1000L,
            stats = NetworkStats(1, 1, 1, 1)
        )
        ctx.getSharedPreferences("wisp_extended_network_$myPk", Context.MODE_PRIVATE)
            .edit()
            .putString("cache", Json.encodeToString(cache))
            .commit()

        val contactRepo = Mockito.mock(ContactRepository::class.java)
        Mockito.`when`(contactRepo.isFollowing(Mockito.anyString())).thenReturn(false)
        Mockito.`when`(contactRepo.isFollowing(followedPk)).thenReturn(true)

        val extRepo = ExtendedNetworkRepository(
            context = ctx,
            contactRepo = contactRepo,
            muteRepo = Mockito.mock(com.wisp.app.repo.MuteRepository::class.java),
            relayListRepo = Mockito.mock(RelayListRepository::class.java),
            relayPool = Mockito.mock(RelayPool::class.java),
            subManager = Mockito.mock(SubscriptionManager::class.java),
            relayScoreBoard = Mockito.mock(RelayScoreBoard::class.java),
            pubkeyHex = myPk,
            socialGraphDb = Mockito.mock(SocialGraphDb::class.java)
        )

        val safetyPrefs = SafetyPreferences(ctx, myPk).apply {
            setWotFilterEnabled(false)
            setSpamFilterEnabled(true)
        }

        val eventRepo = EventRepository().apply {
            currentUserPubkey = myPk
            this.contactRepo = contactRepo
            this.safetyPrefs = safetyPrefs
            this.extendedNetworkRepo = extRepo
            this.spamAuthorCache = SpamAuthorCache()
            this.spamClassifier = NSpamClassifier(NSpamWeights.loadFromAssets(ctx))
        }
        return Triple(eventRepo, safetyPrefs, contactRepo)
    }

    private fun note(
        id: String,
        pubkey: String,
        content: String = "bitcoin lightning search test",
        tags: List<List<String>> = emptyList(),
        createdAt: Long = 1_700_000_000L
    ) = NostrEvent(
        id = id,
        pubkey = pubkey,
        created_at = createdAt,
        kind = 1,
        tags = tags,
        content = content,
        sig = "00".repeat(64)
    )

    @Test
    fun `default WoT filter drops strangers while wider search allows clean strangers but enforces spam and 2-note cap`() {
        val (eventRepo, _, _) = setupEnv()
        val parsed = SearchOperatorParser.parse("bitcoin")
        val seen = mutableSetOf<String>()
        val counts = mutableMapOf<String, Int>()

        val wotNote = note("a1".repeat(32), wotPk)
        val stranger1 = note("b1".repeat(32), strangerPk)
        val stranger2 = note("b2".repeat(32), strangerPk)
        val stranger3 = note("b3".repeat(32), strangerPk)
        val botTags = (1..7).map { listOf("t", "tag$it") }
        val hashtagBot = note("c1".repeat(32), stranger2Pk, tags = botTags)

        // Default WoT gate active: WoT accepted, stranger dropped
        assertTrue(SearchViewModel.tryAcceptNote(wotNote, parsed, emptySet(), eventRepo, null, wotOnly = true, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))
        assertFalse(SearchViewModel.tryAcceptNote(stranger1, parsed, emptySet(), eventRepo, null, wotOnly = true, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))

        // Wider search (wotOnly = false): accepts up to 2 clean notes from stranger, drops 3rd and drops >5 hashtag bot
        seen.clear()
        counts.clear()
        assertTrue(SearchViewModel.tryAcceptNote(stranger1, parsed, emptySet(), eventRepo, null, wotOnly = false, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))
        assertTrue(SearchViewModel.tryAcceptNote(stranger2, parsed, emptySet(), eventRepo, null, wotOnly = false, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))
        assertFalse(SearchViewModel.tryAcceptNote(stranger3, parsed, emptySet(), eventRepo, null, wotOnly = false, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))
        assertFalse(SearchViewModel.tryAcceptNote(hashtagBot, parsed, emptySet(), eventRepo, null, wotOnly = false, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))
    }

    @Test
    fun `nspam flagged stranger is dropped while explicit author scope and safelist exemptions pass`() {
        val (eventRepo, safetyPrefs, _) = setupEnv()
        val parsed = SearchOperatorParser.parse("airdrop")
        val seen = mutableSetOf<String>()
        val counts = mutableMapOf<String, Int>()

        // Seed cached spam score above out-of-WoT 0.5f threshold
        eventRepo.spamAuthorCache?.put(strangerPk, 0.92f, 1)
        val flaggedStranger = note("d1".repeat(32), strangerPk, content = "claim free airdrop now")

        assertFalse(SearchViewModel.acceptsPerson(strangerPk, eventRepo, null, wotOnly = false, ownPubkey = myPk))
        assertFalse(SearchViewModel.tryAcceptNote(flaggedStranger, parsed, emptySet(), eventRepo, null, wotOnly = false, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = seen, strangerNoteCounts = counts))

        // Explicit from: author query bypasses automatic spam/WoT drop
        val parsedFrom = SearchOperatorParser.parse("from:$strangerPk airdrop")
        assertTrue(SearchViewModel.tryAcceptNote(flaggedStranger, parsedFrom, setOf(strangerPk), eventRepo, null, wotOnly = false, explicitAuthorScope = true, ownPubkey = myPk, seenNoteIds = mutableSetOf(), strangerNoteCounts = mutableMapOf()))

        // Safelisted author is accepted in both people and notes
        safetyPrefs.addToSpamSafelist(strangerPk)
        assertTrue(SearchViewModel.acceptsPerson(strangerPk, eventRepo, null, wotOnly = false, ownPubkey = myPk))
        assertTrue(SearchViewModel.tryAcceptNote(flaggedStranger, parsed, emptySet(), eventRepo, null, wotOnly = false, explicitAuthorScope = false, ownPubkey = myPk, seenNoteIds = mutableSetOf(), strangerNoteCounts = mutableMapOf()))
    }
}
