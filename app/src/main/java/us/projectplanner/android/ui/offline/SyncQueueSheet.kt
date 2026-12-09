package us.projectplanner.android.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.ui.theme.PPColor

/**
 * "Changes to sync", the sync list (iOS `OfflineSyncQueueSheet`): online or offline, each queued change with
 * "Pending sync", its last error, and Retry / Discard once it stopped trying. "Retry now" starts a pass. Bookings'
 * Undo delete / Undo replace and the "Not synced" row come with bookings in wave 3.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncQueueSheet(
    ui: OfflineSyncUi,
    pendingSyncLabel: String?,
    onRetryNow: () -> Unit,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("offlineSyncQueue")) {
        // The sheet already keeps clear of the navigation bar.
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("offlineSyncQueue.done")) {
                    Text(stringResource(R.string.sync_queue_done))
                }
                Text(
                    stringResource(R.string.sync_queue_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                TextButton(
                    onClick = onRetryNow,
                    enabled = !ui.syncing,
                    modifier = Modifier.testTag("offlineSyncQueue.retryNow"),
                ) { Text(stringResource(R.string.sync_queue_retry_now)) }
            }
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(if (ui.online) R.string.sync_queue_online else R.string.sync_queue_offline),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f).padding(vertical = 8.dp).testTag("offlineSyncQueue.status"),
                        )
                        // iOS shows a spinner beside it while a pass sends.
                        if (ui.syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                    if (ui.changes.isEmpty()) {
                        Text(
                            stringResource(R.string.sync_queue_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 16.dp).testTag("offlineSyncQueue.empty"),
                        )
                    } else {
                        HorizontalDivider()
                        Text(
                            stringResource(R.string.sync_queue_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                        )
                    }
                }
                items(ui.changes, key = { it.id }) { change ->
                    QueuedChangeRow(change, pendingSyncLabel, ui.syncing, onRetry, onDiscard)
                }
            }
        }
    }
}

@Composable
private fun QueuedChangeRow(
    change: QueuedChange,
    pendingSyncLabel: String?,
    syncing: Boolean,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("offlineSyncQueue.row.${change.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(changeTitle(change.actionId)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            // The rulebook's "Pending sync"; no badge without its answer.
            pendingSyncLabel?.let { PendingSyncBadge(it) }
        }
        change.lastError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (change.stuck) {
            Text(
                stringResource(R.string.sync_queue_stuck, OutboxReplayer.MAX_ATTEMPTS),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { onRetry(change.id) },
                    enabled = !syncing,
                    modifier = Modifier.testTag("offlineSyncQueue.retryEntry"),
                ) { Text(stringResource(R.string.sync_queue_retry)) }
                TextButton(
                    onClick = { onDiscard(change.id) },
                    enabled = !syncing,
                    modifier = Modifier.testTag("offlineSyncQueue.discardEntry"),
                ) { Text(stringResource(R.string.sync_queue_discard), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** iOS `PendingSyncBadge`: cloud icon and the label in orange, on an orange capsule at 12 %. */
@Composable
fun PendingSyncBadge(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(PPColor.WarningAmber.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("pendingSyncBadge"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(11.dp))
        // iOS writes the label in orange; this amber is too pale for text on white, so the text keeps the body colour.
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** iOS `OfflineOutboxEntry.displayTitle` (Swift strings, proposal P38), by the rulebook's offline action id. */
private fun changeTitle(actionId: String): Int = when (actionId) {
    "profile.own_fields" -> R.string.sync_change_profile
    "notifications.own_toggles" -> R.string.sync_change_notifications
    "annual_leave.request" -> R.string.sync_change_annual_leave
    else -> R.string.sync_change_other
}
