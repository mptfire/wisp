package com.wisp.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wisp.app.R
import com.wisp.app.nostr.EmojiSet
import com.wisp.app.repo.BuiltinEmotes
import com.wisp.app.repo.CustomEmojiRepository
import kotlinx.coroutines.launch

/**
 * Unified, single-source-of-truth emoji & emote-pack picker shared across every screen
 * (Home, Profile, Thread, Notifications, Search, Articles, DMs, Group Rooms).
 * Replaces 9 duplicated EmojiLibrarySheet blocks so no screen can drift or drop packs.
 */
@Composable
fun WispEmojiPickerSheet(
    customEmojiRepo: CustomEmojiRepository,
    onDismiss: () -> Unit,
    onOpenManagePacks: (() -> Unit)? = null,
    onCustomPick: ((String) -> Unit)? = null,
    onUnicodeAdded: ((List<String>) -> Unit)? = null
) {
    val unicodeEmojis by customEmojiRepo.unicodeEmojis.collectAsState()
    val resolvedEmojis by customEmojiRepo.resolvedEmojis.collectAsState()
    val userPacks by customEmojiRepo.userPacks.collectAsState()

    EmojiLibrarySheet(
        currentEmojis = unicodeEmojis,
        customEmojiMap = resolvedEmojis,
        userPacks = userPacks,
        onAddEmojis = { emojis ->
            emojis.forEach { customEmojiRepo.addUnicodeEmoji(it) }
            if (onUnicodeAdded != null) {
                onUnicodeAdded(emojis)
            } else if (emojis.isNotEmpty()) {
                pendingEmojiReactCallback?.invoke(emojis.first())
                pendingEmojiReactCallback = null
            }
        },
        onCustomEmojiPick = { shortcode ->
            if (onCustomPick != null) {
                onCustomPick(":$shortcode:")
            } else {
                pendingEmojiReactCallback?.invoke(":$shortcode:")
                pendingEmojiReactCallback = null
            }
            onDismiss()
        },
        onOpenManagePacks = onOpenManagePacks?.let { open ->
            {
                pendingEmojiReactCallback = null
                onDismiss()
                open()
            }
        },
        onDismiss = {
            pendingEmojiReactCallback = null
            onDismiss()
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiLibrarySheet(
    currentEmojis: List<String>,
    onAddEmojis: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    /** Map of shortcode (no colons) → image URL for resolved custom emojis. */
    customEmojiMap: Map<String, String> = emptyMap(),
    /** Optional grouped user NIP-30 emoji sets (from CustomEmojiRepository.userPacks). */
    userPacks: List<EmojiSet> = emptyList(),
    /** Called with the shortcode (no colons) when the user taps a custom emoji; sheet auto-dismisses. */
    onCustomEmojiPick: ((String) -> Unit)? = null,
    /** Optional shortcut to open CustomEmojiScreen ("Manage Packs"). */
    onOpenManagePacks: (() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var selectedEmojis by remember { mutableStateOf(emptySet<String>()) }
    val utfCategories = remember { EmojiData.categories }
    val currentEmojiSet = remember(currentEmojis) { currentEmojis.toSet() }
    val gridState = rememberLazyGridState()
    var showKeyboardDialog by remember { mutableStateOf(false) }

    // Dedicated top pack sections:
    // 0: Pepe (7 live animated WebPs)
    // 1: Fire Wisp (34 live custom emotes)
    // 2 (optional): Your Packs (user NIP-30 sets + any non-builtin customEmojiMap entries)
    val builtinKeys = remember { BuiltinEmotes.ALL_BUILTIN_MAP.keys }
    val extraUserEmojis = remember(customEmojiMap, userPacks, builtinKeys) {
        val inPacks = userPacks.flatMap { it.emojis }.mapTo(HashSet()) { it.shortcode }
        customEmojiMap.entries.filter { (sc, _) -> sc !in builtinKeys && sc !in inPacks }
    }
    val hasUserPacks = userPacks.isNotEmpty() || extraUserEmojis.isNotEmpty()

    val tabSpecs = remember(utfCategories, hasUserPacks) {
        buildList {
            add(TabSpec(0, "🐸", "Pepe"))
            add(TabSpec(1, "🔥", "Fire Wisp"))
            if (hasUserPacks) add(TabSpec(2, "✨", "Your Packs"))
            val offset = if (hasUserPacks) 3 else 2
            utfCategories.forEachIndexed { idx, cat ->
                add(TabSpec(idx + offset, cat.icon, cat.name))
            }
        }
    }

    val gridItems = remember(utfCategories, customEmojiMap, userPacks, extraUserEmojis, hasUserPacks) {
        buildList {
            // Section 0: 7 verified live animated Pepe emotes
            add(GridEntry.Header(0, "Animated Pepe"))
            BuiltinEmotes.ANIMATED_PEPE_EMOTES.forEachIndexed { idx, emote ->
                add(GridEntry.CustomEmoji("pepe_$idx", emote.shortcode, customEmojiMap[emote.shortcode] ?: emote.url))
            }

            // Section 1: 34 verified live Fire Wisp emotes
            add(GridEntry.Header(1, "Fire Wisp"))
            BuiltinEmotes.FIREWISP_EMOTES.forEachIndexed { idx, emote ->
                add(GridEntry.CustomEmoji("fw_$idx", emote.shortcode, customEmojiMap[emote.shortcode] ?: emote.url))
            }

            // Section 2: User NIP-30 Packs (grouped by set title)
            if (hasUserPacks) {
                if (userPacks.isNotEmpty()) {
                    userPacks.forEachIndexed { packIdx, pack ->
                        add(GridEntry.Header(2, pack.title.ifBlank { "Custom Pack" }, keySuffix = "pack_$packIdx"))
                        pack.emojis.forEachIndexed { idx, emoji ->
                            add(GridEntry.CustomEmoji("up_${packIdx}_$idx", emoji.shortcode, emoji.url))
                        }
                    }
                }
                if (extraUserEmojis.isNotEmpty()) {
                    add(GridEntry.Header(2, "Custom", keySuffix = "extra"))
                    extraUserEmojis.forEachIndexed { idx, (sc, url) ->
                        add(GridEntry.CustomEmoji("ue_$idx", sc, url))
                    }
                }
            }

            // Standard Unicode categories
            val offset = if (hasUserPacks) 3 else 2
            utfCategories.forEachIndexed { catIndex, category ->
                val adjustedIndex = catIndex + offset
                add(GridEntry.Header(adjustedIndex, category.name))
                category.emojis.forEachIndexed { emojiIndex, emoji ->
                    add(GridEntry.Emoji(adjustedIndex, emojiIndex, emoji))
                }
            }
        }
    }

    // Map category tab index -> first grid position for tab-scroll sync
    val categoryGridPositions = remember(gridItems) {
        val map = LinkedHashMap<Int, Int>()
        gridItems.forEachIndexed { index, item ->
            if (item is GridEntry.Header && item.categoryIndex !in map) {
                map[item.categoryIndex] = index
            }
        }
        map
    }

    val currentCategoryIndex by remember {
        derivedStateOf {
            val firstVisible = gridState.firstVisibleItemIndex
            var currentCat = 0
            for ((catIdx, gridPos) in categoryGridPositions) {
                if (gridPos <= firstVisible) currentCat = catIdx
            }
            currentCat
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top pack-header strip with direct Manage Packs shortcut
            if (onOpenManagePacks != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Emotes & Packs",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(onClick = onOpenManagePacks) {
                        Text("Manage Packs", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Pack-first category tabs
            ScrollableTabRow(
                selectedTabIndex = currentCategoryIndex.coerceIn(0, (tabSpecs.size - 1).coerceAtLeast(0)),
                edgePadding = 8.dp,
                divider = {}
            ) {
                tabSpecs.forEach { spec ->
                    Tab(
                        selected = currentCategoryIndex == spec.index,
                        onClick = {
                            val gridPos = categoryGridPositions[spec.index] ?: 0
                            scope.launch { gridState.scrollToItem(gridPos) }
                        },
                        text = { Text(spec.icon, fontSize = 20.sp) }
                    )
                }
            }

            // Emoji & custom pack grid
            LazyVerticalGrid(
                columns = GridCells.Fixed(8),
                state = gridState,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(
                    items = gridItems,
                    key = { item ->
                        when (item) {
                            is GridEntry.Header -> "header_${item.categoryIndex}_${item.keySuffix}"
                            is GridEntry.Emoji -> "emoji_${item.catIndex}_${item.emojiIndex}"
                            is GridEntry.CustomEmoji -> "custom_${item.uid}"
                        }
                    },
                    span = { item ->
                        when (item) {
                            is GridEntry.Header -> GridItemSpan(8)
                            is GridEntry.Emoji -> GridItemSpan(1)
                            // Custom emotes render larger (2 grid cells wide = 4 per row) for crisp animated Pepes
                            is GridEntry.CustomEmoji -> GridItemSpan(2)
                        }
                    }
                ) { item ->
                    when (item) {
                        is GridEntry.Header -> {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                            )
                        }
                        is GridEntry.CustomEmoji -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        onCustomEmojiPick?.invoke(item.shortcode)
                                        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
                                    }
                                    .padding(vertical = 6.dp, horizontal = 4.dp)
                            ) {
                                AsyncImage(
                                    model = item.url,
                                    contentDescription = item.shortcode,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }
                        is GridEntry.Emoji -> {
                            val isAlreadyAdded = item.emoji in currentEmojiSet
                            val isSelected = item.emoji in selectedEmojis
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .then(
                                        if (isAlreadyAdded) {
                                            Modifier.background(
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                            )
                                        } else if (isSelected) {
                                            Modifier.background(
                                                MaterialTheme.colorScheme.primaryContainer
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable(enabled = !isAlreadyAdded) {
                                        selectedEmojis = if (isSelected) {
                                            selectedEmojis - item.emoji
                                        } else {
                                            selectedEmojis + item.emoji
                                        }
                                    }
                            ) {
                                Text(
                                    text = item.emoji,
                                    fontSize = 24.sp,
                                    textAlign = TextAlign.Center,
                                    color = if (isAlreadyAdded) {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                if (isAlreadyAdded) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(8.dp)
                                            .background(
                                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                                CircleShape
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (selectedEmojis.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    selectedEmojis.forEach { emoji ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .clickable { selectedEmojis = selectedEmojis - emoji }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(emoji, fontSize = 22.sp)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showKeyboardDialog = true }) {
                    Text(stringResource(R.string.emoji_add_from_keyboard))
                }
                Button(
                    onClick = {
                        onAddEmojis(selectedEmojis.toList())
                        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
                    },
                    enabled = selectedEmojis.isNotEmpty()
                ) {
                    Text(
                        if (selectedEmojis.isEmpty()) stringResource(R.string.emoji_done_format, 0)
                        else stringResource(R.string.emoji_done_format, selectedEmojis.size)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showKeyboardDialog) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showKeyboardDialog = false },
            title = { Text(stringResource(R.string.emoji_add_custom)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.emoji_add_from_keyboard_hint)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val emoji = text.trim()
                        if (emoji.isNotEmpty()) {
                            selectedEmojis = selectedEmojis + emoji
                        }
                        showKeyboardDialog = false
                    },
                    enabled = text.isNotBlank()
                ) { Text(stringResource(R.string.emoji_dialog_add)) }
            },
            dismissButton = {
                TextButton(onClick = { showKeyboardDialog = false }) { Text(stringResource(R.string.emoji_dialog_cancel)) }
            }
        )
    }
}

private data class TabSpec(val index: Int, val icon: String, val title: String)

private sealed class GridEntry {
    data class Header(val categoryIndex: Int, val name: String, val keySuffix: String = "") : GridEntry()
    data class Emoji(val catIndex: Int, val emojiIndex: Int, val emoji: String) : GridEntry()
    data class CustomEmoji(val uid: String, val shortcode: String, val url: String) : GridEntry()
}
