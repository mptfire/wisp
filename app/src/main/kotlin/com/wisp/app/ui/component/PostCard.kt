package com.wisp.app.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import com.wisp.app.ui.util.LocalFavoriteAuthorActions
import com.wisp.app.ui.util.NoteImageSharer
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Surface
import com.wisp.app.nostr.Nip05
import com.wisp.app.nostr.toNpub
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip13
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.nostr.hexToByteArray
import com.wisp.app.R
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.wisp.app.nostr.Nip30
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.CircularProgressIndicator
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.Nip88
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.Nip05Repository
import com.wisp.app.repo.ZapDetail
import com.wisp.app.repo.Nip05Status
import com.wisp.app.repo.TranslationRepository
import com.wisp.app.repo.TranslationState
import com.wisp.app.repo.TranslationStatus
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.translate.LocalTranslationRepository
import com.wisp.app.translate.LocalTranslationSettings
import com.wisp.app.translate.OfflineLanguageDetector
import com.wisp.app.ui.theme.WispThemeColors
import com.wisp.app.ui.util.LocalCanSign
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val mediaExtensions = setOf("mp4", "mov", "webm", "mp3", "wav", "ogg", "m4a", "flac", "aac", "jpg", "jpeg", "png", "gif", "webp")
private val mediaMimePrefixes = listOf("video/", "audio/", "image/")
private val contentUrlRegex = Regex("""https?://\S+""")

private fun contentHasMedia(content: String, imetaMap: Map<String, MediaMeta>): Boolean {
    // Check imeta tags for video/audio
    if (imetaMap.values.any { meta -> meta.mime?.let { m -> mediaMimePrefixes.any { m.startsWith(it) } } == true }) return true
    // Check URLs in content for media extensions
    return contentUrlRegex.findAll(content).any { match ->
        val url = match.value.trimEnd('.', ',', ')', ']')
        val ext = url.substringAfterLast('.').substringBefore('?').lowercase()
        ext in mediaExtensions
    }
}

@Composable
fun PostCard(
    event: NostrEvent,
    profile: ProfileData?,
    onReply: () -> Unit,
    onProfileClick: () -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNoteClick: (() -> Unit)? = null,
    onReact: (String) -> Unit = {},
    userReactionEmojis: Set<String> = emptySet(),
    onRepost: () -> Unit = {},
    onQuote: () -> Unit = {},
    hasUserReposted: Boolean = false,
    repostCount: Int = 0,
    onZap: () -> Unit = {},
    onZapLongPress: (() -> Unit)? = null,
    onZapDisabledTap: () -> Unit = {},
    zapEnabled: Boolean = true,
    hasUserZapped: Boolean = false,
    likeCount: Int = 0,
    replyCount: Int = 0,
    zapSats: Long = 0,
    isZapAnimating: Boolean = false,
    isZapInProgress: Boolean = false,
    eventRepo: EventRepository? = null,
    relayIcons: List<Pair<String, String?>> = emptyList(),
    onRelayClick: (String) -> Unit = {},
    repostPubkeys: List<String> = emptyList(),
    repostTime: Long? = null,
    repostBlockHeight: Long? = null,
    reactionDetails: Map<String, List<String>> = emptyMap(),
    zapDetails: List<ZapDetail> = emptyList(),
    onNavigateToProfileFromDetails: ((String) -> Unit)? = null,
    onFollowAuthor: () -> Unit = {},
    onBlockAuthor: () -> Unit = {},
    isFollowingAuthor: Boolean = false,
    isOwnEvent: Boolean = false,
    isPrivate: Boolean = false,
    nip05Repo: Nip05Repository? = null,
    onAddToList: () -> Unit = {},
    isInList: Boolean = false,
    showBookmark: Boolean = false,
    onPin: () -> Unit = {},
    isPinned: Boolean = false,
    onDelete: () -> Unit = {},
    onQuotedNoteClick: ((String) -> Unit)? = null,
    noteActions: NoteActions? = null,
    repostDetails: List<String> = emptyList(),
    reactionEmojiUrls: Map<String, String> = emptyMap(),
    resolvedEmojis: Map<String, String> = emptyMap(),
    unicodeEmojis: List<String> = emptyList(),
    onOpenEmojiLibrary: (() -> Unit)? = null,
    onMuteThread: (() -> Unit)? = null,
    pollVoteCounts: Map<String, Int> = emptyMap(),
    pollTotalVotes: Int = 0,
    userPollVotes: List<String> = emptyList(),
    onPollVote: (List<String>) -> Unit = {},
    zapPollSatsCounts: Map<Int, Long> = emptyMap(),
    zapPollTotalSats: Long = 0L,
    userZapPollVote: Int? = null,
    onZapPollVote: (Int) -> Unit = {},
    translationState: TranslationState = TranslationState(),
    onTranslate: () -> Unit = {},
    autoTranslate: Boolean = false,
    quoteDepth: Int = 0,
    modifier: Modifier = Modifier,
    showDivider: Boolean = true,
    startExpanded: Boolean = false,
    selectable: Boolean = false,
    bypassContentFilterShield: Boolean = false
) {
    val displayName = remember(event.pubkey, profile?.displayString) {
        profile?.displayString
            ?: event.pubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }
    }

    val timestamp = remember(event.created_at) {
        formatTimestamp(event.created_at)
    }

    // Avoid allocating a new list on every recomposition when we already have <= 5 icons
    val displayIcons = remember(relayIcons) {
        if (relayIcons.size <= 5) relayIcons else relayIcons.take(5)
    }

    val contentWarning = remember(event.id) {
        event.tags.firstOrNull { it.size >= 1 && it[0] == "content-warning" }
    }
    var contentRevealed by remember { mutableStateOf(false) }

    val clientName = remember(event.id) {
        event.tags.firstOrNull { it.size >= 2 && it[0] == "client" }?.get(1)
    }

    val hasReactionDetails = reactionDetails.isNotEmpty() || zapDetails.isNotEmpty() || repostDetails.isNotEmpty()
    var expandedDetails by remember { mutableStateOf(false) }
    var showTranslation by remember { mutableStateOf(true) }
    val translationSettings = LocalTranslationSettings.current
    val translationRepo = LocalTranslationRepository.current

    LaunchedEffect(event.id, autoTranslate, translationSettings.enabled, translationSettings.autoTranslate, translationState.status) {
        if (TranslationRepository.IS_AVAILABLE &&
            translationSettings.enabled &&
            (autoTranslate || translationSettings.autoTranslate) &&
            translationState.status == TranslationStatus.IDLE
        ) {
            if (translationRepo != null) {
                translationRepo.translate(event.id, event.content, allowDownloadPrompt = false)
            } else {
                onTranslate()
            }
        }
    }

    // Wrap content + divider so the divider can run full-width while the
    // content keeps its 16dp horizontal padding. Tap-to-open lives on the
    // content Column so the (tiny) divider area isn't tappable.
    // Keep the gesture coroutine alive while dispatching to the latest handler.
    // An article item opens the article, not a thread
    val articleClick = noteActions?.onArticleClick
    val noteClick = if (event.kind == 30023 && articleClick != null) {
        { articleClick(30023, event.pubkey, event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: "") }
    } else onNoteClick
    val currentNoteClick by rememberUpdatedState(noteClick)
    val canSign = LocalCanSign.current
    val favoriteActions = LocalFavoriteAuthorActions.current
    val isFavoriteAuthor = event.pubkey in favoriteActions.favoritePubkeys
    val cardGraphicsLayer = rememberGraphicsLayer()
    val cardScope = rememberCoroutineScope()
    val cardCaptureBg = MaterialTheme.colorScheme.surface
    var captureShareRequested by remember { mutableStateOf(false) }
    val shareContext = LocalContext.current
    LaunchedEffect(captureShareRequested) {
        if (!captureShareRequested) return@LaunchedEffect
        withFrameNanos { }
        runCatching {
            val bitmap = cardGraphicsLayer.toImageBitmap().asAndroidBitmap()
            NoteImageSharer.shareBitmapAsPng(shareContext, bitmap, event.id)
        }
        captureShareRequested = false
    }
    Column(modifier = modifier.fillMaxWidth()) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (captureShareRequested) {
                    Modifier.drawWithContent {
                        cardGraphicsLayer.record {
                            drawRect(cardCaptureBg)
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(cardGraphicsLayer)
                    }
                } else {
                    Modifier
                }
            )
            .then(if (noteClick != null) Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    // Observe DOWN without consuming so children can still process it
                    val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                    if (downEvent.changes.none { it.pressed && !it.previousPressed }) return@awaitEachGesture
                    // Wait for UP in Final pass — after all children have had a chance to consume
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val change = event.changes.firstOrNull() ?: return@awaitEachGesture
                        if (change.isConsumed) return@awaitEachGesture // child handled it
                        if (!change.pressed) { currentNoteClick?.invoke(); return@awaitEachGesture }
                    }
                }
            } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        if (repostPubkeys.isNotEmpty()) {
            val maxAvatars = 10
            val displayPubkeys = remember(repostPubkeys) { repostPubkeys.take(maxAvatars) }
            val overflow = repostPubkeys.size - maxAvatars
            val formattedRepostTime = remember(repostTime) { repostTime?.let { formatTimestamp(it) } }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
            ) {
                Icon(
                    Icons.Outlined.Repeat,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))

                // Overlapping avatars
                Box(modifier = Modifier.height(20.dp).width((displayPubkeys.size * 14 + 6 + 4).dp)) {
                    displayPubkeys.forEachIndexed { index, pubkey ->
                        val avatarUrl = rememberProfile(eventRepo, pubkey)?.picture
                        Box(modifier = Modifier.offset(x = (index * 14).dp)) {
                            ProfilePicture(
                                url = avatarUrl,
                                size = 20,
                                showFollowBadge = false,
                                onClick = { onNavigateToProfileFromDetails?.invoke(pubkey) }
                            )
                        }
                    }
                }

                // Label text
                val singleReposter = if (repostPubkeys.size == 1) rememberProfile(eventRepo, repostPubkeys.first()) else null
                val labelText = remember(repostPubkeys, singleReposter) {
                    if (repostPubkeys.size == 1) {
                        val name = singleReposter?.displayString
                            ?: repostPubkeys.first().toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }
                        "$name reposted"
                    } else if (overflow > 0) {
                        "and $overflow others reposted"
                    } else {
                        "reposted"
                    }
                }
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (formattedRepostTime != null) {
                    Text(
                        text = " \u00B7 $formattedRepostTime",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
                if (repostBlockHeight != null) {
                    Text(
                        text = " \u00B7 ${com.wisp.app.repo.BlockClockRepository.formatBlockHeight(repostBlockHeight)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (Nip10.isReply(event)) {
            val replyTargetId = remember(event) { Nip10.getReplyTarget(event) }
            val replyTarget = rememberObservedEvent(eventRepo, replyTargetId)
            val replyToPubkey = replyTarget?.pubkey
                ?: event.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
            val replyProfile = rememberProfile(eventRepo, replyToPubkey)
            val replyToName = remember(replyToPubkey, replyProfile) {
                replyProfile?.displayString ?: replyToPubkey?.toNpub()?.let { "${it.take(12)}...${it.takeLast(4)}" }
            }
            if (replyToName != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Reply,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.post_replying_to, replyToName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfilePicture(
                url = profile?.picture,
                showFollowBadge = isFollowingAuthor && !isOwnEvent,
                onClick = onProfileClick,
                onLongPress = if (!isOwnEvent) onFollowAuthor else null
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable(onClick = onProfileClick)
                    )
                    profile?.nip05?.let { nip05 ->
                        Spacer(Modifier.width(4.dp))
                        Nip05Badge(
                            nip05 = nip05,
                            pubkey = event.pubkey,
                            nip05Repo = nip05Repo,
                            onClick = onProfileClick,
                            showHandle = false
                        )
                    }
                    val wotVouches = remember(event.pubkey, isFollowingAuthor, isOwnEvent, eventRepo?.extendedNetworkRepo) {
                        val extRepo = eventRepo?.extendedNetworkRepo
                        if (!isOwnEvent && !isFollowingAuthor && extRepo != null && extRepo.hasCachedNetwork() && extRepo.isInQualifiedNetwork(event.pubkey)) {
                            extRepo.getVouchCount(event.pubkey).coerceAtLeast(1)
                        } else {
                            0
                        }
                    }
                    if (wotVouches > 0) {
                        Spacer(Modifier.width(4.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Shield,
                                    contentDescription = "Web of Trust",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(10.dp)
                                )
                                Spacer(Modifier.width(2.dp))
                                Text(
                                    text = "$wotVouches",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
                // NIP-38: user status (hide on replies and nested quotes to reduce clutter)
                if (quoteDepth == 0 && !Nip10.isReply(event)) {
                    val userStatus by remember(eventRepo, event.pubkey) {
                        eventRepo?.statusFlow(event.pubkey) ?: kotlinx.coroutines.flow.flowOf(null)
                    }.collectAsState(initial = eventRepo?.getUserStatus(event.pubkey))
                    val statusText = userStatus
                    if (statusText != null) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                        )
                    }
                }
            }
            if (isPrivate) {
                Icon(
                    imageVector = Icons.Outlined.VisibilityOff,
                    contentDescription = "Private reply",
                    modifier = Modifier.size(14.dp),
                    tint = Color(0xFFFF8C00)
                )
                Spacer(Modifier.width(4.dp))
            }
            val noteBlockHeight = remember(event.id) { event.blockHeight() }
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
            if (noteBlockHeight != null) {
                Text(
                    text = " \u00B7 ${com.wisp.app.repo.BlockClockRepository.formatBlockHeight(noteBlockHeight)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    softWrap = false
                )
            }
            val powBits = remember(event.id, quoteDepth) {
                if (quoteDepth > 0) 0 else Nip13.verifyDifficulty(event)
            }
            if (quoteDepth == 0 && powBits >= 16) {
                Spacer(Modifier.width(4.dp))
                    Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = stringResource(R.string.post_pow_x, powBits),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            if (quoteDepth == 0 && !isOwnEvent && canSign && favoriteActions.onToggleFavorite != null) {
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = { favoriteActions.onToggleFavorite.invoke(event.pubkey) },
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = if (isFavoriteAuthor) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = stringResource(
                            if (isFavoriteAuthor) R.string.btn_remove_favorite else R.string.btn_add_favorite
                        ),
                        tint = if (isFavoriteAuthor) Color(0xFFE53935)
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            if (quoteDepth == 0) Box {
                var menuExpanded by remember { mutableStateOf(false) }
                var showDeleteConfirm by remember { mutableStateOf(false) }
                val context = LocalContext.current
                val clipboardManager = LocalClipboardManager.current
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(18.dp)
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (!isOwnEvent) {
                        DropdownMenuItem(
                            text = { Text(if (isFollowingAuthor) stringResource(R.string.btn_unfollow) else stringResource(R.string.btn_follow)) },
                            onClick = {
                                menuExpanded = false
                                onFollowAuthor()
                            }
                        )
                        if (canSign && favoriteActions.onToggleFavorite != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (isFavoriteAuthor) R.string.btn_remove_favorite else R.string.btn_add_favorite
                                        )
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    favoriteActions.onToggleFavorite.invoke(event.pubkey)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.btn_block), color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menuExpanded = false
                                onBlockAuthor()
                            }
                        )
                    }
                    if (onMuteThread != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.btn_mute_thread)) },
                            onClick = {
                                menuExpanded = false
                                onMuteThread()
                            }
                        )
                    }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.btn_add_to_list)) },
                        onClick = {
                            menuExpanded = false
                            onAddToList()
                        }
                    )
                    if (isOwnEvent) {
                        if (!isPrivate) NotePublicationMenuItem(event, eventRepo) { menuExpanded = false }
                        DropdownMenuItem(
                            text = { Text(if (isPinned) stringResource(R.string.btn_unpin_from_profile) else stringResource(R.string.btn_pin_to_profile)) },
                            onClick = {
                                menuExpanded = false
                                onPin()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.btn_delete)) },
                            onClick = {
                                menuExpanded = false
                                showDeleteConfirm = true
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.btn_share_as_image)) },
                        onClick = {
                            menuExpanded = false
                            captureShareRequested = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.btn_copy_note_text)) },
                        onClick = {
                            menuExpanded = false
                            clipboardManager.setText(AnnotatedString(event.content))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.btn_share)) },
                        onClick = {
                            menuExpanded = false
                            try {
                                val nevent = Nip19.neventEncode(event.id.hexToByteArray())
                                val url = "https://njump.me/$nevent"
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, url)
                                }
                                context.startActivity(Intent.createChooser(intent, null))
                            } catch (_: Exception) {}
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.btn_copy_note_id)) },
                        onClick = {
                            menuExpanded = false
                            try {
                                val relays = eventRepo?.getEventRelays(event.id)?.take(3)?.toList() ?: emptyList()
                                val neventId = Nip19.neventEncode(
                                    eventId = event.id.hexToByteArray(),
                                    relays = relays,
                                    author = event.pubkey.hexToByteArray()
                                )
                                clipboardManager.setText(AnnotatedString(neventId))
                            } catch (_: Exception) {}
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.btn_copy_note_json)) },
                        onClick = {
                            menuExpanded = false
                            clipboardManager.setText(AnnotatedString(event.toJson()))
                        }
                    )
                    if (hasReactionDetails || displayIcons.isNotEmpty() || clientName != null || event.kind == Nip88.KIND_POLL) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (expandedDetails) R.string.btn_hide_details else R.string.btn_note_details
                                    )
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                expandedDetails = !expandedDetails
                            }
                        )
                    }
                    if (TranslationRepository.IS_AVAILABLE && translationSettings.enabled) {
                        val translating = translationState.status == TranslationStatus.IDENTIFYING_LANGUAGE ||
                            translationState.status == TranslationStatus.DOWNLOADING_MODEL ||
                            translationState.status == TranslationStatus.TRANSLATING
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when {
                                        translationState.status == TranslationStatus.DONE && showTranslation -> stringResource(R.string.translate_show_original)
                                        translationState.status == TranslationStatus.DONE && !showTranslation -> stringResource(R.string.translate_show_translation)
                                        translationState.status == TranslationStatus.SAME_LANGUAGE -> stringResource(R.string.translate_same_language)
                                        else -> stringResource(R.string.translate_translate)
                                    }
                                )
                            },
                            enabled = !translating && translationState.status != TranslationStatus.SAME_LANGUAGE,
                            onClick = {
                                menuExpanded = false
                                if (translationState.status == TranslationStatus.DONE) {
                                    showTranslation = !showTranslation
                                } else {
                                    if (translationRepo != null) {
                                        translationRepo.translate(event.id, event.content, allowDownloadPrompt = true)
                                    } else {
                                        onTranslate()
                                    }
                                }
                            }
                        )
                    }
                }
                if (showDeleteConfirm) {
                    AlertDialog(
                        onDismissRequest = { showDeleteConfirm = false },
                        title = { Text(stringResource(R.string.title_delete_note)) },
                        text = { Text(stringResource(R.string.msg_delete_note_confirm)) },
                        confirmButton = {
                            TextButton(onClick = {
                                showDeleteConfirm = false
                                onDelete()
                            }) {
                                Text(
                                    stringResource(R.string.btn_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDeleteConfirm = false }) {
                                Text(stringResource(R.string.btn_cancel))
                            }
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        val filterStateVer by eventRepo?.filterStateVersion?.collectAsState()
            ?: remember { mutableIntStateOf(0) }
        val filterReason = remember(event.id, event.pubkey, eventRepo, filterStateVer, bypassContentFilterShield) {
            if (bypassContentFilterShield) null else eventRepo?.getContentFilterReason(event)
        }
        var filteredRevealed by remember(event.id) { mutableStateOf(false) }

        if (filterReason != null && !filteredRevealed) {
            FilteredNotePlaceholder(
                reason = filterReason,
                onReveal = { filteredRevealed = true }
            )
        } else if (contentWarning != null && !contentRevealed) {
            // Content warning overlay
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { contentRevealed = true }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 24.dp, horizontal = 16.dp)
                ) {
                    Icon(
                        Icons.Outlined.Warning,
                        contentDescription = stringResource(R.string.cd_content_warning),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    val reason = contentWarning.getOrNull(1)?.takeIf { it.isNotBlank() }
                    Text(
                        text = reason ?: stringResource(R.string.translate_sensitive_content),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.translate_tap_to_reveal),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
        } else {
            // Normal content display
            val emojiMap = remember(event.id) { Nip30.parseEmojiTags(event) }
            val imetaMap = remember(event.id) { parseImetaTags(event.tags) }
            // Skip collapsible behavior for posts with video/audio — height
            // constraints distort media sizing. Only truncate text-heavy posts.
            val hasMedia = remember(event.content, imetaMap) {
                contentHasMedia(event.content, imetaMap)
            }

            if (event.kind == 30023) {
                ArticlePreviewCard(
                    event = event,
                    onArticleClick = articleClick,
                    showAuthor = false
                )
            } else {
                val isShowingTranslation = translationState.status == TranslationStatus.DONE &&
                    showTranslation &&
                    translationState.translatedText.isNotBlank()
                val displayedContent = if (isShowingTranslation) translationState.translatedText else event.content

                if (hasMedia) {
                RichContent(
                    content = displayedContent,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    emojiMap = emojiMap,
                    imetaMap = imetaMap,
                    eventRepo = eventRepo,
                    onProfileClick = onNavigateToProfile,
                    onNoteClick = onQuotedNoteClick,
                    noteActions = noteActions,
                    authorPubkey = event.pubkey,
                    quoteDepth = quoteDepth,
                    selectable = selectable
                )
            } else {
                // Collapsible content with max height (~1 viewport)
                val collapsedMaxHeight = 500.dp
                var contentExpanded by remember { mutableStateOf(startExpanded) }
                var contentExceedsMax by remember { mutableStateOf(false) }
                val density = LocalDensity.current

                Box {
                    Box(
                        modifier = Modifier
                            .then(
                                if (!contentExpanded) Modifier.heightIn(max = collapsedMaxHeight) else Modifier
                            )
                            .clipToBounds()
                            .onSizeChanged { size ->
                                if (!contentExpanded) {
                                    val maxPx = with(density) { collapsedMaxHeight.toPx() }
                                    contentExceedsMax = size.height >= maxPx.toInt()
                                }
                            },
                        contentAlignment = Alignment.TopStart
                    ) {
                        RichContent(
                            content = displayedContent,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            emojiMap = emojiMap,
                            imetaMap = imetaMap,
                            eventRepo = eventRepo,
                            onProfileClick = onNavigateToProfile,
                            onNoteClick = onQuotedNoteClick,
                            noteActions = noteActions,
                            quoteDepth = quoteDepth,
                            selectable = selectable
                        )
                    }

                    // Gradient fade overlay when collapsed and content overflows
                    if (contentExceedsMax && !contentExpanded) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(80.dp)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            MaterialTheme.colorScheme.surface
                                        )
                                    )
                                )
                        )
                    }
                }

                if (contentExceedsMax) {
                    TextButton(
                        onClick = { contentExpanded = !contentExpanded },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text(
                            text = if (contentExpanded) stringResource(R.string.translate_show_less) else stringResource(R.string.translate_show_more),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            }

            // Hide button to re-collapse CW content
            if (contentWarning != null) {
                TextButton(
                    onClick = { contentRevealed = false },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = stringResource(R.string.btn_hide),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Inline translation display
            when (translationState.status) {
                TranslationStatus.IDENTIFYING_LANGUAGE,
                TranslationStatus.DOWNLOADING_MODEL,
                TranslationStatus.TRANSLATING -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val pct = (translationState.downloadProgress * 100f).toInt().coerceIn(0, 100)
                        Text(
                            text = when {
                                translationState.status == TranslationStatus.IDENTIFYING_LANGUAGE ->
                                    stringResource(R.string.translate_detecting_language)
                                translationState.status == TranslationStatus.DOWNLOADING_MODEL && pct > 0 ->
                                    stringResource(R.string.translate_downloading_pct, pct)
                                translationState.status == TranslationStatus.DOWNLOADING_MODEL ->
                                    stringResource(R.string.translate_downloading_model)
                                else -> stringResource(R.string.translate_translating)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TranslationStatus.NEEDS_MODEL_DOWNLOAD -> {
                    val sizeMb = String.format(Locale.US, "%.1f MB", translationState.downloadSizeBytes / (1024.0 * 1024.0))
                    val confirmRes = if (HttpClientFactory.isTorActive()) {
                        R.string.translate_confirm_body
                    } else {
                        R.string.translate_confirm_body_clearnet
                    }
                    AlertDialog(
                        onDismissRequest = { translationRepo?.cancelDownloadPrompt(event.id) },
                        title = { Text(stringResource(R.string.translate_confirm_title)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(
                                        confirmRes,
                                        translationState.sourceLanguage,
                                        translationState.targetLanguage,
                                        sizeMb
                                    )
                                )
                                Text(
                                    text = stringResource(R.string.translate_change_source_language),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        translationRepo?.requestSourceLanguageSelection(event.id)
                                    }
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showTranslation = true
                                translationRepo?.confirmDownloadAndTranslate(event.id, event.content)
                            }) {
                                Text(
                                    stringResource(R.string.translate_confirm_button),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { translationRepo?.cancelDownloadPrompt(event.id) }) {
                                Text(stringResource(R.string.btn_cancel))
                            }
                        }
                    )
                }
                TranslationStatus.NEEDS_SOURCE_LANGUAGE -> {
                    val repo = translationRepo
                    if (repo != null) {
                        val installedModels by repo.installedModels.collectAsState()
                        val installedPairIds = remember(installedModels) {
                            installedModels.map { it.pair.pair }.toSet()
                        }
                        val targetCode = translationState.targetCode.ifBlank { repo.resolvedTargetLanguage() }
                        val installedSources = remember(installedPairIds, targetCode) {
                            repo.manifest.supportedSourceLanguages(targetCode).filterTo(mutableSetOf()) { src ->
                                val plan = repo.manifest.resolvePlan(src, targetCode)
                                plan != null && plan.entries.all { it.pair in installedPairIds }
                            }
                        }
                        val allSources = remember(installedSources, targetCode) {
                            repo.manifest.supportedSourceLanguages(targetCode).sortedWith(
                                compareByDescending<String> { it in installedSources }
                                    .thenBy { TranslationRepository.displayName(it) }
                            )
                        }
                        var query by remember { mutableStateOf("") }
                        val filtered = remember(allSources, query) {
                            val q = query.trim().lowercase(Locale.ROOT)
                            if (q.isEmpty()) {
                                allSources
                            } else {
                                allSources.filter { code ->
                                    TranslationRepository.displayName(code).lowercase(Locale.ROOT).contains(q) ||
                                        code.lowercase(Locale.ROOT).contains(q)
                                }
                            }
                        }
                        AlertDialog(
                            onDismissRequest = { repo.cancelDownloadPrompt(event.id) },
                            title = { Text(stringResource(R.string.translate_pick_source_title)) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = stringResource(R.string.translate_pick_source_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    OutlinedTextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        placeholder = { Text(stringResource(R.string.translate_pick_source_search)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    LazyColumn(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 300.dp)
                                    ) {
                                        items(filtered, key = { it }) { code ->
                                            val ready = code in installedSources
                                            Row(
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        showTranslation = true
                                                        repo.translateWithSource(
                                                            event.id,
                                                            event.content,
                                                            code,
                                                            allowDownloadPrompt = true
                                                        )
                                                    }
                                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                                            ) {
                                                Text(
                                                    text = TranslationRepository.displayName(code),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (ready) {
                                                    Text(
                                                        text = stringResource(R.string.translate_pick_source_ready),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color(0xFF22C55E)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            confirmButton = {},
                            dismissButton = {
                                TextButton(onClick = { repo.cancelDownloadPrompt(event.id) }) {
                                    Text(stringResource(R.string.btn_cancel))
                                }
                            }
                        )
                    }
                }
                TranslationStatus.DONE -> {
                    if (showTranslation && translationState.translatedText.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E))
                                )
                                Text(
                                    text = stringResource(R.string.translate_translated_from, translationState.sourceLanguage),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = stringResource(R.string.translate_show_original),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { showTranslation = false }
                            )
                        }
                    }
                }
                TranslationStatus.ERROR -> {
                    Text(
                        text = translationState.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                else -> {}
            }

            // Poll section
            if (event.kind == Nip88.KIND_POLL) {
                PollSection(
                    event = event,
                    voteCounts = pollVoteCounts,
                    totalVotes = pollTotalVotes,
                    userVotes = userPollVotes,
                    isAuthor = isOwnEvent,
                    onVote = onPollVote
                )
            } else if (event.kind == Nip69.KIND_ZAP_POLL) {
                ZapPollSection(
                    event = event,
                    satsCounts = zapPollSatsCounts,
                    totalSats = zapPollTotalSats,
                    userVote = userZapPollVote,
                    isAuthor = isOwnEvent,
                    onVote = onZapPollVote
                )
            }

            // Top zapper banner
            if (zapDetails.isNotEmpty()) {
                val topZap = remember(zapDetails) {
                    zapDetails.maxByOrNull { it.sats }
                }
                if (topZap != null) {
                    val zapperProfile = rememberProfile(eventRepo, topZap.pubkey)
                    val zapperName = remember(zapperProfile, topZap) {
                        zapperProfile?.displayString
                            ?: topZap.pubkey.toNpub().let { "${it.take(12)}...${it.takeLast(4)}" }
                    }
                    TopZapperBanner(
                        avatarUrl = zapperProfile?.picture,
                        name = zapperName,
                        sats = topZap.sats,
                        message = topZap.message,
                        onClick = {
                            val nav = onNavigateToProfileFromDetails ?: onNavigateToProfile
                            nav?.invoke(topZap.pubkey)
                        }
                    )
                }
            }
        }

        // Inline quick Translate / Show Translation row above ActionBar (works in read-only mode too)
        if (TranslationRepository.IS_AVAILABLE &&
            translationSettings.enabled &&
            event.content.isNotBlank() &&
            translationRepo != null
        ) {
            val installedModels by translationRepo.installedModels.collectAsState()
            val installedPairIds = remember(installedModels) {
                installedModels.map { it.pair.pair }.toSet()
            }
            val targetLang = remember(translationSettings.targetLanguage, translationRepo) {
                translationRepo.resolvedTargetLanguage()
            }
            val detectedLang by produceState<String?>(
                initialValue = null,
                event.id,
                event.content,
                installedPairIds
            ) {
                if (installedPairIds.isEmpty()) {
                    value = null
                } else {
                    value = withContext(Dispatchers.Default) {
                        OfflineLanguageDetector.detect(event.content)
                    }
                }
            }
            val lang = detectedLang
            val hasInstalledPair = remember(lang, targetLang, installedPairIds) {
                lang != null &&
                    lang != targetLang &&
                    translationRepo.manifest.resolvePlan(lang, targetLang)
                        ?.entries?.all { it.pair in installedPairIds } == true
            }
            val showQuickTranslate = translationState.status == TranslationStatus.IDLE && hasInstalledPair
            val showHiddenTranslationToggle = translationState.status == TranslationStatus.DONE &&
                !showTranslation &&
                translationState.translatedText.isNotBlank()
            if (showQuickTranslate || showHiddenTranslationToggle) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 2.dp)
                ) {
                    Text(
                        text = if (showHiddenTranslationToggle) {
                            stringResource(R.string.translate_show_translation)
                        } else {
                            stringResource(R.string.translate_translate)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            showTranslation = true
                            if (showQuickTranslate) {
                                translationRepo.translate(
                                    event.id,
                                    event.content,
                                    allowDownloadPrompt = false
                                )
                            }
                        }
                    )
                }
            }
        }

        if (canSign) {
            val scrupleTipUi = LocalScrupleTipUi.current
            val authorProfileVersion by remember(event.pubkey, eventRepo) {
                eventRepo?.profileVersionFor(event.pubkey) ?: kotlinx.coroutines.flow.MutableStateFlow(0)
            }.collectAsState(initial = 0)
            val authorSupportsScruple = remember(event.pubkey, authorProfileVersion, profile?.supportsScrupleTips, eventRepo) {
                profile?.supportsScrupleTips == true || eventRepo?.supportsScrupleTips(event.pubkey) == true
            }
            val scrupleInProgressSet by (
                scrupleTipUi?.manager?.tipInProgress ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet()) }
            ).collectAsState()
            val noteScrupleGrains = eventRepo?.getScrupleTipGrains(event.id) ?: 0L
            val hasUserScrupleTipped = eventRepo?.hasUserScrupleTipped(event.id) ?: false
            ActionBar(
                onReply = onReply,
                onReact = onReact,
                userReactionEmojis = userReactionEmojis,
                onRepost = onRepost,
                onQuote = onQuote,
                hasUserReposted = hasUserReposted,
                repostCount = repostCount,
                onZap = onZap,
                // Self-zap short-circuit: long-press also disabled
                // when zapEnabled is false. iOS does the same.
                onZapLongPress = onZapLongPress,
                hasUserZapped = hasUserZapped,
                onAddToList = onAddToList,
                isInList = isInList,
                likeCount = likeCount,
                replyCount = replyCount,
                zapSats = zapSats,
                isZapAnimating = isZapAnimating,
                isZapInProgress = isZapInProgress,
                reactionEmojiUrls = reactionEmojiUrls,
                resolvedEmojis = resolvedEmojis,
                unicodeEmojis = unicodeEmojis,
                onOpenEmojiLibrary = onOpenEmojiLibrary,
                isPrivate = isPrivate,
                // Self-zap disabled: render at low opacity, both tap
                // and long-press become no-ops (the latter via
                // `zapEnabled` short-circuit in ActionBar).
                zapEnabled = zapEnabled && !isOwnEvent,
                onZapDisabledTap = onZapDisabledTap,
                showScrupleTip = !isOwnEvent && !isPrivate && scrupleTipUi != null && authorSupportsScruple,
                onScrupleTip = {
                    scrupleTipUi?.onRequestTip?.invoke(
                        ScrupleTipRequest(
                            recipientPubkey = event.pubkey,
                            recipientLabel = displayName,
                            eventId = event.id,
                            eventKind = event.kind
                        )
                    )
                },
                scrupleTipGrains = noteScrupleGrains,
                hasUserScrupleTipped = hasUserScrupleTipped,
                isScrupleTipInProgress = event.id in scrupleInProgressSet,
                showBookmark = showBookmark,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (hasReactionDetails) {
            InlineReactionChipsRow(
                reactionDetails = reactionDetails,
                zapDetails = zapDetails,
                repostDetails = repostDetails,
                userReactionEmojis = userReactionEmojis,
                reactionEmojiUrls = reactionEmojiUrls,
                canSign = canSign,
                onReact = onReact,
                onToggleDetails = { expandedDetails = !expandedDetails }
            )
        }
        if (isOwnEvent && !isPrivate) NotePublicationStatus(event, eventRepo)
        AnimatedVisibility(
            visible = expandedDetails,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            val profileResolver: (String) -> ProfileData? = { pubkey ->
                eventRepo?.getProfileData(pubkey)
            }
            val navToProfile = onNavigateToProfileFromDetails ?: onNavigateToProfile ?: {}
            Column {
                if (hasReactionDetails) {
                    ReactionDetailsSection(
                        reactionDetails = reactionDetails,
                        zapDetails = zapDetails,
                        repostDetails = repostDetails,
                        resolveProfile = profileResolver,
                        onProfileClick = navToProfile,
                        reactionEmojiUrls = reactionEmojiUrls,
                        eventRepo = eventRepo
                    )
                }
                if (event.kind == Nip88.KIND_POLL) {
                    // Keyed on the tally so a vote arriving while the drawer is
                    // open re-reads the voter lists.
                    val votersByOption = remember(event.id, pollTotalVotes, pollVoteCounts) {
                        eventRepo?.getPollVoters(event.id) ?: emptyMap()
                    }
                    PollVotesSection(
                        event = event,
                        voteCounts = pollVoteCounts,
                        totalVotes = pollTotalVotes,
                        votersByOption = votersByOption,
                        resolveProfile = profileResolver,
                        onProfileClick = navToProfile
                    )
                }
                if (displayIcons.isNotEmpty()) {
                    SeenOnSection(relayIcons = displayIcons, onRelayClick = onRelayClick)
                }
                if (clientName != null) {
                    ClientTagSection(clientName = clientName)
                }
            }
        }
    }
    if (showDivider) {
        // Full-bleed inter-post separator — sits outside the content
        // Column's 16dp horizontal padding so it spans edge to edge,
        // matching the iOS feed.
        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 0.5.dp)
    }
    }
}

@Composable
private fun PollSection(
    event: NostrEvent,
    voteCounts: Map<String, Int>,
    totalVotes: Int,
    userVotes: List<String>,
    isAuthor: Boolean,
    onVote: (List<String>) -> Unit
) {
    val options = remember(event.id) { Nip88.parsePollOptions(event) }
    val pollType = remember(event.id) { Nip88.parsePollType(event) }
    val isEnded = remember(event.id) { Nip88.isPollEnded(event) }
    val hasVoted = userVotes.isNotEmpty()
    // The author sees the tally on their own poll without having to vote on it.
    // Everyone else votes first, so the running count can't sway their choice.
    val showResults = hasVoted || isEnded || isAuthor

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        if (showResults) {
            // Results mode
            options.forEach { option ->
                val count = voteCounts[option.id] ?: 0
                val percentage = if (totalVotes > 0) count.toFloat() / totalVotes else 0f
                val isUserChoice = option.id in userVotes
                PollResultRow(
                    label = option.label,
                    percentage = percentage,
                    count = count,
                    isUserChoice = isUserChoice
                )
            }
            Text(
                text = "$totalVotes vote${if (totalVotes != 1) "s" else ""}${if (isEnded) " · Poll ended" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        } else {
            // Voting mode
            if (pollType == Nip88.PollType.SINGLECHOICE) {
                options.forEach { option ->
                    PollOptionRow(
                        label = option.label,
                        selected = false,
                        isRadio = true,
                        onClick = { onVote(listOf(option.id)) }
                    )
                }
            } else {
                // Multiplechoice — track local selection and submit
                var selected by remember { mutableStateOf(setOf<String>()) }
                options.forEach { option ->
                    PollOptionRow(
                        label = option.label,
                        selected = option.id in selected,
                        isRadio = false,
                        onClick = {
                            selected = if (option.id in selected) selected - option.id
                            else selected + option.id
                        }
                    )
                }
                if (selected.isNotEmpty()) {
                    TextButton(
                        onClick = { onVote(selected.toList()) }
                    ) {
                        Text(stringResource(R.string.btn_vote))
                    }
                }
            }
        }
    }
}

@Composable
private fun PollOptionRow(
    label: String,
    selected: Boolean,
    isRadio: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
               else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = if (isRadio) {
                    if (selected) "◉" else "○"
                } else {
                    if (selected) "☑" else "☐"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) MaterialTheme.colorScheme.primary
                       else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun PollResultRow(
    label: String,
    percentage: Float,
    count: Int,
    isUserChoice: Boolean
) {
    val animatedFraction by androidx.compose.animation.core.animateFloatAsState(
        targetValue = percentage.coerceIn(0f, 1f),
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 600),
        label = "pollBar"
    )
    val barColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)

    val fillHeight = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .onGloballyPositioned { fillHeight.intValue = it.size.height }
    ) {
        // Filled bar — primary color for all options
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction = if (animatedFraction > 0f) animatedFraction else 0.001f)
                .height(with(density) { fillHeight.intValue.toDp() })
                .background(color = barColor)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (isUserChoice) {
                Text(
                    text = "✓ ",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(percentage * 100).toInt()}% ($count)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ZapPollSection(
    event: NostrEvent,
    satsCounts: Map<Int, Long>,
    totalSats: Long,
    userVote: Int?,
    isAuthor: Boolean,
    onVote: (Int) -> Unit
) {
    val options = remember(event.id) { Nip69.parseZapPollOptions(event) }
    val isClosed = remember(event.id) { Nip69.isZapPollClosed(event) }
    val hasVoted = userVote != null
    val showResults = hasVoted || isClosed || isAuthor

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        if (showResults) {
            options.forEach { option ->
                val sats = satsCounts[option.index] ?: 0L
                val percentage = if (totalSats > 0) sats.toFloat() / totalSats else 0f
                val isUserChoice = option.index == userVote
                ZapPollResultRow(
                    label = option.label,
                    percentage = percentage,
                    sats = sats,
                    isUserChoice = isUserChoice
                )
            }
            val formattedSats = java.text.NumberFormat.getNumberInstance().format(totalSats)
            Text(
                text = "$formattedSats sats total${if (isClosed) " \u00b7 Poll ended" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
            val minSats = remember(event.id) { Nip69.parseValueMinimum(event) }
            val maxSats = remember(event.id) { Nip69.parseValueMaximum(event) }
            if (minSats != null || maxSats != null) {
                val constraint = buildString {
                    if (minSats != null) append("Min: $minSats sats")
                    if (minSats != null && maxSats != null) append(" \u00b7 ")
                    if (maxSats != null) append("Max: $maxSats sats")
                }
                Text(
                    text = constraint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        } else {
            // Voting mode — click an option to zap-vote
            options.forEach { option ->
                PollOptionRow(
                    label = option.label,
                    selected = false,
                    isRadio = true,
                    onClick = { onVote(option.index) }
                )
            }
        }
    }
}

@Composable
private fun ZapPollResultRow(
    label: String,
    percentage: Float,
    sats: Long,
    isUserChoice: Boolean
) {
    val animatedFraction by androidx.compose.animation.core.animateFloatAsState(
        targetValue = percentage.coerceIn(0f, 1f),
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 600),
        label = "zapPollBar"
    )
    val barColor = WispThemeColors.zapColor.copy(alpha = 0.25f)

    val fillHeight = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .onGloballyPositioned { fillHeight.intValue = it.size.height }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction = if (animatedFraction > 0f) animatedFraction else 0.001f)
                .height(with(density) { fillHeight.intValue.toDp() })
                .background(color = barColor)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (isUserChoice) {
                Text(
                    text = "\u26A1 ",
                    style = MaterialTheme.typography.bodyMedium,
                    color = WispThemeColors.zapColor
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            val formattedSats = java.text.NumberFormat.getNumberInstance().format(sats)
            Text(
                text = "${(percentage * 100).toInt()}% ($formattedSats sats)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun TopZapperBanner(
    avatarUrl: String?,
    name: String,
    sats: Long,
    message: String,
    onClick: () -> Unit
) {
    val orange = WispThemeColors.zapColor

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .border(
                    width = 1.dp,
                    color = orange.copy(alpha = 0.3f),
                    shape = RoundedCornerShape(50)
                )
                .clickable(onClick = onClick)
                .padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
        ) {
            // Zapper avatar
            ProfilePicture(
                url = avatarUrl,
                size = 18,
                onClick = onClick
            )
            Spacer(Modifier.width(5.dp))

            // Zap icon
            Icon(
                painter = painterResource(R.drawable.ic_bolt),
                contentDescription = null,
                tint = orange,
                modifier = Modifier.size(13.dp)
            )

            // Amount
            Text(
                text = com.wisp.app.ui.util.AmountFormatter.formatShort(
                    sats,
                    androidx.compose.ui.platform.LocalContext.current
                ),
                style = MaterialTheme.typography.labelSmall,
                color = orange
            )

            // Message (if present) — image URLs collapse to "[image]"
            // since the banner only has room for a single line and a
            // dumped URL crowds out the sats amount. Full image renders
            // inline in the engagement drawer below.
            if (message.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = com.wisp.app.ui.util.ZapMessageImage.previewText(message),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private val dateTimeFormat = SimpleDateFormat("MMM d, HH:mm", Locale.US)
private val dateTimeYearFormat = SimpleDateFormat("MMM d, yyyy", Locale.US)

/**
 * Format an epoch timestamp into a relative or absolute time string.
 * Avoids Calendar allocations for the s/m/h/d tiers — simple arithmetic.
 */
private fun formatTimestamp(epoch: Long): String {
    val now = System.currentTimeMillis()
    val millis = epoch * 1000
    val diff = now - millis

    if (diff < 0) return dateTimeFormat.format(Date(millis))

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
        dateTimeYearFormat.format(date)
    } else {
        dateTimeFormat.format(date)
    }
}

/**
 * Self-contained NIP-05 badge that observes verification state.
 * Handles its own subscription to nip05Repo.version so it works correctly
 * in any context (feed, profile, quoted notes, etc.).
 */
@Composable
internal fun Nip05Badge(
    nip05: String,
    pubkey: String,
    nip05Repo: Nip05Repository?,
    onClick: (() -> Unit)? = null,
    maxLines: Int = 1,
    verifiedTint: Color = MaterialTheme.colorScheme.primary,
    iconLeading: Boolean = false,
    /** When false, render only the verification icon — no handle text. The handle itself
     *  is reserved for the profile screen; everywhere else (feed, threads, comments) just
     *  the badge icon appears next to the username. */
    showHandle: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (nip05.isBlank()) return
    LaunchedEffect(nip05Repo, pubkey, nip05) {
        nip05Repo?.checkOrFetch(pubkey, nip05)
    }
    val status by remember(nip05Repo, pubkey) {
        nip05Repo?.statusFlow(pubkey) ?: kotlinx.coroutines.flow.flowOf(Nip05Status.UNKNOWN)
    }.collectAsState(initial = nip05Repo?.getStatus(pubkey) ?: Nip05Status.UNKNOWN)
    val isImpersonator = status == Nip05Status.IMPERSONATOR
    val isError = status == Nip05Status.ERROR
    val textColor = when {
        isImpersonator -> MaterialTheme.colorScheme.onSurfaceVariant
        isError -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.primary
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.then(
            when {
                isError -> Modifier.clickable { nip05Repo?.retry(pubkey) }
                onClick != null -> Modifier.clickable(onClick = onClick)
                else -> Modifier
            }
        )
    ) {
        if (!showHandle) {
            // Icon-only badge: appears once verification resolves. No retry icon here —
            // a transient relay error shouldn't flag every row across the timeline.
            when {
                status == Nip05Status.VERIFIED -> Icon(
                    Icons.Default.Verified,
                    contentDescription = "Verified",
                    tint = verifiedTint,
                    modifier = Modifier.size(14.dp)
                )
                isImpersonator -> Icon(
                    Icons.Default.Cancel,
                    contentDescription = "Impersonator",
                    tint = Color.Red,
                    modifier = Modifier.size(14.dp)
                )
            }
            return@Row
        }
        if (iconLeading) {
            if (status == Nip05Status.VERIFIED) {
                Icon(
                    Icons.Default.Verified,
                    contentDescription = "Verified",
                    tint = verifiedTint,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
            } else if (isImpersonator) {
                Icon(
                    Icons.Default.Cancel,
                    contentDescription = "Impersonator",
                    tint = Color.Red,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
            } else if (isError) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "Retry verification",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
            }
        }
        Text(
            text = Nip05.formatForDisplay(nip05),
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (!iconLeading) {
            if (status == Nip05Status.VERIFIED) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Default.Verified,
                    contentDescription = "Verified",
                    tint = verifiedTint,
                    modifier = Modifier.size(14.dp)
                )
            }
            if (isImpersonator) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Default.Cancel,
                    contentDescription = "Impersonator",
                    tint = Color.Red,
                    modifier = Modifier.size(14.dp)
                )
            }
            if (isError) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "Retry verification",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
fun FilteredNotePlaceholder(
    reason: EventRepository.FilteredContentReason,
    onReveal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = when (reason) {
        EventRepository.FilteredContentReason.BLOCKED -> "Note from a blocked account"
        EventRepository.FilteredContentReason.MUTED -> "Note matches your mute filters"
        EventRepository.FilteredContentReason.WOT -> "Note from outside your Web of Trust"
        EventRepository.FilteredContentReason.SPAM -> "Note flagged by anti-spam filter"
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable(onClick = onReveal)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Show anyway",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
