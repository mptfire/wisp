package com.wisp.app.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wisp.app.R
import com.wisp.app.repo.DiscoveryState
import com.wisp.app.repo.ExtendedNetworkCache
import com.wisp.app.repo.SafetyPreferences
import com.wisp.app.ui.theme.wispSwitchColors
import kotlinx.coroutines.flow.StateFlow

@Composable
fun SafetyFiltersTab(
    safetyPrefs: SafetyPreferences,
    cachedNetwork: StateFlow<ExtendedNetworkCache?>,
    discoveryState: StateFlow<DiscoveryState>,
    isNetworkReady: () -> Boolean,
    onRefreshWot: () -> Unit,
    onWotToggled: () -> Unit = {},
    onSyncNip85Providers: (suspend () -> Pair<String, String?>?)? = null,
    onClearNip85Cache: () -> Unit = {}
) {
    val spamEnabled by safetyPrefs.spamFilterEnabled.collectAsState()
    val wotEnabled by safetyPrefs.wotFilterEnabled.collectAsState()
    val wotNotificationsEnabled by safetyPrefs.wotFilterNotificationsEnabled.collectAsState()
    val wotMinVouches by safetyPrefs.wotMinVouches.collectAsState()
    val nip85Enabled by safetyPrefs.nip85Enabled.collectAsState()
    val nip85RelayUrl by safetyPrefs.nip85RelayUrl.collectAsState()
    val nip85ProviderPubkey by safetyPrefs.nip85ProviderPubkey.collectAsState()
    var nip85DraftRelay by remember(nip85RelayUrl) { mutableStateOf(nip85RelayUrl) }
    var nip85StatusMsg by remember { mutableStateOf<String?>(null) }
    var nip85Syncing by remember { mutableStateOf(false) }
    val nip85Scope = rememberCoroutineScope()
    val network by cachedNetwork.collectAsState()
    val discState by discoveryState.collectAsState()
    val isRefreshingWot = discState is DiscoveryState.FetchingFollowLists ||
        discState is DiscoveryState.BuildingGraph ||
        discState is DiscoveryState.ComputingNetwork ||
        discState is DiscoveryState.Filtering ||
        discState is DiscoveryState.FetchingRelayLists

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(16.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.safety_spam_filter_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Switch(
                checked = spamEnabled,
                onCheckedChange = { safetyPrefs.setSpamFilterEnabled(it) },
                colors = wispSwitchColors()
            )
        }
        Text(
            text = stringResource(R.string.safety_spam_filter_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(16.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.safety_wot_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Switch(
                checked = wotEnabled,
                onCheckedChange = {
                    safetyPrefs.setWotFilterEnabled(it)
                    onWotToggled()
                },
                colors = wispSwitchColors()
            )
        }
        Text(
            text = stringResource(R.string.safety_wot_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(Modifier.height(12.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.safety_wot_notifications_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Switch(
                checked = wotNotificationsEnabled,
                onCheckedChange = {
                    safetyPrefs.setWotFilterNotificationsEnabled(it)
                    onWotToggled()
                },
                colors = wispSwitchColors()
            )
        }
        Text(
            text = stringResource(R.string.safety_wot_notifications_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.safety_wot_min_vouches_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.safety_wot_min_vouches_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            for (threshold in SafetyPreferences.ALLOWED_MIN_VOUCHES) {
                FilterChip(
                    selected = wotMinVouches == threshold,
                    onClick = { safetyPrefs.setWotMinVouches(threshold) },
                    label = { Text("$threshold") }
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        val cache = network
        val ready = isNetworkReady()
        if (cache != null && ready) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.safety_wot_ready, cache.stats.qualifiedCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val ageHours = (System.currentTimeMillis() / 1000 - cache.computedAtEpoch) / 3600
                    val ageText = if (ageHours < 1) "less than an hour"
                    else if (ageHours < 24) "$ageHours hours"
                    else "${ageHours / 24} days"
                    Text(
                        text = stringResource(R.string.safety_wot_last_computed, ageText),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (cache != null && !ready) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = stringResource(R.string.safety_wot_stale),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (wotEnabled || wotNotificationsEnabled) {
                Text(
                    text = stringResource(R.string.safety_wot_stale_active),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = stringResource(R.string.safety_wot_not_computed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (wotEnabled || wotNotificationsEnabled) {
                Text(
                    text = stringResource(R.string.safety_wot_inactive),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onRefreshWot,
            enabled = !isRefreshingWot
        ) {
            if (isRefreshingWot) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                val progressText = when (val s = discState) {
                    is DiscoveryState.FetchingFollowLists -> "Fetching follow lists (${s.fetched}/${s.total})..."
                    is DiscoveryState.BuildingGraph -> "Building graph (${s.processed}/${s.total})..."
                    is DiscoveryState.ComputingNetwork -> "Computing WoT (${s.uniqueUsers})..."
                    is DiscoveryState.Filtering -> "Filtering (${s.qualified})..."
                    is DiscoveryState.FetchingRelayLists -> "Fetching relays (${s.fetched}/${s.total})..."
                    else -> "Refreshing..."
                }
                Text(progressText)
            } else {
                Text(
                    if (cache != null) stringResource(R.string.safety_wot_recompute)
                    else stringResource(R.string.safety_wot_compute_now)
                )
            }
        }
        if (discState is DiscoveryState.Failed) {
            Text(
                text = (discState as DiscoveryState.Failed).reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
        Spacer(Modifier.height(16.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_nip85_shield),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "NIP-85 Trusted Assertions (Opt-In)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Switch(
                checked = nip85Enabled,
                onCheckedChange = {
                    safetyPrefs.setNip85Enabled(it)
                    if (!it) onClearNip85Cache()
                },
                colors = wispSwitchColors()
            )
        }
        Text(
            text = "Off by default. Queries your chosen NIP-85 relay for BIP-340 signed follower counts, rank, and network muter/reporter warnings (routed via Tor when Tor is active). Your local SQLite WoT stays primary.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        if (nip85Enabled) {
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilterChip(
                    selected = nip85RelayUrl.equals(SafetyPreferences.DEFAULT_NIP85_RELAY_URL, ignoreCase = true),
                    onClick = {
                        safetyPrefs.setNip85RelayUrl(SafetyPreferences.DEFAULT_NIP85_RELAY_URL)
                        safetyPrefs.setNip85ProviderPubkey(null)
                        onClearNip85Cache()
                        nip85StatusMsg = "Preset set: Brainstorm (${SafetyPreferences.DEFAULT_NIP85_RELAY_URL})"
                    },
                    label = { Text("Brainstorm preset") }
                )
                if (onSyncNip85Providers != null) {
                    FilterChip(
                        selected = false,
                        enabled = !nip85Syncing,
                        onClick = {
                            nip85Syncing = true
                            nip85StatusMsg = null
                            nip85Scope.launch {
                                val res = runCatching { onSyncNip85Providers() }.getOrNull()
                                nip85Syncing = false
                                nip85StatusMsg = if (res != null) {
                                    "Synced kind:10040 provider (${res.first.take(12)}...)"
                                } else {
                                    "No kind:10040 provider list found on relays"
                                }
                            }
                        },
                        label = { Text(if (nip85Syncing) "Syncing..." else "Sync kind:10040") }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = nip85DraftRelay,
                onValueChange = { nip85DraftRelay = it },
                label = { Text("NIP-85 Assertion Relay (wss://)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val prevRelay = safetyPrefs.nip85RelayUrl.value
                        val ok = safetyPrefs.setNip85RelayUrl(nip85DraftRelay)
                        if (ok) {
                            if (!prevRelay.equals(safetyPrefs.nip85RelayUrl.value, ignoreCase = true)) {
                                safetyPrefs.setNip85ProviderPubkey(null)
                            }
                            onClearNip85Cache()
                            nip85StatusMsg = "Saved relay: ${safetyPrefs.nip85RelayUrl.value}"
                        } else {
                            nip85StatusMsg = "Invalid wss:// relay URL"
                        }
                    }
                ) {
                    Text("Save relay")
                }
                if (nip85ProviderPubkey != null) {
                    Text(
                        text = "Provider: ${nip85ProviderPubkey!!.take(10)}...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            nip85StatusMsg?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
