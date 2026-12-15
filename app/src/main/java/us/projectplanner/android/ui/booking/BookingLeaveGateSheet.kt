package us.projectplanner.android.ui.booking

import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.LeaveClashRow
import us.projectplanner.android.rulebook.BookingLeaveConflict

/** "Check these days" over the screen while [gate] asks (iOS `.bookingConflictSheet(leaveGate)`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookingLeaveGateHost(gate: BookingLeaveGate) {
    val ui by gate.ui.collectAsStateWithLifecycle()
    val shown = ui ?: return
    // Waits while the app lock is over the app (the check answers by itself), so it never sits above the lock.
    if (LocalAppLockCovering.current) return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { gate.cancel(shown.id) }, sheetState = state, modifier = Modifier.testTag("leaveGate.sheet")) {
        LeaveGateContent(
            shown,
            onDecide = { row, decision -> gate.decide(shown.id, row, decision) },
            onBook = { gate.book(shown.id) },
            onCancel = { gate.cancel(shown.id) },
        )
    }
}

/**
 * The question for one state, with no live data (tests): Cancel, the title and Book (enabled once every row is ticked or
 * dropped), the rulebook's heading, the legend, then one purple row per leave clash with ✕ and ✓ (iOS
 * `BookingConflictSheet` with `BookingConflictRowsView`). Shape only: the heading and each row's label are the rulebook's.
 */
@Composable
fun LeaveGateContent(
    ui: LeaveGateUi,
    onDecide: (String, LeaveDecision) -> Unit,
    onBook: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag("leaveGate")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("leaveGate.cancel")) { Text(stringResource(R.string.leave_gate_cancel)) }
            Text(
                stringResource(R.string.leave_gate_title),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onBook, enabled = ui.canBook, modifier = Modifier.testTag("leaveGate.book")) {
                Text(stringResource(R.string.leave_gate_book), fontWeight = FontWeight.SemiBold)
            }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(ui.heading, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("leaveGate.heading"))
            Legend()
            ui.rows.forEach { row -> LeaveRow(row, ui.decisions[row.id], onDecide) }
        }
    }
}

internal object LeaveTones {
    // iOS `ProjectWorksRevampColors` (display only).
    val PurpleLight = Color(0xFF7C3AED)
    val PurpleDark = Color(0xFFC4A8FF)
    val PurpleTintLight = Color(0xFFF5EFFF)
    val PurpleTintDark = Color(0xFF2E224A)
    val OrangeLight = Color(0xFFD97706)
    val OrangeDark = Color(0xFFFBB45E)
    val OrangeTintLight = Color(0xFFFFF7ED)
    val OrangeTintDark = Color(0xFF452E14)
    val ConfirmBlue: Color get() = PPColor.Brand

    /** iOS `ProjectWorksRevampColors.canvas` (#F7F8FA light, #12141A dark): the "Check these days" sheet's page. */
    val Canvas: Color get() = ppDynamic(Color(0xFFF7F8FA), Color(0xFF12141A))

    /**
     * Pending leave is shown softer until it is answered (iOS fades the whole row to 0.8). Here only the tint, border,
     * dot and buttons fade: faded with them, the purple detail line was 3.6:1 in light mode, under 4.5:1 (known issue
     * #23). The words stay at full strength (detail 5.1:1 light, 7.5 dark on the faded tint; `InkContrastTest`).
     */
    const val PENDING_ALPHA = 0.8f
}

@Composable
private fun Legend() {
    // The app's mode (Settings → Appearance), not the phone's.
    val dark = PPAppearance.isDark
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendDot(if (dark) LeaveTones.OrangeDark else LeaveTones.OrangeLight, stringResource(R.string.leave_gate_legend_booked))
        LegendDot(if (dark) LeaveTones.PurpleDark else LeaveTones.PurpleLight, stringResource(R.string.leave_gate_legend_leave))
    }
}

@Composable
private fun LegendDot(color: Color, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LeaveRow(row: LeaveClashRow, decision: LeaveDecision?, onDecide: (String, LeaveDecision) -> Unit) {
    val dark = PPAppearance.isDark
    val tone = if (dark) LeaveTones.PurpleDark else LeaveTones.PurpleLight
    val tint = if (dark) LeaveTones.PurpleTintDark else LeaveTones.PurpleTintLight
    val dropped = decision == LeaveDecision.DROP
    val fade = if (row.pending && decision == null) LeaveTones.PENDING_ALPHA else 1f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(12.dp)
    val slot = if (row.leaveSlot == BookingLeaveConflict.FULL_DAY) stringResource(R.string.leave_gate_full_day) else row.leaveSlot
    val detail = stringResource(R.string.leave_gate_row_detail, row.label, slot)
    Row(
        Modifier
            .fillMaxWidth()
            // Pending leave is shown softer until it is answered: the fill, border, dot and buttons, not the words.
            .clip(shape)
            .background((if (dropped) MaterialTheme.colorScheme.surface else tint).let { it.copy(alpha = it.alpha * fade) })
            .border(1.dp, (if (decision == null) tone else MaterialTheme.colorScheme.outlineVariant).let { it.copy(alpha = it.alpha * fade) }, shape)
            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp)
            .testTag("leaveGate.row.${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).alpha(fade).clip(CircleShape).background(tone))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                stringResource(R.string.leave_gate_row_title, row.personName, row.dayLabel),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (dropped) muted else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (dropped) TextDecoration.LineThrough else null,
                modifier = Modifier.testTag("leaveGate.row.${row.id}.title"),
            )
            Text(
                when (decision) {
                    LeaveDecision.CONFIRM -> stringResource(R.string.leave_gate_confirmed, detail)
                    LeaveDecision.DROP -> stringResource(R.string.leave_gate_dropped, detail)
                    null -> detail
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (dropped) muted else tone,
                modifier = Modifier.testTag("leaveGate.row.${row.id}.detail"),
            )
        }
        Row(Modifier.alpha(fade), verticalAlignment = Alignment.CenterVertically) {
            DecisionButton(
                selected = dropped,
                color = MaterialTheme.colorScheme.error,
                label = stringResource(R.string.leave_gate_drop_a11y, row.dayLabel, row.personName),
                tag = "leaveGate.row.${row.id}.drop",
                confirm = false,
            ) { onDecide(row.id, LeaveDecision.DROP) }
            DecisionButton(
                selected = decision == LeaveDecision.CONFIRM,
                color = LeaveTones.ConfirmBlue,
                label = stringResource(R.string.leave_gate_confirm_a11y, row.dayLabel, row.personName),
                tag = "leaveGate.row.${row.id}.confirm",
                confirm = true,
            ) { onDecide(row.id, LeaveDecision.CONFIRM) }
        }
    }
}

/** ✕ or ✓: a 32 dp circle inside a 48 dp touch target. */
@Composable
private fun DecisionButton(selected: Boolean, color: Color, label: String, tag: String, confirm: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .testTag(tag),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (selected) color else MaterialTheme.colorScheme.surface)
                .border(1.dp, color, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (confirm) Icons.Rounded.Check else Icons.Rounded.Close,
                contentDescription = null,
                tint = if (selected) Color.White else color,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
