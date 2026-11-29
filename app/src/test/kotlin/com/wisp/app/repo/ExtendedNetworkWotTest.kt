package com.wisp.app.repo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.ml.NSpamPreprocessor
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.relay.SubscriptionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ExtendedNetworkWotTest {

    private class EmptyPrefs : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = mutableMapOf<String, Any?>()
        override fun getString(key: String, defValue: String?): String? = defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = defValue
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float = defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
        override fun contains(key: String): Boolean = false
        override fun edit(): SharedPreferences.Editor = Mockito.mock(SharedPreferences.Editor::class.java)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @Test
    fun spamAuthorCacheUsesTieredRescoreThresholds() {
        val cache = SpamAuthorCache()
        val pk = "a".repeat(64)

        cache.put(pk, score = 0.85f, noteCount = 1)
        assertEquals(0.85f, cache.get(pk, currentNoteCount = 1)!!, 0.0001f)
        // Reaches FIRST_RESCORE (2): cache invalidates so author can be rescored with 2 notes
        assertNull(cache.get(pk, currentNoteCount = 2))

        cache.put(pk, score = 0.30f, noteCount = 2)
        assertEquals(0.30f, cache.get(pk, currentNoteCount = 4)!!, 0.0001f)
        // Reaches RESCORE_THRESHOLD (5): cache invalidates again
        assertNull(cache.get(pk, currentNoteCount = 5))

        cache.put(pk, score = 0.90f, noteCount = 5)
        assertEquals(0.90f, cache.get(pk, currentNoteCount = 10)!!, 0.0001f)
    }

    @Test
    fun nspamPreprocessorStripsExtendedInvisiblesAndFoldsHomoglyphs() {
        val sneaky = "Fr\u00ADee \u034F\u0410irdr\u043E\u0440 \u061C\u03B1\u03BF"
        val prepared = NSpamPreprocessor.preprocess(sneaky)

        assertEquals(3, prepared.zeroWidthN)
        assertEquals("free airdrop ao", prepared.text)
    }

    @Test
    fun extendedNetworkLiveFollowingOverridesUncachedWot() {
        val ctx = Mockito.mock(Context::class.java)
        Mockito.`when`(ctx.getSharedPreferences(Mockito.anyString(), Mockito.anyInt())).thenReturn(EmptyPrefs())

        val contactRepo = Mockito.mock(ContactRepository::class.java)
        val followedPk = "f".repeat(64)
        val strangerPk = "d".repeat(64)
        Mockito.`when`(contactRepo.isFollowing(followedPk)).thenReturn(true)
        Mockito.`when`(contactRepo.isFollowing(strangerPk)).thenReturn(false)

        val repo = ExtendedNetworkRepository(
            context = ctx,
            contactRepo = contactRepo,
            muteRepo = Mockito.mock(MuteRepository::class.java),
            relayListRepo = Mockito.mock(RelayListRepository::class.java),
            relayPool = Mockito.mock(RelayPool::class.java),
            subManager = Mockito.mock(SubscriptionManager::class.java),
            relayScoreBoard = Mockito.mock(RelayScoreBoard::class.java),
            pubkeyHex = "1".repeat(64),
            socialGraphDb = Mockito.mock(SocialGraphDb::class.java)
        )

        assertFalse(repo.hasCachedNetwork())
        assertTrue(repo.isInQualifiedNetwork(followedPk))
        assertFalse(repo.isInQualifiedNetwork(strangerPk))
    }
}
