package com.wisp.app.repo.scruple

import android.content.Context
import android.util.Log
import com.wisp.app.nostr.ScrupleMintEntry
import com.wisp.app.relay.HttpClientFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import money.scruple.ecash.FederationInfo
import money.scruple.ecash.Grains
import money.scruple.ecash.MeltSpeed
import money.scruple.ecash.MeltSubmission
import money.scruple.ecash.MintProgress
import money.scruple.ecash.MintQuote
import money.scruple.ecash.MintQuoteState
import money.scruple.ecash.MintReceipt
import money.scruple.ecash.OpenOrCreateResult
import money.scruple.ecash.ReceiveReceipt
import money.scruple.ecash.RecoverySummary
import money.scruple.ecash.RestoreSummary
import money.scruple.ecash.ScrupleAddress
import money.scruple.ecash.ScrupleMnemonic
import money.scruple.ecash.ScrupleNetwork
import money.scruple.ecash.ScrupleToken
import money.scruple.ecash.ScrupleWallet
import money.scruple.ecash.SendReceipt
import money.scruple.ecash.WalletSnapshot
import money.scruple.ecash.android.ScrupleAndroidWallet
import java.io.File

const val GRAINS_PER_XSL = 100_000_000L

fun formatGrains(grains: Long): String =
    "%,d".format(grains) + if (grains == 1L) " grain" else " grains"

fun formatScruples(
    grains: Long,
    locale: java.util.Locale = java.util.Locale.getDefault()
): String = java.text.DecimalFormat(
    "#,##0.########",
    java.text.DecimalFormatSymbols.getInstance(locale)
).format(java.math.BigDecimal.valueOf(grains, 8))

fun formatGrainsCompact(grains: Long): String = when {
    grains >= 1_000_000_000L -> formatCompactScaled(grains / 1_000_000_000.0, "B")
    grains >= 1_000_000L -> formatCompactScaled(grains / 1_000_000.0, "M")
    grains >= 1_000L -> formatCompactScaled(grains / 1_000.0, "k")
    else -> grains.toString()
}

fun formatGrainsShort(grains: Long): String = "${formatGrainsCompact(grains)} gr"

private fun formatCompactScaled(scaled: Double, suffix: String): String {
    val rounded = kotlin.math.round(scaled * 10.0) / 10.0
    return if (rounded % 1.0 == 0.0) "${rounded.toLong()}$suffix"
    else String.format(java.util.Locale.US, "%.1f%s", rounded, suffix)
}

/**
 * Thrown whenever a network-touching Scruple eCash SDK call is attempted while Tor is active.
 * The upstream Rust SDK (`scruple-cash-wallet` 0.2.0) uses clearnet `reqwest` without SOCKS5,
 * so Fire Wisp fails closed rather than leaking the user's clearnet IP to a federation.
 */
class ScrupleTorBlockedException : IllegalStateException(
    "Scruple eCash mint requests are paused while Tor is enabled (SDK does not yet support SOCKS5)."
)

/**
 * Opt-in, Tor-fail-closed wrapper around the SIP-0002 Scruple eCash Android SDK
 * (`money.scruple:scruple-cash-android`), isolated per Nostr pubkey (`mainnet_<pubkey>`).
 */
class ScrupleRepository(
    private val context: Context,
    pubkeyHex: String? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isTorActiveProvider: () -> Boolean = { HttpClientFactory.isTorActive() }
) {
    companion object {
        private const val TAG = "ScrupleRepo"
        const val DEFAULT_FEDERATION_URL = "https://scruple.grownostr.org"
        val NETWORK: ScrupleNetwork = ScrupleNetwork.MAINNET
        private const val PREFS_BASE = "wisp_scruple_mainnet_"
    }

    private var prefsName = pubkeyHex?.let { PREFS_BASE + it } ?: PREFS_BASE
    private val prefs
        get() = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val operationGate = ScrupleOperationGate(ioDispatcher)
    private val mirrorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var snapshotJob: Job? = null
    private val mintedRecorded = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var wallet: ScrupleWallet? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val closing = WalletClosing()

    private val _walletExists = MutableStateFlow(false)
    val walletExists: StateFlow<Boolean> = _walletExists.asStateFlow()

    private val _snapshot = MutableStateFlow<WalletSnapshot?>(null)
    val snapshot: StateFlow<WalletSnapshot?> = _snapshot.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _depositClaimed = MutableSharedFlow<ClaimedDeposit>(extraBufferCapacity = 16)
    val depositClaimed: SharedFlow<ClaimedDeposit> = _depositClaimed.asSharedFlow()

    private val _isCheckingPending = MutableStateFlow(false)
    val isCheckingPending: StateFlow<Boolean> = _isCheckingPending.asStateFlow()

    private val blockedMintQuoteTracker: BlockedMintQuoteTracker = BlockedMintQuoteTracker(
        onChanged = { notifyPendingWorkChanged() },
    )
    val blockedMintQuotes: StateFlow<Map<String, MintClaimFailureKind>> = blockedMintQuoteTracker.blocked

    private val pendingMonitor: ScruplePendingMonitor = ScruplePendingMonitor(
        scope = mirrorScope,
        hasActiveWork = {
            !isTorActiveProvider() &&
                (wallet?.state?.value ?: _snapshot.value)?.hasActivePendingWork(
                    blockedQuoteIds = blockedMintQuoteTracker.blockedIds
                ) == true
        },
        runCheck = {
            if (!isTorActiveProvider()) {
                recoverPending()
            }
        },
    )

    val history = ScrupleTxHistory(context)
    val transactions: StateFlow<List<ScrupleTx>> get() = history.entries

    val bearerOutbox = ScrupleBearerOutbox(context)
    val outboxTokens: StateFlow<List<ScrupleOutboxToken>> get() = bearerOutbox.entries

    init {
        history.reload(pubkeyHex)
        bearerOutbox.reload(pubkeyHex)
        updateWalletExists()
    }

    val sqisignPubkeyHex: String? get() = wallet?.sqisignPubkeyHex

    val joinedFedIds: List<String>
        get() = (wallet?.state?.value ?: _snapshot.value)?.federations?.map { it.federationId } ?: emptyList()

    val advertisedMints: List<ScrupleMintEntry>
        get() = (wallet?.state?.value ?: _snapshot.value)?.federations?.mapNotNull { fed ->
            fed.guardianUrls.firstOrNull()?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { url ->
                ScrupleMintEntry(fed.federationId, url)
            }
        } ?: emptyList()

    fun isTorBlocked(): Boolean = isTorActiveProvider()

    private fun requireClearnetAllowed() {
        if (isTorActiveProvider()) {
            throw ScrupleTorBlockedException()
        }
    }

    fun swapFeeGrains(federationId: String): Long? =
        (wallet?.state?.value ?: _snapshot.value)?.federations
            ?.firstOrNull { it.federationId.equals(federationId, ignoreCase = true) }
            ?.info?.swapFee?.value

    fun balanceForFederation(federationId: String): Long =
        (wallet?.state?.value ?: _snapshot.value)?.balances
            ?.firstOrNull { it.federationId.equals(federationId, ignoreCase = true) }
            ?.unspent?.value ?: 0L

    val balance: Grains? get() = (wallet?.state?.value ?: _snapshot.value)?.totalUnspent

    fun reload(pubkeyHex: String?) {
        disconnect()
        prefsName = pubkeyHex?.let { PREFS_BASE + it } ?: PREFS_BASE
        history.reload(pubkeyHex)
        bearerOutbox.reload(pubkeyHex)
        updateWalletExists()
    }

    fun hasWallet(): Boolean {
        if (closing.isDeleting) return false
        val wName = walletName()
        val wDir = ScrupleAndroidWallet.walletDir(context, wName)
        val hasLocalFiles = wDir.isDirectory && (wDir.list()?.isNotEmpty() == true)
        return hasLocalFiles || restoreBackupDir(wName).exists()
    }

    private fun updateWalletExists() {
        _walletExists.value = hasWallet()
    }

    /**
     * Opens an existing wallet locally (safe even while Tor is active, skipping federation
     * network join) — or creates a new 24-word wallet when explicitly requested by the user.
     */
    suspend fun openExistingOnly(): Boolean = withWalletLock {
        checkNotClosing()
        if (wallet != null) return@withWalletLock true
        val wName = walletName()
        reconcileOrphanedRestoreBackup(wName)
        if (!ScrupleAndroidWallet.exists(context, wName)) return@withWalletLock false
        val opened = ScrupleAndroidWallet.open(context, NETWORK, wName, autoRecover = false)
        attach(opened)
        if (!isTorActiveProvider()) {
            ensureDefaultFederation(opened)
        }
        true
    }

    suspend fun openOrCreate(): String? = withWalletLock {
        checkNotClosing()
        wallet?.let { existing ->
            attach(existing)
            if (!isTorActiveProvider()) ensureDefaultFederation(existing)
            return@withWalletLock null
        }
        val wName = walletName()
        reconcileOrphanedRestoreBackup(wName)
        try {
            when (val result = ScrupleAndroidWallet.openOrCreate(context, NETWORK, wName, autoRecover = false)) {
                is OpenOrCreateResult.Created -> {
                    Log.i(TAG, "Created new Scruple eCash wallet")
                    attach(result.wallet)
                    if (!isTorActiveProvider()) ensureDefaultFederation(result.wallet)
                    result.mnemonic
                }
                is OpenOrCreateResult.Opened -> {
                    attach(result.wallet)
                    if (!isTorActiveProvider()) ensureDefaultFederation(result.wallet)
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "openOrCreate failed", e)
            _lastError.value = e.message ?: "Failed to open Scruple wallet"
            throw e
        }
    }

    suspend fun restoreFromMnemonic(
        mnemonic: String,
        federationUrls: List<String> = listOf(DEFAULT_FEDERATION_URL),
        onProgress: (String) -> Unit = {},
    ): ScrupleRestoreReport = withWalletLock {
        checkNotClosing()
        requireClearnetAllowed()

        val words = normalizeMnemonicWords(mnemonic)
        if (words.size != 24) {
            throw IllegalArgumentException("Recovery phrase must be 24 words (entered ${words.size}).")
        }
        val normalized = words.joinToString(" ")
        if (!ScrupleMnemonic.validate(normalized)) {
            throw IllegalArgumentException("Invalid 24-word BIP-39 recovery phrase. Check spelling and word order.")
        }

        val fedUrls = federationUrls
            .mapNotNull(::normalizeFederationUrl)
            .distinctBy { it.lowercase() }
            .ifEmpty { listOf(DEFAULT_FEDERATION_URL) }

        val wName = walletName()
        reconcileOrphanedRestoreBackup(wName)
        val wDir = ScrupleAndroidWallet.walletDir(context, wName)
        val wasConnected = wallet != null

        val existingMnemonic = wallet?.let { openWallet ->
            runCatching { openWallet.mnemonic() }.getOrNull()
        } ?: if (ScrupleAndroidWallet.exists(context, wName)) {
            val probed = runCatching {
                ScrupleAndroidWallet.open(context, NETWORK, wName, autoRecover = false)
            }.getOrNull()
            try {
                probed?.let { runCatching { it.mnemonic() }.getOrNull() }
            } finally {
                runCatching { probed?.close() }
            }
        } else null

        val isSameWallet = existingMnemonic != null && normalizeMnemonicPhrase(existingMnemonic) == normalized

        if (isSameWallet) {
            onProgress("Opening your wallet…")
            val openedHere = wallet == null
            val w = wallet ?: ScrupleAndroidWallet.open(context, NETWORK, wName, autoRecover = false)
            try {
                val summaries = mutableListOf<RestoreSummary>()
                val failed = LinkedHashMap<String, String>()
                val scannedFedIds = HashSet<String>()
                var firstError: Exception? = null

                for (url in fedUrls) {
                    requireClearnetAllowed()
                    val host = formatFederationHost(url) ?: url
                    onProgress("Restoring your balance from $host…")
                    try {
                        val info = w.joinFederation(url)
                        if (scannedFedIds.add(info.federationId.lowercase())) {
                            summaries.add(w.restoreFederation(info.federationId))
                        }
                    } catch (e: Exception) {
                        if (firstError == null) firstError = e
                        failed[url] = e.message ?: "Could not reach federation"
                    }
                }
                if (summaries.isEmpty()) {
                    throw firstError ?: IllegalStateException("Could not reach any Scruple federation to restore.")
                }
                val snap = w.refresh()
                attach(w)
                _snapshot.value = snap
                setSeedBackupAcknowledged(true)
                val addedMintTxs = recordRestoredMintNotes(snap)
                return@withWalletLock buildRestoreReport(summaries, snap, addedMintTxs, failed, false)
            } catch (e: Exception) {
                if (openedHere && wallet !== w) runCatching { w.close() }
                throw e
            }
        }

        val hadExistingDir = wDir.exists()
        val backupDir: File? = if (hadExistingDir) restoreBackupDir(wName) else null

        pendingMonitor.stop()
        snapshotJob?.cancel()
        snapshotJob = null
        runCatching { wallet?.close() }
        wallet = null
        _isConnected.value = false
        _snapshot.value = null

        if (backupDir != null) {
            runCatching { backupDir.deleteRecursively() }
            if (!moveDirectory(wDir, backupDir)) {
                if (wasConnected) {
                    runCatching {
                        attach(ScrupleAndroidWallet.open(context, NETWORK, wName, autoRecover = false))
                    }
                }
                throw IllegalStateException("Could not back up existing Scruple wallet before restore.")
            }
        }

        var restoredWallet: ScrupleWallet? = null
        val summaries = mutableListOf<RestoreSummary>()
        val failed = LinkedHashMap<String, String>()
        val scannedFedIds = HashSet<String>()
        var firstError: Exception? = null
        val committedWallet: ScrupleWallet
        val committedSnap: WalletSnapshot

        try {
            for (url in fedUrls) {
                requireClearnetAllowed()
                val host = formatFederationHost(url) ?: url
                onProgress("Restoring your balance from $host…")
                val current = restoredWallet
                if (current == null) {
                    try {
                        val res = ScrupleAndroidWallet.restore(context, NETWORK, normalized, listOf(url), wName)
                        restoredWallet = res.wallet
                        for (summary in res.summaries) {
                            scannedFedIds.add(summary.federationId.lowercase())
                            summaries.add(summary)
                        }
                    } catch (e: Exception) {
                        if (firstError == null) firstError = e
                        failed[url] = e.message ?: "Could not reach federation"
                        runCatching { wDir.deleteRecursively() }
                    }
                } else {
                    try {
                        val info = current.joinFederation(url)
                        if (scannedFedIds.add(info.federationId.lowercase())) {
                            summaries.add(current.restoreFederation(info.federationId))
                        }
                    } catch (e: Exception) {
                        failed[url] = e.message ?: "Could not reach federation"
                    }
                }
            }
            committedWallet = restoredWallet
                ?: throw (firstError ?: IllegalStateException("Could not reach any Scruple federation to restore."))
            committedSnap = committedWallet.refresh()
        } catch (e: Exception) {
            runCatching { restoredWallet?.close() }
            runCatching { wDir.deleteRecursively() }
            if (backupDir != null && backupDir.exists()) {
                if (moveDirectory(backupDir, wDir) && wasConnected) {
                    runCatching {
                        attach(ScrupleAndroidWallet.open(context, NETWORK, wName, autoRecover = false))
                    }
                }
            }
            if (wallet == null) {
                _isConnected.value = false
                _snapshot.value = null
            }
            throw e
        }

        mintedRecorded.clear()
        blockedMintQuoteTracker.clearAll()
        prefs.edit()
            .remove("published_profile_sig")
            .putBoolean("seed_backup_acked", true)
            .apply()
        history.clear()

        attach(committedWallet)
        _snapshot.value = committedSnap
        val addedMintTxs = runCatching { recordRestoredMintNotes(committedSnap) }.getOrDefault(0)
        backupDir?.let { runCatching { it.deleteRecursively() } }
        buildRestoreReport(summaries, committedSnap, addedMintTxs, failed, hadExistingDir)
    }

    suspend fun joinFederation(url: String): FederationInfo = withWalletLock {
        requireClearnetAllowed()
        val safeUrl = normalizeFederationUrl(url)
            ?: throw IllegalArgumentException("Enter a valid public https:// federation URL")
        val w = requireWallet()
        val info = w.joinFederation(safeUrl)
        _snapshot.value = w.state.value
        info
    }

    suspend fun ensureFederationJoined(fedId: String, url: String) = withWalletLock {
        requireClearnetAllowed()
        val safeUrl = normalizeFederationUrl(url)
            ?: throw IllegalArgumentException("Invalid federation URL")
        val w = requireWallet()
        val alreadyJoined = w.state.value.federations.any { it.federationId.equals(fedId, ignoreCase = true) }
        if (!alreadyJoined) {
            val info = w.joinFederation(safeUrl)
            _snapshot.value = w.state.value
            if (!info.federationId.equals(fedId, ignoreCase = true)) {
                throw IllegalStateException("Federation ID mismatch for $safeUrl")
            }
        }
    }

    suspend fun send(amount: Grains, memo: String = "", federationId: String? = null): SendReceipt = withWalletLock {
        requireClearnetAllowed()
        val receipt = requireWallet().send(amount, memo, federationId)
        history.record(ScrupleTxKind.SENT, amount.value, memo, federationId)
        bearerOutbox.record(receipt.token, amount.value, memo)
        receipt
    }

    suspend fun sendP2pkWithContext(
        amount: Grains,
        receiverPubkeyHex: String,
        contextHashHex: String,
        saltHex: String,
        federationId: String? = null,
        nostrRecipient: String? = null
    ): SendReceipt = withWalletLock {
        requireClearnetAllowed()
        val receipt = requireWallet().sendP2pkWithContext(
            amount = amount,
            receiverPubkeyHex = receiverPubkeyHex,
            contextHashHex = contextHashHex,
            saltHex = saltHex,
            federationId = federationId
        )
        history.record(
            ScrupleTxKind.TIP_SENT,
            amount.value,
            federationId = federationId,
            counterpartyPubkey = nostrRecipient
        )
        receipt
    }

    suspend fun receive(
        token: String,
        isTip: Boolean = false,
        tipperPubkey: String? = null,
        historyId: String? = null,
        historyMemo: String = "",
        timestampSec: Long = System.currentTimeMillis() / 1000,
    ): ReceiveReceipt = withWalletLock {
        requireClearnetAllowed()
        val w = requireWallet()
        val info = ScrupleToken.inspectOrNull(token)
            ?: throw IllegalArgumentException("Invalid Scruple eCash token.")
        val fedLower = info.federationId.lowercase()
        val alreadyJoined = w.state.value.federations.any { it.federationId.equals(fedLower, ignoreCase = true) }
        if (!alreadyJoined) {
            val safeGateway = normalizeFederationUrl(info.gatewayUrl)
                ?: throw IllegalArgumentException("Token references an invalid or private federation URL.")
            val host = formatFederationHost(safeGateway) ?: safeGateway
            throw IllegalStateException("Join federation $host in Federations before claiming this token.")
        }
        val receipt = w.receive(token)
        history.record(
            kind = if (isTip) ScrupleTxKind.TIP_RECEIVED else ScrupleTxKind.RECEIVED,
            amountGrains = receipt.note.amount.value,
            memo = historyMemo,
            federationId = receipt.note.federationId,
            counterpartyPubkey = if (isTip) tipperPubkey else null,
            id = historyId,
            timestampSec = timestampSec,
        )
        receipt
    }

    suspend fun requestMintQuote(amount: Grains, federationId: String? = null): MintQuote = withWalletLock {
        requireClearnetAllowed()
        val w = requireWallet()
        val quote = w.requestMintQuote(amount, federationId)
        _snapshot.value = w.state.value
        pendingMonitor.notifyWorkChanged()
        quote
    }

    suspend fun pollMintQuote(quoteId: String, federationId: String? = null): MintQuote = withWalletLock {
        requireClearnetAllowed()
        val w = requireWallet()
        val quote = w.pollMintQuote(quoteId, federationId)
        blockedMintQuoteTracker.onQuotePolled(quote)
        _snapshot.value = w.state.value
        pendingMonitor.notifyWorkChanged()
        quote
    }

    suspend fun mintQuote(quoteId: String, federationId: String? = null): MintReceipt = withWalletLock {
        requireClearnetAllowed()
        val w = requireWallet()
        val receipt = try {
            w.mint(quoteId, federationId)
        } catch (e: Exception) {
            blockedMintQuoteTracker.onMintFailure(quoteId, e)
            throw e
        }
        blockedMintQuoteTracker.onMintSuccess(quoteId)
        _snapshot.value = w.state.value
        recordMintedDeposit(
            quoteId = quoteId,
            amountGrains = receipt.note.amount.value,
            federationId = receipt.note.federationId.ifBlank { federationId },
        )
        receipt
    }

    fun watchMintQuote(
        quoteId: String,
        federationId: String? = null,
        pollIntervalMs: Long = 5_000L,
    ): Flow<MintProgress> = flow {
        while (currentCoroutineContext().isActive) {
            val quote = pollMintQuote(quoteId, federationId)
            when (quote.state) {
                MintQuoteState.UNPAID -> emit(MintProgress.WaitingForPayment(quote))
                MintQuoteState.SEEN_MEMPOOL -> {
                    if (quote.confirmations > 0) {
                        emit(MintProgress.Confirming(quote.confirmations, quote.requiredConfirmations, quote))
                    } else {
                        emit(MintProgress.SeenInMempool(quote))
                    }
                }
                MintQuoteState.PAID -> {
                    emit(MintProgress.Paid(quote))
                    emit(MintProgress.Minting(quote))
                    val receipt = mintQuote(quoteId, federationId)
                    emit(MintProgress.Minted(receipt))
                    return@flow
                }
                MintQuoteState.ISSUED -> {
                    emit(MintProgress.AlreadyIssued(quote))
                    return@flow
                }
                MintQuoteState.EXPIRED -> {
                    emit(MintProgress.Expired(quote))
                    return@flow
                }
                MintQuoteState.DOUBLE_SPEND_DETECTED -> {
                    emit(MintProgress.DoubleSpendDetected(quote))
                    return@flow
                }
            }
            delay(pollIntervalMs)
        }
    }

    suspend fun melt(address: String, amount: Grains, federationId: String? = null): MeltSubmission = withWalletLock {
        requireClearnetAllowed()
        val submission = requireWallet().melt(address.trim(), amount, MeltSpeed.BATCHED, federationId = federationId)
        history.record(ScrupleTxKind.WITHDRAW, amount.value, address.trim(), federationId)
        submission
    }

    fun isValidL1Address(address: String): Boolean = ScrupleAddress.isValid(address.trim(), NETWORK)

    suspend fun mnemonic(): String = withWalletLock { requireWallet().mnemonic() }

    suspend fun refresh() = withWalletLock {
        if (isTorActiveProvider()) return@withWalletLock
        try {
            wallet?.refresh()
        } catch (e: Exception) {
            Log.w(TAG, "refresh failed: ${e.message}")
        }
    }

    suspend fun recoverPending(): RecoverySummary? = withWalletLock {
        if (isTorActiveProvider()) return@withWalletLock null
        val w = wallet ?: return@withWalletLock null
        _isCheckingPending.value = true
        try {
            val beforeSnap = w.state.value
            val beforeNoteIds = beforeSnap.notes.map { it.id }.toSet()
            val beforeQuotesById = beforeSnap.pendingMints.associateBy { it.quoteId }
            val beforeUnspent = beforeSnap.totalUnspent.value

            val summary = w.recoverPending()
            val afterSnap = w.state.value
            _snapshot.value = afterSnap

            blockedMintQuoteTracker.reconcileRecovery(
                recoveryErrors = summary.errors,
                recoveredMints = summary.recoveredMints,
                afterPendingMints = afterSnap.pendingMints,
            )

            val unrecordedMints = summary.recoveredMints.filter { mintedRecorded.add(it) }
            if (unrecordedMints.isNotEmpty()) {
                val hadOtherRecoveries = summary.recoveredSends.isNotEmpty() ||
                    summary.recoveredReceives.isNotEmpty() ||
                    summary.recoveredMelts.isNotEmpty()
                val deposits = extractRecoveredDeposits(
                    recoveredQuoteIds = unrecordedMints,
                    hadOtherRecoveries = hadOtherRecoveries,
                    beforeNoteIds = beforeNoteIds,
                    afterNotes = afterSnap.notes,
                    beforeQuotesById = beforeQuotesById,
                    fallbackDeltaGrains = (afterSnap.totalUnspent.value - beforeUnspent).coerceAtLeast(0L),
                )
                for (deposit in deposits) {
                    history.record(ScrupleTxKind.DEPOSIT, deposit.amountGrains, "L1 deposit", deposit.federationId)
                    _depositClaimed.tryEmit(deposit)
                }
            }
            summary
        } catch (e: Exception) {
            Log.w(TAG, "recoverPending failed: ${e.message}")
            null
        } finally {
            _isCheckingPending.value = false
        }
    }

    suspend fun checkPendingDepositsNow(pollQuoteStates: Boolean = false): List<String> {
        if (isTorActiveProvider()) return listOf(ScrupleTorBlockedException().message!!)
        return runCheckPendingDeposits(
            pollQuoteStates = pollQuoteStates,
            blockedTracker = blockedMintQuoteTracker,
            recoverPending = { recoverPending() },
            currentPendingMints = { _snapshot.value?.pendingMints ?: emptyList() },
            pollMintQuote = { quoteId, fedId -> pollMintQuote(quoteId, fedId) },
            mintQuote = { quoteId, fedId -> mintQuote(quoteId, fedId) },
            onQuoteError = { quoteId, e, msg ->
                Log.w(TAG, "pollMintQuote($quoteId) failed: ${e.message ?: msg}")
            },
        )
    }

    fun onAppPause() = pendingMonitor.onAppPause()

    fun onAppResume() {
        if (!isTorActiveProvider()) pendingMonitor.onAppResume()
    }

    fun triggerPendingCheck(force: Boolean = false) {
        if (wallet != null && !isTorActiveProvider()) pendingMonitor.triggerCheck(force = force)
    }

    fun disconnect() {
        pendingMonitor.stop()
        snapshotJob?.cancel()
        snapshotJob = null
        val oldWallet = wallet
        wallet = null
        if (oldWallet != null) {
            runCatching { oldWallet.close() }
        }
        mintedRecorded.clear()
        blockedMintQuoteTracker.clearAll()
        _isConnected.value = false
        _lastError.value = null
        _isCheckingPending.value = false
        _snapshot.value = null
    }

    private fun deleteWallet() {
        disconnect()
        val wName = walletName()
        val dir = ScrupleAndroidWallet.walletDir(context, wName)
        val backupDir = restoreBackupDir(wName)
        runCatching { dir.deleteRecursively() }
        runCatching { backupDir.deleteRecursively() }
        prefs.edit().clear().apply()
        history.clear()
        bearerOutbox.clear()
    }

    fun beginClosing(delete: Boolean) {
        closing.begin(delete)
        _isConnected.value = false
        updateWalletExists()
    }

    suspend fun finishClosing(delete: Boolean) {
        try {
            withWalletLock {
                val current = wallet
                if (delete) deleteWallet() else disconnect()
                runCatching { current?.close() }
            }
        } finally {
            closing.finish(delete)
            updateWalletExists()
        }
    }

    fun isSeedBackupAcknowledged(): Boolean = prefs.getBoolean("seed_backup_acked", false)
    fun setSeedBackupAcknowledged(acked: Boolean) {
        prefs.edit().putBoolean("seed_backup_acked", acked).apply()
    }

    fun getLastPublishedProfileSignature(): String? = prefs.getString("published_profile_sig", null)
    fun setLastPublishedProfileSignature(sig: String) {
        prefs.edit().putString("published_profile_sig", sig).apply()
    }

    fun inspectToken(token: String): money.scruple.ecash.TokenInfo? = ScrupleToken.inspectOrNull(token)
    fun extractToken(text: String): String? = ScrupleToken.extractFromText(text)

    private fun walletName(): String {
        val pub = prefsName.removePrefix(PREFS_BASE)
        val base = if (pub.isBlank() || pub == prefsName) "default" else pub
        return "mainnet_$base"
    }

    private suspend inline fun <T> withWalletLock(crossinline block: suspend () -> T): T =
        operationGate.run { block() }

    private fun requireWallet(): ScrupleWallet {
        checkNotClosing()
        return wallet ?: throw IllegalStateException("Scruple wallet is not open")
    }

    private fun checkNotClosing() {
        check(!closing.isClosing) { "Scruple wallet is closing" }
    }

    private fun notifyPendingWorkChanged(): Unit {
        pendingMonitor.notifyWorkChanged()
    }

    private fun recordMintedDeposit(quoteId: String, amountGrains: Long, federationId: String?) {
        if (mintedRecorded.add(quoteId)) {
            history.record(ScrupleTxKind.DEPOSIT, amountGrains, "L1 deposit", federationId)
            _depositClaimed.tryEmit(ClaimedDeposit(amountGrains, listOf(quoteId), federationId))
        }
    }

    private fun recordRestoredMintNotes(snapshot: WalletSnapshot): Int {
        val hostsByFedId = snapshot.federations.mapNotNull { fed ->
            val host = formatFederationHost(fed.guardianUrls.firstOrNull()) ?: return@mapNotNull null
            fed.federationId.lowercase() to host
        }.toMap()
        val mintTxs = buildRestoredMintTransactions(snapshot.notes, hostsByFedId)
        return history.mergeRestored(mintTxs)
    }

    private fun buildRestoreReport(
        summaries: List<RestoreSummary>,
        snapshot: WalletSnapshot,
        addedMintTxs: Int,
        failedFederations: Map<String, String>,
        replacedExistingWallet: Boolean,
    ): ScrupleRestoreReport = ScrupleRestoreReport(
        summaries = summaries,
        restoredBalanceGrains = snapshot.totalUnspent.value,
        unspentNotesRestored = summaries.sumOf { it.unspentNotesRestored },
        totalHintsFound = summaries.sumOf { it.totalHintsFound },
        federationsScanned = summaries.size,
        restoredMintTxCount = addedMintTxs,
        failedFederations = failedFederations,
        replacedExistingWallet = replacedExistingWallet,
    )

    private fun restoreBackupDir(wName: String): File {
        val wDir = ScrupleAndroidWallet.walletDir(context, wName)
        return File(wDir.parentFile, "${wName}_restore_backup")
    }

    private fun reconcileOrphanedRestoreBackup(wName: String) {
        val wDir = ScrupleAndroidWallet.walletDir(context, wName)
        val backupDir = restoreBackupDir(wName)
        if (!backupDir.exists()) return
        if (!wDir.exists()) moveDirectory(backupDir, wDir)
        else runCatching { backupDir.deleteRecursively() }
    }

    private fun moveDirectory(src: File, dst: File): Boolean {
        if (src.renameTo(dst)) return true
        return runCatching {
            src.copyRecursively(dst, overwrite = true) && src.deleteRecursively()
        }.getOrDefault(false)
    }

    private fun attach(w: ScrupleWallet) {
        if (wallet === w && _isConnected.value) return
        wallet = w
        _snapshot.value = w.state.value
        _isConnected.value = !closing.isClosing
        updateWalletExists()
        _lastError.value = null
        snapshotJob?.cancel()
        snapshotJob = mirrorScope.launch {
            w.state.collect {
                _snapshot.value = it
                if (!isTorActiveProvider() &&
                    it.hasActivePendingWork(blockedQuoteIds = blockedMintQuoteTracker.blockedIds)
                ) {
                    pendingMonitor.notifyWorkChanged()
                }
            }
        }
        pendingMonitor.start(runImmediately = false)
    }

    private suspend fun ensureDefaultFederation(w: ScrupleWallet) {
        if (isTorActiveProvider()) return
        if (w.state.value.federations.isEmpty()) {
            try {
                w.joinFederation(DEFAULT_FEDERATION_URL)
                _snapshot.value = w.state.value
            } catch (e: Exception) {
                Log.w(TAG, "Could not join default federation: ${e.message}")
            }
        }
    }
}

internal class ScrupleOperationGate(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val mutex = Mutex()
    suspend fun <T> run(block: suspend () -> T): T =
        withContext(dispatcher) { mutex.withLock { block() } }
}
