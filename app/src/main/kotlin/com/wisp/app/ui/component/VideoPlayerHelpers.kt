package com.wisp.app.ui.component

import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.abs

object VideoPlaybackSpeed {
    val STEPS: List<Float> = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)

    fun nextSpeed(current: Float): Float {
        val idx = STEPS.indexOfFirst { abs(it - current) < 0.01f }
        return if (idx < 0) STEPS[0] else STEPS[(idx + 1) % STEPS.size]
    }

    fun formatLabel(speed: Float): String = when {
        abs(speed - 1f) < 0.01f -> "1x"
        abs(speed - 1.25f) < 0.01f -> "1.25x"
        abs(speed - 1.5f) < 0.01f -> "1.5x"
        abs(speed - 2f) < 0.01f -> "2x"
        abs(speed - 0.75f) < 0.01f -> "0.75x"
        else -> "${speed}x"
    }
}

/**
 * Optional 200% loudness boost backed by Android's built-in [LoudnessEnhancer].
 * All audio-effect calls fail silently on devices or audio sessions that disallow effects.
 */
class VideoAudioBoost {
    private var enhancer: LoudnessEnhancer? = null
    private var attachedSessionId: Int = 0

    fun apply(audioSessionId: Int, enabled: Boolean) {
        if (audioSessionId <= 0 || audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        if (attachedSessionId != audioSessionId) {
            release()
            if (!enabled) return
            enhancer = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()
            attachedSessionId = audioSessionId
        }
        val current = enhancer ?: return
        runCatching {
            if (enabled) {
                current.setTargetGain(1000)
                current.enabled = true
            } else {
                current.enabled = false
            }
        }
    }

    fun release() {
        val current = enhancer ?: return
        enhancer = null
        attachedSessionId = 0
        runCatching {
            current.enabled = false
            current.release()
        }
    }
}

data class VideoQualityOption(
    val label: String,
    val maxHeight: Int?
)

@OptIn(UnstableApi::class)
fun extractQualityOptions(tracks: Tracks): List<VideoQualityOption> {
    val heights = linkedSetOf<Int>()
    for (group in tracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO || !group.isSupported) continue
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val h = group.getTrackFormat(i).height
            if (h > 0) heights.add(h)
        }
    }
    if (heights.size <= 1) return emptyList()
    val sorted = heights.sortedDescending().map { VideoQualityOption("${it}p", it) }
    return listOf(VideoQualityOption("Auto", null)) + sorted
}

@OptIn(UnstableApi::class)
fun applyQualityAndAudioOnly(
    player: ExoPlayer,
    maxHeight: Int?,
    audioOnly: Boolean,
    dataSaver: Boolean
) {
    val builder = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
    when {
        maxHeight != null -> builder.setMaxVideoSize(Int.MAX_VALUE, maxHeight).setMaxVideoBitrate(Int.MAX_VALUE)
        dataSaver -> builder.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_500_000)
        else -> builder.clearVideoSizeConstraints().setMaxVideoBitrate(Int.MAX_VALUE)
    }
    player.trackSelectionParameters = builder.build()
}
