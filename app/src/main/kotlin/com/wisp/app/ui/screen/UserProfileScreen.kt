package com.wisp.app.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FormatListBulleted
import com.wisp.app.ui.util.LocalFavoriteAuthorActions
import com.wisp.app.ui.component.InlineSearchAccordionBar
import com.wisp.app.ui.component.SearchActionButton
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface

import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import com.wisp.app.nostr.Nip30
import com.wisp.app.nostr.toNpub
import com.wisp.app.ui.component.Nip05Badge
import com.wisp.app.ui.component.RichContent
import com.wisp.app.ui.component.parseImetaTags
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wisp.app.R
import com.wisp.app.nostr.FollowSet
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.LiveStream
import com.wisp.app.repo.Nip05Repository
import com.wisp.app.repo.Nip05Status
import com.wisp.app.repo.RelayInfoRepository
import com.wisp.app.repo.TranslationRepository
import com.wisp.app.ui.component.FollowButton
import com.wisp.app.ui.component.ContentSegment
import com.wisp.app.ui.component.FullScreenImageViewer
import com.wisp.app.ui.component.GalleryCard
import com.wisp.app.ui.component.isGalleryEvent
import com.wisp.app.ui.component.PostCard
import com.wisp.app.ui.component.parseContent
import com.wisp.app.ui.component.parseImetaTags
import com.wisp.app.ui.component.ProfileQrSheet
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.ui.component.RichContent
import com.wisp.app.ui.component.ZapDialog
import com.wisp.app.ui.util.LocalCanSign
import com.wisp.app.viewmodel.ProfileFeedEntry
import com.wisp.app.viewmodel.ProfileSortMode
import com.wisp.app.viewmodel.UserProfileViewModel
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private sealed class ProfileZapStatus {
    object Idle : ProfileZapStatus()
    data class InProgress(val msats: Long) : ProfileZapStatus()
    data class Success(val sats: Long) : ProfileZapStatus()
    data class Failure(val message: String) : ProfileZapStatus()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun UserProfileScreen(
    viewModel: UserProfileViewModel,
    contactRepo: ContactRepository,
    relayPool: RelayPool,
    onBack: () -> Unit,
    onReply: (NostrEvent) -> Unit = {},
    onRepost: (NostrEvent) -> Unit = {},
    onQuote: (NostrEvent) -> Unit = {},
    eventRepo: EventRepository? = null,
    onNavigateToProfile: ((String) -> Unit)? = null,
    onToggleFollow: ((String) -> Unit)? = null,
    isOwnProfile: Boolean = false,
    onEditProfile: () -> Unit = {},
    isBlocked: Boolean = false,
    onBlockUser: (() -> Unit)? = null,
    onUnblockUser: (() -> Unit)? = null,
    onNoteClick: (NostrEvent) -> Unit = {},
    onQuotedNoteClick: ((String) -> Unit)? = null,
    onReact: (NostrEvent, String) -> Unit = { _, _ -> },
    onZap: (NostrEvent, Long, String, Boolean, Boolean) -> Unit = { _, _, _, _, _ -> },
    userPubkey: String? = null,
    isWalletConnected: Boolean = false,
    onWallet: () -> Unit = {},
    zapSuccess: SharedFlow<String>? = null,
    zapError: SharedFlow<String>? = null,
    zapInProgressIds: Set<String> = emptySet(),
    canPrivateZap: Boolean = false,
    fetchDmRelays: (suspend (String) -> Boolean)? = null,
    ownLists: List<FollowSet> = emptyList(),
    onAddToList: ((String, String) -> Unit)? = null,
    onRemoveFromList: ((String, String) -> Unit)? = null,
    onCreateList: ((String, Boolean) -> Unit)? = null,
    profilePubkey: String = "",
    relayInfoRepo: RelayInfoRepository? = null,
    nip05Repo: Nip05Repository? = null,
    listedIds: Set<String> = emptySet(),
    pinnedIds: Set<String> = emptySet(),
    onTogglePin: (String) -> Unit = {},
    onDeleteEvent: (String, Int) -> Unit = { _, _ -> },
    onAddNoteToList: (String) -> Unit = {},
    onSendDm: (() -> Unit)? = null,
    onZapProfile: ((amountMsats: Long, message: String, isAnonymous: Boolean) -> Unit)? = null,
    signer: com.wisp.app.nostr.NostrSigner? = null,
    translationRepo: TranslationRepository? = null,
    autoTranslate: Boolean = false,
    onArticleClick: ((Int, String, String) -> Unit)? = null,
    onPollVote: (String, List<String>) -> Unit = { _, _ -> },
    onZapPollVote: (String, Int) -> Unit = { _, _ -> },
    resolvedEmojis: Map<String, String> = emptyMap(),
    unicodeEmojis: List<String> = emptyList(),
    onOpenEmojiLibrary: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onSearchQuery: ((String) -> Unit)? = null,
    onSearchAuthor: (() -> Unit)? = null,
    onPayInvoice: (suspend (String) -> Boolean)? = null,
    onGroupRoom: ((String, String) -> Unit)? = null,
    onLiveStreamClick: ((String, String, String?) -> Unit)? = null,
    fetchGroupPreview: (suspend (String, String) -> com.wisp.app.repo.GroupPreview?)? = null,
    onAddEmojiSet: ((String, String) -> Unit)? = null,
    onRemoveEmojiSet: ((String, String) -> Unit)? = null,
    isEmojiSetAdded: ((String, String) -> Boolean)? = null,
    onMuteUser: (() -> Unit)? = null,
    liveNowStreams: List<LiveStream> = emptyList(),
    nip85Assertion: com.wisp.app.repo.Nip85Assertion? = null
) {
    val resolvedEmojisState = rememberUpdatedState(resolvedEmojis)
    val unicodeEmojisState = rememberUpdatedState(unicodeEmojis)
    val invoiceNoteActions = remember(onPayInvoice, onGroupRoom, onLiveStreamClick, fetchGroupPreview, onAddEmojiSet, onOpenEmojiLibrary, onArticleClick) {
        if (onPayInvoice != null || onGroupRoom != null || fetchGroupPreview != null || onAddEmojiSet != null || onLiveStreamClick != null || onOpenEmojiLibrary != null || onArticleClick != null) {
            com.wisp.app.ui.component.NoteActions(
            onProfileClick = { pubkey -> onNavigateToProfile?.invoke(pubkey) },
            onPayInvoice = onPayInvoice,
            onGroupRoom = onGroupRoom,
            onLiveStreamClick = onLiveStreamClick,
            onArticleClick = onArticleClick,
            fetchGroupPreview = fetchGroupPreview,
            onAddEmojiSet = onAddEmojiSet,
            onRemoveEmojiSet = onRemoveEmojiSet,
            isEmojiSetAdded = isEmojiSetAdded,
            onPollVote = onPollVote,
            nip05Repo = nip05Repo,
            resolvedEmojisProvider = { resolvedEmojisState.value },
            unicodeEmojisProvider = { unicodeEmojisState.value },
            onOpenEmojiLibrary = onOpenEmojiLibrary
        )
        } else null
    }
    val profile by viewModel.profile.collectAsState()
    val isFollowing by viewModel.isFollowing.collectAsState()
    val rootNotes by viewModel.rootNotes.collectAsState()
    val replies by viewModel.replies.collectAsState()
    val followList by viewModel.followList.collectAsState()
    val relayList by viewModel.relayList.collectAsState()
    val relayHints by viewModel.relayHints.collectAsState()
    val followedBy by viewModel.followedBy.collectAsState()
    val hasWotGraph by viewModel.hasWotGraph.collectAsState()
    val isInNetwork by viewModel.isInNetwork.collectAsState()
    val wotVouchCount by viewModel.wotVouchCount.collectAsState()
    val followProfileVersion by viewModel.followProfileVersion.collectAsState()
    val myFollowList by contactRepo.followList.collectAsState()

    val nip05Version by nip05Repo?.version?.collectAsState() ?: remember { mutableIntStateOf(0) }
    val translationVersion by translationRepo?.version?.collectAsState() ?: remember { mutableIntStateOf(0) }
    val relaySourceVersion by eventRepo?.relaySourceVersion?.collectAsState() ?: remember { mutableIntStateOf(0) }

    var zapTargetEvent by remember { mutableStateOf<NostrEvent?>(null) }
    var zapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
    var zapErrorMessage by remember { mutableStateOf<String?>(null) }

    var showProfileZapDialog by remember { mutableStateOf(false) }
    var profileZapStatus by remember { mutableStateOf<ProfileZapStatus>(ProfileZapStatus.Idle) }

    LaunchedEffect(Unit) {
        zapSuccess?.collect { id ->
            if (id == profilePubkey) {
                val msats = (profileZapStatus as? ProfileZapStatus.InProgress)?.msats ?: 0L
                profileZapStatus = ProfileZapStatus.Success(msats / 1000)
            } else {
                zapAnimatingIds = zapAnimatingIds + id
                delay(1500)
                zapAnimatingIds = zapAnimatingIds - id
            }
        }
    }

    LaunchedEffect(Unit) {
        zapError?.collect { error ->
            if (profileZapStatus is ProfileZapStatus.InProgress) {
                profileZapStatus = ProfileZapStatus.Failure(error)
            } else {
                zapErrorMessage = error
            }
        }
    }

    if (zapTargetEvent != null) {
        val zapRecipient = zapTargetEvent!!.pubkey
        var resolvedCanPrivateZap by remember(zapRecipient) { mutableStateOf(canPrivateZap) }
        if (!canPrivateZap && fetchDmRelays != null) {
            LaunchedEffect(zapRecipient) {
                val result = fetchDmRelays(zapRecipient)
                if (result) resolvedCanPrivateZap = true
            }
        }
        ZapDialog(
            isWalletConnected = isWalletConnected,
            onDismiss = { zapTargetEvent = null },
            onZap = { amountMsats, message, isAnonymous, isPrivate ->
                val event = zapTargetEvent ?: return@ZapDialog
                zapTargetEvent = null
                onZap(event, amountMsats, message, isAnonymous, isPrivate)
            },
            onGoToWallet = onWallet,
            canPrivateZap = resolvedCanPrivateZap,
            recipientPubkey = zapTargetEvent?.pubkey,
            profileLookup = { eventRepo?.getProfileData(it) }
        )
    }

    if (showProfileZapDialog) {
        ZapDialog(
            isWalletConnected = isWalletConnected,
            onDismiss = { showProfileZapDialog = false },
            onZap = { amountMsats, message, isAnonymous, _ ->
                showProfileZapDialog = false
                profileZapStatus = ProfileZapStatus.InProgress(amountMsats)
                onZapProfile?.invoke(amountMsats, message, isAnonymous)
            },
            onGoToWallet = onWallet,
            canPrivateZap = false,
            // Profile zap — recipient is the profile being viewed.
            recipientPubkey = profile?.pubkey,
            profileLookup = { pk -> profile?.takeIf { it.pubkey == pk } }
        )
    }

    when (val s = profileZapStatus) {
        is ProfileZapStatus.Idle -> {}
        is ProfileZapStatus.InProgress -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Sending zap...") },
                text = { CircularProgressIndicator() },
                confirmButton = {}
            )
        }
        is ProfileZapStatus.Success -> {
            AlertDialog(
                onDismissRequest = { profileZapStatus = ProfileZapStatus.Idle },
                title = { Text("\u26A1 Zap sent!") },
                text = { Text("${s.sats} sats sent") },
                confirmButton = {
                    TextButton(onClick = { profileZapStatus = ProfileZapStatus.Idle }) { Text(stringResource(R.string.btn_ok)) }
                }
            )
        }
        is ProfileZapStatus.Failure -> {
            AlertDialog(
                onDismissRequest = { profileZapStatus = ProfileZapStatus.Idle },
                title = { Text(stringResource(R.string.zap_failed)) },
                text = { Text(s.message) },
                confirmButton = {
                    TextButton(onClick = { profileZapStatus = ProfileZapStatus.Idle }) { Text(stringResource(R.string.btn_ok)) }
                }
            )
        }
    }

    if (zapErrorMessage != null) {
        AlertDialog(
            onDismissRequest = { zapErrorMessage = null },
            title = { Text(stringResource(R.string.zap_failed)) },
            text = { Text(zapErrorMessage ?: "") },
            confirmButton = {
                TextButton(onClick = { zapErrorMessage = null }) { Text(stringResource(R.string.btn_ok)) }
            }
        )
    }

    var showQrDialog by remember { mutableStateOf(false) }
    var showAddToListDialog by remember { mutableStateOf(false) }

    if (showQrDialog) {
        ProfileQrSheet(
            pubkeyHex = profilePubkey,
            avatarUrl = profile?.picture,
            lud16 = profile?.lud16,
            onDismiss = { showQrDialog = false }
        )
    }

    if (showAddToListDialog && !isOwnProfile) {
        AddToListDialog(
            pubkey = profilePubkey,
            ownLists = ownLists,
            onAddToList = { dTag -> onAddToList?.invoke(dTag, profilePubkey) },
            onRemoveFromList = { dTag -> onRemoveFromList?.invoke(dTag, profilePubkey) },
            onCreateList = onCreateList,
            onDismiss = { showAddToListDialog = false }
        )
    }

    val notesSortMode by viewModel.notesSortMode.collectAsState()
    val repliesSortMode by viewModel.repliesSortMode.collectAsState()
    val sortedNotes by viewModel.sortedNotes.collectAsState()
    val sortedNotesLoading by viewModel.sortedNotesLoading.collectAsState()
    val sortedReplies by viewModel.sortedReplies.collectAsState()
    val sortedRepliesLoading by viewModel.sortedRepliesLoading.collectAsState()
    val followers by viewModel.followers.collectAsState()
    val followersLoading by viewModel.followersLoading.collectAsState()
    val groups by viewModel.groups.collectAsState()
    val groupsLoading by viewModel.groupsLoading.collectAsState()
    val feedEntries by viewModel.feedEntries.collectAsState()
    val notesEntries by viewModel.notesEntries.collectAsState()
    val reactionsLoading by viewModel.reactionsLoading.collectAsState()
    val profileStreams by viewModel.streams.collectAsState()

    val matchingLiveNow = remember(liveNowStreams, profilePubkey) {
        liveNowStreams.map { it.activity }.filter {
            it.hostPubkey.equals(profilePubkey, ignoreCase = true) ||
                it.streamerPubkey.equals(profilePubkey, ignoreCase = true)
        }
    }
    val mergedStreams = remember(profileStreams, matchingLiveNow) {
        val byKey = linkedMapOf<String, Nip53.LiveActivity>()
        for (s in matchingLiveNow) byKey[Nip53.aTagValue(s.hostPubkey, s.dTag)] = s
        for (s in profileStreams) {
            val k = Nip53.aTagValue(s.hostPubkey, s.dTag)
            val prev = byKey[k]
            if (prev == null || s.createdAt > prev.createdAt) byKey[k] = s
        }
        byKey.values.sortedWith(
            compareByDescending<Nip53.LiveActivity> { it.status == "live" }
                .thenByDescending { it.starts ?: it.createdAt }
        )
    }
    val activeLiveActivity = remember(matchingLiveNow, mergedStreams) {
        matchingLiveNow.firstOrNull() ?: mergedStreams.firstOrNull {
            it.status == "live" && Nip53.isLiveStreamFresh(it, 0L, System.currentTimeMillis() / 1000L)
        }
    }

    // Dynamic tab list: Pair(contentId, title). contentId 8 = Conversation, 9 = Feed, 10 = Streams.
    val showConversationTab = !isOwnProfile && userPubkey != null
    val profileTabs: List<Pair<Int, String>> = buildList {
        add(0 to stringResource(R.string.profile_tab_notes))
        add(9 to stringResource(R.string.profile_tab_feed))
        add(1 to stringResource(R.string.profile_tab_replies))
        if (showConversationTab) add(8 to stringResource(R.string.profile_tab_conversation))
        add(2 to stringResource(R.string.profile_tab_gallery))
        add(3 to stringResource(R.string.profile_tab_media))
        add(10 to "Streams")
        add(4 to stringResource(R.string.profile_tab_following))
        add(5 to stringResource(R.string.profile_tab_followers))
        add(7 to stringResource(R.string.profile_tab_relays))
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val selectedTabId = profileTabs.getOrNull(selectedTab)?.first ?: 0
    var showSortDropdown by remember { mutableStateOf(false) }

    if (selectedTabId == 5) {
        LaunchedEffect(Unit) { viewModel.loadFollowers() }
    }
    if (selectedTabId == 9) {
        LaunchedEffect(profilePubkey) { viewModel.loadFeedReactions() }
    }

    // Conversation tab: profile replies that tag the current user
    val conversationNotes = remember(replies, userPubkey, showConversationTab) {
        if (!showConversationTab) emptyList()
        else replies.filter { event ->
            event.tags.any { tag -> tag.size >= 2 && tag[0] == "p" && tag[1] == userPubkey }
        }
    }

    var blockedContentRevealed by remember { mutableStateOf(false) }
    var fullScreenMediaImageUrl by remember { mutableStateOf<String?>(null) }
    var fullScreenMediaVideoUrl by remember { mutableStateOf<String?>(null) }

    if (fullScreenMediaImageUrl != null) {
        FullScreenImageViewer(
            imageUrl = fullScreenMediaImageUrl!!,
            onDismiss = { fullScreenMediaImageUrl = null }
        )
    }

    if (fullScreenMediaVideoUrl != null) {
        com.wisp.app.ui.component.FullScreenVideoPlayer(
            videoUrl = fullScreenMediaVideoUrl!!,
            onDismiss = { fullScreenMediaVideoUrl = null }
        )
    }

    var profileSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var profileSearchQuery by rememberSaveable { mutableStateOf("") }

    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                TopAppBar(
                    title = {
                        Text(
                            profile?.displayString ?: "Profile",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { showQrDialog = true }) {
                            Icon(Icons.Default.QrCodeScanner, stringResource(R.string.cd_show_qr_code))
                        }
                    },
                    actions = {
                        val profileCtx = LocalContext.current
                        val profileDataSaving by com.wisp.app.repo.InterfacePreferences.effectiveMobileDataSavingFlow(profileCtx).collectAsState()
                        com.wisp.app.ui.component.DataSaverStatusIndicator(active = profileDataSaving)
                        if (onSearch != null || onSearchQuery != null) {
                            SearchActionButton(
                                active = profileSearchExpanded,
                                onClick = {
                                    profileSearchExpanded = !profileSearchExpanded
                                    if (!profileSearchExpanded) profileSearchQuery = ""
                                }
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
                InlineSearchAccordionBar(
                    expanded = profileSearchExpanded,
                    query = profileSearchQuery,
                    onQueryChange = { profileSearchQuery = it },
                    onSubmit = { q ->
                        profileSearchExpanded = false
                        if (onSearchQuery != null) onSearchQuery(q) else onSearch?.invoke()
                    },
                    onClose = {
                        profileSearchExpanded = false
                        profileSearchQuery = ""
                    }
                )
            }
        }
    ) { padding ->
        val galleryPosts by viewModel.galleryPosts.collectAsState()
        val mediaItems = remember(rootNotes.size, replies.size, selectedTabId) {
            if (selectedTabId != 3) emptyList()
            else (rootNotes + replies)
                .sortedByDescending { it.created_at }
                .flatMap { event ->
                    val imeta = parseImetaTags(event.tags)
                    parseContent(event.content, imetaMap = imeta).mapNotNull { segment ->
                        when (segment) {
                            is ContentSegment.ImageSegment -> MediaItem(segment.meta.url, MediaType.IMAGE)
                            is ContentSegment.VideoSegment -> MediaItem(segment.meta.url, MediaType.VIDEO)
                            is ContentSegment.UnknownMediaSegment -> MediaItem(segment.meta.url, MediaType.IMAGE)
                            else -> null
                        }
                    }
                }
                .distinctBy { it.url }
        }

        val listState = rememberLazyListState()
        var pendingRepostScrollRestore by remember {
            mutableStateOf<Triple<String, Int, Int>?>(null)
        }
        val handleProfileRepost: (NostrEvent) -> Unit = { repostedEvent ->
            if (isOwnProfile && (selectedTabId == 0 || selectedTabId == 9) && notesSortMode == ProfileSortMode.RECENCY) {
                pendingRepostScrollRestore = Triple(
                    repostedEvent.id,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset
                )
            }
            onRepost(repostedEvent)
        }
        LaunchedEffect(rootNotes, notesEntries, feedEntries, pendingRepostScrollRestore, selectedTabId, notesSortMode) {
            val pending = pendingRepostScrollRestore ?: return@LaunchedEffect
            val topMatches = if (selectedTabId == 9) {
                (feedEntries.firstOrNull() as? ProfileFeedEntry.Post)?.event?.id == pending.first
            } else {
                notesEntries.firstOrNull()?.event?.id == pending.first
            }
            if (isOwnProfile &&
                (selectedTabId == 0 || selectedTabId == 9) &&
                notesSortMode == ProfileSortMode.RECENCY &&
                topMatches
            ) {
                withFrameNanos { }
                val lastIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                listState.scrollToItem(
                    pending.second.coerceAtMost(lastIndex),
                    pending.third
                )
                pendingRepostScrollRestore = null
            }
        }
        LaunchedEffect(pendingRepostScrollRestore) {
            val pending = pendingRepostScrollRestore ?: return@LaunchedEffect
            delay(5_000)
            if (pendingRepostScrollRestore == pending) pendingRepostScrollRestore = null
        }

        // Auto-load more when scrolling near the bottom of the notes/feed/replies/media lists
        val autoPaginates = selectedTabId == 0 || selectedTabId == 1 || selectedTabId == 9 ||
            (selectedTabId == 3 && mediaItems.isNotEmpty())
        if (autoPaginates) {
            LaunchedEffect(listState, selectedTabId) {
                snapshotFlow {
                    val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    val totalItems = listState.layoutInfo.totalItemsCount
                    lastVisible to totalItems
                }.collect { (lastVisible, totalItems) ->
                    if (totalItems > 0 && lastVisible >= totalItems - 3) {
                        when (selectedTabId) {
                            0 -> if (notesSortMode == ProfileSortMode.RECENCY) viewModel.loadMoreNotes()
                            1 -> if (repliesSortMode == ProfileSortMode.RECENCY) viewModel.loadMoreReplies()
                            3, 9 -> {
                                viewModel.loadMoreNotes()
                                viewModel.loadMoreReplies()
                            }
                        }
                    }
                }
            }
        }

        val rawDisplayNotes = if (notesSortMode == ProfileSortMode.RECENCY) rootNotes else sortedNotes
        val displayNotes = remember(rawDisplayNotes, pinnedIds) {
            rawDisplayNotes.filterNot { it.id in pinnedIds }
        }
        val unpinnedNotesEntries = remember(notesEntries, pinnedIds) {
            notesEntries.filterNot { it.event.id in pinnedIds }
        }
        val unpinnedFeedEntries = remember(feedEntries, pinnedIds) {
            feedEntries.filterNot { it is ProfileFeedEntry.Post && it.event.id in pinnedIds }
        }
        val isProfileRefreshing by viewModel.isRefreshing.collectAsState()
        val isProfileScrolling by remember(listState, isProfileRefreshing) {
            derivedStateOf { listState.isScrollInProgress || isProfileRefreshing }
        }

        PullToRefreshBox(
            isRefreshing = isProfileRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
        CompositionLocalProvider(
            com.wisp.app.ui.component.LocalIsFeedScrolling provides isProfileScrolling
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
        ) {
            val showSort = selectedTabId == 0 || selectedTabId == 1
            val currentSortMode = if (selectedTabId == 0) notesSortMode else repliesSortMode
            val sortButtonContent: (@Composable RowScope.() -> Unit)? = if (showSort) {
                {
                    Box {
                        Surface(
                            onClick = { showSortDropdown = true },
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(currentSortMode.labelResId),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    Icons.Default.ArrowDropDown,
                                    contentDescription = "Sort",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showSortDropdown,
                            onDismissRequest = { showSortDropdown = false }
                        ) {
                            ProfileSortMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(mode.labelResId)) },
                                    onClick = {
                                        showSortDropdown = false
                                        if (selectedTabId == 0) viewModel.setNotesSortMode(mode)
                                        else viewModel.setRepliesSortMode(mode)
                                    },
                                    trailingIcon = if (currentSortMode == mode) {{
                                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }} else null
                                )
                            }
                        }
                    }
                }
            } else null

            item {
                @Suppress("UNUSED_EXPRESSION")
                nip05Version
                val isFollowingLive = remember(myFollowList, profilePubkey) {
                    myFollowList.any { it.pubkey.equals(profilePubkey, ignoreCase = true) }
                }
                ProfileHeader(
                    profile = profile,
                    isOwnProfile = isOwnProfile,
                    isFollowing = isFollowingLive,
                    onEditProfile = onEditProfile,
                    onToggleFollow = {
                        if (onToggleFollow != null) {
                            onToggleFollow(profilePubkey)
                        } else {
                            viewModel.toggleFollow(contactRepo, relayPool, signer)
                        }
                    },
                    nip05Repo = nip05Repo,
                    pubkey = profilePubkey,
                    eventRepo = eventRepo,
                    onNavigateToProfile = onNavigateToProfile,
                    onSendDm = onSendDm,
                    onZapClick = if (onZapProfile != null) { { showProfileZapDialog = true } } else null,
                    followingCount = followList.size,
                    followerCount = followers.size.takeIf { followers.isNotEmpty() }
                        ?: nip85Assertion?.followers?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
                    nip85Assertion = nip85Assertion,
                    onFollowingClick = {
                        val idx = profileTabs.indexOfFirst { it.first == 4 }
                        if (idx >= 0) selectedTab = idx
                    },
                    onFollowersClick = {
                        val idx = profileTabs.indexOfFirst { it.first == 5 }
                        if (idx >= 0) selectedTab = idx
                    },
                    followedBy = followedBy,
                    hasWotGraph = hasWotGraph,
                    isInNetwork = isInNetwork,
                    wotVouchCount = wotVouchCount,
                    followsYou = !isOwnProfile && userPubkey != null && followList.any { it.pubkey == userPubkey },
                    isBlocked = isBlocked,
                    onMuteUser = onMuteUser,
                    onUnmuteUser = onUnblockUser,
                    onAddToListClick = if (!isOwnProfile && onAddToList != null) { { showAddToListDialog = true } } else null,
                    sortContent = sortButtonContent
                )
                if (activeLiveActivity != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFE53935).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFE53935).copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .clickable {
                                onLiveStreamClick?.invoke(
                                    activeLiveActivity.hostPubkey,
                                    activeLiveActivity.dTag,
                                    activeLiveActivity.relayHints.firstOrNull()
                                )
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFEF5350))
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "LIVE NOW",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp
                                ),
                                color = Color(0xFFEF5350)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = activeLiveActivity.title?.takeIf { it.isNotBlank() } ?: "Live Stream",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Watch",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFFEF5350)
                            )
                        }
                    }
                }
            }

            stickyHeader {
                // Tab strip uses `background` (true near-black) instead of
                // `surface` so the chrome reads as part of the body and
                // doesn't stack two distinct grey tiers — matches iOS.
                val surfaceColor = MaterialTheme.colorScheme.background
                Column {
                    Box(
                        modifier = Modifier.background(surfaceColor).drawWithContent {
                            drawContent()
                            drawRect(
                                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                                    colors = listOf(
                                        surfaceColor.copy(alpha = 0f),
                                        surfaceColor
                                    ),
                                    startX = size.width - 48.dp.toPx(),
                                    endX = size.width
                                )
                            )
                        }
                    ) {
                        ScrollableTabRow(
                            selectedTabIndex = selectedTab,
                            containerColor = surfaceColor,
                            edgePadding = 0.dp,
                            divider = {},
                            indicator = { tabPositions ->
                                if (selectedTab < tabPositions.size) {
                                    val pos = tabPositions[selectedTab]
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .offset(x = pos.left + 8.dp)
                                                .width(pos.width - 16.dp)
                                                .height(3.dp)
                                                .background(
                                                    MaterialTheme.colorScheme.primary,
                                                    RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)
                                                )
                                        )
                                    }
                                }
                            }
                        ) {
                            profileTabs.forEachIndexed { index, (_, title) ->
                                val selected = selectedTab == index
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .height(46.dp)
                                        .clickable { selectedTab = index }
                                        .padding(horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            when (selectedTabId) {
                0 -> if (isBlocked && !blockedContentRevealed) {
                    item { BlockedContentOverlay(onReveal = { blockedContentRevealed = true }) }
                } else {
                    // Pinned notes at the top of the Notes tab
                    val pinnedEvents = pinnedIds.mapNotNull { id -> eventRepo?.getEvent(id) }
                        .sortedByDescending { it.created_at }
                    if (pinnedEvents.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.profile_pinned),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                        items(items = pinnedEvents, key = { "pinned-${it.id}" }) { event ->
                            val eventProfile = com.wisp.app.ui.component.rememberProfile(eventRepo, event.pubkey)
                            val pinnedEngagementVersion by remember(eventRepo, event.id) {
                                eventRepo?.engagementVersion(event.id)
                                    ?: kotlinx.coroutines.flow.MutableStateFlow(0)
                            }.collectAsState(initial = 0)
                            val pinnedTranslationState = remember(translationVersion, event.id) {
                                translationRepo?.getState(event.id) ?: com.wisp.app.repo.TranslationState()
                            }
                            val pinnedPollVoteCounts = remember(pinnedEngagementVersion, event.id) {
                                if (event.kind == 1068) eventRepo?.getPollVoteCounts(event.id) ?: emptyMap() else emptyMap()
                            }
                            val pinnedPollTotalVotes = remember(pinnedEngagementVersion, event.id) {
                                if (event.kind == 1068) eventRepo?.getPollTotalVotes(event.id) ?: 0 else 0
                            }
                            val pinnedUserPollVotes = remember(pinnedEngagementVersion, event.id) {
                                if (event.kind == 1068) eventRepo?.getUserPollVotes(event.id) ?: emptyList() else emptyList()
                            }
                            val pinnedZapPollSatsCounts = remember(pinnedEngagementVersion, event.id) {
                                if (event.kind == 6969) eventRepo?.getZapPollSatsCounts(event.id) ?: emptyMap() else emptyMap()
                            }
                            val pinnedZapPollTotalSats = remember(pinnedEngagementVersion, event.id) {
                                if (event.kind == 6969) eventRepo?.getZapPollTotalSats(event.id) ?: 0L else 0L
                            }
                            val pinnedUserZapPollVote = remember(pinnedEngagementVersion, event.id) {
                                if (event.kind == 6969) eventRepo?.getUserZapPollVote(event.id) else null
                            }
                            PostCard(
                                event = event,
                                profile = eventProfile,
                                onReply = { onReply(event) },
                                onNavigateToProfile = onNavigateToProfile,
                                onNoteClick = { onNoteClick(event) },
                                onQuotedNoteClick = onQuotedNoteClick,
                                onReact = { emoji -> onReact(event, emoji) },
                                onRepost = { onRepost(event) },
                                onQuote = { onQuote(event) },
                                eventRepo = eventRepo,
                                onAddToList = { onAddNoteToList(event.id) },
                                isInList = event.id in listedIds,
                                onPin = { onTogglePin(event.id) },
                                isPinned = true,
                                onDelete = { onDeleteEvent(event.id, event.kind) },
                                isOwnEvent = event.pubkey == userPubkey,
                                bypassContentFilterShield = true,
                                translationState = pinnedTranslationState,
                                onTranslate = { translationRepo?.translate(event.id, event.content) },
                                autoTranslate = autoTranslate,
                                pollVoteCounts = pinnedPollVoteCounts,
                                pollTotalVotes = pinnedPollTotalVotes,
                                userPollVotes = pinnedUserPollVotes,
                                onPollVote = { optionIds -> onPollVote(event.id, optionIds) },
                                zapPollSatsCounts = pinnedZapPollSatsCounts,
                                zapPollTotalSats = pinnedZapPollTotalSats,
                                userZapPollVote = pinnedUserZapPollVote,
                                onZapPollVote = { idx -> onZapPollVote(event.id, idx) },
                                resolvedEmojis = resolvedEmojis,
                                unicodeEmojis = unicodeEmojis,
                                onOpenEmojiLibrary = onOpenEmojiLibrary,
                                noteActions = invoiceNoteActions
                            )
                        }
                    }

                    if (notesSortMode != ProfileSortMode.RECENCY && sortedNotes.isEmpty() && sortedNotesLoading) {
                        item {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (notesSortMode != ProfileSortMode.RECENCY && sortedNotes.isEmpty() && !sortedNotesLoading) {
                        item { FeedCrawlingMessage() }
                    } else if (notesSortMode == ProfileSortMode.RECENCY) {
                        if (unpinnedNotesEntries.isEmpty() && pinnedEvents.isEmpty()) {
                            item { EmptyTabContent(stringResource(R.string.profile_no_notes)) }
                        } else {
                            items(items = unpinnedNotesEntries, key = { it.key }) { entry ->
                                val eventProfile = if (entry.repostedBy != null) {
                                    com.wisp.app.ui.component.rememberProfile(eventRepo, entry.event.pubkey)
                                } else profile
                                ProfilePostRow(
                                    event = entry.event,
                                    profile = eventProfile,
                                    repostPubkey = entry.repostedBy,
                                    userPubkey = userPubkey,
                                    pinnedIds = pinnedIds,
                                    listedIds = listedIds,
                                    zapAnimatingIds = zapAnimatingIds,
                                    zapInProgressIds = zapInProgressIds,
                                    eventRepo = eventRepo,
                                    relayInfoRepo = relayInfoRepo,
                                    relaySourceVersion = relaySourceVersion,
                                    translationRepo = translationRepo,
                                    translationVersion = translationVersion,
                                    autoTranslate = autoTranslate,
                                    contactRepo = contactRepo,
                                    nip05Repo = nip05Repo,
                                    resolvedEmojis = resolvedEmojis,
                                    unicodeEmojis = unicodeEmojis,
                                    invoiceNoteActions = invoiceNoteActions,
                                    onReply = onReply,
                                    onNavigateToProfile = onNavigateToProfile,
                                    onNoteClick = onNoteClick,
                                    onQuotedNoteClick = onQuotedNoteClick,
                                    onReact = onReact,
                                    onRepost = handleProfileRepost,
                                    onQuote = onQuote,
                                    onZap = { zapTargetEvent = entry.event },
                                    onToggleFollow = onToggleFollow,
                                    onBlockUser = onBlockUser,
                                    onAddNoteToList = onAddNoteToList,
                                    onTogglePin = onTogglePin,
                                    onDeleteEvent = onDeleteEvent,
                                    onPollVote = onPollVote,
                                    onZapPollVote = onZapPollVote,
                                    onOpenEmojiLibrary = onOpenEmojiLibrary
                                )
                            }
                            if (notesEntries.isNotEmpty()) {
                                item {
                                    LoadMoreButton(onClick = { viewModel.loadMoreNotes() })
                                }
                            }
                        }
                    } else if (displayNotes.isEmpty() && pinnedEvents.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_notes)) }
                    } else {
                        items(items = displayNotes, key = { it.id }) { event ->
                            ProfilePostRow(
                                event = event,
                                profile = profile,
                                repostPubkey = null,
                                userPubkey = userPubkey,
                                pinnedIds = pinnedIds,
                                listedIds = listedIds,
                                zapAnimatingIds = zapAnimatingIds,
                                zapInProgressIds = zapInProgressIds,
                                eventRepo = eventRepo,
                                relayInfoRepo = relayInfoRepo,
                                relaySourceVersion = relaySourceVersion,
                                translationRepo = translationRepo,
                                translationVersion = translationVersion,
                                autoTranslate = autoTranslate,
                                contactRepo = contactRepo,
                                nip05Repo = nip05Repo,
                                resolvedEmojis = resolvedEmojis,
                                unicodeEmojis = unicodeEmojis,
                                invoiceNoteActions = invoiceNoteActions,
                                onReply = onReply,
                                onNavigateToProfile = onNavigateToProfile,
                                onNoteClick = onNoteClick,
                                onQuotedNoteClick = onQuotedNoteClick,
                                onReact = onReact,
                                onRepost = handleProfileRepost,
                                onQuote = onQuote,
                                onZap = { zapTargetEvent = event },
                                onToggleFollow = onToggleFollow,
                                onBlockUser = onBlockUser,
                                onAddNoteToList = onAddNoteToList,
                                onTogglePin = onTogglePin,
                                onDeleteEvent = onDeleteEvent,
                                onPollVote = onPollVote,
                                onZapPollVote = onZapPollVote,
                                onOpenEmojiLibrary = onOpenEmojiLibrary
                            )
                        }
                        if (rootNotes.isNotEmpty() && notesSortMode == ProfileSortMode.RECENCY) {
                            item {
                                LoadMoreButton(onClick = { viewModel.loadMoreNotes() })
                            }
                        }
                    }
                }
                9 -> if (isBlocked && !blockedContentRevealed) {
                    item { BlockedContentOverlay(onReveal = { blockedContentRevealed = true }) }
                } else {
                    val pinnedEvents = pinnedIds.mapNotNull { id -> eventRepo?.getEvent(id) }
                        .sortedByDescending { it.created_at }
                    if (pinnedEvents.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.profile_pinned),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                        items(items = pinnedEvents, key = { "feed-pinned-${it.id}" }) { event ->
                            val eventProfile = com.wisp.app.ui.component.rememberProfile(eventRepo, event.pubkey)
                            ProfilePostRow(
                                event = event,
                                profile = eventProfile ?: profile,
                                repostPubkey = null,
                                userPubkey = userPubkey,
                                pinnedIds = pinnedIds,
                                listedIds = listedIds,
                                zapAnimatingIds = zapAnimatingIds,
                                zapInProgressIds = zapInProgressIds,
                                eventRepo = eventRepo,
                                relayInfoRepo = relayInfoRepo,
                                relaySourceVersion = relaySourceVersion,
                                translationRepo = translationRepo,
                                translationVersion = translationVersion,
                                autoTranslate = autoTranslate,
                                contactRepo = contactRepo,
                                nip05Repo = nip05Repo,
                                resolvedEmojis = resolvedEmojis,
                                unicodeEmojis = unicodeEmojis,
                                invoiceNoteActions = invoiceNoteActions,
                                onReply = onReply,
                                onNavigateToProfile = onNavigateToProfile,
                                onNoteClick = onNoteClick,
                                onQuotedNoteClick = onQuotedNoteClick,
                                onReact = onReact,
                                onRepost = handleProfileRepost,
                                onQuote = onQuote,
                                onZap = { zapTargetEvent = event },
                                onToggleFollow = onToggleFollow,
                                onBlockUser = onBlockUser,
                                onAddNoteToList = onAddNoteToList,
                                onTogglePin = onTogglePin,
                                onDeleteEvent = onDeleteEvent,
                                onPollVote = onPollVote,
                                onZapPollVote = onZapPollVote,
                                onOpenEmojiLibrary = onOpenEmojiLibrary
                            )
                        }
                    }
                    if (unpinnedFeedEntries.isEmpty() && pinnedEvents.isEmpty()) {
                        if (reactionsLoading) {
                            item {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) {
                                    CircularProgressIndicator()
                                }
                            }
                        } else {
                            item { EmptyTabContent(stringResource(R.string.profile_no_notes)) }
                        }
                    } else {
                        items(items = unpinnedFeedEntries, key = { it.key }) { entry ->
                            when (entry) {
                                is ProfileFeedEntry.Post -> {
                                    ProfilePostRow(
                                        event = entry.event,
                                        profile = if (entry.repostedBy != null || entry.event.pubkey != profilePubkey) {
                                            eventRepo?.getProfileData(entry.event.pubkey) ?: profile
                                        } else profile,
                                        repostPubkey = entry.repostedBy,
                                        userPubkey = userPubkey,
                                        pinnedIds = pinnedIds,
                                        listedIds = listedIds,
                                        zapAnimatingIds = zapAnimatingIds,
                                        zapInProgressIds = zapInProgressIds,
                                        eventRepo = eventRepo,
                                        relayInfoRepo = relayInfoRepo,
                                        relaySourceVersion = relaySourceVersion,
                                        translationRepo = translationRepo,
                                        translationVersion = translationVersion,
                                        autoTranslate = autoTranslate,
                                        contactRepo = contactRepo,
                                        nip05Repo = nip05Repo,
                                        resolvedEmojis = resolvedEmojis,
                                        unicodeEmojis = unicodeEmojis,
                                        invoiceNoteActions = invoiceNoteActions,
                                        onReply = onReply,
                                        onNavigateToProfile = onNavigateToProfile,
                                        onNoteClick = onNoteClick,
                                        onQuotedNoteClick = onQuotedNoteClick,
                                        onReact = onReact,
                                        onRepost = handleProfileRepost,
                                        onQuote = onQuote,
                                        onZap = { zapTargetEvent = entry.event },
                                        onToggleFollow = onToggleFollow,
                                        onBlockUser = onBlockUser,
                                        onAddNoteToList = onAddNoteToList,
                                        onTogglePin = onTogglePin,
                                        onDeleteEvent = onDeleteEvent,
                                        onPollVote = onPollVote,
                                        onZapPollVote = onZapPollVote,
                                        onOpenEmojiLibrary = onOpenEmojiLibrary
                                    )
                                }
                                is ProfileFeedEntry.Reaction -> {
                                    ProfileReactionFeedRow(
                                        entry = entry,
                                        actorName = profile?.displayString ?: profilePubkey.take(8),
                                        eventRepo = eventRepo,
                                        onClickTarget = {
                                            val target = entry.targetEvent
                                            if (target != null) onNoteClick(target)
                                            else onQuotedNoteClick?.invoke(entry.targetEventId)
                                        },
                                        onProfileClick = onNavigateToProfile
                                    )
                                }
                            }
                        }
                        if (rootNotes.isNotEmpty() || replies.isNotEmpty()) {
                            item {
                                LoadMoreButton(onClick = {
                                    viewModel.loadMoreNotes()
                                    viewModel.loadMoreReplies()
                                })
                            }
                        }
                    }
                }
                2 -> {
                    // Gallery tab — 2-column grid of gallery posts
                    if (galleryPosts.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_gallery)) }
                    } else {
                        items(items = galleryPosts.chunked(2), key = { row -> row.first().id }) { row ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                for (event in row) {
                                    val firstMedia = remember(event.id) {
                                        val isVideo = event.kind == com.wisp.app.nostr.Nip71.KIND_VIDEO_HORIZONTAL ||
                                            event.kind == com.wisp.app.nostr.Nip71.KIND_VIDEO_VERTICAL
                                        val thumbUrl = if (isVideo) {
                                            val vid = com.wisp.app.nostr.Nip71.parseVideoMeta(event).firstOrNull()
                                            vid?.thumbnailUrl ?: vid?.url
                                        } else {
                                            com.wisp.app.nostr.Nip68.parseImetaEntries(event).firstOrNull()?.url
                                        }
                                        Triple(thumbUrl, isVideo, event)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .padding(1.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable { onNoteClick(event) }
                                    ) {
                                        if (firstMedia.first != null) {
                                            coil3.compose.AsyncImage(
                                                model = firstMedia.first,
                                                contentDescription = null,
                                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                            )
                                        }
                                        // Play icon overlay for video posts
                                        if (firstMedia.second) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.Center)
                                                    .size(32.dp)
                                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.5f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                // Fill remaining space if odd number
                                if (row.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                1 -> if (isBlocked && !blockedContentRevealed) {
                    item { BlockedContentOverlay(onReveal = { blockedContentRevealed = true }) }
                } else {
                    val displayReplies = if (repliesSortMode == ProfileSortMode.RECENCY) replies else sortedReplies
                    if (repliesSortMode != ProfileSortMode.RECENCY && sortedReplies.isEmpty() && sortedRepliesLoading) {
                        item {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (repliesSortMode != ProfileSortMode.RECENCY && sortedReplies.isEmpty() && !sortedRepliesLoading) {
                        item { FeedCrawlingMessage() }
                    } else if (displayReplies.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_replies)) }
                    } else {
                        items(items = displayReplies, key = { it.id }) { event ->
                            val engagementVersion by remember(eventRepo, event.id) {
                                eventRepo?.engagementVersion(event.id)
                                    ?: kotlinx.coroutines.flow.MutableStateFlow(0)
                            }.collectAsState(initial = 0)
                            val likeCount = remember(engagementVersion, event.id) {
                                eventRepo?.getReactionCount(event.id) ?: 0
                            }
                            val replyCount = remember(engagementVersion, event.id) {
                                eventRepo?.getReplyCount(event.id) ?: 0
                            }
                            val repostCount2 = remember(engagementVersion, event.id) {
                                eventRepo?.getRepostCount(event.id) ?: 0
                            }
                            val zapSats = remember(engagementVersion, event.id) {
                                eventRepo?.getZapSats(event.id) ?: 0L
                            }
                            val userEmojis = remember(engagementVersion, event.id, userPubkey) {
                                userPubkey?.let { eventRepo?.getUserReactionEmojis(event.id, it) } ?: emptySet()
                            }
                            val reactionDetails = remember(engagementVersion, event.id) {
                                eventRepo?.getReactionDetails(event.id) ?: emptyMap()
                            }
                            val zapDetails = remember(engagementVersion, event.id) {
                                eventRepo?.getZapDetails(event.id) ?: emptyList()
                            }
                            val relayIcons = remember(relaySourceVersion, event.id) {
                                eventRepo?.getEventRelays(event.id)?.map { url ->
                                    url to relayInfoRepo?.getIconUrl(url)
                                } ?: emptyList()
                            }
                            val hasUserReposted2 = remember(engagementVersion, event.id) {
                                eventRepo?.hasUserReposted(event.id) == true
                            }
                            val hasUserZapped2 = remember(engagementVersion, event.id) {
                                eventRepo?.hasUserZapped(event.id) == true
                            }
                            val eventReactionEmojiUrls2 = remember(engagementVersion, event.id) {
                                eventRepo?.getReactionEmojiUrls(event.id) ?: emptyMap()
                            }
                            val replyTranslationState = remember(translationVersion, event.id) {
                                translationRepo?.getState(event.id) ?: com.wisp.app.repo.TranslationState()
                            }
                            val replyPollVoteCounts = remember(engagementVersion, event.id) {
                                if (event.kind == 1068) eventRepo?.getPollVoteCounts(event.id) ?: emptyMap() else emptyMap()
                            }
                            val replyPollTotalVotes = remember(engagementVersion, event.id) {
                                if (event.kind == 1068) eventRepo?.getPollTotalVotes(event.id) ?: 0 else 0
                            }
                            val replyUserPollVotes = remember(engagementVersion, event.id) {
                                if (event.kind == 1068) eventRepo?.getUserPollVotes(event.id) ?: emptyList() else emptyList()
                            }
                            val replyZapPollSatsCounts = remember(engagementVersion, event.id) {
                                if (event.kind == 6969) eventRepo?.getZapPollSatsCounts(event.id) ?: emptyMap() else emptyMap()
                            }
                            val replyZapPollTotalSats = remember(engagementVersion, event.id) {
                                if (event.kind == 6969) eventRepo?.getZapPollTotalSats(event.id) ?: 0L else 0L
                            }
                            val replyUserZapPollVote = remember(engagementVersion, event.id) {
                                if (event.kind == 6969) eventRepo?.getUserZapPollVote(event.id) else null
                            }
                            PostCard(
                                event = event,
                                profile = profile,
                                onReply = { onReply(event) },
                                onNavigateToProfile = onNavigateToProfile,
                                onNoteClick = { onNoteClick(event) },
                                onQuotedNoteClick = onQuotedNoteClick,
                                onReact = { emoji -> onReact(event, emoji) },
                                onRepost = { onRepost(event) },
                                onQuote = { onQuote(event) },
                                userReactionEmojis = userEmojis,
                                hasUserReposted = hasUserReposted2,
                                onZap = { zapTargetEvent = event },
                                hasUserZapped = hasUserZapped2,
                                likeCount = likeCount,
                                replyCount = replyCount,
                                repostCount = repostCount2,
                                zapSats = zapSats,
                                isZapAnimating = event.id in zapAnimatingIds,
                                isZapInProgress = event.id in zapInProgressIds,
                                eventRepo = eventRepo,
                                reactionDetails = reactionDetails,
                                zapDetails = zapDetails,
                                reactionEmojiUrls = eventReactionEmojiUrls2,
                                relayIcons = relayIcons,
                                onNavigateToProfileFromDetails = onNavigateToProfile,
                                onFollowAuthor = { onToggleFollow?.invoke(event.pubkey) },
                                onBlockAuthor = { onBlockUser?.invoke() },
                                isFollowingAuthor = contactRepo.isFollowing(event.pubkey),
                                isOwnEvent = event.pubkey == userPubkey,
                                bypassContentFilterShield = true,
                                nip05Repo = nip05Repo,
                                onAddToList = { onAddNoteToList(event.id) },
                                isInList = event.id in listedIds,
                                onPin = { onTogglePin(event.id) },
                                isPinned = event.id in pinnedIds,
                                onDelete = { onDeleteEvent(event.id, event.kind) },
                                translationState = replyTranslationState,
                                onTranslate = { translationRepo?.translate(event.id, event.content) },
                                autoTranslate = autoTranslate,
                                pollVoteCounts = replyPollVoteCounts,
                                pollTotalVotes = replyPollTotalVotes,
                                userPollVotes = replyUserPollVotes,
                                onPollVote = { optionIds -> onPollVote(event.id, optionIds) },
                                zapPollSatsCounts = replyZapPollSatsCounts,
                                zapPollTotalSats = replyZapPollTotalSats,
                                userZapPollVote = replyUserZapPollVote,
                                onZapPollVote = { idx -> onZapPollVote(event.id, idx) },
                                resolvedEmojis = resolvedEmojis,
                                unicodeEmojis = unicodeEmojis,
                                onOpenEmojiLibrary = onOpenEmojiLibrary,
                                noteActions = invoiceNoteActions
                            )
                        }
                        if (repliesSortMode == ProfileSortMode.RECENCY) {
                            item {
                                LoadMoreButton(onClick = { viewModel.loadMoreReplies() })
                            }
                        }
                    }
                }
                8 -> {
                    if (conversationNotes.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_conversation)) }
                    } else {
                        items(items = conversationNotes, key = { it.id }) { event ->
                            val engagementVersion by remember(eventRepo, event.id) {
                                eventRepo?.engagementVersion(event.id)
                                    ?: kotlinx.coroutines.flow.MutableStateFlow(0)
                            }.collectAsState(initial = 0)
                            val likeCount = remember(engagementVersion, event.id) {
                                eventRepo?.getReactionCount(event.id) ?: 0
                            }
                            val replyCount = remember(engagementVersion, event.id) {
                                eventRepo?.getReplyCount(event.id) ?: 0
                            }
                            val repostCount = remember(engagementVersion, event.id) {
                                eventRepo?.getRepostCount(event.id) ?: 0
                            }
                            val zapSats = remember(engagementVersion, event.id) {
                                eventRepo?.getZapSats(event.id) ?: 0L
                            }
                            val userEmojis = remember(engagementVersion, event.id, userPubkey) {
                                userPubkey?.let { eventRepo?.getUserReactionEmojis(event.id, it) } ?: emptySet()
                            }
                            val hasUserReposted = remember(engagementVersion, event.id) {
                                eventRepo?.hasUserReposted(event.id) == true
                            }
                            val hasUserZapped = remember(engagementVersion, event.id) {
                                eventRepo?.hasUserZapped(event.id) == true
                            }
                            val convTranslationState = remember(translationVersion, event.id) {
                                translationRepo?.getState(event.id) ?: com.wisp.app.repo.TranslationState()
                            }
                            PostCard(
                                event = event,
                                profile = profile,
                                onReply = { onReply(event) },
                                onNavigateToProfile = onNavigateToProfile,
                                onNoteClick = { onNoteClick(event) },
                                onQuotedNoteClick = onQuotedNoteClick,
                                onReact = { emoji -> onReact(event, emoji) },
                                onRepost = { onRepost(event) },
                                onQuote = { onQuote(event) },
                                userReactionEmojis = userEmojis,
                                hasUserReposted = hasUserReposted,
                                onZap = { zapTargetEvent = event },
                                hasUserZapped = hasUserZapped,
                                likeCount = likeCount,
                                replyCount = replyCount,
                                repostCount = repostCount,
                                zapSats = zapSats,
                                isZapAnimating = event.id in zapAnimatingIds,
                                isZapInProgress = event.id in zapInProgressIds,
                                eventRepo = eventRepo,
                                isOwnEvent = event.pubkey == userPubkey,
                                bypassContentFilterShield = true,
                                nip05Repo = nip05Repo,
                                translationState = convTranslationState,
                                onTranslate = { translationRepo?.translate(event.id, event.content) },
                                autoTranslate = autoTranslate,
                                resolvedEmojis = resolvedEmojis,
                                unicodeEmojis = unicodeEmojis,
                                onOpenEmojiLibrary = onOpenEmojiLibrary,
                                noteActions = invoiceNoteActions
                            )
                        }
                    }
                }
                3 -> {
                    if (mediaItems.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_media)) }
                    } else {
                        items(items = mediaItems.chunked(3), key = { row -> row.first().url }) { row ->
                            MediaGridRow(
                                items = row,
                                onImageClick = { url -> fullScreenMediaImageUrl = url },
                                onVideoClick = { url -> fullScreenMediaVideoUrl = url }
                            )
                        }
                    }
                }
                4 -> {
                    if (followList.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_not_following)) }
                    } else {
                        @Suppress("UNUSED_EXPRESSION")
                        followProfileVersion
                        items(items = followList, key = { it.pubkey }) { entry ->
                            val isEntryFollowed = myFollowList.any { it.pubkey == entry.pubkey }
                            FollowEntryRow(
                                entry = entry,
                                eventRepo = eventRepo,
                                isFollowing = isEntryFollowed,
                                isOwnProfile = isOwnProfile,
                                onToggleFollow = { onToggleFollow?.invoke(entry.pubkey) },
                                onClick = { onNavigateToProfile?.invoke(entry.pubkey) }
                            )
                        }
                    }
                }
                5 -> {
                    if (followersLoading && followers.isEmpty()) {
                        item {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (followers.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_followers)) }
                    } else {
                        items(items = followers, key = { it.pubkey }) { followerProfile ->
                            // Resolve live from the repo so late kind-0s replace the seeded
                            // placeholder (keyed on followProfileVersion — R3-5).
                            val liveProfile = remember(followerProfile.pubkey, followProfileVersion) {
                                eventRepo?.getProfileData(followerProfile.pubkey) ?: followerProfile
                            }
                            FollowerRow(
                                profile = liveProfile,
                                isFollowing = myFollowList.any { it.pubkey == followerProfile.pubkey },
                                onToggleFollow = { onToggleFollow?.invoke(followerProfile.pubkey) },
                                onClick = { onNavigateToProfile?.invoke(followerProfile.pubkey) }
                            )
                        }
                    }
                }
                6 -> {
                    if (groupsLoading && groups.isEmpty()) {
                        item {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (groups.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_groups)) }
                    } else {
                        items(items = groups, key = { "${it.relayUrl}|${it.groupId}" }) { entry ->
                            Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                                com.wisp.app.ui.component.GroupCard(
                                    relayUrl = entry.relayUrl,
                                    groupId = entry.groupId,
                                    onClick = if (onGroupRoom != null) {
                                        { onGroupRoom.invoke(entry.relayUrl, entry.groupId) }
                                    } else null,
                                    onFetchPreview = fetchGroupPreview,
                                    eventRepo = eventRepo
                                )
                            }
                        }
                    }
                }
                7 -> {
                    if (relayList.isEmpty() && relayHints.isEmpty()) {
                        item { EmptyTabContent(stringResource(R.string.profile_no_relays)) }
                    } else {
                        if (relayList.isNotEmpty()) {
                            item {
                                SectionLabel(stringResource(R.string.profile_relay_list))
                            }
                            items(items = relayList.distinctBy { it.url }, key = { it.url }) { relay ->
                                RelayRow(relay)
                            }
                        }
                        // Show relay hints (discovered from events) that aren't already in the relay list
                        val relayListUrls = relayList.map { it.url }.toSet()
                        val extraHints = relayHints.filter { it !in relayListUrls }.sorted()
                        if (extraHints.isNotEmpty()) {
                            item {
                                SectionLabel(stringResource(if (relayList.isEmpty()) R.string.profile_discovered_relays else R.string.profile_other_discovered_relays))
                            }
                            items(items = extraHints, key = { it }) { url ->
                                HintRelayRow(url)
                            }
                        }
                    }
                }
                10 -> {
                    if (mergedStreams.isEmpty()) {
                        item { EmptyTabContent("No streams yet") }
                    } else {
                        items(
                            items = mergedStreams,
                            key = { "stream-${Nip53.aTagValue(it.hostPubkey, it.dTag)}" }
                        ) { activity ->
                            ProfileStreamCard(
                                activity = activity,
                                onClick = {
                                    onLiveStreamClick?.invoke(
                                        activity.hostPubkey,
                                        activity.dTag,
                                        activity.relayHints.firstOrNull()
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
    }
}

@Composable
private fun ProfileStreamCard(
    activity: Nip53.LiveActivity,
    onClick: () -> Unit
) {
    val isLive = activity.status == "live"
    val isPlanned = activity.status == "planned"
    val hasVod = !isLive && activity.recordingUrl != null
    val badgeBg = when {
        isLive -> Color(0xFFE53935)
        isPlanned -> MaterialTheme.colorScheme.primary
        hasVod -> Color(0xFF047857)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeText = if (isLive || isPlanned || hasVod) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    val badgeLabel = when {
        isLive -> if (activity.isAudioSpace) "LIVE SPACE" else "LIVE"
        isPlanned -> "UPCOMING"
        hasVod -> "VOD"
        activity.status == "ended" -> "ENDED"
        else -> "STREAM"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val coverUrl = activity.image?.takeIf { it.isNotBlank() }
            if (coverUrl != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                        .background(Color.Black)
                ) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = activity.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeBg,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = badgeText,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(14.dp)) {
                if (coverUrl == null) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeBg,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = badgeText,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = activity.title?.takeIf { it.isNotBlank() }
                        ?: if (activity.isAudioSpace) "Audio Space" else "Live Stream",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val ts = activity.starts ?: activity.createdAt
                val dateLabel = remember(ts) {
                    if (ts > 0L) {
                        java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(ts * 1000L))
                    } else null
                }
                val viewers = activity.currentParticipants ?: activity.totalParticipants
                val metaLine = buildList {
                    if (dateLabel != null) add(dateLabel)
                    if (viewers != null && viewers > 0) add("$viewers ${if (isLive) "watching" else "viewers"}")
                    if (activity.hashtags.isNotEmpty()) add(activity.hashtags.take(2).joinToString(" ") { "#$it" })
                }.joinToString(" \u00B7 ")
                if (metaLine.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val summary = activity.summary?.takeIf { it.isNotBlank() }
                if (summary != null) {
                    Spacer(Modifier.height(6.dp))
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

private fun formatFollowCount(count: Int): String = when {
    count >= 1_000_000 -> "${count / 1_000_000}.${(count % 1_000_000) / 100_000}M"
    count >= 1_000 -> "${count / 1_000}.${(count % 1_000) / 100}k"
    else -> "$count"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileHeader(
    profile: ProfileData?,
    isOwnProfile: Boolean,
    isFollowing: Boolean,
    onEditProfile: () -> Unit,
    onToggleFollow: () -> Unit,
    nip05Repo: Nip05Repository? = null,
    pubkey: String = "",
    eventRepo: EventRepository? = null,
    onNavigateToProfile: ((String) -> Unit)? = null,
    onSendDm: (() -> Unit)? = null,
    onZapClick: (() -> Unit)? = null,
    followingCount: Int = 0,
    followerCount: Int? = null,
    onFollowingClick: (() -> Unit)? = null,
    onFollowersClick: (() -> Unit)? = null,
    followedBy: List<String> = emptyList(),
    hasWotGraph: Boolean = false,
    isInNetwork: Boolean = false,
    wotVouchCount: Int = 0,
    followsYou: Boolean = false,
    isBlocked: Boolean = false,
    onMuteUser: (() -> Unit)? = null,
    onUnmuteUser: (() -> Unit)? = null,
    onAddToListClick: (() -> Unit)? = null,
    sortContent: (@Composable RowScope.() -> Unit)? = null,
    nip85Assertion: com.wisp.app.repo.Nip85Assertion? = null
) {
    var fullScreenImageUrl by remember { mutableStateOf<String?>(null) }
    val canSign = LocalCanSign.current

    if (fullScreenImageUrl != null) {
        FullScreenImageViewer(
            imageUrl = fullScreenImageUrl!!,
            onDismiss = { fullScreenImageUrl = null }
        )
    }

    // Banner
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        profile?.banner?.let { bannerUrl ->
            AsyncImage(
                model = bannerUrl,
                contentDescription = "Banner",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { fullScreenImageUrl = bannerUrl }
            )
        }
    }

    // Profile info overlapping banner
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.offset(y = (-16).dp)
        ) {
            ProfilePicture(
                url = profile?.picture,
                size = 72,
                showBlockedBadge = isBlocked,
                onClick = profile?.picture?.let { url -> { fullScreenImageUrl = url } }
            )
            Spacer(Modifier.weight(1f))
            if (canSign && isOwnProfile) {
                androidx.compose.material3.Button(
                    onClick = onEditProfile,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(stringResource(R.string.profile_edit), style = MaterialTheme.typography.labelMedium)
                }
            } else if (canSign) {
                // Keep only the primary Follow / Unfollow CTA beside the avatar so narrow
                // screens never clip secondary actions (Favorites, Lists, Block) off-screen.
                Surface(
                    onClick = onToggleFollow,
                    shape = RoundedCornerShape(19.dp),
                    color = if (isFollowing) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary,
                    border = if (isFollowing) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                    modifier = Modifier.height(38.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Icon(
                            imageVector = if (isFollowing) Icons.Default.PersonRemove else Icons.Default.PersonAdd,
                            contentDescription = null,
                            tint = if (isFollowing) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isFollowing) "Unfollow" else "Follow",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isFollowing) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }

        if (canSign && !isOwnProfile) {
            val profileScrupleTipUi = com.wisp.app.ui.component.LocalScrupleTipUi.current
            val profileScrupleVer by remember(pubkey, eventRepo) {
                eventRepo?.profileVersionFor(pubkey) ?: kotlinx.coroutines.flow.MutableStateFlow(0)
            }.collectAsState(initial = 0)
            val profileSupportsScruple = remember(pubkey, profileScrupleVer, profile?.supportsScrupleTips, eventRepo) {
                profile?.supportsScrupleTips == true || eventRepo?.supportsScrupleTips(pubkey) == true
            }
            val favoriteActions = LocalFavoriteAuthorActions.current
            val isFavoriteAuthor = pubkey in favoriteActions.favoritePubkeys

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = (-6).dp)
                    .padding(bottom = 2.dp)
            ) {
                if (onSendDm != null) {
                    Surface(
                        onClick = onSendDm,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.profile_send_message),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }
                if (profile?.lud16 != null && onZapClick != null) {
                    Surface(
                        onClick = onZapClick,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_bolt),
                            contentDescription = "Zap",
                            tint = Color(0xFFFFC107),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                if (profileScrupleTipUi != null && profileSupportsScruple) {
                    Surface(
                        onClick = {
                            profileScrupleTipUi.onRequestTip(
                                com.wisp.app.ui.component.ScrupleTipRequest(
                                    recipientPubkey = pubkey,
                                    recipientLabel = profile?.displayString ?: pubkey.take(12)
                                )
                            )
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_scruple_symbol),
                            contentDescription = "Tip with Scruple eCash",
                            tint = com.wisp.app.ui.component.ScrupleTipGreen,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }
                if (favoriteActions.onToggleFavorite != null) {
                    Surface(
                        onClick = { favoriteActions.onToggleFavorite.invoke(pubkey) },
                        shape = CircleShape,
                        color = if (isFavoriteAuthor) Color(0xFFE53935).copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = if (isFavoriteAuthor) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = stringResource(
                                if (isFavoriteAuthor) R.string.btn_remove_favorite else R.string.btn_add_favorite
                            ),
                            tint = if (isFavoriteAuthor) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }
                if (onAddToListClick != null) {
                    Surface(
                        onClick = onAddToListClick,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FormatListBulleted,
                            contentDescription = stringResource(R.string.profile_add_to_list),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }
                if (onMuteUser != null || onUnmuteUser != null) {
                    Surface(
                        onClick = { if (isBlocked) onUnmuteUser?.invoke() else onMuteUser?.invoke() },
                        shape = CircleShape,
                        color = if (isBlocked) MaterialTheme.colorScheme.error.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Block,
                            contentDescription = if (isBlocked) "Unblock" else "Block",
                            tint = if (isBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = profile?.displayString ?: "",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (followsYou) {
                Text(
                    text = stringResource(R.string.profile_follows_you),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        if (!isOwnProfile && (isFollowing || isInNetwork || hasWotGraph)) {
            Spacer(Modifier.height(4.dp))
            val trusted = isFollowing || isInNetwork
            val badgeBg = if (trusted) Color(0xFF163024) else Color(0xFF2B2418)
            val badgeFg = if (trusted) Color(0xFF6EE7B7) else Color(0xFFFBBF24)
            val vouchSuffix = if (wotVouchCount > 0) {
                " \u00B7 $wotVouchCount ${if (wotVouchCount == 1) "vouch" else "vouches"}"
            } else ""
            val badgeLabel = if (trusted) {
                "In your network$vouchSuffix"
            } else {
                "Outside your network"
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = badgeBg
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg
                    )
                }
            }
        }

        profile?.nip05?.let { nip05 ->
            Nip05Badge(
                nip05 = nip05,
                pubkey = pubkey,
                nip05Repo = nip05Repo,
                verifiedTint = Color(0xFFFF8C00),
                iconLeading = true
            )
        }

        // Quick 1-tap npub copy row
        val npubFull = remember(pubkey) { pubkey.toNpub() }
        val npubClip = androidx.compose.ui.platform.LocalClipboardManager.current
        val npubCtx = LocalContext.current
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(top = 4.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable {
                    npubClip.setText(androidx.compose.ui.text.AnnotatedString(npubFull))
                    android.widget.Toast.makeText(npubCtx, "Copied npub", android.widget.Toast.LENGTH_SHORT).show()
                }
                .padding(vertical = 2.dp, horizontal = 2.dp)
        ) {
            Text(
                text = "${npubFull.take(14)}...${npubFull.takeLast(6)}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = "Copy npub",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(13.dp)
            )
        }

        profile?.about?.let { about ->
            val emojiMap = remember(pubkey) { Nip30.parseEmojiTags(emptyList()) }
            val imetaMap = remember(pubkey) { parseImetaTags(emptyList()) }
            val bioIsLong = remember(about) { about.length > 180 || about.contains('\n') }
            var bioExpanded by remember(pubkey) { mutableStateOf(false) }
            Spacer(Modifier.height(8.dp))
            if (bioIsLong && !bioExpanded) {
                // Clip to ~5 lines of bodyMedium; RichContent renders mentions/hashtags correctly
                Box(modifier = Modifier.heightIn(max = 100.dp).clipToBounds()) {
                    RichContent(
                        content = about,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        plainLinks = true,
                        emojiMap = emojiMap,
                        imetaMap = imetaMap,
                        eventRepo = eventRepo,
                        onProfileClick = onNavigateToProfile
                    )
                }
                androidx.compose.material3.TextButton(
                    onClick = { bioExpanded = true },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                ) {
                    Text(
                        "Read more",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else {
                RichContent(
                    content = about,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    plainLinks = true,
                    emojiMap = emojiMap,
                    imetaMap = imetaMap,
                    eventRepo = eventRepo,
                    onProfileClick = onNavigateToProfile
                )
                if (bioIsLong) {
                    androidx.compose.material3.TextButton(
                        onClick = { bioExpanded = false },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                    ) {
                        Text(
                            "Show less",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        profile?.lud16?.let { lightning ->
            val context = LocalContext.current
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Lightning address", lightning))
                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bolt),
                    contentDescription = "Lightning address",
                    tint = Color(0xFFFFC107),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = lightning,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        val profileScrupleVerRow by remember(pubkey, eventRepo) {
            eventRepo?.profileVersionFor(pubkey) ?: kotlinx.coroutines.flow.MutableStateFlow(0)
        }.collectAsState(initial = 0)
        val scrupleConfigForRow = remember(pubkey, profileScrupleVerRow, eventRepo) {
            eventRepo?.getScrupleTipConfig(pubkey)
        }
        val scruplePkForRow = scrupleConfigForRow?.pubkey ?: profile?.scruplePk
        if (!scruplePkForRow.isNullOrBlank()) {
            val context = LocalContext.current
            val shortPk = "${scruplePkForRow.take(8)}…${scruplePkForRow.takeLast(4)}"
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Scruple tip pubkey", scruplePkForRow))
                    Toast.makeText(context, "Scruple key copied", Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_scruple_logo),
                    contentDescription = "Scruple eCash",
                    tint = Color.Unspecified,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Scruple · $shortPk",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Following / Followers counts row — sort button sits on the right
        if (nip85Assertion != null && (nip85Assertion.hasNetworkWarning || nip85Assertion.rank != null)) {
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (nip85Assertion.hasNetworkWarning) {
                    val parts = buildList {
                        nip85Assertion.reporters?.takeIf { it > 0 }?.let { add("$it reports") }
                        nip85Assertion.muters?.takeIf { it > 0 }?.let { add("$it mutes") }
                    }.joinToString(" · ")
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                    ) {
                        Text(
                            text = "NIP-85 caution · $parts",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                nip85Assertion.rank?.let { rank ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_nip85_shield),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "NIP-85 Rank $rank",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (followingCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .then(if (onFollowingClick != null) Modifier.clickable(onClick = onFollowingClick) else Modifier)
                        .padding(vertical = 2.dp, horizontal = 2.dp)
                ) {
                    Text(
                        text = formatFollowCount(followingCount),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "Following",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(14.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .then(if (onFollowersClick != null) Modifier.clickable(onClick = onFollowersClick) else Modifier)
                    .padding(vertical = 2.dp, horizontal = 2.dp)
            ) {
                Text(
                    text = if (followerCount != null) formatFollowCount(followerCount) else "∞",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "Followers",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (sortContent != null) {
                Spacer(Modifier.weight(1f))
                sortContent()
            }
        }

        // Followed-by avatars row
        if (followedBy.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            val displayPubkeys = followedBy.take(10)
            val othersCount = followedBy.size - displayPubkeys.size
            val avatarSize = 22
            val overlap = 16
            val boxWidth = (avatarSize + (displayPubkeys.size - 1) * overlap).dp
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.width(boxWidth).height(avatarSize.dp)) {
                    displayPubkeys.forEachIndexed { index, pk ->
                        Box(modifier = Modifier.offset(x = (index * overlap).dp)) {
                            ProfilePicture(
                                url = eventRepo?.getProfileData(pk)?.picture,
                                size = avatarSize,
                                onClick = { onNavigateToProfile?.invoke(pk) }
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (othersCount > 0) {
                    Text(
                        text = "+$othersCount others in your network",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun FollowEntryRow(
    entry: Nip02.FollowEntry,
    eventRepo: EventRepository?,
    isFollowing: Boolean,
    isOwnProfile: Boolean,
    onToggleFollow: () -> Unit,
    onClick: () -> Unit
) {
    val profile = eventRepo?.getProfileData(entry.pubkey)
    val displayName = profile?.displayString
        ?: entry.pubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        ProfilePicture(url = profile?.picture, size = 40)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (entry.petname != null) {
                Text(
                    text = entry.petname,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!isOwnProfile) {
            Spacer(Modifier.width(8.dp))
            FollowButton(
                isFollowing = isFollowing,
                onClick = onToggleFollow
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelayRow(relay: RelayConfig) {
    val displayUrl = relay.url
        .removePrefix("wss://")
        .removePrefix("ws://")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(
            text = displayUrl,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (relay.read) {
                Text(
                    text = "R",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.secondaryContainer,
                            RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (relay.write) {
                Text(
                    text = "W",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.tertiaryContainer,
                            RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun HintRelayRow(url: String) {
    val displayUrl = url
        .removePrefix("wss://")
        .removePrefix("ws://")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(
            text = displayUrl,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "hint",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .background(
                    MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(4.dp)
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun AddToListDialog(
    pubkey: String,
    ownLists: List<FollowSet>,
    onAddToList: (String) -> Unit,
    onRemoveFromList: (String) -> Unit,
    onCreateList: ((String, Boolean) -> Unit)?,
    onDismiss: () -> Unit
) {
    var newListName by remember { mutableStateOf("") }
    var newListPrivate by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to List") },
        text = {
            Column {
                if (ownLists.isEmpty()) {
                    Text(
                        "No lists yet. Create one below.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                } else {
                    ownLists.forEach { list ->
                        val isMember = pubkey in list.members
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isMember) onRemoveFromList(list.dTag)
                                    else onAddToList(list.dTag)
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            androidx.compose.material3.Checkbox(
                                checked = isMember,
                                onCheckedChange = {
                                    if (isMember) onRemoveFromList(list.dTag)
                                    else onAddToList(list.dTag)
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                list.name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            if (list.isPrivate) {
                                androidx.compose.material3.Icon(
                                    Icons.Outlined.Lock,
                                    contentDescription = "Private",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                "${list.members.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    androidx.compose.material3.OutlinedTextField(
                        value = newListName,
                        onValueChange = { newListName = it },
                        placeholder = { Text("New list name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = {
                            if (newListName.isNotBlank()) {
                                onCreateList?.invoke(newListName.trim(), newListPrivate)
                                newListName = ""
                                newListPrivate = false
                            }
                        },
                        enabled = newListName.isNotBlank()
                    ) {
                        Text("Create")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    androidx.compose.material3.Icon(
                        Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Private",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(4.dp))
                    androidx.compose.material3.Switch(
                        checked = newListPrivate,
                        onCheckedChange = { newListPrivate = it },
                        modifier = Modifier.height(24.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {}
    )
}

@Composable
private fun LoadMoreButton(onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp)
    ) {
        OutlinedButton(onClick = onClick) {
            Text("Load More")
        }
    }
}

@Composable
private fun FollowerRow(
    profile: ProfileData,
    isFollowing: Boolean,
    onToggleFollow: () -> Unit,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        ProfilePicture(url = profile.picture, size = 40)
        Spacer(Modifier.width(12.dp))
        Text(
            text = profile.displayString,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        FollowButton(isFollowing = isFollowing, onClick = onToggleFollow)
    }
}

@Composable
private fun FeedCrawlingMessage() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp)
    ) {
        Text(
            text = stringResource(R.string.profile_crawling_still),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.profile_crawling_no_results),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EmptyTabContent(message: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private enum class MediaType { IMAGE, VIDEO }

private data class MediaItem(val url: String, val type: MediaType)

@Composable
private fun MediaGridRow(
    items: List<MediaItem>,
    onImageClick: (String) -> Unit,
    onVideoClick: (String) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp)
    ) {
        items.forEach { item ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clickable {
                        when (item.type) {
                            MediaType.IMAGE -> onImageClick(item.url)
                            MediaType.VIDEO -> onVideoClick(item.url)
                        }
                    }
            ) {
                AsyncImage(
                    model = item.url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (item.type == MediaType.VIDEO) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.3f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play video",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }
        }
        // Fill remaining cells in incomplete rows
        repeat(3 - items.size) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun BlockedContentOverlay(onReveal: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .padding(16.dp)
            .background(
                MaterialTheme.colorScheme.errorContainer,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onReveal)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.Block,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(32.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "This user is blocked",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Tap to reveal content",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
private fun ProfilePostRow(
    event: NostrEvent,
    profile: ProfileData?,
    repostPubkey: String?,
    userPubkey: String?,
    pinnedIds: Set<String>,
    listedIds: Set<String>,
    zapAnimatingIds: Set<String>,
    zapInProgressIds: Set<String>,
    eventRepo: EventRepository?,
    relayInfoRepo: RelayInfoRepository?,
    relaySourceVersion: Int,
    translationRepo: TranslationRepository?,
    translationVersion: Int,
    autoTranslate: Boolean,
    contactRepo: ContactRepository,
    nip05Repo: Nip05Repository?,
    resolvedEmojis: Map<String, String>,
    unicodeEmojis: List<String>,
    invoiceNoteActions: com.wisp.app.ui.component.NoteActions?,
    onReply: (NostrEvent) -> Unit,
    onNavigateToProfile: ((String) -> Unit)?,
    onNoteClick: (NostrEvent) -> Unit,
    onQuotedNoteClick: ((String) -> Unit)?,
    onReact: (NostrEvent, String) -> Unit,
    onRepost: (NostrEvent) -> Unit,
    onQuote: (NostrEvent) -> Unit,
    onZap: () -> Unit,
    onToggleFollow: ((String) -> Unit)?,
    onBlockUser: (() -> Unit)?,
    onAddNoteToList: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteEvent: (String, Int) -> Unit,
    onPollVote: (String, List<String>) -> Unit,
    onZapPollVote: (String, Int) -> Unit,
    onOpenEmojiLibrary: (() -> Unit)?
) {
    val engagementVersion by remember(eventRepo, event.id) {
        eventRepo?.engagementVersion(event.id)
            ?: kotlinx.coroutines.flow.MutableStateFlow(0)
    }.collectAsState(initial = 0)
    val likeCount = remember(engagementVersion, event.id) {
        eventRepo?.getReactionCount(event.id) ?: 0
    }
    val replyCount = remember(engagementVersion, event.id) {
        eventRepo?.getReplyCount(event.id) ?: 0
    }
    val repostCount = remember(engagementVersion, event.id) {
        eventRepo?.getRepostCount(event.id) ?: 0
    }
    val zapSats = remember(engagementVersion, event.id) {
        eventRepo?.getZapSats(event.id) ?: 0L
    }
    val userEmojis = remember(engagementVersion, event.id, userPubkey) {
        userPubkey?.let { eventRepo?.getUserReactionEmojis(event.id, it) } ?: emptySet()
    }
    val reactionDetails = remember(engagementVersion, event.id) {
        eventRepo?.getReactionDetails(event.id) ?: emptyMap()
    }
    val zapDetails = remember(engagementVersion, event.id) {
        eventRepo?.getZapDetails(event.id) ?: emptyList()
    }
    val relayIcons = remember(relaySourceVersion, event.id) {
        eventRepo?.getEventRelays(event.id)?.map { url ->
            url to relayInfoRepo?.getIconUrl(url)
        } ?: emptyList()
    }
    val profileRepostPubkeys = remember(repostPubkey) {
        if (repostPubkey != null) listOf(repostPubkey) else emptyList()
    }
    val profileRepostBlockHeight = remember(repostPubkey, engagementVersion, event.id) {
        if (repostPubkey != null) eventRepo?.getRepostBlockHeight(event.id) else null
    }
    val hasUserReposted = remember(engagementVersion, event.id) {
        eventRepo?.hasUserReposted(event.id) == true
    }
    val hasUserZapped = remember(engagementVersion, event.id) {
        eventRepo?.hasUserZapped(event.id) == true
    }
    val eventReactionEmojiUrls = remember(engagementVersion, event.id) {
        eventRepo?.getReactionEmojiUrls(event.id) ?: emptyMap()
    }
    val rootTranslationState = remember(translationVersion, event.id) {
        translationRepo?.getState(event.id) ?: com.wisp.app.repo.TranslationState()
    }
    val rootPollVoteCounts = remember(engagementVersion, event.id) {
        if (event.kind == 1068) eventRepo?.getPollVoteCounts(event.id) ?: emptyMap() else emptyMap()
    }
    val rootPollTotalVotes = remember(engagementVersion, event.id) {
        if (event.kind == 1068) eventRepo?.getPollTotalVotes(event.id) ?: 0 else 0
    }
    val rootUserPollVotes = remember(engagementVersion, event.id) {
        if (event.kind == 1068) eventRepo?.getUserPollVotes(event.id) ?: emptyList() else emptyList()
    }
    val rootZapPollSatsCounts = remember(engagementVersion, event.id) {
        if (event.kind == 6969) eventRepo?.getZapPollSatsCounts(event.id) ?: emptyMap() else emptyMap()
    }
    val rootZapPollTotalSats = remember(engagementVersion, event.id) {
        if (event.kind == 6969) eventRepo?.getZapPollTotalSats(event.id) ?: 0L else 0L
    }
    val rootUserZapPollVote = remember(engagementVersion, event.id) {
        if (event.kind == 6969) eventRepo?.getUserZapPollVote(event.id) else null
    }
    if (isGalleryEvent(event)) {
        GalleryCard(
            event = event,
            profile = if (repostPubkey != null) eventRepo?.getProfileData(event.pubkey) else profile,
            onReply = { onReply(event) },
            onProfileClick = { onNavigateToProfile?.invoke(event.pubkey) },
            onNavigateToProfile = onNavigateToProfile,
            onNoteClick = { onNoteClick(event) },
            onQuotedNoteClick = onQuotedNoteClick,
            onReact = { emoji -> onReact(event, emoji) },
            onRepost = { onRepost(event) },
            onQuote = { onQuote(event) },
            userReactionEmojis = userEmojis,
            hasUserReposted = hasUserReposted,
            onZap = onZap,
            hasUserZapped = hasUserZapped,
            likeCount = likeCount,
            replyCount = replyCount,
            repostCount = repostCount,
            zapSats = zapSats,
            isZapAnimating = event.id in zapAnimatingIds,
            isZapInProgress = event.id in zapInProgressIds,
            eventRepo = eventRepo,
            repostPubkeys = profileRepostPubkeys,
            repostBlockHeight = profileRepostBlockHeight,
            reactionDetails = reactionDetails,
            zapDetails = zapDetails,
            reactionEmojiUrls = eventReactionEmojiUrls,
            relayIcons = relayIcons,
            onNavigateToProfileFromDetails = onNavigateToProfile,
            onFollowAuthor = { onToggleFollow?.invoke(event.pubkey) },
            onBlockAuthor = { onBlockUser?.invoke() },
            isFollowingAuthor = contactRepo.isFollowing(event.pubkey),
            isOwnEvent = event.pubkey == userPubkey,
            nip05Repo = nip05Repo,
            onAddToList = { onAddNoteToList(event.id) },
            isInList = event.id in listedIds,
            onPin = { onTogglePin(event.id) },
            isPinned = event.id in pinnedIds,
            onDelete = { onDeleteEvent(event.id, event.kind) },
            resolvedEmojis = resolvedEmojis,
            unicodeEmojis = unicodeEmojis,
            onOpenEmojiLibrary = onOpenEmojiLibrary,
            noteActions = invoiceNoteActions,
            bypassContentFilterShield = true
        )
        return
    }
    PostCard(
        event = event,
        profile = if (repostPubkey != null) eventRepo?.getProfileData(event.pubkey) else profile,
        bypassContentFilterShield = true,
        onReply = { onReply(event) },
        onProfileClick = { onNavigateToProfile?.invoke(event.pubkey) },
        onNavigateToProfile = onNavigateToProfile,
        onNoteClick = { onNoteClick(event) },
        onQuotedNoteClick = onQuotedNoteClick,
        onReact = { emoji -> onReact(event, emoji) },
        onRepost = { onRepost(event) },
        onQuote = { onQuote(event) },
        userReactionEmojis = userEmojis,
        hasUserReposted = hasUserReposted,
        onZap = onZap,
        hasUserZapped = hasUserZapped,
        likeCount = likeCount,
        replyCount = replyCount,
        repostCount = repostCount,
        zapSats = zapSats,
        isZapAnimating = event.id in zapAnimatingIds,
        isZapInProgress = event.id in zapInProgressIds,
        eventRepo = eventRepo,
        repostPubkeys = profileRepostPubkeys,
        repostBlockHeight = profileRepostBlockHeight,
        reactionDetails = reactionDetails,
        zapDetails = zapDetails,
        reactionEmojiUrls = eventReactionEmojiUrls,
        relayIcons = relayIcons,
        onNavigateToProfileFromDetails = onNavigateToProfile,
        onFollowAuthor = { onToggleFollow?.invoke(event.pubkey) },
        onBlockAuthor = { onBlockUser?.invoke() },
        isFollowingAuthor = contactRepo.isFollowing(event.pubkey),
        isOwnEvent = event.pubkey == userPubkey,
        nip05Repo = nip05Repo,
        onAddToList = { onAddNoteToList(event.id) },
        isInList = event.id in listedIds,
        onPin = { onTogglePin(event.id) },
        isPinned = event.id in pinnedIds,
        onDelete = { onDeleteEvent(event.id, event.kind) },
        translationState = rootTranslationState,
        onTranslate = { translationRepo?.translate(event.id, event.content) },
        autoTranslate = autoTranslate,
        pollVoteCounts = rootPollVoteCounts,
        pollTotalVotes = rootPollTotalVotes,
        userPollVotes = rootUserPollVotes,
        onPollVote = { optionIds -> onPollVote(event.id, optionIds) },
        zapPollSatsCounts = rootZapPollSatsCounts,
        zapPollTotalSats = rootZapPollTotalSats,
        userZapPollVote = rootUserZapPollVote,
        onZapPollVote = { idx -> onZapPollVote(event.id, idx) },
        resolvedEmojis = resolvedEmojis,
        unicodeEmojis = unicodeEmojis,
        onOpenEmojiLibrary = onOpenEmojiLibrary,
        noteActions = invoiceNoteActions
    )
}

@Composable
private fun ProfileReactionFeedRow(
    entry: ProfileFeedEntry.Reaction,
    actorName: String,
    eventRepo: EventRepository?,
    onClickTarget: () -> Unit,
    onProfileClick: ((String) -> Unit)?
) {
    val targetAuthorProfile = entry.targetEvent?.pubkey?.let { eventRepo?.getProfileData(it) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClickTarget)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "$actorName reacted",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            if (entry.emojiUrl != null) {
                AsyncImage(
                    model = entry.emojiUrl,
                    contentDescription = entry.emoji,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Text(
                    text = if (entry.emoji == "+") "👍" else entry.emoji,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = android.text.format.DateUtils.getRelativeTimeSpanString(
                    entry.reactionEvent.created_at * 1000L,
                    System.currentTimeMillis(),
                    android.text.format.DateUtils.MINUTE_IN_MILLIS
                ).toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(6.dp))
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                val target = entry.targetEvent
                if (target != null) {
                    val authorLabel = targetAuthorProfile?.displayString ?: target.pubkey.take(10)
                    Text(
                        text = authorLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(enabled = onProfileClick != null) {
                            onProfileClick?.invoke(target.pubkey)
                        }
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = target.content.ifBlank { "[media post]" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "Note ${entry.targetEventId.take(12)}...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}


