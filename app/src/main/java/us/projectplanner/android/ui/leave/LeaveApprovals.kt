package us.projectplanner.android.ui.leave

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.LeaveApprovalsState
import us.projectplanner.android.data.leavePersonName
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.materials.RulesRetry
import us.projectplanner.android.ui.theme.PPFont

/** "Annual leave approvals" on the Tasks hub (iOS `TasksDetailView.holidayBannersSection`). Display only. */
sealed interface LeaveApprovalsUi {
    /** Nothing waits for this person, it is still loading, or nobody knows them to approve leave: no section, as iOS. */
    data object None : LeaveApprovalsUi

    data object RulesUnavailable : LeaveApprovalsUi

    /**
     * [records] by id, for the decisions they offer ([LeaveDecisionsController.check]). [leaveFailed]: the leave could not
     * be read, so [rows] (perhaps none) may not be all.
     */
    data class Shown(val rows: List<LeaveRow>, val records: Map<String, JsonObject>, val leaveFailed: Boolean = false) : LeaveApprovalsUi

    companion object {
        /** A name is iOS `requesterName`'s: the account of the request's `userId`, else the operative of its `operativeId`. */
        fun of(state: LeaveApprovalsState): LeaveApprovalsUi = when (state) {
            LeaveApprovalsState.Loading -> None
            is LeaveApprovalsState.RulesUnavailable -> if (state.approver) RulesUnavailable else None
            is LeaveApprovalsState.Ready -> if (state.waiting.isEmpty() && !state.leaveFailed) None else {
                val names = state.people.associate { it.text("id").orEmpty() to leavePersonName(it) }
                Shown(
                    rows = state.waiting.map { record ->
                        val name = names[record.text("userId")] ?: names[record.text("operativeId")]
                        AnnualLeaveViewModel.row(record, name, state.words.getValue(record.text("id").orEmpty()), alsoOff = "", days = false)
                    },
                    records = state.waiting.associateBy { it.text("id").orEmpty() },
                    leaveFailed = state.leaveFailed,
                )
            }
        }
    }
}

/**
 * The hub's decisions: Annual leave's own [controller], whose Decline goes at once with no reason asked, as iOS
 * `HolidayApprovalTaskCard` (and as in a Team person's calendar).
 */
internal class HubLeaveDecisions(val controller: LeaveDecisionsController) {
    val actions = leaveDecisionActions(controller).copy(onDecline = { id, _, _ -> controller.declineNow(id) })
}

/**
 * The section on the Tasks hub: the Team page's card and buttons ([WaitingCard]) for each request, under iOS's title. Only
 * when something waits, or when the leave or its rules could not be had: the Team page's "could not be synced" card
 * ([LeaveNotRead]) or "Couldn't load the rules — try again", under the title.
 */
internal fun LazyListScope.leaveApprovals(ui: LeaveApprovalsUi, decisions: LeaveDecisionsBinding?, onRetry: () -> Unit) {
    if (ui == LeaveApprovalsUi.None) return
    item(key = "leaveApprovals.title") {
        // iOS: `.system(.title3, design: .rounded)`, bold.
        Text(
            stringResource(R.string.leave_approvals_title),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("tasks.leave.title"),
        )
    }
    when (ui) {
        LeaveApprovalsUi.None -> Unit
        LeaveApprovalsUi.RulesUnavailable -> item(key = "leaveApprovals.rules") { RulesRetry("tasks.leave", onRetry) }
        is LeaveApprovalsUi.Shown -> {
            if (ui.leaveFailed) item(key = "leaveApprovals.failed") { LeaveNotRead(onRetry, tag = "tasks.leave") }
            items(ui.rows, key = { "leaveApprovals." + it.id }) { WaitingCard(it, "tasks.leave.${it.id}", decisions, onHub = true) }
        }
    }
}

/**
 * The first line of iOS `HolidayApprovalTaskCard`: an orange sun and "Annual leave request", or a red cross and "Annual
 * leave cancellation request", with the "Pending" pill at the right; under it at large text, so no word is split.
 */
@Composable
internal fun ApprovalHeading(cancellation: Boolean, tag: String) {
    val stacked = LocalDensity.current.fontScale > 1.3f
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (cancellation) Icons.Rounded.Cancel else Icons.Rounded.WbSunny, contentDescription = null,
                tint = if (cancellation) PPInk.Red else PPInk.Amber, modifier = Modifier.size(20.dp),
            )
            Text(
                stringResource(if (cancellation) R.string.leave_approvals_cancellation else R.string.leave_approvals_request),
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).testTag("$tag.title"),
            )
            if (!stacked) PendingPill(tag)
        }
        if (stacked) PendingPill(tag)
    }
}

@Composable
private fun PendingPill(tag: String) {
    Text(
        stringResource(R.string.leave_approvals_pending),
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(PPInk.AmberTint).padding(horizontal = 8.dp, vertical = 4.dp).testTag("$tag.pending"),
    )
}
