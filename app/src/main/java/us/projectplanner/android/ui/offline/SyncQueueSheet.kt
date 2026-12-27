package us.projectplanner.android.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem

/**
 * "Changes to sync", the sync list (iOS `OfflineSyncQueueSheet`): online or offline, each queued change with
 * "Pending sync", its last error, and Retry / Discard once it stopped trying. "Retry now" starts a pass. A queued
 * booking delete or Replace offers Undo delete / Undo replace (RULEBOOK §2), and "Not synced (N)" opens the refused
 * changes (RULEBOOK §2 1.86.0).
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
    onUndo: (String) -> Unit = {},
    onOpenNotSynced: () -> Unit = {},
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = PPSystem.GroupedBackground,
        modifier = Modifier.testTag("offlineSyncQueue"),
    ) {
        // The sheet already keeps clear of the navigation bar.
        SyncQueueContent(ui, pendingSyncLabel, onRetryNow, onRetry, onDiscard, onDismiss, onUndo, onOpenNotSynced)
    }
}

/** What the sheet shows, on its own so it can be checked at a small phone's size. */
@Composable
internal fun SyncQueueContent(
    ui: OfflineSyncUi,
    pendingSyncLabel: String?,
    onRetryNow: () -> Unit,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    onDismiss: () -> Unit,
    onUndo: (String) -> Unit,
    onOpenNotSynced: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        OfflineListBar(
            stringResource(R.string.sync_queue_title), "offlineSyncQueue.title",
            start = { OfflineBarButton(stringResource(R.string.sync_queue_done), "offlineSyncQueue.done", onDismiss) },
            end = {
                OfflineBarButton(
                    stringResource(R.string.sync_queue_retry_now), "offlineSyncQueue.retryNow", onRetryNow,
                    semibold = true, enabled = !ui.syncing,
                )
            },
        )
        LazyColumn(
            Modifier.fillMaxWidth().testTag("offlineSyncQueue.list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item { StatusCard(ui) }
            // iOS: "Not synced" is a section of its own, under the status and above the waiting changes, while the
            // account has refused ones.
            val notSyncedTitle = ui.notSyncedTitle
            if (ui.notSyncedCount > 0 && notSyncedTitle != null) {
                item { NotSyncedCard(stringResource(R.string.sync_queue_not_synced, notSyncedTitle, ui.notSyncedCount), onOpenNotSynced) }
            }
            if (ui.changes.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(R.string.sync_queue_section),
                            style = SettingsText.Footnote,
                            color = PPInk.Ink2,
                            modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() }.testTag("offlineSyncQueue.section"),
                        )
                        GroupedCard {
                            ui.changes.forEachIndexed { index, change ->
                                if (index > 0) GroupedDivider()
                                QueuedChangeRow(change, pendingSyncLabel, ui.syncing, onRetry, onDiscard, onUndo)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** iOS's first section: Online / Offline with a spinner while a pass sends, and "Nothing waiting to sync." */
@Composable
private fun StatusCard(ui: OfflineSyncUi) {
    GroupedCard {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (ui.online) R.string.sync_queue_online else R.string.sync_queue_offline),
                style = SettingsText.Subheadline,
                fontWeight = FontWeight.SemiBold,
                color = PPSystem.Label,
                modifier = Modifier.weight(1f).testTag("offlineSyncQueue.status"),
            )
            if (ui.syncing) CircularProgressIndicator(Modifier.size(18.dp).testTag("offlineSyncQueue.syncing"), strokeWidth = 2.dp)
        }
        // The iPhone counts a waiting site audit in the banner and says "Nothing waiting to sync." here.
        if (ui.siteAudits > 0) {
            GroupedDivider()
            Text(
                pluralStringResource(R.plurals.sync_queue_site_audits, ui.siteAudits, ui.siteAudits),
                style = SettingsText.Body,
                color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp).testTag("offlineSyncQueue.siteAudits"),
            )
        } else if (ui.changes.isEmpty()) {
            GroupedDivider()
            Text(
                stringResource(R.string.sync_queue_empty),
                style = SettingsText.Body,
                color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp).testTag("offlineSyncQueue.empty"),
            )
        }
    }
}

/** iOS `Label("Not synced (N)", systemImage: "exclamationmark.triangle")` as a list button: the app's tint. */
@Composable
private fun NotSyncedCard(text: String, onOpen: () -> Unit) {
    GroupedCard {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 11.dp).testTag("offlineSyncQueue.notSynced"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = ListTint, modifier = Modifier.size(20.dp))
            Text(text, style = SettingsText.Body, color = ListTint, modifier = Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueuedChangeRow(
    change: QueuedChange,
    pendingSyncLabel: String?,
    syncing: Boolean,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    onUndo: (String) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("offlineSyncQueue.row.${change.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The badge at the end of the title's line; under it when the phone's text is too large for both.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(changeTitle(change)), style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPSystem.Label)
            // The rulebook's "Pending sync"; no badge without its answer.
            pendingSyncLabel?.let { PendingSyncBadge(it) }
        }
        // Which booking it is, in the "Not synced" page's words (known issue #53): "Labour booking" alone told nobody which.
        change.bookingText?.let {
            Text(it, style = SettingsText.Caption, color = PPSystem.Label, modifier = Modifier.testTag("offlineSyncQueue.row.${change.id}.booking"))
        }
        // iOS `displayDetail`: why the last try failed, else the day and time it was queued.
        change.detail?.let {
            Text(it, style = SettingsText.Caption, color = PPInk.Ink2, modifier = Modifier.testTag("offlineSyncQueue.row.${change.id}.detail"))
        }
        if (change.undoable) {
            val isDelete = change.operation == OutboxOperation.BOOKING_DELETE
            RowButton(
                stringResource(if (isDelete) R.string.sync_queue_undo_delete else R.string.sync_queue_undo_replace),
                if (isDelete) "offlineSyncQueue.undoDelete" else "offlineSyncQueue.undoReplace",
                enabled = !syncing,
            ) { onUndo(change.id) }
        }
        if (change.stuck) {
            Text(
                stringResource(R.string.sync_queue_stuck, OutboxReplayer.MAX_ATTEMPTS),
                style = SettingsText.Caption,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.RedText,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                RowButton(stringResource(R.string.sync_queue_retry), "offlineSyncQueue.retryEntry", enabled = !syncing) { onRetry(change.id) }
                RowButton(stringResource(R.string.sync_queue_discard), "offlineSyncQueue.discardEntry", enabled = !syncing, destructive = true) { onDiscard(change.id) }
            }
        }
    }
}

/** iOS `.caption.weight(.semibold)`, starting at the row's own text edge. */
@Composable
private fun RowButton(label: String, tag: String, enabled: Boolean, destructive: Boolean = false, onClick: () -> Unit) =
    OfflineRowButton(label, tag, SettingsText.Caption, if (destructive) PPInk.RedText else ListTint, onClick, enabled)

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

/**
 * iOS `OfflineOutboxEntry.displayTitle` (Swift strings, proposal P38): a booking item by its operation and collection,
 * anything else by the rulebook's offline action id.
 */
private fun changeTitle(change: QueuedChange): Int {
    val schedule = change.collection == BookingCollection.MANAGER_SCHEDULE
    return when (change.operation) {
        OutboxOperation.BOOKING_SAVE ->
            if (schedule) R.string.sync_change_schedule_booking else R.string.sync_change_labour_booking
        OutboxOperation.BOOKING_DELETE ->
            if (schedule) R.string.sync_change_delete_schedule_booking else R.string.sync_change_delete_labour_booking
        OutboxOperation.BOOKING_REPLACE -> R.string.sync_change_replace_booking
        else -> ownChangeTitle(change.actionId) ?: R.string.sync_change_other
    }
}

/** The title of a change that is no booking, by its offline action id, here and on "Not synced"; null for one without a title. */
internal fun ownChangeTitle(actionId: String): Int? = when (actionId) {
    "profile.own_fields" -> R.string.sync_change_profile
    "notifications.own_toggles" -> R.string.sync_change_notifications
    "annual_leave.request" -> R.string.sync_change_annual_leave
    // iOS never queues My list (Firestore holds it), so it has no title of its own; RULEBOOK §2 queues it (P59).
    "works.my_list" -> R.string.sync_change_my_list
    else -> null
}
