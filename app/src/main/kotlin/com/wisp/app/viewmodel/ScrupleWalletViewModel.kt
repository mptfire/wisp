package com.wisp.app.viewmodel

import android.content.Context
import android.util.Log
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip78
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ScrupleBalanceUnit
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.repo.scruple.ScrupleRestoreState
import com.wisp.app.repo.scruple.ScrupleTorBlockedException
import com.wisp.app.repo.scruple.ScrupleTxKind
import com.wisp.app.repo.scruple.buildRestoredTipTransactions
import com.wisp.app.repo.scruple.formatGrains
import com.wisp.app.repo.scruple.formatRestoreSummaryMessage
import com.wisp.app.repo.scruple.parseFederationUrlsInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import money.scruple.ecash.Grains
import money.scruple.ecash.MintProgress
import money.scruple.ecash.MintQuote

data class ScrupleTipSyncSummary(
    val relaysQueried: Int = 0,
    val rawRxCount: Int = 0,
    val rawTxCount: Int = 0,
    val addedCount: Int = 0,
    val sentMatched: Int = 0,
    val receivedMatched: Int = 0,
    val claimedCount: Int = 0,
    val unclaimedCount: Int = 0,
    val unclaimedGrains: Long = 0L
)

data class ScrupleWalletUiState(
    val busy: Boolean = false,
    val busyMessage: String? = null,
    val error: String? = null,
    val statusMessage: String? = null,
    val unit: ScrupleBalanceUnit = ScrupleBalanceUnit.GRAINS,
    val activeQuote: MintQuote? = null,
    val quoteStatus: String? = null,
    val lastBearerToken: String? = null,
    val revealedMnemonic: String? = null,
    val restoreState: ScrupleRestoreState = ScrupleRestoreState.Idle,
    val relayBackupBusy: Boolean = false,
    val relayBackupPhrase: String? = null,
    val relayBackupFoundAtSec: Long? = null,
    val relayBackupProbeRunning: Boolean = false,
    val tipConfigPublished: Boolean = false,
    val unclaimedTipCount: Int = 0,
    val unclaimedTipGrains: Long = 0L
)

class ScrupleWalletController(
    private val context: Context,
    val repo: ScrupleRepository,
    private val relayPool: RelayPool,
    private val eventRepo: EventRepository? = null,
    private val scrupleTipReceiver: ScrupleTipReceiver? = null,
    private val getUserPubkey: () -> String?
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settingsPrefs
        get() = context.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(
        ScrupleWalletUiState(
            unit = ScrupleBalanceUnit.read(settingsPrefs, getUserPubkey()),
            tipConfigPublished = repo.getLastPublishedProfileSignature() != null
        )
    )
    val uiState: StateFlow<ScrupleWalletUiState> = _uiState.asStateFlow()

    private var watchQuoteJob: Job? = null
    private var syncedTipHistoryForPubkey: String? = null
    private var probedBackupForPubkey: String? = null
    @Volatile private var pendingUnclaimedEvents: List<com.wisp.app.nostr.NostrEvent> = emptyList()

    fun refreshUiPrefs() {
        _uiState.update {
            it.copy(
                unit = ScrupleBalanceUnit.read(settingsPrefs, getUserPubkey()),
                tipConfigPublished = repo.getLastPublishedProfileSignature() != null
            )
        }
    }

    fun openExistingIfPresent() {
        if (!repo.hasWallet()) return
        if (repo.isConnected.value) {
            val me = getUserPubkey()
            if (me != null && syncedTipHistoryForPubkey != me) {
                syncedTipHistoryForPubkey = me
                scope.launch {
                    _uiState.update { it.copy(busy = true, busyMessage = "Syncing tip history from Nostr relays…") }
                    try {
                        syncTipHistoryFromRelays()
                    } finally {
                        _uiState.update { it.copy(busy = false, busyMessage = null) }
                    }
                }
            }
            return
        }
        scope.launch {
            _uiState.update { it.copy(busy = true, busyMessage = "Opening Scruple eCash wallet…", error = null) }
            try {
                if (repo.openExistingOnly()) {
                    val me = getUserPubkey()
                    if (me != null) {
                        syncedTipHistoryForPubkey = me
                        _uiState.update { it.copy(busyMessage = "Syncing tip history from Nostr relays…") }
                        syncTipHistoryFromRelays()
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed to open Scruple wallet") }
            } finally {
                _uiState.update { it.copy(busy = false, busyMessage = null) }
            }
        }
    }

    /**
     * Queries Nostr relays with two separate single-filter REQs — received (`#p = [me]`) and
     * sent (`authors = [me]`) `kind:9322` Scruple Tip events — across the user's `kind:10022`
     * tip relays, NIP-65 read/write relays, and public indexers. Routes exclusively through
     * `relayPool.queryRelays` (Tor-safe) and parses tokens locally.
     */
    suspend fun syncTipHistoryFromRelays(): ScrupleTipSyncSummary {
        val me = getUserPubkey()?.lowercase() ?: return ScrupleTipSyncSummary()
        val mySqisignPk = repo.sqisignPubkeyHex ?: return ScrupleTipSyncSummary()
        val joinedFedSet = repo.joinedFedIds.map { it.lowercase() }.toSet()
        if (joinedFedSet.isEmpty()) return ScrupleTipSyncSummary()

        val configRelays = eventRepo?.getScrupleTipConfig(me)?.relays.orEmpty()
        val relays = (
            configRelays +
                relayPool.getReadRelayUrls() +
                relayPool.getWriteRelayUrls() +
                RelayConfig.DEFAULT_INDEXER_RELAYS
            ).distinct().take(16)
        if (relays.isEmpty()) return ScrupleTipSyncSummary()

        val rxCollected = java.util.concurrent.ConcurrentHashMap<String, com.wisp.app.nostr.NostrEvent>()
        val txCollected = java.util.concurrent.ConcurrentHashMap<String, com.wisp.app.nostr.NostrEvent>()
        val timeout = if (HttpClientFactory.isTorActive()) 8_000L else 4_500L
        val ts = System.currentTimeMillis()

        withContext(Dispatchers.IO) {
            coroutineScope {
                val rxJob = async {
                    relayPool.queryRelays(
                        urls = relays,
                        subId = "scruple-tips-rx-$ts",
                        filters = listOf(Filter(kinds = listOf(NipScrupleTips.KIND), pTags = listOf(me), limit = 200)),
                        timeoutMs = timeout
                    ) { relayEv ->
                        val ev = relayEv.event
                        if (ev.kind == NipScrupleTips.KIND && ev.verifySignature()) {
                            rxCollected.putIfAbsent(ev.id, ev)
                        }
                    }
                }
                val txJob = async {
                    relayPool.queryRelays(
                        urls = relays,
                        subId = "scruple-tips-tx-$ts",
                        filters = listOf(Filter(kinds = listOf(NipScrupleTips.KIND), authors = listOf(me), limit = 200)),
                        timeoutMs = timeout
                    ) { relayEv ->
                        val ev = relayEv.event
                        if (ev.kind == NipScrupleTips.KIND && ev.verifySignature()) {
                            txCollected.putIfAbsent(ev.id, ev)
                        }
                    }
                }
                rxJob.await()
                txJob.await()
            }
        }

        val allEvents = LinkedHashMap<String, com.wisp.app.nostr.NostrEvent>()
        allEvents.putAll(rxCollected)
        allEvents.putAll(txCollected)
        val parsedTips = allEvents.values.mapNotNull { NipScrupleTips.parse(it) }

        val swapFee = { fedId: String -> repo.swapFeeGrains(fedId) ?: 0L }
        val txs = withContext(Dispatchers.Default) {
            buildRestoredTipTransactions(
                tips = parsedTips,
                myNostrPubkey = me,
                restoredSqisignPkHex = mySqisignPk,
                joinedFedIds = joinedFedSet,
                includeSentTips = true,
                inspectToken = repo::inspectToken,
                swapFeeGrains = swapFee
            )
        }
        val added = repo.history.mergeRestored(txs, swapFee)
        val counterparties = txs.mapNotNull { it.counterpartyPubkey }.distinct()
        counterparties.forEach { pk ->
            if (eventRepo?.getProfileData(pk) == null) {
                eventRepo?.requestProfileIfMissing(pk)
            }
        }
        val sentMatched = txs.count { it.kind == ScrupleTxKind.TIP_SENT }
        val receivedMatched = txs.count { it.kind == ScrupleTxKind.TIP_RECEIVED }

        // Sweep any valid incoming tips locked to this wallet that arrived while logged out,
        // before opening the wallet, or while Tor was previously enabled.
        val validRxEvents = rxCollected.values.filter { ev ->
            val tip = NipScrupleTips.parse(ev) ?: return@filter false
            if (!tip.recipientPubkey.equals(me, ignoreCase = true)) return@filter false
            val info = repo.inspectToken(tip.token) ?: return@filter false
            NipScrupleTips.validateForRecipient(
                tip = tip,
                info = info,
                recipientScruplePk = mySqisignPk,
                acceptedFedIds = joinedFedSet
            ) != null
        }
        var claimedCount = 0
        val receiver = scrupleTipReceiver
        if (receiver != null && repo.isConnected.value && !repo.isTorBlocked()) {
            for (ev in validRxEvents) {
                if (!receiver.isClaimed(ev.id)) {
                    val wasClaimedBefore = receiver.isClaimed(ev.id)
                    receiver.handleTipEvent(ev)
                    if (!wasClaimedBefore && receiver.isClaimed(ev.id)) {
                        claimedCount++
                    }
                }
            }
        }
        val stillUnclaimed = if (receiver != null) {
            validRxEvents.filter { !receiver.isClaimed(it.id) }
        } else emptyList()
        pendingUnclaimedEvents = stillUnclaimed
        val unclaimedGrains = stillUnclaimed.sumOf { ev ->
            val tip = NipScrupleTips.parse(ev) ?: return@sumOf 0L
            val info = repo.inspectToken(tip.token) ?: return@sumOf 0L
            NipScrupleTips.claimableGrains(info)
        }
        _uiState.update {
            it.copy(
                unclaimedTipCount = stillUnclaimed.size,
                unclaimedTipGrains = unclaimedGrains
            )
        }
        Log.i(
            "ScrupleSync",
            "relays=${relays.size} rxRaw=${rxCollected.size} txRaw=${txCollected.size} " +
                "matchedSent=$sentMatched matchedRx=$receivedMatched added=$added " +
                "claimed=$claimedCount unclaimed=${stillUnclaimed.size}"
        )
        return ScrupleTipSyncSummary(
            relaysQueried = relays.size,
            rawRxCount = rxCollected.size,
            rawTxCount = txCollected.size,
            addedCount = added,
            sentMatched = sentMatched,
            receivedMatched = receivedMatched,
            claimedCount = claimedCount,
            unclaimedCount = stillUnclaimed.size,
            unclaimedGrains = unclaimedGrains
        )
    }

    fun claimUnclaimedTips() {
        val receiver = scrupleTipReceiver ?: return
        if (repo.isTorBlocked()) {
            _uiState.update { it.copy(error = ScrupleTorBlockedException().message) }
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(busy = true, busyMessage = "Claiming offline Scruple tips…", error = null, statusMessage = null)
            }
            try {
                val summary = syncTipHistoryFromRelays()
                val msg = when {
                    summary.claimedCount > 0 -> "Claimed ${summary.claimedCount} offline Scruple tip(s)."
                    summary.unclaimedCount == 0 -> "All Scruple tips are already claimed."
                    else -> "${summary.unclaimedCount} tip(s) still pending — retry when mint is reachable."
                }
                _uiState.update { it.copy(busy = false, busyMessage = null, statusMessage = msg) }
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, busyMessage = null, error = e.message ?: "Claim failed") }
            }
        }
    }

    fun toggleUnit() {
        val next = _uiState.value.unit.next()
        ScrupleBalanceUnit.write(settingsPrefs, getUserPubkey(), next)
        _uiState.update { it.copy(unit = next) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(error = null, statusMessage = null) }
    }

    fun createWallet(signer: NostrSigner?) {
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            try {
                val createdMnemonic = repo.openOrCreate()
                _uiState.update {
                    it.copy(
                        busy = false,
                        revealedMnemonic = createdMnemonic,
                        statusMessage = if (createdMnemonic != null) {
                            "Scruple eCash wallet created — back up your 24-word recovery phrase."
                        } else {
                            "Scruple eCash wallet opened."
                        }
                    )
                }
                if (signer != null && !repo.isTorBlocked() && repo.advertisedMints.isNotEmpty()) {
                    publishTipConfig(signer, silent = true)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = e.message ?: "Could not create wallet") }
            }
        }
    }

    fun publishTipConfig(signer: NostrSigner?, silent: Boolean = false) {
        val activeSigner = signer ?: run {
            if (!silent) _uiState.update { it.copy(error = "Sign in with a signing account first.") }
            return
        }
        val sqisignPk = repo.sqisignPubkeyHex
        val mints = repo.advertisedMints
        if (sqisignPk.isNullOrBlank() || mints.isEmpty()) {
            if (!silent) _uiState.update { it.copy(error = "Join a Scruple federation before publishing tip settings.") }
            return
        }
        scope.launch(Dispatchers.IO) {
            if (!silent) _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            try {
                val relays = relayPool.getReadRelayUrls()
                    .filterNot { RelayConfig.isMetadataOnlyRelay(it) }
                    .take(4)
                val sig = NipScrupleTips.configSignature(sqisignPk, mints, relays = relays)
                val tags = NipScrupleTips.buildConfigTags(sqisignPk, mints, relays = relays)
                val event = activeSigner.signEvent(NipScrupleTips.KIND_CONFIG, "", tags)
                val msg = ClientMessage.event(event)
                relayPool.sendToWriteRelays(msg)
                for (url in (RelayConfig.SCRUPLE_CONFIG_DISCOVERY_RELAYS + RelayConfig.DEFAULT_INDEXER_RELAYS).distinct()) {
                    relayPool.sendToRelayOrEphemeral(url, msg)
                }
                repo.setLastPublishedProfileSignature(sig)
                _uiState.update {
                    it.copy(
                        busy = false,
                        tipConfigPublished = true,
                        statusMessage = if (silent) it.statusMessage else "Published Scruple Tip settings (kind:10022)."
                    )
                }
            } catch (e: Exception) {
                if (!silent) {
                    _uiState.update { it.copy(busy = false, error = e.message ?: "Failed to publish kind:10022") }
                }
            }
        }
    }

    fun requestDeposit(
        amountGrains: Long,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (amountGrains <= 0L) {
            val msg = "Enter a positive grain amount."
            _uiState.update { it.copy(error = msg) }
            onError(msg)
            return
        }
        watchQuoteJob?.cancel()
        scope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    busyMessage = "Requesting L1 deposit address…",
                    error = null,
                    statusMessage = null,
                    activeQuote = null,
                    quoteStatus = null
                )
            }
            try {
                val quote = repo.requestMintQuote(Grains.of(amountGrains))
                _uiState.update {
                    it.copy(
                        busy = false,
                        busyMessage = null,
                        activeQuote = quote,
                        quoteStatus = "Waiting for L1 XSL deposit…"
                    )
                }
                onSuccess()
                watchQuoteJob = scope.launch {
                    try {
                        repo.watchMintQuote(quote.quoteId, quote.federationId).collect { progress ->
                            when (progress) {
                                is MintProgress.WaitingForPayment ->
                                    _uiState.update { it.copy(quoteStatus = "Waiting for payment…") }
                                is MintProgress.SeenInMempool ->
                                    _uiState.update { it.copy(quoteStatus = "Seen in mempool — waiting for confirmation…") }
                                is MintProgress.Confirming ->
                                    _uiState.update {
                                        it.copy(quoteStatus = "Confirming (${progress.confirmations}/${progress.requiredConfirmations})…")
                                    }
                                is MintProgress.Paid ->
                                    _uiState.update { it.copy(quoteStatus = "Confirmed — minting eCash…") }
                                is MintProgress.Minting ->
                                    _uiState.update { it.copy(quoteStatus = "Minting eCash…") }
                                is MintProgress.Minted ->
                                    _uiState.update {
                                        it.copy(
                                            activeQuote = null,
                                            quoteStatus = null,
                                            statusMessage = "Deposited ${formatGrains(progress.receipt.note.amount.value)}!"
                                        )
                                    }
                                is MintProgress.AlreadyIssued ->
                                    _uiState.update {
                                        it.copy(activeQuote = null, quoteStatus = null, statusMessage = "Deposit already minted.")
                                    }
                                is MintProgress.Expired ->
                                    _uiState.update {
                                        it.copy(activeQuote = null, quoteStatus = null, error = "Deposit quote expired.")
                                    }
                                is MintProgress.DoubleSpendDetected ->
                                    _uiState.update {
                                        it.copy(activeQuote = null, quoteStatus = null, error = "Double-spend detected on deposit.")
                                    }
                            }
                        }
                    } catch (e: ScrupleTorBlockedException) {
                        _uiState.update { it.copy(quoteStatus = null, error = e.message) }
                    } catch (e: Exception) {
                        _uiState.update { it.copy(quoteStatus = "Deposit watcher paused: ${e.message}") }
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Could not request deposit quote"
                _uiState.update { it.copy(busy = false, busyMessage = null, error = msg) }
                onError(msg)
            }
        }
    }

    fun dismissActiveQuote() {
        watchQuoteJob?.cancel()
        _uiState.update { it.copy(activeQuote = null, quoteStatus = null) }
    }

    fun withdrawToL1(
        address: String,
        amountGrains: Long,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val trimmed = address.trim()
        if (!repo.isValidL1Address(trimmed)) {
            val msg = "Enter a valid Scruple L1 mainnet address (xsl1…)."
            _uiState.update { it.copy(error = msg) }
            onError(msg)
            return
        }
        if (amountGrains <= 0L) {
            val msg = "Enter a positive grain amount."
            _uiState.update { it.copy(error = msg) }
            onError(msg)
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    busyMessage = "Submitting L1 withdrawal…",
                    error = null,
                    statusMessage = null
                )
            }
            try {
                repo.melt(trimmed, Grains.of(amountGrains))
                _uiState.update {
                    it.copy(
                        busy = false,
                        busyMessage = null,
                        statusMessage = "Withdrawal submitted (${formatGrains(amountGrains)})."
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "Withdrawal failed"
                _uiState.update { it.copy(busy = false, busyMessage = null, error = msg) }
                onError(msg)
            }
        }
    }

    fun sendBearerToken(
        amountGrains: Long,
        memo: String = "",
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (amountGrains <= 0L) {
            val msg = "Enter a positive grain amount."
            _uiState.update { it.copy(error = msg) }
            onError(msg)
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    busyMessage = "Creating bearer eCash token…",
                    error = null,
                    statusMessage = null,
                    lastBearerToken = null
                )
            }
            try {
                val receipt = repo.send(Grains.of(amountGrains), memo.trim())
                _uiState.update {
                    it.copy(
                        busy = false,
                        busyMessage = null,
                        lastBearerToken = receipt.token,
                        statusMessage = "Created bearer token for ${formatGrains(amountGrains)}."
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "Send failed"
                _uiState.update { it.copy(busy = false, busyMessage = null, error = msg) }
                onError(msg)
            }
        }
    }

    fun showOutboxToken(token: String) {
        _uiState.update { it.copy(lastBearerToken = token, error = null) }
    }

    fun dismissOutboxToken(id: String) {
        repo.bearerOutbox.removeById(id)
    }

    fun clearBearerToken() {
        _uiState.update { it.copy(lastBearerToken = null) }
    }

    fun receiveBearerToken(
        rawText: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val token = repo.extractToken(rawText) ?: rawText.trim()
        if (!token.startsWith("scashA")) {
            val msg = "Paste or scan a valid scashA… Scruple eCash token."
            _uiState.update { it.copy(error = msg) }
            onError(msg)
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    busyMessage = "Claiming bearer token from mint…",
                    error = null,
                    statusMessage = null
                )
            }
            try {
                val receipt = repo.receive(token)
                repo.bearerOutbox.removeByToken(token)
                _uiState.update {
                    it.copy(
                        busy = false,
                        busyMessage = null,
                        statusMessage = "Claimed ${formatGrains(receipt.note.amount.value)}!"
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "Could not claim token"
                val lower = msg.lowercase()
                if ("already" in lower && ("spent" in lower || "claimed" in lower || "redeemed" in lower)) {
                    repo.bearerOutbox.removeByToken(token)
                }
                _uiState.update { it.copy(busy = false, busyMessage = null, error = msg) }
                onError(msg)
            }
        }
    }

    fun joinFederation(
        url: String,
        signer: NostrSigner?,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        scope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    busyMessage = "Joining Scruple federation…",
                    error = null,
                    statusMessage = null
                )
            }
            try {
                val info = repo.joinFederation(url)
                _uiState.update {
                    it.copy(
                        busy = false,
                        busyMessage = null,
                        statusMessage = "Joined federation ${info.federationId.take(12)}…"
                    )
                }
                if (signer != null) publishTipConfig(signer, silent = true)
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to join federation"
                _uiState.update { it.copy(busy = false, busyMessage = null, error = msg) }
                onError(msg)
            }
        }
    }

    fun checkPendingDeposits() {
        scope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    busyMessage = "Syncing tip history from Nostr relays…",
                    error = null,
                    statusMessage = null
                )
            }
            val tipSync = runCatching { syncTipHistoryFromRelays() }.getOrDefault(ScrupleTipSyncSummary())
            _uiState.update { it.copy(busyMessage = "Checking federation balance & pending deposits…") }
            val depositResult = withTimeoutOrNull(8_000L) {
                repo.checkPendingDepositsNow(pollQuoteStates = true)
            }
            val timedOut = depositResult == null
            val errors = depositResult.orEmpty()
            val summary = buildString {
                if (tipSync.addedCount > 0) {
                    append("Synced ${tipSync.addedCount} tips (${tipSync.sentMatched} sent, ${tipSync.receivedMatched} received)")
                } else if (tipSync.sentMatched + tipSync.receivedMatched > 0) {
                    append("Tip history up to date (${tipSync.sentMatched} sent, ${tipSync.receivedMatched} received)")
                } else {
                    append("Checked ${tipSync.relaysQueried} relays · no new tips")
                }
                if (timedOut) {
                    append(" · federation check timed out")
                } else if (errors.isEmpty()) {
                    append(" · deposits checked")
                }
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    busyMessage = null,
                    error = errors.firstOrNull(),
                    statusMessage = if (errors.isEmpty()) summary else null
                )
            }
        }
    }

    fun revealMnemonic() {
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            try {
                val phrase = repo.mnemonic()
                _uiState.update { it.copy(busy = false, revealedMnemonic = phrase) }
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = e.message ?: "Could not read recovery phrase") }
            }
        }
    }

    fun dismissMnemonic(acknowledged: Boolean) {
        if (acknowledged) repo.setSeedBackupAcknowledged(true)
        _uiState.update { it.copy(revealedMnemonic = null) }
    }

    fun backupMnemonicToRelays(signer: NostrSigner?) {
        val activeSigner = signer ?: run {
            _uiState.update { it.copy(error = "Sign in with a signing account to back up.") }
            return
        }
        scope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(relayBackupBusy = true, error = null, statusMessage = null) }
            try {
                val phrase = repo.mnemonic().trim()
                val encrypted = activeSigner.nip44Encrypt(phrase, activeSigner.pubkeyHex)
                val tags = listOf(
                    listOf("d", NipScrupleTips.BACKUP_D_TAG),
                    listOf("encryption", "nip44")
                )
                val event = activeSigner.signEvent(Nip78.KIND, encrypted, tags)
                val msg = ClientMessage.event(event)
                relayPool.ensureWriteRelaysConnected()
                val sent = relayPool.sendToWriteRelays(msg)
                repo.setSeedBackupAcknowledged(true)
                _uiState.update {
                    it.copy(
                        relayBackupBusy = false,
                        relayBackupFoundAtSec = event.created_at,
                        statusMessage = if (sent > 0) {
                            "Encrypted NIP-44 Scruple backup saved to $sent write relay${if (sent == 1) "" else "s"}."
                        } else {
                            "Encrypted NIP-44 Scruple backup queued for your write relays."
                        }
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(relayBackupBusy = false, error = e.message ?: "Relay backup failed")
                }
            }
        }
    }

    /**
     * Lightweight, non-decrypting probe when the user has no local Scruple wallet yet,
     * mirroring Lightning NWC auto-discovery so a backup card surfaces automatically.
     */
    fun probeRelayBackupAvailability(signer: NostrSigner?) {
        val pubkey = signer?.pubkeyHex ?: getUserPubkey() ?: return
        if (repo.hasWallet() || probedBackupForPubkey.equals(pubkey, ignoreCase = true)) return
        scope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(relayBackupProbeRunning = true, relayBackupFoundAtSec = null) }
            try {
                relayPool.ensureWriteRelaysConnected()
                val relays = (relayPool.getReadRelayUrls() + relayPool.getWriteRelayUrls()).distinct().take(10)
                if (relays.isEmpty()) {
                    _uiState.update { it.copy(relayBackupProbeRunning = false) }
                    return@launch
                }
                val filter = Filter(
                    kinds = listOf(Nip78.KIND),
                    authors = listOf(pubkey),
                    dTags = listOf(NipScrupleTips.BACKUP_D_TAG),
                    limit = 5
                )
                val collected = mutableListOf<com.wisp.app.nostr.NostrEvent>()
                val timeoutMs = if (HttpClientFactory.isTorActive()) 12_000L else 6_000L
                relayPool.queryRelays(
                    urls = relays,
                    subId = "scruple-backup-probe-${System.currentTimeMillis()}",
                    filters = listOf(filter),
                    timeoutMs = timeoutMs
                ) { relayEv ->
                    val ev = relayEv.event
                    if (ev.kind == Nip78.KIND &&
                        ev.pubkey.equals(pubkey, ignoreCase = true) &&
                        ev.tags.any { it.size >= 2 && it[0] == "d" && it[1] == NipScrupleTips.BACKUP_D_TAG } &&
                        ev.verifySignature() &&
                        ev.content.isNotBlank()
                    ) {
                        synchronized(collected) { collected.add(ev) }
                    }
                }
                probedBackupForPubkey = pubkey
                val newest = collected.maxByOrNull { it.created_at }
                _uiState.update {
                    it.copy(
                        relayBackupProbeRunning = false,
                        relayBackupFoundAtSec = newest?.created_at
                    )
                }
            } catch (_: Exception) {
                _uiState.update { it.copy(relayBackupProbeRunning = false) }
            }
        }
    }

    fun searchRelayBackup(signer: NostrSigner?) {
        val activeSigner = signer ?: run {
            _uiState.update { it.copy(error = "Sign in with a signing account to search relay backups.") }
            return
        }
        scope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(relayBackupBusy = true, error = null, relayBackupPhrase = null) }
            try {
                relayPool.ensureWriteRelaysConnected()
                val relays = (relayPool.getReadRelayUrls() + relayPool.getWriteRelayUrls()).distinct().take(10)
                val filter = Filter(
                    kinds = listOf(Nip78.KIND),
                    authors = listOf(activeSigner.pubkeyHex),
                    dTags = listOf(NipScrupleTips.BACKUP_D_TAG),
                    limit = 5
                )
                val collected = mutableListOf<com.wisp.app.nostr.NostrEvent>()
                val timeoutMs = if (HttpClientFactory.isTorActive()) 15_000L else 10_000L
                relayPool.queryRelays(
                    urls = relays,
                    subId = "scruple-backup-${System.currentTimeMillis()}",
                    filters = listOf(filter),
                    timeoutMs = timeoutMs
                ) { relayEv ->
                    val ev = relayEv.event
                    if (ev.kind == Nip78.KIND &&
                        ev.pubkey.equals(activeSigner.pubkeyHex, ignoreCase = true) &&
                        ev.tags.any { it.size >= 2 && it[0] == "d" && it[1] == NipScrupleTips.BACKUP_D_TAG } &&
                        ev.verifySignature() &&
                        ev.content.isNotBlank()
                    ) {
                        synchronized(collected) { collected.add(ev) }
                    }
                }
                val newest = collected.maxByOrNull { it.created_at }
                if (newest == null) {
                    _uiState.update {
                        it.copy(relayBackupBusy = false, error = "No encrypted Scruple backup found on your relays.")
                    }
                    return@launch
                }
                val decrypted = activeSigner.nip44Decrypt(newest.content, activeSigner.pubkeyHex).trim()
                val normalizedPhrase = com.wisp.app.repo.scruple.normalizeMnemonicPhrase(decrypted)
                if (com.wisp.app.repo.scruple.normalizeMnemonicWords(normalizedPhrase).size != 24 ||
                    !money.scruple.ecash.ScrupleMnemonic.validate(normalizedPhrase)
                ) {
                    _uiState.update {
                        it.copy(relayBackupBusy = false, error = "Relay backup payload is not a valid 24-word recovery phrase.")
                    }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        relayBackupBusy = false,
                        relayBackupPhrase = normalizedPhrase,
                        relayBackupFoundAtSec = newest.created_at,
                        statusMessage = "Found encrypted relay backup — ready to restore."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(relayBackupBusy = false, error = e.message ?: "Could not decrypt relay backup")
                }
            }
        }
    }

    fun restoreFromMnemonic(phrase: String, extraFedInput: String = "", signer: NostrSigner?) {
        scope.launch {
            _uiState.update {
                it.copy(
                    restoreState = ScrupleRestoreState.Restoring("Starting restore…"),
                    error = null,
                    statusMessage = null
                )
            }
            try {
                val me = signer?.pubkeyHex ?: getUserPubkey()
                val advertisedMintUrls = me?.let { pk ->
                    eventRepo?.getScrupleTipConfig(pk)?.mints?.map { it.url }
                }.orEmpty()
                val fedUrls = parseFederationUrlsInput(extraFedInput, extraUrls = advertisedMintUrls)
                val report = repo.restoreFromMnemonic(phrase, fedUrls) { progress ->
                    _uiState.update { it.copy(restoreState = ScrupleRestoreState.Restoring(progress)) }
                }
                _uiState.update { it.copy(restoreState = ScrupleRestoreState.Restoring("Scanning relay tip history…")) }
                val tipSync = runCatching { syncTipHistoryFromRelays() }.getOrDefault(ScrupleTipSyncSummary())
                val summaryMsg = formatRestoreSummaryMessage(report) +
                    if (tipSync.addedCount > 0) " · ${tipSync.addedCount} relay tips synced" else ""
                _uiState.update {
                    it.copy(
                        restoreState = ScrupleRestoreState.Success(report),
                        relayBackupPhrase = null,
                        statusMessage = summaryMsg
                    )
                }
                if (signer != null && !HttpClientFactory.isTorActive()) {
                    publishTipConfig(signer, silent = true)
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        restoreState = ScrupleRestoreState.Error(e.message ?: "Restore failed"),
                        error = e.message ?: "Restore failed"
                    )
                }
            }
        }
    }

    fun clearRestoreState() {
        _uiState.update { it.copy(restoreState = ScrupleRestoreState.Idle, relayBackupPhrase = null) }
    }

    fun deleteWallet() {
        watchQuoteJob?.cancel()
        probedBackupForPubkey = null
        syncedTipHistoryForPubkey = null
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            repo.beginClosing(delete = true)
            repo.finishClosing(delete = true)
            _uiState.update {
                ScrupleWalletUiState(
                    unit = it.unit,
                    statusMessage = "Local Scruple eCash wallet deleted."
                )
            }
        }
    }

    fun dispose() {
        watchQuoteJob?.cancel()
        scope.cancel()
    }
}
