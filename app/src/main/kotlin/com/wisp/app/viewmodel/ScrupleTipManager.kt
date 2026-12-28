package com.wisp.app.viewmodel

import android.util.Log
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.ScrupleMintEntry
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.repo.scruple.ScrupleTorBlockedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import money.scruple.ecash.Grains
import java.security.SecureRandom

/**
 * Sends SIP-0002 context-bound P2PK Scruple Tips (`kind:9322`) to recipients advertising
 * `kind:10022` (or legacy `kind:0`) Scruple tip metadata.
 */
class ScrupleTipManager(
    private val relayPool: RelayPool,
    private val outboxRouter: OutboxRouter,
    private val eventRepo: EventRepository,
    private val scrupleRepo: ScrupleRepository,
    private val scope: CoroutineScope,
    private val getSigner: () -> NostrSigner?
) {
    data class TipSuccess(
        val targetId: String,
        val recipientPubkey: String,
        val amountGrains: Long
    )

    private val _tipSent = MutableSharedFlow<TipSuccess>(extraBufferCapacity = 8)
    val tipSent: SharedFlow<TipSuccess> = _tipSent

    private val _tipError = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val tipError: SharedFlow<String> = _tipError

    private val _tipInProgress = MutableStateFlow<Set<String>>(emptySet())
    val tipInProgress: StateFlow<Set<String>> = _tipInProgress.asStateFlow()

    fun sendTip(
        recipientPubkey: String,
        amountGrains: Long,
        message: String = "",
        isAnonymous: Boolean = false,
        eventId: String? = null,
        aTag: String? = null,
        eventKind: Int? = null,
        onComplete: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        if (scrupleRepo.isTorBlocked()) {
            val msg = ScrupleTorBlockedException().message!!
            _tipError.tryEmit(msg)
            onComplete(false, msg)
            return
        }
        val profile = eventRepo.getProfileData(recipientPubkey)
        val config = eventRepo.getScrupleTipConfig(recipientPubkey)
        val scruplePk = config?.pubkey ?: profile?.scruplePk
        val mints = config?.mints?.takeIf { it.isNotEmpty() } ?: profile?.scrupleMints.orEmpty()
        val tipRelays = config?.relays?.takeIf { it.isNotEmpty() } ?: profile?.scrupleRelays.orEmpty()
        if (scruplePk == null || mints.isEmpty()) {
            val msg = "This user has not advertised Scruple eCash tip settings (kind:10022)."
            _tipError.tryEmit(msg)
            onComplete(false, msg)
            return
        }
        if (!scrupleRepo.isConnected.value) {
            val msg = "Open your Scruple eCash wallet first."
            _tipError.tryEmit(msg)
            onComplete(false, msg)
            return
        }
        if (amountGrains <= 0L) {
            val msg = "Tip amount must be positive."
            _tipError.tryEmit(msg)
            onComplete(false, msg)
            return
        }

        val key = eventId ?: aTag ?: recipientPubkey
        if (key in _tipInProgress.value) return
        _tipInProgress.update { it + key }

        scope.launch(Dispatchers.IO) {
            try {
                val fed = pickFederation(mints, amountGrains)
                val swapFee = scrupleRepo.swapFeeGrains(fed.fedId)
                if (swapFee != null && amountGrains <= swapFee) {
                    val msg = "Tip amount must exceed federation swap fee ($swapFee grains)."
                    _tipError.tryEmit(msg)
                    onComplete(false, msg)
                    return@launch
                }
                val eventSigner: NostrSigner = if (isAnonymous) {
                    val kp = Keys.generate()
                    LocalSigner(kp.privkey, kp.pubkey)
                } else {
                    getSigner() ?: error("No signer available")
                }
                val saltBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val saltHex = saltBytes.joinToString("") { "%02x".format(it) }
                val contextHash = NipScrupleTips.computeContextHash(
                    senderPubkey = eventSigner.pubkeyHex,
                    recipientPubkey = recipientPubkey,
                    targetEventId = eventId,
                    targetATag = aTag
                )
                val receipt = scrupleRepo.sendP2pkWithContext(
                    amount = Grains.of(amountGrains),
                    receiverPubkeyHex = scruplePk,
                    contextHashHex = contextHash,
                    saltHex = saltHex,
                    federationId = fed.fedId,
                    nostrRecipient = recipientPubkey
                )
                val relayHint = eventId?.let {
                    tipRelays.firstOrNull() ?: outboxRouter.getRelayHint(recipientPubkey)
                }
                val tags = NipScrupleTips.buildTags(
                    token = receipt.token,
                    recipientPubkey = recipientPubkey,
                    fedId = fed.fedId,
                    fedUrl = fed.url,
                    amountGrains = amountGrains,
                    targetEventId = eventId,
                    targetRelayHint = relayHint,
                    targetATag = aTag,
                    targetKind = eventKind,
                    salt = saltHex
                )
                val event = eventSigner.signEvent(NipScrupleTips.KIND, message, tags)
                val msg = ClientMessage.event(event)
                for (url in tipRelays) relayPool.sendToRelayOrEphemeral(url, msg)
                outboxRouter.publishToInbox(msg, recipientPubkey)
                relayPool.sendToWriteRelays(msg)
                for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
                    relayPool.sendToRelayOrEphemeral(url, msg)
                }
                eventRepo.addEvent(event)
                _tipSent.tryEmit(TipSuccess(key, recipientPubkey, amountGrains))
                onComplete(true, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ScrupleTips", "Tip failed", e)
                val err = e.message ?: "Scruple tip failed"
                _tipError.tryEmit(err)
                onComplete(false, err)
            } finally {
                _tipInProgress.update { it - key }
            }
        }
    }

    private suspend fun pickFederation(mints: List<ScrupleMintEntry>, amountGrains: Long): ScrupleMintEntry {
        val joined = scrupleRepo.joinedFedIds.map { it.lowercase() }.toSet()
        val joinedCandidates = mints.filter { it.fedId.lowercase() in joined }
        if (joinedCandidates.isNotEmpty()) {
            val funded = joinedCandidates.firstOrNull { candidate ->
                val fee = scrupleRepo.swapFeeGrains(candidate.fedId) ?: 0L
                scrupleRepo.balanceForFederation(candidate.fedId) >= amountGrains + fee
            }
            return funded ?: joinedCandidates.first()
        }
        var lastError: Exception? = null
        for (target in mints) {
            try {
                scrupleRepo.ensureFederationJoined(target.fedId, target.url)
                return target
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Could not join recipient's Scruple federation.")
    }
}
