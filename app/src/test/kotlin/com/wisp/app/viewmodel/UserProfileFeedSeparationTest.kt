package com.wisp.app.viewmodel

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class UserProfileFeedSeparationTest {

    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        KeyRepository.resetCacheForTest()
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        KeyRepository.resetCacheForTest()
    }

    @Test
    fun `Notes excludes reposts from others while Feed combines notes replies reposts and lazy reactions`() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val avatarDir = Files.createTempDirectory("avatars_profile").toFile()
        val profileRepo = ProfileRepository(app.getSharedPreferences("test_prof_sep", Context.MODE_PRIVATE), avatarDir)
        val eventRepo = EventRepository(profileRepo = profileRepo)
        val contactRepo = Mockito.mock(ContactRepository::class.java)
        val relayEvents = MutableSharedFlow<RelayEvent>(extraBufferCapacity = 32)
        val eoseSignals = MutableSharedFlow<String>(extraBufferCapacity = 16)
        val relayPool = Mockito.mock(RelayPool::class.java)
        Mockito.`when`(relayPool.relayEvents).thenReturn(relayEvents)
        Mockito.`when`(relayPool.eoseSignals).thenReturn(eoseSignals)

        val targetPk = "a".repeat(64)
        val otherPk = "b".repeat(64)

        val ownNote = NostrEvent(
            id = "11".repeat(32),
            pubkey = targetPk,
            created_at = 1000L,
            kind = 1,
            tags = emptyList(),
            content = "My root post",
            sig = "0".repeat(128)
        )
        val ownReply = NostrEvent(
            id = "22".repeat(32),
            pubkey = targetPk,
            created_at = 1500L,
            kind = 1,
            tags = listOf(listOf("e", "99".repeat(32), "", "reply")),
            content = "My reply",
            sig = "0".repeat(128)
        )
        val otherAuthorNote = NostrEvent(
            id = "33".repeat(32),
            pubkey = otherPk,
            created_at = 900L,
            kind = 1,
            tags = emptyList(),
            content = "Reposted stranger note",
            sig = "0".repeat(128)
        )
        val repostWrapper = NostrEvent(
            id = "44".repeat(32),
            pubkey = targetPk,
            created_at = 2000L,
            kind = 6,
            tags = listOf(listOf("e", otherAuthorNote.id), listOf("p", otherPk)),
            content = Json.encodeToString(otherAuthorNote),
            sig = "0".repeat(128)
        )
        val kind7Reaction = NostrEvent(
            id = "55".repeat(32),
            pubkey = targetPk,
            created_at = 2500L,
            kind = 7,
            tags = listOf(
                listOf("e", otherAuthorNote.id),
                listOf("emoji", "rocket", "https://cdn.example.com/rocket.png")
            ),
            content = ":rocket:",
            sig = "0".repeat(128)
        )

        val encPrefs = app.getSharedPreferences("test_enc_profile_sep", Context.MODE_PRIVATE)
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
        vm.loadProfile(targetPk, eventRepo, contactRepo, relayPool)

        relayEvents.emit(RelayEvent(ownNote, "wss://relay.example.com", "userposts"))
        relayEvents.emit(RelayEvent(ownReply, "wss://relay.example.com", "userposts"))
        relayEvents.emit(RelayEvent(repostWrapper, "wss://relay.example.com", "userposts"))

        // Notes tab must contain strictly authored root note (never stranger's repost)
        assertEquals(listOf(ownNote.id), vm.rootNotes.value.map { it.id })
        assertFalse(vm.rootNotes.value.any { it.id == otherAuthorNote.id })

        // Feed tab initially contains repost (ts 2000), reply (ts 1500), root note (ts 1000)
        assertEquals(listOf("repost-${otherAuthorNote.id}", "post-${ownReply.id}", "post-${ownNote.id}"),
            vm.feedEntries.value.map { it.key })

        // Lazy-load kind:7 reactions
        vm.loadFeedReactions()
        relayEvents.emit(RelayEvent(kind7Reaction, "wss://relay.example.com", "userreactions"))
        eoseSignals.emit("userreactions")

        val reactionEntry = vm.feedEntries.value.first() as ProfileFeedEntry.Reaction
        assertEquals("react-${kind7Reaction.id}", reactionEntry.key)
        assertEquals(":rocket:", reactionEntry.emoji)
        assertEquals("https://cdn.example.com/rocket.png", reactionEntry.emojiUrl)
        assertTrue(vm.feedEntries.value.any { (it as? ProfileFeedEntry.Post)?.event?.id == ownNote.id })
    }
}
