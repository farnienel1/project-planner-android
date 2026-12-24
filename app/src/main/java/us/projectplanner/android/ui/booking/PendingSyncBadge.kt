package us.projectplanner.android.ui.booking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.QueuedBookingChange
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineSyncBookingText
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPSystem

/**
 * The "Pending sync" chip on a booking row whose change is still on this phone (iOS `PendingSyncBadge`,
 * Core/Offline/OfflinePolicyViews.swift: an upload-cloud icon and the rulebook's `OFFLINE_PENDING_SYNC_LABEL` in orange on
 * a light orange capsule). [label] is the rulebook's word; the chip decides nothing.
 */
@Composable
fun PendingSyncBadge(label: String, tag: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(top = 3.dp)
            .clip(CircleShape)
            .background(PendingOrange.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = PendingOrange, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(3.dp))
        // The words in the amber text variant: system orange is 2.0:1 on its tint in light mode (known issue #23).
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(PendingOrange))
    }
}

/**
 * What will happen to a booking once its queued change is sent, in words under its "Pending sync" (known issue #53). The
 * row itself keeps the last synced details: RULEBOOK §2, Daily Overview, warnings, weekly reports and My Schedule "are
 * never recalculated from unsynced local changes". [text] is the booking in the rulebook's own words
 * (`offlineSyncBookingText`: "Mon 24 Nov · J-1042 · Station Road · 07:00–16:00"); null for a delete.
 */
data class PendingChangeUi(val kind: QueuedBookingChange.Kind, val text: String? = null)

/** [change] for its row, or null: nothing queued, queued without its booking, or no rulebook answer (the mark alone then). */
internal suspend fun RulebookEngine.pendingChange(change: QueuedBookingChange?): PendingChangeUi? {
    if (change == null) return null
    if (change.kind == QueuedBookingChange.Kind.DELETE) return PendingChangeUi(change.kind)
    val text = change.booking?.let { offlineSyncBookingText(it.json()) }?.takeIf(String::isNotBlank) ?: return null
    return PendingChangeUi(change.kind, text)
}

/** The row's "Pending sync" chip and, under it, what the queued change will do ([PendingChangeUi]). */
@Composable
fun PendingSyncMark(label: String, change: PendingChangeUi?, tag: String) {
    PendingSyncBadge(label, tag)
    if (change == null) return
    Text(
        when (change.kind) {
            QueuedBookingChange.Kind.EDIT -> stringResource(R.string.booking_pending_edit, change.text.orEmpty())
            QueuedBookingChange.Kind.REPLACE -> stringResource(R.string.booking_pending_replace, change.text.orEmpty())
            QueuedBookingChange.Kind.DELETE -> stringResource(R.string.booking_pending_delete)
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = PPInk.textFor(PendingOrange),
        modifier = Modifier.padding(top = 2.dp).testTag("$tag.change"),
    )
}

/** iOS `Color.orange` (the system orange the badge uses). Display only. */
private val PendingOrange: Color get() = PPSystem.Orange
