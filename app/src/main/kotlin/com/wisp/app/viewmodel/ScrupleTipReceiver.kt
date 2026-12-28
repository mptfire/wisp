package com.wisp.app.viewmodel

import android.content.Context
import android.util.Log
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.repo.scruple.ScrupleTorBlockedException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Receives, auto-claims (when wallet is open and Tor is off), and manually redeems
 * Scruple Tips (`kind:9322`) addressed to the active account.
 */
class ScrupleTipReceiver(
    context: Context,
    private val scrupleRepo: ScrupleRepository,
    private val getUserPubkey: () -> String?
) {
    companion object {
        private const val PREFS_BASE = "wisp_scruple_mainnet_claimed_"
        private const val KEY_CLAIMED = "claimed_notes"
        private const val KEY_CLAIMED_EVENTS = "claimed_events"
    }

    private val appContext = context.applicationContext

    data class ClaimedTip(
        val amountGrains: Long,
        val senderPubkey: String,
        val tipEventId: String,
        val targetEventId: String?
    )

    sealed class RedeemResult {
        data class Redeemed(val amountGrains: Long) : RedeemResult()
        data object AlreadyRedeemed : RedeemResult()
        data object NoWallet : RedeemResult()
        data class Failed(val message: String) : RedeemResult()
    }

    private val _claimed = MutableSharedFlow<ClaimedTip>(extraBufferCapacity = 16)
    val claimed: SharedFlow<ClaimedTip> = _claimed

    private val _claimedEventIds = MutableStateFlow<Set<String>>(
        getUserPubkey()?.let { readClaimedEvents(it) } ?: emptySet()
    )
    val claimedEventIds: StateFlow<Set<String>> = _claimedEventIds.asStateFlow()

    private val _claimingEventIds = MutableStateFlow<Set<String>>(emptySet())
    val claimingEventIds: StateFlow<Set<String>> = _claimingEventIds.asStateFlow()

    private val mutex = Mutex()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun reload(pubkeyHex: String?) {
        _claimingEventIds.value = emptySet()
        _claimedEventIds.value = pubkeyHex?.let { readClaimedEvents(it) } ?: emptySet()
    }

    fun isClaimed(eventId: String): Boolean = eventId in _claimedEventIds.value

    suspend fun handleTipEvent(event: NostrEvent) {
        if (event.kind != NipScrupleTips.KIND) return
        if (!scrupleRepo.isConnected.value || scrupleRepo.isTorBlocked()) return
        val myPubkey = getUserPubkey() ?: return
        val tip = NipScrupleTips.parse(event) ?: return
        if (!tip.recipientPubkey.equals(myPubkey, ignoreCase = true)) return
        if (!inFlight.add(event.id)) return
        _claimingEventIds.update { it + event.id }
        try {
            claimTipInternal(tip, myPubkey)
        } catch (_: ScrupleTorBlockedException) {
            // Fail-closed under Tor; leave unclaimed for manual redemption later.
        } catch (e: Exception) {
            val lower = (e.message ?: "").lowercase()
            if ("already" in lower && ("spent" in lower || "claimed" in lower || "redeemed" in lower)) {
                mutex.withLock { markEventClaimedLocked(myPubkey, event.id) }
            } else {
                Log.w("ScrupleTips", "Auto-claim failed for ${event.id.take(8)}: ${e.message}")
            }
        } finally {
            _claimingEventIds.update { it - event.id }
            inFlight.remove(event.id)
        }
    }

    suspend fun redeemTip(
        eventId: String,
        token: String,
        senderPubkey: String,
        fedId: String? = null,
        fedUrl: String? = null,
        targetEventId: String? = null,
        salt: String? = null
    ): RedeemResult {
        val myPubkey = getUserPubkey() ?: return RedeemResult.Failed("Not signed in")
        if (scrupleRepo.isTorBlocked()) {
            return RedeemResult.Failed(ScrupleTorBlockedException().message!!)
        }
        if (eventId in readClaimedEvents(myPubkey)) {
            _claimedEventIds.update { it + eventId }
            return RedeemResult.AlreadyRedeemed
        }
        if (!scrupleRepo.isConnected.value) {
            if (!scrupleRepo.hasWallet()) return RedeemResult.NoWallet
            runCatching { scrupleRepo.openExistingOnly() }
            if (!scrupleRepo.isConnected.value) return RedeemResult.NoWallet
        }
        if (!inFlight.add(eventId)) return RedeemResult.Failed("Claim already in progress")
        _claimingEventIds.update { it + eventId }
        return try {
            val tip = NipScrupleTips.ScrupleTip(
                eventId = eventId,
                senderPubkey = senderPubkey.lowercase(),
                createdAt = System.currentTimeMillis() / 1000L,
                token = token,
                recipientPubkey = myPubkey.lowercase(),
                fedId = fedId?.lowercase() ?: scrupleRepo.inspectToken(token)?.federationId?.lowercase().orEmpty(),
                fedUrl = fedUrl?.takeIf { NipScrupleTips.isValidPublicMintUrl(it) },
                amountGrains = null,
                targetEventId = targetEventId,
                targetATag = null,
                targetKind = null,
                message = "",
                salt = salt?.trim()?.lowercase()?.takeIf { it.length == 64 }
            )
            val amount = claimTipInternal(tip, myPubkey)
            if (amount != null) RedeemResult.Redeemed(amount)
            else RedeemResult.AlreadyRedeemed
        } catch (e: Exception) {
            RedeemResult.Failed(e.message ?: "Could not redeem tip")
        } finally {
            _claimingEventIds.update { it - eventId }
            inFlight.remove(eventId)
        }
    }

    private suspend fun claimTipInternal(tip: NipScrupleTips.ScrupleTip, myPubkey: String): Long? {
        val mySqisignPk = scrupleRepo.sqisignPubkeyHex ?: return null
        val joinedFeds = scrupleRepo.joinedFedIds.map { it.lowercase() }.toSet()
        val info = scrupleRepo.inspectToken(tip.token) ?: return null
        val valid = NipScrupleTips.validateForRecipient(
            tip = tip,
            info = info,
            recipientScruplePk = mySqisignPk,
            acceptedFedIds = joinedFeds,
            contextVerifier = money.scruple.ecash.ScrupleToken::verifyContext
        ) ?: return null
        val claimKeys = NipScrupleTips.claimKeys(tip.fedId, valid)
        val alreadyClaimed = mutex.withLock {
            val prev = readClaimed(myPubkey)
            claimKeys.isNotEmpty() && claimKeys.all { it in prev }
        }
        if (alreadyClaimed) {
            mutex.withLock { markEventClaimedLocked(myPubkey, tip.eventId) }
            return null
        }

        val receipt = scrupleRepo.receive(
            token = tip.token,
            isTip = true,
            tipperPubkey = tip.senderPubkey,
            historyId = "tip-rx:${tip.eventId.lowercase()}",
            historyMemo = tip.message.trim(),
            timestampSec = tip.createdAt
        )
        val receivedGrains = receipt.note.amount.value
        mutex.withLock {
            val updated = readClaimed(myPubkey).toMutableSet().apply { addAll(claimKeys) }
            writeClaimed(myPubkey, updated)
            markEventClaimedLocked(myPubkey, tip.eventId)
        }
        _claimed.tryEmit(
            ClaimedTip(
                amountGrains = receivedGrains,
                senderPubkey = tip.senderPubkey,
                tipEventId = tip.eventId,
                targetEventId = tip.targetEventId
            )
        )
        return receivedGrains
    }

    private fun prefs(pubkeyHex: String) =
        appContext.getSharedPreferences(PREFS_BASE + pubkeyHex, Context.MODE_PRIVATE)

    private fun readClaimed(pubkeyHex: String): Set<String> =
        prefs(pubkeyHex).getStringSet(KEY_CLAIMED, emptySet())?.toSet() ?: emptySet()

    private fun writeClaimed(pubkeyHex: String, keys: Set<String>) {
        prefs(pubkeyHex).edit().putStringSet(KEY_CLAIMED, keys).apply()
    }

    private fun readClaimedEvents(pubkeyHex: String): Set<String> =
        prefs(pubkeyHex).getStringSet(KEY_CLAIMED_EVENTS, emptySet())?.toSet() ?: emptySet()

    private fun markEventClaimedLocked(pubkeyHex: String, eventId: String) {
        val updated = readClaimedEvents(pubkeyHex).toMutableSet().apply { add(eventId) }
        prefs(pubkeyHex).edit().putStringSet(KEY_CLAIMED_EVENTS, updated).apply()
        if (pubkeyHex.equals(getUserPubkey(), ignoreCase = true)) {
            _claimedEventIds.value = updated
        }
    }
}
