package com.wisp.app.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil3.compose.AsyncImage

val SAFE_ASCII_EMOTICONS: Map<String, String> = mapOf(
    ":)" to "\uD83D\uDE42",
    ":-)" to "\uD83D\uDE42",
    ":(" to "\uD83D\uDE41",
    ":-(" to "\uD83D\uDE41",
    ":D" to "\uD83D\uDE04",
    ":-D" to "\uD83D\uDE04",
    ";)" to "\uD83D\uDE09",
    ";-)" to "\uD83D\uDE09",
    ":P" to "\uD83D\uDE1B",
    ":-P" to "\uD83D\uDE1B",
    ":p" to "\uD83D\uDE1B",
    ":-p" to "\uD83D\uDE1B",
    ":O" to "\uD83D\uDE2E",
    ":-O" to "\uD83D\uDE2E",
    ":o" to "\uD83D\uDE2E",
    ":-o" to "\uD83D\uDE2E",
    ":/" to "\uD83D\uDE15",
    ":-/" to "\uD83D\uDE15",
    ":'(" to "\uD83D\uDE22",
    ":'-(" to "\uD83D\uDE22",
    "B-)" to "\uD83D\uDE0E",
    "8-)" to "\uD83D\uDE0E",
    "XD" to "\uD83D\uDE06",
    "xD" to "\uD83D\uDE06",
    "<3" to "\u2764\uFE0F",
    "</3" to "\uD83D\uDC94",
    "\\o/" to "\uD83D\uDE4C"
)

val STANDARD_LIVE_CHAT_EMOTES: List<String> = listOf(
    "\uD83D\uDD25", "\u26A1", "\uD83E\uDDE1", "\uD83D\uDC9C", "\uD83E\uDD84",
    "\uD83D\uDE80", "\uD83D\uDC8E", "\uD83E\uDE99", "\uD83D\uDD11", "\uD83D\uDD12",
    "\uD83D\uDEE1\uFE0F", "\uD83D\uDC51", "\uD83D\uDCC8", "\uD83D\uDCE1", "\u26CF\uFE0F",
    "\uD83D\uDCAF", "\uD83E\uDD19", "\u2615", "\uD83C\uDF05", "\uD83C\uDF19",
    "\uD83D\uDE04", "\uD83D\uDE01", "\uD83D\uDE00", "\uD83D\uDE42", "\uD83D\uDE09",
    "\uD83D\uDE0A", "\uD83D\uDE0D", "\uD83E\uDD29", "\uD83D\uDE18", "\uD83D\uDE1B",
    "\uD83D\uDE1C", "\uD83E\uDD14", "\uD83D\uDE0E", "\uD83E\uDD13", "\uD83E\uDDD0",
    "\uD83D\uDE15", "\uD83D\uDE41", "\uD83D\uDE2E", "\uD83D\uDE22", "\uD83D\uDE2D",
    "\uD83D\uDE31", "\uD83D\uDE21", "\uD83D\uDC4D", "\uD83D\uDC4E", "\uD83D\uDE4C",
    "\uD83D\uDC4F", "\uD83D\uDE4F", "\u2764\uFE0F", "\uD83D\uDC94"
)

private fun isProtectedToken(token: String): Boolean {
    val lower = token.lowercase()
    return lower.contains('`') ||
        lower.startsWith("http://") ||
        lower.startsWith("https://") ||
        lower.startsWith("ws://") ||
        lower.startsWith("wss://") ||
        lower.startsWith("nostr:")
}

fun convertAsciiEmoticonOnSpace(tfv: TextFieldValue): TextFieldValue {
    val text = tfv.text
    val cursor = tfv.selection.start
    if (cursor < 2 || !tfv.selection.collapsed || cursor > text.length) return tfv
    if (text[cursor - 1] != ' ') return tfv

    val tokenEnd = cursor - 1
    var tokenStart = tokenEnd
    while (tokenStart > 0 && !text[tokenStart - 1].isWhitespace()) {
        tokenStart--
    }
    if (tokenStart >= tokenEnd) return tfv

    val token = text.substring(tokenStart, tokenEnd)
    if (isProtectedToken(token)) return tfv

    val replacement = SAFE_ASCII_EMOTICONS[token] ?: return tfv
    val updated = text.substring(0, tokenStart) + replacement + text.substring(tokenEnd)
    val nextCursor = (cursor + replacement.length - token.length).coerceIn(0, updated.length)
    return TextFieldValue(updated, TextRange(nextCursor))
}

fun convertTrailingAsciiEmoticons(text: String): String {
    if (text.isEmpty()) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        if (text[i].isWhitespace()) {
            out.append(text[i])
            i++
        } else {
            val start = i
            while (i < text.length && !text[i].isWhitespace()) i++
            val token = text.substring(start, i)
            val replacement = if (!isProtectedToken(token)) SAFE_ASCII_EMOTICONS[token] else null
            out.append(replacement ?: token)
        }
    }
    return out.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StandardLiveChatEmotePopup(
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    resolvedEmojis: Map<String, String> = emptyMap()
) {
    Popup(
        alignment = Alignment.BottomStart,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shadowElevation = 8.dp,
            tonalElevation = 4.dp
        ) {
            FlowRow(
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Start,
                verticalArrangement = Arrangement.Center
            ) {
                // Always surface the 7 animated Pepes first, then Fire Wisp + user NIP-30 custom emotes
                val orderedCustom = LinkedHashMap<String, String>()
                com.wisp.app.repo.BuiltinEmotes.ANIMATED_PEPE_EMOTES.forEach { emote ->
                    orderedCustom[emote.shortcode] = resolvedEmojis[emote.shortcode] ?: emote.url
                }
                com.wisp.app.repo.BuiltinEmotes.FIREWISP_EMOTES.forEach { emote ->
                    orderedCustom.putIfAbsent(emote.shortcode, resolvedEmojis[emote.shortcode] ?: emote.url)
                }
                resolvedEmojis.entries.forEach { (shortcode, url) ->
                    orderedCustom.putIfAbsent(shortcode, url)
                }
                orderedCustom.entries.forEach { (shortcode, url) ->
                    if (url.startsWith("https://", ignoreCase = true)) {
                        Box(
                            modifier = Modifier
                                .clickable {
                                    onSelect(":$shortcode:")
                                    onDismiss()
                                }
                                .padding(7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = url,
                                contentDescription = ":$shortcode:",
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
                STANDARD_LIVE_CHAT_EMOTES.forEach { emoji ->
                    Box(
                        modifier = Modifier
                            .clickable {
                                onSelect(emoji)
                                onDismiss()
                            }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = emoji, fontSize = 22.sp)
                    }
                }
            }
        }
    }
}

/**
 * Non-blocking inline emote tray that renders below a composer toolbar/input bar
 * instead of floating over the text field and obscuring what the user is typing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineEmotePickerTray(
    onSelect: (String) -> Unit,
    resolvedEmojis: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp,
        modifier = modifier
    ) {
        FlowRow(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .heightIn(max = 180.dp)
                .verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.Start,
            verticalArrangement = Arrangement.Center
        ) {
            val orderedCustom = LinkedHashMap<String, String>()
            com.wisp.app.repo.BuiltinEmotes.ANIMATED_PEPE_EMOTES.forEach { emote ->
                orderedCustom[emote.shortcode] = resolvedEmojis[emote.shortcode] ?: emote.url
            }
            com.wisp.app.repo.BuiltinEmotes.FIREWISP_EMOTES.forEach { emote ->
                orderedCustom.putIfAbsent(emote.shortcode, resolvedEmojis[emote.shortcode] ?: emote.url)
            }
            resolvedEmojis.entries.forEach { (shortcode, url) ->
                orderedCustom.putIfAbsent(shortcode, url)
            }
            orderedCustom.entries.forEach { (shortcode, url) ->
                if (url.startsWith("https://", ignoreCase = true)) {
                    Box(
                        modifier = Modifier
                            .clickable { onSelect(":$shortcode:") }
                            .padding(6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = url,
                            contentDescription = ":$shortcode:",
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
            STANDARD_LIVE_CHAT_EMOTES.forEach { emoji ->
                Box(
                    modifier = Modifier
                        .clickable { onSelect(emoji) }
                        .padding(7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = emoji, fontSize = 21.sp)
                }
            }
        }
    }
}
