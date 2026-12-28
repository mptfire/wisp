package com.wisp.app.viewmodel

import android.content.Context
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip78
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ScrupleBalanceUnit
import com.wisp.app.repo.scruple.ScrupleRepository
import com.wisp.app.repo.scruple.ScrupleRestoreState
import com.wisp.app.repo.scruple.ScrupleTorBlockedException
import com.wisp.app.repo.scruple.buildRestoredTipTransactions
import com.wisp.app.repo.scruple.formatGrains
import com.wisp.app.repo.scruple.formatRestoreSummaryMessage
import com.wisp.app.repo.scruple.parseFederationUrlsInput
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import money.scruple.ecash.Grains
import money.scruple.ecash.MintProgress
import money.scruple.ecash.MintQuote

data class ScrupleWalletUiState(
    val busy: Boolean = false,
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
    val tipConfigPublished: Boolean = false
)

class ScrupleWalletController(
    private val context: Context,
    val repo: ScrupleRepository,
    private val relayPool: RelayPool,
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
                scope.launch { syncTipHistoryFromRelays() }
            }
            return
        }
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            try {
                if (repo.openExistingOnly()) {
                    val me = getUserPubkey()
                    if (me != null) {
                        syncedTipHistoryForPubkey = me
                        syncTipHistoryFromRelays()
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed to open Scruple wallet") }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Queries Nostr relays for both received (`#p = [me]`) and sent (`authors = [me]`)
     * `kind:9322` Scruple Tip events and merges verified transactions into local history.
     * Routes exclusively through `relayPool.queryRelays` (Tor-safe) and parses tokens locally.
     */
    suspend fun syncTipHistoryFromRelays(): Int {
        val me = getUserPubkey()?.lowercase() ?: return 0
        val mySqisignPk = repo.sqisignPubkeyHex ?: return 0
        val joinedFedSet = repo.joinedFedIds.map { it.lowercase() }.toSet()
        if (joinedFedSet.isEmpty()) return 0

        val relays = (
            relayPool.getReadRelayUrls() +
                relayPool.getWriteRelayUrls() +
                RelayConfig.DEFAULT_INDEXER_RELAYS
            ).distinct().take(8)
        if (relays.isEmpty()) return 0

        val collected = java.util.concurrent.ConcurrentHashMap<String, com.wisp.app.nostr.NostrEvent>()
        withContext(Dispatchers.IO) {
            val filters = listOf(
                Filter(kinds = listOf(NipScrupleTips.KIND), pTags = listOf(me), limit = 200),
                Filter(kinds = listOf(NipScrupleTips.KIND), authors = listOf(me), limit = 200)
            )
            relayPool.queryRelays(
                urls = relays,
                subId = "scruple-tips-${System.currentTimeMillis()}",
                filters = filters,
                timeoutMs = if (HttpClientFactory.isTorActive()) 8_000L else 5_000L
            ) { relayEv ->
                val ev = relayEv.event
                if (ev.kind == NipScrupleTips.KIND && ev.verifySignature()) {
                    collected.putIfAbsent(ev.id, ev)
                }
            }
        }
        val parsedTips = collected.values.mapNotNull { NipScrupleTips.parse(it) }
        if (parsedTips.isEmpty()) return 0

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
        return repo.history.mergeRestored(txs, swapFee)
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
                val relays = relayPool.getReadRelayUrls().take(4)
                val sig = NipScrupleTips.configSignature(sqisignPk, mints, relays = relays)
                val tags = NipScrupleTips.buildConfigTags(sqisignPk, mints, relays = relays)
                val event = activeSigner.signEvent(NipScrupleTips.KIND_CONFIG, "", tags)
                val msg = ClientMessage.event(event)
                relayPool.sendToWriteRelays(msg)
                for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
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

    fun requestDeposit(amountGrains: Long) {
        if (amountGrains <= 0L) {
            _uiState.update { it.copy(error = "Enter a positive grain amount.") }
            return
        }
        watchQuoteJob?.cancel()
        scope.launch {
            _uiState.update {
                it.copy(busy = true, error = null, statusMessage = null, activeQuote = null, quoteStatus = null)
            }
            try {
                val quote = repo.requestMintQuote(Grains.of(amountGrains))
                _uiState.update {
                    it.copy(
                        busy = false,
                        activeQuote = quote,
                        quoteStatus = "Waiting for L1 XSL deposit…"
                    )
                }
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
                _uiState.update { it.copy(busy = false, error = e.message ?: "Could not request deposit quote") }
            }
        }
    }

    fun dismissActiveQuote() {
        watchQuoteJob?.cancel()
        _uiState.update { it.copy(activeQuote = null, quoteStatus = null) }
    }

    fun withdrawToL1(address: String, amountGrains: Long, onSuccess: () -> Unit = {}) {
        val trimmed = address.trim()
        if (!repo.isValidL1Address(trimmed)) {
            _uiState.update { it.copy(error = "Enter a valid Scruple L1 mainnet address (xsl1…).") }
            return
        }
        if (amountGrains <= 0L) {
            _uiState.update { it.copy(error = "Enter a positive grain amount.") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            try {
                repo.melt(trimmed, Grains.of(amountGrains))
                _uiState.update {
                    it.copy(busy = false, statusMessage = "Withdrawal submitted (${formatGrains(amountGrains)}).")
                }
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = e.message ?: "Withdrawal failed") }
            }
        }
    }

    fun sendBearerToken(amountGrains: Long, memo: String = "") {
        if (amountGrains <= 0L) {
            _uiState.update { it.copy(error = "Enter a positive grain amount.") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null, lastBearerToken = null) }
            try {
                val receipt = repo.send(Grains.of(amountGrains), memo.trim())
                _uiState.update {
                    it.copy(
                        busy = false,
                        lastBearerToken = receipt.token,
                        statusMessage = "Created bearer token for ${formatGrains(amountGrains)}."
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = e.message ?: "Send failed") }
            }
        }
    }

    fun clearBearerToken() {
        _uiState.update { it.copy(lastBearerToken = null) }
    }

    fun receiveBearerToken(rawText: String, onSuccess: () -> Unit = {}) {
        val token = repo.extractToken(rawText) ?: rawText.trim()
        if (!token.startsWith("scashA")) {
            _uiState.update { it.copy(error = "Paste a valid scashA… Scruple eCash token.") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            try {
                val receipt = repo.receive(token)
                _uiState.update {
                    it.copy(
                        busy = false,
                        statusMessage = "Claimed ${formatGrains(receipt.note.amount.value)}!"
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = e.message ?: "Could not claim token") }
            }
        }
    }

    fun joinFederation(url: String, signer: NostrSigner?, onSuccess: () -> Unit = {}) {
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            try {
                val info = repo.joinFederation(url)
                _uiState.update {
                    it.copy(busy = false, statusMessage = "Joined federation ${info.federationId.take(12)}…")
                }
                if (signer != null) publishTipConfig(signer, silent = true)
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = e.message ?: "Failed to join federation") }
            }
        }
    }

    fun checkPendingDeposits() {
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, statusMessage = null) }
            val errors = repo.checkPendingDepositsNow(pollQuoteStates = true)
            val syncedTips = runCatching { syncTipHistoryFromRelays() }.getOrDefault(0)
            _uiState.update {
                it.copy(
                    busy = false,
                    error = errors.firstOrNull(),
                    statusMessage = when {
                        errors.isNotEmpty() -> null
                        syncedTips > 0 -> "Synced $syncedTips tip ${if (syncedTips == 1) "entry" else "entries"} from relays."
                        else -> "Checked pending deposits and tip history."
                    }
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
                    listOf("client", "Fire Wisp"),
                    listOf("encryption", "nip44")
                )
                val event = activeSigner.signEvent(Nip78.KIND, encrypted, tags)
                val msg = ClientMessage.event(event)
                relayPool.sendToWriteRelays(msg)
                repo.setSeedBackupAcknowledged(true)
                _uiState.update {
                    it.copy(
                        relayBackupBusy = false,
                        statusMessage = "Encrypted NIP-44 Scruple backup saved to your write relays."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(relayBackupBusy = false, error = e.message ?: "Relay backup failed")
                }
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
                val relays = (relayPool.getReadRelayUrls() + relayPool.getWriteRelayUrls()).distinct().take(6)
                val filter = Filter(
                    kinds = listOf(Nip78.KIND),
                    authors = listOf(activeSigner.pubkeyHex),
                    dTags = listOf(NipScrupleTips.BACKUP_D_TAG),
                    limit = 5
                )
                val collected = mutableListOf<com.wisp.app.nostr.NostrEvent>()
                relayPool.queryRelays(
                    urls = relays,
                    subId = "scruple-backup-${System.currentTimeMillis()}",
                    filters = listOf(filter),
                    timeoutMs = 5_000L
                ) { relayEv ->
                    val ev = relayEv.event
                    if (ev.kind == Nip78.KIND &&
                        ev.pubkey.equals(activeSigner.pubkeyHex, ignoreCase = true) &&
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
                _uiState.update {
                    it.copy(
                        relayBackupBusy = false,
                        relayBackupPhrase = decrypted,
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
                val fedUrls = parseFederationUrlsInput(extraFedInput)
                val report = repo.restoreFromMnemonic(phrase, fedUrls) { progress ->
                    _uiState.update { it.copy(restoreState = ScrupleRestoreState.Restoring(progress)) }
                }
                _uiState.update { it.copy(restoreState = ScrupleRestoreState.Restoring("Scanning relay tip history…")) }
                val syncedTips = runCatching { syncTipHistoryFromRelays() }.getOrDefault(0)
                val summaryMsg = formatRestoreSummaryMessage(report) +
                    if (syncedTips > 0) " · $syncedTips relay tips synced" else ""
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
