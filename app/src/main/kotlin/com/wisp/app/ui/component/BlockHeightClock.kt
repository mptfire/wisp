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
import androidx.compose.material3.MaterialTheme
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
import com.wisp.app.ui.theme.isLight

/**
 * Splits an integer block height into single-character tiles sized to actual digit count
 * (no blank leading slot; expands cleanly from 6 to 7 digits at block 1,000,000).
 */
internal fun formatBlockTiles(height: Long): List<Char> {
    return height.coerceAtLeast(0L).toString().toList()
}

/**
 * Theme-aware mechanical e-ink Bitcoin block height clock matching Fire Wisp Web (`BlockClock.tsx`).
 * Pure display (no hover wheel).
 */
@Composable
fun BlockHeightClock(
    height: Long?,
    modifier: Modifier = Modifier
) {
    if (height == null) return
    val tiles = formatBlockTiles(height)
    val isLight = MaterialTheme.colorScheme.isLight
    val frameBg = if (isLight) Color(0xFFEFE6D8) else Color(0xFF0B0B0E)
    val frameBorder = if (isLight) Color(0xFFD2C3AD) else Color(0xFF232530)
    val tileBg = if (isLight) Color(0xFFFAF6F0) else Color(0xFF16171F)
    val tileBorder = if (isLight) Color(0xFFCBBBA3) else Color(0xFF2A2C38).copy(alpha = 0.85f)
    val digitColor = if (isLight) Color(0xFF2B231D) else Color(0xFFF4F1EA)
    val thousandsBreakIndex = (tiles.size - 3).coerceAtLeast(1)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .semantics { contentDescription = "Bitcoin block height $height" }
            .background(frameBg, RoundedCornerShape(5.dp))
            .border(1.dp, frameBorder, RoundedCornerShape(5.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp)
    ) {
        tiles.forEachIndexed { index, ch ->
            if (tiles.size > 3 && index == thousandsBreakIndex) {
                Spacer(Modifier.width(2.dp))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(width = 17.dp, height = 18.dp)
                    .background(tileBg, RoundedCornerShape(2.5.dp))
                    .border(1.dp, tileBorder, RoundedCornerShape(2.5.dp))
            ) {
                Text(
                    text = ch.toString(),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    color = digitColor,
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
