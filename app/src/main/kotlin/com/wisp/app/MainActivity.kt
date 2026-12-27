package com.wisp.app

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon as AndroidIcon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.SystemBarStyle
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.ui.component.NsecPasteGuard
import com.wisp.app.repo.LocaleRepository
import com.wisp.app.ui.component.LocalMediaSettings
import com.wisp.app.ui.component.MediaSettings
import com.wisp.app.ui.component.PipController
import com.wisp.app.ui.component.PipState
import com.wisp.app.ui.component.SystemPipVideoSurface
import com.wisp.app.ui.component.computePipAspectRatio
import com.wisp.app.ui.theme.WispTheme
import com.wisp.app.ui.theme.resolveThemeDarkPolarity

class MainActivity : FragmentActivity() {
    var deepLinkUri = mutableStateOf<String?>(null)
        private set
    var pendingShare = mutableStateOf<PendingShare?>(null)
        private set

    private val actionPipTogglePlay: String get() = "$packageName.ACTION_PIP_TOGGLE_PLAY"
    private val actionPipToggleMute: String get() = "$packageName.ACTION_PIP_TOGGLE_MUTE"

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                actionPipTogglePlay -> {
                    val player = PipController.pipState.value?.player ?: return
                    val wasPlaying = player.isPlaying
                    if (wasPlaying) player.pause() else player.play()
                    syncSystemPipParams(PipController.pipState.value, playingOverride = !wasPlaying)
                }
                actionPipToggleMute -> {
                    PipController.setGlobalMuted(this@MainActivity, !PipController.globalMuted.value)
                    syncSystemPipParams(PipController.pipState.value)
                }
            }
        }
    }

    private fun hasSystemPipFeature(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun buildPipParams(pipState: PipState?, playingOverride: Boolean? = null): PictureInPictureParams {
        val (w, h) = computePipAspectRatio(pipState?.aspectRatio ?: (16f / 9f))
        val isPlaying = playingOverride ?: (pipState?.player?.isPlaying == true)
        val isMuted = PipController.globalMuted.value

        val playIntent = PendingIntent.getBroadcast(
            this,
            101,
            Intent(actionPipTogglePlay).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playAction = RemoteAction(
            AndroidIcon.createWithResource(
                this,
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            ),
            if (isPlaying) "Pause" else "Play",
            if (isPlaying) "Pause" else "Play",
            playIntent
        )

        val muteIntent = PendingIntent.getBroadcast(
            this,
            102,
            Intent(actionPipToggleMute).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val muteAction = RemoteAction(
            AndroidIcon.createWithResource(
                this,
                if (isMuted) android.R.drawable.ic_lock_silent_mode else android.R.drawable.ic_lock_silent_mode_off
            ),
            if (isMuted) "Unmute" else "Mute",
            if (isMuted) "Unmute" else "Mute",
            muteIntent
        )

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h))
            .setActions(listOf(playAction, muteAction))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(pipState != null)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun syncSystemPipParams(pipState: PipState?, playingOverride: Boolean? = null) {
        if (!hasSystemPipFeature()) return
        runCatching { setPictureInPictureParams(buildPipParams(pipState, playingOverride)) }
    }

    fun requestSystemPip() {
        val state = PipController.pipState.value ?: return
        if (!hasSystemPipFeature() || isInPictureInPictureMode) return
        runCatching { enterPictureInPictureMode(buildPipParams(state)) }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val share = ShareIntentParser.parse(intent, packageName)
        if (share != null) {
            pendingShare.value = share
            return
        }
        intent.data?.toString()?.let { uri ->
            deepLinkUri.value = uri
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
        val language = prefs.getString("language", "system") ?: "system"
        super.attachBaseContext(LocaleRepository.wrapContext(newBase, language))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.remove()
            }
        }
        val initialMode = InterfacePreferences(this).getThemeMode()
        val isNightConfig = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val bgColor = when (initialMode) {
            InterfacePreferences.ThemeMode.EMBER_LIGHT -> 0xFFFAF6F0.toInt()
            InterfacePreferences.ThemeMode.OLED_BLACK -> 0xFF000000.toInt()
            InterfacePreferences.ThemeMode.EMBER_DARK -> 0xFF0E0E11.toInt()
            InterfacePreferences.ThemeMode.SYSTEM ->
                if (isNightConfig) 0xFF0E0E11.toInt() else 0xFFFAF6F0.toInt()
        }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bgColor))
        NsecPasteGuard.setActivity(this)
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter().apply {
                addAction(actionPipTogglePlay)
                addAction(actionPipToggleMute)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
        setContent {
            val interfacePrefs = remember { InterfacePreferences(this@MainActivity) }
            var themeMode by remember { mutableStateOf(interfacePrefs.getThemeMode()) }
            var accentOption by remember { mutableStateOf(interfacePrefs.getAccentOption()) }
            var textSizeOption by remember { mutableStateOf(interfacePrefs.getTextSizeOption()) }
            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = resolveThemeDarkPolarity(themeMode, systemDark)
            val isLargeText = textSizeOption == InterfacePreferences.TextSizeOption.LARGE
            var mediaSettings by remember {
                mutableStateOf(MediaSettings(
                    autoLoadMedia = interfacePrefs.isAutoLoadMedia(),
                    videoAutoPlay = interfacePrefs.isVideoAutoPlay(),
                    videoLoop = interfacePrefs.isVideoLoop(),
                    mediaLayoutStyle = interfacePrefs.getMediaLayoutStyle(),
                    linkPreviewsEnabled = interfacePrefs.isLinkPreviewsEnabled(),
                    dmLinkPreviewsEnabled = interfacePrefs.isDmLinkPreviewsEnabled()
                ))
            }
            var translationSettings by remember {
                mutableStateOf(
                    com.wisp.app.translate.TranslationSettings(
                        enabled = interfacePrefs.isTranslationEnabled(),
                        autoTranslate = interfacePrefs.isAutoTranslate(),
                        targetLanguage = interfacePrefs.getTranslationTargetLanguage()
                    )
                )
            }

            LaunchedEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                )
            }

            val pipActive by PipController.pipState.collectAsState()
            val isInSystemPip by PipController.isInSystemPip.collectAsState()
            val isPipMuted by PipController.globalMuted.collectAsState()
            val mobileDataSaving by InterfacePreferences.mobileDataSavingFlow(this@MainActivity).collectAsState()
            var isPipPlaying by remember(pipActive?.player) {
                mutableStateOf(pipActive?.player?.isPlaying == true)
            }

            DisposableEffect(pipActive?.player) {
                val player = pipActive?.player
                if (player != null) {
                    isPipPlaying = player.isPlaying
                    val listener = object : Player.Listener {
                        override fun onIsPlayingChanged(playing: Boolean) {
                            isPipPlaying = playing
                        }
                    }
                    player.addListener(listener)
                    onDispose {
                        player.removeListener(listener)
                    }
                } else {
                    onDispose {}
                }
            }

            LaunchedEffect(pipActive, isPipPlaying, isPipMuted) {
                syncSystemPipParams(pipActive)
            }

            val effectiveMediaSettings = mediaSettings.effectiveFor(
                mobileDataSaving = mobileDataSaving,
                pipActive = pipActive != null
            )

            WispTheme(
                themeMode = themeMode,
                accentOption = accentOption,
                textSizeOption = textSizeOption
            ) {
                CompositionLocalProvider(
                    LocalMediaSettings provides effectiveMediaSettings,
                    com.wisp.app.translate.LocalTranslationSettings provides translationSettings
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WispNavHost(
                            deepLinkUri = deepLinkUri.value,
                            onDeepLinkConsumed = { deepLinkUri.value = null },
                            pendingShare = pendingShare.value,
                            onPendingShareConsumed = { pendingShare.value = null },
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = {
                                val next = if (isDarkTheme) {
                                    InterfacePreferences.ThemeMode.EMBER_LIGHT
                                } else {
                                    interfacePrefs.getLastDarkThemeMode()
                                }
                                interfacePrefs.setThemeMode(next)
                                themeMode = next
                            },
                            isLargeText = isLargeText,
                            onInterfaceChanged = {
                                themeMode = interfacePrefs.getThemeMode()
                                accentOption = interfacePrefs.getAccentOption()
                                textSizeOption = interfacePrefs.getTextSizeOption()
                                mediaSettings = MediaSettings(
                                    autoLoadMedia = interfacePrefs.isAutoLoadMedia(),
                                    videoAutoPlay = interfacePrefs.isVideoAutoPlay(),
                                    videoLoop = interfacePrefs.isVideoLoop(),
                                    mediaLayoutStyle = interfacePrefs.getMediaLayoutStyle(),
                                    linkPreviewsEnabled = interfacePrefs.isLinkPreviewsEnabled(),
                                    dmLinkPreviewsEnabled = interfacePrefs.isDmLinkPreviewsEnabled()
                                )
                                translationSettings = com.wisp.app.translate.TranslationSettings(
                                    enabled = interfacePrefs.isTranslationEnabled(),
                                    autoTranslate = interfacePrefs.isAutoTranslate(),
                                    targetLanguage = interfacePrefs.getTranslationTargetLanguage()
                                )
                            }
                        )
                        val sysPipState = pipActive
                        if (isInSystemPip && sysPipState != null) {
                            SystemPipVideoSurface(
                                pipState = sysPipState,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (PipController.pipState.value != null && !isInPictureInPictureMode) {
            requestSystemPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipController.isInSystemPip.value = isInPictureInPictureMode
        // User dismissed the OS PiP window while backgrounded -> stop and release player.
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            PipController.exitPip()
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipActionReceiver) }
        PipController.isInSystemPip.value = false
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }
}
