package com.wisp.app.viewmodel

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.nostr.BunkerSignerException
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.repo.BookmarkSetRepository
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.CustomEmojiRepository
import com.wisp.app.repo.DeletedEventsRepository
import com.wisp.app.repo.DmRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.InterestRepository
import com.wisp.app.repo.ListRepository
import com.wisp.app.repo.MetadataFetcher
import com.wisp.app.repo.MuteRepository
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.PinRepository
import com.wisp.app.repo.PowPreferences
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.repo.WalletProvider
import com.wisp.app.repo.ZapSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SignerErrorHandlingTest {

    private class FailingSigner(
        private val failure: () -> Throwable
    ) : NostrSigner {
        override val pubkeyHex: String = "1".repeat(64)
        var emptyNip44EncryptCalls = 0

        override suspend fun signEvent(
            kind: Int,
            content: String,
            tags: List<List<String>>,
            createdAt: Long
        ): NostrEvent {
            throw failure()
        }

        override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String): String {
            if (plaintext.isEmpty()) emptyNip44EncryptCalls++
            throw failure()
        }

        override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String): String {
            throw failure()
        }
    }

    @Test
    fun socialActionsEmitActionErrorInsteadOfCrashingOnBunkerFailure() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val emitted = mutableListOf<String>()
        val keys = Keys.generate()
        val myPubkey = keys.pubkey.toHex()
        val contactRepo = ContactRepository(app, myPubkey)
        contactRepo.updateFromEvent(
            NostrEvent.create(
                privkey = keys.privkey,
                pubkey = keys.pubkey,
                kind = 3,
                content = "",
                tags = listOf(listOf("p", "a".repeat(64)))
            )
        )
        keys.wipe()

        val muteRepo = MuteRepository(app, myPubkey)
        val eventRepo = Mockito.mock(EventRepository::class.java)
        Mockito.`when`(eventRepo.getUserReactionEventId(Mockito.anyString(), Mockito.anyString(), Mockito.anyString()))
            .thenReturn(null)
        val pinRepo = PinRepository(app, myPubkey)
        val powPrefs = PowPreferences(app).apply { setReactionPowEnabled(false) }

        val signer = FailingSigner { BunkerSignerException("Bunker timed out waiting for sign_event") }
        val outboxRouter = Mockito.mock(OutboxRouter::class.java)
        Mockito.`when`(outboxRouter.getRelayHint(Mockito.anyString())).thenReturn("wss://relay.firewisp.de")
        val manager = SocialActionManager(
            relayPool = Mockito.mock(RelayPool::class.java),
            outboxRouter = outboxRouter,
            eventRepo = eventRepo,
            contactRepo = contactRepo,
            muteRepo = muteRepo,
            notifRepo = Mockito.mock(NotificationRepository::class.java),
            dmRepo = Mockito.mock(DmRepository::class.java),
            pinRepo = pinRepo,
            deletedEventsRepo = Mockito.mock(DeletedEventsRepository::class.java),
            getWalletProvider = { Mockito.mock(WalletProvider::class.java) },
            customEmojiRepo = Mockito.mock(CustomEmojiRepository::class.java),
            zapSender = Mockito.mock(ZapSender::class.java),
            powPrefs = powPrefs,
            interfacePrefs = Mockito.mock(com.wisp.app.repo.InterfacePreferences::class.java),
            relayListRepo = Mockito.mock(RelayListRepository::class.java),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            getSigner = { signer },
            getUserPubkey = { myPubkey },
            onError = { emitted.add(it) }
        )

        val sampleNote = NostrEvent(
            id = "e".repeat(64),
            pubkey = "2".repeat(64),
            created_at = 1_700_000_000L,
            kind = 1,
            tags = emptyList(),
            content = "hello",
            sig = "0".repeat(128)
        )

        manager.toggleFollow("3".repeat(64))
        manager.blockUser("4".repeat(64))
        manager.sendRepost(sampleNote)
        manager.toggleReaction(sampleNote, "+")
        manager.togglePin(sampleNote.id)
        manager.deleteEvent(sampleNote.id, 1)
        manager.publishPollVote(sampleNote.id, listOf("0"))

        assertEquals(7, emitted.size)
        assertTrue("Unexpected errors: $emitted", emitted.all { it.contains("Bunker timed out") })
    }

    @Test
    fun listCrudManagerGuardsAllActionsAndNeverSwallowsCancellation() {
        val errors = mutableListOf<String>()
        var currentFailure: () -> Throwable = { BunkerSignerException("Payload too large") }
        val signer = FailingSigner { currentFailure() }
        val listRepo = Mockito.mock(ListRepository::class.java)
        Mockito.`when`(listRepo.getList(Mockito.anyString(), Mockito.anyString())).thenReturn(null)
        val interestRepo = Mockito.mock(InterestRepository::class.java)
        Mockito.`when`(interestRepo.getSet(Mockito.anyString())).thenReturn(null)

        val manager = ListCrudManager(
            relayPool = Mockito.mock(RelayPool::class.java),
            subManager = Mockito.mock(SubscriptionManager::class.java),
            eventRepo = Mockito.mock(EventRepository::class.java),
            listRepo = listRepo,
            interestRepo = interestRepo,
            bookmarkSetRepo = Mockito.mock(BookmarkSetRepository::class.java),
            customEmojiRepo = Mockito.mock(CustomEmojiRepository::class.java),
            metadataFetcher = Mockito.mock(MetadataFetcher::class.java),
            outboxRouter = Mockito.mock(OutboxRouter::class.java),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            processingContext = Dispatchers.Unconfined,
            getSigner = { signer },
            getUserPubkey = { "1".repeat(64) },
            onError = { errors.add(it) }
        )

        manager.createList("Test", isPrivate = false)
        manager.deleteList("test")
        manager.createBookmarkSet("Saved", isPrivate = true)
        manager.followHashtag("nostr", "topics")
        manager.createInterestSet("dev")
        manager.deleteEmojiSet("emojis")

        assertEquals(6, errors.size)
        assertTrue(errors.all { it == "Payload too large" })

        // CancellationException must not be recorded as a user error
        currentFailure = { CancellationException("cancelled") }
        val beforeCount = errors.size
        manager.createList("Cancelled", isPrivate = false)
        assertEquals(beforeCount, errors.size)
    }

    @Test
    fun draftsDeleteDoesNotCallNip44EncryptWithEmptyStringAndEmitsOnFailure() {
        val app = RuntimeEnvironment.getApplication() as Application
        val vm = DraftsViewModel(app)
        val errors = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val job = scope.launch {
            vm.actionError.collect { errors.add(it) }
        }
        val signer = FailingSigner { BunkerSignerException("Bunker rejected sign_event") }

        vm.deleteDraft(
            dTag = "draft-1",
            relayPool = Mockito.mock(RelayPool::class.java),
            signer = signer,
            deletedEventsRepo = null
        )

        Thread.sleep(150)
        job.cancel()
        assertEquals(0, signer.emptyNip44EncryptCalls)
        assertFalse(errors.isEmpty())
    }

    @Test
    fun userProfileToggleFollowEmitsActionErrorOnBunkerFailure() {
        val app = RuntimeEnvironment.getApplication() as Application
        Mockito.mockConstruction(MasterKey.Builder::class.java) { builder, _ ->
            Mockito.`when`(builder.setKeyScheme(Mockito.any())).thenReturn(builder)
            Mockito.`when`(builder.build()).thenReturn(Mockito.mock(MasterKey::class.java))
        }.use {
            Mockito.mockStatic(EncryptedSharedPreferences::class.java).use { enc ->
                enc.`when`<SharedPreferences> {
                    EncryptedSharedPreferences.create(
                        Mockito.any<Context>(),
                        Mockito.anyString(),
                        Mockito.any<MasterKey>(),
                        Mockito.any<EncryptedSharedPreferences.PrefKeyEncryptionScheme>(),
                        Mockito.any<EncryptedSharedPreferences.PrefValueEncryptionScheme>()
                    )
                }.thenAnswer { inv ->
                    val name = inv.getArgument<String>(1)
                    app.getSharedPreferences("stub_enc_profile_$name", Context.MODE_PRIVATE)
                }

                val vm = UserProfileViewModel(app)
                val errors = mutableListOf<String>()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val job = scope.launch {
                    vm.actionError.collect { errors.add(it) }
                }
                val contactRepo = ContactRepository(app, "2".repeat(64))
                val signer = FailingSigner { BunkerSignerException("Bunker timed out waiting for sign_event") }

                vm.toggleFollow(contactRepo, Mockito.mock(RelayPool::class.java), signer)
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                job.cancel()

                assertEquals(listOf("Bunker timed out waiting for sign_event"), errors)
            }
        }
    }
}
