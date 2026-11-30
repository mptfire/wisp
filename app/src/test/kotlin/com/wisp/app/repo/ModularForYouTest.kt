package com.wisp.app.repo

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.NostrEvent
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
class ModularForYouTest {

    @Test
    fun `ForYouSource toggles persist in SafetyPreferences and filter events by source bucket including WoT-Zapped`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val myPk = "9".repeat(64)
        ctx.getSharedPreferences("wisp_safety_$myPk", Context.MODE_PRIVATE).edit().clear().commit()

        val prefs = SafetyPreferences(ctx, myPk)
        assertEquals(ForYouSource.entries.toSet(), prefs.forYouSources.value)

        prefs.toggleForYouSource(ForYouSource.TRENDING)
        assertFalse(prefs.isForYouSourceEnabled(ForYouSource.TRENDING))

        val reloaded = SafetyPreferences(ctx, myPk)
        assertFalse(reloaded.isForYouSourceEnabled(ForYouSource.TRENDING))
        assertTrue(reloaded.isForYouSourceEnabled(ForYouSource.WOT_ZAPPED))

        val contactRepo = Mockito.mock(ContactRepository::class.java)
        val followPk = "2".repeat(64)
        Mockito.`when`(contactRepo.isFollowing(followPk)).thenReturn(true)

        val eventRepo = EventRepository().apply {
            currentUserPubkey = myPk
            this.contactRepo = contactRepo
        }

        val followNote = NostrEvent("n1", followPk, 100, 1, emptyList(), "follow", "00".repeat(64))
        val trendingNote = NostrEvent("n2", "3".repeat(64), 101, 1, emptyList(), "trend", "00".repeat(64))
        val hashtagNote = NostrEvent("n3", "4".repeat(64), 102, 1, emptyList(), "#nostr", "00".repeat(64))
        val zappedNote = NostrEvent("n4", "5".repeat(64), 103, 1, emptyList(), "zapped post", "00".repeat(64))
        val repostedNote = NostrEvent("n5", "6".repeat(64), 104, 1, emptyList(), "reposted post", "00".repeat(64))

        eventRepo.tagForYouSource(followNote.id, ForYouSource.FOLLOWS)
        eventRepo.tagForYouSource(trendingNote.id, ForYouSource.TRENDING)
        eventRepo.tagForYouSource(hashtagNote.id, ForYouSource.HASHTAGS)
        eventRepo.tagForYouSource(zappedNote.id, ForYouSource.WOT_ZAPPED)
        eventRepo.tagForYouSource(repostedNote.id, ForYouSource.REPOSTS)

        val all = listOf(followNote, trendingNote, hashtagNote, zappedNote, repostedNote)

        val onlyZapped = eventRepo.filterForYouBySources(all, setOf(ForYouSource.WOT_ZAPPED), myPk)
        assertEquals(listOf("n4"), onlyZapped.map { it.id })

        val withoutTrending = eventRepo.filterForYouBySources(all, reloaded.forYouSources.value, myPk)
        assertEquals(listOf("n1", "n3", "n4", "n5"), withoutTrending.map { it.id })
    }
}
