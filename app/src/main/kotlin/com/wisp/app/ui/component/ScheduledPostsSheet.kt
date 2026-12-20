package com.wisp.app.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wisp.app.R
import com.wisp.app.repo.ScheduledPost
import com.wisp.app.repo.ScheduledPostStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bottom sheet for picking when a note should publish + optional expiry window
 * (posts offline past expiry move to "Missed its window" instead of posting stale).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SchedulePostPickerSheet(
    onDismiss: () -> Unit,
    onConfirm: (scheduledAtSec: Long, expiresAtSec: Long?) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val delayPresets = remember {
        listOf(
            "15m" to 15L * 60L,
            "30m" to 30L * 60L,
            "1h" to 60L * 60L,
            "3h" to 3L * 3600L,
            "6h" to 6L * 3600L,
            "24h" to 24L * 3600L
        )
    }
    val expiryPresets = remember {
        listOf(
            "+10m" to 10L * 60L,
            "+30m" to 30L * 60L,
            "+1h" to 60L * 60L,
            "+3h" to 3L * 3600L
        )
    }
    var selectedDelaySec by remember { mutableLongStateOf(30L * 60L) }
    var expiryEnabled by remember { mutableStateOf(true) }
    var selectedExpiryWindowSec by remember { mutableLongStateOf(30L * 60L) }

    val nowSec = System.currentTimeMillis() / 1000L
    val targetSec = nowSec + selectedDelaySec
    val expirySec = if (expiryEnabled) targetSec + selectedExpiryWindowSec else null
    val fmt = remember { SimpleDateFormat("EEE, MMM d · HH:mm", Locale.getDefault()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.schedule_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "${stringResource(R.string.schedule_publish_at)}: ${fmt.format(Date(targetSec * 1000L))}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                delayPresets.forEach { (label, secs) ->
                    FilterChip(
                        selected = selectedDelaySec == secs,
                        onClick = { selectedDelaySec = secs },
                        label = { Text(label) }
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.schedule_expiry_toggle),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.schedule_expiry_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = expiryEnabled,
                    onCheckedChange = { expiryEnabled = it }
                )
            }

            if (expiryEnabled && expirySec != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    expiryPresets.forEach { (label, secs) ->
                        FilterChip(
                            selected = selectedExpiryWindowSec == secs,
                            onClick = { selectedExpiryWindowSec = secs },
                            label = { Text(label) }
                        )
                    }
                }
                Text(
                    text = "Expires: ${fmt.format(Date(expirySec * 1000L))}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
                Button(
                    onClick = {
                        val base = System.currentTimeMillis() / 1000L
                        val sched = base + selectedDelaySec
                        val exp = if (expiryEnabled) sched + selectedExpiryWindowSec else null
                        onConfirm(sched, exp)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.schedule_confirm))
                }
            }
        }
    }
}

/**
 * Manager sheet displaying all queued and "Missed its window" scheduled posts
 * with Post Now, Edit/Reschedule, and Delete actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledPostsManagerSheet(
    posts: List<ScheduledPost>,
    onDismiss: () -> Unit,
    onPostNow: (ScheduledPost) -> Unit,
    onEdit: (ScheduledPost) -> Unit,
    onDelete: (ScheduledPost) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fmt = remember { SimpleDateFormat("EEE, MMM d · HH:mm", Locale.getDefault()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.scheduled_posts_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            if (posts.isEmpty()) {
                Text(
                    text = stringResource(R.string.scheduled_posts_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(posts, key = { it.id }) { post ->
                        val isMissed = post.status == ScheduledPostStatus.MISSED_WINDOW
                        val isFailed = post.status == ScheduledPostStatus.FAILED
                        val badgeColor = when (post.status) {
                            ScheduledPostStatus.SCHEDULED -> MaterialTheme.colorScheme.primary
                            ScheduledPostStatus.MISSED_WINDOW -> Color(0xFFD97706)
                            ScheduledPostStatus.FAILED -> MaterialTheme.colorScheme.error
                        }
                        val statusLabel = when (post.status) {
                            ScheduledPostStatus.SCHEDULED -> stringResource(R.string.scheduled_status_queued)
                            ScheduledPostStatus.MISSED_WINDOW -> stringResource(R.string.scheduled_status_missed)
                            ScheduledPostStatus.FAILED -> stringResource(R.string.scheduled_status_failed)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                if (isMissed || isFailed) badgeColor.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = badgeColor.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeColor,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    Text(
                                        text = fmt.format(Date(post.scheduledAtSec * 1000L)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = post.content,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                                post.expiresAtSec?.let { exp ->
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Window ends: ${fmt.format(Date(exp * 1000L))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.End,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    IconButton(onClick = { onEdit(post) }, modifier = Modifier.size(36.dp)) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = stringResource(R.string.scheduled_action_edit),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(onClick = { onDelete(post) }, modifier = Modifier.size(36.dp)) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = stringResource(R.string.scheduled_action_delete),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    OutlinedButton(
                                        onClick = { onPostNow(post) }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Send,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.scheduled_action_post_now))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
