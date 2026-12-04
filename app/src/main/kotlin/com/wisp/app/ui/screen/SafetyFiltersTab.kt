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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    onWotToggled: () -> Unit = {}
) {
    val spamEnabled by safetyPrefs.spamFilterEnabled.collectAsState()
    val wotEnabled by safetyPrefs.wotFilterEnabled.collectAsState()
    val wotNotificationsEnabled by safetyPrefs.wotFilterNotificationsEnabled.collectAsState()
    val wotMinVouches by safetyPrefs.wotMinVouches.collectAsState()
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
    }
}
