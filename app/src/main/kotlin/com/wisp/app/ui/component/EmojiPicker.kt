package com.wisp.app.ui.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil3.compose.AsyncImage
import com.wisp.app.repo.BuiltinEmotes

/**
 * Bridge for passing the pending reaction callback from EmojiReactionPopup
 * to EmojiLibrarySheet. When the user opens the emoji library via "+" in the
 * reaction popup, this holds the react callback so the library can both add
 * the emoji AND send the reaction in one action.
 */
internal var pendingEmojiReactCallback: ((String) -> Unit)? = null

/** Bridge for removing emojis from the quick reaction list. Set by the hosting screen. */
internal var emojiRemoveCallback: ((String) -> Unit)? = null

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun EmojiReactionPopup(
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    selectedEmojis: Set<String> = emptySet(),
    resolvedEmojis: Map<String, String> = emptyMap(),
    unicodeEmojis: List<String> = emptyList(),
    onOpenEmojiLibrary: (() -> Unit)? = null,
    onRemoveEmoji: ((String) -> Unit)? = null
) {
    val effectiveEmojis = unicodeEmojis.ifEmpty { BuiltinEmotes.DEFAULT_UNICODE_EMOJIS }
    val quickCustom = BuiltinEmotes.QUICK_POPUP_EMOTES
    val quickCustomCodes = quickCustom.mapTo(HashSet()) { ":${it.shortcode}:" }
    val haptic = LocalHapticFeedback.current

    Popup(
        alignment = Alignment.BottomStart,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shadowElevation = 8.dp,
            tonalElevation = 4.dp,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                // Top quick strip: 7 animated Pepes + highlighted Fire Wisp emotes (1-tap access)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(quickCustom, key = { it.shortcode }) { emote ->
                        val token = ":${emote.shortcode}:"
                        val isSelected = token in selectedEmojis
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (isSelected) Modifier.background(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    ) else Modifier
                                )
                                .clickable {
                                    onSelect(token)
                                    onDismiss()
                                }
                        ) {
                            AsyncImage(
                                model = resolvedEmojis[emote.shortcode] ?: emote.url,
                                contentDescription = emote.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                )
                FlowRow(
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.Start,
                    verticalArrangement = Arrangement.Center
                ) {
                    effectiveEmojis.forEach { emoji ->
                        if (emoji in quickCustomCodes) return@forEach
                        val isCustom = emoji.length > 2 && emoji.startsWith(':') && emoji.endsWith(':')
                        val shortcode = if (isCustom) emoji.substring(1, emoji.length - 1) else null
                        val customUrl = shortcode?.let { resolvedEmojis[it] }
                        if (isCustom && customUrl == null) return@forEach
                        val isSelected = emoji in selectedEmojis
                        Box(
                            modifier = Modifier
                                .combinedClickable(
                                    onClick = {
                                        onSelect(emoji)
                                        onDismiss()
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onRemoveEmoji?.invoke(emoji)
                                    }
                                )
                                .padding(7.dp)
                                .then(
                                    if (isSelected) Modifier.background(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                        RoundedCornerShape(12.dp)
                                    ) else Modifier
                                )
                        ) {
                            if (customUrl != null) {
                                AsyncImage(
                                    model = customUrl,
                                    contentDescription = shortcode,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(26.dp)
                                )
                            } else {
                                Text(emoji, fontSize = 23.sp)
                            }
                        }
                    }
                    TextButton(onClick = {
                        pendingEmojiReactCallback = onSelect
                        onDismiss()
                        onOpenEmojiLibrary?.invoke()
                    }) {
                        Text("+", fontSize = 22.sp)
                    }
                }
            }
        }
    }
}
