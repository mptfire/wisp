package com.wisp.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.HlsLivenessProbe
import com.wisp.app.repo.LiveProbeResult
import com.wisp.app.repo.LiveStream
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.ui.component.rememberProfile
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveStreamsScreen(
    streams: List<LiveStream>,
    eventRepo: EventRepository,
    mobileDataSaving: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onStreamClick: (hostPubkey: String, dTag: String, relayHint: String?) -> Unit
) {
    val probe = remember { HlsLivenessProbe() }
    val scope = rememberCoroutineScope()
    var verifying by remember { mutableStateOf(false) }
    var probeResults by remember { mutableStateOf<Map<String, LiveProbeResult>>(emptyMap()) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Live Streams")
                        if (streams.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFE53935).copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = "${streams.size} live",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFEF5350),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (verifying || streams.isEmpty()) return@TextButton
                            verifying = true
                            scope.launch {
                                try {
                                    probe.clearCache()
                                    probeResults = probe.probeAll(streams)
                                } finally {
                                    verifying = false
                                }
                            }
                        },
                        enabled = !verifying && streams.isNotEmpty()
                    ) {
                        if (verifying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text("Verify Live")
                        }
                    }
                    IconButton(onClick = {
                        probeResults = emptyMap()
                        onRefresh()
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh live streams")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        if (streams.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(32.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.LiveTv,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "No live streams found right now",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Streams announced on your relays and Zap.stream appear here automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onRefresh) {
                        Text("Refresh")
                    }
                }
            }
        } else {
            val orderedStreams = remember(streams, probeResults) {
                if (probeResults.isEmpty()) streams
                else streams.sortedBy { stream ->
                    when (probeResults[stream.aTagValue]) {
                        LiveProbeResult.LIVE, LiveProbeResult.UNKNOWN, null -> 0
                        LiveProbeResult.ENDED, LiveProbeResult.OFFLINE -> 1
                    }
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (probeResults.isNotEmpty()) {
                    item(key = "probe-summary") {
                        val liveCount = probeResults.values.count { it == LiveProbeResult.LIVE }
                        val deadCount = probeResults.values.count {
                            it == LiveProbeResult.ENDED || it == LiveProbeResult.OFFLINE
                        }
                        val summaryText = if (deadCount == 0) {
                            "All $liveCount streams verified live"
                        } else {
                            "$liveCount verified live · $deadCount ended/offline"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                items(orderedStreams, key = { it.aTagValue }) { stream ->
                    LiveStreamCard(
                        stream = stream,
                        eventRepo = eventRepo,
                        mobileDataSaving = mobileDataSaving,
                        probeResult = probeResults[stream.aTagValue],
                        onClick = {
                            onStreamClick(
                                stream.activity.hostPubkey,
                                stream.activity.dTag,
                                stream.activity.relayHints.firstOrNull()
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveStreamCard(
    stream: LiveStream,
    eventRepo: EventRepository,
    mobileDataSaving: Boolean,
    probeResult: LiveProbeResult? = null,
    onClick: () -> Unit
) {
    val displayPubkey = stream.activity.streamerPubkey ?: stream.activity.hostPubkey
    val hostProfile = rememberProfile(eventRepo, displayPubkey)
    val title = stream.activity.title?.takeIf { it.isNotBlank() }
        ?: hostProfile?.displayString?.let { "$it's live stream" }
        ?: "Live Stream"
    val chatterCount = stream.chatters.size
    val isInactiveProbe = probeResult == LiveProbeResult.ENDED || probeResult == LiveProbeResult.OFFLINE

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isInactiveProbe) 0.65f else 1f)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val coverUrl = stream.activity.image?.takeIf { it.isNotBlank() }
            if (coverUrl != null && !mobileDataSaving) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                        .background(Color.Black)
                ) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        LiveBadge()
                        ProbeStatusBadge(probeResult)
                        if (chatterCount > 0) {
                            ChatterCountPill(chatterCount)
                        }
                    }
                }
            }

            Column(modifier = Modifier.padding(14.dp)) {
                if (coverUrl == null || mobileDataSaving) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        LiveBadge()
                        ProbeStatusBadge(probeResult)
                        if (chatterCount > 0) {
                            ChatterCountPill(chatterCount)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfilePicture(url = hostProfile?.picture, size = 36, onClick = null)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = hostProfile?.displayString ?: displayPubkey.take(12),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val summary = stream.activity.summary?.takeIf { it.isNotBlank() }
                if (summary != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveBadge() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(0xFFE53935)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "LIVE",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                ),
                color = Color.White
            )
        }
    }
}

@Composable
private fun ProbeStatusBadge(result: LiveProbeResult?) {
    if (result == null) return
    val (label, bgColor) = when (result) {
        LiveProbeResult.LIVE -> "Verified" to Color(0xFF2E7D32)
        LiveProbeResult.ENDED -> "Ended" to Color(0xFFB45309)
        LiveProbeResult.OFFLINE -> "Offline" to Color(0xFF4B5563)
        LiveProbeResult.UNKNOWN -> "Unreachable" to Color(0xFF374151)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ChatterCountPill(count: Int) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(0xAA000000)
    ) {
        Text(
            text = "$count chatting",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}
