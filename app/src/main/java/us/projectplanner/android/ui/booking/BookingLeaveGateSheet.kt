package us.projectplanner.android.ui.booking

import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.material3.ExperimentalMaterial3Api
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingLeaveConflict

/** "Check these days" over the screen while [gate] asks (iOS `.bookingConflictSheet(leaveGate)`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookingLeaveGateHost(gate: BookingLeaveGate) {
    val ui by gate.ui.collectAsStateWithLifecycle()
    val shown = ui ?: return
    // Waits while the app lock is over the app (the check answers by itself), so it never sits above the lock.
    if (LocalAppLockCovering.current) return
    // iOS `BookingConflictSheet`: `.presentationDetents([.medium, .large])` on the canvas colour.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = { gate.cancel(shown.id) },
        sheetState = state,
        containerColor = LeaveTones.Canvas,
        modifier = Modifier.testTag("leaveGate.sheet"),
    ) {
        LeaveGateContent(
            shown,
            onDecide = { row, decision -> gate.decide(shown.id, row, decision) },
            onBook = { gate.book(shown.id) },
            onCancel = { gate.cancel(shown.id) },
        )
    }
}

/**
 * The question for one state, with no live data (tests): the same "Check these days" page as every other booking save
 * ([CheckDaysContent], as iOS's one `BookingConflictSheet`), with ✕ and ✓, never Replace. Shape only:
 * the heading and each row's label are the rulebook's.
 */
@Composable
fun LeaveGateContent(
    ui: LeaveGateUi,
    onDecide: (String, LeaveDecision) -> Unit,
    onBook: () -> Unit,
    onCancel: () -> Unit,
) {
    val rows = ui.rows.map { row ->
        val decision = ui.decisions[row.id]?.let { if (it == LeaveDecision.DROP) BookingConflictDecision.DROP else BookingConflictDecision.CONFIRM }
        if (row.booked) return@map ConflictRowUi(row.id, ConflictKind.DOUBLE_BOOKING, row.personName, row.dayLabel, row.label, decision = decision)
        val slot = if (row.leaveSlot == BookingLeaveConflict.FULL_DAY) stringResource(R.string.leave_gate_full_day) else row.leaveSlot
        ConflictRowUi(
            id = row.id,
            kind = ConflictKind.ANNUAL_LEAVE,
            personName = row.personName,
            dayLabel = row.dayLabel,
            detail = stringResource(R.string.leave_gate_row_detail, row.label, slot),
            pending = row.pending,
            decision = decision,
        )
    }
    CheckDaysContent(
        CheckDaysUi(
            heading = ui.heading,
            rows = rows,
            canBook = ui.canBook,
            // No row here offers Replace, so its words are never shown.
            replaceLabel = "", replaceHelp = "", replaceChosenText = "",
            bookedLegend = ui.bookedLabel,
        ),
        onDecide = { id, answer -> onDecide(id, if (answer.value == BookingConflictDecision.DROP) LeaveDecision.DROP else LeaveDecision.CONFIRM) },
        onBook = onBook,
        onCancel = onCancel,
        tag = "leaveGate",
    )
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
