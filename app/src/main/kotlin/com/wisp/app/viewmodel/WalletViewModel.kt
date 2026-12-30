package com.wisp.app.viewmodel

import android.content.ContentResolver
import android.content.pm.PackageManager
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.Bolt11
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.Nip47
import com.wisp.app.nostr.Nip57
import com.wisp.app.nostr.Nip78
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.RemoteSigner
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.NwcRepository
import com.wisp.app.repo.SigningMode
import com.wisp.app.repo.WalletMode
import com.wisp.app.repo.WalletModeRepository
import com.wisp.app.repo.WalletProvider
import com.wisp.app.repo.WalletTransaction
import com.wisp.app.repo.ZapSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

sealed class WalletState {
    object NotConnected : WalletState()
    object Connecting : WalletState()
    data class Connected(val balanceMsats: Long) : WalletState()
    data class Error(val message: String) : WalletState()
}

sealed class NwcRestoreState {
    object Idle : NwcRestoreState()
    object Searching : NwcRestoreState()
    data class Found(val uri: String, val createdAt: Long) : NwcRestoreState()
    object NotFound : NwcRestoreState()
}

sealed class FeeState {
    object Idle : FeeState()
    object Loading : FeeState()
    data class Estimated(val feeSats: Long) : FeeState()
    object Unavailable : FeeState()
}

sealed class WalletPage {
    object Home : WalletPage()
    object NwcSetup : WalletPage()
    data class NwcExport(val connectionString: String) : WalletPage()
    object SendInput : WalletPage()
    object ScanQR : WalletPage()
    data class SendAmount(val address: String) : WalletPage()
    data class SendConfirm(
        val invoice: String,
        val amountSats: Long?,
        val paymentHash: String?,
        val description: String?
    ) : WalletPage()
    data class Sending(val invoice: String) : WalletPage()
    data class SendResult(val success: Boolean, val message: String) : WalletPage()
    object ReceiveAmount : WalletPage()
    data class ReceiveInvoice(val invoice: String, val amountSats: Long) : WalletPage()
    data class ReceiveSuccess(val amountSats: Long) : WalletPage()
    object Transactions : WalletPage()
    object Settings : WalletPage()
    object DeleteWalletConfirm : WalletPage()
}

class WalletViewModel(
    val nwcRepo: NwcRepository,
    val walletModeRepo: WalletModeRepository,
    val eventRepo: EventRepository,
    val relayPool: RelayPool,
    val keyRepo: KeyRepository,
    private val contentResolver: ContentResolver? = null,
    private val packageManager: PackageManager? = null
) : ViewModel() {
    private val accountScope = AccountSessionScope(viewModelScope)
    private var accountSuspended = false
    var externalSigner: NostrSigner? = null

    private val _walletMode = MutableStateFlow(
        walletModeRepo.getMode().let { if (it == WalletMode.NWC) WalletMode.NWC else WalletMode.NONE }
    )
    val walletMode: StateFlow<WalletMode> = _walletMode

    private val activeProvider: WalletProvider
        get() = nwcRepo

    private val _walletState = MutableStateFlow<WalletState>(
        if (activeProvider.hasConnection()) WalletState.Connecting else WalletState.NotConnected
    )
    val walletState: StateFlow<WalletState> = _walletState

    private val _connectionString = MutableStateFlow("")
    val connectionString: StateFlow<String> = _connectionString

    /** Live status lines emitted during connection */
    private val _statusLines = MutableStateFlow<List<String>>(emptyList())
    val statusLines: StateFlow<List<String>> = _statusLines

    // Page navigation
    private val pageStack = mutableListOf<WalletPage>(WalletPage.Home)
    private val _currentPage = MutableStateFlow<WalletPage>(WalletPage.Home)
    val currentPage: StateFlow<WalletPage> = _currentPage

    // Send flow
    private val _sendInput = MutableStateFlow("")
    val sendInput: StateFlow<String> = _sendInput

    private val _sendAmount = MutableStateFlow("")
    val sendAmount: StateFlow<String> = _sendAmount

    private val _sendError = MutableStateFlow<String?>(null)
    val sendError: StateFlow<String?> = _sendError

    // Receive flow
    private val _receiveAmount = MutableStateFlow("")
    val receiveAmount: StateFlow<String> = _receiveAmount

    // Transactions
    private val _transactions = MutableStateFlow<List<WalletTransaction>>(emptyList())
    val transactions: StateFlow<List<WalletTransaction>> = _transactions

    private val _transactionsError = MutableStateFlow<String?>(null)
    val transactionsError: StateFlow<String?> = _transactionsError

    /** Incremented when new profiles arrive for transaction counterparties, to trigger UI refresh. */
    private val _profileRefreshKey = MutableStateFlow(0)
    val profileRefreshKey: StateFlow<Int> = _profileRefreshKey

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _feeState = MutableStateFlow<FeeState>(FeeState.Idle)
    val feeState: StateFlow<FeeState> = _feeState

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore

    private val _hasMoreTransactions = MutableStateFlow(true)
    val hasMoreTransactions: StateFlow<Boolean> = _hasMoreTransactions

    // Lightning address (from NWC URI lud16 if present)
    private val _lightningAddress = MutableStateFlow<String?>(null)
    val lightningAddress: StateFlow<String?> = _lightningAddress

    // NWC node info (alias + supported methods) — fetched once post-connect.
    val nwcNodeAlias: StateFlow<String?> = nwcRepo.nodeAlias
    val nwcSupportedMethods: StateFlow<List<String>> = nwcRepo.supportedMethods
    val nwcConnectionInfo: StateFlow<NwcRepository.ConnectionInfo?> = nwcRepo.connectionInfo

    // NWC connection-string restore from NIP-78 backup (per NWC_BACKUP_PARITY.md)
    private val _nwcRestoreState = MutableStateFlow<NwcRestoreState>(NwcRestoreState.Idle)
    val nwcRestoreState: StateFlow<NwcRestoreState> = _nwcRestoreState
    private var nwcRestoreJob: Job? = null

    private var connectJob: Job? = null
    private var statusCollectJob: Job? = null
    private var connectionMonitorJob: Job? = null
    private val httpClient get() = HttpClientFactory.getGeneralClient()

    init {
        relayPool.registerDedupBypass("nwc-restore-")

        if (_walletMode.value == WalletMode.NWC && nwcRepo.hasConnection()) {
            val savedUri = nwcRepo.getConnectionString() ?: ""
            _connectionString.value = savedUri
            Nip47.parseConnectionString(savedUri)?.lud16?.let { _lightningAddress.value = it }
            connectNwcWallet(savedUri)
        }

        // Auto-navigate to success screen when an incoming payment is received
        viewModelScope.launch {
            nwcRepo.paymentReceived.collect { amountMsats ->
                if (!accountSuspended && _walletMode.value == WalletMode.NWC && _currentPage.value is WalletPage.ReceiveInvoice) {
                    val amountSats = amountMsats / 1000
                    pageStack.removeAt(pageStack.lastIndex)
                    val successPage = WalletPage.ReceiveSuccess(amountSats)
                    pageStack.add(successPage)
                    _currentPage.value = successPage
                    refreshBalance()
                }
            }
        }
    }

    private fun clearWalletDisplayState() {
        _transactions.value = emptyList()
        _transactionsError.value = null
        _hasMoreTransactions.value = true
        _lightningAddress.value = null
    }

    // --- Navigation ---

    fun navigateTo(page: WalletPage) {
        pageStack.add(page)
        _currentPage.value = page
    }

    fun navigateBack(): Boolean {
        if (pageStack.size <= 1) return false
        val leaving = pageStack.removeAt(pageStack.lastIndex)
        if (leaving is WalletPage.SendConfirm) clearFeeState()
        _currentPage.value = pageStack.last()
        return true
    }

    fun navigateHome() {
        pageStack.clear()
        pageStack.add(WalletPage.Home)
        _currentPage.value = WalletPage.Home
        _sendInput.value = ""
        _sendAmount.value = ""
        _sendError.value = null
        _receiveAmount.value = ""
    }

    val isOnHome: Boolean get() = pageStack.size <= 1

    fun selectNwcMode() {
        navigateTo(WalletPage.NwcSetup)
        searchNwcBackup()
    }

    // --- NWC backup (NIP-78 kind 30078, d=nwc-wallet-backup) ---

    fun searchNwcBackup() {
        val signer = buildSigner() ?: run {
            _nwcRestoreState.value = NwcRestoreState.NotFound
            return
        }
        if (_nwcRestoreState.value is NwcRestoreState.Searching) return
        nwcRestoreJob?.cancel()
        _nwcRestoreState.value = NwcRestoreState.Searching
        nwcRestoreJob = accountScope.launch {
            try {
                relayPool.ensureWriteRelaysConnected()
                val pubkey = signer.pubkeyHex
                val subId = "nwc-restore-${System.currentTimeMillis()}"
                val filter = Nip78.nwcBackupFilter(pubkey)
                val seenIds = mutableSetOf<String>()
                val events = mutableListOf<NostrEvent>()
                var eoseCount = 0
                val collectJob = launch {
                    relayPool.relayEvents.collect { relayEvent: RelayEvent ->
                        val ev = relayEvent.event
                        if (relayEvent.subscriptionId == subId &&
                            ev.kind == Nip78.KIND &&
                            ev.pubkey.equals(pubkey, ignoreCase = true) &&
                            seenIds.add(ev.id)
                        ) {
                            events.add(ev)
                        }
                    }
                }
                val eoseJob = launch {
                    relayPool.eoseSignals.collect { id ->
                        if (id == subId) eoseCount++
                    }
                }
                yield()
                val allCount = relayPool.getRelayUrls().size
                val minEose = (allCount * 2 + 2) / 3
                relayPool.sendToAll(ClientMessage.req(subId, filter))
                withTimeoutOrNull(10_000) {
                    while (eoseCount < allCount) {
                        delay(200)
                        if (eoseCount >= minEose && events.isNotEmpty()) break
                    }
                }
                collectJob.cancel()
                eoseJob.cancel()
                relayPool.closeOnAllRelays(subId)

                val newest = events
                    .filter { !it.content.isBlank() }
                    .maxByOrNull { it.created_at }
                if (newest == null) {
                    _nwcRestoreState.value = NwcRestoreState.NotFound
                    return@launch
                }
                val uri = withContext(Dispatchers.Default) {
                    Nip78.decryptNwcBackup(signer, newest)
                }
                if (uri.isNullOrBlank()) {
                    _nwcRestoreState.value = NwcRestoreState.NotFound
                } else {
                    val active = nwcRepo.getConnectionString()
                    if (active != null && active.trim() == uri.trim()) {
                        _nwcRestoreState.value = NwcRestoreState.NotFound
                    } else {
                        _nwcRestoreState.value = NwcRestoreState.Found(uri, newest.created_at)
                    }
                }
            } catch (_: Exception) {
                _nwcRestoreState.value = NwcRestoreState.NotFound
            }
        }
    }

    fun restoreFromNwcBackup() {
        val state = _nwcRestoreState.value
        if (state is NwcRestoreState.Found) {
            _nwcRestoreState.value = NwcRestoreState.Idle
            _connectionString.value = state.uri
            connectNwcWallet(state.uri, verifySetup = true)
        }
    }

    fun dismissNwcRestore() {
        nwcRestoreJob?.cancel()
        _nwcRestoreState.value = NwcRestoreState.Idle
    }

    private suspend fun publishNwcBackup(uri: String) {
        val signer = buildSigner() ?: return
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return
        try {
            relayPool.ensureWriteRelaysConnected()
            val event = withContext(Dispatchers.Default) {
                Nip78.createNwcBackupEvent(signer, trimmed)
            }
            val sent = relayPool.sendToWriteRelays(ClientMessage.event(event))
            Log.d("NwcBackup", "publish: sent to $sent relays")
        } catch (e: Exception) {
            Log.d("NwcBackup", "publish failed (non-fatal): ${e.message}")
        }
    }

    // --- NWC Connection ---

    fun updateConnectionString(value: String) {
        _connectionString.value = value
    }

    fun connectNwcWallet(
        uri: String = _connectionString.value,
        silent: Boolean = false,
        verifySetup: Boolean = false
    ) {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return

        val parsed = Nip47.parseConnectionString(trimmed)
        if (parsed == null) {
            _walletState.value = WalletState.Error("Invalid connection string")
            return
        }

        walletModeRepo.setMode(WalletMode.NWC)
        _walletMode.value = WalletMode.NWC

        _statusLines.value = emptyList()
        if (!silent) _walletState.value = WalletState.Connecting
        nwcRepo.saveConnectionString(trimmed)
        _connectionString.value = trimmed
        _lightningAddress.value = parsed.lud16

        startStatusCollection(nwcRepo)
        nwcRepo.connect()
        startConnectionMonitor(nwcRepo, verifySetup = verifySetup)
    }

    fun showNwcExport() {
        val uri = nwcRepo.getConnectionString() ?: return
        navigateTo(WalletPage.NwcExport(uri))
    }

    private fun startStatusCollection(provider: WalletProvider) {
        statusCollectJob?.cancel()
        statusCollectJob = accountScope.launch {
            provider.statusLog.collect { line ->
                _statusLines.value = _statusLines.value + line
            }
        }
    }

    private fun startConnectionMonitor(provider: WalletProvider, verifySetup: Boolean = false) {
        connectJob?.cancel()
        connectJob = accountScope.launch {
            val connected = withTimeoutOrNull(20_000L) {
                provider.isConnected.first { it }
            }
            if (connected == null && _walletState.value !is WalletState.Connected) {
                _statusLines.value = _statusLines.value + "Connection timed out"
                _walletState.value = WalletState.Error("Connection timed out")
            }
        }

        connectionMonitorJob?.cancel()
        connectionMonitorJob = accountScope.launch {
            var verified = false
            provider.isConnected.collect { connected ->
                if (connected) {
                    var verifiedBalanceMsats: Long? = null
                    if (verifySetup && !verified) {
                        verified = true
                        val outcome = nwcRepo.verify(NWC_VERIFY_TIMEOUT_MS)
                        if (outcome !is NwcRepository.VerifyOutcome.Confirmed) {
                            failNwcSetup(nwcSetupFailureMessage(outcome))
                            return@collect
                        }
                        verifiedBalanceMsats = outcome.balanceMsats
                    }
                    val result = verifiedBalanceMsats?.let { Result.success(it) }
                        ?: provider.fetchBalance()
                    result.fold(
                        onSuccess = { balanceMsats ->
                            _walletState.value = WalletState.Connected(balanceMsats)
                            launch { loadTransactions() }
                        },
                        onFailure = { e ->
                            if (_walletState.value !is WalletState.Connected) {
                                _walletState.value = WalletState.Error(e.message ?: "Failed to fetch balance")
                            }
                        }
                    )
                    launch { nwcRepo.fetchNodeInfo() }
                    val uri = nwcRepo.getConnectionString()
                    if (!uri.isNullOrBlank()) {
                        launch { publishNwcBackup(uri) }
                    }
                    val page = _currentPage.value
                    if (page is WalletPage.NwcSetup) {
                        pageStack.clear()
                        pageStack.add(WalletPage.Home)
                        _currentPage.value = WalletPage.Home
                    }
                }
            }
        }
    }

    private fun failNwcSetup(message: String) {
        statusCollectJob?.cancel()
        statusCollectJob = null
        connectJob?.cancel()
        connectionMonitorJob?.cancel()
        _walletState.value = WalletState.Error(message)
        viewModelScope.launch { nwcRepo.disconnectAndJoin() }
    }

    fun refreshBalance() {
        accountScope.launch {
            val result = activeProvider.fetchBalance()
            result.fold(
                onSuccess = { balanceMsats ->
                    _walletState.value = WalletState.Connected(balanceMsats)
                },
                onFailure = { e ->
                    if (_walletState.value !is WalletState.Connected) {
                        _walletState.value = WalletState.Error(e.message ?: "Failed to fetch balance")
                    }
                }
            )
        }
    }

    fun deleteWallet() {
        disconnectWallet()
    }

    fun disconnectWallet() {
        connectJob?.cancel()
        statusCollectJob?.cancel()
        connectionMonitorJob?.cancel()

        if (_walletMode.value == WalletMode.NWC || nwcRepo.hasConnection()) {
            nwcRepo.disconnect()
            nwcRepo.clearConnection()
        }

        walletModeRepo.setMode(WalletMode.NONE)
        _walletMode.value = WalletMode.NONE
        _walletState.value = WalletState.NotConnected
        _connectionString.value = ""
        _statusLines.value = emptyList()
        clearWalletDisplayState()
        navigateHome()
    }

    /**
     * Suspend the active wallet connection for an account switch without clearing
     * stored credentials. The new account's wallet will be loaded by refreshState()
     * after the repo reload completes.
     */
    suspend fun suspendForAccountSwitch() {
        accountSuspended = true
        navigateHome()
        accountScope.stop()
        withTimeoutOrNull(2_000L) {
            nwcRepo.disconnectAndJoin()
        }

        _walletMode.value = WalletMode.NONE
        _walletState.value = WalletState.NotConnected
        _connectionString.value = ""
        _statusLines.value = emptyList()
        clearWalletDisplayState()
        clearFeeState()
        _isLoading.value = false
        _isLoadingMore.value = false
        _nwcRestoreState.value = NwcRestoreState.Idle
    }

    fun refreshState() {
        accountScope.start()
        accountSuspended = false
        val mode = walletModeRepo.getMode()
        _walletMode.value = if (mode == WalletMode.NWC) WalletMode.NWC else WalletMode.NONE
        if (_walletMode.value != WalletMode.NWC || !nwcRepo.hasConnection()) {
            _walletState.value = WalletState.NotConnected
            _lightningAddress.value = null
            return
        }

        val uri = nwcRepo.getConnectionString() ?: ""
        _connectionString.value = uri
        _lightningAddress.value = Nip47.parseConnectionString(uri)?.lud16
        if (nwcRepo.isConnected.value) {
            refreshBalance()
        } else if (_walletState.value is WalletState.Connected) {
            connectNwcWallet(uri, silent = true)
        } else {
            connectNwcWallet(uri)
        }
    }

    // --- Send flow ---

    fun updateSendInput(value: String) {
        _sendInput.value = value
        _sendError.value = null
    }

    fun setSendAmount(value: String) {
        _sendAmount.value = value
    }

    fun updateSendAmount(digit: Char) {
        val current = _sendAmount.value
        if (current.length < 10) {
            _sendAmount.value = current + digit
        }
    }

    fun sendAmountBackspace() {
        val current = _sendAmount.value
        if (current.isNotEmpty()) {
            _sendAmount.value = current.dropLast(1)
        }
    }

    fun processInput(input: String = _sendInput.value) {
        val trimmed = input.trim()
            .removePrefix("lightning:").removePrefix("LIGHTNING:")
            .let { it.removePrefix("bitcoin:").removePrefix("BITCOIN:") }
        _sendError.value = null

        when {
            trimmed.lowercase().startsWith("lnbc") -> {
                val decoded = Bolt11.decode(trimmed)
                if (decoded == null) {
                    _sendError.value = "Invalid BOLT11 invoice"
                    return
                }
                if (decoded.isExpired()) {
                    _sendError.value = "Invoice has expired"
                    return
                }
                navigateTo(WalletPage.SendConfirm(
                    invoice = trimmed,
                    amountSats = decoded.amountSats,
                    paymentHash = decoded.paymentHash,
                    description = decoded.description
                ))
            }
            trimmed.contains("@") && trimmed.contains(".") -> {
                _sendAmount.value = ""
                navigateTo(WalletPage.SendAmount(trimmed))
            }
            else -> {
                _sendError.value = "Enter a lightning address (user@domain) or BOLT11 invoice"
            }
        }
    }

    fun resolveLightningAddress(address: String, amountSats: Long) {
        _isLoading.value = true
        accountScope.launch {
            try {
                val payInfo = Nip57.resolveLud16(address, httpClient)
                if (payInfo == null) {
                    _sendError.value = "Could not resolve lightning address"
                    _isLoading.value = false
                    return@launch
                }

                val amountMsats = amountSats * 1000
                if (amountMsats < payInfo.minSendable || amountMsats > payInfo.maxSendable) {
                    _sendError.value = "Amount out of range: ${payInfo.minSendable / 1000}-${payInfo.maxSendable / 1000} sats"
                    _isLoading.value = false
                    return@launch
                }

                val invoice = Nip57.fetchSimpleInvoice(payInfo.callback, amountMsats, httpClient)
                if (invoice == null) {
                    _sendError.value = "Failed to fetch invoice"
                    _isLoading.value = false
                    return@launch
                }

                val decoded = Bolt11.decode(invoice)
                navigateTo(WalletPage.SendConfirm(
                    invoice = invoice,
                    amountSats = decoded?.amountSats ?: amountSats,
                    paymentHash = decoded?.paymentHash,
                    description = decoded?.description ?: address
                ))
            } catch (e: Exception) {
                _sendError.value = e.message ?: "Failed to resolve address"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun prepareFee(@Suppress("UNUSED_PARAMETER") invoice: String) {
        _feeState.value = FeeState.Unavailable
    }

    private fun clearFeeState() {
        _feeState.value = FeeState.Idle
    }

    fun payInvoice(invoice: String) {
        navigateTo(WalletPage.Sending(invoice))
        accountScope.launch {
            clearFeeState()
            val result = activeProvider.payInvoice(invoice)
            result.fold(
                onSuccess = {
                    pageStack.removeAt(pageStack.lastIndex)
                    val resultPage = WalletPage.SendResult(true, "Payment sent!")
                    pageStack.add(resultPage)
                    _currentPage.value = resultPage
                    refreshBalance()
                },
                onFailure = { e ->
                    pageStack.removeAt(pageStack.lastIndex)
                    val resultPage = WalletPage.SendResult(false, e.message ?: "Payment failed")
                    pageStack.add(resultPage)
                    _currentPage.value = resultPage
                }
            )
        }
    }

    // --- Receive flow ---

    fun updateReceiveAmount(digit: Char) {
        val current = _receiveAmount.value
        if (current.length >= 12) return
        _receiveAmount.value = current + digit
    }

    fun receiveAmountBackspace() {
        val current = _receiveAmount.value
        if (current.isNotEmpty()) {
            _receiveAmount.value = current.dropLast(1)
        }
    }

    fun setReceiveAmount(value: String) {
        _receiveAmount.value = value
    }

    fun generateInvoice(amountSats: Long, description: String = "", expirySecs: Int = 3600) {
        _isLoading.value = true
        accountScope.launch {
            val result = activeProvider.makeInvoice(amountSats * 1000, description, expirySecs)
            result.fold(
                onSuccess = { invoice ->
                    navigateTo(WalletPage.ReceiveInvoice(invoice, amountSats))
                },
                onFailure = { e ->
                    _sendError.value = e.message ?: "Failed to create invoice"
                }
            )
            _isLoading.value = false
        }
    }

    // --- Transactions ---

    fun loadTransactions() {
        _isLoading.value = true
        _transactionsError.value = null
        _hasMoreTransactions.value = true
        accountScope.launch {
            val zapJob = launch { fetchUserZapReceipts() }

            val mapped = withContext(Dispatchers.IO) {
                val zapMaps = eventRepo.getZapReceiptCounterparties()
                val result = activeProvider.listTransactions()
                result.map { txs -> enrichTransactions(txs, zapMaps) }
            }
            mapped.fold(
                onSuccess = { txs ->
                    _transactions.value = dedupTransactions(txs)
                    _hasMoreTransactions.value = txs.size >= 50
                    requestMissingProfiles(txs)
                },
                onFailure = { e -> _transactionsError.value = e.message ?: "Failed to load transactions" }
            )
            _isLoading.value = false

            zapJob.join()
            val current = _transactions.value
            if (current.isNotEmpty()) {
                val reEnriched = withContext(Dispatchers.IO) {
                    val zapMaps = eventRepo.getZapReceiptCounterparties()
                    enrichTransactions(current, zapMaps)
                }
                if (reEnriched != current) {
                    _transactions.value = dedupTransactions(reEnriched)
                    requestMissingProfiles(reEnriched)
                }
            }
        }
    }

    private fun dedupTransactions(txs: List<WalletTransaction>): List<WalletTransaction> =
        txs.distinctBy { it.paymentHash to it.type }
            .sortedWith(
                compareByDescending<WalletTransaction> { it.settledAt ?: it.createdAt }
                    .thenBy { if (it.type == "incoming") 0 else 1 }
            )

    private fun enrichTransactions(
        txs: List<WalletTransaction>,
        zapMaps: EventRepository.ZapCounterpartyMaps
    ): List<WalletTransaction> {
        return txs.map { tx ->
            if (tx.counterpartyPubkey != null) tx
            else {
                val pubkey = extractCounterpartyPubkey(tx, zapMaps)
                if (pubkey != null && tx.type == "outgoing") {
                    ZapSender.persistRecipient(tx.paymentHash, pubkey)
                }
                tx.copy(counterpartyPubkey = pubkey)
            }
        }
    }

    private fun requestMissingProfiles(txs: List<WalletTransaction>) {
        val missing = txs.mapNotNull { it.counterpartyPubkey }
            .distinct()
            .filter { eventRepo.getProfileData(it) == null }
        missing.forEach { eventRepo.requestProfileIfMissing(it) }
        if (missing.isNotEmpty()) {
            accountScope.launch {
                delay(3_000)
                _profileRefreshKey.value++
            }
        }
    }

    fun loadMoreTransactions() {
        if (_isLoadingMore.value) return
        _isLoadingMore.value = true
        accountScope.launch {
            val currentSize = _transactions.value.size
            val mapped = withContext(Dispatchers.IO) {
                val zapMaps = eventRepo.getZapReceiptCounterparties()
                val result = activeProvider.listTransactions(limit = 50, offset = currentSize)
                result.map { txs -> enrichTransactions(txs, zapMaps) }
            }
            mapped.fold(
                onSuccess = { txs ->
                    _transactions.value = dedupTransactions(_transactions.value + txs)
                    _hasMoreTransactions.value = txs.size >= 50
                    requestMissingProfiles(txs)
                },
                onFailure = { /* silently ignore pagination errors */ }
            )
            _isLoadingMore.value = false
        }
    }

    private suspend fun fetchUserZapReceipts() {
        val pubkey = keyRepo.getPubkeyHex() ?: return
        val ts = System.currentTimeMillis()

        val inSubId = "zap-rcpt-in-$ts"
        val inFilter = Filter(kinds = listOf(9735), pTags = listOf(pubkey), limit = 1000)
        relayPool.sendToReadRelays(ClientMessage.req(inSubId, inFilter))

        val outSubId = "zap-rcpt-out-$ts"
        val outFilter = Filter(kinds = listOf(9735), bigPTags = listOf(pubkey), limit = 1000)
        relayPool.sendToReadRelays(ClientMessage.req(outSubId, outFilter))

        coroutineScope {
            launch { withTimeoutOrNull(5_000) { relayPool.eoseSignals.first { it == inSubId } } }
            launch { withTimeoutOrNull(5_000) { relayPool.eoseSignals.first { it == outSubId } } }
        }
        relayPool.closeOnAllRelays(inSubId)
        relayPool.closeOnAllRelays(outSubId)
    }

    private fun extractCounterpartyPubkey(
        tx: WalletTransaction,
        zapMaps: EventRepository.ZapCounterpartyMaps
    ): String? {
        if (tx.type == "outgoing") {
            zapMaps.recipients[tx.paymentHash]?.let { return it }
            ZapSender.getZapRecipient(tx.paymentHash)?.let { return it }
        } else {
            zapMaps.senders[tx.paymentHash]?.let { return it }
        }

        val bucket = tx.createdAt / 60
        for (off in -5L..5L) {
            val key = "${tx.amountMsats}:${bucket + off}"
            zapMaps.byAmountTime[key]?.let { (sender, recipient) ->
                if (tx.type == "outgoing" && recipient != null) return recipient
                if (tx.type == "incoming" && sender != null) return sender
            }
        }

        val desc = tx.description ?: return null
        return try {
            val event = NostrEvent.fromJson(desc)
            if (event.kind != 9734) return null
            if (tx.type == "outgoing") {
                event.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
            } else {
                event.pubkey
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getProfileData(pubkey: String) = eventRepo.getProfileData(pubkey)

    private fun buildSigner(): NostrSigner? {
        return when (keyRepo.getSigningMode()) {
            SigningMode.LOCAL -> {
                val keypair = keyRepo.getKeypair() ?: return null
                LocalSigner(keypair.privkey, keypair.pubkey)
            }
            SigningMode.REMOTE -> {
                val pubkey = keyRepo.getPubkeyHex() ?: return null
                val pkg = keyRepo.getSignerPackage() ?: ""
                val cr = contentResolver ?: return null
                RemoteSigner(pubkey, cr, pkg, packageManager)
            }
            SigningMode.BUNKER -> {
                val pubkey = keyRepo.getPubkeyHex() ?: return null
                externalSigner?.takeIf { it.pubkeyHex.equals(pubkey, ignoreCase = true) }
            }
            SigningMode.READ_ONLY -> null
        }
    }

    companion object {
        private const val NWC_VERIFY_TIMEOUT_MS = 6_000L

        fun nwcSetupFailureMessage(outcome: NwcRepository.VerifyOutcome): String = when (outcome) {
            is NwcRepository.VerifyOutcome.Confirmed -> "Connected"
            is NwcRepository.VerifyOutcome.Refused -> when {
                outcome.code == "UNAUTHORIZED" ->
                    "The wallet rejected this connection — it may have been revoked. Create a new connection string in your wallet and try again."
                outcome.message != null -> "The wallet rejected the request: ${outcome.message}."
                else -> "The wallet rejected the request (${outcome.code})."
            }
            NwcRepository.VerifyOutcome.Unresponsive ->
                "No response from the wallet — the connection may have been revoked, or the wallet is offline."
        }
    }
}
