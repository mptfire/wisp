package com.wisp.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wisp.app.R
import com.wisp.app.nostr.FollowSet
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.LiveProbeResult
import com.wisp.app.repo.LiveStream
import com.wisp.app.ui.component.DataSaverStatusIndicator
import com.wisp.app.ui.component.InlineSearchAccordionBar
import com.wisp.app.ui.component.NonPillDropdownTrigger
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.ui.component.SearchActionButton
import com.wisp.app.ui.component.TopBarLogoButton
import com.wisp.app.ui.component.WispDropdownOption
import com.wisp.app.ui.component.WispTextDropdownMenu
import com.wisp.app.ui.component.rememberProfile
import kotlinx.coroutines.launch

enum class LiveStreamAudienceFilter {
    ALL,
    YOUR_FEED,
    FOLLOWS,
    EXTENDED,
    LIST
}

enum class LiveStreamMediaFilter(val label: String) {
    ALL("All"),
    VIDEO("Video"),
    SPACES("Spaces")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveStreamsScreen(
    streams: List<LiveStream>,
    eventRepo: EventRepository,
    mobileDataSaving: Boolean,
    probeResults: Map<String, LiveProbeResult> = emptyMap(),
    pendingScrollToTop: Boolean = false,
    onScrollToTopConsumed: () -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    onToggleDataSaver: () -> Unit = {},
    onSearchQuery: (String) -> Unit = {},
    isFollowing: (String) -> Boolean = { false },
    isInExtended: (String) -> Boolean = { false },
    ownLists: List<FollowSet> = emptyList(),
    onRefresh: () -> Unit,
    onStreamClick: (hostPubkey: String, dTag: String, relayHint: String?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var refreshing by remember { mutableStateOf(false) }
    var audienceFilter by rememberSaveable { mutableStateOf(LiveStreamAudienceFilter.ALL) }
    var selectedList by remember { mutableStateOf<FollowSet?>(null) }
    var showAudienceSheet by remember { mutableStateOf(false) }
    var showListPickerDialog by remember { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showNsfw by rememberSaveable { mutableStateOf(false) }
    var mediaFilter by rememberSaveable { mutableStateOf(LiveStreamMediaFilter.ALL) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    LaunchedEffect(ownLists) {
        val current = selectedList ?: return@LaunchedEffect
        val refreshed = ownLists.firstOrNull { it.dTag == current.dTag && it.pubkey == current.pubkey }
        if (refreshed == null) {
            selectedList = null
            if (audienceFilter == LiveStreamAudienceFilter.LIST) {
                audienceFilter = LiveStreamAudienceFilter.ALL
            }
        } else if (refreshed != current) {
            selectedList = refreshed
        }
    }

    LaunchedEffect(pendingScrollToTop) {
        if (pendingScrollToTop) {
            onScrollToTopConsumed()
            // Launch on the screen's coroutine scope so resetting pendingScrollToTop=false
            // on the next frame does not cancel animateScrollToItem mid-flight.
            scope.launch {
                if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                    onRefresh()
                } else {
                    listState.animateScrollToItem(0)
                }
            }
        }
    }

    val baseFilteredStreams = remember(streams, audienceFilter, selectedList, searchQuery) {
        val byAudience = when (audienceFilter) {
            LiveStreamAudienceFilter.ALL -> streams
            LiveStreamAudienceFilter.YOUR_FEED -> streams.filter { s ->
                val host = s.activity.streamerPubkey ?: s.activity.hostPubkey
                isFollowing(host) || isFollowing(s.activity.hostPubkey) || isInExtended(host) || s.chatters.any { isFollowing(it) }
            }
            LiveStreamAudienceFilter.FOLLOWS -> streams.filter { s ->
                val host = s.activity.streamerPubkey ?: s.activity.hostPubkey
                isFollowing(host) || isFollowing(s.activity.hostPubkey)
            }
            LiveStreamAudienceFilter.EXTENDED -> streams.filter { s ->
                val host = s.activity.streamerPubkey ?: s.activity.hostPubkey
                isFollowing(host) || isInExtended(host) || isInExtended(s.activity.hostPubkey)
            }
            LiveStreamAudienceFilter.LIST -> {
                val members = selectedList?.members.orEmpty()
                if (members.isEmpty()) emptyList()
                else streams.filter { s ->
                    val host = s.activity.streamerPubkey ?: s.activity.hostPubkey
                    host in members || s.activity.hostPubkey in members
                }
            }
        }
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) byAudience
        else byAudience.filter { s ->
            val host = s.activity.streamerPubkey ?: s.activity.hostPubkey
            val hostName = eventRepo.getProfileData(host)?.displayString?.lowercase().orEmpty()
            (s.activity.title?.lowercase()?.contains(q) == true) ||
                (s.activity.summary?.lowercase()?.contains(q) == true) ||
                hostName.contains(q)
        }
    }
    val hiddenNsfwCount = remember(baseFilteredStreams) {
        baseFilteredStreams.count { it.activity.isNsfw }
    }
    val spacesCount = remember(baseFilteredStreams, showNsfw) {
        val visible = if (showNsfw) baseFilteredStreams else baseFilteredStreams.filterNot { it.activity.isNsfw }
        visible.count { it.activity.isAudioSpace }
    }
    val filteredStreams = remember(baseFilteredStreams, showNsfw, mediaFilter, searchQuery) {
        val nsfwFiltered = if (showNsfw) baseFilteredStreams else baseFilteredStreams.filterNot { it.activity.isNsfw }
        // When actively searching, search across all stream types even if Spaces or Video tab was selected.
        if (searchQuery.isNotBlank()) nsfwFiltered
        else when (mediaFilter) {
            LiveStreamMediaFilter.ALL -> nsfwFiltered
            LiveStreamMediaFilter.VIDEO -> nsfwFiltered.filterNot { it.activity.isAudioSpace }
            LiveStreamMediaFilter.SPACES -> nsfwFiltered.filter { it.activity.isAudioSpace }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TopBarLogoButton(onClick = onOpenDrawer)
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            val activeLabel = when (audienceFilter) {
                                LiveStreamAudienceFilter.ALL -> stringResource(R.string.live_audience_all)
                                LiveStreamAudienceFilter.YOUR_FEED -> stringResource(R.string.notif_audience_your_feed)
                                LiveStreamAudienceFilter.FOLLOWS -> stringResource(R.string.tab_follows)
                                LiveStreamAudienceFilter.EXTENDED -> stringResource(R.string.tab_extended)
                                LiveStreamAudienceFilter.LIST -> selectedList?.name ?: stringResource(R.string.tab_list)
                            }
                            val options = buildList {
                                add(WispDropdownOption(LiveStreamAudienceFilter.ALL, stringResource(R.string.live_audience_all)))
                                add(WispDropdownOption(LiveStreamAudienceFilter.YOUR_FEED, stringResource(R.string.notif_audience_your_feed)))
                                add(WispDropdownOption(LiveStreamAudienceFilter.FOLLOWS, stringResource(R.string.tab_follows)))
                                add(WispDropdownOption(LiveStreamAudienceFilter.EXTENDED, stringResource(R.string.tab_extended)))
                                if (ownLists.isNotEmpty()) {
                                    add(WispDropdownOption(LiveStreamAudienceFilter.LIST, stringResource(R.string.tab_list)))
                                }
                            }
                            Box {
                                NonPillDropdownTrigger(
                                    label = activeLabel,
                                    onClick = { showAudienceSheet = true }
                                )
                                WispTextDropdownMenu(
                                    expanded = showAudienceSheet,
                                    options = options,
                                    selectedValue = audienceFilter,
                                    onDismiss = { showAudienceSheet = false },
                                    onSelect = { selected ->
                                        if (selected == LiveStreamAudienceFilter.LIST) {
                                            showListPickerDialog = true
                                        } else {
                                            selectedList = null
                                            audienceFilter = selected
                                        }
                                    }
                                )
                            }
                        }
                        DataSaverStatusIndicator(active = mobileDataSaving)
                        SearchActionButton(
                            active = searchExpanded,
                            onClick = {
                                searchExpanded = !searchExpanded
                                if (!searchExpanded) searchQuery = ""
                            }
                        )
                    }
                }
                InlineSearchAccordionBar(
                    expanded = searchExpanded,
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onSubmit = { q ->
                        searchExpanded = false
                        searchQuery = ""
                        onSearchQuery(q)
                    },
                    onClose = {
                        searchExpanded = false
                        searchQuery = ""
                    }
                )
            }
        }
    ) { padding ->
        if (showListPickerDialog) {
            AlertDialog(
                onDismissRequest = { showListPickerDialog = false },
                title = { Text(stringResource(R.string.tab_list)) },
                text = {
                    Column {
                        ownLists.forEach { followSet ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedList = followSet
                                        audienceFilter = LiveStreamAudienceFilter.LIST
                                        showListPickerDialog = false
                                    }
                                    .padding(vertical = 12.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    text = followSet.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showListPickerDialog = false }) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                onRefresh()
                scope.launch {
                    kotlinx.coroutines.delay(800L)
                    refreshing = false
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Always visible flat borderless media-type tab bar (All | Video | Spaces) + optional NSFW toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiveStreamMediaFilter.entries.forEach { mode ->
                        val selected = mediaFilter == mode
                        val label = when (mode) {
                            LiveStreamMediaFilter.SPACES -> "${mode.label} ($spacesCount)"
                            else -> mode.label
                        }
                        val tabColor = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable { mediaFilter = mode }
                                .padding(vertical = 6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (mode == LiveStreamMediaFilter.SPACES) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_audio_space),
                                        contentDescription = null,
                                        tint = tabColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = tabColor
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(if (selected) 24.dp else 0.dp)
                                    .height(2.dp)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (hiddenNsfwCount > 0 || showNsfw) {
                        Text(
                            text = if (showNsfw) {
                                "NSFW: Shown ($hiddenNsfwCount)"
                            } else {
                                "NSFW: Hidden ($hiddenNsfwCount)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (showNsfw) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (showNsfw) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .clickable { showNsfw = !showNsfw }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    }
                }

                if (filteredStreams.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Outlined.LiveTv,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = when (mediaFilter) {
                                    LiveStreamMediaFilter.SPACES -> "No live audio spaces right now"
                                    LiveStreamMediaFilter.VIDEO -> "No live video streams right now"
                                    LiveStreamMediaFilter.ALL -> "No live streams found right now"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Streams announced on your relays and Zap.stream appear here automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onRefresh) {
                                    Text("Refresh")
                                }
                                if (mediaFilter != LiveStreamMediaFilter.ALL) {
                                    TextButton(onClick = { mediaFilter = LiveStreamMediaFilter.ALL }) {
                                        Text("Show All")
                                    }
                                }
                                if (!showNsfw && hiddenNsfwCount > 0) {
                                    TextButton(onClick = { showNsfw = true }) {
                                        Text("Show $hiddenNsfwCount NSFW")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val orderedStreams = remember(filteredStreams, probeResults) {
                        if (probeResults.isEmpty()) filteredStreams
                        else filteredStreams.sortedBy { stream ->
                            when (probeResults[stream.aTagValue]) {
                                LiveProbeResult.LIVE, LiveProbeResult.UNKNOWN, null -> 0
                                LiveProbeResult.ENDED, LiveProbeResult.OFFLINE -> 1
                            }
                        }
                    }
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (probeResults.isNotEmpty()) {
                            item(key = "probe-summary") {
                                val liveCount = probeResults.values.count { it == LiveProbeResult.LIVE }
                                val deadCount = probeResults.values.count {
                                    it == LiveProbeResult.ENDED || it == LiveProbeResult.OFFLINE
                                }
                                val summaryText = if (deadCount == 0) {
                                    "All $liveCount streams verified live"
                                } else {
                                    "$liveCount verified live · $deadCount ended/offline"
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = summaryText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                        items(orderedStreams, key = { it.aTagValue }) { stream ->
                            LiveStreamCard(
                                stream = stream,
                                eventRepo = eventRepo,
                                mobileDataSaving = mobileDataSaving,
                                probeResult = probeResults[stream.aTagValue],
                                onClick = {
                                    onStreamClick(
                                        stream.activity.hostPubkey,
                                        stream.activity.dTag,
                                        stream.activity.relayHints.firstOrNull()
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveStreamCard(
    stream: LiveStream,
    eventRepo: EventRepository,
    mobileDataSaving: Boolean,
    probeResult: LiveProbeResult? = null,
    onClick: () -> Unit
) {
    val displayPubkey = stream.activity.streamerPubkey ?: stream.activity.hostPubkey
    val hostProfile = rememberProfile(eventRepo, displayPubkey)
    val title = stream.activity.title?.takeIf { it.isNotBlank() }
        ?: hostProfile?.displayString?.let { "$it's live stream" }
        ?: "Live Stream"
    val chatterCount = stream.chatters.size
    val isInactiveProbe = probeResult == LiveProbeResult.ENDED || probeResult == LiveProbeResult.OFFLINE

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isInactiveProbe) 0.65f else 1f)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val coverUrl = stream.activity.image?.takeIf { it.isNotBlank() }
            if (coverUrl != null && !mobileDataSaving) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                        .background(Color.Black)
                ) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        if (stream.activity.isAudioSpace) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF7C3AED)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_audio_space),
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "SPACE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White
                                    )
                                }
                            }
                        } else {
                            LiveBadge()
                        }
                        ProbeStatusBadge(probeResult)
                        val viewers = stream.activity.currentParticipants ?: stream.activity.totalParticipants
                        if (viewers != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.Black.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = "$viewers watching",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                        if (chatterCount > 0) {
                            ChatterCountPill(chatterCount)
                        }
                    }
                }
            }

            Column(modifier = Modifier.padding(14.dp)) {
                if (coverUrl == null || mobileDataSaving) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        if (stream.activity.isAudioSpace) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF7C3AED)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_audio_space),
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "SPACE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White
                                    )
                                }
                            }
                        } else {
                            LiveBadge()
                        }
                        ProbeStatusBadge(probeResult)
                        val viewers = stream.activity.currentParticipants ?: stream.activity.totalParticipants
                        if (viewers != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.Black.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = "$viewers watching",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                        if (chatterCount > 0) {
                            ChatterCountPill(chatterCount)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfilePicture(url = hostProfile?.picture, size = 36, onClick = null)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = hostProfile?.displayString ?: displayPubkey.take(12),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val summary = stream.activity.summary?.takeIf { it.isNotBlank() }
                if (summary != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveBadge() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(0xFFE53935)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "LIVE",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                ),
                color = Color.White
            )
        }
    }
}

@Composable
private fun ProbeStatusBadge(result: LiveProbeResult?) {
    if (result == null) return
    val (label, bgColor) = when (result) {
        LiveProbeResult.LIVE -> "Verified" to Color(0xFF2E7D32)
        LiveProbeResult.ENDED -> "Ended" to Color(0xFFB45309)
        LiveProbeResult.OFFLINE -> "Offline" to Color(0xFF4B5563)
        LiveProbeResult.UNKNOWN -> "Unreachable" to Color(0xFF374151)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ChatterCountPill(count: Int) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(0xAA000000)
    ) {
        Text(
            text = "$count chatting",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}
