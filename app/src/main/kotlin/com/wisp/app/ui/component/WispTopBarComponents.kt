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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisp.app.R
import com.wisp.app.viewmodel.FeedType

/**
 * Circular Fire Wisp mascot button in the top-left corner that opens the navigation drawer.
 * Adapts background cleanly to white in Light Mode and warm obsidian in Dark Mode.
 */
@Composable
fun TopBarLogoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (isLightTheme) Color.White else Color(0xFF120D0A),
        border = BorderStroke(
            1.5.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = if (isLightTheme) 0.5f else 0.65f)
        ),
        modifier = modifier.size(46.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.ic_wisp_logo),
            contentDescription = stringResource(R.string.cd_open_menu),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp)
        )
    }
}

private val EmberWordmarkBrushDark = Brush.verticalGradient(
    listOf(
        Color(0xFFFFDE7D),
        Color(0xFFFF9126),
        Color(0xFFE05A00)
    )
)

// High-contrast ember gradient for Ember Light (#FAF6F0) >= 5.5:1 across all stops (audit A10).
private val EmberWordmarkBrushLight = Brush.verticalGradient(
    listOf(
        Color(0xFFB45309),
        Color(0xFF9A3412),
        Color(0xFF7C2D12)
    )
)

private val EmberChevronDark = Color(0xFFFF7A1A)
private val EmberChevronLight = Color(0xFF9A3412)

/**
 * Centered borderless dropdown trigger with Fire Wisp adaptive display typography
 * and downward ember chevron (no underline, no pill capsule, >= 48dp touch target,
 * Role.DropdownList, safe scaling at large fontScale).
 */
@Composable
fun NonPillDropdownTrigger(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val fontSize = if (label.length > 14) 19.sp else if (label.length > 10) 21.sp else 23.sp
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
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = fontSize,
                lineHeight = (fontSize.value + 4f).sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.4).sp,
                brush = if (isLightTheme) EmberWordmarkBrushLight else EmberWordmarkBrushDark,
                shadow = if (isLightTheme) {
                    null
                } else {
                    Shadow(
                        color = Color(0x80000000),
                        offset = Offset(0f, 2f),
                        blurRadius = 4f
                    )
                }
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = label,
            tint = if (isLightTheme) EmberChevronLight else EmberChevronDark,
            modifier = Modifier.size(24.dp)
        )
    }
}

/**
 * Compact Mobile Data Saving icon + active status dot used on Home and Live Streams top bars.
 */
@Composable
fun DataSaverToggleButton(
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val activeDotColor = if (isLightTheme) Color(0xFF047857) else Color(0xFF22C55E)
    IconButton(
        onClick = onToggle,
        modifier = modifier.size(44.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                painter = painterResource(
                    if (enabled) R.drawable.ic_nav_data_on else R.drawable.ic_nav_data_off
                ),
                contentDescription = stringResource(R.string.cd_data_saver),
                tint = if (enabled) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        if (enabled) activeDotColor
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
            )
        }
    }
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
                    onValueChange = onQueryChange,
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

data class WispDropdownOption<T>(
    val value: T,
    val label: String,
    val subtitle: String? = null
)

/**
 * Option D1 adaptive Light/Dark thumb-reachable ModalBottomSheet picker
 * with grabber bar, >= 52dp touch rows, active accent bar, and crisp contrast
 * in both Ember Light and Dark/OLED themes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> WispTextDropdownMenu(
    expanded: Boolean,
    options: List<WispDropdownOption<T>>,
    selectedValue: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    sheetTitle: String? = null
) {
    if (!expanded) return
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val containerColor = if (isLightTheme) Color.White else Color(0xFF17120F)
    val selectedBg = if (isLightTheme) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    } else {
        Color(0x28FF7A1A)
    }
    val selectedAccent = if (isLightTheme) MaterialTheme.colorScheme.primary else Color(0xFFFF7A1A)
    val selectedText = if (isLightTheme) Color(0xFF7C2D12) else Color(0xFFFFD066)
    val normalText = if (isLightTheme) Color(0xFF1C1917) else Color(0xFFF3ECE6)
    val subtitleColor = if (isLightTheme) Color(0xFF57534E) else Color(0xFFA8A29E)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = containerColor,
        contentColor = normalText,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = if (isLightTheme) Color(0xFFD6D3D1) else Color(0xFF44403C)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            if (!sheetTitle.isNullOrBlank()) {
                Text(
                    text = sheetTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = subtitleColor,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
            }
            options.forEach { option ->
                val isSelected = option.value == selectedValue
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .height(IntrinsicSize.Min)
                        .background(if (isSelected) selectedBg else Color.Transparent)
                        .clickable {
                            onDismiss()
                            onSelect(option.value)
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .fillMaxHeight()
                            .background(if (isSelected) selectedAccent else Color.Transparent)
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = option.label,
                            fontSize = if (isSelected) 17.sp else 16.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) selectedText else normalText,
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
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = selectedAccent,
                            modifier = Modifier
                                .padding(end = 18.dp)
                                .size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared bottom-sheet selector listing every feed destination on the Home top bar.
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
