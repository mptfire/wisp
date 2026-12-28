package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ForYouSource(val label: String) {
    FAVORITES("FireWisp Favorites"),
    FOLLOWS("Follows"),
    REPOSTS("Reposts"),
    HASHTAGS("Hashtags"),
    TRENDING("Trending"),
    WOT_ZAPPED("WoT-Zapped")
}

class SafetyPreferences(private val context: Context, pubkeyHex: String? = null) {
    private var prefs: SharedPreferences =
        context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)

    private val _spamFilterEnabled = MutableStateFlow(prefs.getBoolean(KEY_SPAM_FILTER, true))
    val spamFilterEnabled: StateFlow<Boolean> = _spamFilterEnabled

    private val _wotFilterEnabled = MutableStateFlow(prefs.getBoolean(KEY_WOT_FILTER, false))
    val wotFilterEnabled: StateFlow<Boolean> = _wotFilterEnabled

    private val _wotFilterNotificationsEnabled = MutableStateFlow(loadWotFilterNotificationsEnabled())
    val wotFilterNotificationsEnabled: StateFlow<Boolean> = _wotFilterNotificationsEnabled

    private val _wotMinVouches = MutableStateFlow(loadMinVouches())
    val wotMinVouches: StateFlow<Int> = _wotMinVouches

    private val _forYouSources = MutableStateFlow(loadForYouSources())
    val forYouSources: StateFlow<Set<ForYouSource>> = _forYouSources

    private val _nip85Enabled = MutableStateFlow(prefs.getBoolean(KEY_NIP85_ENABLED, false))
    val nip85Enabled: StateFlow<Boolean> = _nip85Enabled

    private val _nip85RelayUrl = MutableStateFlow(loadNip85RelayUrl())
    val nip85RelayUrl: StateFlow<String> = _nip85RelayUrl

    private val _nip85ProviderPubkey = MutableStateFlow(prefs.getString(KEY_NIP85_PROVIDER_PUBKEY, null))
    val nip85ProviderPubkey: StateFlow<String?> = _nip85ProviderPubkey

    private var safelistSet =
        HashSet(prefs.getStringSet(KEY_SPAM_SAFELIST, emptySet()) ?: emptySet())
    private val _spamSafelist = MutableStateFlow<Set<String>>(safelistSet.toSet())
    val spamSafelist: StateFlow<Set<String>> = _spamSafelist

    private fun loadWotFilterNotificationsEnabled(): Boolean {
        if (prefs.contains(KEY_WOT_FILTER_NOTIFICATIONS)) {
            return prefs.getBoolean(KEY_WOT_FILTER_NOTIFICATIONS, false)
        }
        // Upgrade migration: seed notification WoT preference from the legacy shared flag once.
        val migrated = prefs.getBoolean(KEY_WOT_FILTER, false)
        prefs.edit().putBoolean(KEY_WOT_FILTER_NOTIFICATIONS, migrated).apply()
        return migrated
    }

    private fun loadMinVouches(): Int {
        val raw = prefs.getInt(KEY_WOT_MIN_VOUCHES, DEFAULT_MIN_VOUCHES)
        return if (raw in ALLOWED_MIN_VOUCHES) raw else DEFAULT_MIN_VOUCHES
    }

    private fun loadForYouSources(): Set<ForYouSource> {
        val raw = prefs.getStringSet(KEY_FOR_YOU_SOURCES, null)
            ?: return ForYouSource.entries.toSet()
        return raw.mapNotNull { name ->
            ForYouSource.entries.firstOrNull { it.name == name }
        }.toSet()
    }

    private fun loadNip85RelayUrl(): String {
        val raw = prefs.getString(KEY_NIP85_RELAY_URL, null)?.trim().orEmpty()
        val canonical = com.wisp.app.relay.RelayConfig.publicationUrl(raw)
        return if (canonical != null && com.wisp.app.relay.RelayConfig.isValidUrl(canonical)) {
            canonical
        } else {
            DEFAULT_NIP85_RELAY_URL
        }
    }

    fun setNip85Enabled(enabled: Boolean) {
        _nip85Enabled.value = enabled
        prefs.edit().putBoolean(KEY_NIP85_ENABLED, enabled).apply()
    }

    fun setNip85RelayUrl(rawUrl: String): Boolean {
        val canonical = com.wisp.app.relay.RelayConfig.publicationUrl(rawUrl.trim()) ?: return false
        if (!com.wisp.app.relay.RelayConfig.isValidUrl(canonical)) return false
        _nip85RelayUrl.value = canonical
        prefs.edit().putString(KEY_NIP85_RELAY_URL, canonical).apply()
        return true
    }

    fun setNip85ProviderPubkey(pubkeyHex: String?) {
        val clean = pubkeyHex?.trim()?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        _nip85ProviderPubkey.value = clean
        val editor = prefs.edit()
        if (clean == null) editor.remove(KEY_NIP85_PROVIDER_PUBKEY) else editor.putString(KEY_NIP85_PROVIDER_PUBKEY, clean)
        editor.apply()
    }

    fun setSpamFilterEnabled(enabled: Boolean) {
        _spamFilterEnabled.value = enabled
        prefs.edit().putBoolean(KEY_SPAM_FILTER, enabled).apply()
    }

    fun setWotFilterEnabled(enabled: Boolean) {
        _wotFilterEnabled.value = enabled
        prefs.edit().putBoolean(KEY_WOT_FILTER, enabled).apply()
    }

    fun setWotFilterNotificationsEnabled(enabled: Boolean) {
        _wotFilterNotificationsEnabled.value = enabled
        prefs.edit().putBoolean(KEY_WOT_FILTER_NOTIFICATIONS, enabled).apply()
    }

    fun setWotMinVouches(minVouches: Int) {
        val clamped = if (minVouches in ALLOWED_MIN_VOUCHES) minVouches else DEFAULT_MIN_VOUCHES
        if (_wotMinVouches.value == clamped) return
        _wotMinVouches.value = clamped
        prefs.edit().putInt(KEY_WOT_MIN_VOUCHES, clamped).apply()
    }

    fun isForYouSourceEnabled(source: ForYouSource): Boolean = source in _forYouSources.value

    fun toggleForYouSource(source: ForYouSource) {
        setForYouSourceEnabled(source, source !in _forYouSources.value)
    }

    fun setForYouSourceEnabled(source: ForYouSource, enabled: Boolean) {
        val updated = if (enabled) _forYouSources.value + source else _forYouSources.value - source
        _forYouSources.value = updated
        prefs.edit().putStringSet(KEY_FOR_YOU_SOURCES, updated.map { it.name }.toSet()).apply()
    }

    fun isSpamSafelisted(pubkey: String): Boolean = safelistSet.contains(pubkey)

    fun addToSpamSafelist(pubkey: String) {
        safelistSet.add(pubkey)
        _spamSafelist.value = safelistSet.toSet()
        prefs.edit().putStringSet(KEY_SPAM_SAFELIST, safelistSet.toSet()).apply()
    }

    fun removeFromSpamSafelist(pubkey: String) {
        safelistSet.remove(pubkey)
        _spamSafelist.value = safelistSet.toSet()
        prefs.edit().putStringSet(KEY_SPAM_SAFELIST, safelistSet.toSet()).apply()
    }

    /** Re-point to the new account's prefs file and refresh all StateFlows. */
    fun reload(newPubkeyHex: String?) {
        prefs = context.getSharedPreferences(prefsName(newPubkeyHex), Context.MODE_PRIVATE)
        _spamFilterEnabled.value = prefs.getBoolean(KEY_SPAM_FILTER, true)
        _wotFilterEnabled.value = prefs.getBoolean(KEY_WOT_FILTER, false)
        _wotFilterNotificationsEnabled.value = loadWotFilterNotificationsEnabled()
        _wotMinVouches.value = loadMinVouches()
        _forYouSources.value = loadForYouSources()
        _nip85Enabled.value = prefs.getBoolean(KEY_NIP85_ENABLED, false)
        _nip85RelayUrl.value = loadNip85RelayUrl()
        _nip85ProviderPubkey.value = prefs.getString(KEY_NIP85_PROVIDER_PUBKEY, null)
        safelistSet = HashSet(prefs.getStringSet(KEY_SPAM_SAFELIST, emptySet()) ?: emptySet())
        _spamSafelist.value = safelistSet.toSet()
    }

    companion object {
        private const val KEY_SPAM_FILTER = "spam_filter_enabled"
        private const val KEY_WOT_FILTER = "wot_filter_enabled"
        private const val KEY_WOT_FILTER_NOTIFICATIONS = "wot_filter_notifications_enabled"
        private const val KEY_WOT_MIN_VOUCHES = "wot_min_vouches"
        private const val KEY_FOR_YOU_SOURCES = "for_you_sources"
        private const val KEY_SPAM_SAFELIST = "spam_safelist"
        private const val KEY_NIP85_ENABLED = "nip85_enabled"
        private const val KEY_NIP85_RELAY_URL = "nip85_relay_url"
        private const val KEY_NIP85_PROVIDER_PUBKEY = "nip85_provider_pubkey"
        const val DEFAULT_NIP85_RELAY_URL = "wss://nip85.brainstorm.world"
        const val DEFAULT_MIN_VOUCHES = 3
        val ALLOWED_MIN_VOUCHES = listOf(1, 2, 3, 5)

        private fun prefsName(pubkeyHex: String?): String =
            if (pubkeyHex != null) "wisp_safety_$pubkeyHex" else "wisp_safety"
    }
}
