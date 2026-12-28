package com.wisp.app.repo.scruple

import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.SafeHttp
import money.scruple.ecash.NoteState
import money.scruple.ecash.RestoreSummary
import money.scruple.ecash.ScrupleToken
import money.scruple.ecash.TokenInfo
import money.scruple.ecash.WalletNote
import java.net.URI
import kotlin.math.abs

data class ScrupleRestoreReport(
    val summaries: List<RestoreSummary>,
    val restoredBalanceGrains: Long,
    val unspentNotesRestored: Long,
    val totalHintsFound: Long,
    val federationsScanned: Int,
    val restoredMintTxCount: Int,
    val failedFederations: Map<String, String> = emptyMap(),
    val replacedExistingWallet: Boolean = false,
)

sealed class ScrupleRestoreState {
    data object Idle : ScrupleRestoreState()
    data class Restoring(val statusMessage: String) : ScrupleRestoreState()
    data class Success(val report: ScrupleRestoreReport) : ScrupleRestoreState()
    data class Error(val message: String) : ScrupleRestoreState()
}

private val NUMBERED_INDEX_TOKEN = Regex("""^\d+[.):\-]$""")
private val LEADING_INDEX_PREFIX = Regex("""^\d+[.):\-]+(?=[a-zA-Z])""")

internal fun normalizeMnemonicWords(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val tokens = raw.trim()
        .replace(',', ' ')
        .replace(';', ' ')
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }

    val words = ArrayList<String>(tokens.size)
    for (token in tokens) {
        if (NUMBERED_INDEX_TOKEN.matches(token) || token.all { it.isDigit() }) continue
        val stripped = LEADING_INDEX_PREFIX.replace(token, "").trim().lowercase()
        if (stripped.isNotEmpty()) words.add(stripped)
    }
    return words
}

internal fun normalizeMnemonicPhrase(raw: String): String =
    normalizeMnemonicWords(raw).joinToString(" ")

/**
 * Validates and normalizes a federation gateway URL.
 * Requires public HTTPS (rejects cleartext `http://`, userinfo, loopback, and private/LAN hosts).
 */
internal fun normalizeFederationUrl(raw: String): String? {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase()
    val candidate = when {
        lower.startsWith("https://") -> trimmed
        "://" in trimmed -> return null
        else -> "https://$trimmed"
    }
    return SafeHttp.validateHttpsUrl(candidate)?.trimEnd('/')
}

internal fun parseFederationUrlsInput(
    rawInput: String,
    defaultUrl: String = ScrupleRepository.DEFAULT_FEDERATION_URL,
    extraUrls: List<String> = emptyList(),
): List<String> {
    val userUrls = rawInput
        .split(Regex("[\\s,;]+"))
        .mapNotNull(::normalizeFederationUrl)
    val candidates = buildList {
        addAll(userUrls)
        normalizeFederationUrl(defaultUrl)?.let(::add)
        extraUrls.mapNotNull(::normalizeFederationUrl).forEach(::add)
    }
    val seen = LinkedHashSet<String>()
    val result = ArrayList<String>(candidates.size)
    for (url in candidates) {
        if (seen.add(url.lowercase())) result.add(url)
    }
    return result
}

internal fun formatFederationHost(url: String?): String? {
    val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val host = runCatching { URI(clean).host }.getOrNull()?.takeIf { it.isNotBlank() }
    return host ?: clean.removePrefix("https://").substringBefore('/')
}

internal fun buildRestoredMintTransactions(
    notes: List<WalletNote>,
    federationHostsById: Map<String, String> = emptyMap(),
): List<ScrupleTx> {
    return notes
        .asSequence()
        .filter { it.state == NoteState.Unspent && it.amount.value > 0L }
        .sortedWith(
            compareByDescending<WalletNote> { it.treeId }
                .thenByDescending { it.leafIndex }
        )
        .map { note ->
            val fedLower = note.federationId.lowercase()
            val host = federationHostsById[fedLower]
            val memo = if (!host.isNullOrBlank()) "$host · note #${note.leafIndex}" else "Note #${note.leafIndex}"
            ScrupleTx(
                id = "restored-note:$fedLower:${note.treeId}:${note.leafIndex}",
                kind = ScrupleTxKind.RESTORED,
                amountGrains = note.amount.value,
                memo = memo,
                timestampSec = 0L,
                federationId = note.federationId,
            )
        }
        .toList()
}

/**
 * Reconstructs incoming (`TIP_RECEIVED`) and outgoing (`TIP_SENT`) Scruple tip history entries
 * from `kind:9322` Nostr events queried from relays, so cross-client tips sent from another app
 * sharing the same Nostr identity and Scruple seed appear in Recent Activity.
 */
internal fun buildRestoredTipTransactions(
    tips: List<NipScrupleTips.ScrupleTip>,
    myNostrPubkey: String,
    restoredSqisignPkHex: String,
    joinedFedIds: Set<String>,
    includeSentTips: Boolean,
    inspectToken: (String) -> TokenInfo?,
    contextVerifier: ((token: String, contextHashHex: String, saltHex: String) -> Boolean)? = ScrupleToken::verifyContext,
    blake3Fn: (ByteArray) -> String = ScrupleToken::blake3Hex,
    swapFeeGrains: (federationId: String) -> Long = { 0L },
): List<ScrupleTx> {
    val myPubLower = myNostrPubkey.lowercase()
    val fedSet = joinedFedIds.map { it.lowercase() }.toSet()
    val seenIds = HashSet<String>()
    val out = ArrayList<ScrupleTx>()

    for (tip in tips.sortedByDescending { it.createdAt }) {
        val eventIdLower = tip.eventId.lowercase()
        val info = inspectToken(tip.token) ?: continue
        val fedLower = info.federationId.lowercase()
        if (fedLower != tip.fedId.lowercase()) continue
        val amountGrains = info.totalAmount.value
        if (amountGrains <= 0L) continue

        if (tip.recipientPubkey.equals(myPubLower, ignoreCase = true)) {
            val valid = NipScrupleTips.validateForRecipient(
                tip = tip,
                info = info,
                recipientScruplePk = restoredSqisignPkHex,
                acceptedFedIds = fedSet,
                contextVerifier = contextVerifier,
                blake3Fn = blake3Fn,
            ) ?: continue
            val txId = "tip-rx:$eventIdLower"
            if (!seenIds.add(txId)) continue
            val sent = valid.totalAmount.value
            val received = (sent - swapFeeGrains(fedLower).coerceAtLeast(0L)).takeIf { it > 0L } ?: sent
            out.add(
                ScrupleTx(
                    id = txId,
                    kind = ScrupleTxKind.TIP_RECEIVED,
                    amountGrains = received,
                    memo = tip.message.trim(),
                    timestampSec = tip.createdAt,
                    federationId = fedLower,
                    counterpartyPubkey = tip.senderPubkey.lowercase(),
                )
            )
        } else if (includeSentTips &&
            tip.senderPubkey.equals(myPubLower, ignoreCase = true) &&
            fedLower in fedSet &&
            info.notes.isNotEmpty()
        ) {
            if (tip.salt != null && !NipScrupleTips.verifyTipAttribution(tip, contextVerifier, blake3Fn)) {
                continue
            }
            val txId = "tip-tx:$eventIdLower"
            if (!seenIds.add(txId)) continue
            out.add(
                ScrupleTx(
                    id = txId,
                    kind = ScrupleTxKind.TIP_SENT,
                    amountGrains = amountGrains,
                    memo = tip.message.trim(),
                    timestampSec = tip.createdAt,
                    federationId = fedLower,
                    counterpartyPubkey = tip.recipientPubkey.lowercase(),
                )
            )
        }
    }
    return out
}

internal fun mergeRestoredTransactions(
    existing: List<ScrupleTx>,
    restored: List<ScrupleTx>,
    maxEntries: Int = ScrupleTxHistory.MAX_ENTRIES,
    swapFeeGrains: (federationId: String) -> Long = { 0L },
): Pair<List<ScrupleTx>, Int> {
    if (restored.isEmpty()) return existing.take(maxEntries) to 0

    val existingIds = existing.mapTo(HashSet()) { it.id }
    existing.mapNotNullTo(existingIds) { it.restoredNoteId }
    val restoredById = restored.associateBy { it.id }
    val corrected = existing.map { prev ->
        val rebuilt = restoredById[prev.id]
        if (rebuilt != null && prev.kind == ScrupleTxKind.TIP_RECEIVED && rebuilt.federationId != null &&
            prev.amountGrains == rebuilt.amountGrains + swapFeeGrains(rebuilt.federationId).coerceAtLeast(0L)
        ) prev.copy(amountGrains = rebuilt.amountGrains) else prev
    }
    val added = ArrayList<ScrupleTx>()

    for (candidate in restored) {
        if (candidate.id in existingIds) continue
        if ((candidate.kind == ScrupleTxKind.TIP_RECEIVED || candidate.kind == ScrupleTxKind.TIP_SENT) &&
            candidate.timestampSec > 0L
        ) {
            val dupLocal = existing.any { prev ->
                prev.kind == candidate.kind &&
                    prev.amountGrains == candidate.amountGrains &&
                    prev.counterpartyPubkey.equals(candidate.counterpartyPubkey, ignoreCase = true) &&
                    prev.timestampSec > 0L &&
                    abs(prev.timestampSec - candidate.timestampSec) <= 120L
            }
            if (dupLocal) continue
        }
        existingIds.add(candidate.id)
        added.add(candidate)
    }

    val isNoteScan = restored.any { it.kind == ScrupleTxKind.RESTORED }
    val combined = hideNotesAlreadyListed(corrected + added) { isNoteScan || it.id in restoredById }
    val combinedIds = combined.mapTo(HashSet()) { it.id }
    val addedCount = added.count { it.id in combinedIds }
    if (combined == existing) return existing.take(maxEntries) to 0

    val dated = combined.filter { it.timestampSec > 0L }.sortedByDescending { it.timestampSec }
    val undated = combined.filter { it.timestampSec <= 0L }
    val merged = (dated + undated).take(maxEntries)
    return merged to addedCount
}

private fun hideNotesAlreadyListed(
    entries: List<ScrupleTx>,
    canClaim: (ScrupleTx) -> Boolean,
): List<ScrupleTx> {
    fun key(tx: ScrupleTx) = tx.federationId?.lowercase() to tx.amountGrains
    val notes = entries
        .filter { it.kind == ScrupleTxKind.RESTORED && it.federationId != null }
        .groupByTo(HashMap(), ::key)
    if (notes.isEmpty()) return entries

    val hidden = HashSet<String>()
    val claimed = entries.map { tx ->
        if (!tx.kind.incoming || tx.kind == ScrupleTxKind.RESTORED || tx.restoredNoteId != null || !canClaim(tx)) {
            return@map tx
        }
        val note = notes[key(tx)]?.removeFirstOrNull() ?: return@map tx
        hidden.add(note.id)
        tx.copy(restoredNoteId = note.id)
    }
    return claimed.filterNot { it.id in hidden }
}

internal fun formatRestoreSummaryMessage(report: ScrupleRestoreReport): String {
    val parts = ArrayList<String>()
    parts.add("Restored ${formatGrains(report.restoredBalanceGrains)}")
    val noteDetail = when {
        report.unspentNotesRestored > 0L ->
            "${report.unspentNotesRestored} unspent ${if (report.unspentNotesRestored == 1L) "note" else "notes"} from mint"
        report.totalHintsFound > 0L ->
            "${report.totalHintsFound} spent ${if (report.totalHintsFound == 1L) "note" else "notes"} found on mint"
        else -> "No prior notes found on mint"
    }
    parts.add(noteDetail)
    return parts.joinToString(" · ")
}
