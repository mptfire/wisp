package com.wisp.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisp.app.repo.BlockClockRepository

/**
 * Splits an integer block height into 7 single-character tiles (left-padded with spaces),
 * so indices 4..6 are always the thousands-grouped lower 3 digits.
 */
internal fun formatBlockTiles(height: Long): List<Char> {
    val s = height.coerceAtLeast(0L).toString().padStart(7, ' ')
    val tail = if (s.length > 7) s.takeLast(7) else s
    return tail.toList()
}

/**
 * Matte dark e-ink 7-tile Bitcoin block height clock matching Fire Wisp Web (`BlockClock.tsx`).
 * Pure display (no hover wheel).
 */
@Composable
fun BlockHeightClock(
    height: Long?,
    modifier: Modifier = Modifier
) {
    if (height == null) return
    val tiles = formatBlockTiles(height)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .semantics { contentDescription = "Bitcoin block height $height" }
            .background(Color(0xFF0B0B0E), RoundedCornerShape(5.dp))
            .border(1.dp, Color(0xFF232530), RoundedCornerShape(5.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp)
    ) {
        tiles.forEachIndexed { index, ch ->
            if (index == 4) {
                Spacer(Modifier.width(1.5.dp))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(width = 17.dp, height = 18.dp)
                    .background(Color(0xFF16171F), RoundedCornerShape(2.5.dp))
                    .border(1.dp, Color(0xFF2A2C38).copy(alpha = 0.85f), RoundedCornerShape(2.5.dp))
            ) {
                Text(
                    text = ch.toString(),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    color = Color(0xFFF4F1EA),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Triggers a non-blocking stale check on entry and displays [BlockHeightClock] once a height is known.
 */
@Composable
fun LiveBlockHeightClock(
    modifier: Modifier = Modifier
) {
    val height by BlockClockRepository.blockHeightFlow.collectAsState()
    LaunchedEffect(Unit) {
        BlockClockRepository.refreshIfStale()
    }
    BlockHeightClock(height = height, modifier = modifier)
}
