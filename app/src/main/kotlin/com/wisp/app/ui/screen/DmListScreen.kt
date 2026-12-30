package com.wisp.app.ui.screen

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.runtime.Composable
import com.wisp.app.ui.component.InlineSearchAccordionBar
import com.wisp.app.ui.component.NonPillDropdownTrigger
import com.wisp.app.ui.component.WispDropdownOption
import com.wisp.app.ui.component.WispTextDropdownMenu
import com.wisp.app.ui.component.SearchActionButton
import com.wisp.app.ui.component.TopBarLogoButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wisp.app.R
import com.wisp.app.nostr.DmConversation
import com.wisp.app.nostr.toNpub
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.GroupRoom
import com.wisp.app.ui.component.GroupCard
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.viewmodel.DmListViewModel
import com.wisp.app.viewmodel.ForumsViewModel
import com.wisp.app.ui.theme.wispSwitchColors
import com.wisp.app.viewmodel.GroupListViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun normalizeChatHubTab(tab: Int): Int = if (tab == 2) 2 else 0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DmListScreen(
    viewModel: DmListViewModel,
    groupListViewModel: GroupListViewModel,
    forumsViewModel: ForumsViewModel,
    eventRepo: EventRepository,
    pendingScrollToTop: Boolean = false,
    onScrollToTopConsumed: () -> Unit = {},
    userPubkey: String? = null,
    signer: NostrSigner? = null,
    onOpenDrawer: () -> Unit = {},
    onSearch: () -> Unit = {},
    onSearchQuery: (String) -> Unit = { onSearch() },
    onConversation: (DmConversation) -> Unit,
    onNewGroupDm: () -> Unit = {},
    onGroupRoom: (relayUrl: String, groupId: String) -> Unit = { _, _ -> },
    onQueueProfileFetches: (Collection<String>) -> Unit = {}
) {
    val conversations by viewModel.conversationList.collectAsState()
    val unreadConversationKeys by viewModel.unreadConversationKeys.collectAsState()
    val groups by groupListViewModel.groups.collectAsState()
    val forumsState by forumsViewModel.uiState.collectAsState()
    val dmListState = rememberLazyListState()
    val groupListState = rememberLazyListState()
    val forumListState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val effectiveTab = normalizeChatHubTab(selectedTab)
    LaunchedEffect(selectedTab) {
        if (selectedTab != effectiveTab) selectedTab = effectiveTab
    }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showNewForumTopicDialog by remember { mutableStateOf(false) }
    var pendingDismissConvo by remember { mutableStateOf<DmConversation?>(null) }

    LaunchedEffect(pendingScrollToTop) {
        if (pendingScrollToTop) {
            onScrollToTopConsumed()
            // Launch on screen scope so resetting pendingScrollToTop=false does not cancel the animation.
            scrollScope.launch {
                when (effectiveTab) {
                    0 -> dmListState.animateScrollToItem(0)
                    else -> forumListState.animateScrollToItem(0)
                }
            }
        }
    }
    var showJoinDialog by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showDiscoverSheet by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showTabDropdown by remember { mutableStateOf(false) }
    var joinError by remember { mutableStateOf<GroupListViewModel.JoinError?>(null) }
    var adminError by remember { mutableStateOf<GroupListViewModel.AdminError?>(null) }

    // Collect one-shot join rejections from the relay and surface them as a dialog.
    LaunchedEffect(groupListViewModel) {
        groupListViewModel.joinErrors.collect { joinError = it }
    }
    // Admin-action rejections (create group / invite / edit / kick / leave / delete) that
    // would otherwise fail silently. A shared dialog tells the admin what the relay said.
    LaunchedEffect(groupListViewModel) {
        groupListViewModel.adminErrors.collect { adminError = it }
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
                        .height(56.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TopBarLogoButton(onClick = onOpenDrawer)
                        Text(
                            text = "Chat",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                        )
                        val dmCtx = androidx.compose.ui.platform.LocalContext.current
                        val dmDataSaving by com.wisp.app.repo.InterfacePreferences.effectiveMobileDataSavingFlow(dmCtx).collectAsState()
                        com.wisp.app.ui.component.DataSaverStatusIndicator(active = dmDataSaving)
                        SearchActionButton(
                            active = searchExpanded,
                            onClick = {
                                searchExpanded = !searchExpanded
                                if (!searchExpanded) searchQuery = ""
                            }
                        )
                    }
                }
                // Flat borderless 2-tab strip: DMs | Forums (1-tap switching, zero pill boxes)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val chatTabs = listOf(
                        0 to "DMs",
                        2 to stringResource(R.string.tab_forums)
                    )
                    chatTabs.forEach { (tabIndex, label) ->
                        val active = effectiveTab == tabIndex
                        val contentColor = if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedTab = tabIndex }
                                .padding(top = 6.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.65f)
                                    .height(2.dp)
                                    .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    thickness = 0.5.dp
                )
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
        },
        floatingActionButton = {
            val showForumsFab = effectiveTab == 2 && signer != null &&
                forumsState.selectedTopic == null && !forumsState.loadingTopics
            if (effectiveTab != 2 || showForumsFab) {
                Box {
                    FloatingActionButton(
                        onClick = {
                            when (effectiveTab) {
                                0 -> onNewGroupDm()
                                else -> showNewForumTopicDialog = true
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primary
                    ) {
                        when (effectiveTab) {
                            0 -> Icon(Icons.Outlined.Edit, contentDescription = "New Message")
                            else -> Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.forums_new_topic_title))
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val unreadGroups by groupListViewModel.unreadGroups.collectAsState()
            val notifiedGroups by groupListViewModel.notifiedGroups.collectAsState()

            val trimmedQuery = searchQuery.trim().lowercase()
            val filteredConversations = remember(conversations, trimmedQuery) {
                if (trimmedQuery.isEmpty()) conversations
                else conversations.filter { conv ->
                    val peerName = eventRepo.getProfileData(conv.peerPubkey)?.displayString?.lowercase().orEmpty()
                    peerName.contains(trimmedQuery) ||
                        conv.messages.lastOrNull()?.content?.lowercase()?.contains(trimmedQuery) == true
                }
            }
            val filteredGroups = remember(groups, trimmedQuery) {
                if (trimmedQuery.isEmpty()) groups
                else groups.filter { g ->
                    (g.metadata?.name ?: g.groupId).lowercase().contains(trimmedQuery)
                }
            }

            when (effectiveTab) {
                0 -> DmListContent(
                    conversations = filteredConversations,
                    unreadConversationKeys = unreadConversationKeys,
                    userPubkey = userPubkey,
                    eventRepo = eventRepo,
                    listState = dmListState,
                    onConversation = onConversation,
                    onRequestDismiss = { convo -> pendingDismissConvo = convo }
                )
                else -> ForumsContent(
                    viewModel = forumsViewModel,
                    eventRepo = eventRepo,
                    listState = forumListState,
                    userPubkey = userPubkey,
                    signer = signer,
                    searchQuery = searchQuery,
                    showNewTopicDialog = showNewForumTopicDialog,
                    onDismissNewTopicDialog = { showNewForumTopicDialog = false },
                    onOpenNewTopicDialog = { showNewForumTopicDialog = true },
                    onAuthorPubkeysDiscovered = onQueueProfileFetches
                )
            }
        }
    }

    pendingDismissConvo?.let { convo ->
        val peerTitle = if (convo.isGroup) {
            "this group conversation"
        } else {
            eventRepo.getProfileData(convo.peerPubkey)?.displayString
                ?: convo.peerPubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }
        }
        AlertDialog(
            onDismissRequest = { pendingDismissConvo = null },
            title = { Text("Remove conversation?") },
            text = {
                Text(
                    "Remove $peerTitle from your DM list on this device? New messages sent later will start a fresh thread."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dismissConversation(convo.conversationKey)
                        pendingDismissConvo = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDismissConvo = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    if (showJoinDialog) {
        JoinGroupDialog(
            onDismiss = { showJoinDialog = false },
            onJoin = { relayUrl, groupId, inviteCode ->
                showJoinDialog = false
                groupListViewModel.joinGroup(relayUrl, groupId, signer, inviteCode)
            }
        )
    }

    if (showCreateDialog) {
        CreateGroupDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { relayUrl, name, isPrivate, isClosed, isRestricted, isHidden ->
                showCreateDialog = false
                groupListViewModel.createGroup(relayUrl, name, signer,
                    isPrivate = isPrivate,
                    isClosed = isClosed,
                    isRestricted = isRestricted,
                    isHidden = isHidden)
            }
        )
    }

    if (showDiscoverSheet) {
        DiscoverGroupsSheet(
            groupListViewModel = groupListViewModel,
            eventRepo = eventRepo,
            onDismiss = { showDiscoverSheet = false },
            onJoin = { relayUrl, groupId ->
                showDiscoverSheet = false
                groupListViewModel.joinGroup(relayUrl, groupId, signer)
            }
        )
    }

    joinError?.let { err ->
        AlertDialog(
            onDismissRequest = { joinError = null },
            title = { Text(stringResource(R.string.title_join_rejected)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.msg_join_rejected_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (err.message.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Relay said: ${err.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { joinError = null }) {
                    Text(stringResource(R.string.btn_ok))
                }
            }
        )
    }

    adminError?.let { err ->
        AlertDialog(
            onDismissRequest = { adminError = null },
            title = { Text("Action failed") },
            text = {
                Column {
                    Text(
                        "The relay rejected this action.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Step: ${err.action}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (err.message.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Relay said: ${err.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { adminError = null }) {
                    Text(stringResource(R.string.btn_ok))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DmListContent(
    conversations: List<DmConversation>,
    unreadConversationKeys: Set<String>,
    userPubkey: String? = null,
    eventRepo: EventRepository,
    listState: LazyListState,
    onConversation: (DmConversation) -> Unit,
    onRequestDismiss: (DmConversation) -> Unit
) {
    if (conversations.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(64.dp))
            Text(
                stringResource(R.string.error_no_messages),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.error_send_message_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 84.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(items = conversations, key = { it.conversationKey }, contentType = { "conversation" }) { convo ->
                val isUnread = convo.conversationKey in unreadConversationKeys
                val dismissState = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                        if (value == SwipeToDismissBoxValue.EndToStart) {
                            onRequestDismiss(convo)
                        }
                        // Return false so row snaps back until user confirms in dialog
                        false
                    }
                )
                SwipeToDismissBox(
                    state = dismissState,
                    enableDismissFromStartToEnd = false,
                    enableDismissFromEndToStart = true,
                    backgroundContent = {
                        val swiping = dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    if (swiping) MaterialTheme.colorScheme.errorContainer
                                    else Color.Transparent
                                )
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            if (swiping) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Remove conversation",
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                ) {
                    ConversationRow(
                        convo = convo,
                        isUnread = isUnread,
                        userPubkey = userPubkey,
                        eventRepo = eventRepo,
                        onClick = { onConversation(convo) }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun GroupListContent(
    groups: List<GroupRoom>,
    eventRepo: EventRepository,
    listState: LazyListState,
    onGroupRoom: (relayUrl: String, groupId: String) -> Unit,
    unreadGroups: Set<String> = emptySet(),
    notifiedGroups: Set<String> = emptySet(),
    onToggleNotify: (relayUrl: String, groupId: String, enabled: Boolean) -> Unit = { _, _, _ -> }
) {
    if (groups.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(64.dp))
            Text(
                stringResource(R.string.error_no_chat_rooms),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.error_join_room_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 84.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(items = groups, key = { "${it.relayUrl}|${it.groupId}" }) { room ->
                val key = "${room.relayUrl}|${room.groupId}"
                GroupRoomRow(
                    room = room,
                    hasUnread = key in unreadGroups,
                    isNotified = key in notifiedGroups,
                    onToggleNotify = { enabled -> onToggleNotify(room.relayUrl, room.groupId, enabled) },
                    onClick = { onGroupRoom(room.relayUrl, room.groupId) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun GroupRoomRow(
    room: GroupRoom,
    hasUnread: Boolean = false,
    isNotified: Boolean = false,
    onToggleNotify: (Boolean) -> Unit = {},
    onClick: () -> Unit
) {
    val lastMsg = room.messages.lastOrNull()
    val displayName = room.metadata?.name ?: room.groupId.ifEmpty { room.relayUrl }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(start = 4.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)
    ) {
        IconButton(
            onClick = { onToggleNotify(!isNotified) },
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                if (isNotified) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                contentDescription = stringResource(
                    if (isNotified) R.string.cd_unmute_notifications else R.string.cd_mute_notifications
                ),
                tint = if (isNotified) MaterialTheme.colorScheme.primary
                       else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(4.dp))
        Box {
            ProfilePicture(url = room.metadata?.picture, size = 40)
            if (hasUnread) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .align(Alignment.TopEnd)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val preview = lastMsg?.content ?: room.metadata?.about ?: room.relayUrl
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (room.lastMessageAt > 0L) {
            Text(
                text = formatTimestamp(room.lastMessageAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun JoinGroupDialog(
    onDismiss: () -> Unit,
    onJoin: (relayUrl: String, groupId: String, inviteCode: String?) -> Unit
) {
    var inviteLink by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_join_chat_room)) },
        text = {
            Column {
                OutlinedTextField(
                    value = inviteLink,
                    onValueChange = { inviteLink = it; showError = false },
                    label = { Text(stringResource(R.string.label_invite_link)) },
                    placeholder = { Text("chat.wisp.talk'roomid") },
                    singleLine = true,
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.error_invalid_invite_link)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsed = com.wisp.app.nostr.Nip29.parseInviteLink(inviteLink.trim())
                    if (parsed != null) {
                        onJoin(parsed.first, parsed.second, parsed.third)
                    } else {
                        showError = true
                    }
                }
            ) {
                Text(stringResource(R.string.action_join))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Composable
private fun CreateGroupDialog(
    onDismiss: () -> Unit,
    onCreate: (
        relayUrl: String,
        name: String,
        isPrivate: Boolean,
        isClosed: Boolean,
        isRestricted: Boolean,
        isHidden: Boolean
    ) -> Unit
) {
    var groupName by remember { mutableStateOf("") }
    var relayUrl by remember { mutableStateOf(com.wisp.app.nostr.Nip29.DEFAULT_GROUP_RELAYS.first()) }
    var isPrivate by remember { mutableStateOf(false) }
    var isClosed by remember { mutableStateOf(false) }
    var isRestricted by remember { mutableStateOf(false) }
    var isHidden by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_create_group)) },
        text = {
            Column {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = { groupName = it },
                    label = { Text(stringResource(R.string.label_group_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text(stringResource(R.string.label_relay_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                GroupFlagSwitch(
                    label = stringResource(R.string.group_flag_private_label),
                    description = stringResource(R.string.group_flag_private_desc),
                    checked = isPrivate,
                    onCheckedChange = { isPrivate = it }
                )
                GroupFlagSwitch(
                    label = stringResource(R.string.group_flag_closed_label),
                    description = stringResource(R.string.group_flag_closed_desc),
                    checked = isClosed,
                    onCheckedChange = { isClosed = it }
                )
                GroupFlagSwitch(
                    label = stringResource(R.string.group_flag_restricted_label),
                    description = stringResource(R.string.group_flag_restricted_desc),
                    checked = isRestricted,
                    onCheckedChange = { isRestricted = it }
                )
                GroupFlagSwitch(
                    label = stringResource(R.string.group_flag_hidden_label),
                    description = stringResource(R.string.group_flag_hidden_desc),
                    checked = isHidden,
                    onCheckedChange = { isHidden = it }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val url = relayUrl.trim()
                    if (url.isNotEmpty()) onCreate(
                        url, groupName.trim(),
                        isPrivate, isClosed, isRestricted, isHidden
                    )
                }
            ) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Composable
private fun GroupFlagSwitch(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface)
            Text(description, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = wispSwitchColors())
    }
}

@Composable
private fun ConversationRow(
    convo: DmConversation,
    isUnread: Boolean = false,
    userPubkey: String? = null,
    eventRepo: EventRepository,
    onClick: () -> Unit
) {
    val lastMsg = convo.messages.lastOrNull()
    val rowBg = if (isUnread) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            .let { tint ->
                androidx.compose.ui.graphics.Color(
                    red = tint.red * tint.alpha + MaterialTheme.colorScheme.background.red * (1f - tint.alpha),
                    green = tint.green * tint.alpha + MaterialTheme.colorScheme.background.green * (1f - tint.alpha),
                    blue = tint.blue * tint.alpha + MaterialTheme.colorScheme.background.blue * (1f - tint.alpha),
                    alpha = 1f
                )
            }
    } else {
        MaterialTheme.colorScheme.background
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Box {
            if (convo.isGroup) {
                GroupAvatarCluster(participants = convo.participants, eventRepo = eventRepo)
            } else {
                val profile = remember(convo.peerPubkey) { eventRepo.getProfileData(convo.peerPubkey) }
                ProfilePicture(url = profile?.picture)
            }
            if (isUnread) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .align(Alignment.TopEnd)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            val displayName = if (convo.isGroup) {
                convo.participants.take(3).joinToString(", ") { pk ->
                    eventRepo.getProfileData(pk)?.displayString ?: pk.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }
                }.let { if (convo.participants.size > 3) "$it +${convo.participants.size - 3}" else it }
            } else {
                eventRepo.getProfileData(convo.peerPubkey)?.displayString
                    ?: convo.peerPubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }
            }

            Text(
                text = displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            lastMsg?.let {
                val previewText = formatDmListPreview(
                    message = it,
                    isSelf = userPubkey != null && it.senderPubkey.equals(userPubkey, ignoreCase = true)
                )
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Text(
            text = formatTimestamp(convo.lastMessageAt),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private val DM_NOTE_URI_REGEX = Regex("^nostr:(nevent1|note1|naddr1)[a-z0-9]+$", RegexOption.IGNORE_CASE)
private val DM_IMAGE_URL_REGEX = Regex("^https?://\\S+\\.(png|jpe?g|gif|webp)(\\?\\S*)?$", RegexOption.IGNORE_CASE)
private val DM_VIDEO_URL_REGEX = Regex("^https?://\\S+\\.(mp4|mov|webm|m3u8)(\\?\\S*)?$", RegexOption.IGNORE_CASE)

internal fun formatDmListPreview(message: com.wisp.app.nostr.DmMessage, isSelf: Boolean): String {
    val body = message.encryptedFileMetadata?.let { meta ->
        if (meta.mimeType.startsWith("image/", ignoreCase = true)) "Sent an image" else "Sent an encrypted file"
    } ?: run {
        val trimmed = message.content.trim()
        when {
            DM_NOTE_URI_REGEX.matches(trimmed) -> "Shared a note"
            DM_IMAGE_URL_REGEX.matches(trimmed) -> "Sent an image"
            DM_VIDEO_URL_REGEX.matches(trimmed) -> "Sent a video"
            else -> trimmed.replace(Regex("nostr:(nevent1|note1|naddr1|nprofile1|npub1)[a-z0-9]+", RegexOption.IGNORE_CASE), "[nostr]")
        }
    }
    return if (isSelf) "You: $body" else body
}

@Composable
private fun GroupAvatarCluster(participants: List<String>, eventRepo: EventRepository) {
    Box(modifier = Modifier.size(48.dp)) {
        participants.take(3).forEachIndexed { i, pubkey ->
            val profile = remember(pubkey) { eventRepo.getProfileData(pubkey) }
            ProfilePicture(
                url = profile?.picture,
                size = 28,
                modifier = Modifier
                    .align(
                        when (i) {
                            0 -> Alignment.TopStart
                            1 -> Alignment.TopEnd
                            else -> Alignment.BottomCenter
                        }
                    )
                    .offset(
                        x = when (i) { 1 -> 4.dp; 2 -> 2.dp; else -> 0.dp },
                        y = when (i) { 2 -> 4.dp; else -> 0.dp }
                    )
            )
        }
    }
}

private val timeFormat = SimpleDateFormat("MMM d", Locale.US)
private val timeYearFormat = SimpleDateFormat("MMM d, yyyy", Locale.US)

private fun formatTimestamp(epoch: Long): String {
    if (epoch == 0L) return ""
    val date = Date(epoch * 1000)
    val cal = java.util.Calendar.getInstance()
    val currentYear = cal.get(java.util.Calendar.YEAR)
    cal.time = date
    return if (cal.get(java.util.Calendar.YEAR) != currentYear) {
        timeYearFormat.format(date)
    } else {
        timeFormat.format(date)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverGroupsSheet(
    groupListViewModel: GroupListViewModel,
    eventRepo: EventRepository,
    onDismiss: () -> Unit,
    onJoin: (relayUrl: String, groupId: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val discoveredGroups by groupListViewModel.discoveredGroups.collectAsState()
    val isLoading by groupListViewModel.discoveryLoading.collectAsState()

    LaunchedEffect(Unit) {
        groupListViewModel.discoverGroups()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            Text(
                text = stringResource(R.string.title_discover_groups),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )

            if (isLoading && discoveredGroups.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(48.dp)
                ) {
                    CircularProgressIndicator()
                }
            } else if (discoveredGroups.isEmpty() && !isLoading) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.profile_no_groups),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn {
                    items(
                        items = discoveredGroups,
                        key = { "${it.relayUrl}|${it.metadata.groupId}" }
                    ) { group ->
                        Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                            GroupCard(
                                relayUrl = group.relayUrl,
                                groupId = group.metadata.groupId,
                                initialMetadata = group.metadata,
                                initialMembers = group.members,
                                onClick = { onJoin(group.relayUrl, group.metadata.groupId) },
                                eventRepo = eventRepo
                            )
                        }
                    }
                    if (isLoading) {
                        item {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}
