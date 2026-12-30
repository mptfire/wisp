package com.wisp.app.ui.component

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.util.MediaDownloader
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class FullScreenVideoRequest(
    val url: String,
    val startPositionMs: Long = 0L,
    val existingPlayer: ExoPlayer? = null,
    val isLiveStream: Boolean = false,
    val inlineAlive: AtomicBoolean? = null,
    val liveHostPubkey: String? = null,
    val liveDTag: String? = null,
    val streamTitle: String? = null,
    val onReturnPosition: ((Long) -> Unit)? = null
)

object FullScreenVideoState {
    val request = MutableStateFlow<FullScreenVideoRequest?>(null)

    fun enter(
        url: String,
        positionMs: Long = 0L,
        existingPlayer: ExoPlayer? = null,
        isLiveStream: Boolean = false,
        inlineAlive: AtomicBoolean? = null,
        liveHostPubkey: String? = null,
        liveDTag: String? = null,
        streamTitle: String? = null,
        onReturnPosition: ((Long) -> Unit)? = null
    ) {
        request.value = FullScreenVideoRequest(
            url = url,
            startPositionMs = positionMs,
            existingPlayer = existingPlayer,
            isLiveStream = isLiveStream,
            inlineAlive = inlineAlive,
            liveHostPubkey = liveHostPubkey,
            liveDTag = liveDTag,
            streamTitle = streamTitle,
            onReturnPosition = onReturnPosition
        )
    }

    fun dismiss() {
        request.value = null
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullScreenVideoPlayer(
    videoUrl: String,
    startPositionMs: Long = 0L,
    onDismiss: () -> Unit,
    existingPlayer: ExoPlayer? = null,
    isLiveStream: Boolean = false,
    inlineAlive: AtomicBoolean? = null,
    liveHostPubkey: String? = null,
    liveDTag: String? = null,
    streamTitle: String? = null,
    onReturnPosition: ((Long) -> Unit)? = null,
    onMinimizeToPip: ((ExoPlayer, Long) -> Unit)? = null,
    onEnterPip: ((ExoPlayer, Float) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { InterfacePreferences(context) }
    // Effective (metered-aware) data saver — the raw pref now means "auto" and defaults true,
    // so reading it directly capped full-screen playback to 480p even on Wi-Fi (R3-4).
    val dataSaver by InterfacePreferences.effectiveMobileDataSavingFlow(context).collectAsState()
    val ownsPlayer = existingPlayer == null

    val exoPlayer = remember(videoUrl, existingPlayer) {
        val loopEnabled = prefs.isVideoLoop()
        val initialMuted = PipController.globalMuted.value
        (existingPlayer ?: HttpClientFactory.createExoPlayer(
            context = context,
            isLiveStream = isLiveStream,
            dataSaver = dataSaver,
            allowDiskCache = false,
            url = videoUrl,
            initialMuted = initialMuted
        ).apply {
            setMediaItem(HttpClientFactory.buildVideoMediaItem(videoUrl, isLiveStream = isLiveStream))
            prepare()
            if (startPositionMs > 0L && !isLiveStream) {
                seekTo(startPositionMs)
            }
            volume = VideoVolumeHelper.effectivePlayerVolume(initialMuted, PipController.globalVolume.value)
            playWhenReady = true
        }).apply {
            repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
    }

    val isMuted by PipController.globalMuted.collectAsState()
    val volume by PipController.globalVolume.collectAsState()
    val audioBoost = remember(exoPlayer) { VideoAudioBoost() }
    var boostEnabled by remember(exoPlayer) { mutableStateOf(false) }
    var playbackSpeed by remember(exoPlayer) { mutableFloatStateOf(exoPlayer.playbackParameters.speed) }
    var isPlaying by remember(exoPlayer) { mutableStateOf(exoPlayer.isPlaying) }
    var userPaused by remember(exoPlayer) { mutableStateOf(false) }
    var dialogPlayerView by remember(exoPlayer) { mutableStateOf<PlayerView?>(null) }
    var isBuffering by remember(exoPlayer) {
        mutableStateOf(exoPlayer.playbackState == Player.STATE_BUFFERING)
    }
    var videoAspectRatio by remember(exoPlayer) {
        val size = exoPlayer.videoSize
        val initialRatio = if (size.width > 0 && size.height > 0) {
            size.width.toFloat() / size.height.toFloat()
        } else {
            16f / 9f
        }
        mutableFloatStateOf(initialRatio)
    }
    var audioOnly by remember(exoPlayer) {
        mutableStateOf(exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO))
    }
    var selectedQualityHeight by remember(exoPlayer) { mutableStateOf<Int?>(null) }
    var qualityOptions by remember(exoPlayer) {
        mutableStateOf(if (isLiveStream) extractQualityOptions(exoPlayer.currentTracks) else emptyList())
    }
    var isBehindLive by remember(exoPlayer) { mutableStateOf(false) }
    var retryCount by remember(exoPlayer) { mutableIntStateOf(0) }
    var streamError by remember(exoPlayer) { mutableStateOf<String?>(null) }

    val minimizedToPip = remember(exoPlayer) { AtomicBoolean(false) }
    val dismissed = remember(exoPlayer) { AtomicBoolean(false) }
    val dialogAlive = remember(exoPlayer) { AtomicBoolean(true) }

    LaunchedEffect(exoPlayer, isMuted, volume) {
        exoPlayer.volume = VideoVolumeHelper.effectivePlayerVolume(isMuted, volume)
        exoPlayer.setAudioAttributes(HttpClientFactory.mediaAudioAttributes(), !isMuted)
    }

    LaunchedEffect(exoPlayer, boostEnabled) {
        if (boostEnabled && !audioBoost.apply(exoPlayer.audioSessionId, true)) {
            boostEnabled = false
            Toast.makeText(context, "Audio boost unavailable on this device", Toast.LENGTH_SHORT).show()
        } else if (!boostEnabled) {
            audioBoost.apply(exoPlayer.audioSessionId, false)
        }
    }

    LaunchedEffect(exoPlayer, isLiveStream, isPlaying) {
        if (!isLiveStream) return@LaunchedEffect
        while (true) {
            isBehindLive = exoPlayer.isCurrentMediaItemLive && exoPlayer.currentLiveOffset > 8_000L
            delay(2_000L)
        }
    }

    // Live-stall watchdog: recover silently if live playback stays frozen >= 18s (bounded to 2 recoveries).
    LaunchedEffect(exoPlayer, isLiveStream, isPlaying, userPaused) {
        if (!isLiveStream || !isPlaying || userPaused) return@LaunchedEffect
        var lastPosMs = exoPlayer.currentPosition
        var stalledForMs = 0L
        var stallRecoveries = 0
        while (stallRecoveries < 2) {
            delay(6_000L)
            if (userPaused) break
            val curPosMs = exoPlayer.currentPosition
            if (curPosMs != lastPosMs) {
                lastPosMs = curPosMs
                stalledForMs = 0L
            } else if (exoPlayer.playbackState == Player.STATE_BUFFERING || exoPlayer.playbackState == Player.STATE_READY) {
                stalledForMs += 6_000L
                if (stalledForMs >= 18_000L) {
                    stallRecoveries++
                    stalledForMs = 0L
                    exoPlayer.seekToDefaultPosition()
                    exoPlayer.prepare()
                    exoPlayer.play()
                }
            }
        }
    }

    DisposableEffect(exoPlayer) {
        dialogAlive.set(true)
        var retryJob: kotlinx.coroutines.Job? = null
        val activity = context.findActivity()
        if (activity != null) {
            VideoMediaSession.attach(activity, exoPlayer)
        }
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspectRatio = videoSize.width.toFloat() / videoSize.height.toFloat()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && exoPlayer.playbackState == Player.STATE_READY) {
                    userPaused = true
                }
                if (playing) {
                    userPaused = false
                    streamError = null
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    retryCount = 0
                    streamError = null
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (isLiveStream) {
                    qualityOptions = extractQualityOptions(tracks)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (boostEnabled && !audioBoost.apply(audioSessionId, true)) {
                    boostEnabled = false
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isLiveStream && retryCount < 3) {
                    val attempt = retryCount + 1
                    retryCount = attempt
                    val backoffMs = when (attempt) {
                        1 -> 1_500L
                        2 -> 3_000L
                        else -> 5_000L
                    }
                    retryJob?.cancel()
                    retryJob = scope.launch {
                        delay(backoffMs)
                        if (shouldRetryLivePlayback(dialogAlive.get(), userPaused, true, true)) {
                            exoPlayer.prepare()
                            exoPlayer.play()
                        }
                    }
                } else if (isLiveStream) {
                    isBuffering = false
                    streamError = error.localizedMessage ?: "Stream connection lost"
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            dialogAlive.set(false)
            retryJob?.cancel()
            exoPlayer.removeListener(listener)
            audioBoost.release()
            dialogPlayerView?.player = null
            if (!minimizedToPip.get()) {
                VideoMediaSession.releaseIfPlayer(exoPlayer)
            }
            val shouldRelease = !minimizedToPip.get() &&
                (ownsPlayer || (inlineAlive != null && !inlineAlive.get()))
            if (shouldRelease) {
                PipController.activeVideoUrl.compareAndSet(videoUrl, null)
                exoPlayer.release()
            }
        }
    }

    fun dismissDialog(preferMinimize: Boolean) {
        if (!dismissed.compareAndSet(false, true)) return
        if (preferMinimize && onMinimizeToPip != null) {
            if (minimizedToPip.compareAndSet(false, true)) {
                onMinimizeToPip(exoPlayer, exoPlayer.currentPosition)
            }
        } else if (!minimizedToPip.get()) {
            onReturnPosition?.invoke(exoPlayer.currentPosition)
        }
        onDismiss()
    }

    val pipAction: (() -> Unit)? = when {
        onMinimizeToPip != null -> {
            { dismissDialog(preferMinimize = true) }
        }
        onEnterPip != null -> {
            {
                if (dismissed.compareAndSet(false, true)) {
                    minimizedToPip.set(true)
                    onEnterPip(exoPlayer, videoAspectRatio)
                    onDismiss()
                }
            }
        }
        else -> null
    }

    Dialog(
        onDismissRequest = { dismissDialog(preferMinimize = onMinimizeToPip != null) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
                ?: (dialogView as? DialogWindowProvider)?.window
            window?.let { w ->
                WindowCompat.setDecorFitsSystemWindows(w, false)
                w.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    w.attributes = w.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                val controller = WindowCompat.getInsetsController(w, w.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                w.setBackgroundDrawableResource(android.R.color.transparent)
                w.setDimAmount(0f)
            }
            onDispose {}
        }

        val density = LocalDensity.current
        val dismissThresholdPx = with(density) { 120.dp.toPx() }
        var dragOffsetY by remember { mutableFloatStateOf(0f) }
        var containerWidthPx by remember { mutableFloatStateOf(0f) }
        var containerHeightPx by remember { mutableFloatStateOf(0f) }
        var draggingVolume by remember { mutableStateOf(false) }
        var volumeHudPercent by remember { mutableStateOf<Int?>(null) }
        val backdropAlpha = (1f - (dragOffsetY / (dismissThresholdPx * 2.5f))).coerceIn(0.35f, 1f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = backdropAlpha))
                .onSizeChanged {
                    containerWidthPx = it.width.toFloat()
                    containerHeightPx = it.height.toFloat()
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            draggingVolume = containerWidthPx > 0f && startOffset.x >= containerWidthPx * 0.65f
                            if (draggingVolume) {
                                val effective = if (PipController.globalMuted.value) 0f else PipController.globalVolume.value
                                volumeHudPercent = (effective * 100).toInt().coerceIn(0, 100)
                            }
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            if (draggingVolume) {
                                val rangePx = (containerHeightPx * 0.6f).coerceAtLeast(200f)
                                val base = if (PipController.globalMuted.value) 0f else PipController.globalVolume.value
                                val next = (base - (dragAmount / rangePx)).coerceIn(0f, 1f)
                                PipController.setGlobalVolume(context, next)
                                volumeHudPercent = (next * 100).toInt().coerceIn(0, 100)
                            } else {
                                dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                            }
                        },
                        onDragEnd = {
                            if (draggingVolume) {
                                draggingVolume = false
                                volumeHudPercent = null
                            } else if (dragOffsetY >= dismissThresholdPx) {
                                dismissDialog(preferMinimize = onMinimizeToPip != null)
                            } else {
                                dragOffsetY = 0f
                            }
                        },
                        onDragCancel = {
                            draggingVolume = false
                            volumeHudPercent = null
                            dragOffsetY = 0f
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset { IntOffset(0, dragOffsetY.roundToInt()) }
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            useController = false
                            player = exoPlayer
                        }.also { dialogPlayerView = it }
                    },
                    update = { pv ->
                        dialogPlayerView = pv
                        if (pv.player !== exoPlayer) {
                            pv.player = exoPlayer
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                FireWispVideoOverlay(
                    player = exoPlayer,
                    isLiveStream = isLiveStream,
                    isFullScreen = true,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    isMuted = isMuted,
                    volume = volume,
                    playbackSpeed = playbackSpeed,
                    boostEnabled = boostEnabled,
                    audioOnly = audioOnly,
                    isBehindLive = isBehindLive,
                    qualityOptions = qualityOptions,
                    selectedQualityHeight = selectedQualityHeight,
                    streamError = streamError,
                    externalVolumeOverlayPercent = volumeHudPercent,
                    onRetryStream = {
                        userPaused = false
                        retryCount = 0
                        streamError = null
                        exoPlayer.prepare()
                        exoPlayer.play()
                    },
                    onTogglePlayPause = {
                        if (exoPlayer.isPlaying) {
                            userPaused = true
                            exoPlayer.pause()
                        } else {
                            userPaused = false
                            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                exoPlayer.seekTo(0)
                            }
                            exoPlayer.play()
                        }
                    },
                    onToggleMute = { PipController.setGlobalMuted(context, !isMuted) },
                    onVolumeChange = { PipController.setGlobalVolume(context, it) },
                    onCycleSpeed = {
                        val next = VideoPlaybackSpeed.nextSpeed(playbackSpeed)
                        playbackSpeed = next
                        exoPlayer.setPlaybackSpeed(next)
                    },
                    onToggleBoost = { boostEnabled = !boostEnabled },
                    onSelectQuality = { height ->
                        selectedQualityHeight = height
                        applyQualityAndAudioOnly(
                            player = exoPlayer,
                            maxHeight = height,
                            audioOnly = audioOnly,
                            dataSaver = dataSaver
                        )
                    },
                    onToggleAudioOnly = {
                        val next = !audioOnly
                        audioOnly = next
                        applyQualityAndAudioOnly(
                            player = exoPlayer,
                            maxHeight = selectedQualityHeight,
                            audioOnly = next,
                            dataSaver = dataSaver
                        )
                    },
                    onGoLive = {
                        exoPlayer.seekToDefaultPosition()
                        exoPlayer.play()
                    },
                    onDownload = {
                        scope.launch { MediaDownloader.downloadMedia(context, videoUrl) }
                    },
                    onCopyUrl = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("URL", videoUrl))
                        Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                    },
                    onEnterPip = pipAction,
                    onToggleFullScreen = { dismissDialog(preferMinimize = onMinimizeToPip != null) },
                    onCloseFullScreen = { dismissDialog(preferMinimize = onMinimizeToPip != null) },
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(
                            WindowInsets.navigationBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                        )
                        .padding(bottom = 8.dp)
                )
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
