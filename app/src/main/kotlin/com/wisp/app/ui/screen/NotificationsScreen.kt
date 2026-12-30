package com.wisp.app.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.ViewStream
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import com.wisp.app.ui.component.EmojiReactionPopup
import com.wisp.app.ui.component.EmojiShortcodePopup
import com.wisp.app.ui.component.StandardLiveChatEmotePopup
import com.wisp.app.ui.component.BlockHeightClock
import com.wisp.app.ui.component.InlineSearchAccordionBar
import com.wisp.app.ui.component.NonPillDropdownTrigger
import com.wisp.app.ui.component.SearchActionButton
import com.wisp.app.ui.component.TopBarLogoButton
import com.wisp.app.ui.component.WispDropdownOption
import com.wisp.app.ui.component.WispTextDropdownMenu
import com.wisp.app.ui.component.detectEmojiAutocomplete
import com.wisp.app.ui.component.insertEmojiShortcode
import com.wisp.app.ui.component.LightningAnimation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.toNpub
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip30
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NotificationSummary
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.ProfileData
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.Nip05Repository
import com.wisp.app.repo.TranslationRepository
import com.wisp.app.ui.component.GalleryCard
import com.wisp.app.ui.component.isGalleryEvent
import com.wisp.app.ui.component.PostCard
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Image
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.heightIn
import com.wisp.app.nostr.Nip19
import com.wisp.app.repo.MentionCandidate
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.ui.theme.WispThemeColors
import com.wisp.app.ui.theme.isLight
import com.wisp.app.viewmodel.NotificationAudienceFilter
import com.wisp.app.viewmodel.NotificationChartPoint
import com.wisp.app.viewmodel.NotificationDisplayRow
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationTimeframe
import com.wisp.app.viewmodel.NotificationsViewModel
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.wisp.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    viewModel: NotificationsViewModel,
    pendingScrollToTop: Boolean = false,
    onScrollToTopConsumed: () -> Unit = {},
    userPubkey: String? = null,
    onOpenDrawer: () -> Unit = {},
    onSearch: () -> Unit = {},
    onSearchQuery: (String) -> Unit = { onSearch() },
    onLiveStreamClick: ((hostPubkey: String, dTag: String) -> Unit)? = null,
    onNoteClick: (String) -> Unit,
    onProfileClick: (String) -> Unit,
    onRefresh: () -> Unit = {},
    onSendReply: (NostrEvent, String) -> Unit = { _, _ -> },
    onReply: (NostrEvent) -> Unit = {},
    onReact: (NostrEvent, String) -> Unit = { _, _ -> },
    onRepost: (NostrEvent) -> Unit = {},
    onQuote: (NostrEvent) -> Unit = {},
    onZap: (NostrEvent) -> Unit = {},
    onFollowToggle: (String) -> Unit = {},
    onBlockUser: (String) -> Unit = {},
    onMuteThread: (String) -> Unit = {},
    onAddToList: (String) -> Unit = {},
    nip05Repo: Nip05Repository? = null,
    isZapAnimating: (String) -> Boolean = { false },
    isZapInProgress: (String) -> Boolean = { false },
    isInList: (String) -> Boolean = { false },
    resolvedEmojis: Map<String, String> = emptyMap(),
    unicodeEmojis: List<String> = emptyList(),
    onOpenEmojiLibrary: (() -> Unit)? = null,
    zapError: SharedFlow<String>? = null,
    translationRepo: TranslationRepository? = null,
    autoTranslate: Boolean = false,
    onPollVote: (String, List<String>) -> Unit = { _, _ -> },
    onZapPollVote: (String, Int) -> Unit = { _, _ -> },
    onUploadMedia: (List<Uri>, onUrl: (String) -> Unit) -> Unit = { _, _ -> },
    onSendDm: (peerPubkey: String, content: String) -> Unit = { _, _ -> },
    onDmReact: (peerPubkey: String, rumorId: String, senderPubkey: String, emoji: String) -> Unit = { _, _, _, _ -> },
    onDmZap: (peerPubkey: String, rumorId: String, senderPubkey: String) -> Unit = { _, _, _ -> },
    dmZapSats: (senderPubkey: String) -> Long = { 0L },
    onDmConversationClick: (conversationKey: String) -> Unit = {},
    onPayInvoice: (suspend (String) -> Boolean)? = null,
    onGroupRoom: ((String, String) -> Unit)? = null,
    /** Navigate to a group room and scroll to a specific message (from group notification click). */
    onGroupNotificationClick: ((groupChatId: String, messageId: String) -> Unit)? = null,
    /** Look up group message content, group name, and emoji tags. */
    resolveGroupMessage: ((groupChatId: String, messageId: String) -> Triple<String?, String?, Map<String, String>>)? = null,
    fetchGroupPreview: (suspend (String, String) -> com.wisp.app.repo.GroupPreview?)? = null,
    onAddEmojiSet: ((String, String) -> Unit)? = null,
    onRemoveEmojiSet: ((String, String) -> Unit)? = null,
    isEmojiSetAdded: ((String, String) -> Boolean)? = null,
    blossomRepo: com.wisp.app.repo.BlossomRepository? = null,
    signer: com.wisp.app.nostr.NostrSigner? = null,
    scrupleClaimedEventIds: Set<String> = emptySet(),
    scrupleClaimingEventIds: Set<String> = emptySet(),
    onRedeemScrupleTip: ((FlatNotificationItem) -> Unit)? = null,
) {
    val displayRows by viewModel.displayRows.collectAsState()
    val groupedByNote by viewModel.groupedByNote.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val selectedSummaryFilters by viewModel.selectedSummaryFilters.collectAsState()
    val summary by viewModel.summary.collectAsState()
    val timeframe by viewModel.timeframe.collectAsState()
    val audienceFilter by viewModel.audienceFilter.collectAsState()
    val selectedList by viewModel.selectedList.collectAsState()
    val ownLists by viewModel.ownLists.collectAsState()
    val eventRepo = viewModel.eventRepository
    val listState = rememberLazyListState()
    var showAudienceDropdown by remember { mutableStateOf(false) }
    var showListPickerDialog by remember { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSummaryChart by remember { mutableStateOf(false) }
    var chartNonce by remember { mutableIntStateOf(0) }
    val blockHeight by com.wisp.app.repo.BlockClockRepository.blockHeightFlow.collectAsState()
    var showBlockClock by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        com.wisp.app.repo.BlockClockRepository.refreshIfStale()
        delay(10_000L)
        showBlockClock = false
    }
    // Auto-hide the multi-series activity chart after 10 seconds without mutating persisted filter settings.
    LaunchedEffect(showSummaryChart, chartNonce, selectedSummaryFilters) {
        if (selectedSummaryFilters.isEmpty()) {
            showSummaryChart = false
        } else if (showSummaryChart) {
            delay(10_000L)
            showSummaryChart = false
        }
    }

    // Row expansion lives on the view model, which resolves each row against
    // the current feed style — expanded-by-default, or the one-at-a-time
    // accordion. See NotificationsViewModel.isRowExpanded.
    val feedStyle by viewModel.feedStyle.collectAsState()
    val collapsedIds by viewModel.collapsedItemIds.collectAsState()
    val expandedId by viewModel.expandedItemId.collectAsState()

    // Track inline replies sent by user: replyEventId -> list of sent content strings
    var inlineReplies by remember { mutableStateOf(mapOf<String, List<String>>()) }

    // Track inline DM replies sent by user: peerPubkey -> list of sent content strings
    var inlineDmReplies by remember { mutableStateOf(mapOf<String, List<String>>()) }

    // Mention autocomplete state
    val mentionQuery by viewModel.mentionQuery.collectAsState()
    val mentionCandidates by viewModel.mentionCandidates.collectAsState()
    val resolveDisplayName: (String) -> String? = remember(eventRepo) {
        { bech32 ->
            try {
                val data = Nip19.decodeNostrUri("nostr:$bech32")
                if (data is com.wisp.app.nostr.NostrUriData.ProfileRef) {
                    eventRepo?.getProfileData(data.pubkey)?.displayString
                } else null
            } catch (_: Exception) { null }
        }
    }

    val followListSize = viewModel.contactRepository?.followList?.collectAsState()?.value?.size ?: 0

    val postCardParams = remember(
        eventRepo, userPubkey, followListSize, resolvedEmojis, unicodeEmojis
    ) {
        NotifPostCardParams(
            eventRepo = eventRepo,
            userPubkey = userPubkey,
            followListSize = followListSize,
            resolvedEmojis = resolvedEmojis,
            unicodeEmojis = unicodeEmojis,
            onOpenEmojiLibrary = onOpenEmojiLibrary,
            isFollowing = { viewModel.isFollowing(it) },
            onNoteClick = { noteId ->
                val target = eventRepo?.getEvent(noteId)
                val liveRef = if (target?.kind == com.wisp.app.nostr.Nip53.KIND_LIVE_CHAT_MESSAGE) {
                    com.wisp.app.nostr.Nip53.getChatActivityRef(target)
                } else null
                val liveParts = liveRef?.split(":", limit = 3)
                if (liveParts != null && liveParts.size == 3 && liveParts[0] == com.wisp.app.nostr.Nip53.KIND_LIVE_ACTIVITY.toString() && onLiveStreamClick != null) {
                    onLiveStreamClick(liveParts[1], liveParts[2])
                } else {
                    onNoteClick(noteId)
                }
            },
            onProfileClick = onProfileClick,
            onReply = onReply,
            onReact = onReact,
            onRepost = onRepost,
            onQuote = onQuote,
            onZap = onZap,
            onFollowToggle = onFollowToggle,
            onBlockUser = onBlockUser,
            onMuteThread = onMuteThread,
            onAddToList = onAddToList,
            nip05Repo = nip05Repo,
            isZapAnimating = isZapAnimating,
            isZapInProgress = isZapInProgress,
            isInList = isInList,
            translationRepo = translationRepo,
            autoTranslate = autoTranslate,
            onPollVote = onPollVote,
            onZapPollVote = onZapPollVote,
            onPayInvoice = onPayInvoice,
            onGroupRoom = onGroupRoom,
            fetchGroupPreview = fetchGroupPreview,
            onAddEmojiSet = onAddEmojiSet,
            onRemoveEmojiSet = onRemoveEmojiSet,
            isEmojiSetAdded = isEmojiSetAdded
        )
    }

    var zapErrorMessage by remember { mutableStateOf<String?>(null) }
    var blossomInsertCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val blossomGalleryOpener: (((String) -> Unit) -> Unit)? = if (blossomRepo != null && userPubkey != null) {
        { onUrl -> blossomInsertCallback = onUrl }
    } else null

    if (blossomInsertCallback != null && blossomRepo != null) {
        com.wisp.app.ui.component.BlossomGallerySheet(
            blossomRepo = blossomRepo,
            pubkeyHex = userPubkey,
            signer = signer,
            onInsertBlob = { blob -> blossomInsertCallback?.invoke(blob.url) },
            onDismiss = { blossomInsertCallback = null }
        )
    }
    LaunchedEffect(Unit) {
        zapError?.collect { error -> zapErrorMessage = error }
    }
    if (zapErrorMessage != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { zapErrorMessage = null },
            title = { Text(stringResource(R.string.zap_failed)) },
            text = { Text(zapErrorMessage ?: "") },
            confirmButton = {
                TextButton(onClick = { zapErrorMessage = null }) { Text(stringResource(R.string.btn_ok)) }
            }
        )
    }

    LaunchedEffect(pendingScrollToTop) {
        if (pendingScrollToTop) {
            onScrollToTopConsumed()
            listState.scrollToItem(0)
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
                            val activeAudienceLabel = when (audienceFilter) {
                                NotificationAudienceFilter.HOME -> stringResource(R.string.notif_audience_your_feed)
                                NotificationAudienceFilter.FOLLOWS -> stringResource(R.string.tab_follows)
                                NotificationAudienceFilter.EXTENDED -> stringResource(R.string.tab_extended)
                                NotificationAudienceFilter.LIST -> selectedList?.name ?: stringResource(R.string.tab_list)
                            }
                            val audienceOptions = buildList {
                                add(WispDropdownOption(NotificationAudienceFilter.HOME, stringResource(R.string.notif_audience_your_feed)))
                                add(WispDropdownOption(NotificationAudienceFilter.FOLLOWS, stringResource(R.string.tab_follows)))
                                add(WispDropdownOption(NotificationAudienceFilter.EXTENDED, stringResource(R.string.tab_extended)))
                                if (ownLists.isNotEmpty()) {
                                    add(WispDropdownOption(NotificationAudienceFilter.LIST, stringResource(R.string.tab_list)))
                                }
                            }
                            Box {
                                NonPillDropdownTrigger(
                                    label = activeAudienceLabel,
                                    onClick = { showAudienceDropdown = true }
                                )
                                WispTextDropdownMenu(
                                    expanded = showAudienceDropdown,
                                    options = audienceOptions,
                                    selectedValue = audienceFilter,
                                    onDismiss = { showAudienceDropdown = false },
                                    onSelect = { selected ->
                                        if (selected == NotificationAudienceFilter.LIST) {
                                            showListPickerDialog = true
                                        } else {
                                            viewModel.setAudienceFilter(selected)
                                        }
                                    }
                                )
                            }
                        }
                        val notifCtx = LocalContext.current
                        val notifDataSaving by InterfacePreferences.effectiveMobileDataSavingFlow(notifCtx).collectAsState()
                        val isLightTheme = MaterialTheme.colorScheme.isLight
                        val groupActiveDotColor = if (isLightTheme) Color(0xFF047857) else Color(0xFF22C55E)
                        val isCompactMode = feedStyle == InterfacePreferences.NotificationFeedStyle.COMPACT
                        IconButton(
                            onClick = { viewModel.toggleFeedStyle() },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isCompactMode) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore,
                                    contentDescription = stringResource(
                                        if (isCompactMode) R.string.cd_notif_expanded_mode
                                        else R.string.cd_notif_compact_mode
                                    ),
                                    tint = if (isCompactMode) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                if (isCompactMode) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(groupActiveDotColor)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { viewModel.toggleGroupedByNote() },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (groupedByNote) Icons.Outlined.Layers else Icons.Outlined.ViewStream,
                                    contentDescription = stringResource(
                                        if (groupedByNote) R.string.cd_notif_ungroup
                                        else R.string.cd_notif_group_by_note
                                    ),
                                    tint = if (groupedByNote) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                if (groupedByNote) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(groupActiveDotColor)
                                    )
                                }
                            }
                        }
                        com.wisp.app.ui.component.DataSaverStatusIndicator(active = notifDataSaving)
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
            androidx.compose.material3.AlertDialog(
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
                                        viewModel.setSelectedList(followSet)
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
        val scopedFlat by viewModel.scopedFlatNotifications.collectAsState()
        val orderedActiveFilters = remember(selectedSummaryFilters) {
            SUMMARY_FILTER_ORDER.filter { it in selectedSummaryFilters }
        }
        val chartSeriesMap = remember(orderedActiveFilters, timeframe, scopedFlat) {
            orderedActiveFilters.associateWith { filter ->
                viewModel.computeChartData(filter, timeframe)
            }
        }
        val onSummaryFilterToggle: (NotificationFilter) -> Unit = { filter ->
            val willBeEmpty = filter in selectedSummaryFilters && selectedSummaryFilters.size == 1
            viewModel.toggleSummaryFilter(filter)
            if (willBeEmpty) {
                showSummaryChart = false
            } else {
                showSummaryChart = true
                chartNonce++
            }
        }

        val dismissedPinnedPolls by viewModel.dismissedPinnedPollIds.collectAsState()
        val pollQuotedVer = eventRepo?.quotedEventVersion?.collectAsState()?.value ?: 0
        val pollVoteVer = eventRepo?.pollVoteVersion?.collectAsState()?.value ?: 0
        val pollZapVer = eventRepo?.zapVersion?.collectAsState()?.value ?: 0
        val pinnedOwnPolls = remember(userPubkey, pollQuotedVer, dismissedPinnedPolls) {
            if (userPubkey != null && eventRepo != null) {
                eventRepo.getOwnRecentPolls(userPubkey).filter { it.id !in dismissedPinnedPolls }
            } else {
                emptyList()
            }
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refresh(onRefresh) },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
        if (displayRows.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DailySummaryBar(
                    summary = summary,
                    timeframe = timeframe,
                    onTimeframeSelect = { viewModel.setTimeframe(it) },
                    selectedFilters = selectedSummaryFilters,
                    onFilterToggle = onSummaryFilterToggle
                )
                pinnedOwnPolls.forEach { poll ->
                    PinnedOwnPollCard(
                        poll = poll,
                        eventRepo = eventRepo,
                        voteVersion = pollVoteVer,
                        zapVersion = pollZapVer,
                        onOpenPoll = { postCardParams?.onNoteClick?.invoke(poll.id) },
                        onDismiss = { viewModel.dismissPinnedPoll(poll.id) }
                    )
                }
                AnimatedVisibility(
                    visible = showSummaryChart && orderedActiveFilters.isNotEmpty(),
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    if (orderedActiveFilters.isNotEmpty()) {
                        NotificationActivityChartCard(
                            activeFilters = orderedActiveFilters,
                            timeframe = timeframe,
                            seriesMap = chartSeriesMap,
                            onDismiss = { showSummaryChart = false }
                        )
                    }
                }
                AnimatedVisibility(
                    visible = showBlockClock && blockHeight != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BlockHeightClock(height = blockHeight)
                    }
                }
                Spacer(Modifier.height(64.dp))
                Text(
                    stringResource(R.string.error_no_notifications),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
        } else {
            val notifScrollScope = rememberCoroutineScope()
            Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "summary_bar", contentType = "summary") {
                    DailySummaryBar(
                        summary = summary,
                        timeframe = timeframe,
                        onTimeframeSelect = { viewModel.setTimeframe(it) },
                        selectedFilters = selectedSummaryFilters,
                        onFilterToggle = onSummaryFilterToggle
                    )
                }
                items(
                    items = pinnedOwnPolls,
                    key = { "pinned_poll_${it.id}" },
                    contentType = { "pinned_poll" }
                ) { poll ->
                    PinnedOwnPollCard(
                        poll = poll,
                        eventRepo = eventRepo,
                        voteVersion = pollVoteVer,
                        zapVersion = pollZapVer,
                        onOpenPoll = { postCardParams?.onNoteClick?.invoke(poll.id) },
                        onDismiss = { viewModel.dismissPinnedPoll(poll.id) }
                    )
                }
                item(key = "summary_chart", contentType = "summary_chart") {
                    AnimatedVisibility(
                        visible = showSummaryChart && orderedActiveFilters.isNotEmpty(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        if (orderedActiveFilters.isNotEmpty()) {
                            NotificationActivityChartCard(
                                activeFilters = orderedActiveFilters,
                                timeframe = timeframe,
                                seriesMap = chartSeriesMap,
                                onDismiss = { showSummaryChart = false }
                            )
                        }
                    }
                }
                item(key = "block_clock_header", contentType = "block_clock") {
                    AnimatedVisibility(
                        visible = showBlockClock && blockHeight != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BlockHeightClock(height = blockHeight)
                        }
                    }
                }
                itemsIndexed(
                    items = displayRows,
                    key = { _, it -> it.key },
                    contentType = { _, row ->
                        when (row) {
                            is NotificationDisplayRow.Single -> "notification"
                            is NotificationDisplayRow.GroupedNoteActivity -> "notification_grouped"
                        }
                    }
                ) { index, row ->
                    val itemIndex = index + 3 + pinnedOwnPolls.size // +1 summary, +1 chart, +1 block clock, +pinned polls
                    when (row) {
                        is NotificationDisplayRow.Single -> {
                            val item = row.item
                            val isExpanded = viewModel.isRowExpanded(item, feedStyle, collapsedIds, expandedId)
                            val coroutineScope = rememberCoroutineScope()
                            ZenNotificationRow(
                                item = item,
                                resolveProfile = { viewModel.getProfileData(it) },
                                eventRepo = eventRepo,
                                isExpanded = isExpanded,
                                inlineReplies = inlineReplies[item.replyEventId ?: ""] ?: emptyList(),
                                inlineDmReplies = inlineDmReplies[item.dmPeerPubkey ?: ""] ?: emptyList(),
                                userPubkey = userPubkey,
                                postCardParams = postCardParams,
                                resolvedEmojis = resolvedEmojis,
                                onClick = {
                                    if (item.type == NotificationType.DM_REACTION && item.dmPeerPubkey != null) {
                                        onDmConversationClick(item.dmPeerPubkey)
                                    } else {
                                        viewModel.toggleRowExpansion(item)
                                    }
                                },
                                onProfileClick = onProfileClick,
                                onSendReply = { replyToEvent, content ->
                                    val key = item.replyEventId ?: ""
                                    val existing = inlineReplies[key] ?: emptyList()
                                    inlineReplies = inlineReplies + (key to (existing + content))
                                    onSendReply(replyToEvent, content)
                                },
                                onSendDm = { peerPubkey, content ->
                                    onSendDm(peerPubkey, content)
                                    val existing = inlineDmReplies[peerPubkey] ?: emptyList()
                                    inlineDmReplies = inlineDmReplies + (peerPubkey to (existing + content))
                                },
                                onDmReact = onDmReact,
                                onDmZap = onDmZap,
                                dmZapSats = dmZapSats,
                                onUploadMedia = onUploadMedia,
                                onOpenBlossomGallery = blossomGalleryOpener,
                                onReplyFocused = {
                                    coroutineScope.launch {
                                        // Wait for keyboard to appear and layout to settle
                                        kotlinx.coroutines.delay(300)
                                        // Find how tall this item is in the current layout
                                        val itemInfo = listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == item.id }
                                        val itemHeight = itemInfo?.size ?: 0
                                        // Visible height after keyboard takes ~half the screen
                                        val visibleHeight = listState.layoutInfo.viewportSize.height
                                        // Offset so the bottom of the item (where composer is)
                                        // aligns with the bottom of the visible area
                                        val offset = (itemHeight - visibleHeight * 3 / 5).coerceAtLeast(0)
                                        listState.animateScrollToItem(index = itemIndex, scrollOffset = offset)
                                    }
                                },
                                mentionQuery = mentionQuery,
                                mentionCandidates = mentionCandidates,
                                onMentionDetect = { tfv -> viewModel.detectMentionQuery(tfv) },
                                onMentionSelect = { candidate, text, cursor -> viewModel.selectMention(candidate, text, cursor) },
                                onMentionClear = { viewModel.clearMentionState() },
                                resolveDisplayName = resolveDisplayName,
                                onGroupNotificationClick = onGroupNotificationClick,
                                resolveGroupMessage = resolveGroupMessage,
                                isScrupleTipClaimed = item.scrupleTipEventId != null && item.scrupleTipEventId in scrupleClaimedEventIds,
                                isScrupleTipClaiming = item.scrupleTipEventId != null && item.scrupleTipEventId in scrupleClaimingEventIds,
                                onRedeemScrupleTip = onRedeemScrupleTip?.let { handler -> { handler(item) } }
                            )
                        }
                        is NotificationDisplayRow.GroupedNoteActivity -> {
                            val isExpanded = viewModel.isRowKeyExpanded(
                                rowKey = row.key,
                                autoExpand = true,
                                style = feedStyle,
                                collapsedIds = collapsedIds,
                                expandedId = expandedId
                            )
                            GroupedNoteActivityRow(
                                group = row,
                                resolveProfile = { viewModel.getProfileData(it) },
                                eventRepo = eventRepo,
                                isExpanded = isExpanded,
                                postCardParams = postCardParams,
                                onClick = { viewModel.toggleRowKeyExpansion(row.key, autoExpand = true) },
                                onProfileClick = onProfileClick
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 0.5.dp)
                }
            }
            val showNotifScrollToTop by remember(listState) {
                androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex >= 4 }
            }
            AnimatedVisibility(
                visible = showNotifScrollToTop,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 18.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
                    shadowElevation = 4.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .size(40.dp)
                        .clickable { notifScrollScope.launch { listState.animateScrollToItem(0) } }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowUp,
                            contentDescription = "Scroll to top",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
            } // Box
        }
        } // PullToRefreshBox
    }
}

// ── Filter Icons ────────────────────────────────────────────────────────

private fun NotificationFilter.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    NotificationFilter.REPLIES -> Icons.Outlined.ChatBubbleOutline
    NotificationFilter.REACTIONS -> Icons.Outlined.FavoriteBorder
    NotificationFilter.ZAPS -> Icons.Outlined.Bolt
    NotificationFilter.REPOSTS -> Icons.Outlined.Repeat
    NotificationFilter.MENTIONS -> Icons.Outlined.AlternateEmail
    NotificationFilter.VOTES -> Icons.Outlined.BarChart
    NotificationFilter.DMS -> Icons.Outlined.MailOutline
}

// ── Pinned Own Open Poll Card ────────────────────────────────────────────────

@Composable
private fun PinnedOwnPollCard(
    poll: NostrEvent,
    eventRepo: EventRepository?,
    voteVersion: Int,
    zapVersion: Int,
    onOpenPoll: () -> Unit,
    onDismiss: () -> Unit
) {
    val isZapPoll = poll.kind == Nip69.KIND_ZAP_POLL
    val nowSec = System.currentTimeMillis() / 1000L
    val endsAt = remember(poll.id) {
        if (isZapPoll) Nip69.parseClosedAt(poll) else Nip88.parseEndsAt(poll)
    }
    val ended = endsAt != null && nowSec > endsAt
    val statusLabel = remember(endsAt, ended) {
        when {
            endsAt == null -> "Open Poll"
            ended -> "Poll Ended"
            else -> {
                val rem = (endsAt - nowSec).coerceAtLeast(0L)
                val hours = rem / 3600L
                val mins = (rem % 3600L) / 60L
                if (hours > 0) "Open Poll · ${hours}h ${mins}m left" else "Open Poll · ${mins}m left"
            }
        }
    }

    val nip88Options = remember(poll.id) { if (!isZapPoll) Nip88.parsePollOptions(poll) else emptyList() }
    val zapOptions = remember(poll.id) { if (isZapPoll) Nip69.parseZapPollOptions(poll) else emptyList() }
    val voteCounts = remember(poll.id, voteVersion) {
        if (!isZapPoll) eventRepo?.getPollVoteCounts(poll.id).orEmpty() else emptyMap()
    }
    val totalVotes = remember(poll.id, voteVersion) {
        if (!isZapPoll) eventRepo?.getPollTotalVotes(poll.id) ?: 0 else 0
    }
    val zapCounts = remember(poll.id, voteVersion, zapVersion) {
        if (isZapPoll) eventRepo?.getZapPollSatsCounts(poll.id).orEmpty() else emptyMap()
    }
    val totalSats = remember(poll.id, voteVersion, zapVersion) {
        if (isZapPoll) eventRepo?.getZapPollTotalSats(poll.id) ?: 0L else 0L
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onOpenPoll)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.BarChart,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (isZapPoll) "$totalSats sats" else "$totalVotes ${if (totalVotes == 1) "vote" else "votes"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss poll",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            val cleanTitle = remember(poll.id, poll.content) {
                poll.content
                    .replace(Regex("nostr:[a-z0-9]+", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            if (cleanTitle.isNotBlank()) {
                Text(
                    text = cleanTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!isZapPoll) {
                nip88Options.take(4).forEach { opt ->
                    val count = voteCounts[opt.id] ?: 0
                    val pct = if (totalVotes > 0) (count.toFloat() / totalVotes.toFloat()).coerceIn(0f, 1f) else 0f
                    PinnedPollOptionBar(
                        label = opt.label,
                        pct = pct,
                        trailing = "${(pct * 100).toInt()}% ($count)"
                    )
                }
            } else {
                zapOptions.take(4).forEach { opt ->
                    val sats = zapCounts[opt.index] ?: 0L
                    val pct = if (totalSats > 0L) (sats.toFloat() / totalSats.toFloat()).coerceIn(0f, 1f) else 0f
                    PinnedPollOptionBar(
                        label = opt.label,
                        pct = pct,
                        trailing = "${(pct * 100).toInt()}% ($sats sats)"
                    )
                }
            }
        }
    }
}

@Composable
private fun PinnedPollOptionBar(
    label: String,
    pct: Float,
    trailing: String
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
            .height(26.dp)
    ) {
        if (pct > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(pct)
                    .height(26.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ── Grouped Note Activity Row (per-note aggregation) ─────────────────────────

private const val MAX_GROUPED_AVATARS = 6

@Composable
private fun GroupedNoteActivityRow(
    group: NotificationDisplayRow.GroupedNoteActivity,
    resolveProfile: (String) -> ProfileData?,
    eventRepo: EventRepository?,
    isExpanded: Boolean,
    postCardParams: NotifPostCardParams?,
    onClick: () -> Unit,
    onProfileClick: (String) -> Unit
) {
    val context = LocalContext.current
    val quotedVersion = eventRepo?.quotedEventVersion?.collectAsState()?.value ?: 0
    val referencedEvent = remember(group.referencedEventId, quotedVersion) {
        eventRepo?.getEvent(group.referencedEventId)
    }
    LaunchedEffect(eventRepo, group.referencedEventId) {
        if (eventRepo != null && eventRepo.getEvent(group.referencedEventId) == null) {
            eventRepo.requestQuotedEvent(group.referencedEventId)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Header row: summary counts + timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (group.zaps.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_bolt),
                                contentDescription = stringResource(R.string.cd_zaps),
                                tint = WispThemeColors.zapColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${com.wisp.app.ui.util.AmountFormatter.formatShort(group.totalZapSats, context)} sats (${group.zaps.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = WispThemeColors.zapColor,
                                maxLines = 1
                            )
                        }
                    }
                    if (group.reposts.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Repeat,
                                contentDescription = stringResource(R.string.cd_repost),
                                tint = WispThemeColors.repostColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${group.reposts.size}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = WispThemeColors.repostColor,
                                maxLines = 1
                            )
                        }
                    }
                    if (group.reactions.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Favorite,
                                contentDescription = stringResource(R.string.cd_reaction),
                                tint = Color(0xFFEC4899),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${group.reactions.size}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFEC4899),
                                maxLines = 1
                            )
                        }
                    }
                    if (group.votes.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BarChart,
                                contentDescription = stringResource(R.string.poll_votes),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${group.votes.size} ${if (group.votes.size == 1) "vote" else "votes"}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }
                Text(
                    text = formatNotifTimestamp(group.latestTimestamp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Zappers avatar strip with individual sat chips
            if (group.zaps.isNotEmpty()) {
                val visibleZaps = group.zaps.take(MAX_GROUPED_AVATARS)
                val overflow = group.zaps.size - visibleZaps.size
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    visibleZaps.forEach { zap ->
                        val prof = com.wisp.app.ui.component.rememberProfile(eventRepo, zap.actorPubkey)
                            ?: remember(zap.actorPubkey) { resolveProfile(zap.actorPubkey) }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = WispThemeColors.zapColor.copy(alpha = 0.14f),
                            modifier = Modifier.clickable { onProfileClick(zap.actorPubkey) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 2.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
                            ) {
                                ProfilePicture(url = prof?.picture, size = 24)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = com.wisp.app.ui.util.AmountFormatter.formatShort(zap.totalZapSats, context),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WispThemeColors.zapColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    if (overflow > 0) {
                        Text(
                            text = "+$overflow",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Reposters avatar strip
            if (group.reposts.isNotEmpty()) {
                GroupedAvatarStrip(
                    items = group.reposts,
                    eventRepo = eventRepo,
                    resolveProfile = resolveProfile,
                    badgeIcon = Icons.Outlined.Repeat,
                    badgeTint = WispThemeColors.repostColor,
                    onProfileClick = onProfileClick
                )
            }

            // Reactors avatar strip
            if (group.reactions.isNotEmpty()) {
                GroupedAvatarStrip(
                    items = group.reactions,
                    eventRepo = eventRepo,
                    resolveProfile = resolveProfile,
                    badgeIcon = Icons.Outlined.Favorite,
                    badgeTint = Color(0xFFEC4899),
                    onProfileClick = onProfileClick
                )
            }

            // Compact note preview when collapsed
            if (!isExpanded) {
                CompactPreviewText(referencedEvent?.content)
            }
        }

        // Expanded section: referenced note + full zapper breakdown
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (postCardParams != null) {
                    ReferencedNotePostCard(
                        eventId = group.referencedEventId,
                        params = postCardParams
                    )
                }
                if (group.zaps.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        group.zaps.forEach { zap ->
                            val prof = com.wisp.app.ui.component.rememberProfile(eventRepo, zap.actorPubkey)
                                ?: remember(zap.actorPubkey) { resolveProfile(zap.actorPubkey) }
                            val name = prof?.displayString
                                ?: zap.actorPubkey.toNpub().let { "${it.take(10)}...${it.takeLast(4)}" }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onProfileClick(zap.actorPubkey) }
                            ) {
                                ProfilePicture(url = prof?.picture, size = 24)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "${com.wisp.app.ui.util.AmountFormatter.formatShort(zap.totalZapSats, context)} sats",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WispThemeColors.zapColor,
                                    maxLines = 1
                                )
                                val msg = zap.zapMessage.trim()
                                if (msg.isNotEmpty()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "\u201C$msg\u201D",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupedAvatarStrip(
    items: List<FlatNotificationItem>,
    eventRepo: EventRepository?,
    resolveProfile: (String) -> ProfileData?,
    badgeIcon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeTint: Color,
    onProfileClick: (String) -> Unit
) {
    val distinctActors = remember(items) { items.distinctBy { it.actorPubkey } }
    val visible = distinctActors.take(MAX_GROUPED_AVATARS)
    val overflow = distinctActors.size - visible.size
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = badgeIcon,
            contentDescription = null,
            tint = badgeTint,
            modifier = Modifier.size(15.dp)
        )
        visible.forEach { item ->
            val prof = com.wisp.app.ui.component.rememberProfile(eventRepo, item.actorPubkey)
                ?: remember(item.actorPubkey) { resolveProfile(item.actorPubkey) }
            ProfilePicture(
                url = prof?.picture,
                size = 26,
                modifier = Modifier.clickable { onProfileClick(item.actorPubkey) }
            )
        }
        if (overflow > 0) {
            Text(
                text = "+$overflow",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ── Zen Notification Row ────────────────────────────────────────────────

@Composable
private fun ZenNotificationRow(
    item: FlatNotificationItem,
    resolveProfile: (String) -> ProfileData?,
    eventRepo: EventRepository?,
    isExpanded: Boolean = false,
    inlineReplies: List<String> = emptyList(),
    inlineDmReplies: List<String> = emptyList(),
    userPubkey: String? = null,
    postCardParams: NotifPostCardParams? = null,
    resolvedEmojis: Map<String, String> = emptyMap(),
    onClick: () -> Unit,
    onProfileClick: (String) -> Unit,
    onSendReply: (NostrEvent, String) -> Unit = { _, _ -> },
    onSendDm: (String, String) -> Unit = { _, _ -> },
    onDmReact: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onDmZap: (String, String, String) -> Unit = { _, _, _ -> },
    dmZapSats: (String) -> Long = { 0L },
    onUploadMedia: (List<Uri>, onUrl: (String) -> Unit) -> Unit = { _, _ -> },
    onOpenBlossomGallery: (((String) -> Unit) -> Unit)? = null,
    onReplyFocused: () -> Unit = {},
    mentionQuery: String? = null,
    mentionCandidates: List<MentionCandidate> = emptyList(),
    onMentionDetect: ((TextFieldValue) -> Unit)? = null,
    onMentionSelect: ((MentionCandidate, String, Int) -> TextFieldValue)? = null,
    onMentionClear: (() -> Unit)? = null,
    resolveDisplayName: ((String) -> String?)? = null,
    onGroupNotificationClick: ((groupChatId: String, messageId: String) -> Unit)? = null,
    resolveGroupMessage: ((groupChatId: String, messageId: String) -> Triple<String?, String?, Map<String, String>>)? = null,
    isScrupleTipClaimed: Boolean = false,
    isScrupleTipClaiming: Boolean = false,
    onRedeemScrupleTip: (() -> Unit)? = null
) {
    val profile = com.wisp.app.ui.component.rememberProfile(eventRepo, item.actorPubkey)
        ?: remember(item.actorPubkey) { resolveProfile(item.actorPubkey) }
    val displayName = profile?.displayString
        ?: item.actorPubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Compact row — always visible
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Type icon / emoji on the left (with sats below for zaps)
            NotificationTypeIcon(item, showSats = true)
            Spacer(Modifier.width(8.dp))
            ProfilePicture(
                url = profile?.picture,
                size = 32,
                modifier = Modifier.clickable { onProfileClick(item.actorPubkey) }
            )
            Spacer(Modifier.width(8.dp))
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = actionText(item),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    // +N more pill when same-actor zap spam has been folded
                    // into this row. Visual signal only — the breakdown of
                    // individual zaps shows up in the expanded section.
                    if (item.type == NotificationType.ZAP && item.mergedZaps.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        val extra = item.mergedZaps.size
                        Text(
                            text = "+$extra more",
                            style = MaterialTheme.typography.labelSmall,
                            color = WispThemeColors.zapColor,
                            modifier = Modifier
                                .background(
                                    color = WispThemeColors.zapColor.copy(alpha = 0.15f),
                                    shape = RoundedCornerShape(50)
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (item.isPrivateReply || item.isPrivateReaction || item.isPrivateZap) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = "Private",
                            modifier = Modifier.size(14.dp),
                            tint = androidx.compose.ui.graphics.Color(0xFFFF8C00)
                        )
                    }
                }
                // The compact feed keeps the familiar icon + avatar row, with one post preview beneath it.
                if (!isExpanded) {
                    CompactNotificationPreview(
                        item = item,
                        eventRepo = eventRepo,
                        resolveGroupMessage = resolveGroupMessage
                    )
                }
                if (item.type == NotificationType.SCRUPLE_TIP && !isScrupleTipClaimed) {
                    ScrupleTipRedeemRow(
                        amountGrains = item.scrupleGrains,
                        isClaiming = isScrupleTipClaiming,
                        canRedeem = item.scrupleToken != null && onRedeemScrupleTip != null,
                        onRedeem = { onRedeemScrupleTip?.invoke() }
                    )
                }
                // Show voted option labels for NIP-88 polls
                if (isExpanded && item.type == NotificationType.VOTE && item.voteOptionIds.isNotEmpty()) {
                    val optionLabels = remember(item.referencedEventId, item.voteOptionIds) {
                        val pollEvent = eventRepo?.getEvent(item.referencedEventId)
                        if (pollEvent != null) {
                            val options = Nip88.parsePollOptions(pollEvent)
                            item.voteOptionIds.mapNotNull { id -> options.firstOrNull { it.id == id }?.label }
                        } else emptyList()
                    }
                    if (optionLabels.isNotEmpty()) {
                        Text(
                            text = optionLabels.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
                // Show voted option label for zap poll votes (kind 6969)
                if (isExpanded && item.type == NotificationType.ZAP && item.zapPollOptionIndex != null) {
                    val optionLabel = remember(item.referencedEventId, item.zapPollOptionIndex) {
                        val pollEvent = eventRepo?.getEvent(item.referencedEventId)
                        if (pollEvent != null) {
                            Nip69.parseZapPollOptions(pollEvent)
                                .firstOrNull { it.index == item.zapPollOptionIndex }?.label
                        } else null
                    }
                    if (optionLabel != null) {
                        Text(
                            text = "voted: $optionLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                item.blockHeight?.let { bh ->
                    Text(
                        text = "${com.wisp.app.repo.BlockClockRepository.formatBlockHeight(bh)} \u00B7 ",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Text(
                    text = formatNotifTimestamp(item.timestamp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Expanded section
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            if (item.type == NotificationType.DM) {
                DmExpansion(
                    item = item,
                    resolveProfile = resolveProfile,
                    eventRepo = eventRepo,
                    inlineDmReplies = inlineDmReplies,
                    userPubkey = userPubkey,
                    onSendDm = onSendDm,
                    onUploadMedia = onUploadMedia,
                    onOpenBlossomGallery = onOpenBlossomGallery,
                    onProfileClick = onProfileClick,
                    onFocused = onReplyFocused,
                    resolvedEmojis = resolvedEmojis,
                    onDmReact = onDmReact,
                    onDmZap = onDmZap,
                    isDmZapInProgress = postCardParams?.isZapInProgress?.invoke(item.actorPubkey) ?: false,
                    isDmZapAnimating = postCardParams?.isZapAnimating?.invoke(item.actorPubkey) ?: false,
                    dmZapSats = dmZapSats(item.actorPubkey),
                    mentionQuery = mentionQuery,
                    mentionCandidates = mentionCandidates,
                    onMentionDetect = onMentionDetect,
                    onMentionSelect = onMentionSelect,
                    onMentionClear = onMentionClear,
                    resolveDisplayName = resolveDisplayName
                )
            } else if (item.groupChatId != null && onGroupNotificationClick != null) {
                // Group chat notifications (reactions, zaps, replies) — shown with group badge
                val resolveId = if (item.type == NotificationType.REPLY) item.replyEventId ?: item.referencedEventId
                    else item.referencedEventId
                val (msgContent, grpName, emojiTags) = remember(item.groupChatId, resolveId) {
                    resolveGroupMessage?.invoke(item.groupChatId, resolveId)
                        ?: Triple(null, null, emptyMap())
                }
                // For replies, also resolve the quoted original message (our message being replied to)
                val quotedContent = if (item.type == NotificationType.REPLY && item.replyEventId != null) {
                    remember(item.groupChatId, item.referencedEventId) {
                        resolveGroupMessage?.invoke(item.groupChatId, item.referencedEventId)?.first
                    }
                } else null
                val quotedAuthorName = if (quotedContent != null) {
                    remember(userPubkey) {
                        userPubkey?.let { eventRepo?.getProfileData(it)?.displayString }
                    }
                } else null
                GroupChatExpansion(
                    item = item,
                    eventRepo = eventRepo,
                    groupName = grpName,
                    messageContent = msgContent,
                    quotedContent = quotedContent,
                    quotedAuthorName = quotedAuthorName,
                    emojiMap = resolvedEmojis + emojiTags,
                    onProfileClick = onProfileClick,
                    onClick = {
                        val scrollTarget = item.replyEventId ?: item.referencedEventId
                        onGroupNotificationClick(item.groupChatId, scrollTarget)
                    }
                )
            } else if (item.type == NotificationType.REPLY) {
                ReplyExpansion(
                    item = item,
                    eventRepo = eventRepo,
                    resolveProfile = resolveProfile,
                    inlineReplies = inlineReplies,
                    userPubkey = userPubkey,
                    postCardParams = postCardParams,
                    onProfileClick = onProfileClick,
                    onSendReply = onSendReply,
                    onUploadMedia = onUploadMedia,
                    onOpenBlossomGallery = onOpenBlossomGallery,
                    onReplyFocused = onReplyFocused,
                    resolvedEmojis = resolvedEmojis,
                    mentionQuery = mentionQuery,
                    mentionCandidates = mentionCandidates,
                    onMentionDetect = onMentionDetect,
                    onMentionSelect = onMentionSelect,
                    onMentionClear = onMentionClear,
                    resolveDisplayName = resolveDisplayName
                )
            } else if (item.type == NotificationType.DM_ZAP || item.type == NotificationType.PROFILE_ZAP ||
                (item.type == NotificationType.SCRUPLE_TIP && item.referencedEventId.isBlank())
            ) {
                ZapMessageExpansion(item = item)
            } else if (postCardParams != null && item.type != NotificationType.DM_REACTION) {
                // Wrap in a Column — `AnimatedVisibility` lays its content
                // out in a Box, so sibling composables would draw on top
                // of each other.
                //
                // Embedded note first, then the merged-zaps breakdown
                // below — mirrors iOS NotificationRowView, where the
                // referenced-note card precedes the per-zap breakdown
                // in the caption flow.
                Column(modifier = Modifier.fillMaxWidth()) {
                    NoteExpansion(
                        item = item,
                        params = postCardParams
                    )
                    if (item.type == NotificationType.ZAP && item.mergedZaps.isNotEmpty()) {
                        MergedZapsBreakdown(item = item)
                    }
                }
            }
        }
    }
}

// ── Merged-zaps breakdown (NotificationType.ZAP folded by view model) ───

/**
 * Inline list of every individual zap that was folded into this row by
 * `NotificationsViewModel.collapseSameActorZapSpam`. Primary first, then
 * merged duplicates in timestamp-desc order (the source list is already
 * sorted that way by the view model). Each line shows the per-zap sat
 * amount + optional comment so a genuine multi-zap conversation isn't
 * lost inside the rollup.
 */
@Composable
private fun MergedZapsBreakdown(item: FlatNotificationItem) {
    val all = listOf(item) + item.mergedZaps
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 56.dp, end = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "${all.size} zaps · ${com.wisp.app.ui.util.AmountFormatter.formatShort(item.totalZapSats, context)} sats total",
            style = MaterialTheme.typography.labelMedium,
            color = WispThemeColors.zapColor
        )
        all.forEach { entry ->
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = "${com.wisp.app.ui.util.AmountFormatter.formatShort(entry.zapSats, context)} sats",
                    style = MaterialTheme.typography.labelMedium,
                    color = WispThemeColors.zapColor,
                    modifier = Modifier.widthIn(min = 56.dp)
                )
                Spacer(Modifier.width(8.dp))
                val msg = entry.zapMessage.trim()
                if (msg.isNotEmpty()) {
                    Text(
                        text = "“$msg”",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text(
                        text = "",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

// ── Zap Message Expansion (DM_ZAP, PROFILE_ZAP) ─────────────────────────

@Composable
private fun ZapMessageExpansion(item: FlatNotificationItem) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
    ) {
        val msg = item.zapMessage.trim()
        val emptyMsg = if (item.type == NotificationType.SCRUPLE_TIP) {
            "This Scruple tip doesn\u2019t contain a message."
        } else {
            "This zap doesn\u2019t contain a message."
        }
        Text(
            text = if (msg.isNotEmpty()) "\u201C$msg\u201D" else emptyMsg,
            style = MaterialTheme.typography.bodyMedium,
            color = if (msg.isNotEmpty()) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            fontStyle = if (msg.isEmpty()) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal
        )
    }
}

// ── Group Chat Expansion ────────────────────────────────────────────────

@Composable
private fun GroupChatExpansion(
    item: FlatNotificationItem,
    eventRepo: EventRepository?,
    groupName: String?,
    messageContent: String?,
    quotedContent: String? = null,
    quotedAuthorName: String? = null,
    emojiMap: Map<String, String> = emptyMap(),
    onProfileClick: (String) -> Unit,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
            .clickable(onClick = onClick)
    ) {
        // Group badge
        if (groupName != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 4.dp)
            ) {
                Icon(
                    Icons.Outlined.Forum,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = groupName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        // Message content
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                // For replies: show the quoted original message (our message) first
                if (quotedContent != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(36.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(2.dp)
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = quotedAuthorName ?: "You",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = quotedContent,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (messageContent != null) {
                    com.wisp.app.ui.component.RichContent(
                        content = messageContent,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        emojiMap = emojiMap,
                        eventRepo = eventRepo,
                        onProfileClick = onProfileClick,
                        onNoteClick = {}
                    )
                } else {
                    Text(
                        text = "Message not available",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                    )
                }
            }
        }
    }
}

// ── Compact notification preview ────────────────────────────────────────

@Composable
private fun CompactNotificationPreview(
    item: FlatNotificationItem,
    eventRepo: EventRepository?,
    resolveGroupMessage: ((groupChatId: String, messageId: String) -> Triple<String?, String?, Map<String, String>>)? = null
) {
    val groupMessageId = if (item.type == NotificationType.REPLY) {
        item.replyEventId ?: item.referencedEventId
    } else {
        item.referencedEventId
    }
    val groupContent = if (item.groupChatId != null && groupMessageId.isNotBlank()) {
        resolveGroupMessage?.invoke(item.groupChatId, groupMessageId)?.first
    } else null

    val directContent = when {
        !groupContent.isNullOrBlank() -> groupContent
        item.type == NotificationType.DM || item.type == NotificationType.DM_REACTION -> item.dmContent
        item.type == NotificationType.DM_ZAP || item.type == NotificationType.PROFILE_ZAP -> item.zapMessage
        item.type == NotificationType.SCRUPLE_TIP && (item.referencedEventId.isBlank() || item.zapMessage.isNotBlank()) -> item.zapMessage
        else -> null
    }

    if (!directContent.isNullOrBlank()) {
        CompactPreviewText(directContent)
        return
    }

    val repo = eventRepo ?: return
    val eventId = when (item.type) {
        NotificationType.REPLY -> if (item.isPrivateReply) {
            item.referencedEventId
        } else {
            item.replyEventId ?: item.referencedEventId
        }
        NotificationType.QUOTE -> item.quoteEventId ?: item.referencedEventId
        else -> item.referencedEventId
    }.takeIf { it.isNotBlank() } ?: return

    val quotedVersion by repo.quotedEventVersion.collectAsState()
    val event = remember(eventId, quotedVersion) { repo.getEvent(eventId) }

    LaunchedEffect(repo, eventId) {
        if (repo.getEvent(eventId) == null) {
            repo.requestQuotedEvent(eventId)
        }
    }

    CompactPreviewText(event?.content)
}

@Composable
private fun CompactPreviewText(content: String?) {
    val previewLine = content
        ?.lineSequence()
        ?.firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return

    Text(
        text = previewLine,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 2.dp)
    )
}

// ── Note Expansion (non-reply types) ────────────────────────────────────

@Composable
private fun NoteExpansion(
    item: FlatNotificationItem,
    params: NotifPostCardParams
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        // For QUOTE: show the quote event (which embeds the quoted note via RichContent)
        // For all others: show the referenced note
        val eventId = when (item.type) {
            NotificationType.QUOTE -> item.quoteEventId ?: item.referencedEventId
            else -> item.referencedEventId
        }
        ReferencedNotePostCard(
            eventId = eventId,
            params = params
        )
    }
}

// ── DM Expansion ──────────────────────────────────────────────────────

@Composable
private fun DmExpansion(
    item: FlatNotificationItem,
    resolveProfile: (String) -> ProfileData?,
    eventRepo: EventRepository? = null,
    inlineDmReplies: List<String> = emptyList(),
    userPubkey: String? = null,
    onSendDm: (String, String) -> Unit = { _, _ -> },
    onUploadMedia: (List<Uri>, onUrl: (String) -> Unit) -> Unit = { _, _ -> },
    onOpenBlossomGallery: (((String) -> Unit) -> Unit)? = null,
    onProfileClick: (String) -> Unit = {},
    onFocused: () -> Unit = {},
    resolvedEmojis: Map<String, String> = emptyMap(),
    onDmReact: (peerPubkey: String, rumorId: String, senderPubkey: String, emoji: String) -> Unit = { _, _, _, _ -> },
    onDmZap: (peerPubkey: String, rumorId: String, senderPubkey: String) -> Unit = { _, _, _ -> },
    isDmZapInProgress: Boolean = false,
    isDmZapAnimating: Boolean = false,
    dmZapSats: Long = 0L,
    mentionQuery: String? = null,
    mentionCandidates: List<MentionCandidate> = emptyList(),
    onMentionDetect: ((TextFieldValue) -> Unit)? = null,
    onMentionSelect: ((MentionCandidate, String, Int) -> TextFieldValue)? = null,
    onMentionClear: (() -> Unit)? = null,
    resolveDisplayName: ((String) -> String?)? = null
) {
    val peerPubkey = item.dmPeerPubkey ?: return
    val rumorId = item.dmRumorId ?: ""
    var showEmojiPicker by remember { mutableStateOf(false) }
    var sentReactionEmoji by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        // Their message bubble — uses RichContent to render image/video URLs
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 68.dp, end = 16.dp)
        ) {
            com.wisp.app.ui.component.RichContent(
                content = item.dmContent ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                eventRepo = eventRepo,
                onProfileClick = onProfileClick,
                onNoteClick = {},
                modifier = Modifier.padding(12.dp)
            )
        }

        // DM action bar — react and zap
        Row(
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 16.dp, top = 2.dp)
        ) {
            IconButton(
                onClick = { showEmojiPicker = true },
                modifier = Modifier.size(36.dp)
            ) {
                if (sentReactionEmoji != null) {
                    Text(text = sentReactionEmoji!!, fontSize = 16.sp)
                } else {
                    Icon(
                        Icons.Outlined.AddReaction,
                        contentDescription = "React",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { if (!isDmZapInProgress) onDmZap(peerPubkey, rumorId, item.actorPubkey) },
                    modifier = Modifier.size(36.dp)
                ) {
                    if (isDmZapInProgress) {
                        LightningAnimation(modifier = Modifier.size(18.dp))
                    } else {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(com.wisp.app.R.drawable.ic_bolt),
                            contentDescription = "Zap",
                            tint = if (dmZapSats > 0) WispThemeColors.zapColor
                                   else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .wrapContentSize(unbounded = true, align = Alignment.Center)
                ) {
                    com.wisp.app.ui.component.ZapBurstEffect(
                        isActive = isDmZapAnimating,
                        modifier = Modifier.size(100.dp)
                    )
                }
            }
            if (dmZapSats > 0 && !isDmZapInProgress) {
                Text(
                    text = com.wisp.app.ui.util.AmountFormatter.formatShort(dmZapSats, LocalContext.current),
                    style = MaterialTheme.typography.labelSmall,
                    color = WispThemeColors.zapColor
                )
            }
        }

        // User's inline DM replies
        val userProfile = com.wisp.app.ui.component.rememberProfile(eventRepo, userPubkey)
            ?: remember(userPubkey) { userPubkey?.let { resolveProfile(it) } }
        inlineDmReplies.forEach { content ->
            InlineSentReply(
                content = content,
                profile = userProfile,
                onProfileClick = onProfileClick,
                onNoteClick = {},
                resolvedEmojis = resolvedEmojis,
                modifier = Modifier.padding(start = 48.dp, top = 4.dp, end = 16.dp)
            )
        }

        // Inline DM composer — with media upload and GIF keyboard support
        InlineReplyComposer(
            onSend = { content -> onSendDm(peerPubkey, content) },
            onUploadMedia = onUploadMedia,
            onOpenBlossomGallery = onOpenBlossomGallery,
            onFocused = onFocused,
            placeholder = stringResource(R.string.placeholder_message),
            resolvedEmojis = resolvedEmojis,
            mentionQuery = mentionQuery,
            mentionCandidates = mentionCandidates,
            onMentionDetect = onMentionDetect,
            onMentionSelect = onMentionSelect,
            onMentionClear = onMentionClear,
            resolveDisplayName = resolveDisplayName,
            modifier = Modifier.padding(start = 48.dp, top = 8.dp, end = 16.dp, bottom = 4.dp)
        )

        // Emoji reaction popup
        if (showEmojiPicker) {
            EmojiReactionPopup(
                onSelect = { emoji ->
                    onDmReact(peerPubkey, rumorId, item.actorPubkey, emoji)
                    sentReactionEmoji = emoji
                    showEmojiPicker = false
                },
                onDismiss = { showEmojiPicker = false }
            )
        }
    }
}

// ── Reply Expansion ────────────────────────────────────────────────────

@Composable
private fun ReplyExpansion(
    item: FlatNotificationItem,
    eventRepo: EventRepository?,
    resolveProfile: (String) -> ProfileData?,
    inlineReplies: List<String>,
    userPubkey: String?,
    postCardParams: NotifPostCardParams?,
    onProfileClick: (String) -> Unit,
    onSendReply: (NostrEvent, String) -> Unit,
    onUploadMedia: (List<Uri>, onUrl: (String) -> Unit) -> Unit = { _, _ -> },
    onOpenBlossomGallery: (((String) -> Unit) -> Unit)? = null,
    onReplyFocused: () -> Unit = {},
    resolvedEmojis: Map<String, String> = emptyMap(),
    mentionQuery: String? = null,
    mentionCandidates: List<MentionCandidate> = emptyList(),
    onMentionDetect: ((TextFieldValue) -> Unit)? = null,
    onMentionSelect: ((MentionCandidate, String, Int) -> TextFieldValue)? = null,
    onMentionClear: (() -> Unit)? = null,
    resolveDisplayName: ((String) -> String?)? = null
) {
    val replyEvent = remember(item.replyEventId) { item.replyEventId?.let { eventRepo?.getEvent(it) } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        // Original note (the note being replied to) — compact bordered card
        if (item.referencedEventId.isNotBlank() && postCardParams != null) {
            Text(
                text = "replying to",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                ReferencedNotePostCard(
                    eventId = item.referencedEventId,
                    params = postCardParams
                )
            }
        }

        // The reply event — full PostCard with action bar
        if (replyEvent != null && postCardParams != null) {
            ReferencedNotePostCard(
                eventId = replyEvent.id,
                params = postCardParams
            )
        }

        // User's inline replies — rendered instantly from content, no event lookup needed
        val userProfile = com.wisp.app.ui.component.rememberProfile(eventRepo, userPubkey)
            ?: remember(userPubkey) { userPubkey?.let { resolveProfile(it) } }
        val sentBlockHeight = remember(inlineReplies.size) {
            if (com.wisp.app.repo.BlockClockRepository.isEnabled()) {
                com.wisp.app.repo.BlockClockRepository.getCachedBlockHeight()
            } else null
        }
        inlineReplies.forEach { content ->
            SentNoteCard(
                content = content,
                profile = userProfile,
                blockHeight = sentBlockHeight,
                eventRepo = postCardParams?.eventRepo,
                onProfileClick = onProfileClick,
                onNoteClick = postCardParams?.onNoteClick ?: {},
                resolvedEmojis = resolvedEmojis
            )
        }

        // Inline reply composer
        if (replyEvent != null) {
            InlineReplyComposer(
                onSend = { content -> onSendReply(replyEvent, content) },
                onUploadMedia = onUploadMedia,
                onOpenBlossomGallery = onOpenBlossomGallery,
                onFocused = onReplyFocused,
                placeholder = stringResource(R.string.reply_placeholder),
                resolvedEmojis = resolvedEmojis,
                mentionQuery = mentionQuery,
                mentionCandidates = mentionCandidates,
                onMentionDetect = onMentionDetect,
                onMentionSelect = onMentionSelect,
                onMentionClear = onMentionClear,
                resolveDisplayName = resolveDisplayName,
                modifier = Modifier.padding(start = 48.dp, top = 8.dp, end = 16.dp, bottom = 4.dp)
            )
        }
    }
}

// ── Referenced Note PostCard ────────────────────────────────────────────

@Composable
private fun ReferencedNotePostCard(
    eventId: String,
    params: NotifPostCardParams,
    relayHints: List<String> = emptyList()
) {
    val eventRepo = params.eventRepo ?: return

    val version by eventRepo.quotedEventVersion.collectAsState()
    val event = remember(eventId, version) { eventRepo.getEvent(eventId) }

    LaunchedEffect(eventId) {
        if (eventRepo.getEvent(eventId) == null) {
            eventRepo.requestQuotedEvent(eventId, relayHints)
        }
    }

    if (event == null) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        return
    }

    val profile = com.wisp.app.ui.component.rememberProfile(eventRepo, event.pubkey)
    val engagementVersion by remember(eventRepo, event.id) {
        eventRepo.engagementVersion(event.id)
    }.collectAsState(initial = 0)
    val likeCount = remember(engagementVersion, event.id) {
        eventRepo.getReactionCount(event.id)
    }
    val replyCount = remember(engagementVersion, event.id) {
        eventRepo.getReplyCount(event.id)
    }
    val zapSats = remember(engagementVersion, event.id) {
        eventRepo.getZapSats(event.id)
    }
    val userEmojis = remember(engagementVersion, event.id, params.userPubkey) {
        params.userPubkey?.let { eventRepo.getUserReactionEmojis(event.id, it) } ?: emptySet()
    }
    val reactionDetails = remember(engagementVersion, event.id) {
        eventRepo.getReactionDetails(event.id)
    }
    val zapDetails = remember(engagementVersion, event.id) {
        eventRepo.getZapDetails(event.id)
    }
    val repostCount = remember(engagementVersion, event.id) {
        eventRepo.getRepostCount(event.id)
    }
    val repostPubkeys = remember(engagementVersion, event.id) {
        eventRepo.getReposterPubkeys(event.id)
    }
    val hasUserReposted = remember(engagementVersion, event.id) {
        eventRepo.hasUserReposted(event.id)
    }
    val hasUserZapped = remember(engagementVersion, event.id) {
        eventRepo.hasUserZapped(event.id)
    }
    val followingAuthor = remember(params.followListSize, event.pubkey) {
        params.isFollowing(event.pubkey)
    }
    val eventReactionEmojiUrls = remember(engagementVersion, event.id) {
        eventRepo.getReactionEmojiUrls(event.id)
    }
    val translationVersion by params.translationRepo?.version?.collectAsState() ?: remember { mutableIntStateOf(0) }
    val translationState = remember(translationVersion, event.id) {
        params.translationRepo?.getState(event.id) ?: com.wisp.app.repo.TranslationState()
    }
    val pollVoteCounts = remember(engagementVersion, event.id) {
        if (event.kind == 1068) eventRepo.getPollVoteCounts(event.id) else emptyMap()
    }
    val pollTotalVotes = remember(engagementVersion, event.id) {
        if (event.kind == 1068) eventRepo.getPollTotalVotes(event.id) else 0
    }
    val userPollVotes = remember(engagementVersion, event.id) {
        if (event.kind == 1068) eventRepo.getUserPollVotes(event.id) else emptyList()
    }
    val zapPollSatsCounts = remember(engagementVersion, event.id) {
        if (event.kind == 6969) eventRepo.getZapPollSatsCounts(event.id) else emptyMap()
    }
    val zapPollTotalSats = remember(engagementVersion, event.id) {
        if (event.kind == 6969) eventRepo.getZapPollTotalSats(event.id) else 0L
    }
    val userZapPollVote = remember(engagementVersion, event.id) {
        if (event.kind == 6969) eventRepo.getUserZapPollVote(event.id) else null
    }

    if (isGalleryEvent(event)) {
        GalleryCard(
            event = event,
            profile = profile,
            onReply = { params.onReply(event) },
            onProfileClick = { params.onProfileClick(event.pubkey) },
            onNavigateToProfile = params.onProfileClick,
            onNoteClick = { params.onNoteClick(event.id) },
            onReact = { emoji -> params.onReact(event, emoji) },
            userReactionEmojis = userEmojis,
            onRepost = { params.onRepost(event) },
            onQuote = { params.onQuote(event) },
            hasUserReposted = hasUserReposted,
            repostCount = repostCount,
            onZap = { params.onZap(event) },
            hasUserZapped = hasUserZapped,
            likeCount = likeCount,
            replyCount = replyCount,
            zapSats = zapSats,
            isZapAnimating = params.isZapAnimating(event.id),
            isZapInProgress = params.isZapInProgress(event.id),
            eventRepo = eventRepo,
            reactionDetails = reactionDetails,
            zapDetails = zapDetails,
            repostDetails = repostPubkeys,
            reactionEmojiUrls = eventReactionEmojiUrls,
            resolvedEmojis = params.resolvedEmojis,
            unicodeEmojis = params.unicodeEmojis,
            onOpenEmojiLibrary = params.onOpenEmojiLibrary,
            onNavigateToProfileFromDetails = params.onProfileClick,
            onFollowAuthor = { params.onFollowToggle(event.pubkey) },
            onBlockAuthor = { params.onBlockUser(event.pubkey) },
            isFollowingAuthor = followingAuthor,
            isOwnEvent = event.pubkey == params.userPubkey,
            nip05Repo = params.nip05Repo,
            onAddToList = { params.onAddToList(event.id) },
            isInList = params.isInList(event.id),
            onQuotedNoteClick = params.onNoteClick,
            noteActions = run {
                val p = params
                if (p.onPayInvoice != null || p.onGroupRoom != null || p.fetchGroupPreview != null || p.onAddEmojiSet != null || p.onOpenEmojiLibrary != null) {
                    com.wisp.app.ui.component.NoteActions(
                        onPayInvoice = p.onPayInvoice,
                        onGroupRoom = p.onGroupRoom,
                        fetchGroupPreview = p.fetchGroupPreview,
                        onAddEmojiSet = p.onAddEmojiSet,
                        onRemoveEmojiSet = p.onRemoveEmojiSet,
                        isEmojiSetAdded = p.isEmojiSetAdded,
                        onPollVote = p.onPollVote,
                        nip05Repo = p.nip05Repo,
                        resolvedEmojisProvider = { p.resolvedEmojis },
                        unicodeEmojisProvider = { p.unicodeEmojis },
                        onOpenEmojiLibrary = p.onOpenEmojiLibrary
                    )
                } else null
            },
            showDivider = false
        )
    } else {
        PostCard(
            event = event,
            profile = profile,
            onReply = { params.onReply(event) },
            onProfileClick = { params.onProfileClick(event.pubkey) },
            onNavigateToProfile = params.onProfileClick,
            onNoteClick = { params.onNoteClick(event.id) },
            onReact = { emoji -> params.onReact(event, emoji) },
            userReactionEmojis = userEmojis,
            onRepost = { params.onRepost(event) },
            onQuote = { params.onQuote(event) },
            hasUserReposted = hasUserReposted,
            repostCount = repostCount,
            onZap = { params.onZap(event) },
            hasUserZapped = hasUserZapped,
            likeCount = likeCount,
            replyCount = replyCount,
            zapSats = zapSats,
            isZapAnimating = params.isZapAnimating(event.id),
            isZapInProgress = params.isZapInProgress(event.id),
            eventRepo = eventRepo,
            reactionDetails = reactionDetails,
            zapDetails = zapDetails,
            repostDetails = repostPubkeys,
            reactionEmojiUrls = eventReactionEmojiUrls,
            resolvedEmojis = params.resolvedEmojis,
            unicodeEmojis = params.unicodeEmojis,
            onOpenEmojiLibrary = params.onOpenEmojiLibrary,
            onNavigateToProfileFromDetails = params.onProfileClick,
            onFollowAuthor = { params.onFollowToggle(event.pubkey) },
            onBlockAuthor = { params.onBlockUser(event.pubkey) },
            onMuteThread = {
                val rootId = when (event.kind) {
                    1 -> Nip10.getRootId(event) ?: Nip10.getReplyTarget(event) ?: event.id
                    7, 6 -> {
                        val refId = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
                        if (refId != null) {
                            val ref = params.eventRepo?.getEvent(refId)
                            if (ref != null) Nip10.getRootId(ref) ?: refId else refId
                        } else event.id
                    }
                    9735 -> {
                        val refId = event.tags.firstOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
                        if (refId != null) {
                            val ref = params.eventRepo?.getEvent(refId)
                            if (ref != null) Nip10.getRootId(ref) ?: refId else refId
                        } else event.id
                    }
                    else -> Nip10.getRootId(event) ?: event.id
                }
                params.onMuteThread(rootId)
            },
            isFollowingAuthor = followingAuthor,
            isOwnEvent = event.pubkey == params.userPubkey,
            nip05Repo = params.nip05Repo,
            onAddToList = { params.onAddToList(event.id) },
            isInList = params.isInList(event.id),
            onQuotedNoteClick = params.onNoteClick,
            translationState = translationState,
            onTranslate = { params.translationRepo?.translate(event.id, event.content) },
            autoTranslate = params.autoTranslate,
            pollVoteCounts = pollVoteCounts,
            pollTotalVotes = pollTotalVotes,
            userPollVotes = userPollVotes,
            onPollVote = { optionIds -> params.onPollVote(event.id, optionIds) },
            zapPollSatsCounts = zapPollSatsCounts,
            zapPollTotalSats = zapPollTotalSats,
            userZapPollVote = userZapPollVote,
            onZapPollVote = { idx -> params.onZapPollVote(event.id, idx) },
            noteActions = run {
                val p = params
                if (p.onPayInvoice != null || p.onGroupRoom != null || p.fetchGroupPreview != null || p.onAddEmojiSet != null || p.onOpenEmojiLibrary != null) {
                    com.wisp.app.ui.component.NoteActions(
                        onPayInvoice = p.onPayInvoice,
                        onGroupRoom = p.onGroupRoom,
                        fetchGroupPreview = p.fetchGroupPreview,
                        onAddEmojiSet = p.onAddEmojiSet,
                        onRemoveEmojiSet = p.onRemoveEmojiSet,
                        isEmojiSetAdded = p.isEmojiSetAdded,
                        onPollVote = p.onPollVote,
                        nip05Repo = p.nip05Repo,
                        resolvedEmojisProvider = { p.resolvedEmojis },
                        unicodeEmojisProvider = { p.unicodeEmojis },
                        onOpenEmojiLibrary = p.onOpenEmojiLibrary
                    )
                } else null
            },
            showDivider = false
        )
    }
}

// ── PostCard params holder ─────────────────────────────────────────────

private data class NotifPostCardParams(
    val eventRepo: EventRepository?,
    val userPubkey: String?,
    val followListSize: Int = 0,
    val resolvedEmojis: Map<String, String> = emptyMap(),
    val unicodeEmojis: List<String> = emptyList(),
    val onOpenEmojiLibrary: (() -> Unit)? = null,
    val isFollowing: (String) -> Boolean,
    val onNoteClick: (String) -> Unit,
    val onProfileClick: (String) -> Unit,
    val onReply: (NostrEvent) -> Unit,
    val onReact: (NostrEvent, String) -> Unit,
    val onRepost: (NostrEvent) -> Unit,
    val onQuote: (NostrEvent) -> Unit,
    val onZap: (NostrEvent) -> Unit,
    val onFollowToggle: (String) -> Unit,
    val onBlockUser: (String) -> Unit,
    val onMuteThread: (String) -> Unit = {},
    val onAddToList: (String) -> Unit,
    val nip05Repo: Nip05Repository?,
    val isZapAnimating: (String) -> Boolean,
    val isZapInProgress: (String) -> Boolean,
    val isInList: (String) -> Boolean,
    val translationRepo: TranslationRepository? = null,
    val autoTranslate: Boolean = false,
    val onPollVote: (String, List<String>) -> Unit = { _, _ -> },
    val onZapPollVote: (String, Int) -> Unit = { _, _ -> },
    val onPayInvoice: (suspend (String) -> Boolean)? = null,
    val onGroupRoom: ((String, String) -> Unit)? = null,
    val fetchGroupPreview: (suspend (String, String) -> com.wisp.app.repo.GroupPreview?)? = null,
    val onAddEmojiSet: ((String, String) -> Unit)? = null,
    val onRemoveEmojiSet: ((String, String) -> Unit)? = null,
    val isEmojiSetAdded: ((String, String) -> Boolean)? = null
)

// ── Inline Sent Reply ──────────────────────────────────────────────────

@Composable
private fun InlineSentReply(
    content: String,
    profile: ProfileData?,
    eventRepo: EventRepository? = null,
    onProfileClick: (String) -> Unit,
    onNoteClick: (String) -> Unit,
    resolvedEmojis: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        ProfilePicture(
            url = profile?.picture,
            size = 28
        )
        Spacer(Modifier.width(6.dp))
        com.wisp.app.ui.component.RichContent(
            content = content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            emojiMap = resolvedEmojis,
            eventRepo = eventRepo,
            onProfileClick = onProfileClick,
            onNoteClick = onNoteClick,
            modifier = Modifier.weight(1f)
        )
    }
}

// ── Sent Note Card ─────────────────────────────────────────────────────

@Composable
private fun SentNoteCard(
    content: String,
    profile: ProfileData?,
    blockHeight: Long? = null,
    eventRepo: EventRepository? = null,
    onProfileClick: (String) -> Unit = {},
    onNoteClick: (String) -> Unit = {},
    resolvedEmojis: Map<String, String> = emptyMap()
) {
    val displayName = profile?.displayString ?: "You"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfilePicture(url = profile?.picture)
            Spacer(Modifier.width(10.dp))
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (blockHeight != null) {
                    "now \u00B7 ${com.wisp.app.repo.BlockClockRepository.formatBlockHeight(blockHeight)}"
                } else {
                    "now"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        com.wisp.app.ui.component.RichContent(
            content = content,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            emojiMap = resolvedEmojis,
            eventRepo = eventRepo,
            onProfileClick = onProfileClick,
            onNoteClick = onNoteClick
        )
    }
}

// ── Inline Reply Composer ──────────────────────────────────────────────

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun InlineReplyComposer(
    onSend: (String) -> Unit,
    onUploadMedia: ((List<Uri>, onUrl: (String) -> Unit) -> Unit)? = null,
    onOpenBlossomGallery: (((String) -> Unit) -> Unit)? = null,
    onFocused: () -> Unit = {},
    placeholder: String = "Reply...",
    resolvedEmojis: Map<String, String> = emptyMap(),
    mentionQuery: String? = null,
    mentionCandidates: List<MentionCandidate> = emptyList(),
    onMentionDetect: ((TextFieldValue) -> Unit)? = null,
    onMentionSelect: ((MentionCandidate, String, Int) -> TextFieldValue)? = null,
    onMentionClear: (() -> Unit)? = null,
    resolveDisplayName: ((String) -> String?)? = null,
    modifier: Modifier = Modifier
) {
    val textFieldState = remember { TextFieldState() }

    // TextFieldValue mirror for cursor-aware emoji/mention autocomplete
    var replyTfv by remember { mutableStateOf(TextFieldValue()) }
    LaunchedEffect(textFieldState) {
        snapshotFlow {
            textFieldState.text.toString() to textFieldState.selection
        }.collect { (text, selection) ->
            val tfv = TextFieldValue(text, selection)
            replyTfv = tfv
            onMentionDetect?.invoke(tfv)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty() && onUploadMedia != null) {
            onUploadMedia(uris) { url ->
                textFieldState.edit {
                    val current = toString()
                    val newText = if (current.isBlank()) url else "$current\n$url"
                    replace(0, length, newText)
                }
            }
        }
    }

    Column(modifier = modifier) {
        // Mention autocomplete dropdown
        if (onMentionSelect != null) {
            AnimatedVisibility(
                visible = mentionQuery != null && mentionCandidates.isNotEmpty(),
                enter = fadeIn() + slideInVertically(),
                exit = fadeOut() + slideOutVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    tonalElevation = 3.dp,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .padding(bottom = 4.dp)
                ) {
                    LazyColumn {
                        items(mentionCandidates, key = { it.profile.pubkey }) { candidate ->
                            MentionCandidateRow(
                                candidate = candidate,
                                onClick = {
                                    val result = onMentionSelect(
                                        candidate,
                                        textFieldState.text.toString(),
                                        textFieldState.selection.start
                                    )
                                    textFieldState.edit {
                                        replace(0, length, result.text)
                                        selection = result.selection
                                    }
                                    replyTfv = result
                                }
                            )
                        }
                    }
                }
            }
        }

        // Emoji shortcode autocomplete
        val replyEmojiState = remember(replyTfv) { detectEmojiAutocomplete(replyTfv) }
        if (replyEmojiState != null && mentionQuery == null) {
            EmojiShortcodePopup(
                query = replyEmojiState.query,
                resolvedEmojis = resolvedEmojis,
                onSelect = { shortcode ->
                    val newTfv = insertEmojiShortcode(replyTfv, replyEmojiState.triggerIndex, shortcode)
                    textFieldState.edit {
                        replace(0, length, newTfv.text)
                        selection = newTfv.selection
                    }
                    replyTfv = newTfv
                }
            )
        }

    var showReplyEmotePicker by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onUploadMedia != null) {
            IconButton(
                onClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Outlined.Image,
                    contentDescription = "Add media",
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onOpenBlossomGallery != null) {
                IconButton(
                    onClick = {
                        onOpenBlossomGallery { url ->
                            textFieldState.edit {
                                val current = toString()
                                val newText = if (current.isBlank()) url else "$current\n$url"
                                replace(0, length, newText)
                            }
                        }
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Outlined.Cloud,
                        contentDescription = "Blossom library",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        Box {
            IconButton(
                onClick = { showReplyEmotePicker = true },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Outlined.SentimentSatisfied,
                    contentDescription = stringResource(R.string.cd_insert_emoji),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (showReplyEmotePicker) {
                StandardLiveChatEmotePopup(
                    resolvedEmojis = resolvedEmojis,
                    onSelect = { emoji ->
                        val current = textFieldState.text.toString()
                        val start = textFieldState.selection.start.coerceIn(0, current.length)
                        val end = textFieldState.selection.end.coerceIn(start, current.length)
                        val needsLeadingSpace = start > 0 && !current[start - 1].isWhitespace()
                        val insert = (if (needsLeadingSpace) " " else "") + emoji + " "
                        val updated = current.substring(0, start) + insert + current.substring(end)
                        val nextCursor = start + insert.length
                        textFieldState.edit {
                            replace(0, length, updated)
                            selection = TextRange(nextCursor)
                        }
                        replyTfv = TextFieldValue(updated, TextRange(nextCursor))
                        showReplyEmotePicker = false
                    },
                    onDismiss = { showReplyEmotePicker = false }
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        var fieldModifier = Modifier
            .weight(1f)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .background(
                MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(20.dp)
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
        if (onUploadMedia != null) {
            fieldModifier = fieldModifier.contentReceiver(object : ReceiveContentListener {
                override fun onReceive(
                    transferableContent: TransferableContent
                ): TransferableContent? {
                    if (!transferableContent.hasMediaType(MediaType.Image)) {
                        return transferableContent
                    }
                    val clipData = transferableContent.clipEntry.clipData
                    val uris = (0 until clipData.itemCount)
                        .mapNotNull { i -> clipData.getItemAt(i).uri }
                    if (uris.isNotEmpty()) {
                        onUploadMedia(uris) { url ->
                            textFieldState.edit {
                                val current = toString()
                                val newText = if (current.isBlank()) url else "$current\n$url"
                                replace(0, length, newText)
                            }
                        }
                    }
                    return transferableContent.consume { item -> item.uri != null }
                }
            })
        }
        val replyOutputTransformation = remember(resolvedEmojis, resolveDisplayName) {
            com.wisp.app.ui.component.MentionOutputTransformation(
                resolveDisplayName = resolveDisplayName ?: { null },
                resolvedEmojis = resolvedEmojis
            )
        }
        BasicTextField(
            state = textFieldState,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = fieldModifier,
            outputTransformation = replyOutputTransformation,
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences
            ),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface
            ),
            decorator = { innerTextField ->
                Box {
                    if (textFieldState.text.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    innerTextField()
                }
            }
        )
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .clickable {
                    val trimmed = textFieldState.text.toString().trim()
                    if (trimmed.isNotEmpty()) {
                        onSend(trimmed)
                        textFieldState.edit { replace(0, length, "") }
                        onMentionClear?.invoke()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.cd_send_reply),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
    }
}

@Composable
private fun MentionCandidateRow(
    candidate: MentionCandidate,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfilePicture(
            url = candidate.profile.picture,
            size = 32,
            showFollowBadge = candidate.isContact
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = candidate.profile.displayString,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                maxLines = 1
            )
            val subtitle = candidate.profile.name?.let { "@$it" }
                ?: candidate.profile.nip05
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ScrupleTipRedeemRow(
    amountGrains: Long,
    isClaiming: Boolean,
    canRedeem: Boolean,
    onRedeem: () -> Unit
) {
    if (!isClaiming && !canRedeem) return
    Spacer(Modifier.height(6.dp))
    if (isClaiming) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = com.wisp.app.ui.component.ScrupleTipGreen
            )
            Text(
                text = "Redeeming…",
                style = MaterialTheme.typography.labelMedium,
                color = com.wisp.app.ui.component.ScrupleTipGreen
            )
        }
    } else {
        val label = if (amountGrains > 0L) {
            "Redeem ${com.wisp.app.repo.scruple.formatGrains(amountGrains)} to wallet"
        } else {
            "Redeem to wallet"
        }
        Surface(
            onClick = onRedeem,
            shape = RoundedCornerShape(8.dp),
            color = com.wisp.app.ui.component.ScrupleTipGreen.copy(alpha = 0.16f)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(com.wisp.app.R.drawable.ic_scruple_symbol),
                    contentDescription = null,
                    tint = com.wisp.app.ui.component.ScrupleTipGreen,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = com.wisp.app.ui.component.ScrupleTipGreen,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NotificationTypeIcon(item: FlatNotificationItem, showSats: Boolean = false) {
    val iconSize = 28.dp
    if (item.type == NotificationType.SCRUPLE_TIP) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                painter = androidx.compose.ui.res.painterResource(com.wisp.app.R.drawable.ic_scruple_symbol),
                contentDescription = "Scruple eCash tip",
                modifier = Modifier.size(iconSize - 5.dp),
                tint = com.wisp.app.ui.component.ScrupleTipGreen
            )
            if (showSats && item.scrupleGrains > 0L) {
                Text(
                    text = com.wisp.app.repo.scruple.formatGrainsCompact(item.scrupleGrains),
                    style = MaterialTheme.typography.labelSmall,
                    color = com.wisp.app.ui.component.ScrupleTipGreen,
                    maxLines = 1
                )
            }
        }
        return
    }
    if (item.type == NotificationType.ZAP || item.type == NotificationType.DM_ZAP || item.type == NotificationType.PROFILE_ZAP) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                painter = androidx.compose.ui.res.painterResource(com.wisp.app.R.drawable.ic_bolt),
                contentDescription = stringResource(R.string.cd_send_zap),
                modifier = Modifier.size(iconSize - 4.dp),
                tint = WispThemeColors.zapColor
            )
            // Use totalZapSats so the bolt-icon label reflects the combined
            // amount across every merged duplicate from the same actor on
            // the same note, not just the primary zap.
            val displaySats = item.totalZapSats
            if (showSats && displaySats > 0) {
                Text(
                    text = com.wisp.app.ui.util.AmountFormatter.formatShort(displaySats, LocalContext.current),
                    style = MaterialTheme.typography.labelSmall,
                    color = WispThemeColors.zapColor,
                    maxLines = 1
                )
            }
        }
        return
    }
    when (item.type) {
        NotificationType.REACTION -> {
            if (item.emoji != null) {
                val shortcode = Nip30.shortcodeRegex.matchEntire(item.emoji)?.groupValues?.get(1)
                if (item.emojiUrl != null) {
                    AsyncImage(
                        model = item.emojiUrl,
                        contentDescription = shortcode ?: item.emoji,
                        modifier = Modifier.size(iconSize)
                    )
                } else {
                    val displayEmoji = if (item.emoji == "+") "\u2764\uFE0F" else item.emoji
                    if (shortcode == null) {
                        Text(
                            text = displayEmoji,
                            fontSize = 22.sp
                        )
                    } else {
                        Icon(
                            Icons.Outlined.FavoriteBorder,
                            contentDescription = stringResource(R.string.cd_reaction),
                            modifier = Modifier.size(iconSize),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            } else {
                Icon(
                    Icons.Outlined.FavoriteBorder,
                    contentDescription = "Reaction",
                    modifier = Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
        NotificationType.ZAP -> { /* handled above */ }
        NotificationType.REPOST -> {
            Icon(
                Icons.Outlined.Repeat,
                contentDescription = stringResource(R.string.cd_repost),
                modifier = Modifier.size(iconSize),
                tint = WispThemeColors.repostColor
            )
        }
        NotificationType.REPLY -> {
            Icon(
                Icons.Outlined.ChatBubbleOutline,
                contentDescription = stringResource(R.string.cd_reply),
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        NotificationType.QUOTE -> {
            Icon(
                Icons.Outlined.FormatQuote,
                contentDescription = "Quoted",
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        NotificationType.MENTION -> {
            Icon(
                Icons.Outlined.AlternateEmail,
                contentDescription = stringResource(R.string.cd_mention),
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        NotificationType.DM -> {
            Icon(
                Icons.Outlined.MailOutline,
                contentDescription = "DM",
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        NotificationType.DM_REACTION -> {
            // Show the emoji directly if short enough, otherwise use a heart icon
            val emoji = item.emoji
            if (!emoji.isNullOrBlank() && emoji.length <= 4) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.size(iconSize),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Text(emoji, style = MaterialTheme.typography.titleMedium)
                }
            } else {
                Icon(
                    Icons.Outlined.Favorite,
                    contentDescription = "DM Reaction",
                    modifier = Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        NotificationType.VOTE -> {
            Icon(
                Icons.Outlined.BarChart,
                contentDescription = stringResource(R.string.cd_vote),
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        NotificationType.DM_ZAP -> {} // handled by early-return above
        NotificationType.PROFILE_ZAP -> {} // handled by early-return above
        NotificationType.SCRUPLE_TIP -> {} // handled by early-return above
    }
}

private fun actionText(item: FlatNotificationItem): String = when (item.type) {
    NotificationType.REACTION -> "reacted"
    NotificationType.ZAP -> "zapped"
    NotificationType.SCRUPLE_TIP -> if (item.referencedEventId.isNotBlank()) "tipped with Scruple" else "tipped your profile with Scruple"
    NotificationType.REPOST -> "reposted"
    NotificationType.REPLY -> "replied"
    NotificationType.QUOTE -> "quoted"
    NotificationType.MENTION -> "mentioned you"
    NotificationType.VOTE -> "voted"
    NotificationType.DM -> "messaged you"
    NotificationType.DM_REACTION -> "reacted to your message"
    NotificationType.DM_ZAP -> "zapped your message"
    NotificationType.PROFILE_ZAP -> "zapped your profile"
}

// ── Daily Summary Bar ──────────────────────────────────────────────────

@Composable
private fun metricAccentColor(filter: NotificationFilter): Color {
    val isLight = MaterialTheme.colorScheme.isLight
    return when (filter) {
        NotificationFilter.REPLIES -> if (isLight) Color(0xFF0369A1) else Color(0xFF38BDF8)
        NotificationFilter.REACTIONS -> if (isLight) Color(0xFFBE123C) else Color(0xFFFB7185)
        NotificationFilter.ZAPS -> if (isLight) Color(0xFFC2410C) else Color(0xFFFF9800)
        NotificationFilter.REPOSTS -> if (isLight) Color(0xFF047857) else Color(0xFF34D399)
        NotificationFilter.MENTIONS -> if (isLight) Color(0xFF6D28D9) else Color(0xFFA78BFA)
        NotificationFilter.DMS -> if (isLight) Color(0xFF0F766E) else Color(0xFF2DD4BF)
        NotificationFilter.VOTES -> if (isLight) Color(0xFFB45309) else Color(0xFFFBBF24)
    }
}

private fun metricDrawableRes(filter: NotificationFilter): Int = when (filter) {
    NotificationFilter.REPLIES -> R.drawable.ic_notif_reply
    NotificationFilter.REACTIONS -> R.drawable.ic_notif_reaction
    NotificationFilter.ZAPS -> R.drawable.ic_notif_zap
    NotificationFilter.REPOSTS -> R.drawable.ic_notif_repost
    NotificationFilter.MENTIONS -> R.drawable.ic_notif_mention
    NotificationFilter.DMS -> R.drawable.ic_notif_dm
    NotificationFilter.VOTES -> R.drawable.ic_notif_reply
}

private val SUMMARY_FILTER_ORDER: List<NotificationFilter> = listOf(
    NotificationFilter.REPLIES,
    NotificationFilter.REACTIONS,
    NotificationFilter.ZAPS,
    NotificationFilter.REPOSTS,
    NotificationFilter.MENTIONS,
    NotificationFilter.DMS
)

@Composable
private fun DailySummaryBar(
    summary: NotificationSummary,
    timeframe: NotificationTimeframe,
    onTimeframeSelect: (NotificationTimeframe) -> Unit,
    selectedFilters: Set<NotificationFilter> = emptySet(),
    onFilterToggle: (NotificationFilter) -> Unit = {}
) {
    val hasSelection = selectedFilters.isNotEmpty()
    var showTimeframeMenu by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { showTimeframeMenu = true }
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = timeframe.label,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Select timeframe",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = showTimeframeMenu,
                    onDismissRequest = { showTimeframeMenu = false },
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    NotificationTimeframe.entries.forEach { tf ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    tf.label,
                                    fontWeight = if (tf == timeframe) FontWeight.Bold else FontWeight.Normal,
                                    color = if (tf == timeframe) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = {
                                showTimeframeMenu = false
                                onTimeframeSelect(tf)
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(34.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            )
            Spacer(Modifier.width(4.dp))

            val zapCtx = LocalContext.current
            val zapLabel = com.wisp.app.ui.util.AmountFormatter.formatShort(summary.zapSats, zapCtx)

            SummaryMetricCell(
                iconRes = R.drawable.ic_notif_reply,
                value = summary.replyCount.toString(),
                accent = metricAccentColor(NotificationFilter.REPLIES),
                active = NotificationFilter.REPLIES in selectedFilters,
                dimmed = hasSelection && NotificationFilter.REPLIES !in selectedFilters,
                onClick = { onFilterToggle(NotificationFilter.REPLIES) },
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                iconRes = R.drawable.ic_notif_reaction,
                value = summary.reactionCount.toString(),
                accent = metricAccentColor(NotificationFilter.REACTIONS),
                active = NotificationFilter.REACTIONS in selectedFilters,
                dimmed = hasSelection && NotificationFilter.REACTIONS !in selectedFilters,
                onClick = { onFilterToggle(NotificationFilter.REACTIONS) },
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                iconRes = R.drawable.ic_notif_zap,
                value = zapLabel,
                accent = metricAccentColor(NotificationFilter.ZAPS),
                active = NotificationFilter.ZAPS in selectedFilters,
                dimmed = hasSelection && NotificationFilter.ZAPS !in selectedFilters,
                onClick = { onFilterToggle(NotificationFilter.ZAPS) },
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                iconRes = R.drawable.ic_notif_repost,
                value = summary.repostCount.toString(),
                accent = metricAccentColor(NotificationFilter.REPOSTS),
                active = NotificationFilter.REPOSTS in selectedFilters,
                dimmed = hasSelection && NotificationFilter.REPOSTS !in selectedFilters,
                onClick = { onFilterToggle(NotificationFilter.REPOSTS) },
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                iconRes = R.drawable.ic_notif_mention,
                value = (summary.mentionCount + summary.quoteCount).toString(),
                accent = metricAccentColor(NotificationFilter.MENTIONS),
                active = NotificationFilter.MENTIONS in selectedFilters,
                dimmed = hasSelection && NotificationFilter.MENTIONS !in selectedFilters,
                onClick = { onFilterToggle(NotificationFilter.MENTIONS) },
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                iconRes = R.drawable.ic_notif_dm,
                value = summary.dmCount.toString(),
                accent = metricAccentColor(NotificationFilter.DMS),
                active = NotificationFilter.DMS in selectedFilters,
                dimmed = hasSelection && NotificationFilter.DMS !in selectedFilters,
                onClick = { onFilterToggle(NotificationFilter.DMS) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SummaryMetricCell(
    iconRes: Int,
    value: String,
    accent: Color,
    active: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .then(
                if (active) Modifier
                    .background(accent.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                    .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                else Modifier
            )
            .alpha(if (dimmed && !active) 0.42f else 1f)
            .padding(vertical = 5.dp, horizontal = 2.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = if (active) accent else MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

/**
 * Multi-series 10-second activity chart: plots every currently toggled-on
 * notification metric together on one canvas in its own accent color with a compact legend.
 * When mixing ZAPS (sats) with count metrics, normalizes per-series so high sat totals never
 * flatten replies/reactions/reposts/mentions/DMs.
 */
@Composable
private fun NotificationActivityChartCard(
    activeFilters: List<NotificationFilter>,
    timeframe: NotificationTimeframe,
    seriesMap: Map<NotificationFilter, List<NotificationChartPoint>>,
    onDismiss: () -> Unit
) {
    if (activeFilters.isEmpty()) return
    val ctx = LocalContext.current
    val primaryAccent = if (activeFilters.size == 1) {
        metricAccentColor(activeFilters.first())
    } else {
        MaterialTheme.colorScheme.primary
    }
    val seriesColors = activeFilters.associateWith { metricAccentColor(it) }
    val firstPoints = seriesMap[activeFilters.first()].orEmpty()
    val hasMixedUnits = NotificationFilter.ZAPS in activeFilters && activeFilters.size > 1
    val sharedMaxCount = if (!hasMixedUnits) {
        activeFilters.maxOfOrNull { f -> seriesMap[f]?.maxOfOrNull { it.value } ?: 0L }?.coerceAtLeast(1L) ?: 1L
    } else 1L

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = timeframe.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    activeFilters.take(6).forEach { f ->
                        val pts = seriesMap[f].orEmpty()
                        val total = pts.sumOf { it.value }
                        val valueStr = if (f == NotificationFilter.ZAPS) {
                            com.wisp.app.ui.util.AmountFormatter.formatShort(total, ctx)
                        } else total.toString()
                        val col = seriesColors[f] ?: primaryAccent
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(col)
                            )
                            Text(
                                text = valueStr,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = col,
                                maxLines = 1
                            )
                        }
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.btn_cancel),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp)
            ) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f || firstPoints.isEmpty()) return@Canvas

                listOf(0.25f, 0.55f, 0.88f).forEach { frac ->
                    val y = h * frac
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                val baseline = h - 4.dp.toPx()
                val usableH = (baseline - 8.dp.toPx()).coerceAtLeast(4f)
                val isSingle = activeFilters.size == 1

                activeFilters.forEach { f ->
                    val pts = seriesMap[f].orEmpty()
                    if (pts.isEmpty()) return@forEach
                    val accent = seriesColors[f] ?: primaryAccent
                    val seriesPeak = pts.maxOfOrNull { it.value } ?: 0L
                    val maxVal = if (hasMixedUnits) seriesPeak.coerceAtLeast(1L).toFloat()
                    else sharedMaxCount.toFloat()
                    val slotW = w / pts.size
                    val barW = (slotW * 0.52f).coerceAtLeast(3.dp.toPx())
                    val linePath = Path()
                    val fillPath = Path()

                    pts.forEachIndexed { i, pt ->
                        val frac = if (seriesPeak > 0L) pt.value.toFloat() / maxVal else 0f
                        val barH = if (pt.value > 0L) (frac * usableH).coerceAtLeast(3.dp.toPx()) else 0f
                        val cx = slotW * i + slotW / 2f
                        val topY = baseline - barH
                        if (isSingle && barH > 0f) {
                            drawRoundRect(
                                color = accent.copy(alpha = 0.28f),
                                topLeft = Offset(cx - barW / 2f, topY),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            )
                        }
                        if (i == 0) {
                            linePath.moveTo(cx, topY)
                            fillPath.moveTo(cx, baseline)
                            fillPath.lineTo(cx, topY)
                        } else {
                            linePath.lineTo(cx, topY)
                            fillPath.lineTo(cx, topY)
                        }
                        if (i == pts.lastIndex) {
                            fillPath.lineTo(cx, baseline)
                            fillPath.close()
                        }
                    }

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                accent.copy(alpha = if (isSingle) 0.24f else 0.12f),
                                accent.copy(alpha = 0.01f)
                            )
                        )
                    )
                    drawPath(
                        path = linePath,
                        color = accent,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )

                    pts.forEachIndexed { i, pt ->
                        if (pt.value > 0L) {
                            val cx = slotW * i + slotW / 2f
                            val topY = baseline - (pt.value.toFloat() / maxVal) * usableH
                            drawCircle(
                                color = accent,
                                radius = if (pt.value == seriesPeak) 3.2.dp.toPx() else 2.0.dp.toPx(),
                                center = Offset(cx, topY)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                firstPoints.filter { it.label.isNotEmpty() }.forEach { pt ->
                    Text(
                        text = pt.label,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// ── Formatters ─────────────────────────────────────────────────────────

private fun formatSatsCompact(sats: Long): String = when {
    sats >= 1_000_000 -> "${sats / 1_000_000}M"
    sats >= 1_000 -> "${sats / 1_000}K"
    else -> sats.toString()
}

private val notifDateTimeFormat = SimpleDateFormat("MMM d, HH:mm", Locale.US)
private val notifDateTimeYearFormat = SimpleDateFormat("MMM d, yyyy", Locale.US)

private fun formatNotifTimestamp(epoch: Long): String {
    if (epoch == 0L) return ""
    val now = System.currentTimeMillis()
    val millis = epoch * 1000
    val diff = now - millis

    if (diff < 0) return notifDateTimeFormat.format(Date(millis))

    val seconds = diff / 1000
    val minutes = seconds / 60
    val hours = minutes / 60

    if (seconds < 60) return "${seconds}s"
    if (minutes < 60) return "${minutes}m"
    if (hours < 24) return "${hours}h"

    val days = diff / (24 * 60 * 60 * 1000L)
    if (days < 7) return "${days}d"

    val date = Date(millis)
    val cal = java.util.Calendar.getInstance()
    val currentYear = cal.get(java.util.Calendar.YEAR)
    cal.time = date
    val dateYear = cal.get(java.util.Calendar.YEAR)

    return if (dateYear != currentYear) {
        notifDateTimeYearFormat.format(date)
    } else {
        notifDateTimeFormat.format(date)
    }
}
