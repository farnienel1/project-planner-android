package us.projectplanner.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.OvertimeReadState
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.OvertimeReportReads
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.overtimeReportChecks
import us.projectplanner.android.rulebook.overtimeReportRows

// RULEBOOK §25 (1.194.2): whether a saved overtime report still matches the bookings (`overtimeReportCheck`), asked here only,
// so the range's page, Past PAYE payruns, a report just made and every PDF give one answer. Web: `usePersonOvertime.ts`,
// `savedReportReads.ts`. Kotlin only says how far each list has come.

/** What a saved report is checked against: the person's lists, and how far each of them has come. */
data class ReportEvidence(
    val reads: OvertimeReportReads,
    /** `overtimePersonIds`. */
    val personIds: List<String> = emptyList(),
    /** `OvertimeBookingInput` of every booking of the person, whatever its day: the check takes the report's own days out of them. */
    val bookings: List<JsonObject> = emptyList(),
    val reviews: List<JsonObject> = emptyList(),
    val requests: List<JsonObject> = emptyList(),
    /** The organisation document; null until there is one: never an empty map, which would stand for the default working hours. */
    val organization: JsonObject? = null,
) {
    /** The page has waited long enough: what the server has not answered counts as not read. A later answer still counts. */
    fun waited(): ReportEvidence = copy(reads = reads.waited())

    /** As an earlier visit left it: the server has said nothing on this one yet. */
    fun ofAnEarlierVisit(): ReportEvidence = copy(reads = NOTHING_READ.reads)

    companion object {
        /** Before anything has answered. */
        val NOTHING_READ = OvertimeReadState.Reading.let { ReportEvidence(OvertimeReportReads(it, it, it, it, it, it)) }
    }
}

/** A saved report as stored (`parseOvertimeReportDocument`), with the name of who made it (`personSignatureName`; null: not known). */
internal data class StoredReport(val report: JsonObject, val byName: String?)

/** How long a page waits, in all, for what its saved reports are checked against (web `READ_WAIT_MS`). */
internal const val REPORT_READS_WAIT_MS = 10_000L

/**
 * One visit of a page with saved reports: [waited] turns true once that wait is over, counted from when the page opened, however
 * often it asks for its lists again meanwhile.
 */
internal class ReportVisit(val waited: StateFlow<Boolean>, val savedReports: StateFlow<SavedReportsWait> = MutableStateFlow(SavedReportsWait())) {
    private var answered: ReportEvidence? = null
    private var reportsAnswered: SavedReportsRead? = null

    /**
     * `reportsState` of `overtimeGenerateReady` for the list of saved reports as it is [read] now. The server's last answer of this
     * round stands while the page's lists are asked for again (somebody on the list of people changed): the phone's own copy, which
     * comes first then, never turns it into "could not be loaded".
     */
    fun reportsState(read: SavedReportsRead?, wait: SavedReportsWait): OvertimeReadState {
        if (read != null && read.state != OvertimeReadState.Reading) reportsAnswered = read
        return wait.state(reportsAnswered?.takeIf { it.round == wait.round } ?: read)
    }

    /**
     * What a report is checked against, of the lists as they are [now]. While the same person's lists are read again (the list of
     * people or the company's settings changed) the server's last answer of this visit stands, as on the website, whose lists are
     * not asked for again then. Under other ids they are being read, and what has not answered once the wait is [over] was not read.
     */
    fun checkedAgainst(now: ReportEvidence, over: Boolean): ReportEvidence {
        if (now.reads.read) answered = now
        if (now.reads.failed) answered = null
        if (!now.reads.reading) return now
        return answered?.takeIf { it.personIds == now.personIds && it.organization == now.organization } ?: if (over) now.waited() else now
    }
}

/**
 * [page] for one visit ([ReportVisit]); the waits stop with the page. [asks]: one more each time somebody presses Try again
 * ([askRounds]), when the list of saved reports itself is read anew ([ReportVisit.savedReports]).
 */
internal fun <T> visitWithReports(asks: Flow<Int> = flowOf(0), page: (ReportVisit) -> Flow<T>): Flow<T> = channelFlow {
    val waited = MutableStateFlow(false)
    val wait = launch { delay(REPORT_READS_WAIT_MS); waited.value = true }
    val savedReports = MutableStateFlow(SavedReportsWait())
    val again = launch {
        asks.collectLatest { round ->
            savedReports.value = SavedReportsWait(round)
            delay(REPORT_READS_WAIT_MS)
            savedReports.value = SavedReportsWait(round, over = true)
        }
    }
    page(ReportVisit(waited, savedReports)).collect { send(it) }
    wait.cancel()
    again.cancel()
}

/** The reading of the list of saved reports a page is in: its [round] (0 as the page opens, one more on each Try again), and whether its wait is [over]. */
internal data class SavedReportsWait(val round: Int = 0, val over: Boolean = false) {
    /**
     * `reportsState` of `overtimeGenerateReady`, from what the page last [read]: its answer counts in its own round only, and what has
     * not answered once the wait is over was not read (web `usePersonOvertime`).
     */
    fun state(read: SavedReportsRead?): OvertimeReadState = when {
        read != null && read.round == round && read.state != OvertimeReadState.Reading -> read.state
        over -> OvertimeReadState.Failed
        else -> OvertimeReadState.Reading
    }
}

/** How far the list of saved reports had come ([readState]) in the [round] it was asked for in. */
internal data class SavedReportsRead(val round: Int, val state: OvertimeReadState)

/** A page's load with its [evidence] as [visit] has it. */
internal fun <T> Flow<PayLoad<T>>.checkedOn(visit: ReportVisit, evidence: (T) -> ReportEvidence, with: (T, ReportEvidence) -> T): Flow<PayLoad<T>> =
    combine(this, visit.waited) { load, over ->
        if (load !is PayLoad.Ready) load
        else PayLoad.Ready(with(load.value, visit.checkedAgainst(evidence(load.value), over)), load.offline, load.unread)
    }.distinctUntilChanged()

/** What this phone has of a list: only the server's own answer counts, never the phone's copy. */
internal val PlannedRows.readState: OvertimeReadState get() = readState(failedSources, serverAnswered)

/** As [PlannedRows.readState]. */
internal val Live.Rows.readState: OvertimeReadState get() = readState(failedSources, serverAnswered)

private fun readState(failedSources: Int, serverAnswered: Boolean) = when {
    failedSources > 0 -> OvertimeReadState.Failed
    serverAnswered -> OvertimeReadState.Read
    else -> OvertimeReadState.Reading
}

/** `overtimeReportCheck` of each of [reports], over its own range. Null: no rulebook answer. */
internal suspend fun RulebookEngine.savedReportChecks(reports: List<JsonObject>, evidence: ReportEvidence, timeZone: String): List<OvertimeReportCheck>? =
    overtimeReportChecks(reports, evidence.reads, evidence.personIds, evidence.bookings, evidence.reviews, evidence.requests, evidence.organization, timeZone)

/** `overtimeReportRows` of a report that was checked: with the working hours once they were read, and the out-of-date note when [check] says so. */
internal suspend fun RulebookEngine.checkedReportRows(
    report: StoredReport, check: OvertimeReportCheck, evidence: ReportEvidence, timeZone: String, nowMs: Long,
): JsonObject? = overtimeReportRows(
    report.report, timeZone, report.byName, nowMs,
    organization = evidence.organization.takeIf { evidence.reads.workingHours == OvertimeReadState.Read },
    outOfDate = check == OvertimeReportCheck.OutOfDate,
)
