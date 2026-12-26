package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetSnapshotReady

/** The pay run's labour lines a reviewer's save works from. */
internal class ReviewLines(
    /** [OwnTimesheetLabour.linesInput]. */
    val input: JsonObject,
    val policyState: JsonObject,
    /** Today's: what is stored or paid of them on a signed sheet goes through [linesAsSigned] first. */
    val lines: JsonArray,
) {
    fun line(id: String): JsonObject? = lines.firstNotNullOfOrNull { row -> (row as? JsonObject)?.takeIf { it.text("id") == id } }
}

internal sealed interface ReviewLinesRead {
    data class Ready(val lines: ReviewLines) : ReviewLinesRead

    /** Why nothing may be saved yet. */
    data class Not(val outcome: ManagerSaveOutcome) : ReviewLinesRead
}

/**
 * [request]'s lines, once everything behind them has loaded from the server (`timesheetSnapshotReady`) and they could be
 * worked out (`timesheetPayrollLines`); else what to tell the reviewer.
 */
internal suspend fun RulebookEngine.reviewLines(request: ManagerSheetRequest, timeZone: String): ReviewLinesRead {
    val inputs = request.inputs
    val unavailable = ReviewLinesRead.Not(ManagerSaveOutcome.RulesUnavailable)
    val ready = timesheetSnapshotReady(
        bookingsLoaded = inputs.bookingsLoaded && inputs.bookingsFromServer,
        bookingsFailed = inputs.bookingsFailed,
        payProfileLoaded = inputs.payProfileLoaded,
        rateHistoryLoaded = inputs.rateHistoryLoaded,
    ) ?: return unavailable
    if (ready.flag("ready") != true) return ReviewLinesRead.Not(ManagerSaveOutcome.NotLoaded(payWaitMessage(ready.text("message"), inputs.payFailed) ?: return unavailable))
    if (inputs.roster.isEmpty()) {
        return ReviewLinesRead.Not(ManagerSaveOutcome.NotLoaded(textConstant("TIMESHEET_PAY_INPUTS_LOADING_MESSAGE") ?: return unavailable))
    }
    val policyState = parsePayrollTimePolicyState(inputs.organization, timeZone) ?: return unavailable
    val input = OwnTimesheetLabour(this, timeZone).linesInput(inputs, policyState, request.startDayKey, request.endDayKey)
    val worked = timesheetPayrollLines(input) ?: return unavailable
    if (worked.flag("calculationFailed") != false) {
        return ReviewLinesRead.Not(ManagerSaveOutcome.Refused(textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return unavailable))
    }
    return ReviewLinesRead.Ready(ReviewLines(input, policyState, worked["lines"] as? JsonArray ?: return unavailable))
}
