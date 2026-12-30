package com.wisp.app.ui.component

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.wisp.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val FireEmber = Color(0xFFFF922B)
private val CenterPlayYellow = Color(0xFFFACC15)
private val CenterMiniRed = Color(0xFFDC2626)
private val LiveGreen = Color(0xFF4ADE80)
private val BehindLiveAmber = Color(0xFFFDE047)
private val PillBackground = Color(0x99000000)

@OptIn(UnstableApi::class)
@Composable
fun FireWispVideoOverlay(
    player: ExoPlayer,
    isLiveStream: Boolean,
    isFullScreen: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isMuted: Boolean,
    volume: Float = 1f,
    playbackSpeed: Float,
    boostEnabled: Boolean,
    audioOnly: Boolean,
    isBehindLive: Boolean,
    qualityOptions: List<VideoQualityOption>,
    selectedQualityHeight: Int?,
    streamError: String? = null,
    showInitialPlayButton: Boolean = false,
    externalVolumeOverlayPercent: Int? = null,
    onRetryStream: (() -> Unit)? = null,
    onTogglePlayPause: () -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: ((Float) -> Unit)? = null,
    onCycleSpeed: () -> Unit,
    onToggleBoost: () -> Unit,
    onSelectQuality: (Int?) -> Unit,
    onToggleAudioOnly: () -> Unit,
    onGoLive: () -> Unit,
    onDownload: (() -> Unit)? = null,
    onCopyUrl: (() -> Unit)? = null,
    onEnterPip: (() -> Unit)? = null,
    onToggleFullScreen: (() -> Unit)? = null,
    onCloseFullScreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var showControls by remember(player, isFullScreen) { mutableStateOf(isFullScreen) }
    var interactionNonce by remember(player) { mutableIntStateOf(0) }
    var qualityMenuExpanded by remember(player) { mutableStateOf(false) }
    var isAdjustingVolume by remember(player) { mutableStateOf(false) }

    var positionMs by remember(player) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var durationMs by remember(player) {
        val dur = player.duration
        mutableLongStateOf(if (dur != C.TIME_UNSET && dur > 0L) dur else 0L)
    }
    var bufferedMs by remember(player) { mutableLongStateOf(player.bufferedPosition.coerceAtLeast(0L)) }
    var isScrubbing by remember(player) { mutableStateOf(false) }
    var scrubFraction by remember(player) { mutableFloatStateOf(0f) }

    // Keep timeline duration & position immediately synced with ExoPlayer metadata events
    // (covers paused fullscreen entry and delayed HLS/MP4 duration resolution on Android 16/Pixel 9a).
    DisposableEffect(player, isLiveStream) {
        val syncTimeline = {
            if (!isLiveStream) {
                val dur = player.duration
                if (dur != C.TIME_UNSET && dur > 0L) {
                    durationMs = dur
                }
                if (!isScrubbing) {
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                    bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
                }
            }
        }
        syncTimeline()
        val timelineListener = object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                syncTimeline()
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                syncTimeline()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncTimeline()
            }
        }
        player.addListener(timelineListener)
        onDispose {
            player.removeListener(timelineListener)
        }
    }

    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var doubleTapFeedback by remember { mutableStateOf<Pair<TapSeekZone, Int>?>(null) }
    var seekBadgeCounter by remember { mutableIntStateOf(0) }
    var hold2xActive by remember(player) { mutableStateOf(false) }

    val latestSpeed by rememberUpdatedState(playbackSpeed)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val latestDurationMs by rememberUpdatedState(durationMs)

    // Poll playback timeline while playing or while controls are open on VOD clips.
    LaunchedEffect(player, isLiveStream, isPlaying, showControls, isScrubbing) {
        if (isLiveStream || (!isPlaying && !showControls)) return@LaunchedEffect
        while (true) {
            if (!isScrubbing) {
                val dur = player.duration
                if (dur != C.TIME_UNSET && dur > 0L) {
                    durationMs = dur
                }
                positionMs = player.currentPosition.coerceAtLeast(0L)
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
            }
            delay(250L)
        }
    }

    // Auto-hide overlay after inactivity while playing.
    LaunchedEffect(showControls, isPlaying, isScrubbing, qualityMenuExpanded, isAdjustingVolume, interactionNonce) {
        if (showControls && isPlaying && !isScrubbing && !qualityMenuExpanded && !isAdjustingVolume) {
            delay(2_600L)
            showControls = false
        }
    }

    // Clear double-tap badge briefly after showing it.
    LaunchedEffect(doubleTapFeedback) {
        if (doubleTapFeedback != null) {
            delay(700L)
            doubleTapFeedback = null
        }
    }

    // Safety net: restore playback speed if composable is disposed while holding 2x.
    DisposableEffect(player) {
        onDispose {
            if (hold2xActive) {
                hold2xActive = false
                player.setPlaybackSpeed(latestSpeed)
            }
        }
    }

    val displayPosMs = if (isScrubbing && durationMs > 0L) {
        (scrubFraction * durationMs).toLong()
    } else {
        positionMs
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
    ) {
        // Gesture surface sits beneath visible controls so buttons consume clicks normally
        // and vertical feed flings in LazyColumn remain unintercepted.
        // Live streams omit onDoubleTap so single taps toggle controls immediately without the 300ms double-tap delay.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(player, isLiveStream) {
                    if (isLiveStream) {
                        detectTapGestures(
                            onTap = {
                                showControls = !showControls
                                interactionNonce++
                            }
                        )
                    } else {
                        detectTapGestures(
                            onTap = {
                                showControls = !showControls
                                interactionNonce++
                            },
                            onDoubleTap = { offset ->
                                when (val zone = classifyTapSeekZone(offset.x, containerWidthPx)) {
                                    TapSeekZone.LEFT -> {
                                        val dur = player.duration.let {
                                            if (it != C.TIME_UNSET && it > 0L) it else latestDurationMs
                                        }
                                        val target = computeDoubleTapSeekMs(
                                            currentMs = player.currentPosition.coerceAtLeast(0L),
                                            durationMs = dur,
                                            deltaMs = -10_000L
                                        )
                                        player.seekTo(target)
                                        positionMs = target
                                        seekBadgeCounter++
                                        doubleTapFeedback = zone to seekBadgeCounter
                                        interactionNonce++
                                    }
                                    TapSeekZone.RIGHT -> {
                                        val dur = player.duration.let {
                                            if (it != C.TIME_UNSET && it > 0L) it else latestDurationMs
                                        }
                                        val target = computeDoubleTapSeekMs(
                                            currentMs = player.currentPosition.coerceAtLeast(0L),
                                            durationMs = dur,
                                            deltaMs = 10_000L
                                        )
                                        player.seekTo(target)
                                        positionMs = target
                                        seekBadgeCounter++
                                        doubleTapFeedback = zone to seekBadgeCounter
                                        interactionNonce++
                                    }
                                    TapSeekZone.CENTER -> {
                                        latestOnTogglePlayPause()
                                        showControls = true
                                        interactionNonce++
                                    }
                                }
                            },
                            onPress = {
                                val savedSpeed = latestSpeed
                                var triggered2x = false
                                val holdJob = scope.launch {
                                    delay(380L)
                                    if (latestIsPlaying) {
                                        triggered2x = true
                                        hold2xActive = true
                                        player.setPlaybackSpeed(2f)
                                    }
                                }
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    holdJob.cancel()
                                    if (triggered2x) {
                                        hold2xActive = false
                                        player.setPlaybackSpeed(savedSpeed)
                                    }
                                }
                            }
                        )
                    }
                }
        )

        // Hold-to-2x speed pill indicator
        AnimatedVisibility(
            visible = hold2xActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC1C140D)
            ) {
                Text(
                    text = "2x \u00BB",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = FireEmber,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }

        // Double-tap -10s / +10s seek indicator badges
        val activeSeekBadge = doubleTapFeedback
        if (activeSeekBadge != null) {
            val (zone, _) = activeSeekBadge
            val isLeft = zone == TapSeekZone.LEFT
            Box(
                modifier = Modifier
                    .align(if (isLeft) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 24.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isLeft) "\u00AB 10s" else "10s \u00BB",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = FireEmber
                )
            }
        }

        // Error or buffering status
        if (streamError != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.74f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = streamError,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    if (onRetryStream != null) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = onRetryStream,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FireEmber,
                                contentColor = Color.Black
                            )
                        ) {
                            Text("Retry stream")
                        }
                    }
                }
            }
        } else if (isBuffering) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = FireEmber,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        // Center transport row: [ Red Mini ] [ Big Yellow Play/Pause ] [ Fullscreen ]
        // Keep tappable even during HLS buffering when controls are visible so taps aren't swallowed.
        val wantsPlay = isPlaying || (isBuffering && player.playWhenReady)
        val showCenterPlay = streamError == null && (showInitialPlayButton || !wantsPlay)
        val showCenterRow = streamError == null && (showControls || (!isBuffering && showCenterPlay))
        if (showCenterRow) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.align(Alignment.Center)
            ) {
                if (showControls && onEnterPip != null) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(CenterMiniRed.copy(alpha = 0.92f))
                            .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                            .clickable {
                                onEnterPip()
                                interactionNonce++
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_pip),
                            contentDescription = "Mini player",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(CenterPlayYellow.copy(alpha = 0.94f))
                        .border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onTogglePlayPause()
                            interactionNonce++
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (showCenterPlay) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = if (showCenterPlay) "Play" else "Pause",
                        tint = Color(0xFF14100C),
                        modifier = Modifier.size(34.dp)
                    )
                }

                if (showControls && onToggleFullScreen != null) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xCC1C1917))
                            .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                            .clickable {
                                onToggleFullScreen()
                                interactionNonce++
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isFullScreen) {
                            Icon(
                                imageVector = Icons.Filled.FullscreenExit,
                                contentDescription = "Exit fullscreen",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_fullscreen),
                                contentDescription = "Fullscreen",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }

        // Centered volume HUD while dragging slider or swiping right edge in fullscreen
        val effectiveVolume = VideoVolumeHelper.effectivePlayerVolume(isMuted, volume)
        val volumePercent = (effectiveVolume * 100f).roundToInt().coerceIn(0, 100)
        val hudPercent = externalVolumeOverlayPercent ?: if (isAdjustingVolume) volumePercent else null
        if (hudPercent != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 84.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when {
                            hudPercent == 0 -> Icons.AutoMirrored.Filled.VolumeOff
                            hudPercent < 50 -> Icons.AutoMirrored.Filled.VolumeDown
                            else -> Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = null,
                        tint = FireEmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (hudPercent == 0) "Muted" else "Volume $hudPercent%",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        // Top controls bar (Mute/Unmute & Equaliser top-left, options top-right, full-width Volume bar below)
        AnimatedVisibility(
            visible = showControls && streamError == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val buttonColors = IconButtonDefaults.iconButtonColors(
                containerColor = PillBackground,
                contentColor = Color.White
            )
            val muteIcon = when {
                isMuted || volume <= 0.01f -> Icons.AutoMirrored.Filled.VolumeOff
                volume < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                else -> Icons.AutoMirrored.Filled.VolumeUp
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xC8000000), Color.Transparent)
                        )
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isFullScreen && onCloseFullScreen != null) {
                        IconButton(
                            onClick = onCloseFullScreen,
                            colors = buttonColors,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }

                    Spacer(Modifier.weight(1f))

                    if (isLiveStream) {
                        if (qualityOptions.isNotEmpty()) {
                            Box {
                                OverlayTextPill(
                                    label = selectedQualityHeight?.let { "${it}p" } ?: "Auto",
                                    containerColor = PillBackground,
                                    textColor = Color.White,
                                    onClick = {
                                        qualityMenuExpanded = true
                                        interactionNonce++
                                    }
                                )
                                DropdownMenu(
                                    expanded = qualityMenuExpanded,
                                    onDismissRequest = {
                                        qualityMenuExpanded = false
                                        interactionNonce++
                                    }
                                ) {
                                    qualityOptions.forEach { option ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = option.label,
                                                    color = if (option.maxHeight == selectedQualityHeight) {
                                                        FireEmber
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    }
                                                )
                                            },
                                            onClick = {
                                                onSelectQuality(option.maxHeight)
                                                qualityMenuExpanded = false
                                                interactionNonce++
                                            }
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        OverlayTextPill(
                            label = if (audioOnly) "Audio \u2713" else "Audio",
                            containerColor = if (audioOnly) Color(0xCC065F46) else PillBackground,
                            textColor = if (audioOnly) Color(0xFF6EE7B7) else Color.White,
                            onClick = {
                                onToggleAudioOnly()
                                interactionNonce++
                            }
                        )
                        Spacer(Modifier.width(4.dp))
                    } else {
                        OverlayTextPill(
                            label = VideoPlaybackSpeed.formatLabel(playbackSpeed),
                            containerColor = PillBackground,
                            textColor = if (playbackSpeed != 1f) FireEmber else Color.White,
                            onClick = {
                                onCycleSpeed()
                                interactionNonce++
                            }
                        )
                        Spacer(Modifier.width(4.dp))
                    }

                    OverlayTextPill(
                        label = if (boostEnabled) "Boost 2x" else "Boost",
                        containerColor = if (boostEnabled) Color(0xCC7C2D12) else PillBackground,
                        textColor = if (boostEnabled) FireEmber else Color.White,
                        onClick = {
                            onToggleBoost()
                            interactionNonce++
                        }
                    )

                    if (onCopyUrl != null) {
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                onCopyUrl()
                                interactionNonce++
                            },
                            colors = buttonColors,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copy URL",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    if (onDownload != null) {
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                onDownload()
                                interactionNonce++
                            },
                            colors = buttonColors,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_download),
                                contentDescription = "Download",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // Vertical left-edge volume bar for live and VOD streams
        AnimatedVisibility(
            visible = onVolumeChange != null && showControls && streamError == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp)
        ) {
            VerticalEmberVolumeBar(
                value = effectiveVolume,
                isMuted = isMuted,
                volumePercent = volumePercent,
                onValueChange = {
                    onVolumeChange?.invoke(it)
                    interactionNonce++
                },
                onToggleMute = {
                    onToggleMute()
                    interactionNonce++
                },
                onDragStateChange = { dragging ->
                    isAdjustingVolume = dragging
                    interactionNonce++
                }
            )
        }

        // Bottom ember scrubber, volume bar & transport bar
        AnimatedVisibility(
            visible = showControls && streamError == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xD9000000))
                        )
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                if (!isLiveStream && durationMs > 0L) {
                    val progressFraction = (displayPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val bufferedFraction = (bufferedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    EmberScrubberBar(
                        progressFraction = progressFraction,
                        bufferedFraction = bufferedFraction,
                        isScrubbing = isScrubbing,
                        onSeekFraction = { frac ->
                            val targetMs = (frac.coerceIn(0f, 1f) * durationMs).toLong()
                            player.seekTo(targetMs)
                            positionMs = targetMs
                            interactionNonce++
                        },
                        onScrubStart = { frac ->
                            isScrubbing = true
                            scrubFraction = frac.coerceIn(0f, 1f)
                            interactionNonce++
                        },
                        onScrubUpdate = { frac ->
                            scrubFraction = frac.coerceIn(0f, 1f)
                        },
                        onScrubEnd = {
                            val targetMs = (scrubFraction.coerceIn(0f, 1f) * durationMs).toLong()
                            player.seekTo(targetMs)
                            positionMs = targetMs
                            isScrubbing = false
                            interactionNonce++
                        }
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLiveStream) {
                        if (onVolumeChange != null) {
                            Spacer(Modifier.width(62.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isBehindLive) Color(0xCC9A3412) else Color(0x99000000),
                            modifier = Modifier.clickable {
                                onGoLive()
                                interactionNonce++
                            }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (isBehindLive) BehindLiveAmber else LiveGreen)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (isBehindLive) "Go Live" else "LIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (isBehindLive) BehindLiveAmber else LiveGreen
                                )
                            }
                        }
                    } else if (durationMs > 0L) {
                        if (onVolumeChange != null) {
                            Spacer(Modifier.width(62.dp))
                        }
                        Text(
                            text = "${formatVideoClock(displayPosMs)} / ${formatVideoClock(durationMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontFamily = FontFamily.Monospace,
                            color = Color.White.copy(alpha = 0.9f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    MiniVideoEqualizer(
                        active = isPlaying && !isMuted && showControls,
                        boosted = boostEnabled,
                        modifier = Modifier.padding(start = 6.dp)
                    )

                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun EmberVolumeSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onDragStateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var widthPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnDragState by rememberUpdatedState(onDragStateChange)
    val clamped = value.coerceIn(0f, 1f)

    BoxWithConstraints(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .height(38.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (widthPx > 0f) {
                        latestOnChange((offset.x / widthPx).coerceIn(0f, 1f))
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        latestOnDragState(true)
                        if (widthPx > 0f) {
                            latestOnChange((offset.x / widthPx).coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = {
                        isDragging = false
                        latestOnDragState(false)
                    },
                    onDragCancel = {
                        isDragging = false
                        latestOnDragState(false)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (widthPx > 0f) {
                            latestOnChange((change.position.x / widthPx).coerceIn(0f, 1f))
                        }
                    }
                )
            }
    ) {
        val density = LocalDensity.current
        val trackHeight = if (isDragging) 7.dp else 6.dp
        val thumbSize = if (isDragging) 22.dp else 18.dp
        val thumbRadiusPx = with(density) { (thumbSize / 2).toPx() }
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val thumbOffsetX = ((clamped * maxWidthPx) - thumbRadiusPx)
            .coerceIn(0f, (maxWidthPx - thumbRadiusPx * 2f).coerceAtLeast(0f))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.White.copy(alpha = 0.28f))
        ) {
            if (clamped > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped)
                        .fillMaxHeight()
                        .background(FireEmber)
                )
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .offset { IntOffset(thumbOffsetX.roundToInt(), 0) }
                .size(thumbSize)
                .clip(CircleShape)
                .background(FireEmber)
                .border(1.5.dp, Color.White, CircleShape)
        ) {}
    }
}

@Composable
private fun VerticalEmberVolumeBar(
    value: Float,
    isMuted: Boolean,
    volumePercent: Int,
    onValueChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onDragStateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val volumeMuteIcon = when {
        isMuted || value <= 0.01f -> Icons.AutoMirrored.Filled.VolumeOff
        value < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
        else -> Icons.AutoMirrored.Filled.VolumeUp
    }
    var heightPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnDragState by rememberUpdatedState(onDragStateChange)
    val clamped = value.coerceIn(0f, 1f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xBD000000))
            .padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Text(
            text = "$volumePercent%",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = Color.White,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier
                .width(42.dp)
                .height(132.dp)
                .onSizeChanged { heightPx = it.height.toFloat() }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (heightPx > 0f) {
                            latestOnChange((1f - (offset.y / heightPx)).coerceIn(0f, 1f))
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            latestOnDragState(true)
                            if (heightPx > 0f) {
                                latestOnChange((1f - (offset.y / heightPx)).coerceIn(0f, 1f))
                            }
                        },
                        onDragEnd = {
                            isDragging = false
                            latestOnDragState(false)
                        },
                        onDragCancel = {
                            isDragging = false
                            latestOnDragState(false)
                        },
                        onVerticalDrag = { change, _ ->
                            // Consume drag so FullScreenVideoPlayer vertical swipe-dismiss cannot trigger
                            change.consume()
                            if (heightPx > 0f) {
                                latestOnChange((1f - (change.position.y / heightPx)).coerceIn(0f, 1f))
                            }
                        }
                    )
                }
        ) {
            val density = LocalDensity.current
            val trackWidth = if (isDragging) 8.dp else 6.dp
            val thumbSize = if (isDragging) 22.dp else 18.dp
            val thumbRadiusPx = with(density) { (thumbSize / 2).toPx() }
            val maxHeightPx = with(density) { maxHeight.toPx() }
            val thumbOffsetY = (((1f - clamped) * maxHeightPx) - thumbRadiusPx)
                .coerceIn(0f, (maxHeightPx - thumbRadiusPx * 2f).coerceAtLeast(0f))

            Box(
                modifier = Modifier
                    .width(trackWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = 0.28f))
            ) {
                if (clamped > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .width(trackWidth)
                            .fillMaxHeight(clamped)
                            .background(FireEmber)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, thumbOffsetY.roundToInt()) }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(FireEmber)
                    .border(1.5.dp, Color.White, CircleShape)
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggleMute)
        ) {
            Icon(
                imageVector = volumeMuteIcon,
                contentDescription = if (isMuted) "Unmute" else "Mute",
                tint = if (isMuted || value <= 0.01f) Color.White.copy(alpha = 0.7f) else FireEmber,
                modifier = Modifier.size(33.dp)
            )
        }
    }
}

@Composable
private fun OverlayTextPill(
    label: String,
    containerColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        modifier = Modifier
            .height(34.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = textColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun EmberScrubberBar(
    progressFraction: Float,
    bufferedFraction: Float,
    isScrubbing: Boolean,
    onSeekFraction: (Float) -> Unit,
    onScrubStart: (Float) -> Unit,
    onScrubUpdate: (Float) -> Unit,
    onScrubEnd: () -> Unit
) {
    var widthPx by remember { mutableFloatStateOf(0f) }
    val latestOnSeek by rememberUpdatedState(onSeekFraction)
    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrubUpdate by rememberUpdatedState(onScrubUpdate)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)

    BoxWithConstraints(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (widthPx > 0f) {
                        latestOnSeek((offset.x / widthPx).coerceIn(0f, 1f))
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (widthPx > 0f) {
                            latestOnScrubStart((offset.x / widthPx).coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = { latestOnScrubEnd() },
                    onDragCancel = { latestOnScrubEnd() },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (widthPx > 0f) {
                            latestOnScrubUpdate((change.position.x / widthPx).coerceIn(0f, 1f))
                        }
                    }
                )
            }
    ) {
        val density = LocalDensity.current
        val trackHeight = if (isScrubbing) 5.dp else 3.5.dp
        val thumbSize = if (isScrubbing) 14.dp else 11.dp
        val thumbRadiusPx = with(density) { (thumbSize / 2).toPx() }
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val thumbOffsetX = ((progressFraction.coerceIn(0f, 1f) * maxWidthPx) - thumbRadiusPx)
            .coerceIn(0f, (maxWidthPx - thumbRadiusPx * 2f).coerceAtLeast(0f))

        // Track background
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.22f))
        ) {
            if (bufferedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(bufferedFraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(Color.White.copy(alpha = 0.42f))
                )
            }
            if (progressFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(FireEmber)
                )
            }
        }

        // Thumb
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetX.roundToInt(), 0) }
                .size(thumbSize)
                .clip(CircleShape)
                .background(FireEmber)
        )
    }
}

private const val MINI_EQ_BANDS = 5

@Composable
private fun MiniVideoEqualizer(
    active: Boolean,
    boosted: Boolean,
    modifier: Modifier = Modifier
) {
    var bands by remember { mutableStateOf(FloatArray(MINI_EQ_BANDS) { 0.18f }) }

    LaunchedEffect(active, boosted) {
        if (!active) {
            bands = FloatArray(MINI_EQ_BANDS) { 0.18f }
            return@LaunchedEffect
        }
        val startMs = System.currentTimeMillis()
        while (true) {
            val t = (System.currentTimeMillis() - startMs) * 0.0046
            val volScale = if (boosted) 1.08f else 0.85f
            val next = FloatArray(MINI_EQ_BANDS)
            for (i in 0 until MINI_EQ_BANDS) {
                val wave = 0.44 +
                    0.30 * sin(t * (1.7 + i * 0.42) + i * 1.1) +
                    0.20 * cos(t * (3.1 + i * 0.35) - i * 1.6)
                next[i] = (wave.toFloat() * volScale).coerceIn(0.14f, 0.96f)
            }
            bands = next
            delay(42L)
        }
    }

    val eqColors = remember(boosted) {
        if (boosted) {
            listOf(
                Color(0xFFFFF3BF),
                Color(0xFFFF922B),
                Color(0xFFFACC15),
                Color(0xFF4ADE80),
                Color(0xFF10B981)
            )
        } else {
            listOf(
                Color(0xFFEF4444),
                Color(0xFFFF922B),
                Color(0xFFFACC15),
                Color(0xFF4ADE80),
                Color(0xFF10B981)
            )
        }
    }

    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .height(14.dp)
            .padding(horizontal = 4.dp)
    ) {
        for (i in 0 until MINI_EQ_BANDS) {
            val frac = if (active) bands[i].coerceIn(0.14f, 1f) else 0.18f
            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
            ) {
                if (active) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(frac)
                            .clip(CircleShape)
                            .background(Brush.verticalGradient(colors = eqColors))
                    )
                }
            }
        }
    }
}
