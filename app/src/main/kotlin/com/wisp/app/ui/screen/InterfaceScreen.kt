package com.wisp.app.ui.screen

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.wisp.app.R
import com.wisp.app.repo.DiagnosticLogger
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.LocaleRepository
import com.wisp.app.ui.theme.wispSwitchColors
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import com.wisp.app.repo.TranslationRepository
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InterfaceScreen(
    application: Application,
    interfacePrefs: InterfacePreferences,
    translationRepo: TranslationRepository? = null,
    connectedRelayCount: Int = 0,
    onRelays: () -> Unit = {},
    onBack: () -> Unit,
    onChanged: () -> Unit
) {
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
    var notifFeedStyle by remember { mutableStateOf(interfacePrefs.getNotificationFeedStyle()) }
    var translationEnabled by remember { mutableStateOf(interfacePrefs.isTranslationEnabled()) }
    var autoTranslate by remember { mutableStateOf(interfacePrefs.isAutoTranslate()) }
    var targetLanguage by remember { mutableStateOf(interfacePrefs.getTranslationTargetLanguage()) }
    var showTargetLangDialog by remember { mutableStateOf(false) }
    var showModelPickerDialog by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(null) }
    var selectedLanguage by remember { mutableStateOf(interfacePrefs.getLanguage()) }
    var languagesExpanded by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_interface)) },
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
                .padding(16.dp)
        ) {
            // Network & Relays shortcut (moved out of Home top bar)
            Surface(
                onClick = onRelays,
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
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
                            text = "Nostr Relays",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (connectedRelayCount > 0) "$connectedRelayCount relays currently connected"
                            else "Manage read/write/outbox relays",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (connectedRelayCount > 0) Color(0xFF4CAF50).copy(alpha = 0.18f)
                        else MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = if (connectedRelayCount > 0) "$connectedRelayCount online" else "Offline",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (connectedRelayCount > 0) Color(0xFF4CAF50)
                            else MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Appearance section (Theme Mode, Accent Color, 3-step Text Size & ASCII Emoticons)
            Text(
                text = "Appearance",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))

            Text(
                text = "Theme",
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
                        shape = RoundedCornerShape(12.dp),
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
                text = "Accent Color",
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
                        shape = RoundedCornerShape(14.dp),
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

            // Text Size section (3-step: Compact / Default / Large)
            Text(
                text = stringResource(R.string.settings_text_size),
                style = MaterialTheme.typography.titleMedium,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-convert ASCII emoticons", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Turns :) :D <3 into emojis on space in notes and live chat (links & code skipped)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = asciiEmoticonsEnabled,
                    onCheckedChange = {
                        asciiEmoticonsEnabled = it
                        interfacePrefs.setAsciiEmoticonsEnabled(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }

            Spacer(Modifier.height(24.dp))

            // Language section
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { languagesExpanded = !languagesExpanded }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.settings_language),
                        style = MaterialTheme.typography.titleMedium,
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
                Spacer(Modifier.height(8.dp))
                LocaleRepository.supportedLanguages.forEach { language ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedLanguage = language.code
                                interfacePrefs.setLanguage(language.code)
                                LocaleRepository.applyLanguage(application, language.code)
                                languagesExpanded = false
                                (application as? android.app.Activity)?.let { activity ->
                                    activity.finish()
                                    activity.startActivity(activity.intent)
                                }
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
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

            Spacer(Modifier.height(24.dp))

            // New Notes Button section
            Text(
                text = stringResource(R.string.settings_new_notes_button),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_hide_new_notes_button), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_hide_new_notes_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = newNotesHidden,
                    onCheckedChange = {
                        newNotesHidden = it
                        interfacePrefs.setNewNotesButtonHidden(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }

            Spacer(Modifier.height(24.dp))

            // Media section
            Text(
                text = stringResource(R.string.settings_media),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_auto_load_media), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_auto_load_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoLoadMedia,
                    onCheckedChange = {
                        autoLoadMedia = it
                        interfacePrefs.setAutoLoadMedia(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-fetch feed link previews", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Fetches titles and thumbnails for links in public posts (YouTube, Spotify, and web links)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = linkPreviewsEnabled,
                    onCheckedChange = {
                        linkPreviewsEnabled = it
                        interfacePrefs.setLinkPreviewsEnabled(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-fetch DM link previews", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Allows automatic link previews inside private messages (off by default to prevent IP/DNS leaks)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = dmLinkPreviewsEnabled,
                    onCheckedChange = {
                        dmLinkPreviewsEnabled = it
                        interfacePrefs.setDmLinkPreviewsEnabled(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_video_autoplay), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_video_autoplay_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = videoAutoPlay,
                    onCheckedChange = {
                        videoAutoPlay = it
                        interfacePrefs.setVideoAutoPlay(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_video_loop), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_video_loop_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = videoLoop,
                    onCheckedChange = {
                        videoLoop = it
                        interfacePrefs.setVideoLoop(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Mobile Data Saving Mode", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Prefer <= 480p (~1.5 Mbps) when available; manual quality selection overrides",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = mobileDataSaving,
                    onCheckedChange = {
                        interfacePrefs.setMobileDataSaving(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_hide_live_streams), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_hide_live_streams_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = liveStreamsHidden,
                    onCheckedChange = {
                        liveStreamsHidden = it
                        interfacePrefs.setLiveStreamsHidden(it)
                        onChanged()
                    },
                    colors = wispSwitchColors()
                )
            }

            Spacer(Modifier.height(24.dp))

            // Notifications section
            Text(
                text = stringResource(R.string.settings_notifications),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_notif_list_style), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.settings_notif_list_style_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                val notifStyleOptions = listOf(
                    InterfacePreferences.NotificationFeedStyle.EXPANDED to R.string.settings_notif_list_style_expanded,
                    InterfacePreferences.NotificationFeedStyle.COMPACT to R.string.settings_notif_list_style_compact
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    notifStyleOptions.forEachIndexed { index, (style, labelRes) ->
                        SegmentedButton(
                            selected = notifFeedStyle == style,
                            onClick = {
                                notifFeedStyle = style
                                interfacePrefs.setNotificationFeedStyle(style)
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
            }

            Spacer(Modifier.height(24.dp))

            // Translation section
            if (TranslationRepository.IS_AVAILABLE) {
                Text(
                    text = stringResource(R.string.settings_translation),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))

                Card(
                    shape = RoundedCornerShape(12.dp),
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_auto_translate), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                stringResource(R.string.settings_auto_translate_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoTranslate,
                            onCheckedChange = {
                                autoTranslate = it
                                interfacePrefs.setAutoTranslate(it)
                                onChanged()
                            },
                            colors = wispSwitchColors()
                        )
                    }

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
                            shape = RoundedCornerShape(8.dp),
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
                            shape = RoundedCornerShape(12.dp),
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
                                        shape = RoundedCornerShape(8.dp),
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

                Spacer(Modifier.height(24.dp))
            }

            // Client Tag section
            Text(
                text = stringResource(R.string.settings_client_tag),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_tag_notes), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_tag_notes_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = clientTagEnabled,
                    onCheckedChange = {
                        clientTagEnabled = it
                        interfacePrefs.setClientTagEnabled(it)
                    },
                    colors = wispSwitchColors()
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Bitcoin Block Timestamp", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Stamp posts, replies, quotes, reposts, reactions, and live chat with the current Bitcoin block height",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = blockHeightTagEnabled,
                    onCheckedChange = {
                        blockHeightTagEnabled = it
                        interfacePrefs.setBlockHeightTagEnabled(it)
                        com.wisp.app.repo.BlockClockRepository.setEnabled(it)
                    },
                    colors = wispSwitchColors()
                )
            }

            Spacer(Modifier.height(24.dp))

            // Posting section
            Text(
                text = stringResource(R.string.settings_posting),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            var undoTimerEnabled by remember { mutableStateOf(interfacePrefs.isPostUndoTimerEnabled()) }
            var undoTimerSeconds by remember { mutableIntStateOf(interfacePrefs.getPostUndoTimerSeconds()) }
            var undoTimerForReplies by remember { mutableStateOf(interfacePrefs.isPostUndoTimerForReplies()) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_undo_countdown), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_undo_countdown_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = undoTimerEnabled,
                    onCheckedChange = {
                        undoTimerEnabled = it
                        interfacePrefs.setPostUndoTimerEnabled(it)
                    }
                )
            }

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
                            Text("${secs}s")
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_undo_include_replies), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            stringResource(R.string.settings_undo_include_replies_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        Switch(
                            checked = undoTimerForReplies,
                            onCheckedChange = {
                                undoTimerForReplies = it
                                interfacePrefs.setPostUndoTimerForReplies(it)
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Instant zaps ─────────────────────────────────────────────────
            // Hold-to-zap on the post-card fires the configured amount
            // immediately when enabled; tap still opens the composer.
            var quickZapEnabled by remember { mutableStateOf(interfacePrefs.isQuickZapEnabled()) }
            var quickZapSats by remember { mutableStateOf(interfacePrefs.getQuickZapAmountSats().toString()) }
            var quickZapMessage by remember { mutableStateOf(interfacePrefs.getQuickZapMessage()) }

            Text(
                "Zaps",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Instant zaps",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Hold a post's zap bolt to send the configured amount instantly. Tap still opens the composer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    Switch(
                        checked = quickZapEnabled,
                        onCheckedChange = {
                            quickZapEnabled = it
                            interfacePrefs.setQuickZapEnabled(it)
                        },
                        colors = wispSwitchColors()
                    )
                }
            }

            if (quickZapEnabled) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = quickZapSats,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.trimStart('0').ifEmpty { "" }
                        quickZapSats = digits
                        // Hard cap at QUICK_ZAP_MAX_SATS so instant zaps
                        // never bypass the soft-confirmation dialog.
                        val parsed = digits.toLongOrNull()?.coerceIn(1L, InterfacePreferences.QUICK_ZAP_MAX_SATS)
                        if (parsed != null) interfacePrefs.setQuickZapAmountSats(parsed)
                    },
                    label = { Text("Amount (sats)") },
                    supportingText = { Text("Max ${InterfacePreferences.QUICK_ZAP_MAX_SATS}") },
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
                    label = { Text("Message (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(32.dp))

            // Version — long-press 5 times to reveal diagnostic mode
            val context = LocalContext.current
            val versionName = remember {
                try {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
                } catch (_: Exception) { "?" }
            }
            var tapCount by remember { mutableIntStateOf(0) }
            var diagnosticRevealed by remember { mutableStateOf(DiagnosticLogger.isEnabled) }
            var diagnosticEnabled by remember { mutableStateOf(DiagnosticLogger.isEnabled) }

            Text(
                text = "Fire Wisp v$versionName",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        tapCount++
                        if (tapCount >= 5) diagnosticRevealed = true
                    }
                    .padding(vertical = 8.dp)
            )

            if (diagnosticRevealed) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.diagnostics_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.diagnostic_mode), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            stringResource(R.string.diagnostic_mode_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = diagnosticEnabled,
                        onCheckedChange = {
                            diagnosticEnabled = it
                            DiagnosticLogger.setEnabled(context, it)
                        },
                        colors = wispSwitchColors()
                    )
                }

                if (diagnosticEnabled) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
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
                                .padding(vertical = 8.dp)
                        )
                        Text(
                            text = stringResource(R.string.clear_logs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .clickable { DiagnosticLogger.clear(context) }
                                .padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}
