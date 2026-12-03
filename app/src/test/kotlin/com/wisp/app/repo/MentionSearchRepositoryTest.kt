package com.wisp.app.repo

import android.app.Application
import android.content.SharedPreferences
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayPool
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MentionSearchRepositoryTest {

    private class InMemoryPrefs : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") (values[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            private var cleared = false
            override fun putString(key: String, value: String?) = also { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = also { pending[key] = values }
            override fun putInt(key: String, value: Int) = also { pending[key] = value }
            override fun putLong(key: String, value: Long) = also { pending[key] = value }
            override fun putFloat(key: String, value: Float) = also { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = also { pending[key] = value }
            override fun remove(key: String) = also { removed += key }
            override fun clear() = also { cleared = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (cleared) values.clear()
                removed.forEach { values.remove(it) }
                pending.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
                pending.clear(); removed.clear(); cleared = false
            }
        }
    }

    private fun pubkey(index: Int): String = index.toString(16).padStart(64, '0')

    private fun seedProfile(repo: ProfileRepository, pubkey: String, name: String) {
        repo.updateFromEvent(
            NostrEvent(
                id = "e".repeat(64),
                pubkey = pubkey,
                created_at = 1_750_000_000L,
                kind = 0,
                tags = emptyList(),
                content = """{"name":"$name","display_name":"$name"}""",
                sig = "0".repeat(128)
            )
        )
    }

    @Test
    fun blankQueryFillsCandidatesPastUncachedFollows() = runTest {
        val avatarDir = Files.createTempDirectory("avatars").toFile()
        val profileRepo = ProfileRepository(InMemoryPrefs(), avatarDir)
        val contactRepo = Mockito.mock(ContactRepository::class.java)
        val relayPool = Mockito.mock(RelayPool::class.java)
        val keyRepo = Mockito.mock(KeyRepository::class.java)

        val follows = (1..8).map { Nip02.FollowEntry(pubkey(it)) }
        Mockito.`when`(contactRepo.getFollowList()).thenReturn(follows)

        // First 5 follows have no cached profile; last 3 do
        seedProfile(profileRepo, pubkey(6), "UserSix")
        seedProfile(profileRepo, pubkey(7), "UserSeven")
        seedProfile(profileRepo, pubkey(8), "UserEight")

        val searchRepo = MentionSearchRepository(profileRepo, contactRepo, relayPool, keyRepo)
        searchRepo.search("", this)

        val results = searchRepo.candidates.value
        assertEquals(listOf(pubkey(6), pubkey(7), pubkey(8)), results.map { it.profile.pubkey })
        assertTrue(results.all { it.isContact })
    }

    @Test
    fun blankQueryAndTextQueryPrioritizeStreamParticipantsOverContactsAndOthers() = runTest {
        val avatarDir = Files.createTempDirectory("avatars").toFile()
        val profileRepo = ProfileRepository(InMemoryPrefs(), avatarDir)
        val contactRepo = Mockito.mock(ContactRepository::class.java)
        val relayPool = Mockito.mock(RelayPool::class.java)
        val keyRepo = Mockito.mock(KeyRepository::class.java)

        val streamerPk = pubkey(100)
        val contactPk = pubkey(101)
        val otherPk = pubkey(102)

        seedProfile(profileRepo, streamerPk, "AliStreamer")
        seedProfile(profileRepo, contactPk, "AliceContact")
        seedProfile(profileRepo, otherPk, "AliciaOther")
        for (i in 1..10) {
            seedProfile(profileRepo, pubkey(i), "Buddy$i")
        }

        val followEntries = listOf(Nip02.FollowEntry(contactPk)) + (1..10).map { i -> Nip02.FollowEntry(pubkey(i)) }
        Mockito.`when`(contactRepo.getFollowList()).thenReturn(followEntries)

        val searchRepo = MentionSearchRepository(profileRepo, contactRepo, relayPool, keyRepo)

        // Blank query with priorityPubkeys puts streamer first and caps at 8
        searchRepo.search("", this, priorityPubkeys = listOf(streamerPk, contactPk))
        val blankResults = searchRepo.candidates.value
        assertEquals(8, blankResults.size)
        assertEquals(streamerPk, blankResults.first().profile.pubkey)
        assertFalse(blankResults.first().isContact)
        assertEquals(contactPk, blankResults[1].profile.pubkey)
        assertTrue(blankResults[1].isContact)

        // Non-blank query ranks priority > contact > other cached profile without duplicates
        searchRepo.search("ali", this, priorityPubkeys = listOf(streamerPk))
        val textResults = searchRepo.candidates.value
        assertEquals(listOf(streamerPk, contactPk, otherPk), textResults.map { it.profile.pubkey })
    }
}
