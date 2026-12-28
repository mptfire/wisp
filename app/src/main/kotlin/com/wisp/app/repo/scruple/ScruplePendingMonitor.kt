package com.wisp.app.repo.scruple

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import money.scruple.ecash.MintQuote
import money.scruple.ecash.MintQuoteState
import money.scruple.ecash.RecoverySummary
import money.scruple.ecash.ScrupleError
import money.scruple.ecash.WalletNote
import money.scruple.ecash.WalletSnapshot

enum class MintClaimFailureKind {
    LEGACY_UNBOUND_QUOTE,
    MINT_AUTH_FAILED;

    fun userMessage(): String = when (this) {
        LEGACY_UNBOUND_QUOTE ->
            "This deposit used a pre-upgrade address without owner authentication and cannot be claimed automatically. Contact the federation operator for manual recovery."
        MINT_AUTH_FAILED ->
            "Deposit claim was rejected by the mint (owner authentication failed, HTTP 401 / 1007). Contact the federation operator for recovery."
    }
}

private const val HTTP_UNAUTHORIZED = 401
private const val API_CODE_MINT_AUTH_FAILED = 1007

internal fun classifyMintClaimFailure(error: Throwable): MintClaimFailureKind? {
    if (error is ScrupleError.ApiError) {
        val combined = "${error.detail} ${error.message}"
        if (error.httpStatus == HTTP_UNAUTHORIZED && error.code == API_CODE_MINT_AUTH_FAILED) {
            return if ("has no bound claim_pubkey" in combined.lowercase()) {
                MintClaimFailureKind.LEGACY_UNBOUND_QUOTE
            } else {
                MintClaimFailureKind.MINT_AUTH_FAILED
            }
        }
        return classifyMintClaimFailureMessage(combined)
    }
    return classifyMintClaimFailureMessage(error.message.orEmpty())
}

internal fun classifyMintClaimFailureMessage(message: String): MintClaimFailureKind? {
    val lower = message.lowercase()
    return when {
        "has no bound claim_pubkey" in lower -> MintClaimFailureKind.LEGACY_UNBOUND_QUOTE
        "mint_auth_failed" in lower -> MintClaimFailureKind.MINT_AUTH_FAILED
        "http 401" in lower && "code 1007" in lower -> MintClaimFailureKind.MINT_AUTH_FAILED
        "does not own the sqisign claim_pubkey" in lower -> MintClaimFailureKind.MINT_AUTH_FAILED
        else -> null
    }
}

internal fun parseRecoveryMintError(errorLine: String): Pair<String, MintClaimFailureKind>? {
    if (!errorLine.startsWith("mint ")) return null
    val colonIdx = errorLine.indexOf(':')
    if (colonIdx <= 5) return null
    val quoteId = errorLine.substring(5, colonIdx).trim()
    if (quoteId.isEmpty()) return null
    val detail = errorLine.substring(colonIdx + 1)
    val kind = classifyMintClaimFailureMessage(detail) ?: return null
    return quoteId to kind
}

internal fun formatMintErrorForUser(error: Throwable, fallback: String): String =
    classifyMintClaimFailure(error)?.userMessage() ?: error.message ?: fallback

internal fun formatRecoveryErrorForUser(errorLine: String): String =
    classifyMintClaimFailureMessage(errorLine)?.userMessage() ?: errorLine

internal class BlockedMintQuoteTracker(
    private val onChanged: () -> Unit = {},
) {
    private val _blocked = MutableStateFlow<Map<String, MintClaimFailureKind>>(emptyMap())
    val blocked: StateFlow<Map<String, MintClaimFailureKind>> = _blocked.asStateFlow()

    val blockedIds: Set<String> get() = _blocked.value.keys

    operator fun get(quoteId: String): MintClaimFailureKind? = _blocked.value[quoteId]

    fun markBlocked(quoteId: String, kind: MintClaimFailureKind): Boolean {
        val changed = synchronized(this) {
            val current = _blocked.value
            if (current[quoteId] == kind) false
            else {
                _blocked.value = current + (quoteId to kind)
                true
            }
        }
        if (changed) onChanged()
        return changed
    }

    fun clear(quoteId: String): Boolean {
        val changed = synchronized(this) {
            val current = _blocked.value
            if (quoteId !in current) false
            else {
                _blocked.value = current - quoteId
                true
            }
        }
        if (changed) onChanged()
        return changed
    }

    fun clearAll() {
        synchronized(this) {
            if (_blocked.value.isNotEmpty()) _blocked.value = emptyMap()
        }
    }

    fun onQuotePolled(
        quote: MintQuote,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): Boolean = if (!quote.isPendingForUi(nowEpochSec)) clear(quote.quoteId) else false

    fun onMintFailure(quoteId: String, error: Throwable): MintClaimFailureKind? {
        val kind = classifyMintClaimFailure(error) ?: return null
        markBlocked(quoteId, kind)
        return kind
    }

    fun onMintSuccess(quoteId: String): Boolean = clear(quoteId)

    fun reconcileRecovery(
        recoveryErrors: List<String>,
        recoveredMints: List<String>,
        afterPendingMints: List<MintQuote>,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        val changed = synchronized(this) {
            val activePendingIds = afterPendingMints
                .filter { it.isPendingForUi(nowEpochSec) }
                .map { it.quoteId }
                .toSet()
            val updated = _blocked.value.toMutableMap()
            updated.keys.retainAll(activePendingIds)
            for (recovered in recoveredMints) updated.remove(recovered)
            for (errorLine in recoveryErrors) {
                val parsed = parseRecoveryMintError(errorLine) ?: continue
                updated[parsed.first] = parsed.second
            }
            if (updated == _blocked.value) false
            else {
                _blocked.value = updated.toMap()
                true
            }
        }
        if (changed) onChanged()
        return changed
    }
}

internal suspend fun runCheckPendingDeposits(
    pollQuoteStates: Boolean,
    blockedTracker: BlockedMintQuoteTracker,
    recoverPending: suspend () -> RecoverySummary?,
    currentPendingMints: () -> List<MintQuote>,
    pollMintQuote: suspend (quoteId: String, federationId: String?) -> MintQuote,
    mintQuote: suspend (quoteId: String, federationId: String?) -> Unit,
    onQuoteError: (quoteId: String, error: Exception, userMessage: String) -> Unit = { _, _, _ -> },
    nowEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
): List<String> {
    val errors = linkedSetOf<String>()
    val summary = recoverPending()
    if (summary != null) {
        summary.errors.forEach { err -> errors.add(formatRecoveryErrorForUser(err)) }
    }
    if (pollQuoteStates) {
        val now = nowEpochSec()
        val openQuotes = currentPendingMints().filter { it.isPendingForUi(now) }
        for (quote in openQuotes) {
            try {
                val updated = pollMintQuote(quote.quoteId, quote.federationId)
                if (updated.state == MintQuoteState.PAID) {
                    val blocked = blockedTracker[updated.quoteId]
                    if (blocked != null) {
                        errors.add(blocked.userMessage())
                    } else {
                        mintQuote(updated.quoteId, updated.federationId ?: quote.federationId)
                    }
                }
            } catch (e: Exception) {
                val msg = formatMintErrorForUser(e, "Could not check deposit ${quote.quoteId.take(8)}")
                onQuoteError(quote.quoteId, e, msg)
                errors.add(msg)
            }
        }
    }
    return errors.toList()
}

internal fun WalletSnapshot.hasActivePendingWork(
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    graceWindowSec: Long = 3_600L,
    blockedQuoteIds: Set<String> = emptySet(),
): Boolean {
    if (hasPendingOperations) return true
    return pendingMints.any {
        it.quoteId !in blockedQuoteIds && it.isActivelyWatchable(nowEpochSec, graceWindowSec)
    }
}

internal fun MintQuote.isActivelyWatchable(
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    graceWindowSec: Long = 3_600L,
): Boolean = when (state) {
    MintQuoteState.SEEN_MEMPOOL, MintQuoteState.PAID -> true
    MintQuoteState.UNPAID -> expiryUnix <= 0L || nowEpochSec < expiryUnix + graceWindowSec
    MintQuoteState.ISSUED, MintQuoteState.EXPIRED, MintQuoteState.DOUBLE_SPEND_DETECTED -> false
}

internal fun MintQuote.isPendingForUi(
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
): Boolean = when (state) {
    MintQuoteState.SEEN_MEMPOOL, MintQuoteState.PAID -> true
    MintQuoteState.UNPAID -> expiryUnix <= 0L || nowEpochSec < expiryUnix
    MintQuoteState.ISSUED, MintQuoteState.EXPIRED, MintQuoteState.DOUBLE_SPEND_DETECTED -> false
}

internal class ScruplePendingMonitor(
    private val scope: CoroutineScope,
    private val activePollIntervalMs: Long = 15_000L,
    private val minIntervalMs: Long = 2_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val hasActiveWork: () -> Boolean,
    private val runCheck: suspend () -> Unit,
) {
    private sealed class Signal {
        data object Wake : Signal()
        data class CheckNow(val force: Boolean) : Signal()
    }

    @Volatile
    private var inForeground: Boolean = true

    @Volatile
    private var lastCheckFinishedMs: Long = 0L

    private var job: Job? = null
    private var signals = Channel<Signal>(Channel.UNLIMITED)

    @Synchronized
    fun start(runImmediately: Boolean = false) {
        if (job?.isActive == true) {
            if (runImmediately) triggerCheck(force = true)
            return
        }
        signals = Channel(Channel.UNLIMITED)
        job = scope.launch {
            if (runImmediately && inForeground) {
                executeCheck(force = true)
            }
            while (isActive) {
                if (!inForeground) {
                    val sig = signals.receive()
                    handleSignal(sig)
                    continue
                }

                if (hasActiveWork()) {
                    val pendingSignal = waitWithTimeout(activePollIntervalMs)
                    if (pendingSignal != null) {
                        handleSignal(pendingSignal)
                    } else if (inForeground && hasActiveWork()) {
                        executeCheck(force = false)
                    }
                } else {
                    val sig = signals.receive()
                    handleSignal(sig)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        signals.close()
    }

    fun onAppPause() {
        inForeground = false
        signals.trySend(Signal.Wake)
    }

    fun onAppResume() {
        inForeground = true
        signals.trySend(Signal.CheckNow(force = false))
    }

    fun triggerCheck(force: Boolean = false) {
        signals.trySend(Signal.CheckNow(force = force))
    }

    fun notifyWorkChanged() {
        signals.trySend(Signal.Wake)
    }

    private suspend fun handleSignal(first: Signal) {
        var shouldCheck = first is Signal.CheckNow
        var force = (first as? Signal.CheckNow)?.force == true
        while (true) {
            val next = signals.tryReceive().getOrNull() ?: break
            if (next is Signal.CheckNow) {
                shouldCheck = true
                if (next.force) force = true
            }
        }
        if (shouldCheck && inForeground) {
            executeCheck(force = force)
        }
    }

    private suspend fun waitWithTimeout(timeoutMs: Long): Signal? =
        withTimeoutOrNull(timeoutMs) { signals.receiveCatching().getOrNull() }

    private suspend fun executeCheck(force: Boolean) {
        val now = clockMs()
        if (!force && lastCheckFinishedMs > 0L && now - lastCheckFinishedMs < minIntervalMs) {
            return
        }
        try {
            runCheck()
        } finally {
            lastCheckFinishedMs = clockMs()
        }
    }
}

data class ClaimedDeposit(
    val amountGrains: Long,
    val quoteIds: List<String>,
    val federationId: String? = null,
)

internal fun extractRecoveredDeposits(
    recoveredQuoteIds: List<String>,
    hadOtherRecoveries: Boolean,
    beforeNoteIds: Set<String>,
    afterNotes: List<WalletNote>,
    beforeQuotesById: Map<String, MintQuote>,
    fallbackDeltaGrains: Long,
): List<ClaimedDeposit> {
    if (recoveredQuoteIds.isEmpty()) return emptyList()

    if (!hadOtherRecoveries) {
        val newNotes = afterNotes.filter { it.id !in beforeNoteIds }
        if (newNotes.isNotEmpty()) {
            return if (newNotes.size == recoveredQuoteIds.size) {
                newNotes.zip(recoveredQuoteIds).map { (note, qid) ->
                    ClaimedDeposit(
                        amountGrains = note.amount.value,
                        quoteIds = listOf(qid),
                        federationId = note.federationId,
                    )
                }
            } else {
                listOf(
                    ClaimedDeposit(
                        amountGrains = newNotes.sumOf { it.amount.value },
                        quoteIds = recoveredQuoteIds,
                        federationId = newNotes.first().federationId,
                    )
                )
            }
        }
    }

    val fromQuotes = recoveredQuoteIds.mapNotNull { qid ->
        val q = beforeQuotesById[qid] ?: return@mapNotNull null
        val grains = q.credited.value.takeIf { it > 0L } ?: q.amount.value
        if (grains > 0L) ClaimedDeposit(grains, listOf(qid), q.federationId) else null
    }
    if (fromQuotes.isNotEmpty()) return fromQuotes

    return if (fallbackDeltaGrains > 0L) {
        listOf(ClaimedDeposit(fallbackDeltaGrains, recoveredQuoteIds, null))
    } else {
        emptyList()
    }
}
