package com.wisp.app.repo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.ExternalSignerProtocol
import com.wisp.app.nostr.InstalledSignerApp
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.QueryRelaysResult
import com.wisp.app.relay.RelayEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.ui.screen.partitionSplashSigners
import com.wisp.app.viewmodel.computeFeedSinceTimestamp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1311RepoHardeningTest {

    @After
    fun tearDown() {
        KeyRepository.resetCacheForTest()
    }

    @Test
    fun `KeyRepository caches EncryptedSharedPreferences per applicationContext and resets via resetCacheForTest`() {
        KeyRepository.resetCacheForTest()
        val app = RuntimeEnvironment.getApplication() as Application
        val createCalls = AtomicInteger(0)
        Mockito.mockConstruction(MasterKey.Builder::class.java) { builder, _ ->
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
                }.thenAnswer {
                    createCalls.incrementAndGet()
                    app.getSharedPreferences("stub_enc_prefs_cache", Context.MODE_PRIVATE)
                }

                KeyRepository(app)
                KeyRepository(app)
                KeyRepository(app)
                assertEquals(1, createCalls.get())

                KeyRepository.resetCacheForTest()
                KeyRepository(app)
                assertEquals(2, createCalls.get())
            }
        }
    }

    @Test
    fun `SafetyPreferences migrates wotFilterNotificationsEnabled from wotFilterEnabled and splits toggles`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val pk = "b".repeat(64)
        val rawPrefs = ctx.getSharedPreferences("wisp_safety_$pk", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().putBoolean("wot_filter_enabled", true).commit()

        val safetyPrefs = SafetyPreferences(ctx, pk)
        assertTrue(safetyPrefs.wotFilterEnabled.value)
        assertTrue(safetyPrefs.wotFilterNotificationsEnabled.value)

        // Turning off Feeds WoT must NOT disable Notifications WoT
        safetyPrefs.setWotFilterEnabled(false)
        assertFalse(safetyPrefs.wotFilterEnabled.value)
        assertTrue(safetyPrefs.wotFilterNotificationsEnabled.value)

        // Independent toggle on Notifications WoT persists across reloads
        safetyPrefs.setWotFilterNotificationsEnabled(false)
        safetyPrefs.setWotFilterEnabled(true)
        safetyPrefs.reload(pk)
        assertTrue(safetyPrefs.wotFilterEnabled.value)
        assertFalse(safetyPrefs.wotFilterNotificationsEnabled.value)
    }

    @Test
    fun `SocialGraphDb replaceAllAtomically replaces edges and cache atomically`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val pk = "c".repeat(64)
        ctx.deleteDatabase("social_graph_$pk.db")
        val db = SocialGraphDb(ctx, pk)

        val f1 = "1".repeat(64)
        val f2 = "2".repeat(64)
        val oldTarget = "3".repeat(64)
        val newTarget = "4".repeat(64)

        db.insertBatch(listOf(oldTarget to f1))
        db.saveWotCache(
            ExtendedNetworkCache(setOf(oldTarget), setOf(f1), 1000L, NetworkStats(1, 1, 1, 1)),
            mapOf(oldTarget to 1)
        )

        val newCache = ExtendedNetworkCache(setOf(newTarget), setOf(f1, f2), 2000L, NetworkStats(2, 1, 1, 1))
        db.replaceAllAtomically(
            followedByRows = listOf(newTarget to f1, newTarget to f2),
            cache = newCache,
            vouchCounts = mapOf(newTarget to 2)
        )

        assertTrue(db.getFollowers(oldTarget).isEmpty())
        assertEquals(setOf(f1, f2), db.getFollowers(newTarget).toSet())
        val loaded = db.loadWotCache()!!
        assertEquals(setOf(newTarget), loaded.first.qualifiedPubkeys)
        assertEquals(2000L, loaded.first.computedAtEpoch)
        assertEquals(2, loaded.second[newTarget])
    }

    @Test
    fun `LiveStreamRepository addReaction stores only https emojiUrl`() {
        val repo = LiveStreamRepository()
        val host = "a".repeat(64)
        val aTag = "30311:$host:stream1"
        repo.setCurrentStream(aTag)
        val chatEvent = NostrEvent(
            id = "e1".repeat(32),
            pubkey = "d".repeat(64),
            created_at = 1700000000L,
            kind = 1311,
            tags = listOf(listOf("a", aTag)),
            content = "gm",
            sig = "0".repeat(128)
        )
        repo.addChatMessage(chatEvent)

        val r1 = "1".repeat(64)
        val r2 = "2".repeat(64)
        repo.addReaction(aTag, chatEvent.id, r1, ":fire:", "https://cdn.example.com/fire.png")
        repo.addReaction(aTag, chatEvent.id, r2, ":evil:", "http://127.0.0.1/evil.png")

        val msg = repo.currentChatMessages.value.single()
        assertEquals("https://cdn.example.com/fire.png", msg.reactionEmojiTags[":fire:"])
        assertNull(msg.reactionEmojiTags[":evil:"])
    }

    @Test
    fun `MentionSearchRepository caches relay kind-0 hits in ProfileRepository`() = runBlocking {
        val avatarDir = Files.createTempDirectory("avatars_mention").toFile()
        val profileRepo = Mockito.spy(ProfileRepository(
            ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("test_prof", Context.MODE_PRIVATE),
            avatarDir
        ))
        val contactRepo = Mockito.mock(ContactRepository::class.java)
        Mockito.`when`(contactRepo.getFollowList()).thenReturn(emptyList())
        val keyRepo = Mockito.mock(KeyRepository::class.java)
        Mockito.`when`(keyRepo.getSearchRelays()).thenReturn(listOf("wss://relay.nos.social"))

        val hitPk = "f".repeat(64)
        val kind0Event = NostrEvent(
            id = "e".repeat(64),
            pubkey = hitPk,
            created_at = 1700000000L,
            kind = 0,
            tags = emptyList(),
            content = """{"name":"satoshi","display_name":"Satoshi"}""",
            sig = "0".repeat(128)
        )
        val relayPool = Mockito.mock(RelayPool::class.java)
        Mockito.doAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val onEvent = inv.arguments[5] as (suspend (RelayEvent) -> Unit)
            runBlocking {
                onEvent(RelayEvent(kind0Event, "wss://relay.nos.social", inv.arguments[1] as String))
            }
            QueryRelaysResult(1, 1, 1, 0, 0)
        }.`when`(relayPool).queryRelays(
            Mockito.anyList(),
            Mockito.anyString(),
            Mockito.anyList(),
            Mockito.anyLong(),
            Mockito.anyBoolean(),
            anyLambda()
        )

        val searchRepo = MentionSearchRepository(profileRepo, contactRepo, relayPool, keyRepo)
        searchRepo.search("sato", this)

        Mockito.verify(profileRepo, Mockito.timeout(2000)).updateFromEvent(kind0Event)
        val deadline = System.currentTimeMillis() + 2_000L
        while (profileRepo.get(hitPk) == null && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(10)
        }
        assertEquals("Satoshi", profileRepo.get(hitPk)?.displayString)
    }

    @Test
    fun `partitionSplashSigners always hoists Amber and NIP-46 primary and keeps up to two generic fallbacks`() {
        val amber = InstalledSignerApp("com.greenart7c3.nostrsigner", "Amber", ExternalSignerProtocol.NIP55)
        val nip46Signer = InstalledSignerApp("com.vitorpamplona.amethyst", "BunkerApp", ExternalSignerProtocol.NIP46)
        val poster = InstalledSignerApp("place.poster.app", "Poster", ExternalSignerProtocol.NIP55)
        val chan = InstalledSignerApp("place.poster.chan", "PosterChan", ExternalSignerProtocol.NIP55)

        val (featured, others) = partitionSplashSigners(listOf(nip46Signer, amber, poster, chan))
        assertEquals(listOf(amber, nip46Signer), featured)
        assertEquals(listOf(poster, chan), others)

        val third = InstalledSignerApp("com.example.signer", "Third", ExternalSignerProtocol.NIP55)
        val (fallbackFeatured, fallbackOthers) = partitionSplashSigners(listOf(poster, chan, third))
        assertEquals(listOf(poster, chan), fallbackFeatured)
        assertEquals(listOf(third), fallbackOthers)
    }

    @Test
    fun `computeFeedSinceTimestamp ignores stale savedFeedTs when cache is empty`() {
        val now = 1_750_000_000L
        val window = 86_400L // 24h
        val recentSaved = now - 10L

        assertEquals(
            now - window,
            computeFeedSinceTimestamp(now, window, recentSaved, hasCachedEvents = false)
        )
        assertEquals(
            recentSaved - 300L,
            computeFeedSinceTimestamp(now, window, recentSaved, hasCachedEvents = true)
        )
    }

    private fun anyLambda(): suspend (RelayEvent) -> Unit {
        Mockito.any<suspend (RelayEvent) -> Unit>()
        return {}
    }
}
