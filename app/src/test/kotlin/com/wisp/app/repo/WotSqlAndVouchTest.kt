package com.wisp.app.repo

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.viewmodel.ThreadSortMode
import com.wisp.app.viewmodel.ThreadViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WotSqlAndVouchTest {

    private val myPk = "a".repeat(64)
    private val f1 = "1".repeat(64)
    private val f2 = "2".repeat(64)
    private val f3 = "3".repeat(64)
    private val peerHighVouch = "c".repeat(64)
    private val peerLowVouch = "d".repeat(64)

    @Test
    fun `SQLite v2 persists WoT cache and recomputeForMinVouches updates qualified set across thresholds`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.deleteDatabase("social_graph_$myPk.db")
        ctx.getSharedPreferences("wisp_safety_$myPk", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("wisp_extended_network_$myPk", Context.MODE_PRIVATE).edit().clear().commit()

        val db = SocialGraphDb(ctx, myPk)
        // peerHighVouch has 3 vouches (f1, f2, f3); peerLowVouch has 2 vouches (f1, f2)
        db.insertBatch(
            listOf(
                peerHighVouch to f1,
                peerHighVouch to f2,
                peerHighVouch to f3,
                peerLowVouch to f1,
                peerLowVouch to f2
            )
        )
        val initialCache = ExtendedNetworkCache(
            qualifiedPubkeys = setOf(peerHighVouch),
            firstDegreePubkeys = setOf(f1, f2, f3),
            computedAtEpoch = 1_700_000_000L,
            stats = NetworkStats(3, 2, 1, 2),
            relayUrls = listOf("wss://relay.damus.io")
        )
        db.saveWotCache(initialCache, mapOf(peerHighVouch to 3))

        val loaded = db.loadWotCache()
        assertNotNull(loaded)
        assertEquals(setOf(peerHighVouch), loaded!!.first.qualifiedPubkeys)
        assertEquals(3, loaded.second[peerHighVouch])

        val contactRepo = Mockito.mock(ContactRepository::class.java)
        val safetyPrefs = SafetyPreferences(ctx, myPk)
        assertEquals(3, safetyPrefs.wotMinVouches.value)

        val repo = ExtendedNetworkRepository(
            ctx,
            contactRepo,
            Mockito.mock(MuteRepository::class.java),
            Mockito.mock(RelayListRepository::class.java),
            Mockito.mock(RelayPool::class.java),
            Mockito.mock(SubscriptionManager::class.java),
            Mockito.mock(RelayScoreBoard::class.java),
            myPk,
            db,
            safetyPrefs
        )

        assertTrue(repo.isInQualifiedNetwork(peerHighVouch))
        assertEquals(3, repo.getVouchCount(peerHighVouch))

        // Lower minVouches to 2 -> peerLowVouch enters qualified WoT without network re-fetch
        repo.recomputeForMinVouches(2)
        assertTrue(repo.isInQualifiedNetwork(peerLowVouch))
        assertEquals(2, repo.getVouchCount(peerLowVouch))

        // Raise minVouches to 5 -> both drop out
        repo.recomputeForMinVouches(5)
        assertTrue(!repo.isInQualifiedNetwork(peerHighVouch))
        assertEquals(0, repo.cachedNetwork.value?.qualifiedPubkeys?.size)
    }

    @Test
    fun `thread sortReplies ranks OP and follows above higher-vouch WoT and chronological preserves timestamp order`() {
        fun ev(id: String, pk: String, ts: Long) = NostrEvent(id, pk, ts, 1, emptyList(), "hi", "00".repeat(64))

        val opPk = "0".repeat(64)
        val followPk = "1".repeat(64)
        val wot3Pk = "2".repeat(64)
        val wot5Pk = "3".repeat(64)
        val strangerPk = "4".repeat(64)

        val eStranger = ev("e1", strangerPk, 100)
        val eWot3 = ev("e2", wot3Pk, 200)
        val eWot5 = ev("e3", wot5Pk, 300)
        val eFollow = ev("e4", followPk, 400)
        val eOp = ev("e5", opPk, 500)

        val wotList = mutableListOf(eStranger, eWot3, eWot5, eFollow, eOp)
        ThreadViewModel.sortReplies(
            replies = wotList,
            sortMode = ThreadSortMode.WOT_FIRST,
            rootAuthorPubkey = opPk,
            currentUserPubkey = myPk,
            isFollowing = { it == followPk },
            isInQualifiedWot = { it == wot3Pk || it == wot5Pk },
            getVouchCount = { if (it == wot5Pk) 5 else 3 }
        )
        assertEquals(listOf("e5", "e4", "e3", "e2", "e1"), wotList.map { it.id })

        val chronoList = mutableListOf(eOp, eStranger, eFollow)
        ThreadViewModel.sortReplies(
            replies = chronoList,
            sortMode = ThreadSortMode.CHRONOLOGICAL,
            rootAuthorPubkey = opPk,
            currentUserPubkey = myPk,
            isFollowing = { it == followPk },
            isInQualifiedWot = { false },
            getVouchCount = { 0 }
        )
        assertEquals(listOf("e1", "e4", "e5"), chronoList.map { it.id })
    }
}
