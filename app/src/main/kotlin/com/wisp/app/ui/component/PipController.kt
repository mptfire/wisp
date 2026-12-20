package com.wisp.app.ui.component

import android.content.Context
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.BehindLiveWindowException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class PipState(
    val url: String,
    val player: ExoPlayer,
    val aspectRatio: Float,
    val isLiveStream: Boolean = false,
    val liveHostPubkey: String? = null,
    val liveDTag: String? = null,
    val streamTitle: String? = null
)

internal object VideoVolumeHelper {
    fun clampVolume(volume: Float): Float = volume.coerceIn(0f, 1f)

    fun unmuteRestoreVolume(currentVolume: Float): Float =
        if (currentVolume <= 0.01f) 0.5f else currentVolume.coerceIn(0f, 1f)

    fun effectivePlayerVolume(isMuted: Boolean, volume: Float): Float =
        if (isMuted) 0f else volume.coerceIn(0f, 1f)
}

internal fun computePipAspectRatio(aspectRatio: Float): Pair<Int, Int> {
    val safe = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else (16f / 9f)
    val clamped = safe.coerceIn(0.42f, 2.38f)
    return (clamped * 1000f).roundToInt() to 1000
}

object PipController {
    val globalMuted = MutableStateFlow(true)
    val globalVolume = MutableStateFlow(1.0f)
    val activeVideoUrl = MutableStateFlow<String?>(null)
    val pipState = MutableStateFlow<PipState?>(null)
    val isInSystemPip = MutableStateFlow(false)
    private var pendingReclaim: Pair<String, ExoPlayer>? = null

    fun initMuteFromPrefs(context: Context) {
        val prefs = com.wisp.app.repo.InterfacePreferences(context)
        globalMuted.value = prefs.isVideoMutedByDefault()
        globalVolume.value = prefs.getVideoVolume()
    }

    fun setGlobalMuted(context: Context, muted: Boolean) {
        val prefs = com.wisp.app.repo.InterfacePreferences(context)
        if (!muted) {
            val restored = VideoVolumeHelper.unmuteRestoreVolume(globalVolume.value)
            if (restored != globalVolume.value) {
                globalVolume.value = restored
                prefs.setVideoVolume(restored)
            }
        }
        globalMuted.value = muted
        prefs.setVideoMutedByDefault(muted)
    }

    fun setGlobalVolume(context: Context, volume: Float) {
        val clamped = VideoVolumeHelper.clampVolume(volume)
        val prefs = com.wisp.app.repo.InterfacePreferences(context)
        globalVolume.value = clamped
        prefs.setVideoVolume(clamped)
        if (clamped <= 0.01f && !globalMuted.value) {
            globalMuted.value = true
            prefs.setVideoMutedByDefault(true)
        } else if (clamped > 0.01f && globalMuted.value) {
            globalMuted.value = false
            prefs.setVideoMutedByDefault(false)
        }
    }

    fun enterPip(
        url: String,
        player: ExoPlayer,
        aspectRatio: Float,
        isLiveStream: Boolean = false,
        liveHostPubkey: String? = null,
        liveDTag: String? = null,
        streamTitle: String? = null
    ) {
        val pending = pendingReclaim
        if (pending != null) {
            if (pending.first != url && pending.second !== player) {
                pending.second.release()
            }
            pendingReclaim = null
        }
        val old = pipState.value
        if (old != null && old.url != url && old.player !== player) {
            old.player.release()
        }
        pipState.value = PipState(
            url = url,
            player = player,
            aspectRatio = aspectRatio,
            isLiveStream = isLiveStream,
            liveHostPubkey = liveHostPubkey,
            liveDTag = liveDTag,
            streamTitle = streamTitle
        )
        activeVideoUrl.value = url
    }

    fun hasPendingReclaim(url: String): Boolean = pendingReclaim?.first == url

    fun prepareReclaim(url: String) {
        val state = pipState.value ?: return
        if (state.url != url) return
        val prev = pendingReclaim
        if (prev != null && prev.first != url && prev.second !== state.player) {
            prev.second.release()
        }
        pendingReclaim = url to state.player
        pipState.value = null
    }

    fun exitPip() {
        val pending = pendingReclaim
        val state = pipState.value
        if (pending != null) {
            if (pending.second !== state?.player) {
                pending.second.release()
            }
            pendingReclaim = null
        }
        if (state == null) return
        pipState.value = null
        activeVideoUrl.compareAndSet(state.url, null)
        VideoMediaSession.release()
        state.player.release()
    }

    fun reclaimPlayer(url: String): ExoPlayer? {
        val pending = pendingReclaim
        if (pending != null && pending.first == url) {
            pendingReclaim = null
            return pending.second
        }
        val state = pipState.value ?: return null
        if (state.url != url) return null
        pipState.value = null
        return state.player
    }
}

@Composable
fun FloatingVideoPlayer(
    onExpandToFullScreen: (pipState: PipState, positionMs: Long) -> Unit,
    onReturnToLiveStream: ((hostPubkey: String, dTag: String) -> Unit)? = null,
    onEnterSystemPip: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val state by PipController.pipState.collectAsState()
    val inSystemPip by PipController.isInSystemPip.collectAsState()
    val currentState = state

    val context = LocalContext.current

    if (!inSystemPip) {
    AnimatedVisibility(
        visible = currentState != null,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier
    ) {
        val pipState = currentState ?: return@AnimatedVisibility
        val isMuted by PipController.globalMuted.collectAsState()
        val volume by PipController.globalVolume.collectAsState()

        DisposableEffect(pipState.player) {
            VideoMediaSession.attach(context, pipState.player)
            onDispose {}
        }

        LaunchedEffect(isMuted, volume) {
            pipState.player.volume = VideoVolumeHelper.effectivePlayerVolume(isMuted, volume)
            pipState.player.setAudioAttributes(
                com.wisp.app.relay.HttpClientFactory.mediaAudioAttributes(),
                !isMuted
            )
        }

        DisposableEffect(pipState.url) {
            onDispose {
                val current = PipController.pipState.value
                if (current?.url == pipState.url && !PipController.isInSystemPip.value) {
                    PipController.exitPip()
                }
            }
        }

        val pipWidth = if (pipState.isLiveStream) 224.dp else 200.dp
        val baseWidthPx = if (pipState.isLiveStream) 224f else 200f
        val pipHeight = (baseWidthPx / pipState.aspectRatio.coerceIn(0.5f, 2.5f))
            .dp
            .coerceIn(112.dp, 260.dp)

        var offsetX by remember { mutableFloatStateOf(0f) }
        var offsetY by remember { mutableFloatStateOf(0f) }

        var showControls by remember { mutableStateOf(false) }
        var controlsTrigger by remember { mutableIntStateOf(0) }

        LaunchedEffect(controlsTrigger, showControls) {
            if (showControls) {
                delay(2_400L)
                showControls = false
            }
        }

        val shape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .width(pipWidth)
                .height(pipHeight)
                .shadow(8.dp, shape)
                .clip(shape)
                .then(
                    if (pipState.isLiveStream) {
                        Modifier.border(1.dp, Color(0x99FF922B), shape)
                    } else {
                        Modifier
                    }
                )
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX += dragAmount.x
                        offsetY += dragAmount.y
                    }
                }
        ) {
            var isPlaying by remember { mutableStateOf(pipState.player.isPlaying) }
            LivePipReconnectEffect(pipState = pipState)

            DisposableEffect(pipState.player) {
                // Sync on mount: entering PiP hands over a playing player whose
                // inline surface just disposed and dropped its keep-awake hold,
                // and the listener below only fires on changes.
                context.updateKeepScreenOn("pip", pipState.player.isPlaying)
                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                        context.updateKeepScreenOn("pip", playing)
                    }
                }
                pipState.player.addListener(listener)
                onDispose {
                    pipState.player.removeListener(listener)
                    context.updateKeepScreenOn("pip", false)
                }
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { pipState.player.setVideoTextureView(it) }
                },
                update = { view -> pipState.player.setVideoTextureView(view) },
                onRelease = { view -> pipState.player.clearVideoTextureView(view) },
                modifier = Modifier.fillMaxSize()
            )

            // Tap overlay to toggle controls
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        showControls = !showControls
                        controlsTrigger++
                    }
            )

            if (pipState.isLiveStream && !showControls) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xAA000000),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4ADE80))
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "LIVE",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF4ADE80)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                val buttonColors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.6f),
                    contentColor = Color.White
                )

                Box(Modifier.fillMaxSize()) {
                    // Close mini player (top-right only; stripped 2nd top-left icon and bottom Chat pill)
                    IconButton(
                        onClick = { PipController.exitPip() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(28.dp),
                        colors = buttonColors
                    ) {
                        Icon(Icons.Filled.Close, "Close", Modifier.size(16.dp))
                    }

                    // Center mini-mode controls: [ Pause/Play ] [ Yellow Redock ] [ Bigger Red Hover PiP ]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        IconButton(
                            onClick = {
                                if (pipState.player.isPlaying) {
                                    pipState.player.pause()
                                } else {
                                    if (pipState.isLiveStream && pipState.player.playbackState == Player.STATE_IDLE) {
                                        pipState.player.seekToDefaultPosition()
                                        pipState.player.prepare()
                                    }
                                    pipState.player.play()
                                }
                                controlsTrigger++
                            },
                            modifier = Modifier.size(38.dp),
                            colors = buttonColors
                        ) {
                            Icon(
                                if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                Modifier.size(22.dp)
                            )
                        }

                        // Yellow center button: redock back to live stream screen (or expand note video)
                        val hostPubkey = pipState.liveHostPubkey
                        val dTag = pipState.liveDTag
                        IconButton(
                            onClick = {
                                if (
                                    pipState.isLiveStream &&
                                    !hostPubkey.isNullOrBlank() &&
                                    !dTag.isNullOrBlank() &&
                                    onReturnToLiveStream != null
                                ) {
                                    PipController.prepareReclaim(pipState.url)
                                    onReturnToLiveStream(hostPubkey, dTag)
                                } else {
                                    val position = pipState.player.currentPosition
                                    val snapshot = pipState
                                    PipController.pipState.value = null
                                    onExpandToFullScreen(snapshot, position)
                                }
                            },
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color(0xFFFACC15),
                                contentColor = Color(0xFF14100C)
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.OpenInFull,
                                contentDescription = "Redock stream",
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        // Bigger red button: OS Full Hover PiP over other apps (or fullscreen fallback)
                        IconButton(
                            onClick = {
                                if (onEnterSystemPip != null) {
                                    onEnterSystemPip()
                                } else {
                                    val position = pipState.player.currentPosition
                                    val snapshot = pipState
                                    PipController.pipState.value = null
                                    onExpandToFullScreen(snapshot, position)
                                }
                            },
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color(0xFFDC2626),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(
                                imageVector = if (onEnterSystemPip != null) Icons.Outlined.PictureInPictureAlt
                                else Icons.Filled.Fullscreen,
                                contentDescription = "Full hover PiP",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color(0xCC000000))
                                )
                            )
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        if (pipState.isLiveStream && !pipState.streamTitle.isNullOrBlank()) {
                            Text(
                                text = pipState.streamTitle,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Start,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(
                                onClick = {
                                    PipController.setGlobalMuted(context, !isMuted)
                                    controlsTrigger++
                                },
                                modifier = Modifier.size(28.dp),
                                colors = buttonColors
                            ) {
                                Icon(
                                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff
                                    else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = if (isMuted) "Unmute" else "Mute",
                                    modifier = Modifier.size(16.dp)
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
fun SystemPipVideoSurface(
    pipState: PipState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isMuted by PipController.globalMuted.collectAsState()
    val volume by PipController.globalVolume.collectAsState()
    LivePipReconnectEffect(pipState = pipState)

    DisposableEffect(pipState.player) {
        VideoMediaSession.attach(context, pipState.player)
        context.updateKeepScreenOn("sys-pip", pipState.player.isPlaying)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                context.updateKeepScreenOn("sys-pip", playing)
            }
        }
        pipState.player.addListener(listener)
        onDispose {
            pipState.player.removeListener(listener)
            context.updateKeepScreenOn("sys-pip", false)
        }
    }

    LaunchedEffect(isMuted, volume) {
        pipState.player.volume = VideoVolumeHelper.effectivePlayerVolume(isMuted, volume)
        pipState.player.setAudioAttributes(
            com.wisp.app.relay.HttpClientFactory.mediaAudioAttributes(),
            !isMuted
        )
    }

    val safeAspect = if (pipState.aspectRatio.isFinite() && pipState.aspectRatio > 0f) {
        pipState.aspectRatio.coerceIn(0.42f, 2.38f)
    } else {
        16f / 9f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { pipState.player.setVideoTextureView(it) }
            },
            update = { view ->
                pipState.player.setVideoTextureView(view)
            },
            onRelease = { view ->
                pipState.player.clearVideoTextureView(view)
            },
            modifier = Modifier
                .fillMaxSize()
                .aspectRatio(safeAspect)
        )
    }
}

/**
 * Keeps HLS live streams alive in mini-player and OS system PiP:
 * - Immediate recovery on [BehindLiveWindowException] (`seekToDefaultPosition` + `prepare` + `play`)
 * - Bounded exponential backoff reconnect on transient network/playlist drops
 * - 18-second buffering stall watchdog so live mini-mode does not silently lose signal
 */
@Composable
private fun LivePipReconnectEffect(pipState: PipState) {
    if (!pipState.isLiveStream) return
    val scope = rememberCoroutineScope()
    var playbackState by remember(pipState.player) { mutableIntStateOf(pipState.player.playbackState) }
    var playWhenReady by remember(pipState.player) { mutableStateOf(pipState.player.playWhenReady) }
    var retryCount by remember(pipState.player) { mutableIntStateOf(0) }
    var behindLiveRetries by remember(pipState.player) { mutableIntStateOf(0) }

    DisposableEffect(pipState.player) {
        var retryJob: Job? = null
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state == Player.STATE_READY) {
                    retryCount = 0
                    behindLiveRetries = 0
                }
            }

            override fun onPlayWhenReadyChanged(pwr: Boolean, reason: Int) {
                playWhenReady = pwr
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                if (playing) {
                    retryCount = 0
                    behindLiveRetries = 0
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val isBehindLive = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
                    generateSequence(error.cause) { it.cause }.any { it is BehindLiveWindowException }
                retryJob?.cancel()
                if (isBehindLive) {
                    if (behindLiveRetries >= 6) return
                    val attempt = behindLiveRetries++
                    val backoffMs = (500L shl attempt.coerceAtMost(4)).coerceAtMost(8_000L)
                    retryJob = scope.launch {
                        delay(backoffMs)
                        if (PipController.pipState.value?.player !== pipState.player) return@launch
                        pipState.player.seekToDefaultPosition()
                        pipState.player.prepare()
                        pipState.player.playWhenReady = true
                    }
                    return
                }
                if (retryCount >= 6) return
                val attempt = retryCount++
                val backoffMs = (1_500L shl attempt.coerceAtMost(3)).coerceAtMost(10_000L)
                retryJob = scope.launch {
                    delay(backoffMs)
                    if (PipController.pipState.value?.player !== pipState.player) return@launch
                    pipState.player.seekToDefaultPosition()
                    pipState.player.prepare()
                    pipState.player.playWhenReady = true
                }
            }
        }
        pipState.player.addListener(listener)
        onDispose {
            retryJob?.cancel()
            pipState.player.removeListener(listener)
        }
    }

    LaunchedEffect(pipState.player, playbackState, playWhenReady) {
        if (playbackState == Player.STATE_BUFFERING && playWhenReady && retryCount < 6) {
            delay(18_000L)
            if (PipController.pipState.value?.player !== pipState.player) return@LaunchedEffect
            if (pipState.player.playbackState == Player.STATE_BUFFERING && pipState.player.playWhenReady && retryCount < 6) {
                retryCount++
                pipState.player.seekToDefaultPosition()
                pipState.player.prepare()
                pipState.player.playWhenReady = true
            }
        }
    }
}
