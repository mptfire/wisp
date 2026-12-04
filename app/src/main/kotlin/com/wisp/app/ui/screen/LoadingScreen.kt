package com.wisp.app.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.wisp.app.viewmodel.FeedViewModel
import com.wisp.app.viewmodel.InitLoadingState
import kotlinx.coroutines.delay

@Composable
fun LoadingScreen(
    viewModel: FeedViewModel,
    onReady: () -> Unit
) {
    val initLoadingState by viewModel.initLoadingState.collectAsState()
    val feed by viewModel.feed.collectAsState()
    val initialLoadDone by viewModel.initialLoadDone.collectAsState()
    val switching by viewModel.accountSwitching.collectAsState()
    val generation by viewModel.accountGeneration.collectAsState()

    var timedOut by remember(generation, switching) { mutableStateOf(false) }
    var emptyDoneGraceExpired by remember(generation, switching) { mutableStateOf(false) }
    var feedSettled by remember(generation, switching) { mutableStateOf(false) }
    LaunchedEffect(feed.size, generation, switching) {
        feedSettled = false
        if (!switching && feed.isNotEmpty()) {
            delay(150)
            feedSettled = true
        }
    }
    LaunchedEffect(initLoadingState, feed.isEmpty(), generation, switching) {
        emptyDoneGraceExpired = false
        if (!switching && initLoadingState == InitLoadingState.Done && feed.isEmpty()) {
            delay(3_000)
            emptyDoneGraceExpired = true
        }
    }

    val profileVersion by viewModel.eventRepo.profileVersion.collectAsState()
    val pubkey = remember(generation, switching) { if (switching) null else viewModel.getUserPubkey() }
    val liveProfile = remember(pubkey, profileVersion, switching) {
        if (switching) null else pubkey?.let { viewModel.profileRepo.get(it) }
    }

    // Use locally cached avatar file if available (instant, no network/decode overhead),
    // otherwise fall back to the remote URL or persisted account-list metadata
    val localAvatar = remember(pubkey, profileVersion, switching) {
        if (switching) null else pubkey?.let { viewModel.profileRepo.getLocalAvatar(it) }
    }
    val accountMeta = remember(pubkey, switching) {
        if (switching || pubkey == null) null
        else viewModel.keyRepo.getAccountList().firstOrNull { it.pubkeyHex == pubkey }
    }

    // Sticky profile state — updates reactively when profile kind-0 or local avatar arrives
    var stickyPicture by remember(pubkey) {
        mutableStateOf(localAvatar ?: liveProfile?.picture ?: accountMeta?.picture)
    }
    var stickyName by remember(pubkey) {
        mutableStateOf(liveProfile?.displayString ?: accountMeta?.displayName)
    }

    val foundProfile = if (!switching) initLoadingState as? InitLoadingState.FoundProfile else null
    val resolvedPicture = localAvatar ?: foundProfile?.picture ?: liveProfile?.picture ?: accountMeta?.picture
    val resolvedName = foundProfile?.name ?: liveProfile?.displayString ?: accountMeta?.displayName
    if (!switching) {
        if (stickyPicture == null && resolvedPicture != null) {
            stickyPicture = resolvedPicture
        } else if (resolvedPicture != null && localAvatar != null && stickyPicture != localAvatar) {
            stickyPicture = localAvatar
        }
        if (stickyName == null && resolvedName != null) {
            stickyName = resolvedName
        }
    }

    val showProfilePic = stickyPicture != null

    // Safety timeout
    LaunchedEffect(generation, switching) {
        if (switching) return@LaunchedEffect
        delay(30_000)
        timedOut = true
    }

    // Navigate when ready: proceed as soon as init is done with notes, or 5+ notes have settled,
    // or 3s after init reaches Done if relays returned zero events.
    LaunchedEffect(initLoadingState, timedOut, emptyDoneGraceExpired, feed.size, initialLoadDone, feedSettled, generation, switching) {
        if (switching || viewModel.accountSwitching.value || generation != viewModel.accountGeneration.value) return@LaunchedEffect
        val initDone = initLoadingState == InitLoadingState.Done
        val feedReady = feed.isNotEmpty()
        if (timedOut && feedReady) {
            viewModel.markLoadingComplete()
            onReady()
        } else if ((timedOut || emptyDoneGraceExpired) && initDone) {
            // Safety: init finished but no notes arrived — don't wait forever
            viewModel.markLoadingComplete()
            onReady()
        } else if (initDone && feedReady) {
            viewModel.markLoadingComplete()
            onReady()
        } else if (feed.size >= 5 && feedSettled) {
            // Early exit: enough notes to show a useful feed and the feed has gone
            // quiet — don't wait for full EOSE, notes keep trickling after.
            viewModel.markLoadingComplete()
            onReady()
        }
    }

    val isWarmStart = initLoadingState is InitLoadingState.WarmLoading ||
        (initLoadingState is InitLoadingState.Subscribing && stickyPicture != null && liveProfile != null) ||
        (initLoadingState is InitLoadingState.Done && stickyPicture != null && liveProfile != null)

    // Rotating status text for warm start
    var warmMessageIndex by remember { mutableStateOf(0) }
    if (isWarmStart) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(2000)
                warmMessageIndex = (warmMessageIndex + 1) % 3
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            ) {
                // Profile picture / blank circle with crossfade
                AnimatedContent(
                    targetState = showProfilePic,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "avatar"
                ) { showPic ->
                    if (showPic && stickyPicture != null) {
                        AsyncImage(
                            model = stickyPicture,
                            contentDescription = "Profile picture",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(80.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                        )
                    }
                }

                // Show name if available (sticky — stays once set)
                if (showProfilePic && stickyName != null) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = stickyName!!,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(Modifier.height(32.dp))

                if (isWarmStart) {
                    // Warm start: no progress bar, just rotating status text
                    AnimatedContent(
                        targetState = warmMessageIndex,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "warm-status"
                    ) { index ->
                        val warmMessage = when (index) {
                            0 -> stringResource(R.string.loading_connecting_relays)
                            1 -> stringResource(R.string.loading_finding_posts)
                            else -> stringResource(R.string.loading_preparing_feed)
                        }
                        Text(
                            text = warmMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    // Cold start: determinate progress bar + status text
                    if (feed.isEmpty()) {
                        if (initLoadingState is InitLoadingState.Done) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { initLoadingProgress(initLoadingState) },
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }

                        Spacer(Modifier.height(16.dp))
                    }

                    val (textRes, args) = initLoadingText(initLoadingState)
                    if (textRes != 0) {
                        AnimatedContent(
                            targetState = textRes to args,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "status"
                        ) { (resId, formatArgs) ->
                            Text(
                                text = stringResource(resId, *formatArgs),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun initLoadingProgress(state: InitLoadingState): Float {
    return when (state) {
        is InitLoadingState.SearchingProfile -> 0.05f
        is InitLoadingState.FoundProfile -> 0.12f
        is InitLoadingState.FindingFriends -> {
            val frac = if (state.total > 0) state.found.toFloat() / state.total else 0f
            0.12f + frac * 0.33f
        }
        is InitLoadingState.DiscoveringNetwork -> {
            val frac = if (state.total > 0) state.fetched.toFloat() / state.total else 0f
            0.45f + frac * 0.35f
        }
        is InitLoadingState.ExpandingRelays -> 0.85f
        is InitLoadingState.WarmLoading -> 0f
        is InitLoadingState.Subscribing -> 1f
        is InitLoadingState.Done -> 1f
    }
}

internal fun initLoadingText(state: InitLoadingState): Pair<Int, Array<Any>> {
    return when (state) {
        is InitLoadingState.SearchingProfile -> R.string.loading_searching_profile to emptyArray()
        is InitLoadingState.FoundProfile -> 0 to emptyArray()
        is InitLoadingState.FindingFriends -> {
            if (state.total > 0) R.string.loading_finding_friends_progress to arrayOf(state.found, state.total)
            else R.string.loading_finding_friends to emptyArray()
        }
        is InitLoadingState.DiscoveringNetwork -> R.string.loading_discovering_network to arrayOf(state.fetched, state.total)
        is InitLoadingState.ExpandingRelays -> R.string.loading_expanding_relays to arrayOf(state.relayCount)
        is InitLoadingState.WarmLoading -> 0 to emptyArray()
        is InitLoadingState.Subscribing -> R.string.loading_subscribing to emptyArray()
        is InitLoadingState.Done -> R.string.loading_notes to emptyArray()
    }
}
