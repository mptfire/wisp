package com.wisp.app.repo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.nostr.MuteList
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MuteRepositoryNip51Test {

    private class InMemoryPrefs : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST")
            (values[key] as? MutableSet<String>) ?: defValues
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
            override fun putStringSet(key: String, v: MutableSet<String>?) = also { pending[key] = v }
            override fun putInt(key: String, value: Int) = also { pending[key] = value }
            override fun putLong(key: String, value: Long) = also { pending[key] = value }
            override fun putFloat(key: String, value: Float) = also { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = also { pending[key] = value }
            override fun remove(key: String) = also { removed += key }
            override fun clear() = also { cleared = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (cleared) values.clear()
                removed.forEach { values.remove(it) }
                pending.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
            }
        }
    }

    private fun newRepo(): MuteRepository {
        val prefs = InMemoryPrefs()
        val ctx = Mockito.mock(Context::class.java)
        Mockito.`when`(ctx.getSharedPreferences(Mockito.anyString(), Mockito.anyInt())).thenReturn(prefs)
        return MuteRepository(ctx, "1".repeat(64))
    }

    private fun event(
        id: String = "e".repeat(64),
        pubkey: String = "2".repeat(64),
        kind: Int = 1,
        tags: List<List<String>> = emptyList(),
        content: String = ""
    ) = NostrEvent(
        id = id,
        pubkey = pubkey,
        created_at = 1_750_000_000L,
        kind = kind,
        tags = tags,
        content = content,
        sig = "0".repeat(128)
    )

    @Test
    fun parseMuteListPreservesHashtagsThreadsAndExtraTags() {
        val blockedPk = "a".repeat(64)
        val mutedThreadId = "b".repeat(64)
        val kind10000 = event(
            kind = Nip51.KIND_MUTE_LIST,
            tags = listOf(
                listOf("p", blockedPk),
                listOf("word", "Airdrop"),
                listOf("t", "Bitcoin"),
                listOf("e", mutedThreadId),
                listOf("r", "wss://relay.example.com")
            )
        )

        val parsed = Nip51.parseMuteList(kind10000)
        assertEquals(setOf(blockedPk), parsed.pubkeys)
        assertEquals(setOf("Airdrop"), parsed.words)
        assertEquals(setOf("bitcoin"), parsed.hashtags)
        assertEquals(setOf(mutedThreadId), parsed.threads)
        assertTrue(parsed.otherTags.contains(listOf("r", "wss://relay.example.com")))
    }

    @Test
    fun parsePrivateTagsFailsClosedOnCorruptJson() {
        assertNull(Nip51.parsePrivateTags("{not a json array"))
        assertNull(Nip51.parsePrivateTags("42"))
        val empty = Nip51.parsePrivateTags("[]")
        assertNotNull(empty)
        assertEquals(MuteList(), empty)
    }

    @Test
    fun buildMuteListContentRoundTripsHashtagsWordsThreadsAndExtras() {
        val blockedPk = "c".repeat(64)
        val threadId = "d".repeat(64)
        val json = Nip51.buildMuteListContent(
            blockedPubkeys = setOf(blockedPk),
            mutedWords = setOf("spamword", "#shitcoin"),
            mutedHashtags = setOf("crypto"),
            mutedThreads = setOf(threadId),
            extraTags = listOf(listOf("x", "custom"))
        )
        val reparsed = Nip51.parsePrivateTags(json)
        assertNotNull(reparsed)
        reparsed!!
        assertEquals(setOf(blockedPk), reparsed.pubkeys)
        assertEquals(setOf("spamword"), reparsed.words)
        assertEquals(setOf("shitcoin", "crypto"), reparsed.hashtags)
        assertEquals(setOf(threadId), reparsed.threads)
        assertTrue(reparsed.otherTags.contains(listOf("x", "custom")))
    }

    @Test
    fun isEventMutedHandlesInvisibleCharsHashtagsThreadsAndDecryptFailClosed() = runBlocking {
        val repo = newRepo()
        val blockedPk = "a".repeat(64)
        val mutedRoot = "f".repeat(64)

        val signer = Mockito.mock(NostrSigner::class.java)
        Mockito.`when`(signer.pubkeyHex).thenReturn("1".repeat(64))
        Mockito.`when`(signer.nip44Decrypt(Mockito.anyString(), Mockito.anyString()))
            .thenThrow(RuntimeException("bunker offline"))

        val encryptedEvent = event(
            kind = Nip51.KIND_MUTE_LIST,
            tags = listOf(
                listOf("p", blockedPk),
                listOf("word", "scamlink"),
                listOf("t", "airdrop"),
                listOf("e", mutedRoot),
                listOf("r", "wss://custom.example")
            ),
            content = "nip44-ciphertext"
        )
        // Seed local mute first, then verify decrypt failure merges public mutes while preserving local mutes and setting decryptFailed
        repo.addMutedWord("existingword")
        repo.loadFromEvent(encryptedEvent, signer)
        assertTrue(repo.decryptFailed)
        assertTrue(repo.isEventMuted(event(content = "contains existingword")))
        assertTrue(repo.isBlocked(blockedPk))
        assertTrue(repo.isEventMuted(event(content = "claim scamlink")))

        // Now decrypt succeeds on the same timestamp and applies private + public mute entries
        Mockito.doReturn("[[\"word\",\"hidden\"]]").`when`(signer).nip44Decrypt(Mockito.anyString(), Mockito.anyString())
        repo.loadFromEvent(encryptedEvent, signer)
        assertFalse(repo.decryptFailed)

        // Muted pubkey via isBlocked (including uppercase normalization)
        assertTrue(repo.isBlocked(blockedPk))
        assertTrue(repo.isBlocked(blockedPk.uppercase()))
        // Muted word obfuscated with zero-width & soft-hyphen chars + private decrypted word
        assertTrue(repo.isEventMuted(event(content = "claim sc\u200Bam\u00ADlink now")))
        assertTrue(repo.isEventMuted(event(content = "this contains hidden word")))
        // Muted hashtag via t tag & inline content
        assertTrue(repo.isEventMuted(event(tags = listOf(listOf("t", "AirDrop")), content = "news")))
        assertTrue(repo.isEventMuted(event(content = "big #airdrop coming")))
        // Muted thread via isThreadMuted
        assertTrue(repo.isThreadMuted(mutedRoot))
        // Clean event passes
        assertFalse(repo.isEventMuted(event(content = "ordinary nostr note")))
        // Non-standard public tag preserved
        assertTrue(repo.getPreservedPublicTags().contains(listOf("r", "wss://custom.example")))
    }

    @Test
    fun legacyNip04MuteListDecryptsAndMatchesTagsAndCase() = runBlocking {
        val repo = newRepo()
        val signer = Mockito.mock(NostrSigner::class.java)
        Mockito.`when`(signer.pubkeyHex).thenReturn("1".repeat(64))
        Mockito.`when`(signer.nip04Decrypt(Mockito.anyString(), Mockito.anyString()))
            .thenReturn("[[\"word\",\"Casino\"],[\"p\",\"${"A".repeat(64)}\"]]")

        val nip04Event = event(
            kind = Nip51.KIND_MUTE_LIST,
            tags = emptyList(),
            content = "ciphertextBase64?iv=ivBase64=="
        )
        repo.loadFromEvent(nip04Event, signer)
        assertFalse(repo.decryptFailed)
        assertTrue(repo.isBlocked("a".repeat(64)))
        assertTrue(repo.isEventMuted(event(tags = listOf(listOf("t", "casino")), content = "promo")))
        assertTrue(repo.isEventMuted(event(kind = 30023, tags = listOf(listOf("title", "Best Casino")), content = "article body")))

        // Trimmed & blank-guarded addMutedWord
        repo.addMutedWord("   ")
        repo.addMutedWord("  RugPull  ")
        assertTrue(repo.isEventMuted(event(content = "avoid this rugpull")))
    }

    @Test
    fun retryPendingDecryptRecoversWhenSignerBecomesAvailable() = runBlocking {
        val repo = newRepo()
        val publicBlocked = "b".repeat(64)
        val privateBlocked = "c".repeat(64)
        val encryptedEvent = event(
            kind = Nip51.KIND_MUTE_LIST,
            tags = listOf(listOf("p", publicBlocked)),
            content = "nip44-ciphertext"
        )

        // Initial load arrives before signer is attached
        repo.loadFromEvent(encryptedEvent)
        assertTrue(repo.decryptFailed)
        assertFalse(repo.hasLoadedRemote())
        assertTrue(repo.isBlocked(publicBlocked))
        assertFalse(repo.isBlocked(privateBlocked))

        // Signer arrives later and retries pending encrypted kind 10000
        val signer = Mockito.mock(NostrSigner::class.java)
        Mockito.`when`(signer.pubkeyHex).thenReturn("1".repeat(64))
        Mockito.`when`(signer.nip44Decrypt(Mockito.anyString(), Mockito.anyString()))
            .thenReturn("[[\"p\",\"$privateBlocked\"],[\"word\",\"scambot\"]]")

        assertTrue(repo.retryPendingDecrypt(signer))
        assertFalse(repo.decryptFailed)
        assertTrue(repo.hasLoadedRemote())
        assertTrue(repo.isBlocked(publicBlocked))
        assertTrue(repo.isBlocked(privateBlocked))
        assertTrue(repo.isEventMuted(event(content = "block scambot now")))
    }
}
