package com.wisp.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisp.app.R
import com.wisp.app.nostr.Nip7dForum
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.SafeHttp
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.repo.EventRepository
import com.wisp.app.ui.component.NsecPasteGuard
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.viewmodel.ForumsViewModel

private val BadgeGreen = Color(0xFF047857)
private val BadgeAmber = Color(0xFFB45309)
private val BadgeRed = Color(0xFFDC2626)

@Composable
fun ForumsContent(
    viewModel: ForumsViewModel,
    eventRepo: EventRepository,
    listState: LazyListState,
    userPubkey: String?,
    signer: NostrSigner?,
    searchQuery: String = "",
    showNewTopicDialog: Boolean = false,
    onDismissNewTopicDialog: () -> Unit = {},
    onOpenNewTopicDialog: () -> Unit = {},
    onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val uriHandler = LocalUriHandler.current

    var showAddForumDialog by remember { mutableStateOf(false) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    val openSafeExternalUrl: (String) -> Unit = { raw ->
        val safe = SafeHttp.validateHttpsUrl(raw)
        if (safe != null) {
            if (HttpClientFactory.isTorActive()) {
                pendingExternalUrl = safe
            } else {
                runCatching { uriHandler.openUri(safe) }
            }
        }
    }

    LaunchedEffect(userPubkey, signer?.pubkeyHex) {
        viewModel.ensureLoaded(signer, userPubkey, onAuthorPubkeysDiscovered)
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.disconnect()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Forum relay selector strip (flat borderless underline tabs)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            state.forums.forEach { forum ->
                val active = forum.url.trimEnd('/').equals(state.activeRelayUrl.trimEnd('/'), ignoreCase = true)
                val removable = !Nip7dForum.isDefaultForum(forum.url)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable {
                            viewModel.selectForum(forum.url, signer, userPubkey, onAuthorPubkeysDiscovered)
                        }
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = forum.name,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (removable) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.forums_remove_relay),
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable {
                                        viewModel.removeForum(forum.url, signer, userPubkey, onAuthorPubkeysDiscovered)
                                    },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(if (active) 24.dp else 0.dp)
                            .height(2.dp)
                            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .clickable { showAddForumDialog = true }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.forums_add_relay),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Relay metadata + admission status strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_forums),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            AdmissionBadge(state.admissionState)
            Text(
                text = state.nip11?.name?.takeIf { it.isNotBlank() }
                    ?: state.activeForum?.name
                    ?: Nip7dForum.displayHostForRelay(state.activeRelayUrl),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val webUrl = state.activeForum?.webUrl
                ?: Nip7dForum.httpBaseUrlForRelay(state.activeRelayUrl)
            if (webUrl != null) {
                IconButton(
                    onClick = { openSafeExternalUrl(webUrl) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInBrowser,
                        contentDescription = stringResource(R.string.forums_open_full),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = { viewModel.refresh(signer, userPubkey, onAuthorPubkeysDiscovered) },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.forums_refresh),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Error / Status feedback banner
        val bannerText = state.errorMessage ?: state.statusMessage
        if (bannerText != null) {
            val isError = state.errorMessage != null
            Surface(
                color = if (isError) BadgeRed.copy(alpha = 0.14f) else BadgeGreen.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = bannerText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) BadgeRed else BadgeGreen,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.btn_ok),
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { viewModel.clearBanner() },
                        tint = if (isError) BadgeRed else BadgeGreen
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), thickness = 0.5.dp)

        // Body: either Topic Detail or Topic List
        val selectedTopic = state.selectedTopic
        if (selectedTopic != null) {
            ForumTopicDetailView(
                topic = selectedTopic,
                replies = state.replies,
                loadingReplies = state.loadingReplies,
                publishing = state.publishing,
                reactedEventIds = state.reactedEventIds,
                eventRepo = eventRepo,
                userPubkey = userPubkey,
                canSign = signer != null,
                onBack = { viewModel.closeTopic() },
                onReact = { target -> viewModel.reactToEvent(target, signer = signer) },
                onDelete = { target -> viewModel.deleteOwnEvent(target, signer = signer) },
                onPostReply = { text, clearInput ->
                    viewModel.postReply(text, signer, onSuccess = clearInput)
                }
            )
        } else {
            val trimmedQuery = searchQuery.trim().lowercase()
            val visibleTopics = remember(state.topics, state.selectedBoard, trimmedQuery) {
                state.topics.filter { topic ->
                    val boardOk = state.selectedBoard == "all" || topic.boardSlug == state.selectedBoard
                    val searchOk = trimmedQuery.isEmpty() ||
                        topic.title.lowercase().contains(trimmedQuery) ||
                        topic.boardSlug.lowercase().contains(trimmedQuery) ||
                        topic.event.content.lowercase().contains(trimmedQuery)
                    boardOk && searchOk
                }
            }

            if (state.boards.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BoardFilterChip(
                        label = "All (${state.topics.size})",
                        selected = state.selectedBoard == "all",
                        onClick = { viewModel.selectBoard("all") }
                    )
                    state.boards.forEach { (slug, count) ->
                        BoardFilterChip(
                            label = "#$slug ($count)",
                            selected = state.selectedBoard == slug,
                            onClick = { viewModel.selectBoard(slug) }
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), thickness = 0.5.dp)
            }

            when {
                state.loadingTopics -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = stringResource(
                                    R.string.forums_connecting,
                                    state.activeForum?.name ?: Nip7dForum.displayHostForRelay(state.activeRelayUrl)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                state.admissionState == Nip7dForum.AdmissionState.REQUIRED && state.topics.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = state.activeForum?.name
                                ?: state.nip11?.name
                                ?: stringResource(R.string.forums_protected_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = state.restrictedMessage?.takeIf { it.isNotBlank() }?.let { "Relay notice: $it" }
                                ?: stringResource(R.string.forums_not_whitelisted_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val gateUrl = state.nip11?.paymentsUrl ?: state.activeForum?.paymentsUrl
                        if (gateUrl != null) {
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { openSafeExternalUrl(gateUrl) }) {
                                Text(stringResource(R.string.forums_open_admission_gate))
                            }
                        }
                    }
                }

                visibleTopics.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_forums),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.forums_empty_topics),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (signer != null && trimmedQuery.isEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Button(onClick = onOpenNewTopicDialog) {
                                Text(stringResource(R.string.forums_create_first_topic))
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 88.dp)
                    ) {
                        items(items = visibleTopics, key = { it.event.id }) { topic ->
                            ForumTopicRow(
                                topic = topic,
                                eventRepo = eventRepo,
                                onClick = {
                                    viewModel.openTopic(topic, signer, onAuthorPubkeysDiscovered)
                                }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                thickness = 0.5.dp
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewTopicDialog) {
        val defaultBoard = if (state.selectedBoard != "all") state.selectedBoard else Nip7dForum.DEFAULT_BOARD_SLUG
        NewForumTopicDialog(
            publishing = state.publishing,
            existingBoards = state.boards.map { it.first },
            initialBoard = defaultBoard,
            onDismiss = onDismissNewTopicDialog,
            onPublish = { title, board, body ->
                viewModel.createTopic(title, board, body, signer) {
                    onDismissNewTopicDialog()
                }
            }
        )
    }

    if (showAddForumDialog) {
        AddForumRelayDialog(
            onDismiss = { showAddForumDialog = false },
            onAdd = { rawUrl, name ->
                val err = viewModel.addForum(rawUrl, name, signer, userPubkey, onAuthorPubkeysDiscovered)
                if (err == null) showAddForumDialog = false
                err
            }
        )
    }

    pendingExternalUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            title = { Text(stringResource(R.string.forums_tor_external_title)) },
            text = {
                Text(
                    stringResource(R.string.forums_tor_external_body, url),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = url
                    pendingExternalUrl = null
                    runCatching { uriHandler.openUri(target) }
                }) {
                    Text(stringResource(R.string.forums_open_external_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun AdmissionBadge(state: Nip7dForum.AdmissionState) {
    val (label, color) = when (state) {
        Nip7dForum.AdmissionState.ADMIN -> stringResource(R.string.forums_badge_admin) to BadgeGreen
        Nip7dForum.AdmissionState.WHITELISTED -> stringResource(R.string.forums_badge_whitelisted) to BadgeGreen
        Nip7dForum.AdmissionState.VERIFIED -> stringResource(R.string.forums_badge_verified) to BadgeGreen
        Nip7dForum.AdmissionState.REQUIRED -> stringResource(R.string.forums_badge_required) to BadgeAmber
        Nip7dForum.AdmissionState.CHECKING -> stringResource(R.string.forums_badge_checking) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun BoardFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(if (selected) 20.dp else 0.dp)
                .height(2.dp)
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
        )
    }
}

@Composable
private fun ForumTopicRow(
    topic: Nip7dForum.ForumTopic,
    eventRepo: EventRepository,
    onClick: () -> Unit
) {
    val profile = eventRepo.getProfileData(topic.event.pubkey)
    val authorName = profile?.displayString ?: "${topic.event.pubkey.take(10)}…"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        ProfilePicture(url = profile?.picture, size = 36)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = topic.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatForumRelativeTime(topic.event.created_at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = authorName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = "#${topic.boardSlug}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            if (topic.event.content.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = topic.event.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ForumTopicDetailView(
    topic: Nip7dForum.ForumTopic,
    replies: List<NostrEvent>,
    loadingReplies: Boolean,
    publishing: Boolean,
    reactedEventIds: Set<String>,
    eventRepo: EventRepository,
    userPubkey: String?,
    canSign: Boolean,
    onBack: () -> Unit,
    onReact: (NostrEvent) -> Unit,
    onDelete: (NostrEvent) -> Unit,
    onPostReply: (String, () -> Unit) -> Unit
) {
    var replyText by remember(topic.event.id) { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // Back bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.forums_back_to_topics)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = topic.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "#${topic.boardSlug}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), thickness = 0.5.dp)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Root topic card
            item(key = "root_${topic.event.id}") {
                ForumMessageCard(
                    event = topic.event,
                    eventRepo = eventRepo,
                    isOwn = userPubkey != null && topic.event.pubkey.equals(userPubkey, ignoreCase = true),
                    canSign = canSign,
                    reacted = topic.event.id in reactedEventIds,
                    highlight = true,
                    onReact = { onReact(topic.event) },
                    onDelete = { onDelete(topic.event) }
                )
            }

            if (loadingReplies) {
                item(key = "loading_replies") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.forums_loading_replies),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (replies.isEmpty()) {
                item(key = "empty_replies") {
                    Text(
                        text = stringResource(R.string.forums_no_replies),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else {
                items(items = replies, key = { it.id }) { reply ->
                    ForumMessageCard(
                        event = reply,
                        eventRepo = eventRepo,
                        isOwn = userPubkey != null && reply.pubkey.equals(userPubkey, ignoreCase = true),
                        canSign = canSign,
                        reacted = reply.id in reactedEventIds,
                        highlight = false,
                        onReact = { onReact(reply) },
                        onDelete = { onDelete(reply) }
                    )
                }
            }
        }

        if (canSign) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), thickness = 0.5.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = { next ->
                        if (!NsecPasteGuard.blockIfNsec(replyText, next)) {
                            replyText = next
                        }
                    },
                    placeholder = { Text(stringResource(R.string.forums_reply_placeholder)) },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    enabled = !publishing
                )
                IconButton(
                    onClick = {
                        val trimmed = replyText.trim()
                        if (trimmed.isNotEmpty() && !publishing) {
                            onPostReply(trimmed) { replyText = "" }
                        }
                    },
                    enabled = replyText.isNotBlank() && !publishing
                ) {
                    if (publishing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = stringResource(R.string.forums_send_reply),
                            tint = if (replyText.isNotBlank()) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ForumMessageCard(
    event: NostrEvent,
    eventRepo: EventRepository,
    isOwn: Boolean,
    canSign: Boolean,
    reacted: Boolean,
    highlight: Boolean,
    onReact: () -> Unit,
    onDelete: () -> Unit
) {
    val profile = eventRepo.getProfileData(event.pubkey)
    val authorName = profile?.displayString ?: "${event.pubkey.take(10)}…"
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlight) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProfilePicture(url = profile?.picture, size = 28)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = authorName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatForumRelativeTime(event.created_at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = event.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (canSign) {
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onReact,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (reacted) "\uD83D\uDD25 Reacted" else "\uD83D\uDD25",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (isOwn) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.forums_delete_post),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewForumTopicDialog(
    publishing: Boolean,
    existingBoards: List<String> = emptyList(),
    initialBoard: String = Nip7dForum.DEFAULT_BOARD_SLUG,
    onDismiss: () -> Unit,
    onPublish: (title: String, board: String, body: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var board by remember(initialBoard) { mutableStateOf(initialBoard) }
    var body by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!publishing) onDismiss() },
        title = { Text(stringResource(R.string.forums_new_topic_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { next ->
                        if (!NsecPasteGuard.blockIfNsec(title, next)) title = next
                    },
                    label = { Text(stringResource(R.string.forums_topic_title_label)) },
                    singleLine = true,
                    enabled = !publishing,
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingBoards.isNotEmpty()) {
                    Text(
                        text = "Existing boards",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        existingBoards.forEach { slug ->
                            val selected = board.trim().removePrefix("#").equals(slug, ignoreCase = true)
                            BoardFilterChip(
                                label = "#$slug",
                                selected = selected,
                                onClick = { if (!publishing) board = slug }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = board,
                    onValueChange = { next ->
                        if (!NsecPasteGuard.blockIfNsec(board, next)) board = next
                    },
                    label = { Text(stringResource(R.string.forums_board_label)) },
                    singleLine = true,
                    enabled = !publishing,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { next ->
                        if (!NsecPasteGuard.blockIfNsec(body, next)) body = next
                    },
                    label = { Text(stringResource(R.string.forums_message_label)) },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !publishing,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onPublish(title, board, body) },
                enabled = title.isNotBlank() && body.isNotBlank() && !publishing
            ) {
                Text(stringResource(R.string.forums_post_topic))
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !publishing
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun AddForumRelayDialog(
    onDismiss: () -> Unit,
    onAdd: (rawUrl: String, label: String?) -> String?
) {
    var url by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.forums_add_relay_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    label = { Text(stringResource(R.string.label_relay_url)) },
                    placeholder = { Text("wss://talk.example.org") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.forums_relay_name_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = error!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = BadgeRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val err = onAdd(url, label.trim().ifEmpty { null })
                    if (err != null) error = err
                },
                enabled = url.isNotBlank()
            ) {
                Text(stringResource(R.string.forums_add_relay_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

private fun formatForumRelativeTime(epochSec: Long): String {
    val diff = (System.currentTimeMillis() / 1000L - epochSec).coerceAtLeast(0L)
    return when {
        diff < 60 -> "now"
        diff < 3600 -> "${diff / 60}m"
        diff < 86400 -> "${diff / 3600}h"
        diff < 86400 * 30 -> "${diff / 86400}d"
        else -> "${diff / (86400 * 30)}mo"
    }
}
