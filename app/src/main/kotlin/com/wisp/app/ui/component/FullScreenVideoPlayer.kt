package com.wisp.app.ui.component

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.wisp.app.R
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.util.MediaDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

data class FullScreenVideoRequest(
    val url: String,
    val startPositionMs: Long = 0L,
    val existingPlayer: ExoPlayer? = null,
    val isLiveStream: Boolean = false,
    val inlineAlive: AtomicBoolean? = null,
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
        onReturnPosition: ((Long) -> Unit)? = null
    ) {
        request.value = FullScreenVideoRequest(
            url = url,
            startPositionMs = positionMs,
            existingPlayer = existingPlayer,
            isLiveStream = isLiveStream,
            inlineAlive = inlineAlive,
            onReturnPosition = onReturnPosition
        )
    }

    fun dismiss() {
        request.value = null
    }
}

@OptIn(UnstableApi::class)
@Composable
fun FullScreenVideoPlayer(
    videoUrl: String,
    startPositionMs: Long = 0L,
    onDismiss: () -> Unit,
    existingPlayer: ExoPlayer? = null,
    isLiveStream: Boolean = false,
    inlineAlive: AtomicBoolean? = null,
    onReturnPosition: ((Long) -> Unit)? = null,
    onMinimizeToPip: ((ExoPlayer, Long) -> Unit)? = null
) {
    val context = LocalContext.current

    DisposableEffect(videoUrl, existingPlayer) {
        val activity = context.findActivity() ?: return@DisposableEffect onDispose {}

        val prefs = InterfacePreferences(context)
        val loopEnabled = prefs.isVideoLoop()
        val dataSaver = prefs.isMobileDataSaving()
        val ownsPlayer = existingPlayer == null
        val exoPlayer = (existingPlayer ?: HttpClientFactory.createExoPlayer(
            context = context,
            isLiveStream = isLiveStream,
            dataSaver = dataSaver
        ).apply {
            setMediaItem(MediaItem.fromUri(Uri.parse(videoUrl)))
            prepare()
            seekTo(startPositionMs)
            playWhenReady = true
        }).apply {
            repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }

        val audioBoost = VideoAudioBoost()
        var boostEnabled = false
        var currentSpeed = exoPlayer.playbackParameters.speed
        var audioOnly = exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)

        var minimizedToPip = false

        fun minimizeToPip() {
            if (onMinimizeToPip != null && !minimizedToPip) {
                minimizedToPip = true
                onMinimizeToPip(exoPlayer, exoPlayer.currentPosition)
            }
        }

        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setCancelable(true)
        dialog.setOnDismissListener {
            if (onMinimizeToPip != null && !minimizedToPip) {
                minimizeToPip()
            } else if (!minimizedToPip) {
                onReturnPosition?.invoke(exoPlayer.currentPosition)
            }
            onDismiss()
        }

        val root = FrameLayout(activity)

        val playerView = PlayerView(activity).apply {
            player = exoPlayer
            useController = true
            layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        root.addView(playerView)

        val density = activity.resources.displayMetrics.density
        val buttonSize = (40 * density).toInt()
        val padding = (16 * density).toInt()
        val spacing = (8 * density).toInt()

        val buttonBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(padding, padding, padding, padding) }
        }

        fun makeButton(iconRes: Int, desc: String, onClick: () -> Unit): ImageButton {
            return ImageButton(activity).apply {
                setImageResource(iconRes)
                contentDescription = desc
                setBackgroundColor(0x80000000.toInt())
                setColorFilter(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
                    marginEnd = spacing
                }
                setOnClickListener { onClick() }
            }
        }

        fun makeTextPillButton(initialLabel: String, onClick: (TextView) -> Unit): TextView {
            val tv = TextView(activity)
            val bg = GradientDrawable().apply {
                setColor(0x99000000.toInt())
                cornerRadius = 8f * density
            }
            tv.text = initialLabel
            tv.setTextColor(Color.WHITE)
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            tv.typeface = Typeface.MONOSPACE
            tv.gravity = Gravity.CENTER
            tv.background = bg
            tv.setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            tv.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, buttonSize).apply {
                marginEnd = spacing
            }
            tv.setOnClickListener { onClick(tv) }
            return tv
        }

        buttonBar.addView(makeTextPillButton("100%") { pill ->
            boostEnabled = !boostEnabled
            audioBoost.apply(exoPlayer.audioSessionId, boostEnabled)
            pill.text = if (boostEnabled) "200%" else "100%"
            pill.setTextColor(if (boostEnabled) 0xFFFF922B.toInt() else Color.WHITE)
        })

        if (!isLiveStream) {
            buttonBar.addView(makeTextPillButton(VideoPlaybackSpeed.formatLabel(currentSpeed)) { pill ->
                currentSpeed = VideoPlaybackSpeed.nextSpeed(currentSpeed)
                exoPlayer.setPlaybackSpeed(currentSpeed)
                pill.text = VideoPlaybackSpeed.formatLabel(currentSpeed)
            })
        } else {
            buttonBar.addView(makeTextPillButton(if (audioOnly) "Audio ✓" else "Audio") { pill ->
                audioOnly = !audioOnly
                applyQualityAndAudioOnly(
                    player = exoPlayer,
                    maxHeight = null,
                    audioOnly = audioOnly,
                    dataSaver = dataSaver
                )
                pill.text = if (audioOnly) "Audio ✓" else "Audio"
                pill.setTextColor(if (audioOnly) 0xFF4ADE80.toInt() else Color.WHITE)
            })
            buttonBar.addView(makeTextPillButton("LIVE") {
                exoPlayer.seekToDefaultPosition()
                exoPlayer.play()
            })
        }

        if (onMinimizeToPip != null) {
            buttonBar.addView(makeButton(R.drawable.ic_pip, "Mini player") {
                minimizeToPip()
                dialog.dismiss()
            })
        }

        buttonBar.addView(makeButton(R.drawable.ic_download, "Download") {
            CoroutineScope(Dispatchers.Main).launch {
                MediaDownloader.downloadMedia(activity, videoUrl)
            }
        })

        buttonBar.addView(makeButton(android.R.drawable.ic_menu_share, "Copy URL") {
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("URL", videoUrl))
            Toast.makeText(activity, "URL copied", Toast.LENGTH_SHORT).show()
        })

        buttonBar.addView(makeButton(android.R.drawable.ic_menu_close_clear_cancel, "Close") {
            if (onMinimizeToPip != null) {
                minimizeToPip()
            } else {
                onReturnPosition?.invoke(exoPlayer.currentPosition)
            }
            dialog.dismiss()
        })

        root.addView(buttonBar)
        dialog.setContentView(root)

        dialog.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        VideoMediaSession.attach(activity, exoPlayer)

        dialog.show()

        onDispose {
            audioBoost.release()
            val shouldRelease = !minimizedToPip && (ownsPlayer || (inlineAlive != null && !inlineAlive.get()))
            if (shouldRelease) {
                VideoMediaSession.release()
                exoPlayer.release()
            }
            if (dialog.isShowing) dialog.dismiss()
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
