package com.wisp.app.repo.scruple

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ScrupleOutboxToken(
    val id: String,
    val token: String,
    val amountGrains: Long,
    val memo: String = "",
    val createdAtSec: Long,
)

/**
 * Hardware-Keystore-encrypted per-account outbox for locally created Scruple bearer tokens
 * (`scashA...`). Keeps created tokens recoverable for Copy, Share, QR display, or 1-tap Reclaim
 * even if the user closes the token card or restarts the app before handing them off.
 */
class ScrupleBearerOutbox(
    private val context: Context,
    private val prefsProvider: ((String) -> SharedPreferences?)? = null,
) {

    companion object {
        private const val TAG = "ScrupleBearerOutbox"
        private const val PREFS_BASE = "wisp_scruple_bearer_outbox_"
        private const val KEY = "tokens_v1"
        private const val MAX_ENTRIES = 50
        private val json = Json { ignoreUnknownKeys = true }
    }

    private var prefsName = PREFS_BASE
    private var prefs: SharedPreferences? = null

    private val _entries = MutableStateFlow<List<ScrupleOutboxToken>>(emptyList())
    val entries: StateFlow<List<ScrupleOutboxToken>> = _entries.asStateFlow()

    @Synchronized
    fun reload(pubkeyHex: String?) {
        prefsName = pubkeyHex?.let { PREFS_BASE + it.lowercase() } ?: PREFS_BASE
        prefs = openPrefs(prefsName)
        load()
    }

    @Synchronized
    fun record(token: String, amountGrains: Long, memo: String = "", createdAtSec: Long = System.currentTimeMillis() / 1000L): ScrupleOutboxToken {
        val trimmed = token.trim()
        val existing = _entries.value.firstOrNull { it.token == trimmed }
        if (existing != null) return existing
        val entry = ScrupleOutboxToken(
            id = "${System.nanoTime()}-${trimmed.hashCode().toUInt().toString(16)}",
            token = trimmed,
            amountGrains = amountGrains,
            memo = memo.trim(),
            createdAtSec = createdAtSec,
        )
        val updated = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        _entries.value = updated
        persist(updated)
        return entry
    }

    @Synchronized
    fun removeById(id: String) {
        val updated = _entries.value.filterNot { it.id == id }
        if (updated.size != _entries.value.size) {
            _entries.value = updated
            persist(updated)
        }
    }

    @Synchronized
    fun removeByToken(token: String) {
        val trimmed = token.trim()
        val updated = _entries.value.filterNot { it.token == trimmed }
        if (updated.size != _entries.value.size) {
            _entries.value = updated
            persist(updated)
        }
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        ensurePrefs()?.edit()?.remove(KEY)?.apply()
    }

    private fun ensurePrefs(): SharedPreferences? {
        if (prefs == null) prefs = openPrefs(prefsName)
        return prefs
    }

    private fun openPrefs(name: String): SharedPreferences? {
        prefsProvider?.let { return it(name) }
        return try {
            val masterKey = MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context.applicationContext,
                name,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            // Fail closed on real devices: never persist spendable scashA... bearer tokens in plaintext.
            Log.w(TAG, "EncryptedSharedPreferences unavailable ($name); keeping outbox in memory only: ${e.message}")
            null
        }
    }

    private fun load() {
        val raw = ensurePrefs()?.getString(KEY, null)
        _entries.value = raw?.let {
            runCatching { json.decodeFromString<List<ScrupleOutboxToken>>(it) }.getOrNull()
        } ?: emptyList()
    }

    private fun persist(entries: List<ScrupleOutboxToken>) {
        ensurePrefs()?.edit()?.putString(KEY, json.encodeToString(entries))?.apply()
    }
}
