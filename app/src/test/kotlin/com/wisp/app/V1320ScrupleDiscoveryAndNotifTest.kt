package com.wisp.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.MetadataFetcher
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.repo.scruple.ScrupleBearerOutbox
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationTimeframe
import com.wisp.app.viewmodel.NotificationsViewModel
import com.wisp.app.viewmodel.ScrupleTipReceiver
import com.wisp.app.viewmodel.ScrupleWalletController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import money.scruple.ecash.Grains
import money.scruple.ecash.TokenInfo
import money.scruple.ecash.TokenLockInfo
import money.scruple.ecash.TokenNoteInfo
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
class V1320ScrupleDiscoveryAndNotifTest {

    private fun hex(seed: Int): String = seed.toString(16).padStart(64, '0')
    private fun sqisignPk(fill: Char): String = fill.toString().repeat(166)

    private fun fakeTokenInfo(
        fedId: String,
        amountGrains: Long,
        receiverPk: String,
        cm: String,
        locktime: Long = 0L,
        bearer: Boolean = false
    ): TokenInfo {
        val lock = if (bearer) TokenLockInfo.Bearer else TokenLockInfo.P2pk(receiverPk, locktime, "")
        val note = TokenNoteInfo(
            treeId = 1,
            leafIndex = 0L,
            amount = Grains.of(amountGrains),
            lock = lock,
            commitmentHex = cm,
            nullifierHex = ""
        )
        return TokenInfo(
            version = 1,
            suiteId = 1,
            federationId = fedId,
            gatewayUrl = "https://mint.example.invalid",
            memo = "",
            totalAmount = Grains.of(amountGrains),
            noteCount = 1,
            notes = listOf(note)
        )
    }

    @Test
    fun notificationRepositoryVerifiesScashTokenOfflineUsesDecodedAmountAndBlocksSpoofsAndReplays() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val me = hex(1)
        val sender = hex(2)
        val other = hex(3)
        val targetNoteId = hex(42)
        val fedId = hex(99)
        val mySqisignPk = sqisignPk('a')

        val repo = NotificationRepository(app, me)
        repo.clear(clearPersisted = true)
        repo.scrupleContextVerifier = { _, _, _ -> true }
        repo.scrupleBlake3 = { hex(777) }
        repo.scrupleTokenInspector = { tok ->
            when (tok) {
                "scashAAQ_valid_note" -> fakeTokenInfo(fedId, 10_000L, mySqisignPk, cm = hex(501))
                "scashAAQ_valid_profile" -> fakeTokenInfo(fedId, 25_000L, mySqisignPk, cm = hex(502))
                "scashAAQ_replayed_cm" -> fakeTokenInfo(fedId, 10_000L, mySqisignPk, cm = hex(501))
                "scashAAQ_refundable" -> fakeTokenInfo(fedId, 50_000L, mySqisignPk, cm = hex(503), locktime = 1_800_000_000L)
                "scashAAQ_bearer" -> fakeTokenInfo(fedId, 50_000L, mySqisignPk, cm = hex(504), bearer = true)
                "scashAAQ_wrong_fed" -> fakeTokenInfo(hex(999), 50_000L, mySqisignPk, cm = hex(505))
                else -> null
            }
        }

        // Valid note tip with spoofed high `amount` tag (999_999) -> must use decoded token amount (10_000)
        val noteTip = NostrEvent(
            id = hex(100),
            pubkey = sender,
            created_at = 1_798_500_000L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQ_valid_note",
                recipientPubkey = me,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 999_999L,
                targetEventId = targetNoteId
            ),
            content = "nice post!",
            sig = "0".repeat(128)
        )
        val profileTip = NostrEvent(
            id = hex(101),
            pubkey = sender,
            created_at = 1_798_500_050L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQ_valid_profile",
                recipientPubkey = me,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 25_000L
            ),
            content = "profile tip",
            sig = "0".repeat(128)
        )
        // Replayed commitment cm=hex(501) under a different event ID -> must be dropped
        val replayedTip = NostrEvent(
            id = hex(102),
            pubkey = sender,
            created_at = 1_798_500_055L,
            kind = NipScrupleTips.KIND,
            tags = NipScrupleTips.buildTags(
                token = "scashAAQ_replayed_cm",
                recipientPubkey = me,
                fedId = fedId,
                fedUrl = "https://mint.example.invalid",
                amountGrains = 10_000L
            ),
            content = "replay spam",
            sig = "0".repeat(128)
        )
        // Unparseable garbage token, refundable locktime>0, bearer token, wrong fed, wrong recipient, self-tip
        val badTips = listOf(
            NostrEvent(hex(103), sender, 1_798_500_060L, NipScrupleTips.KIND,
                NipScrupleTips.buildTags("scashAAQ_garbage", me, fedId, null, 999_999L), "fake", "0".repeat(128)),
            NostrEvent(hex(104), sender, 1_798_500_061L, NipScrupleTips.KIND,
                NipScrupleTips.buildTags("scashAAQ_refundable", me, fedId, null, 50_000L), "refundable", "0".repeat(128)),
            NostrEvent(hex(105), sender, 1_798_500_062L, NipScrupleTips.KIND,
                NipScrupleTips.buildTags("scashAAQ_bearer", me, fedId, null, 50_000L), "bearer", "0".repeat(128)),
            NostrEvent(hex(106), sender, 1_798_500_063L, NipScrupleTips.KIND,
                NipScrupleTips.buildTags("scashAAQ_wrong_fed", me, fedId, null, 50_000L), "wrongfed", "0".repeat(128)),
            NostrEvent(hex(107), sender, 1_798_500_064L, NipScrupleTips.KIND,
                NipScrupleTips.buildTags("scashAAQ_valid_profile", other, fedId, null, 25_000L), "other", "0".repeat(128)),
            NostrEvent(hex(108), me, 1_798_500_065L, NipScrupleTips.KIND,
                NipScrupleTips.buildTags("scashAAQ_valid_profile", me, fedId, null, 25_000L), "self", "0".repeat(128))
        )

        repo.addEvent(noteTip, me, source = "notif")
        repo.addEvent(profileTip, me, source = "notif")
        repo.addEvent(replayedTip, me, source = "notif")
        badTips.forEach { repo.addEvent(it, me, source = "notif") }
        repo.refreshSplits()

        val items = repo.flatNotifications.value
        assertEquals(2, items.size)

        val noteItem = items.first { it.id == "scruple:${noteTip.id}" }
        assertEquals(NotificationType.SCRUPLE_TIP, noteItem.type)
        assertEquals("Decoded token amount must override spoofed amount tag", 10_000L, noteItem.scrupleGrains)
        assertEquals(0L, noteItem.zapSats)
        assertEquals(targetNoteId, noteItem.referencedEventId)
        assertEquals(noteTip.id, noteItem.scrupleTipEventId)
        assertEquals("scashAAQ_valid_note", noteItem.scrupleToken)
        assertEquals(fedId, noteItem.scrupleFedId)
        assertEquals("https://mint.example.invalid", noteItem.scrupleFedUrl)
        assertEquals("nice post!", noteItem.zapMessage)

        val profileItem = items.first { it.id == "scruple:${profileTip.id}" }
        assertEquals(25_000L, profileItem.scrupleGrains)
        assertEquals("", profileItem.referencedEventId)
        assertEquals(profileTip.id, profileItem.scrupleTipEventId)

        assertEquals(NotificationFilter.ZAPS, NotificationsViewModel.filterForType(NotificationType.SCRUPLE_TIP))
        val summary = NotificationsViewModel.computeSummaryForItems(
            items = items,
            timeframe = NotificationTimeframe.ALL,
            nowSec = 1_798_500_100L
        )
        assertEquals(2, summary.zapCount)
        assertEquals(0L, summary.zapSats)
    }

    @Test
    fun scrupleTipReceiverRedeemTipRespectsTorNoWalletAndAlreadySpent() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val me = hex(11)
        val sender = hex(12)
        val tipEventId = hex(200)

        // 1. Tor active -> fail closed before touching wallet or mint
        val torBlockedRepo = ScrupleRepository(app, me, isTorActiveProvider = { true })
        val torReceiver = ScrupleTipReceiver(app, torBlockedRepo) { me }
        val torResult = torReceiver.redeemTip(
            eventId = tipEventId,
            token = "scashAAQ_any",
            senderPubkey = sender
        )
        assertTrue("Expected Failed under Tor, got $torResult", torResult is ScrupleTipReceiver.RedeemResult.Failed)
        assertFalse(torReceiver.isClaimed(tipEventId))

        // 2. Tor off, no local wallet -> NoWallet (guides user to Wallet screen)
        val noWalletRepo = ScrupleRepository(app, hex(13), isTorActiveProvider = { false })
        val noWalletReceiver = ScrupleTipReceiver(app, noWalletRepo) { hex(13) }
        val noWalletResult = noWalletReceiver.redeemTip(
            eventId = tipEventId,
            token = "scashAAQ_any",
            senderPubkey = sender
        )
        assertEquals(ScrupleTipReceiver.RedeemResult.NoWallet, noWalletResult)

        // 3. Mint reports note already spent on another device -> marks claimed & returns AlreadyRedeemed
        val fedId = hex(88)
        val mySqisignPk = sqisignPk('b')
        val mockRepo = Mockito.mock(ScrupleRepository::class.java)
        Mockito.`when`(mockRepo.isTorBlocked()).thenReturn(false)
        Mockito.`when`(mockRepo.isConnected).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(true))
        Mockito.`when`(mockRepo.sqisignPubkeyHex).thenReturn(mySqisignPk)
        Mockito.`when`(mockRepo.joinedFedIds).thenReturn(listOf(fedId))
        Mockito.`when`(mockRepo.inspectToken("scashAAQ_spent")).thenReturn(
            fakeTokenInfo(fedId, 1_000L, mySqisignPk, cm = hex(601))
        )
        Mockito.`when`(
            mockRepo.receive(
                token = eqStr("scashAAQ_spent"),
                isTip = Mockito.eq(true),
                tipperPubkey = Mockito.eq(sender),
                historyId = Mockito.eq("tip-rx:$tipEventId"),
                historyMemo = eqStr(""),
                timestampSec = Mockito.anyLong()
            )
        ).thenThrow(IllegalStateException("Note already spent on mint"))

        val spentReceiver = ScrupleTipReceiver(app, mockRepo) { hex(14) }
        val spentResult = spentReceiver.redeemTip(
            eventId = tipEventId,
            token = "scashAAQ_spent",
            senderPubkey = sender,
            fedId = fedId
        )
        assertEquals(ScrupleTipReceiver.RedeemResult.AlreadyRedeemed, spentResult)
        assertTrue("Already-spent tip must be marked claimed", spentReceiver.isClaimed(tipEventId))

        // 4. Unjoined federation -> Failed (must NOT lie with AlreadyRedeemed or mark claimed)
        val otherFedId = hex(89)
        val unjoinedTipId = hex(201)
        Mockito.`when`(mockRepo.inspectToken("scashAAQ_other_fed")).thenReturn(
            fakeTokenInfo(otherFedId, 500L, mySqisignPk, cm = hex(602))
        )
        val unjoinedResult = spentReceiver.redeemTip(
            eventId = unjoinedTipId,
            token = "scashAAQ_other_fed",
            senderPubkey = sender,
            fedId = otherFedId
        )
        assertTrue("Expected Failed for unjoined federation, got $unjoinedResult", unjoinedResult is ScrupleTipReceiver.RedeemResult.Failed)
        assertFalse("Unjoined-federation tip must remain unclaimed", spentReceiver.isClaimed(unjoinedTipId))

        // 5. Wrong SQIsign recipient key -> Failed (must NOT lie with AlreadyRedeemed or mark claimed)
        val mismatchTipId = hex(202)
        Mockito.`when`(mockRepo.inspectToken("scashAAQ_wrong_pk")).thenReturn(
            fakeTokenInfo(fedId, 500L, sqisignPk('c'), cm = hex(603))
        )
        val mismatchResult = spentReceiver.redeemTip(
            eventId = mismatchTipId,
            token = "scashAAQ_wrong_pk",
            senderPubkey = sender,
            fedId = fedId
        )
        assertTrue("Expected Failed for key mismatch, got $mismatchResult", mismatchResult is ScrupleTipReceiver.RedeemResult.Failed)
        assertFalse("Key-mismatch tip must remain unclaimed", spentReceiver.isClaimed(mismatchTipId))
    }

    @Test
    fun metadataFetcherRetriesScrupleConfigMissAfterTtlAndOnForce() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val relayPool = Mockito.mock(RelayPool::class.java)
        Mockito.`when`(relayPool.eoseSignals).thenReturn(MutableSharedFlow())
        val outboxRouter = Mockito.mock(OutboxRouter::class.java)
        val subManager = SubscriptionManager(relayPool)
        val profileRepo = ProfileRepository(app)
        val testJob = SupervisorJob()
        val fetcher = MetadataFetcher(
            relayPool = relayPool,
            outboxRouter = outboxRouter,
            subManager = subManager,
            profileRepo = profileRepo,
            eventRepo = Mockito.mock(EventRepository::class.java),
            scope = CoroutineScope(testJob + Dispatchers.Unconfined),
            processingContext = Dispatchers.Unconfined
        )

        val topRelayMessages = mutableListOf<String>()
        val ephemeralTargets = mutableListOf<String>()
        Mockito.`when`(relayPool.sendToTopRelays(anyStr(), Mockito.anyInt())).thenAnswer { inv ->
            topRelayMessages.add(inv.getArgument(0))
            1
        }
        Mockito.`when`(
            relayPool.sendToRelayOrEphemeral(
                anyStr(),
                anyStr(),
                Mockito.anyBoolean(),
                Mockito.anyBoolean(),
                Mockito.anyBoolean(),
                Mockito.anyBoolean()
            )
        ).thenAnswer { inv ->
            ephemeralTargets.add(inv.getArgument(0))
            true
        }

        val target = Keys.generate().pubkey.toHex()
        val batch = (1..79).map { hex(200 + it) } + target
        val t0 = 1_000_000L

        fetcher.requestScrupleConfigs(batch, nowMs = t0)
        assertEquals(1, topRelayMessages.size)
        assertTrue("Expected wss://relay.ditto.pub in discovery targets", "wss://relay.ditto.pub" in ephemeralTargets)
        assertTrue(
            "Expected canonical Fire Wisp relay in discovery targets",
            RelayConfig.CANONICAL_FIREWISP_RELAY in ephemeralTargets
        )

        // Within TTL window -> deduped (no second flush)
        fetcher.requestScrupleConfigs(batch, nowMs = t0 + 30_000L)
        assertEquals(1, topRelayMessages.size)

        // After TTL expiry -> retried cleanly without clearing app cache
        fetcher.requestScrupleConfigs(batch, nowMs = t0 + MetadataFetcher.SCRUPLE_CONFIG_RETRY_TTL_MS + 1L)
        assertEquals(2, topRelayMessages.size)

        // Explicit force=true bypasses TTL immediately
        fetcher.requestScrupleConfigs(batch, force = true, nowMs = t0 + MetadataFetcher.SCRUPLE_CONFIG_RETRY_TTL_MS + 2L)
        assertEquals(3, topRelayMessages.size)
        testJob.cancel()
    }

    @Test
    fun metadataOnlyRelayHelperStripsMetadataRelaysFromKind10022Tags() {
        assertTrue(RelayConfig.isMetadataOnlyRelay("wss://purplepag.es"))
        assertTrue(RelayConfig.isMetadataOnlyRelay("wss://purplepag.es/"))
        assertTrue(RelayConfig.isMetadataOnlyRelay("wss://indexer.coracle.social"))
        assertFalse(RelayConfig.isMetadataOnlyRelay("wss://relay.firewisp.de"))
        assertFalse(RelayConfig.isMetadataOnlyRelay("wss://relay.primal.net"))
        assertFalse(RelayConfig.isMetadataOnlyRelay("wss://relay.ditto.pub"))
    }

    @Test
    fun scrupleWalletControllerSurfacesInlineValidationErrorsToDialogCallbacks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mockRepo = Mockito.mock(ScrupleRepository::class.java)
        val mockRelayPool = Mockito.mock(RelayPool::class.java)
        Mockito.`when`(mockRepo.getLastPublishedProfileSignature()).thenReturn(null)
        Mockito.`when`(mockRepo.isValidL1Address("not-an-address")).thenReturn(false)
        Mockito.`when`(mockRepo.isValidL1Address("xsl1valid")).thenReturn(true)
        Mockito.`when`(mockRepo.extractToken("not-a-token")).thenReturn(null)

        val controller = ScrupleWalletController(app, mockRepo, mockRelayPool) { hex(55) }

        var depositErr: String? = null
        controller.requestDeposit(0L, onError = { depositErr = it })
        assertTrue("Deposit <=0 must invoke inline onError", !depositErr.isNullOrBlank())

        var withdrawAddrErr: String? = null
        controller.withdrawToL1("not-an-address", 100L, onError = { withdrawAddrErr = it })
        assertTrue("Invalid L1 address must invoke inline onError", !withdrawAddrErr.isNullOrBlank())

        var withdrawAmtErr: String? = null
        controller.withdrawToL1("xsl1valid", 0L, onError = { withdrawAmtErr = it })
        assertTrue("Withdraw <=0 must invoke inline onError", !withdrawAmtErr.isNullOrBlank())

        var sendErr: String? = null
        controller.sendBearerToken(0L, onError = { sendErr = it })
        assertTrue("Send <=0 must invoke inline onError", !sendErr.isNullOrBlank())

        var receiveErr: String? = null
        controller.receiveBearerToken("not-a-token", onError = { receiveErr = it })
        assertTrue("Invalid scashA token must invoke inline onError", !receiveErr.isNullOrBlank())

        controller.dispose()
    }

    @Test
    fun scrupleBearerOutboxPersistsIsolatesAccountsAndClearsByToken() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val acctA = hex(71)
        val acctB = hex(72)

        // Production default (no AndroidKeyStore in Robolectric) must fail closed without writing plaintext XML.
        val failClosedOutbox = ScrupleBearerOutbox(app)
        failClosedOutbox.reload(acctA)
        failClosedOutbox.record("scashAAQ_mem_only", 100L, "mem")
        assertEquals(1, failClosedOutbox.entries.value.size)
        assertEquals(
            "Production fallback must never write plaintext tokens to SharedPreferences",
            null,
            app.getSharedPreferences("wisp_scruple_bearer_outbox_$acctA", android.content.Context.MODE_PRIVATE)
                .getString("tokens_v1", null)
        )

        // With injected encrypted prefs stub, persistence + per-account isolation + token removal all work.
        val outbox = ScrupleBearerOutbox(app) { name ->
            app.getSharedPreferences("stub_enc_$name", android.content.Context.MODE_PRIVATE)
        }
        outbox.reload(acctA)
        outbox.clear()

        val e1 = outbox.record("scashAAQ_token_one", 500L, "coffee", createdAtSec = 1_798_500_000L)
        val e1Dup = outbox.record("scashAAQ_token_one", 500L, "coffee", createdAtSec = 1_798_500_001L)
        assertEquals(e1.id, e1Dup.id)
        outbox.record("scashAAQ_token_two", 250L, "tip", createdAtSec = 1_798_500_010L)
        assertEquals(2, outbox.entries.value.size)

        // Switching to acctB must isolate outbox completely
        outbox.reload(acctB)
        outbox.clear()
        assertEquals(0, outbox.entries.value.size)

        // Reloading acctA restores persisted entries
        outbox.reload(acctA)
        assertEquals(2, outbox.entries.value.size)

        // Reclaim / already-spent removal by token clears matching entry
        outbox.removeByToken("scashAAQ_token_one")
        assertEquals(1, outbox.entries.value.size)
        assertEquals("scashAAQ_token_two", outbox.entries.value.first().token)

        outbox.clear()
    }

    private fun anyStr(): String {
        Mockito.anyString()
        return ""
    }

    private fun eqStr(value: String): String {
        Mockito.eq(value)
        return value
    }
}
