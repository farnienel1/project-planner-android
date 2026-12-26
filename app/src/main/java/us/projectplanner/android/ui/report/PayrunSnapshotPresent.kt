package us.projectplanner.android.ui.report

import us.projectplanner.android.data.PayrunSnapshot
import us.projectplanner.android.data.PayrunSnapshotBuilder
import us.projectplanner.android.data.PayrunSnapshotRow
import us.projectplanner.android.rulebook.PayrunLink
import us.projectplanner.android.rulebook.PayrunPeriod
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payrunSnapshotCustomPeriod
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Routes

/** One row of the period choice (iOS `PayrunSnapshotPeriodChooser.Option`). [detail] null on Custom: the screen's own words. */
data class PayrunPeriodOption(val id: String, val title: String, val detail: String?, val enabled: Boolean)

/** The Payrun Snapshot page, ready: every word and row is the rulebook's, except the screen's own chrome. */
data class PayrunSnapshotUi(
    /** `PAYRUN_SNAPSHOT_LABEL`: the page title and the rows' heading. */
    val label: String,
    val options: List<PayrunPeriodOption>,
    /** `paye`, `paymentRun` or `custom`. */
    val kind: String,
    /** The custom range's days (`YYYY-MM-DD`), as picked. */
    val customStart: String,
    val customEnd: String,
    /** The period's label and `PAYRUN_SNAPSHOT_EMPLOYMENT_NOTE`, or why there is no period. */
    val note: String,
    /** A period is chosen: the rows (or the empty message) show. */
    val hasPeriod: Boolean,
    val rows: List<PayrunSnapshotRow>,
    val emptyMessage: String,
    /** `PAYRUN_SNAPSHOT_COLUMNS`. */
    val columns: List<String>,
    /** The first day whose bookings the period's rows need ([PayrunSnapshotBuilder.bookingsNeededFrom]); null with no period. */
    val bookingsNeededFrom: String? = null,
    /** Those bookings are still coming: the rows wait, so a changed sheet never first says Signed. */
    val waitsForBookings: Boolean = false,
    /** `PAYRUN_SNAPSHOT_ROWS_FAILED_MESSAGE`: the period's rows could not be worked out; the periods stay to be chosen. */
    val rowsFailedMessage: String? = null,
)

sealed interface PayrunSnapshotUiState {
    data object Loading : PayrunSnapshotUiState
    data object RulesUnavailable : PayrunSnapshotUiState
    data object Locked : PayrunSnapshotUiState

    /** Not everything could be read: why, in the rulebook's words, with Try again. */
    data class Stopped(val message: String) : PayrunSnapshotUiState
    data class Ready(val ui: PayrunSnapshotUi, val offline: Boolean) : PayrunSnapshotUiState

    /** The page while Try again is [asking]: what could not be read is loading once more (iOS `payGate.status == .loading`). */
    fun whileAsking(asking: Boolean): PayrunSnapshotUiState = when {
        !asking -> this
        this is Stopped || this == RulesUnavailable -> Loading
        this is Ready && ui.rowsFailedMessage != null -> copy(ui = ui.copy(rowsFailedMessage = null, waitsForBookings = true))
        else -> this
    }
}

/** Where a cell opens: a route and its arguments, on Android's existing pay pages; [over] is the page opened under it, which Back shows. */
data class PayrunTarget(val route: String, val args: List<Pair<String, String>>, val over: String? = null) {
    internal fun openOn(nav: Navigator) {
        over?.let { nav.open(it) }
        nav.open(route, *args.toTypedArray())
    }
}

/**
 * The Payrun Snapshot's choices, as iOS `PayrunSnapshotView` makes them; nothing here decides a rule. Every period,
 * row, label and link is the rulebook's ([PayrunSnapshotBuilder]).
 */
internal object PayrunSnapshotPresent {
    /** iOS `load`: the PAYE period when set, else the payment run, else a custom range. */
    fun defaultKind(periods: PayrunPeriods): String = when {
        periods.paye != null -> "paye"
        periods.paymentRun != null -> "paymentRun"
        else -> "custom"
    }

    /** iOS `load`: the custom range starts as the PAYE payrun when set, else today to today. */
    fun defaultCustom(periods: PayrunPeriods, todayKey: String): Pair<String, String> =
        periods.paye?.let { it.start to it.end } ?: (todayKey to todayKey)

    /** The page for [kind] and the custom days, or null when the engine had no answer. */
    suspend fun present(
        engine: RulebookEngine,
        builder: PayrunSnapshotBuilder,
        snapshot: PayrunSnapshot,
        kind: String?,
        custom: Pair<String, String>?,
    ): PayrunSnapshotUi? {
        val periods = snapshot.periods
        val texts = snapshot.texts
        val chosen = kind ?: defaultKind(periods)
        val (start, end) = custom ?: defaultCustom(periods, snapshot.todayKey)
        val period: PayrunPeriod? = when (chosen) {
            "paye" -> periods.paye
            "paymentRun" -> periods.paymentRun
            else -> (engine.payrunSnapshotCustomPeriod(start, end) ?: return null).value
        }
        // iOS `periodNote`: the period's label with the employment note, else why there is none.
        val note = when {
            period != null -> if (texts.employmentNote.isEmpty()) period.label else "${period.label} · ${texts.employmentNote}"
            chosen == "paye" -> periods.payeMessage.orEmpty()
            chosen == "paymentRun" -> periods.paymentRunMessage.orEmpty()
            else -> texts.customInvalidMessage
        }
        val neededFrom = if (period == null) null else builder.bookingsNeededFrom(snapshot.input, period, snapshot.todayKey) ?: return null
        val waits = when (neededFrom?.let { builder.bookings(snapshot, it) }) {
            PayrunSnapshotBuilder.Bookings.RulesUnavailable -> return null
            PayrunSnapshotBuilder.Bookings.Coming -> true
            PayrunSnapshotBuilder.Bookings.Here, null -> false
        }
        val rows = if (period == null || waits) emptyList() else builder.rows(snapshot.input, period, snapshot.unreadPersonIds, snapshot.sheets)
        // RULEBOOK §7: "when the rows themselves fail the page says" this. A rulebook that cannot say it is not there at all.
        val failed = if (rows == null) engine.textConstant("PAYRUN_SNAPSHOT_ROWS_FAILED_MESSAGE") ?: return null else null
        fun title(id: String) = texts.periodLabels[id].orEmpty()
        return PayrunSnapshotUi(
            label = texts.label,
            options = listOf(
                PayrunPeriodOption("paye", title("paye"), periods.paye?.label ?: periods.payeMessage, periods.paye != null),
                PayrunPeriodOption("paymentRun", title("paymentRun"), periods.paymentRun?.label ?: periods.paymentRunMessage, periods.paymentRun != null),
                PayrunPeriodOption("custom", title("custom"), null, true),
            ),
            kind = chosen,
            customStart = start,
            customEnd = end,
            note = note,
            hasPeriod = period != null,
            rows = rows.orEmpty(),
            emptyMessage = texts.emptyMessage,
            columns = texts.columns,
            bookingsNeededFrom = neededFrom,
            waitsForBookings = waits,
            rowsFailedMessage = failed,
        )
    }

    /**
     * Where a linked cell opens (iOS `destination(_:)`): a Timesheet cell the person's sheet for that pay run (the stored
     * one the cell names, else the pay run's sheet id), Overtime the overtime lines of the range, Expenses and Price work
     * the claims of the range. The person is the link's (the viewer's own id for `mine`); each page checks again who may
     * see it. Null for a cell with no link.
     */
    fun target(link: PayrunLink?, timesheetDocumentId: String?): PayrunTarget? {
        link ?: return null
        val range = listOf("person" to link.personId, "start" to link.start, "end" to link.end)
        return when (link.kind) {
            // Somebody else's: over User Timesheets (iOS `OperativeTimesheetsView(initialReviewUserId:)`). Their own opens alone.
            "timesheet" -> timesheetDocumentId?.let { PayrunTarget(Routes.TIMESHEET, listOf("doc" to it) + range, over = Routes.USER_TIMESHEETS.takeIf { !link.opensOwnPage }) }
            "overtime" -> PayrunTarget(Routes.OVERTIME_LINES, range)
            "expenses" -> PayrunTarget(Routes.PAYE_CLAIMS, range + ("kind" to "expense"))
            "priceWork" -> PayrunTarget(Routes.PAYE_CLAIMS, range + ("kind" to "priceWork"))
            else -> null
        }
    }
}
