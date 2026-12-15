package com.wisp.app.ui.component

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisp.app.R
import com.wisp.app.viewmodel.FeedType

/**
 * Circular Fire Wisp mascot button in the top-left corner that opens the navigation drawer.
 */
@Composable
fun TopBarLogoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(0xFF120D0A),
        border = BorderStroke(
            1.5.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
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

private val EmberWordmarkBrush = Brush.verticalGradient(
    listOf(
        Color(0xFFFFDE7D),
        Color(0xFFFF9126),
        Color(0xFFE05A00)
    )
)

private val EmberChevronColor = Color(0xFFFF7A1A)

/**
 * Centered borderless dropdown trigger with Fire Wisp ember-gold display typography
 * and downward ember chevron (no underline, no pill capsule, no leading icons).
 */
@Composable
fun NonPillDropdownTrigger(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fontSize = if (label.length > 12) 21.sp else 24.sp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = fontSize,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.4).sp,
                brush = EmberWordmarkBrush,
                shadow = Shadow(
                    color = Color(0x80000000),
                    offset = Offset(0f, 2f),
                    blurRadius = 4f
                )
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = label,
            tint = EmberChevronColor,
            modifier = Modifier.size(24.dp)
        )
    }
}

/**
 * Compact Mobile Data Saving icon + active status dot used on the Home top bar.
 */
@Composable
fun DataSaverToggleButton(
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onToggle,
        modifier = modifier.size(42.dp)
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
                        if (enabled) Color(0xFF22C55E)
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
            )
        }
    }
}

/**
 * Top-right Search icon button shared across Home, Notifications, Chat, and Profile.
 */
@Composable
fun SearchActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(42.dp)
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_nav_search),
            contentDescription = stringResource(R.string.nav_search),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(25.dp)
        )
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
    val label: String
)

/**
 * Pure text-only floating dropdown menu in Fire Wisp obsidian + subtle ember frame,
 * highlighting the active item with an ember left bar and faint wash.
 */
@Composable
fun <T> WispTextDropdownMenu(
    expanded: Boolean,
    options: List<WispDropdownOption<T>>,
    selectedValue: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        containerColor = Color(0xFF17120F),
        border = BorderStroke(1.dp, Color(0x55FF7A1A)),
        tonalElevation = 0.dp,
        shadowElevation = 12.dp
    ) {
        options.forEach { option ->
            val isSelected = option.value == selectedValue
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(min = 190.dp)
                    .height(IntrinsicSize.Min)
                    .background(if (isSelected) Color(0x28FF7A1A) else Color.Transparent)
                    .clickable {
                        onDismiss()
                        onSelect(option.value)
                    }
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(if (isSelected) Color(0xFFFF7A1A) else Color.Transparent)
                )
                Text(
                    text = option.label,
                    fontSize = if (isSelected) 17.sp else 16.5.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) Color(0xFFFFD066) else Color(0xFFF3ECE6),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                )
            }
        }
    }
}

/**
 * Shared dropdown listing every feed destination on the Home top bar.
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
