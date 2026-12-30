package com.wisp.app.repo

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class InterfacePreferences(context: Context) {
    enum class MediaLayoutStyle(val key: String) {
        GALLERY("gallery"),
        STACK("stack");

        companion object {
            fun fromKey(key: String?): MediaLayoutStyle =
                values().firstOrNull { it.key == key } ?: GALLERY
        }
    }

    /** How the notifications list renders each row. */
    enum class NotificationFeedStyle(val key: String) {
        /**
         * Every row renders its detail (referenced note, zap message, poll,
         * reply composer) inline without a tap.
         */
        EXPANDED("expanded"),

        /** One-line rows; tapping opens a single row at a time (accordion) — the default. */
        COMPACT("compact");

        companion object {
            fun fromKey(key: String?): NotificationFeedStyle =
                values().firstOrNull { it.key == key } ?: COMPACT
        }
    }

    enum class ThemeMode(val key: String, val label: String) {
        SYSTEM("system", "System"),
        EMBER_DARK("ember_dark", "Ember Dark"),
        OLED_BLACK("oled_black", "OLED Black"),
        EMBER_LIGHT("ember_light", "Ember Light");

        companion object {
            fun fromKey(key: String?): ThemeMode? = values().firstOrNull { it.key == key }
        }
    }

    enum class AccentOption(
        val key: String,
        val label: String,
        val darkHex: Long,
        val lightHex: Long
    ) {
        EMBER("ember", "Ember", 0xFFE8590CL, 0xFFC2410CL),
        BITCOIN_ORANGE("bitcoin", "Bitcoin", 0xFFFF9800L, 0xFFC76A00L),
        ROYAL_BLUE("blue", "Royal Blue", 0xFF3B82F6L, 0xFF1D4ED8L),
        PURPLE("purple", "Purple", 0xFF9333EAL, 0xFF7E22CEL),
        TEAL("teal", "Teal", 0xFF14B8A6L, 0xFF0F766EL),
        MAGENTA("magenta", "Magenta", 0xFFEC4899L, 0xFFBE185DL);

        companion object {
            fun fromKey(key: String?): AccentOption =
                values().firstOrNull { it.key == key } ?: EMBER
        }
    }

    enum class TextSizeOption(val key: String, val label: String, val scale: Float) {
        COMPACT("compact", "Compact", 0.90f),
        DEFAULT("default", "Default", 1.0f),
        LARGE("large", "Large", 1.15f);

        companion object {
            fun fromKey(key: String?): TextSizeOption? = values().firstOrNull { it.key == key }
        }
    }

    private val prefs = context.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)

    fun getThemeMode(): ThemeMode {
        val stored = ThemeMode.fromKey(prefs.getString("theme_mode", null))
        if (stored != null) return stored
        return if (prefs.getBoolean("dark_theme", true)) ThemeMode.EMBER_DARK else ThemeMode.EMBER_LIGHT
    }

    fun setThemeMode(mode: ThemeMode) {
        val editor = prefs.edit().putString("theme_mode", mode.key)
        when (mode) {
            ThemeMode.EMBER_DARK, ThemeMode.OLED_BLACK -> {
                editor.putBoolean("dark_theme", true)
                editor.putString("last_dark_theme_mode", mode.key)
            }
            ThemeMode.EMBER_LIGHT -> editor.putBoolean("dark_theme", false)
            ThemeMode.SYSTEM -> Unit
        }
        editor.apply()
    }

    fun getLastDarkThemeMode(): ThemeMode {
        return when (ThemeMode.fromKey(prefs.getString("last_dark_theme_mode", null))) {
            ThemeMode.OLED_BLACK -> ThemeMode.OLED_BLACK
            else -> ThemeMode.EMBER_DARK
        }
    }

    fun getAccentOption(): AccentOption =
        AccentOption.fromKey(prefs.getString("accent_option", null))

    fun setAccentOption(accent: AccentOption) =
        prefs.edit().putString("accent_option", accent.key).apply()

    fun getTextSizeOption(): TextSizeOption {
        val stored = TextSizeOption.fromKey(prefs.getString("text_size", null))
        if (stored != null) return stored
        return if (prefs.getBoolean("large_text", false)) TextSizeOption.LARGE else TextSizeOption.DEFAULT
    }

    fun setTextSizeOption(option: TextSizeOption) {
        prefs.edit()
            .putString("text_size", option.key)
            .putBoolean("large_text", option == TextSizeOption.LARGE)
            .apply()
    }

    fun isLargeText(): Boolean = getTextSizeOption() == TextSizeOption.LARGE
    fun setLargeText(enabled: Boolean) =
        setTextSizeOption(if (enabled) TextSizeOption.LARGE else TextSizeOption.DEFAULT)

    fun isAsciiEmoticonsEnabled(): Boolean = prefs.getBoolean("ascii_emoticons_enabled", true)
    fun setAsciiEmoticonsEnabled(enabled: Boolean) =
        prefs.edit().putBoolean("ascii_emoticons_enabled", enabled).apply()

    fun isNewNotesButtonHidden(): Boolean = prefs.getBoolean("new_notes_button_hidden", false)
    fun setNewNotesButtonHidden(hidden: Boolean) = prefs.edit().putBoolean("new_notes_button_hidden", hidden).apply()

    fun isClientTagEnabled(): Boolean = prefs.getBoolean("client_tag_enabled", true)
    fun setClientTagEnabled(enabled: Boolean) = prefs.edit().putBoolean("client_tag_enabled", enabled).apply()

    fun isBlockHeightTagEnabled(): Boolean = prefs.getBoolean("blockheight_tag_enabled", true)
    fun setBlockHeightTagEnabled(enabled: Boolean) = prefs.edit().putBoolean("blockheight_tag_enabled", enabled).apply()

    fun isAutoLoadMedia(): Boolean = prefs.getBoolean("auto_load_media", true)
    fun setAutoLoadMedia(enabled: Boolean) = prefs.edit().putBoolean("auto_load_media", enabled).apply()

    fun isLinkPreviewsEnabled(): Boolean = prefs.getBoolean("link_previews_enabled", true)
    fun setLinkPreviewsEnabled(enabled: Boolean) = prefs.edit().putBoolean("link_previews_enabled", enabled).apply()

    fun isDmLinkPreviewsEnabled(): Boolean = prefs.getBoolean("dm_link_previews_enabled", false)
    fun setDmLinkPreviewsEnabled(enabled: Boolean) = prefs.edit().putBoolean("dm_link_previews_enabled", enabled).apply()

    fun isVideoAutoPlay(): Boolean = prefs.getBoolean("video_auto_load_v2", true)
    fun setVideoAutoPlay(enabled: Boolean) = prefs.edit().putBoolean("video_auto_load_v2", enabled).apply()

    fun isShowFeedReplies(): Boolean = prefs.getBoolean(KEY_SHOW_FEED_REPLIES, false)
    fun setShowFeedReplies(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_FEED_REPLIES, enabled).apply()
        getOrInitShowFeedRepliesFlow(prefs).value = enabled
    }

    // Loop videos in the timeline and full-screen gallery. Not yet
    // round-tripped over NIP-78 to match iOS, which carries the same TODO.
    fun isVideoLoop(): Boolean = prefs.getBoolean("video_loop", true)
    fun setVideoLoop(enabled: Boolean) = prefs.edit().putBoolean("video_loop", enabled).apply()

    fun isVideoMutedByDefault(): Boolean = prefs.getBoolean("video_muted", true)
    fun setVideoMutedByDefault(muted: Boolean) = prefs.edit().putBoolean("video_muted", muted).apply()

    fun getVideoVolume(): Float = prefs.getFloat("video_volume", 1.0f).coerceIn(0f, 1f)
    fun setVideoVolume(volume: Float) =
        prefs.edit().putFloat("video_volume", volume.coerceIn(0f, 1f)).apply()

    fun isMobileDataSaving(): Boolean = prefs.getBoolean(KEY_MOBILE_DATA_SAVING_AUTO, true)
    fun setMobileDataSaving(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MOBILE_DATA_SAVING_AUTO, enabled).apply()
        getOrInitDataSavingFlow(prefs).value = enabled
        recomputeEffectiveDataSaving()
    }

    fun isWalletInBottomBar(): Boolean = prefs.getBoolean("wallet_in_bottom_bar", false)
    fun setWalletInBottomBar(enabled: Boolean) {
        prefs.edit().putBoolean("wallet_in_bottom_bar", enabled).apply()
        getOrInitWalletInBottomBarFlow(prefs).value = enabled
    }

    fun getMediaLayoutStyle(): MediaLayoutStyle =
        MediaLayoutStyle.fromKey(prefs.getString("media_layout_style", null))
    fun setMediaLayoutStyle(style: MediaLayoutStyle) =
        prefs.edit().putString("media_layout_style", style.key).apply()

    /**
     * Display density of the notifications list. Defaults to
     * [NotificationFeedStyle.COMPACT] so rows stay dense and scannable;
     * the user can switch to [NotificationFeedStyle.EXPANDED] in Settings.
     */
    fun getNotificationFeedStyle(): NotificationFeedStyle =
        NotificationFeedStyle.fromKey(prefs.getString(KEY_NOTIFICATION_FEED_STYLE, null))
    fun setNotificationFeedStyle(style: NotificationFeedStyle) =
        prefs.edit().putString(KEY_NOTIFICATION_FEED_STYLE, style.key).apply()

    fun isNotificationsGrouped(): Boolean = prefs.getBoolean(KEY_NOTIFICATIONS_GROUPED, false)
    fun setNotificationsGrouped(grouped: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFICATIONS_GROUPED, grouped).apply()

    fun getLanguage(): String = prefs.getString("language", "system") ?: "system"
    fun setLanguage(language: String) = prefs.edit().putString("language", language).apply()

    fun isLiveStreamsHidden(): Boolean = prefs.getBoolean("live_streams_hidden", false)
    fun setLiveStreamsHidden(hidden: Boolean) = prefs.edit().putBoolean("live_streams_hidden", hidden).apply()

    fun isTranslationEnabled(): Boolean = prefs.getBoolean("translation_enabled", true)
    fun setTranslationEnabled(enabled: Boolean) = prefs.edit().putBoolean("translation_enabled", enabled).apply()

    fun isAutoTranslate(): Boolean =
        TranslationRepository.IS_AVAILABLE &&
            isTranslationEnabled() &&
            prefs.getBoolean("auto_translate", false)
    fun setAutoTranslate(enabled: Boolean) = prefs.edit().putBoolean("auto_translate", enabled).apply()

    fun getTranslationTargetLanguage(): String =
        prefs.getString("translation_target_lang", "system") ?: "system"
    fun setTranslationTargetLanguage(code: String) =
        prefs.edit().putString("translation_target_lang", code).apply()

    fun isPostUndoTimerEnabled(): Boolean = prefs.getBoolean("post_undo_timer_enabled", true)
    fun setPostUndoTimerEnabled(enabled: Boolean) = prefs.edit().putBoolean("post_undo_timer_enabled", enabled).apply()

    fun getPostUndoTimerSeconds(): Int {
        val stored = prefs.getInt("post_undo_timer_seconds", 10)
        return if (stored in postUndoTimerOptions) stored else 10
    }
    fun setPostUndoTimerSeconds(seconds: Int) = prefs.edit().putInt("post_undo_timer_seconds", seconds).apply()

    fun isPostUndoTimerForReplies(): Boolean = prefs.getBoolean("post_undo_timer_for_replies", false)
    fun setPostUndoTimerForReplies(enabled: Boolean) = prefs.edit().putBoolean("post_undo_timer_for_replies", enabled).apply()

    // ── Instant (a.k.a. quick) zaps ─────────────────────────────────────────
    // Hold-to-zap on the post-card fires immediately at the configured
    // amount when enabled; tap still opens the composer.

    fun isQuickZapEnabled(): Boolean = prefs.getBoolean("quick_zap_enabled", false)
    fun setQuickZapEnabled(enabled: Boolean) = prefs.edit().putBoolean("quick_zap_enabled", enabled).apply()

    fun getQuickZapAmountSats(): Long = prefs.getLong("quick_zap_amount_sats", 100L).coerceIn(1L, QUICK_ZAP_MAX_SATS)
    fun setQuickZapAmountSats(amount: Long) {
        // Hard clamp at 10K sats so an instant zap never bypasses the soft
        // confirmation dialog in the ZapSheet (which fires at >10K).
        val clamped = amount.coerceIn(1L, QUICK_ZAP_MAX_SATS)
        prefs.edit().putLong("quick_zap_amount_sats", clamped).apply()
    }

    fun getQuickZapMessage(): String = prefs.getString("quick_zap_message", "") ?: ""
    fun setQuickZapMessage(message: String) = prefs.edit().putString("quick_zap_message", message).apply()

    companion object {
        val postUndoTimerOptions = listOf(5, 10, 15, 20, 30)
        const val QUICK_ZAP_MAX_SATS = 10_000L

        /**
         * Pref key backing [NotificationFeedStyle]. Public so observers can
         * filter their `OnSharedPreferenceChangeListener` callbacks by it.
         */
        const val KEY_NOTIFICATION_FEED_STYLE = "notification_feed_style"
        const val KEY_NOTIFICATIONS_GROUPED = "notifications_grouped"
        const val KEY_MOBILE_DATA_SAVING_AUTO = "mobile_data_saving_auto_v2"
        const val KEY_SHOW_FEED_REPLIES = "show_feed_replies"

        @Volatile
        private var _mobileDataSavingFlow: MutableStateFlow<Boolean>? = null
        @Volatile
        private var _mobileDataSavingReadOnlyFlow: StateFlow<Boolean>? = null
        @Volatile
        private var _meteredNetworkFlow: MutableStateFlow<Boolean>? = null
        @Volatile
        private var _effectiveDataSavingFlow: MutableStateFlow<Boolean>? = null
        @Volatile
        private var _effectiveDataSavingReadOnlyFlow: StateFlow<Boolean>? = null
        @Volatile
        private var _showFeedRepliesFlow: MutableStateFlow<Boolean>? = null
        @Volatile
        private var _showFeedRepliesReadOnlyFlow: StateFlow<Boolean>? = null

        private fun getOrInitShowFeedRepliesFlow(prefs: android.content.SharedPreferences): MutableStateFlow<Boolean> {
            return _showFeedRepliesFlow ?: synchronized(this) {
                _showFeedRepliesFlow ?: MutableStateFlow(prefs.getBoolean(KEY_SHOW_FEED_REPLIES, false)).also {
                    _showFeedRepliesFlow = it
                    _showFeedRepliesReadOnlyFlow = it.asStateFlow()
                }
            }
        }

        fun showFeedRepliesFlow(context: Context): StateFlow<Boolean> {
            _showFeedRepliesReadOnlyFlow?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
            getOrInitShowFeedRepliesFlow(prefs)
            return _showFeedRepliesReadOnlyFlow!!
        }

        private fun getOrInitDataSavingFlow(prefs: android.content.SharedPreferences): MutableStateFlow<Boolean> {
            return _mobileDataSavingFlow ?: synchronized(this) {
                _mobileDataSavingFlow ?: MutableStateFlow(prefs.getBoolean(KEY_MOBILE_DATA_SAVING_AUTO, true)).also {
                    _mobileDataSavingFlow = it
                    _mobileDataSavingReadOnlyFlow = it.asStateFlow()
                }
            }
        }

        private fun ensureMeteredNetworkMonitor(context: Context): MutableStateFlow<Boolean> {
            _meteredNetworkFlow?.let { return it }
            return synchronized(this) {
                _meteredNetworkFlow ?: run {
                    val appCtx = context.applicationContext
                    val cm = runCatching {
                        appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    }.getOrNull()
                    val initialMetered = runCatching { cm?.isActiveNetworkMetered == true }.getOrDefault(false)
                    val flow = MutableStateFlow(initialMetered)
                    _meteredNetworkFlow = flow
                    if (cm != null) {
                        runCatching {
                            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                                override fun onAvailable(network: Network) {
                                    val metered = runCatching { cm.isActiveNetworkMetered }.getOrDefault(false)
                                    flow.value = metered
                                    recomputeEffectiveDataSaving()
                                }
                                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                                    val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                                    flow.value = metered
                                    recomputeEffectiveDataSaving()
                                }
                                override fun onLost(network: Network) {
                                    val metered = runCatching { cm.isActiveNetworkMetered }.getOrDefault(false)
                                    flow.value = metered
                                    recomputeEffectiveDataSaving()
                                }
                            })
                        }
                    }
                    flow
                }
            }
        }

        private fun recomputeEffectiveDataSaving() {
            val eff = _effectiveDataSavingFlow ?: return
            val prefEnabled = _mobileDataSavingFlow?.value ?: true
            val isMetered = _meteredNetworkFlow?.value ?: false
            eff.value = prefEnabled && isMetered
        }

        /** Setting preference flow (used in Settings UI). */
        fun mobileDataSavingFlow(context: Context): StateFlow<Boolean> {
            _mobileDataSavingReadOnlyFlow?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
            getOrInitDataSavingFlow(prefs)
            return _mobileDataSavingReadOnlyFlow!!
        }

        /**
         * Live effective Mobile Data Saving state: true ONLY when the Settings toggle is ON
         * AND Android reports a metered network (mobile data / metered hotspot). Automatically
         * switches off on unmetered Wi-Fi.
         */
        fun effectiveMobileDataSavingFlow(context: Context): StateFlow<Boolean> {
            _effectiveDataSavingReadOnlyFlow?.let { return it }
            return synchronized(this) {
                _effectiveDataSavingReadOnlyFlow ?: run {
                    val prefs = context.applicationContext.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
                    val prefFlow = getOrInitDataSavingFlow(prefs)
                    val meteredFlow = ensureMeteredNetworkMonitor(context)
                    val eff = MutableStateFlow(prefFlow.value && meteredFlow.value)
                    _effectiveDataSavingFlow = eff
                    _effectiveDataSavingReadOnlyFlow = eff.asStateFlow()
                    _effectiveDataSavingReadOnlyFlow!!
                }
            }
        }

        /** Test/runtime helper for injecting metered state in unit tests. */
        internal fun computeEffectiveDataSaving(prefEnabled: Boolean, isMeteredNetwork: Boolean): Boolean =
            prefEnabled && isMeteredNetwork

        /** Non-Context fast check for background coordinators (true only when actively saving on metered data). */
        fun isMobileDataSavingCached(): Boolean = _effectiveDataSavingFlow?.value == true

        @Volatile
        private var _walletInBottomBarFlow: MutableStateFlow<Boolean>? = null
        @Volatile
        private var _walletInBottomBarReadOnlyFlow: StateFlow<Boolean>? = null

        private fun getOrInitWalletInBottomBarFlow(prefs: android.content.SharedPreferences): MutableStateFlow<Boolean> {
            return _walletInBottomBarFlow ?: synchronized(this) {
                _walletInBottomBarFlow ?: MutableStateFlow(prefs.getBoolean("wallet_in_bottom_bar", false)).also {
                    _walletInBottomBarFlow = it
                    _walletInBottomBarReadOnlyFlow = it.asStateFlow()
                }
            }
        }

        fun walletInBottomBarFlow(context: Context): StateFlow<Boolean> {
            _walletInBottomBarReadOnlyFlow?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
            getOrInitWalletInBottomBarFlow(prefs)
            return _walletInBottomBarReadOnlyFlow!!
        }
    }

    /** Reset all interface preferences to defaults (called on full logout). */
    fun reset() {
        prefs.edit()
            .remove("accent_color")
            .remove("accent_option")
            .remove("theme")
            .remove("theme_mode")
            .remove("last_dark_theme_mode")
            .remove("large_text")
            .remove("text_size")
            .remove("ascii_emoticons_enabled")
            .remove("new_notes_button_hidden")
            .remove("zap_bolt_icon")
            .remove("dark_theme")
            .remove("balance_hidden")
            .remove("live_streams_hidden")
            .remove("post_undo_timer_enabled")
            .remove("post_undo_timer_seconds")
            .remove("post_undo_timer_for_replies")
            .remove("translation_enabled")
            .remove("translation_target_lang")
            .remove("auto_translate")
            .remove("media_layout_style")
            .remove("video_muted")
            .remove("video_volume")
            .remove("mobile_data_saving")
            .remove(KEY_MOBILE_DATA_SAVING_AUTO)
            .remove(KEY_SHOW_FEED_REPLIES)
            .remove("video_auto_load_v2")
            .remove("wallet_in_bottom_bar")
            .remove("blockheight_tag_enabled")
            .remove("quick_zap_amount_fiat")
            .remove(KEY_NOTIFICATION_FEED_STYLE)
            .remove(KEY_NOTIFICATIONS_GROUPED)
            .apply()
        getOrInitDataSavingFlow(prefs).value = true
        recomputeEffectiveDataSaving()
        getOrInitShowFeedRepliesFlow(prefs).value = false
        getOrInitWalletInBottomBarFlow(prefs).value = false
    }
}
