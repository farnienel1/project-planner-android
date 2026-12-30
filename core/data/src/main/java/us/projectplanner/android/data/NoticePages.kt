package us.projectplanner.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DayKeyRange
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.overtimeNotificationRange
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.paymentRunHoldingDay
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.userTimesheetSubjects

/** The timesheet a notice is about. */
data class NoticeSheet(val documentId: String, val personId: String, val startDayKey: String, val endDayKey: String)

/** The days a notice about overtime is about. */
data class NoticeRange(val startDayKey: String, val endDayKey: String)

/**
 * Which timesheet or payrun a notice opens, as the iPhone finds them (`InvoicingView.captureTimesheetDeepLink`,
 * `OperativeTimesheetsView.openDeepLinkedTimesheetIfNeeded`, `OvertimeDeepLinkView`). Navigation only: who may open the
 * page and what it shows stays that page's.
 */
class NoticePages internal constructor(
    private val engine: RulebookEngine,
    private val timeZone: String,
    /** What the pay pages know; null without a rulebook answer. */
    private val known: suspend () -> Known?,
    /** A person's stored overtime requests; empty when they can't be read (as iOS `onError`). */
    private val requests: suspend (personId: String) -> List<StoredDocument>,
    /** The sheets filed under any of a person's ids; null when they can't be read ([PayData.sheetsFiledUnder]). */
    private val filed: suspend (personId: String) -> PayData.FiledSheets?,
) {
    /** [timesheets]: `userTimesheetSubjects`' own input, this viewer and the company's members. */
    internal data class Known(val today: String, val run: PayRun, val organization: JsonObject, val organizationLoaded: Boolean, val timesheets: JsonObject)

    constructor(engine: RulebookEngine, session: Session, pay: PayData, listener: PlannedListener) : this(
        engine,
        session.timeZone,
        known = {
            (pay.base.first { it !is PayLoad.Loading } as? PayLoad.Ready)?.value?.let { b ->
                Known(b.today, b.run, b.organization, b.organizationLoaded, JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members))))
            }
        },
        requests = { person ->
            val query = PlannedQuery.Where("overtimeRequests", "userId", "==", listOf(person))
            withTimeoutOrNull(ComplianceData.OFFLINE_WAIT_MS) {
                // An empty answer from the phone's own copy may only mean the server has not answered yet.
                listener.listen(session.organizationId, listOf(query)).first { !it.fromCache || it.documents.isNotEmpty() || it.failedSources > 0 }
            }?.documents.orEmpty()
        },
        filed = pay::sheetsFiledUnder,
    )

    /**
     * [personId]'s timesheet for the week the notice names: [weekStartMs] (the notice's `deepLinkWeekStart`), else
     * [dayKey], else the current pay run, as iOS. A sheet already on [lists] is one this person may see, and is opened
     * under the id it is stored under; any other only for somebody whose sheets they may open now
     * (`userTimesheetSubjects`). Which pay run the first day of a notice means, their stored sheet of that day says (1.201.0
     * §8, web `useStoredSheetOfLink`): it may be one of an earlier payment run setting, so it opens with its own last day, in
     * its latest version, also when it is filed under another id ([olderSheet]). Only without one the pay run around that day
     * opens (`paymentRunHoldingDay`), with their stored sheet of its first day. Null: the
     * list stays, because they may not open that person's sheets (a former line manager's old notice, known issue #745), the
     * sheets could not be read or the rulebook gave no answer.
     */
    suspend fun sheet(lists: UserTimesheets, personId: String, weekStartMs: Long?, dayKey: String?): NoticeSheet? {
        val b = known() ?: return null
        val start = if (weekStartMs != null) engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(weekStartMs), timeZone) ?: return null
        else dayKey ?: b.run.startDayKey
        val rows = (lists.awaiting + lists.signed + lists.exported).filter { it.left == null && it.personId.equals(personId, ignoreCase = true) }
        fun listed(day: String) = rows.firstOrNull { it.startDayKey == day }?.let { NoticeSheet(it.documentId, it.personId, it.startDayKey, it.endDayKey) }
        listed(start)?.let { return it }
        val person = engine.userTimesheetSubjects(b.timesheets)?.firstOrNull { it.equals(personId, ignoreCase = true) }
            ?: return listed((runAround(start, b, emptyList()) ?: return null).startDayKey)
        val theirs = filed(person) ?: return null
        suspend fun stored(day: String): Answered<NoticeSheet>? {
            val todays = engine.timesheetDocumentId(person, day, timeZone) ?: return null
            val sheet = theirs.sheets.firstOrNull { it.baseDocumentId == todays } ?: (engine.olderSheet(day, theirs.sheets) ?: return null).value
            return Answered(sheet?.let { NoticeSheet(it.documentId, person, it.start, it.end) })
        }
        (stored(start) ?: return null).value?.let { return it }
        // The phone's own copy may miss it: never another run's sheet, or an empty one, in place of one that is stored.
        if (!theirs.whole) return null
        // The runs of their stored sheets keep their days (§4.5, 1.204.0), so of theirs the run that holds the day may be one of those.
        val period = runAround(start, b, theirs.sheets.map { DayKeyRange(it.start, it.end) }.distinct()) ?: return null
        if (period.startDayKey != start) (listed(period.startDayKey) ?: (stored(period.startDayKey) ?: return null).value)?.let { return it }
        return NoticeSheet(engine.timesheetDocumentId(person, period.startDayKey, timeZone) ?: return null, person, period.startDayKey, period.endDayKey)
    }

    /**
     * The pay run that holds [day], for somebody with sheets of the runs [stored]. Null without an answer (also for a day no
     * calendar has) or without the organisation's settings.
     */
    private suspend fun runAround(day: String, b: Known, stored: List<DayKeyRange>): DayKeyRange? {
        if (day == b.run.startDayKey && (stored.isEmpty() || !b.organizationLoaded)) return DayKeyRange(day, b.run.endDayKey)
        if (!b.organizationLoaded) return null
        val invoicing = engine.parseInvoicing(b.organization["invoicing"] as? JsonObject) ?: return null
        return engine.paymentRunHoldingDay(day, invoicing, timeZone, stored)
    }

    /**
     * The payrun of the overtime a notice names (`overtimeNotificationRange` over the request [requestId], else
     * [dayKey]). Null: nothing usable is named, or the rulebook gave no answer; the person's payruns open instead (iOS
     * `OvertimeRangesView`). Whether this person may see that overtime is asked by the page that opens
     * (`overtimeUserSubjects`, [PayData]).
     */
    suspend fun overtime(personId: String, requestId: String?, dayKey: String?): NoticeRange? {
        val b = known()?.takeIf { it.organizationLoaded } ?: return null
        val request = requestId?.let { id -> engine.parseOvertimeRequests(requests(personId))?.firstOrNull { it.text("id").equals(id, ignoreCase = true) } }
        val range = engine.overtimeNotificationRange(b.organization, b.today, request?.text("rangeStart"), request?.text("rangeEnd"), dayKey)?.value ?: return null
        return NoticeRange(range.text("start") ?: return null, range.text("end") ?: return null)
    }
}
