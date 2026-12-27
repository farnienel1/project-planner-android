package us.projectplanner.android.ui.leave

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import us.projectplanner.android.R
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.EqualOrStacked
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenWhenItAppears

/** What the decision controls call ([LeaveDecisionsController]). */
internal data class LeaveDecisionActions(
    val onApprove: (String) -> Unit = {},
    val onApproveCancellation: (String) -> Unit = {},
    /** "Keep Booking": refuse a request to cancel approved leave. */
    val onKeepBooking: (String) -> Unit = {},
    /** "Waiting for you" › Decline: the id, the requester's name and the dates, for the reason sheet. */
    val onDecline: (id: String, name: String, dates: String) -> Unit = { _, _, _ -> },
    /** The pending-day panel's Decline (no reason asked, as iOS). */
    val onDeclineNow: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
)

/** The decisions shown on a page: where the buttons stand and what they call. Null shows no buttons (tests, read only). */
internal data class LeaveDecisionsBinding(val ui: LeaveDecisionsUi, val actions: LeaveDecisionActions)

/**
 * The buttons under a "Waiting for you" card (iOS `teamRequestCard`), as the rulebook offers them for the record
 * ([LeaveDecisionsUi.offers]: `leaveDecisionActions`, never a Kotlin check of its fields): Decline (soft) and Approve
 * (green) for a request; Keep Booking (soft) and Approve Cancellation (green) for a cancellation request. None until the
 * rulebook has answered, or when it offers none; "Couldn't load the rules — try again" when it gave no answer. Greyed out offline with the rulebook's words under them (iOS
 * `.onlineOnly`), or while a decision is on its way. [redRefusal]: Decline and Keep Booking red on a red tint, as on the
 * Tasks hub (iOS `HolidayApprovalTaskCard`, `.bordered` tinted red).
 */
@Composable
internal fun WaitingDecisionButtons(row: LeaveRow, tag: String, binding: LeaveDecisionsBinding, redRefusal: Boolean = false) {
    val ui = binding.ui
    val (refuseFill, refuseInk) = if (redRefusal) PPInk.RedTint to PPInk.RedText else LeavePalette.Soft to LeavePalette.Ink2
    val actions = binding.actions
    if (row.id in ui.undecided) {
        RulesUnavailableLine(tag, actions.onRetry)
        return
    }
    val kind = ui.offers[row.id] ?: return
    val cancellation = kind == LeaveDecisionKind.CANCELLATION
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Side by side while each word fits its half; one under the other when large text would break a word.
        EqualOrStacked(8.dp, Modifier.fillMaxWidth()) {
            if (cancellation) {
                // iOS "Keep Booking": the cancellation is refused and the leave stays booked (no reason asked).
                DecisionButton(
                    stringResource(R.string.leave_decision_keep_booking), refuseFill, refuseInk, ui.enabled, "$tag.keepBooking",
                    Modifier,
                ) { actions.onKeepBooking(row.id) }
            } else {
                DecisionButton(
                    stringResource(R.string.leave_decision_decline), refuseFill, refuseInk, ui.enabled, "$tag.decline",
                    Modifier,
                ) { actions.onDecline(row.id, row.name.orEmpty(), row.dates) }
            }
            DecisionButton(
                stringResource(if (cancellation) R.string.leave_decision_approve_cancellation else R.string.leave_decision_approve),
                // White words on green: [LeavePalette.ApprovedFill] (4.6:1); iOS's `AnnualLeavePalette.approved` is 3.0:1 (#23).
                LeavePalette.ApprovedFill, Color.White, ui.enabled, "$tag.approve", Modifier,
            ) { if (cancellation) actions.onApproveCancellation(row.id) else actions.onApprove(row.id) }
        }
        DecisionState(ui, tag, actions.onRetry)
    }
}

/** The offline words, or "Couldn't load the rules — try again" with Try again, under the buttons. */
@Composable
private fun DecisionState(ui: LeaveDecisionsUi, tag: String, onRetry: () -> Unit) {
    ui.blocked?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.onlineOnly"))
    }
    if (ui.rulesUnavailable) RulesUnavailableLine(tag, onRetry)
}

/** "Couldn't load the rules — try again" with Try again. */
@Composable
private fun RulesUnavailableLine(tag: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.engine_failed), style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.weight(1f).testTag("$tag.rulesUnavailable"))
        TextButton(onClick = onRetry, modifier = Modifier.testTag("$tag.retry")) { Text(stringResource(R.string.try_again)) }
    }
}

@Composable
private fun DecisionButton(
    title: String,
    fill: Color,
    ink: Color,
    enabled: Boolean,
    tag: String,
    modifier: Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp)).background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            // A greyed-out control (WCAG exempts a disabled control from the contrast minimum).
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 10.dp, vertical = 11.dp).testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(it, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = ink, textAlign = TextAlign.Center)
    }
}

/** As long as other saves wait for the server before the page says so. */
private const val DECLINE_WAIT_MS = 15_000L

/**
 * iOS `declineDraft` sheet: "Decline request", whose request and when, an optional reason, Cancel and Decline (greyed
 * out offline, iOS `.disabled(!smartCache.isOnline)`). [sending]: already on its way, so Cancel would take
 * nothing back; after [DECLINE_WAIT_MS] the sheet can be closed all the same, and the answer is told over the page.
 */
@Composable
internal fun DeclineRequestDialog(
    draft: DeclineDraft, enabled: Boolean, onReason: (String) -> Unit, onCancel: () -> Unit, onConfirm: () -> Unit, noteHint: String? = null, sending: Boolean = false,
) {
    var waited by remember(sending) { mutableStateOf(false) }
    LaunchedEffect(sending) {
        if (sending) {
            delay(DECLINE_WAIT_MS)
            waited = true
        }
    }
    val mayClose = !sending || waited
    AlertDialog(
        onDismissRequest = { if (mayClose) onCancel() },
        title = { Text(stringResource(R.string.leave_decline_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.leave_decline_message, draft.name, draft.dates), style = MaterialTheme.typography.bodyMedium, color = LeavePalette.Ink2)
                OutlinedTextField(
                    value = draft.reason,
                    onValueChange = onReason,
                    label = { Text(stringResource(R.string.leave_decline_reason)) },
                    // A sentence starts with a capital, as on the iPhone's keyboard.
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    minLines = 3,
                    maxLines = 5,
                    supportingText = noteHint?.let { { Text(it, color = LeavePalette.Ink2, modifier = Modifier.testTag("leave.reason.hint")) } },
                    modifier = Modifier.fillMaxWidth().testTag("leave.reason"),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = mayClose, modifier = Modifier.testTag("leave.decline.cancel")) { Text(stringResource(R.string.cancel)) }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = enabled, modifier = Modifier.testTag("leave.decline.confirm")) {
                Text(stringResource(R.string.leave_decision_decline), color = if (enabled) PPInk.RedText else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        modifier = Modifier.testTag("leave.decline.sheet"),
    )
}

/**
 * What a decision said when it did not go through: "Not saved" with the reason (Android only; iOS plays the refusal
 * sound). A saved decision is not an alert: [LeaveDecisionAlert.Done] is cleared here unless [toast] shows it, and
 * [LeaveDecisionAlert.Removed] (an accepted cancellation, no words on iOS) always is.
 */
@Composable
internal fun LeaveDecisionAlertDialog(alert: LeaveDecisionAlert?, onShown: () -> Unit, toast: Boolean = false) {
    if (LocalAppLockCovering.current) return
    when (alert) {
        null -> Unit
        is LeaveDecisionAlert.Done -> if (!toast) LaunchedEffect(alert) { onShown() }
        LeaveDecisionAlert.Removed -> LaunchedEffect(alert) { onShown() }
        else -> AlertDialog(
            onDismissRequest = onShown,
            title = { Text(stringResource(R.string.leave_decision_not_saved)) },
            text = {
                Text(
                    when (alert) {
                        is LeaveDecisionAlert.Failed -> alert.message
                        else -> stringResource(R.string.engine_failed)
                    },
                    modifier = Modifier.testTag("leave.decision.alert.text"),
                )
            },
            confirmButton = { TextButton(onClick = onShown, modifier = Modifier.testTag("leave.decision.ok")) { Text(stringResource(R.string.ok)) } },
            modifier = Modifier.testTag("leave.decision.alert"),
        )
    }
}

/** iOS's toast after a pending-day decision ("Request approved." / "Request declined."), gone after 2.2 s. */
@Composable
internal fun DecisionToast(done: LeaveDecisionAlert.Done, onShown: () -> Unit, modifier: Modifier) {
    LaunchedEffect(done) {
        delay(DECISION_TOAST_MILLIS)
        onShown()
    }
    Text(
        stringResource(if (done.approved) R.string.leave_request_approved else R.string.leave_request_declined),
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Card,
        modifier = modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(LeavePalette.Ink).padding(14.dp).spokenWhenItAppears().testTag("leave.decision.toast"),
    )
}

/** iOS's toast time (`Task.sleep(nanoseconds: 2_200_000_000)`). */
private const val DECISION_TOAST_MILLIS = 2_200L

/** One pending day of a Team person's calendar (iOS `pendingBooking(on:)`): its record and "14 Dec 2026 · AM". */
data class PendingDayUi(val dayKey: String, val recordId: String, val text: String)

/**
 * iOS `requestPanel(for:)` under a Team person's calendar when a pending day is tapped: "Pending request", the day and
 * slot, then Approve (green) and Decline (red) when the rulebook offers this viewer a request decision on the record
 * ([LeaveDecisionsUi.offers]: `leaveDecisionActions`, which asks `canDecideLeave`), else "This request goes to the people
 * who approve this person's leave."; with no answer, "Couldn't load the rules — try again".
 */
@Composable
internal fun PendingDayPanel(day: PendingDayUi, binding: LeaveDecisionsBinding) {
    val ui = binding.ui
    val tag = "personLeave.pending"
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LeavePalette.Card)
            .padding(14.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.leave_pending_request), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink)
        Text(day.text, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.day"))
        val answered = day.recordId in ui.offers
        when (if (answered) ui.offers[day.recordId] == LeaveDecisionKind.REQUEST else null) {
            false -> Text(stringResource(R.string.leave_pending_goes_to_approvers), style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.notYours"))
            true -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DecisionButton(
                        stringResource(R.string.leave_decision_approve), PPInk.GreenFill, Color.White, ui.enabled, "$tag.approve", Modifier.weight(1f),
                        icon = Icons.Rounded.CheckCircle,
                    ) { binding.actions.onApprove(day.recordId) }
                    DecisionButton(
                        stringResource(R.string.leave_decision_decline), PPInk.RedFill, Color.White, ui.enabled, "$tag.decline", Modifier.weight(1f),
                        icon = Icons.Rounded.Cancel,
                    ) { binding.actions.onDeclineNow(day.recordId) }
                }
                DecisionState(ui, tag, binding.actions.onRetry)
            }
            null -> if (day.recordId in ui.undecided) RulesUnavailableLine(tag, binding.actions.onRetry)
        }
    }
}

/** The controller's state and actions for a page's buttons. */
@Composable
internal fun leaveDecisionsBinding(controller: LeaveDecisionsController, actions: LeaveDecisionActions = leaveDecisionActions(controller)): LeaveDecisionsBinding {
    val ui by controller.ui.collectAsStateWithLifecycle()
    return LeaveDecisionsBinding(ui, actions)
}

internal fun leaveDecisionActions(controller: LeaveDecisionsController) = LeaveDecisionActions(
    onApprove = controller::approve,
    onApproveCancellation = controller::approveCancellation,
    onKeepBooking = controller::keepBooking,
    onDecline = controller::openDecline,
    onDeclineNow = controller::declineNow,
    onRetry = controller::retry,
)

/**
 * The Decline sheet and the "Not saved" alert of [controller]. [toast] (a Team person's page) leaves a saved decision
 * to the page's toast ([DecisionToast]); otherwise a saved decision shows nothing, as iOS's "Waiting for you".
 */
@Composable
internal fun LeaveDecisionDialogs(controller: LeaveDecisionsController, toast: Boolean = false) {
    val ui by controller.ui.collectAsStateWithLifecycle()
    val draft by controller.decline.collectAsStateWithLifecycle()
    val alert by controller.alert.collectAsStateWithLifecycle()
    draft?.let {
        DeclineRequestDialog(
            it, enabled = ui.enabled, onReason = controller::changeReason, onCancel = controller::cancelDecline, onConfirm = controller::confirmDecline,
            noteHint = ui.noteHint, sending = ui.busyId == it.id,
        )
    }
    LeaveDecisionAlertDialog(alert, controller::alertShown, toast)
}
