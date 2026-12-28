package com.wisp.app.repo.scruple

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ScrupleTxKind {
    SENT,
    RECEIVED,
    DEPOSIT,
    WITHDRAW,
    TIP_SENT,
    TIP_RECEIVED,
    RESTORED;

    val incoming: Boolean
        get() = this == RECEIVED || this == DEPOSIT || this == TIP_RECEIVED || this == RESTORED
}

@Serializable
data class ScrupleTx(
    val id: String,
    val kind: ScrupleTxKind,
    val amountGrains: Long,
    val memo: String = "",
    val timestampSec: Long,
    val federationId: String? = null,
    val counterpartyPubkey: String? = null,
    val restoredNoteId: String? = null,
)

class ScrupleTxHistory(private val context: Context) {

    companion object {
        const val MAX_ENTRIES = 200
        private const val PREFS_BASE = "wisp_scruple_mainnet_tx_"
        private const val KEY = "tx_history_v1"
        private val json = Json { ignoreUnknownKeys = true }
    }

    private var prefsName = PREFS_BASE

    private val _entries = MutableStateFlow<List<ScrupleTx>>(emptyList())
    val entries: StateFlow<List<ScrupleTx>> = _entries.asStateFlow()

    init {
        load()
    }

    @Synchronized
    fun reload(pubkeyHex: String?) {
        prefsName = pubkeyHex?.let { PREFS_BASE + it } ?: PREFS_BASE
        load()
    }

    @Synchronized
    fun record(
        kind: ScrupleTxKind,
        amountGrains: Long,
        memo: String = "",
        federationId: String? = null,
        counterpartyPubkey: String? = null,
        id: String? = null,
        timestampSec: Long = System.currentTimeMillis() / 1000,
    ) {
        val entryId = id ?: "${System.nanoTime()}-${kind.name.lowercase()}"
        if (_entries.value.any { it.id == entryId }) return
        val tx = ScrupleTx(
            id = entryId,
            kind = kind,
            amountGrains = amountGrains,
            memo = memo,
            timestampSec = timestampSec,
            federationId = federationId,
            counterpartyPubkey = counterpartyPubkey,
        )
        val updated = (listOf(tx) + _entries.value).take(MAX_ENTRIES)
        _entries.value = updated
        persist(updated)
    }

    @Synchronized
    fun mergeRestored(
        restored: List<ScrupleTx>,
        swapFeeGrains: (federationId: String) -> Long = { 0L }
    ): Int {
        val (merged, addedCount) =
            mergeRestoredTransactions(_entries.value, restored, MAX_ENTRIES, swapFeeGrains)
        if (merged != _entries.value) {
            _entries.value = merged
            persist(merged)
        }
        return addedCount
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun load() {
        val raw = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).getString(KEY, null)
        _entries.value = raw?.let {
            runCatching { json.decodeFromString<List<ScrupleTx>>(it) }.getOrNull()
        } ?: emptyList()
    }

    private fun persist(entries: List<ScrupleTx>) {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
            .putString(KEY, json.encodeToString(entries))
            .apply()
    }
}
