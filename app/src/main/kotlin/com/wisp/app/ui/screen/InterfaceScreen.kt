package com.wisp.app.ui.screen

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.wisp.app.R
import com.wisp.app.nostr.Nip46Signer
import com.wisp.app.repo.DiagnosticLogger
import com.wisp.app.repo.HlsLivenessProbe
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.LiveProbeResult
import com.wisp.app.repo.LiveStream
import com.wisp.app.repo.LocaleRepository
import com.wisp.app.repo.TranslationRepository
import com.wisp.app.ui.theme.isLight
import com.wisp.app.ui.theme.wispSwitchColors
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationsViewModel
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SettingsGroupTab {
    ALL,
    INTERFACE,
    NETWORK,
    SAFETY,
    INFO
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InterfaceScreen(
    application: Application,
    interfacePrefs: InterfacePreferences,
    translationRepo: TranslationRepository? = null,
    notificationsViewModel: NotificationsViewModel? = null,
    notifSoundEnabled: Boolean = true,
    onToggleNotifSound: () -> Unit = {},
    nip46Signer: Nip46Signer? = null,
    liveStreams: List<LiveStream> = emptyList(),
    onRefreshLiveStreams: () -> Unit = {},
    onLiveProbeResultsUpdated: (Map<String, LiveProbeResult>) -> Unit = {},
    connectedRelayCount: Int = 0,
    onRelays: () -> Unit = {},
    onMediaServers: () -> Unit = {},
    onWallet: () -> Unit = {},
    onPowSettings: () -> Unit = {},
    onSafety: () -> Unit = {},
    onKeys: () -> Unit = {},
    onCustomEmojis: () -> Unit = {},
    onBack: () -> Unit,
    onChanged: () -> Unit
) {
    var activeTab by remember { mutableStateOf(SettingsGroupTab.ALL) }
    var openInterface by remember { mutableStateOf(true) }
    var openNetwork by remember { mutableStateOf(true) }
    var openSafety by remember { mutableStateOf(true) }
    var openInfo by remember { mutableStateOf(true) }

    var themeMode by remember { mutableStateOf(interfacePrefs.getThemeMode()) }
    var accentOption by remember { mutableStateOf(interfacePrefs.getAccentOption()) }
    var textSizeOption by remember { mutableStateOf(interfacePrefs.getTextSizeOption()) }
    var asciiEmoticonsEnabled by remember { mutableStateOf(interfacePrefs.isAsciiEmoticonsEnabled()) }
    var newNotesHidden by remember { mutableStateOf(interfacePrefs.isNewNotesButtonHidden()) }
    var clientTagEnabled by remember { mutableStateOf(interfacePrefs.isClientTagEnabled()) }
    var blockHeightTagEnabled by remember { mutableStateOf(interfacePrefs.isBlockHeightTagEnabled()) }
    var autoLoadMedia by remember { mutableStateOf(interfacePrefs.isAutoLoadMedia()) }
    var linkPreviewsEnabled by remember { mutableStateOf(interfacePrefs.isLinkPreviewsEnabled()) }
    var dmLinkPreviewsEnabled by remember { mutableStateOf(interfacePrefs.isDmLinkPreviewsEnabled()) }
    var videoAutoPlay by remember { mutableStateOf(interfacePrefs.isVideoAutoPlay()) }
    var videoLoop by remember { mutableStateOf(interfacePrefs.isVideoLoop()) }
    val mobileDataSaving by InterfacePreferences.mobileDataSavingFlow(application).collectAsState()
    var mediaLayout by remember { mutableStateOf(interfacePrefs.getMediaLayoutStyle()) }
    var liveStreamsHidden by remember { mutableStateOf(interfacePrefs.isLiveStreamsHidden()) }
    var youtubeInAppPlayer by remember { mutableStateOf(interfacePrefs.isYoutubeInAppPlayerEnabled()) }
    var notifFeedStyle by remember { mutableStateOf(interfacePrefs.getNotificationFeedStyle()) }
    var translationEnabled by remember { mutableStateOf(interfacePrefs.isTranslationEnabled()) }
    var autoTranslate by remember { mutableStateOf(interfacePrefs.isAutoTranslate()) }
    var targetLanguage by remember { mutableStateOf(interfacePrefs.getTranslationTargetLanguage()) }
    var showTargetLangDialog by remember { mutableStateOf(false) }
    var showModelPickerDialog by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(null) }
    var selectedLanguage by remember { mutableStateOf(interfacePrefs.getLanguage()) }
    var languagesExpanded by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val isLightTheme = MaterialTheme.colorScheme.isLight
    val accentInterface = MaterialTheme.colorScheme.primary
    val accentNetwork = if (isLightTheme) Color(0xFF0369A1) else Color(0xFF38BDF8)
    val accentSafety = if (isLightTheme) Color(0xFF047857) else Color(0xFF34D399)
    val accentInfo = if (isLightTheme) Color(0xFF6D28D9) else Color(0xFFA78BFA)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.drawer_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
        ) {
            // Flat underline group tabs (zero pills)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsUnderlineTab(
                    label = stringResource(R.string.settings_tab_all),
                    dotColor = null,
                    underlineColor = MaterialTheme.colorScheme.primary,
                    selected = activeTab == SettingsGroupTab.ALL,
                    onClick = { activeTab = SettingsGroupTab.ALL }
                )
                SettingsUnderlineTab(
                    label = stringResource(R.string.settings_tab_interface),
                    dotColor = accentInterface,
                    underlineColor = accentInterface,
                    selected = activeTab == SettingsGroupTab.INTERFACE,
                    onClick = { activeTab = SettingsGroupTab.INTERFACE; openInterface = true }
                )
                SettingsUnderlineTab(
                    label = stringResource(R.string.settings_tab_network),
                    dotColor = accentNetwork,
                    underlineColor = accentNetwork,
                    selected = activeTab == SettingsGroupTab.NETWORK,
                    onClick = { activeTab = SettingsGroupTab.NETWORK; openNetwork = true }
                )
                SettingsUnderlineTab(
                    label = stringResource(R.string.settings_tab_safety),
                    dotColor = accentSafety,
                    underlineColor = accentSafety,
                    selected = activeTab == SettingsGroupTab.SAFETY,
                    onClick = { activeTab = SettingsGroupTab.SAFETY; openSafety = true }
                )
                SettingsUnderlineTab(
                    label = stringResource(R.string.settings_tab_info),
                    dotColor = accentInfo,
                    underlineColor = accentInfo,
                    selected = activeTab == SettingsGroupTab.INFO,
                    onClick = { activeTab = SettingsGroupTab.INFO; openInfo = true }
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // ── GROUP 1: Interface & Personalization ────────────────────
                if (activeTab == SettingsGroupTab.ALL || activeTab == SettingsGroupTab.INTERFACE) {
                    SettingsGroupBanner(
                        title = stringResource(R.string.settings_group_interface),
                        accent = accentInterface,
                        isOpen = openInterface,
                        onToggle = { openInterface = !openInterface }
                    )
                    AnimatedVisibility(visible = openInterface) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            // 1a. Appearance
                            SettingsSectionCard(title = stringResource(R.string.settings_appearance)) {
                                Text(
                                    text = stringResource(R.string.settings_theme),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    InterfacePreferences.ThemeMode.entries.forEach { mode ->
                                        val selected = themeMode == mode
                                        Surface(
                                            onClick = {
                                                themeMode = mode
                                                interfacePrefs.setThemeMode(mode)
                                                onChanged()
                                            },
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceVariant,
                                            border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
                                        ) {
                                            Text(
                                                text = mode.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = stringResource(R.string.settings_accent_color),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    InterfacePreferences.AccentOption.entries.forEach { option ->
                                        val selected = accentOption == option
                                        val swatchColor = Color(option.darkHex)
                                        Surface(
                                            onClick = {
                                                accentOption = option
                                                interfacePrefs.setAccentOption(option)
                                                onChanged()
                                            },
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (selected) MaterialTheme.colorScheme.surfaceVariant
                                            else MaterialTheme.colorScheme.surface,
                                            border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                            else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clip(CircleShape)
                                                        .background(swatchColor)
                                                ) {
                                                    if (selected) {
                                                        Icon(
                                                            imageVector = Icons.Default.Check,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(11.dp)
                                                        )
                                                    }
                                                }
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = option.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (selected) MaterialTheme.colorScheme.onSurface
                                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(16.dp))
                                Text(
                                    text = stringResource(R.string.settings_text_size),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(8.dp))
                                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                    val sizes = InterfacePreferences.TextSizeOption.entries
                                    sizes.forEachIndexed { idx, opt ->
                                        SegmentedButton(
                                            selected = textSizeOption == opt,
                                            onClick = {
                                                textSizeOption = opt
                                                interfacePrefs.setTextSizeOption(opt)
                                                onChanged()
                                            },
                                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = sizes.size)
                                        ) {
                                            Text(opt.label)
                                        }
                                    }
                                }

                                Spacer(Modifier.height(14.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_ascii_emoticons),
                                    subtitle = stringResource(R.string.settings_ascii_emoticons_desc),
                                    checked = asciiEmoticonsEnabled,
                                    onCheckedChange = {
                                        asciiEmoticonsEnabled = it
                                        interfacePrefs.setAsciiEmoticonsEnabled(it)
                                        onChanged()
                                    }
                                )
                            }

                            // 1b. Unified Language & Translation
                            SettingsSectionCard(title = stringResource(R.string.settings_lang_translation)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { languagesExpanded = !languagesExpanded }
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.settings_language),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = LocaleRepository.getLanguageDisplayName(selectedLanguage),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = if (languagesExpanded) "▲" else "▼",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (languagesExpanded) {
                                    Spacer(Modifier.height(6.dp))
                                    LocaleRepository.supportedLanguages.forEach { language ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedLanguage = language.code
                                                    interfacePrefs.setLanguage(language.code)
                                                    LocaleRepository.applyLanguage(application, language.code)
                                                    languagesExpanded = false
                                                    // On API 33+, LocaleManager auto-recreates the Activity; on API 26-32
                                                    // MainActivity extends FragmentActivity so a single recreate() is required (AUD-13).
                                                    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                                                        context.findActivity()?.recreate()
                                                    }
                                                }
                                                .padding(vertical = 10.dp, horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = language.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (selectedLanguage == language.code) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (selectedLanguage == language.code) {
                                                Text(
                                                    text = "✓",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }

                                if (TranslationRepository.IS_AVAILABLE) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_translation),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Card(
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        translationEnabled = true
                                                        interfacePrefs.setTranslationEnabled(true)
                                                        onChanged()
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                RadioButton(
                                                    selected = translationEnabled,
                                                    onClick = {
                                                        translationEnabled = true
                                                        interfacePrefs.setTranslationEnabled(true)
                                                        onChanged()
                                                    }
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(stringResource(R.string.settings_translation_mode_offline), style = MaterialTheme.typography.bodyMedium)
                                                    Text(
                                                        stringResource(R.string.settings_translation_mode_offline_desc),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        translationEnabled = false
                                                        interfacePrefs.setTranslationEnabled(false)
                                                        onChanged()
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                RadioButton(
                                                    selected = !translationEnabled,
                                                    onClick = {
                                                        translationEnabled = false
                                                        interfacePrefs.setTranslationEnabled(false)
                                                        onChanged()
                                                    }
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(stringResource(R.string.settings_translation_mode_disabled), style = MaterialTheme.typography.bodyMedium)
                                                    Text(
                                                        stringResource(R.string.settings_translation_mode_disabled_desc),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (translationEnabled) {
                                        Spacer(Modifier.height(12.dp))
                                        SettingsSwitchRow(
                                            title = stringResource(R.string.settings_auto_translate),
                                            subtitle = stringResource(R.string.settings_auto_translate_description),
                                            checked = autoTranslate,
                                            onCheckedChange = {
                                                autoTranslate = it
                                                interfacePrefs.setAutoTranslate(it)
                                                onChanged()
                                            }
                                        )

                                        Spacer(Modifier.height(12.dp))
                                        val deviceLangName = remember { TranslationRepository.displayName(Locale.getDefault().language) }
                                        val targetDisplay = if (targetLanguage == "system") {
                                            stringResource(R.string.settings_translation_target_device, deviceLangName)
                                        } else {
                                            TranslationRepository.displayName(targetLanguage)
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { showTargetLangDialog = true }
                                                .padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(stringResource(R.string.settings_translation_target), style = MaterialTheme.typography.bodyMedium)
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.surfaceVariant
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                ) {
                                                    Text(targetDisplay, style = MaterialTheme.typography.bodySmall)
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }

                                        if (translationRepo != null) {
                                            val installedModels by translationRepo.installedModels.collectAsState()
                                            val activeDownloads by translationRepo.activeDownloads.collectAsState()
                                            val usedBytes = installedModels.sumOf { it.sizeOnDiskBytes }
                                            val usedLabel = String.format(Locale.US, "%.1f MB", usedBytes / (1024.0 * 1024.0))

                                            Spacer(Modifier.height(12.dp))
                                            Card(
                                                shape = RoundedCornerShape(8.dp),
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(14.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(stringResource(R.string.settings_offline_models), style = MaterialTheme.typography.titleSmall)
                                                        Surface(
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = MaterialTheme.colorScheme.surface
                                                        ) {
                                                            Text(
                                                                text = stringResource(R.string.settings_models_used, usedLabel),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                    }

                                                    installedModels.forEach { info ->
                                                        Spacer(Modifier.height(10.dp))
                                                        val pairSize = String.format(Locale.US, "%.1f MB", info.sizeOnDiskBytes / (1024.0 * 1024.0))
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    "${TranslationRepository.displayName(info.pair.source)} → ${TranslationRepository.displayName(info.pair.target)}",
                                                                    style = MaterialTheme.typography.bodyMedium
                                                                )
                                                                Text(
                                                                    stringResource(R.string.settings_model_ready, pairSize),
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                            IconButton(onClick = { translationRepo.deleteModel(info.pair.pair) }) {
                                                                Icon(
                                                                    Icons.Outlined.Delete,
                                                                    contentDescription = stringResource(R.string.btn_delete),
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                        }
                                                    }

                                                    activeDownloads.forEach { (pairId, progress) ->
                                                        val entry = translationRepo.manifest.findPair(pairId)
                                                        val title = if (entry != null) {
                                                            "${TranslationRepository.displayName(entry.source)} → ${TranslationRepository.displayName(entry.target)}"
                                                        } else {
                                                            pairId
                                                        }
                                                        val pct = (progress * 100f).toInt().coerceIn(0, 100)
                                                        Spacer(Modifier.height(10.dp))
                                                        Column(modifier = Modifier.fillMaxWidth()) {
                                                            Text(title, style = MaterialTheme.typography.bodyMedium)
                                                            Text(
                                                                if (progress <= 0f) {
                                                                    stringResource(R.string.settings_model_connecting)
                                                                } else {
                                                                    stringResource(R.string.settings_model_downloading, pct)
                                                                },
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            Spacer(Modifier.height(4.dp))
                                                            if (progress <= 0f) {
                                                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                                            } else {
                                                                LinearProgressIndicator(
                                                                    progress = { progress.coerceIn(0f, 1f) },
                                                                    modifier = Modifier.fillMaxWidth()
                                                                )
                                                            }
                                                        }
                                                    }

                                                    modelError?.let { err ->
                                                        Spacer(Modifier.height(8.dp))
                                                        Text(
                                                            err,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.error
                                                        )
                                                    }

                                                    Spacer(Modifier.height(12.dp))
                                                    OutlinedButton(
                                                        onClick = {
                                                            modelError = null
                                                            showModelPickerDialog = true
                                                        },
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(stringResource(R.string.settings_download_model))
                                                    }
                                                }
                                            }

                                            Spacer(Modifier.height(8.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.Shield,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    stringResource(R.string.settings_models_privacy_footer),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }

                                            if (showTargetLangDialog) {
                                                val supportedTargets = remember(translationRepo) {
                                                    translationRepo.manifest.supportedTargetLanguages()
                                                        .sortedBy { TranslationRepository.displayName(it) }
                                                }
                                                AlertDialog(
                                                    onDismissRequest = { showTargetLangDialog = false },
                                                    title = { Text(stringResource(R.string.settings_translation_target)) },
                                                    text = {
                                                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable {
                                                                        targetLanguage = "system"
                                                                        interfacePrefs.setTranslationTargetLanguage("system")
                                                                        onChanged()
                                                                        showTargetLangDialog = false
                                                                    }
                                                                    .padding(vertical = 8.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                RadioButton(selected = targetLanguage == "system", onClick = null)
                                                                Spacer(Modifier.width(8.dp))
                                                                Text(stringResource(R.string.settings_translation_target_device, deviceLangName))
                                                            }
                                                            supportedTargets.forEach { code ->
                                                                Row(
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .clickable {
                                                                            targetLanguage = code
                                                                            interfacePrefs.setTranslationTargetLanguage(code)
                                                                            onChanged()
                                                                            showTargetLangDialog = false
                                                                        }
                                                                        .padding(vertical = 8.dp),
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    RadioButton(selected = targetLanguage == code, onClick = null)
                                                                    Spacer(Modifier.width(8.dp))
                                                                    Text(TranslationRepository.displayName(code))
                                                                }
                                                            }
                                                        }
                                                    },
                                                    confirmButton = {
                                                        TextButton(onClick = { showTargetLangDialog = false }) {
                                                            Text(stringResource(R.string.btn_cancel))
                                                        }
                                                    }
                                                )
                                            }

                                            if (showModelPickerDialog) {
                                                val installedIds = installedModels.map { it.pair.pair }.toSet()
                                                val available = remember(installedModels, activeDownloads) {
                                                    val resolvedTarget = translationRepo.resolvedTargetLanguage()
                                                    translationRepo.manifest.pairs
                                                        .filter { it.pair !in installedIds && it.pair !in activeDownloads }
                                                        .sortedWith(
                                                            compareByDescending<com.wisp.app.translate.ModelPairEntry> { it.target == resolvedTarget }
                                                                .thenByDescending { it.target == "en" }
                                                                .thenBy { TranslationRepository.displayName(it.source) }
                                                                .thenBy { TranslationRepository.displayName(it.target) }
                                                        )
                                                }
                                                AlertDialog(
                                                    onDismissRequest = { showModelPickerDialog = false },
                                                    title = { Text(stringResource(R.string.settings_download_model)) },
                                                    text = {
                                                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                                            available.forEach { entry ->
                                                                val sizeLabel = String.format(Locale.US, "%.1f MB", entry.totalCompressedBytes / (1024.0 * 1024.0))
                                                                Row(
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .clickable {
                                                                            modelError = null
                                                                            showModelPickerDialog = false
                                                                            translationRepo.downloadModel(entry.pair) { err ->
                                                                                modelError = err
                                                                            }
                                                                        }
                                                                        .padding(vertical = 10.dp),
                                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    Text(
                                                                        "${TranslationRepository.displayName(entry.source)} → ${TranslationRepository.displayName(entry.target)}",
                                                                        style = MaterialTheme.typography.bodyMedium
                                                                    )
                                                                    Text(
                                                                        sizeLabel,
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    },
                                                    confirmButton = {
                                                        TextButton(onClick = { showModelPickerDialog = false }) {
                                                            Text(stringResource(R.string.btn_cancel))
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 1c. Notifications subgroup (moved from Notifications TopAppBar)
                            SettingsSectionCard(title = stringResource(R.string.settings_notifications)) {
                                Text(stringResource(R.string.settings_notif_list_style), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    stringResource(R.string.settings_notif_list_style_description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                val notifStyleOptions = listOf(
                                    InterfacePreferences.NotificationFeedStyle.COMPACT to R.string.settings_notif_list_style_compact,
                                    InterfacePreferences.NotificationFeedStyle.EXPANDED to R.string.settings_notif_list_style_expanded
                                )
                                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                    notifStyleOptions.forEachIndexed { index, (style, labelRes) ->
                                        SegmentedButton(
                                            selected = notifFeedStyle == style,
                                            onClick = {
                                                notifFeedStyle = style
                                                interfacePrefs.setNotificationFeedStyle(style)
                                                notificationsViewModel?.setFeedStyle(style)
                                                onChanged()
                                            },
                                            shape = SegmentedButtonDefaults.itemShape(
                                                index = index,
                                                count = notifStyleOptions.size
                                            )
                                        ) {
                                            Text(stringResource(labelRes))
                                        }
                                    }
                                }

                                Spacer(Modifier.height(14.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_notif_sound),
                                    subtitle = stringResource(R.string.settings_notif_sound_desc),
                                    checked = notifSoundEnabled,
                                    onCheckedChange = { onToggleNotifSound() }
                                )

                                if (notificationsViewModel != null) {
                                    val enabledTypes by notificationsViewModel.enabledTypes.collectAsState()
                                    val chatRoomsEnabled by notificationsViewModel.chatRoomsEnabled.collectAsState()
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            stringResource(R.string.notif_filter_title),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            TextButton(onClick = { notificationsViewModel.enableAll() }) {
                                                Text(stringResource(R.string.notif_enable_all))
                                            }
                                            TextButton(onClick = { notificationsViewModel.disableAll() }) {
                                                Text(stringResource(R.string.notif_disable_all))
                                            }
                                        }
                                    }

                                    NotificationFilter.entries.forEach { filter ->
                                        val enabled = filter in enabledTypes
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { notificationsViewModel.toggleType(filter) }
                                                .padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val iconTint = if (enabled) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outline
                                            if (filter == NotificationFilter.ZAPS) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_bolt),
                                                    contentDescription = null,
                                                    tint = iconTint,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            } else {
                                                Icon(
                                                    notifFilterIcon(filter),
                                                    contentDescription = null,
                                                    tint = iconTint,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                stringResource(filter.labelResId),
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Switch(
                                                checked = enabled,
                                                onCheckedChange = { notificationsViewModel.toggleType(filter) },
                                                colors = wispSwitchColors()
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { notificationsViewModel.toggleChatRooms() }
                                            .padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Outlined.Forum,
                                            contentDescription = null,
                                            tint = if (chatRoomsEnabled) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            stringResource(R.string.notif_chat_rooms),
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Switch(
                                            checked = chatRoomsEnabled,
                                            onCheckedChange = { notificationsViewModel.toggleChatRooms() },
                                            colors = wispSwitchColors()
                                        )
                                    }
                                }
                            }

                            // 1d. Feed, Media & Posting
                            SettingsSectionCard(title = stringResource(R.string.settings_feed_media_posting)) {
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_hide_new_notes_button),
                                    subtitle = stringResource(R.string.settings_hide_new_notes_description),
                                    checked = newNotesHidden,
                                    onCheckedChange = {
                                        newNotesHidden = it
                                        interfacePrefs.setNewNotesButtonHidden(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_auto_load_media),
                                    subtitle = stringResource(R.string.settings_auto_load_description),
                                    checked = autoLoadMedia,
                                    onCheckedChange = {
                                        autoLoadMedia = it
                                        interfacePrefs.setAutoLoadMedia(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_feed_link_previews),
                                    subtitle = stringResource(R.string.settings_feed_link_previews_desc),
                                    checked = linkPreviewsEnabled,
                                    onCheckedChange = {
                                        linkPreviewsEnabled = it
                                        interfacePrefs.setLinkPreviewsEnabled(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_dm_link_previews),
                                    subtitle = stringResource(R.string.settings_dm_link_previews_desc),
                                    checked = dmLinkPreviewsEnabled,
                                    onCheckedChange = {
                                        dmLinkPreviewsEnabled = it
                                        interfacePrefs.setDmLinkPreviewsEnabled(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_video_autoplay),
                                    subtitle = stringResource(R.string.settings_video_autoplay_description),
                                    checked = videoAutoPlay,
                                    onCheckedChange = {
                                        videoAutoPlay = it
                                        interfacePrefs.setVideoAutoPlay(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_video_loop),
                                    subtitle = stringResource(R.string.settings_video_loop_description),
                                    checked = videoLoop,
                                    onCheckedChange = {
                                        videoLoop = it
                                        interfacePrefs.setVideoLoop(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = "Play YouTube links in-app",
                                    subtitle = "Open YouTube links in a modal youtube-nocookie player when Tor is off (otherwise opens externally).",
                                    checked = youtubeInAppPlayer,
                                    onCheckedChange = {
                                        youtubeInAppPlayer = it
                                        interfacePrefs.setYoutubeInAppPlayerEnabled(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_mobile_data_saving),
                                    subtitle = stringResource(R.string.settings_mobile_data_saving_desc),
                                    checked = mobileDataSaving,
                                    onCheckedChange = {
                                        interfacePrefs.setMobileDataSaving(it)
                                        onChanged()
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.settings_media_layout), style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        stringResource(R.string.settings_media_layout_description),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    val mediaLayoutOptions = listOf(
                                        InterfacePreferences.MediaLayoutStyle.GALLERY to R.string.settings_media_layout_gallery,
                                        InterfacePreferences.MediaLayoutStyle.STACK to R.string.settings_media_layout_stack
                                    )
                                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                        mediaLayoutOptions.forEachIndexed { index, (style, labelRes) ->
                                            SegmentedButton(
                                                selected = mediaLayout == style,
                                                onClick = {
                                                    mediaLayout = style
                                                    interfacePrefs.setMediaLayoutStyle(style)
                                                    onChanged()
                                                },
                                                shape = SegmentedButtonDefaults.itemShape(
                                                    index = index,
                                                    count = mediaLayoutOptions.size
                                                )
                                            ) {
                                                Text(stringResource(labelRes))
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_hide_live_streams),
                                    subtitle = stringResource(R.string.settings_hide_live_streams_description),
                                    checked = liveStreamsHidden,
                                    onCheckedChange = {
                                        liveStreamsHidden = it
                                        interfacePrefs.setLiveStreamsHidden(it)
                                        onChanged()
                                    }
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 12.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_tag_notes),
                                    subtitle = stringResource(R.string.settings_tag_notes_description),
                                    checked = clientTagEnabled,
                                    onCheckedChange = {
                                        clientTagEnabled = it
                                        interfacePrefs.setClientTagEnabled(it)
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_block_timestamp),
                                    subtitle = stringResource(R.string.settings_block_timestamp_desc),
                                    checked = blockHeightTagEnabled,
                                    onCheckedChange = {
                                        blockHeightTagEnabled = it
                                        interfacePrefs.setBlockHeightTagEnabled(it)
                                        com.wisp.app.repo.BlockClockRepository.setEnabled(it)
                                    }
                                )

                                var undoTimerEnabled by remember { mutableStateOf(interfacePrefs.isPostUndoTimerEnabled()) }
                                var undoTimerSeconds by remember { mutableIntStateOf(interfacePrefs.getPostUndoTimerSeconds()) }
                                var undoTimerForReplies by remember { mutableStateOf(interfacePrefs.isPostUndoTimerForReplies()) }

                                Spacer(Modifier.height(12.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_undo_countdown),
                                    subtitle = stringResource(R.string.settings_undo_countdown_description),
                                    checked = undoTimerEnabled,
                                    onCheckedChange = {
                                        undoTimerEnabled = it
                                        interfacePrefs.setPostUndoTimerEnabled(it)
                                    }
                                )
                                if (undoTimerEnabled) {
                                    Spacer(Modifier.height(8.dp))
                                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                        InterfacePreferences.postUndoTimerOptions.forEachIndexed { index, secs ->
                                            SegmentedButton(
                                                selected = undoTimerSeconds == secs,
                                                onClick = {
                                                    undoTimerSeconds = secs
                                                    interfacePrefs.setPostUndoTimerSeconds(secs)
                                                },
                                                shape = SegmentedButtonDefaults.itemShape(
                                                    index = index,
                                                    count = InterfacePreferences.postUndoTimerOptions.size
                                                )
                                            ) {
                                                Text(stringResource(R.string.settings_seconds_short, secs))
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    SettingsSwitchRow(
                                        title = stringResource(R.string.settings_undo_include_replies),
                                        subtitle = stringResource(R.string.settings_undo_include_replies_description),
                                        checked = undoTimerForReplies,
                                        onCheckedChange = {
                                            undoTimerForReplies = it
                                            interfacePrefs.setPostUndoTimerForReplies(it)
                                        }
                                    )
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 12.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                                SettingsLinkRow(
                                    icon = Icons.Outlined.EmojiEmotions,
                                    title = stringResource(R.string.drawer_custom_emojis),
                                    subtitle = stringResource(R.string.settings_custom_emojis_desc),
                                    onClick = onCustomEmojis
                                )
                            }
                        }
                    }
                }

                // ── GROUP 2: Network, Media & Zaps ──────────────────────────
                if (activeTab == SettingsGroupTab.ALL || activeTab == SettingsGroupTab.NETWORK) {
                    SettingsGroupBanner(
                        title = stringResource(R.string.settings_group_network),
                        accent = accentNetwork,
                        isOpen = openNetwork,
                        onToggle = { openNetwork = !openNetwork }
                    )
                    AnimatedVisibility(visible = openNetwork) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Nostr Relays
                            Surface(
                                onClick = onRelays,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.settings_nostr_relays),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (connectedRelayCount > 0) {
                                                stringResource(R.string.settings_relays_connected_desc, connectedRelayCount)
                                            } else {
                                                stringResource(R.string.settings_relays_manage_desc)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    val statusGreen = if (isLightTheme) {
                                        Color(0xFF047857)
                                    } else {
                                        Color(0xFF34D399)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (connectedRelayCount > 0) statusGreen.copy(alpha = 0.16f)
                                        else MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = if (connectedRelayCount > 0) {
                                                stringResource(R.string.settings_relays_online, connectedRelayCount)
                                            } else {
                                                stringResource(R.string.settings_relays_offline)
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (connectedRelayCount > 0) statusGreen
                                            else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            // Live NIP-46 Bunker Status (when bunker session active)
                            if (nip46Signer != null) {
                                val bunkerStatus by nip46Signer.statusFlow.collectAsState()
                                var pinging by remember { mutableStateOf(false) }
                                SettingsSectionCard(title = stringResource(R.string.settings_bunker_status)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val isOnline = bunkerStatus.connectedRelays > 0
                                        val statusGreen = if (isLightTheme) {
                                            Color(0xFF047857)
                                        } else {
                                            Color(0xFF34D399)
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (isOnline) statusGreen.copy(alpha = 0.16f)
                                            else MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = if (isOnline) {
                                                    stringResource(
                                                        R.string.settings_bunker_connected,
                                                        bunkerStatus.connectedRelays,
                                                        bunkerStatus.totalRelays
                                                    )
                                                } else {
                                                    stringResource(R.string.settings_bunker_disconnected)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (isOnline) statusGreen else MaterialTheme.colorScheme.error,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        val lastOk = bunkerStatus.lastPingOk
                                        val lastMs = bunkerStatus.lastPingLatencyMs
                                        if (lastOk != null && lastMs != null) {
                                            Text(
                                                text = if (lastOk) stringResource(R.string.settings_bunker_ping_ok, lastMs)
                                                else stringResource(R.string.settings_bunker_ping_fail, lastMs),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = if (lastOk) statusGreen else MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                    if (bunkerStatus.relayUrls.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        bunkerStatus.relayUrls.forEach { url ->
                                            Text(
                                                text = Nip46Signer.displayRelayHost(url),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = {
                                            if (pinging) return@OutlinedButton
                                            pinging = true
                                            scope.launch {
                                                try {
                                                    nip46Signer.pingAndReconnect()
                                                } finally {
                                                    pinging = false
                                                }
                                            }
                                        },
                                        enabled = !pinging,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (pinging) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Text(stringResource(R.string.settings_bunker_ping_btn))
                                        }
                                    }
                                }
                            }

                            // Combined Live Streams Refresh & Verify
                            val hlsProbe = remember { HlsLivenessProbe() }
                            var verifyingLive by remember { mutableStateOf(false) }
                            var liveVerifySummary by remember { mutableStateOf<String?>(null) }
                            SettingsSectionCard(title = stringResource(R.string.settings_live_streams_tools)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.LiveTv,
                                        contentDescription = null,
                                        tint = accentNetwork,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.settings_live_streams_tools_desc, liveStreams.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        liveVerifySummary?.let { summaryText ->
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = summaryText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = accentNetwork
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = {
                                            if (verifyingLive) return@OutlinedButton
                                            verifyingLive = true
                                            scope.launch {
                                                try {
                                                    onRefreshLiveStreams()
                                                    hlsProbe.clearCache()
                                                    val results = hlsProbe.probeAll(liveStreams, headOnly = mobileDataSaving)
                                                    onLiveProbeResultsUpdated(results)
                                                    val liveCount = results.values.count { it == LiveProbeResult.LIVE }
                                                    val deadCount = results.values.count {
                                                        it == LiveProbeResult.ENDED || it == LiveProbeResult.OFFLINE
                                                    }
                                                    liveVerifySummary = if (deadCount == 0) {
                                                        context.getString(R.string.settings_live_streams_all_ok, liveCount)
                                                    } else {
                                                        context.getString(R.string.settings_live_streams_mixed, liveCount, deadCount)
                                                    }
                                                } finally {
                                                    verifyingLive = false
                                                }
                                            }
                                        },
                                        enabled = !verifyingLive
                                    ) {
                                        if (verifyingLive) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Text(stringResource(R.string.settings_live_streams_verify_btn))
                                        }
                                    }
                                }
                            }

                            // Blossom Media Servers
                            SettingsLinkCard(
                                icon = Icons.Outlined.Cloud,
                                title = stringResource(R.string.drawer_media_servers),
                                subtitle = stringResource(R.string.settings_media_servers_desc),
                                onClick = onMediaServers
                            )

                            // Wallet (NWC) & Instant Zaps
                            SettingsSectionCard(title = stringResource(R.string.settings_zaps_section)) {
                                SettingsLinkRow(
                                    iconRes = R.drawable.ic_wallet_outlined,
                                    title = stringResource(R.string.settings_wallet_nwc),
                                    subtitle = stringResource(R.string.settings_wallet_nwc_desc),
                                    onClick = onWallet
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 12.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                                var quickZapEnabled by remember { mutableStateOf(interfacePrefs.isQuickZapEnabled()) }
                                var quickZapSats by remember { mutableStateOf(interfacePrefs.getQuickZapAmountSats().toString()) }
                                var quickZapMessage by remember { mutableStateOf(interfacePrefs.getQuickZapMessage()) }
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_instant_zaps),
                                    subtitle = stringResource(R.string.settings_instant_zaps_desc),
                                    checked = quickZapEnabled,
                                    onCheckedChange = {
                                        quickZapEnabled = it
                                        interfacePrefs.setQuickZapEnabled(it)
                                    }
                                )
                                if (quickZapEnabled) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(
                                        value = quickZapSats,
                                        onValueChange = { raw ->
                                            val digits = raw.filter { it.isDigit() }.trimStart('0').ifEmpty { "" }
                                            quickZapSats = digits
                                            val parsed = digits.toLongOrNull()?.coerceIn(1L, InterfacePreferences.QUICK_ZAP_MAX_SATS)
                                            if (parsed != null) interfacePrefs.setQuickZapAmountSats(parsed)
                                        },
                                        label = { Text(stringResource(R.string.settings_instant_zaps_amount)) },
                                        supportingText = {
                                            Text(stringResource(R.string.settings_instant_zaps_max, InterfacePreferences.QUICK_ZAP_MAX_SATS))
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = quickZapMessage,
                                        onValueChange = {
                                            quickZapMessage = it
                                            interfacePrefs.setQuickZapMessage(it)
                                        },
                                        label = { Text(stringResource(R.string.settings_instant_zaps_message)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            // Proof of Work
                            SettingsLinkCard(
                                icon = Icons.Outlined.Shield,
                                title = stringResource(R.string.drawer_proof_of_work),
                                subtitle = stringResource(R.string.settings_pow_desc),
                                onClick = onPowSettings
                            )
                        }
                    }
                }

                // ── GROUP 3: Trust, Safety & Data ───────────────────────────
                if (activeTab == SettingsGroupTab.ALL || activeTab == SettingsGroupTab.SAFETY) {
                    SettingsGroupBanner(
                        title = stringResource(R.string.settings_group_safety),
                        accent = accentSafety,
                        isOpen = openSafety,
                        onToggle = { openSafety = !openSafety }
                    )
                    AnimatedVisibility(visible = openSafety) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SettingsLinkCard(
                                icon = Icons.Outlined.Block,
                                title = stringResource(R.string.drawer_safety),
                                subtitle = stringResource(R.string.settings_safety_desc),
                                onClick = onSafety
                            )
                            SettingsLinkCard(
                                icon = Icons.Outlined.Key,
                                title = stringResource(R.string.drawer_keys),
                                subtitle = stringResource(R.string.settings_keys_desc),
                                onClick = onKeys
                            )
                        }
                    }
                }

                // ── GROUP 4: App & Info ─────────────────────────────────────
                if (activeTab == SettingsGroupTab.ALL || activeTab == SettingsGroupTab.INFO) {
                    SettingsGroupBanner(
                        title = stringResource(R.string.settings_group_info),
                        accent = accentInfo,
                        isOpen = openInfo,
                        onToggle = { openInfo = !openInfo }
                    )
                    AnimatedVisibility(visible = openInfo) {
                        val versionName = remember {
                            try {
                                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
                            } catch (_: Exception) { "?" }
                        }
                        var tapCount by remember { mutableIntStateOf(0) }
                        var diagnosticRevealed by remember { mutableStateOf(DiagnosticLogger.isEnabled) }
                        var diagnosticEnabled by remember { mutableStateOf(DiagnosticLogger.isEnabled) }

                        SettingsSectionCard(title = stringResource(R.string.settings_about)) {
                            Text(
                                text = stringResource(R.string.settings_about_version, versionName),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        tapCount++
                                        if (tapCount >= 5) diagnosticRevealed = true
                                    }
                                    .padding(vertical = 6.dp)
                            )

                            if (diagnosticRevealed) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                                Text(
                                    text = stringResource(R.string.diagnostics_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(8.dp))
                                SettingsSwitchRow(
                                    title = stringResource(R.string.diagnostic_mode),
                                    subtitle = stringResource(R.string.diagnostic_mode_description),
                                    checked = diagnosticEnabled,
                                    onCheckedChange = {
                                        diagnosticEnabled = it
                                        DiagnosticLogger.setEnabled(context, it)
                                    }
                                )
                                if (diagnosticEnabled) {
                                    Spacer(Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.share_logs),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clickable {
                                                    val logFile = DiagnosticLogger.getLogFile(context)
                                                    if (logFile.exists()) {
                                                        val uri = FileProvider.getUriForFile(
                                                            context,
                                                            "${context.packageName}.fileprovider",
                                                            logFile
                                                        )
                                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "text/plain"
                                                            putExtra(Intent.EXTRA_STREAM, uri)
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_diagnostic_logs)))
                                                    }
                                                }
                                                .padding(vertical = 6.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.clear_logs),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier
                                                .clickable { DiagnosticLogger.clear(context) }
                                                .padding(vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingsUnderlineTab(
    label: String,
    dotColor: Color?,
    underlineColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (selected) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(2.dp)
                .background(if (selected) underlineColor else Color.Transparent)
        )
    }
}

@Composable
private fun SettingsGroupBanner(
    title: String,
    accent: Color,
    isOpen: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title.uppercase(),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = accent
                )
            }
            Icon(
                imageVector = if (isOpen) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsLinkCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsLinkRow(
    icon: ImageVector? = null,
    iconRes: Int? = null,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            imageVector = Icons.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = wispSwitchColors()
            )
        }
    }
}

private fun notifFilterIcon(filter: NotificationFilter): ImageVector = when (filter) {
    NotificationFilter.REPLIES -> Icons.Outlined.ChatBubbleOutline
    NotificationFilter.REACTIONS -> Icons.Outlined.FavoriteBorder
    NotificationFilter.ZAPS -> Icons.Outlined.FavoriteBorder
    NotificationFilter.REPOSTS -> Icons.Outlined.Repeat
    NotificationFilter.MENTIONS -> Icons.Outlined.AlternateEmail
    NotificationFilter.VOTES -> Icons.Outlined.BarChart
    NotificationFilter.DMS -> Icons.Outlined.MailOutline
}
