package com.wisp.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.ui.component.NsecPasteGuard
import com.wisp.app.repo.LocaleRepository
import com.wisp.app.ui.component.LocalMediaSettings
import com.wisp.app.ui.component.MediaSettings
import com.wisp.app.ui.component.PipController
import com.wisp.app.ui.theme.WispTheme

class MainActivity : FragmentActivity() {
    var deepLinkUri = mutableStateOf<String?>(null)
        private set
    var pendingShare = mutableStateOf<PendingShare?>(null)
        private set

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
        installSplashScreen()
        super.onCreate(savedInstanceState)
        NsecPasteGuard.setActivity(this)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
        setContent {
            val prefs = remember { getSharedPreferences("wisp_settings", Context.MODE_PRIVATE) }
            val interfacePrefs = remember { InterfacePreferences(this@MainActivity) }
            var isDarkTheme by rememberSaveable { mutableStateOf(prefs.getBoolean("dark_theme", true)) }
            var accentColor by remember { mutableStateOf(Color(interfacePrefs.getAccentColor())) }
            var isLargeText by remember { mutableStateOf(interfacePrefs.isLargeText()) }
            var themeName by remember { mutableStateOf(interfacePrefs.getTheme()) }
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
            val effectiveMediaSettings = if (pipActive != null) {
                mediaSettings.copy(videoAutoPlay = false)
            } else {
                mediaSettings
            }

            WispTheme(isDarkTheme = isDarkTheme, accentColor = accentColor, isLargeText = isLargeText, themeName = themeName) {
                CompositionLocalProvider(
                    LocalMediaSettings provides effectiveMediaSettings,
                    com.wisp.app.translate.LocalTranslationSettings provides translationSettings
                ) {
                    WispNavHost(
                        deepLinkUri = deepLinkUri.value,
                        onDeepLinkConsumed = { deepLinkUri.value = null },
                        pendingShare = pendingShare.value,
                        onPendingShareConsumed = { pendingShare.value = null },
                        isDarkTheme = isDarkTheme,
                        onToggleTheme = {
                            isDarkTheme = !isDarkTheme
                            prefs.edit().putBoolean("dark_theme", isDarkTheme).apply()
                        },
                        accentColor = accentColor,
                        isLargeText = isLargeText,
                        onInterfaceChanged = {
                            accentColor = Color(interfacePrefs.getAccentColor())
                            isLargeText = interfacePrefs.isLargeText()
                            themeName = interfacePrefs.getTheme()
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
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }
}
