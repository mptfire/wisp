package com.wisp.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Nip46
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.RemoteSignerBridge
import com.wisp.app.nostr.ScrupleMintEntry
import com.wisp.app.repo.ScrupleBalanceUnit
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.repo.scruple.ScrupleTorBlockedException
import com.wisp.app.repo.scruple.ScrupleTx
import com.wisp.app.repo.scruple.ScrupleTxKind
import com.wisp.app.repo.scruple.buildRestoredTipTransactions
import com.wisp.app.repo.scruple.formatGrains
import com.wisp.app.repo.scruple.formatScruples
import com.wisp.app.repo.scruple.mergeRestoredTransactions
import com.wisp.app.repo.scruple.normalizeFederationUrl
import com.wisp.app.repo.scruple.normalizeMnemonicWords
import kotlinx.coroutines.test.runTest
import money.scruple.ecash.Grains
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1318ScrupleEcashTest {

    private val validSqisignPk = "a".repeat(166)
    private val validFedId = "b".repeat(64)
    private val validPubkey = "c".repeat(64)
    private val validSalt = "d".repeat(64)

    @Test
    fun kind10022ConfigEnforcesValidSqisignKeyAndHttpsMint() {
        val tags = NipScrupleTips.buildConfigTags(
            pubkey = validSqisignPk,
            mints = listOf(
                ScrupleMintEntry(validFedId, "https://scruple.grownostr.org/"),
                ScrupleMintEntry("e".repeat(64), "http://insecure.example.org")
            ),
            relays = listOf("wss://relay.firewisp.de/", "ws://cleartext.example.org")
        )
        assertTrue(tags.any { it == listOf("pubkey", validSqisignPk) })
        assertTrue(tags.any { it == listOf("mint", validFedId, "https://scruple.grownostr.org") })
        assertFalse("Cleartext http mint must be rejected", tags.any { it[0] == "mint" && it[2].startsWith("http://") })
        assertFalse("Cleartext ws relay must be rejected", tags.any { it[0] == "relay" && it[1].startsWith("ws://") })

        val event = NostrEvent(
            id = "1".repeat(64),
            pubkey = validPubkey,
            created_at = 1_700_000_000L,
            kind = NipScrupleTips.KIND_CONFIG,
            tags = tags,
            content = "",
            sig = "0".repeat(128)
        )
        val parsed = NipScrupleTips.parseConfig(event)
        assertNotNull(parsed)
        assertEquals(validSqisignPk, parsed!!.pubkey)
        assertEquals(1, parsed.mints.size)
        assertEquals(listOf("wss://relay.firewisp.de"), parsed.relays)
    }

    @Test
    fun kind9322TipTagRoundTripAndContextHashDeterminism() {
        val tags = NipScrupleTips.buildTags(
            token = "scashA_example_payload",
            recipientPubkey = validPubkey,
            fedId = validFedId,
            fedUrl = "https://scruple.grownostr.org/",
            amountGrains = 5000L,
            targetEventId = "2".repeat(64),
            salt = validSalt
        )
        val ev = NostrEvent(
            id = "3".repeat(64),
            pubkey = "4".repeat(64),
            created_at = 1_700_000_123L,
            kind = NipScrupleTips.KIND,
            tags = tags,
            content = "Great post!",
            sig = "0".repeat(128)
        )
        val tip = NipScrupleTips.parse(ev)
        assertNotNull(tip)
        assertEquals(5000L, tip!!.amountGrains)
        assertEquals(validFedId, tip.fedId)
        assertEquals(validSalt, tip.salt)
        assertEquals("Great post!", tip.message)

        val p1 = NipScrupleTips.buildContextHashPayload("4".repeat(64), validPubkey, "2".repeat(64), null)
        val p2 = NipScrupleTips.buildContextHashPayload("4".repeat(64), validPubkey, "2".repeat(64), null)
        assertTrue(p1.contentEquals(p2))
    }

    @Test
    fun scrupleRepositoryFailsClosedWhenTorIsActive() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = ScrupleRepository(
            context = ctx,
            pubkeyHex = validPubkey,
            isTorActiveProvider = { true }
        )
        assertTrue(repo.isTorBlocked())

        suspend fun assertTorBlocked(name: String, block: suspend () -> Unit) {
            try {
                block()
                fail("$name must fail closed with ScrupleTorBlockedException when Tor is active")
            } catch (_: ScrupleTorBlockedException) {
                // Expected fail-closed behavior.
            }
        }

        assertTorBlocked("joinFederation") { repo.joinFederation("https://scruple.grownostr.org") }
        assertTorBlocked("send") { repo.send(Grains.of(100L)) }
        assertTorBlocked("receive") { repo.receive("scashA_dummy") }
        assertTorBlocked("requestMintQuote") { repo.requestMintQuote(Grains.of(1000L)) }
        assertTorBlocked("melt") { repo.melt("xsl1dummy", Grains.of(1000L)) }
        assertTorBlocked("restoreFromMnemonic") { repo.restoreFromMnemonic("abandon ".repeat(24).trim()) }

        val checkErrors = repo.checkPendingDepositsNow(pollQuoteStates = true)
        assertTrue(checkErrors.any { it.contains("Tor", ignoreCase = true) })
    }

    @Test
    fun federationUrlAndMnemonicHelpersEnforceHygiene() {
        assertEquals("https://scruple.grownostr.org", normalizeFederationUrl("scruple.grownostr.org/"))
        assertNull(normalizeFederationUrl("http://scruple.grownostr.org"))
        assertNull(normalizeFederationUrl("https://localhost"))
        assertNull(normalizeFederationUrl("https://192.168.1.10"))
        assertNull(normalizeFederationUrl("https://user:pass@scruple.grownostr.org"))

        val words = normalizeMnemonicWords("1. Abandon, 2. Ability\n3) Able")
        assertEquals(listOf("abandon", "ability", "able"), words)

        assertEquals("1,000 grains", formatGrains(1_000L))
        assertEquals("1.5", formatScruples(150_000_000L, java.util.Locale.US))
        assertEquals(ScrupleBalanceUnit.SCRUPLES, ScrupleBalanceUnit.GRAINS.next())
    }

    @Test
    fun mergeRestoredTransactionsDeduplicatesCleanly() {
        val existing = listOf(
            ScrupleTx(
                id = "tip-rx:abc",
                kind = ScrupleTxKind.TIP_RECEIVED,
                amountGrains = 500L,
                timestampSec = 1000L,
                federationId = validFedId,
                counterpartyPubkey = validPubkey
            )
        )
        val restored = listOf(
            ScrupleTx(
                id = "restored-note:$validFedId:0:1",
                kind = ScrupleTxKind.RESTORED,
                amountGrains = 500L,
                timestampSec = 0L,
                federationId = validFedId
            )
        )
        val (merged, added) = mergeRestoredTransactions(existing, restored)
        assertEquals(1, merged.size)
        assertEquals(0, added)
    }

    @Test
    fun buildRestoredTipTransactionsReconstructsSentAndReceivedTips() {
        val otherPubkey = "f".repeat(64)
        val salt = "9".repeat(64)
        val rxTip = NipScrupleTips.ScrupleTip(
            eventId = "1".repeat(64),
            senderPubkey = otherPubkey,
            createdAt = 1_700_000_100L,
            token = "scashA_rx_token",
            recipientPubkey = validPubkey,
            fedId = validFedId,
            fedUrl = "https://scruple.grownostr.org",
            amountGrains = 10_000L,
            targetEventId = null,
            targetATag = null,
            targetKind = null,
            message = "nice post",
            salt = salt
        )
        val txTip = NipScrupleTips.ScrupleTip(
            eventId = "2".repeat(64),
            senderPubkey = validPubkey,
            createdAt = 1_700_000_200L,
            token = "scashA_tx_token",
            recipientPubkey = otherPubkey,
            fedId = validFedId,
            fedUrl = "https://scruple.grownostr.org",
            amountGrains = 5_000L,
            targetEventId = null,
            targetATag = null,
            targetKind = null,
            message = "sent from another client",
            salt = salt
        )
        val fakeNoteRx = money.scruple.ecash.TokenNoteInfo(
            treeId = 1,
            leafIndex = 0L,
            amount = Grains.of(10_000L),
            lock = money.scruple.ecash.TokenLockInfo.P2pk(validSqisignPk, 0L, ""),
            commitmentHex = "",
            nullifierHex = ""
        )
        val fakeNoteTx = money.scruple.ecash.TokenNoteInfo(
            treeId = 1,
            leafIndex = 1L,
            amount = Grains.of(5_000L),
            lock = money.scruple.ecash.TokenLockInfo.P2pk("e".repeat(166), 0L, ""),
            commitmentHex = "",
            nullifierHex = ""
        )
        val restored = buildRestoredTipTransactions(
            tips = listOf(rxTip, txTip),
            myNostrPubkey = validPubkey,
            restoredSqisignPkHex = validSqisignPk,
            joinedFedIds = setOf(validFedId),
            includeSentTips = true,
            inspectToken = { tok ->
                when (tok) {
                    "scashA_rx_token" -> money.scruple.ecash.TokenInfo(
                        version = 1,
                        suiteId = 1,
                        federationId = validFedId,
                        gatewayUrl = "https://scruple.grownostr.org",
                        memo = "",
                        totalAmount = Grains.of(10_000L),
                        noteCount = 1,
                        notes = listOf(fakeNoteRx)
                    )
                    "scashA_tx_token" -> money.scruple.ecash.TokenInfo(
                        version = 1,
                        suiteId = 1,
                        federationId = validFedId,
                        gatewayUrl = "https://scruple.grownostr.org",
                        memo = "",
                        totalAmount = Grains.of(5_000L),
                        noteCount = 1,
                        notes = listOf(fakeNoteTx)
                    )
                    else -> null
                }
            },
            contextVerifier = { _, _, _ -> true },
            blake3Fn = { "0".repeat(64) },
            swapFeeGrains = { 100L }
        )
        assertEquals(2, restored.size)
        assertEquals(ScrupleTxKind.TIP_SENT, restored[0].kind)
        assertEquals(5_000L, restored[0].amountGrains)
        assertEquals(otherPubkey, restored[0].counterpartyPubkey)
        assertEquals(ScrupleTxKind.TIP_RECEIVED, restored[1].kind)
        assertEquals(9_900L, restored[1].amountGrains)
        assertEquals(otherPubkey, restored[1].counterpartyPubkey)
    }

    @Test
    fun signerDefaultPermissionsIncludeScrupleTipKinds() {
        assertTrue(Nip46.DEFAULT_PERMISSIONS.contains("sign_event:9322,"))
        assertTrue(Nip46.DEFAULT_PERMISSIONS.contains("sign_event:10022,"))
        assertTrue(RemoteSignerBridge.DEFAULT_PERMISSIONS.contains("\"kind\":9322"))
        assertTrue(RemoteSignerBridge.DEFAULT_PERMISSIONS.contains("\"kind\":10022"))
    }
}
