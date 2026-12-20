package com.wisp.app.ui.screen

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wisp.app.R
import com.wisp.app.relay.TorManager

data class NappletGame(
    val id: String,
    val title: String,
    val description: String,
    val iconUrl: String,
    val naddr: String
) {
    val playerUrl: String
        get() = "https://napplets.firewisp.de/play/?naddr=$naddr"
}

object FireWispNappletCatalog {
    val games: List<NappletGame> = listOf(
        NappletGame(
            id = "minefield",
            title = "Minefield",
            description = "Dark 9×9 minesweeper with 10 energy cores, safe first reveal, lightning markers, and personal best.",
            iconUrl = "https://napplets.firewisp.de/media/minefield.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqfxv6tjv4mkjums94kkjmn9ve5k2mry70qlaz"
        ),
        NappletGame(
            id = "relay-rush",
            title = "Relay Rush",
            description = "Neon Nostr arcade survival — collect zaps, dodge spam bots, and trigger relay shields.",
            iconUrl = "https://napplets.firewisp.de/media/relay-rush.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qy28wumn8ghj7un9d3shjtnyv9kh2uewd9hsz9nhwden5te0wfjkccte9ec8y6tdv9kzumn9wsqpxenfwfjhw6tnwqkhyetvv9uj6un4wd5qx6j63w"
        ),
        NappletGame(
            id = "mempool-drifter",
            title = "Mempool Drifter",
            description = "Neon vector Asteroids-style shooter — blast splitting spam blobs, dodge drones, and collect zaps.",
            iconUrl = "https://napplets.firewisp.de/media/mempool-drifter.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qy28wumn8ghj7un9d3shjtnyv9kh2uewd9hsz9nhwden5te0wfjkccte9ec8y6tdv9kzumn9wsqpsenfwfjhw6tnwqkk6etdwphk7mpdv3exjen5v4eq89ywjw"
        ),
        NappletGame(
            id = "zap-maze",
            title = "Zap Maze",
            description = "Clear the relay grid, collect Zap Shards, and evade four hunting spam programs.",
            iconUrl = "https://napplets.firewisp.de/media/zap-maze.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqgkv6tjv4mkjums94axzupdd4sh5egw2tpqx"
        ),
        NappletGame(
            id = "zap-runner",
            title = "Zap Runner",
            description = "Run the relay lanes at rising speed, collect Zap Shards and virtual sats, and dodge the noise.",
            iconUrl = "https://napplets.firewisp.de/media/zap-runner.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqfkv6tjv4mkjums94axzupdwf6kumn9wg2zudx0"
        ),
        NappletGame(
            id = "nostr-defense",
            title = "Nostr Defense",
            description = "Build relay towers beside the wire, funnel waves of spam packets, and keep the client synced.",
            iconUrl = "https://napplets.firewisp.de/media/nostr-defense.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqtxv6tjv4mkjums94hx7um5wgkkgetxv4h8xeg2xpd2z"
        ),
        NappletGame(
            id = "proof-of-puzzle",
            title = "Proof of Puzzle",
            description = "Rotate circuit tiles to connect the Firewisp source to every relay target on a daily seeded board.",
            iconUrl = "https://napplets.firewisp.de/media/proof-of-puzzle.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqxv6tjv4mkjums94c8ymm0vckk7e3dwp6h57nvv5t3asy4"
        ),
        NappletGame(
            id = "relay-architect",
            title = "Relay Architect",
            description = "Design relay topologies on a grid, link nodes, and keep the mesh alive through traffic stress.",
            iconUrl = "https://napplets.firewisp.de/media/relay-architect.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94ex2mrp0ykkzunrdp5hgetrwsxkdk38"
        ),
        NappletGame(
            id = "satoshi-miner",
            title = "Satoshi Miner",
            description = "Tap the miner, buy rigs and upgrades, and mine toward the 21,000,000 virtual sat cap.",
            iconUrl = "https://napplets.firewisp.de/media/satoshi-miner.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqtxv6tjv4mkjums94ekzar0wd5xjttdd9hx2uspvmksa"
        ),
        NappletGame(
            id = "lightning-racer",
            title = "Lightning Racer",
            description = "Steer the Lightning lanes, boost with charge, dodge spam barriers, and beat the pace car.",
            iconUrl = "https://napplets.firewisp.de/media/lightning-racer.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94kxjemgw3hxjmn894exzcm9wgkff028"
        ),
        NappletGame(
            id = "relay-defenders",
            title = "Relay Defenders",
            description = "Defend the Nostr network against waves of spam bots, scraper drones, and the Centralization Engine.",
            iconUrl = "https://napplets.firewisp.de/media/relay-defenders.png",
            naddr = "naddr1qvzqqqyf8ypzp3yjmr32ulvlulrhw20dv2hhur79mh36ap7w3fx9c2g3ltzlzm39qythwumn8ghj7un9d3shjtnxd9ex2amfwdczuer9qqvxv6tjv4mkjums94ex2mrp0ykkgetxv4hxgetjwvnya4qz"
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArcadeScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val torState by TorManager.state.collectAsState()
    val torActive = com.wisp.app.repo.TorPreferences.isEnabled() ||
        torState is TorManager.State.On ||
        torState is TorManager.State.Starting ||
        torState is TorManager.State.Error
    var pendingExternalGame by remember { mutableStateOf<NappletGame?>(null) }

    pendingExternalGame?.let { game ->
        AlertDialog(
            onDismissRequest = { pendingExternalGame = null },
            title = { Text(game.title) },
            text = { Text(stringResource(R.string.arcade_tor_notice)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingExternalGame = null
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(game.playerUrl))
                    runCatching { context.startActivity(intent) }
                }) {
                    Text(stringResource(R.string.arcade_play))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalGame = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.SportsEsports,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.arcade_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
            )
        }
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            item(key = "arcade-header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.arcade_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (torActive) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = stringResource(R.string.arcade_tor_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
            items(FireWispNappletCatalog.games, key = { it.id }) { game ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface)
                        ) {
                            AsyncImage(
                                model = game.iconUrl,
                                contentDescription = game.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = game.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = game.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (torActive) {
                                    pendingExternalGame = game
                                } else {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(game.playerUrl))
                                    runCatching { context.startActivity(intent) }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.arcade_play))
                        }
                    }
                }
            }
        }
    }
}
