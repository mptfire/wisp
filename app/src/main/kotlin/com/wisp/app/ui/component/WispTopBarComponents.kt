package com.wisp.app.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisp.app.R
import com.wisp.app.ui.theme.isLight
import com.wisp.app.viewmodel.FeedType

/** Active user's profile avatar URL for the top-left drawer button across all tabs. */
val LocalCurrentUserAvatarUrl = compositionLocalOf<String?> { null }

/**
 * User avatar button in the top-left corner that opens the navigation drawer.
 * Renders the user's profile picture cleanly without any outer ring or mascot frame.
 */
@Composable
fun TopBarLogoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val avatarUrl = LocalCurrentUserAvatarUrl.current
    val openMenuDesc = stringResource(R.string.cd_open_menu)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = openMenuDesc
            }
            .clickable(onClick = onClick)
    ) {
        ProfilePicture(
            url = avatarUrl,
            size = 36
        )
    }
}

/**
 * Light, responsive centered top-bar selector trigger:
 * clean solid 18sp SemiBold label + small ember chevron, no gradient,
 * no pill capsule, no underline, >= 48dp touch target, Role.DropdownList.
 */
@Composable
fun NonPillDropdownTrigger(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLightTheme = MaterialTheme.colorScheme.isLight
    val textColor = if (isLightTheme) Color(0xFF1C1917) else Color(0xFFF5F0EB)
    val chevronColor = MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .semantics { role = Role.DropdownList }
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 18.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.1).sp,
                color = textColor
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(3.dp))
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = label,
            tint = chevronColor,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Automatic Mobile Data Saving status indicator shown on top bars ONLY when
 * metered mobile data throttling is actively engaged. Replaces manual toggle buttons.
 */
@Composable
fun DataSaverStatusIndicator(
    active: Boolean,
    modifier: Modifier = Modifier
) {
    if (!active) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val isLightTheme = MaterialTheme.colorScheme.isLight
    val activeDotColor = if (isLightTheme) Color(0xFF047857) else Color(0xFF22C55E)
    IconButton(
        onClick = {
            android.widget.Toast.makeText(
                context,
                "Mobile Data Saver active on metered network (change in Settings)",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        },
        modifier = modifier.size(40.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_nav_data_on),
                contentDescription = stringResource(R.string.cd_data_saver),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(3.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(activeDotColor)
            )
        }
    }
}

/** Compat wrapper delegating to [DataSaverStatusIndicator]. */
@Composable
fun DataSaverToggleButton(
    enabled: Boolean,
    onToggle: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    DataSaverStatusIndicator(active = enabled, modifier = modifier)
}

/**
 * Top-right Search icon button shared across Home, Notifications, Chat, Live Streams, and Profile.
 * Supports an active/expanded visual state when driving an expandable in-place Search accordion.
 */
@Composable
fun SearchActionButton(
    onClick: () -> Unit,
    active: Boolean = false,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(44.dp)
    ) {
        if (active) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.cd_close_search),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_nav_search),
                contentDescription = stringResource(R.string.nav_search),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(25.dp)
            )
        }
    }
}

/**
 * Expandable in-place Search accordion bar rendered directly beneath a screen's top bar.
 * Submitting a query dispatches to the search handler (or filters in place); tapping the
 * top-right Search/Close button collapses back to the exact scroll position.
 */
@Composable
fun InlineSearchAccordionBar(
    expanded: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onClose: () -> Unit,
    placeholder: String = stringResource(R.string.search_inline_placeholder),
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier.fillMaxWidth()
    ) {
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(expanded) {
            if (expanded) {
                runCatching { focusRequester.requestFocus() }
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { next ->
                        if (!NsecPasteGuard.blockIfNsec(query, next)) {
                            onQueryChange(next)
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        val trimmed = query.trim()
                        if (trimmed.isNotEmpty()) onSubmit(trimmed)
                    }),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 6.dp)
                        .focusRequester(focusRequester)
                )
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close_search),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Surface(
                    onClick = {
                        val trimmed = query.trim()
                        if (trimmed.isNotEmpty()) onSubmit(trimmed) else onClose()
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = stringResource(R.string.nav_search),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

enum class UnifiedFeedChoice {
    HOME,
    FOLLOWS,
    EXTENDED,
    TRENDING,
    RELAY,
    LIST,
    HASHTAGS
}

@Immutable
data class WispDropdownOption<T>(
    val value: T,
    val label: String,
    val subtitle: String? = null
)

/**
 * Option M1 slim top-anchored floating popover menu.
 * Anchored directly under the centered header trigger with crisp Light/Dark contrast,
 * compact 44dp single-line rows, subtle active checkmark, and zero bottom-sheet chrome.
 */
@Composable
fun <T> WispTextDropdownMenu(
    expanded: Boolean,
    options: List<WispDropdownOption<T>>,
    selectedValue: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    @Suppress("UNUSED_PARAMETER") sheetTitle: String? = null
) {
    val isLightTheme = MaterialTheme.colorScheme.isLight
    val containerColor = if (isLightTheme) Color.White else Color(0xFF1C1917)
    val borderColor = if (isLightTheme) Color(0xFFE7E5E4) else Color(0xFF2E2A27)
    val selectedBg = MaterialTheme.colorScheme.primary.copy(alpha = if (isLightTheme) 0.10f else 0.16f)
    val selectedAccent = MaterialTheme.colorScheme.primary
    val normalText = if (isLightTheme) Color(0xFF1C1917) else Color(0xFFF5F0EB)
    val subtitleColor = if (isLightTheme) Color(0xFF57534E) else Color(0xFFA8A29E)

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(0.dp, 4.dp),
        shape = RoundedCornerShape(14.dp),
        containerColor = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.widthIn(min = 192.dp, max = 240.dp)
    ) {
        options.forEach { option ->
            val isSelected = option.value == selectedValue
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) selectedBg else Color.Transparent)
                    .clickable {
                        onDismiss()
                        onSelect(option.value)
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = option.label,
                        fontSize = 15.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) selectedAccent else normalText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!option.subtitle.isNullOrBlank()) {
                        Text(
                            text = option.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (isSelected) {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = selectedAccent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Shared top-anchored selector listing every feed destination on the Home top bar.
 */
@Composable
fun UnifiedFeedDropdownMenu(
    expanded: Boolean,
    activeFeedType: FeedType?,
    onDismiss: () -> Unit,
    onSelect: (UnifiedFeedChoice) -> Unit
) {
    val selectedChoice = when (activeFeedType) {
        FeedType.FOR_YOU -> UnifiedFeedChoice.HOME
        FeedType.FOLLOWS -> UnifiedFeedChoice.FOLLOWS
        FeedType.EXTENDED_FOLLOWS -> UnifiedFeedChoice.EXTENDED
        FeedType.TRENDING -> UnifiedFeedChoice.TRENDING
        FeedType.RELAY -> UnifiedFeedChoice.RELAY
        FeedType.LIST -> UnifiedFeedChoice.LIST
        null -> null
    }
    WispTextDropdownMenu(
        expanded = expanded,
        options = listOf(
            WispDropdownOption(UnifiedFeedChoice.HOME, stringResource(R.string.nav_home)),
            WispDropdownOption(UnifiedFeedChoice.FOLLOWS, stringResource(R.string.tab_follows)),
            WispDropdownOption(UnifiedFeedChoice.EXTENDED, stringResource(R.string.tab_extended)),
            WispDropdownOption(UnifiedFeedChoice.TRENDING, stringResource(R.string.tab_trending)),
            WispDropdownOption(UnifiedFeedChoice.RELAY, stringResource(R.string.tab_relay)),
            WispDropdownOption(UnifiedFeedChoice.LIST, stringResource(R.string.tab_list)),
            WispDropdownOption(UnifiedFeedChoice.HASHTAGS, stringResource(R.string.tab_hashtags))
        ),
        selectedValue = selectedChoice,
        onDismiss = onDismiss,
        onSelect = onSelect
    )
}
