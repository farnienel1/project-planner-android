package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canDecideOvertimeRequest
import us.projectplanner.android.rulebook.canEditOwnBookingOvertime
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.hasActiveLineManager
import us.projectplanner.android.rulebook.overtimeBookingsAreTheirs
import us.projectplanner.android.rulebook.overtimeEditableUntil
import us.projectplanner.android.rulebook.overtimeLineDetailTexts
import us.projectplanner.android.rulebook.overtimeLinesStale
import us.projectplanner.android.rulebook.overtimeLinesTotal
import us.projectplanner.android.rulebook.overtimePendingRequests
import us.projectplanner.android.rulebook.overtimePersonIds
import us.projectplanner.android.rulebook.OvertimeReadState
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PayePagesCopy
import us.projectplanner.android.rulebook.overtimePartLines
import us.projectplanner.android.rulebook.overtimeRequestPartLines
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.overtimeRequestLineTexts
import us.projectplanner.android.rulebook.overtimeRequestTitle
import us.projectplanner.android.rulebook.payePagesCopy
import us.projectplanner.android.rulebook.parseOvertimeReviews
import us.projectplanner.android.rulebook.payeOvertimeLines
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/** One of the person's overtime lines with what the screen needs beside it. */
data class OvertimeLineItem(
    /** The `payeOvertimeLines` row, as the rulebook gave it. */
    val line: JsonObject,
    /** Its `OvertimeBookingInput`; null for a deleted line (its booking is gone). */
    val booking: JsonObject?,
    /**
     * `canEditOwnBookingOvertime`: `request` (✓ ✕ ⚙ then Send for approval), `direct` or `none`. Only on the person's
     * own page; `none` everywhere else and on deleted and cancelled lines, as iOS `editMode`.
     */
    val mode: String,
    /** The words under the job: its day, the overtime, the booking, the change asked for and the working day (`overtimeLineDetailText`). */
    val detail: String = "",
    /** Overtime before and after the working day, a line each (`overtimePartLines`); empty for one part. The total and ✓ ✕ ⚙ are the booking's. */
    val parts: List<String> = emptyList(),
) {
    val bookingId: String get() = line.text("bookingId").orEmpty()
    val key: String get() = "${line.text("collection")}/${line.text("bookingId")}"
}

/** One line of a pending request as the decider sees it. */
data class OvertimeRequestLineItem(
    /** The stored request line (`parseOvertimeRequestDocument`). */
    val line: JsonObject,
    /** The live booking, or null when it is gone or this viewer cannot read it. */
    val booking: JsonObject?,
    /** `overtimeBookingIsTheirs`; false without a booking. */
    val theirs: Boolean,
    /** `overtimeLineIsStale` of the stored fingerprint; false without a booking. */
    val stale: Boolean,
    /** What the line asks for, without its day (`overtimeRequestLineText`). */
    val text: String = "",
    /** The overtime they get when it is agreed, before and after the working day, a line each (`overtimeRequestPartLines`); empty for one part. */
    val parts: List<String> = emptyList(),
) {
    val bookingId: String get() = line.text("bookingId").orEmpty()
}

/** A pending request of the person, with its open lines (not yet applied or dropped). */
data class OvertimeRequestCard(
    val request: JsonObject,
    val rangeTitle: String,
    val lines: List<OvertimeRequestLineItem>,
    /** Lines the Return leaves out and names (unreadable or not theirs), passed to `overtimeReturnReady`. */
    val skipBookingIds: List<String>,
    /** `overtimeRequestTitle` of its days. */
    val title: String = "",
) {
    val id: String get() = request.text("id").orEmpty()
}

/** A saved overtime report of exactly this range. */
data class OvertimeSavedReport(
    val id: String,
    /** `parseOvertimeReportDocument`. */
    val report: JsonObject,
    /** `overtimeReportRows`: every text of its tile and its PDF. */
    val rows: JsonObject,
    /** `overtimeReportCheck`: whether it still matches the bookings. */
    val check: OvertimeReportCheck,
    /** When and by whom it was made, or "saving…" ([PayData.generatedText]). */
    val generated: String = "",
)

/** One person's overtime in one range, for reading and for the writes (iOS `OvertimeLinesView`). */
data class OvertimePage(
    val personId: String,
    val personName: String,
    /** iOS `OvertimeRangesView.visible`: nothing else is filled when false. */
    val visible: Boolean,
    /** The viewer's own overtime (iOS scope `.mine`); else the review scope. */
    val mine: Boolean,
    val rangeStart: String,
    val rangeEnd: String,
    val rangeTitle: String,
    /** The viewer's own pay type could not be read, so whether they have overtime here is not known. Nothing else is filled. */
    val payFailed: Boolean = false,
    val lines: List<OvertimeLineItem> = emptyList(),
    val bookings: List<JsonObject> = emptyList(),
    val personIds: List<String> = emptyList(),
    val organization: JsonObject = JsonObject(emptyMap()),
    /** `overtimeLinesTotal` as `formatOverviewHours` writes it, "2.25h" (iOS `OvertimeScreenSupport.hours`). */
    val totalText: String = "",
    val totalLabel: String = "",
    val emptyMessage: String = "",
    /** Every request of the person (`parseOvertimeRequestDocument`). */
    val requests: List<JsonObject> = emptyList(),
    /** The requests that wait for an answer and share a day with the page, newest first (`overtimePendingRequests`). */
    val pending: List<OvertimeRequestCard> = emptyList(),
    /** `canDecideOvertimeRequest` (review scope only). */
    val canDecide: Boolean = false,
    /** `hasActiveLineManager` of the person. */
    val hasLineManager: Boolean = false,
    val reports: List<OvertimeSavedReport> = emptyList(),
    /** The person as `parseUserDocument` reads them. */
    val person: JsonObject = JsonObject(emptyMap()),
    /** The roster (parsed users), for the notices. */
    val roster: List<JsonObject> = emptyList(),
    /** The jobs of the lines the person may change at once ([OvertimeWork.DIRECT]), for "Hours changed". */
    val jobs: List<JsonObject> = emptyList(),
    val timeZone: String = "",
    /** `PAYE_PAGES_COPY` `savedReportsForRange`: the heading over [reports]. */
    val reportsTitle: String = "",
    /** `PAYE_PAGES_COPY` `savedReportChecking`: under a report that is still being checked. */
    val reportChecking: String = "",
    /** `PAYE_PAGES_COPY` `savedReportsUnchecked`: above [reports] when one could not be checked. */
    val reportsUnchecked: String = "",
    /** A list behind [lines] has not been answered on this visit, for up to 10 seconds: the lines may be an earlier visit's, so no report is made of them yet. */
    val stillReading: Boolean = false,
    /** How far the list of saved reports has come on this visit ([SavedReportsWait]), so whether nothing in [reports] means there is none. */
    val reportsState: OvertimeReadState = OvertimeReadState.Reading,
    /** What [reports] were checked against, and a report made here is. */
    val evidence: ReportEvidence = ReportEvidence.NOTHING_READ,
    /** Some of the rows could not be read, so lines may be missing (iOS `loadError`). */
    val incomplete: Boolean = false,
)

/**
 * PAYE overtime: one person's lines in one range, live (wave 5 slice 3, parity A68; RULEBOOK §4.5, §25). The twin of
 * iOS `OvertimeLinesView`'s reads (`Views/Overtime/OvertimeViews.swift`, `FirebaseBackend+Overtime.swift` listeners and
 * `loadOvertimeReports`). Every decision is the rulebook's: the lines (`payeOvertimeLines`), who may mark them
 * (`canEditOwnBookingOvertime` with `overtimeEditableUntil`), who may decide (`canDecideOvertimeRequest`), the line
 * manager (`hasActiveLineManager`), the requests that wait (`overtimePendingRequests`), each request line's booking
 * (`overtimeBookingIsTheirs`, `overtimeLineIsStale`) and each saved report (`overtimeReportCheck`, `overtimeReportRows`). The writes are [OvertimeActions].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OvertimeWork(
    private val engine: RulebookEngine,
    private val pay: PayData,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val zone = session.timeZone
    private val orgId = session.organizationId
    private val figures = FigureReads(engine)

    // MARK: - The page

    /**
     * One person's overtime in a range, live: their labour bookings ([PayData.labourBookings]) and manager site bookings
     * ([PayData.siteBookings]) under every `overtimePersonIds` id, and their requests, reviews (as
     * [PayData.overtimeLines]) and saved reports (iOS `loadOvertimeReports`), `userId ==` the person.
     */
    fun page(personId: String, start: String, end: String): Flow<PayLoad<OvertimePage>> = with(pay) {
        val kept = PayData.KeptPage<Unchecked>()
        visitWithReports(listener.askRounds()) { visit ->
            kept.change { it.copy(page = it.page.copy(evidence = it.page.evidence.ofAnEarlierVisit()), reportsRead = null) }
            base.then { b ->
                val person = personOf(b, personId)
                val title = rangeTitle(start, end) ?: return@then flowOf(PayLoad.RulesUnavailable)
                val hidden = OvertimePage(personId, name(person, personId), false, isMe(personId), start, end, title)
                overtimeOf(b, personId, hidden, hidden.copy(payFailed = true)) {
                    lines(b, hidden, person, visit, kept).after(kept).checkedOn(visit, { it.page.evidence }) { unchecked, evidence -> unchecked.copy(page = unchecked.page.copy(evidence = evidence)) }
                        .combine(visit.savedReports) { load, wait ->
                            if (load !is PayLoad.Ready) load
                            else load.copy(value = load.value.let { it.copy(page = it.page.copy(reportsState = visit.reportsState(it.reportsRead, wait))) })
                        }
                        .distinctUntilChanged()
                        .mapLatest(::checked)
                }
            }
        }.distinctUntilChanged()
    }

    /** The page before its saved [reports] (of exactly its range) are checked ([checked]). [reportsRead] null: not asked for on this visit yet. */
    internal data class Unchecked(val page: OvertimePage, val reports: List<StoredReport>, val copy: PayePagesCopy, val reportsRead: SavedReportsRead? = null)

    private suspend fun lines(
        b: PayData.Base, hidden: OvertimePage, person: JsonObject, visit: ReportVisit, kept: PayData.KeptPage<Unchecked>,
    ): Flow<PayLoad<Unchecked>> = with(pay) {
        if (!b.organizationLoaded) return flowOf(PayLoad.RulesUnavailable)
        val ids = engine.overtimePersonIds(person, b.users, b.operatives)
        val totalLabel = engine.textConstant("OVERTIME_REPORT_TOTAL_LABEL")
        val empty = engine.textConstant("OVERTIME_NO_LINES_MESSAGE")
        val labourRows = labourBookings(b, hidden.personId, ids.orEmpty())
        val siteRows = siteBookings(b, hidden.personId, ids.orEmpty())
        if (ids == null || totalLabel == null || empty == null || labourRows == null || siteRows == null) return flowOf(PayLoad.RulesUnavailable)
        // Asked for anew on each Try again, so that what is said of it is this round's answer.
        val savedReports = visit.savedReports.map { it.round }.distinctUntilChanged().flatMapLatest { round ->
            listener.listen(orgId, live("overtimeReports", "userId", listOf(hidden.personId))).map { round to it }
        }
        val rows = combine(
            labourRows,
            siteRows,
            listener.listen(orgId, live("overtimeRequests", "userId", listOf(hidden.personId))),
            listener.listen(orgId, live("overtimeReviews", "userId", listOf(hidden.personId))),
            savedReports,
        ) { a, s, r, v, (round, p) -> listOf(a, s, r, v, p) to SavedReportsRead(round, p.readState) }
        val context = combine(org.jobs, org.managers, org.viewer) { jobs, managers, viewer -> Triple(jobs, managers, viewer) }
        return combine(rows, context, reportBasis(b), ::Triple)
            .distinctUntilChanged()
            .settled({ (r) -> r.first }, kept) { (read, c, basis), offline ->
                val (r, reportsRead) = read
                val (jobs, managers, viewer) = c
                when {
                    jobs == null || viewer is ViewerState.Loading -> PayLoad.Loading
                    jobs is Live.RulesUnavailable || managers is Live.RulesUnavailable || viewer is ViewerState.RulesUnavailable -> PayLoad.RulesUnavailable
                    else -> build(
                        b, hidden.copy(visible = true), person, ids, r, basis, (jobs as Live.Rows).items, (managers as Live.Rows).items,
                        (viewer as ViewerState.Ready).viewer.viewer, totalLabel, empty, offline,
                    ).let { load -> if (load is PayLoad.Ready) load.copy(value = load.value.copy(reportsRead = reportsRead)) else load }
                }
            }
    }

    internal suspend fun build(
        b: PayData.Base, page: OvertimePage, person: JsonObject, ids: List<String>, rows: List<PlannedRows>, basis: PayData.ReportBasis,
        jobs: List<JsonObject>, managers: List<JsonObject>, viewer: JsonObject, totalLabel: String, empty: String, offline: Boolean,
    ): PayLoad<Unchecked> {
        val unavailable = PayLoad.RulesUnavailable
        // A booking on a day no calendar has may be in the range or not: then they were not read (RULEBOOK §7, 1.190.0).
        val (labourRows, siteRows) = figures.of("bookings" to rows[0], "managerSiteBookings" to rows[1]) ?: return unavailable
        val labour = engine.parseBookings(labourRows.documents, zone) ?: return unavailable
        val site = engine.parseManagerSiteBookings(siteRows.documents, zone) ?: return unavailable
        val requests = pay.overtimeRequests(rows[2]) ?: return unavailable
        val reviews = engine.parseOvertimeReviews(rows[3].documents) ?: return unavailable
        val reports = pay.savedOvertimeReports(rows[4].documents) ?: return unavailable
        val bookings = overtimeBookingInputs(engine, labour, site, jobs, zone) ?: return unavailable
        val names = JsonObject(b.users.mapNotNull { u -> u.text("id")?.let { it to JsonPrimitive(pay.name(u, it)) } }.toMap())
        val lines = engine.payeOvertimeLines(JsonObject(mapOf(
            "personIds" to JsonArray(ids.map(::JsonPrimitive)),
            "bookings" to JsonArray(bookings),
            "organization" to b.organization,
            "timeZone" to JsonPrimitive(zone),
            "range" to JsonObject(mapOf("start" to JsonPrimitive(page.rangeStart), "end" to JsonPrimitive(page.rangeEnd))),
            "reviews" to JsonArray(reviews),
            "requests" to JsonArray(requests),
            "names" to names,
            "jobs" to JsonArray(overtimeJobRows(jobs)),
        ))) ?: return unavailable
        val total = engine.formatOverviewHours(engine.overtimeLinesTotal(lines) ?: return unavailable) ?: return unavailable
        val hasLineManager = engine.hasActiveLineManager(person, b.users) ?: return unavailable
        val bookingById = bookings.associateBy { it.text("id")?.lowercase() }

        // Who may change what (iOS `editMode` / `canDecide`): the person's own lines on their own page only.
        val modes = if (page.mine) {
            val until = engine.overtimeEditableUntil(b.organization, b.today) ?: return unavailable
            val jobsById = jobs.associateBy { it.text("id")?.lowercase() }
            lines.map { line ->
                val state = line.text("state")
                if (state == "cancelled" || state == "deleted") return@map NONE
                val jobId = line.text("jobId")
                val ref = if (line.text("collection") == "managerSiteBookings") mapOf(
                    "collection" to JsonPrimitive("managerSiteBookings"),
                    "dayKey" to (line["dayKey"] ?: JsonNull),
                    "userId" to JsonPrimitive(page.personId),
                    "locationType" to JsonPrimitive(if (jobId == null) "office" else "project"),
                    "locationId" to (jobId?.let(::JsonPrimitive) ?: JsonNull),
                ) else mapOf(
                    "collection" to (line["collection"] ?: JsonNull),
                    "dayKey" to (line["dayKey"] ?: JsonNull),
                    "projectId" to (jobId?.let(::JsonPrimitive) ?: JsonNull),
                )
                engine.canEditOwnBookingOvertime(JsonObject(mapOf(
                    "viewer" to viewer,
                    "isPaye" to JsonPrimitive(true),
                    "booking" to JsonObject(ref),
                    "job" to (jobId?.lowercase()?.let(jobsById::get) ?: JsonNull),
                    "managers" to JsonArray(managers),
                    "todayKey" to JsonPrimitive(b.today),
                    "editableUntilKey" to JsonPrimitive(until),
                    "person" to person,
                    "roster" to JsonArray(b.users),
                ))) ?: return unavailable
            }
        } else lines.map { NONE }
        val details = engine.overtimeLineDetailTexts(lines) ?: return unavailable
        val parts = engine.overtimePartLines(lines.map { it["figures"] }) ?: return unavailable
        val items = lines.mapIndexed { i, line -> OvertimeLineItem(line, line.text("bookingId")?.lowercase()?.let(bookingById::get), modes[i], details[i], parts[i]) }

        // Not only those a line names: a request whose bookings were all deleted has no line, and still has to be answered.
        val pendingRequests = engine.overtimePendingRequests(requests, page.rangeStart to page.rangeEnd) ?: return unavailable
        val canDecide = if (page.mine) false else engine.canDecideOvertimeRequest(session.user, person, b.users) ?: return unavailable
        val cards = pendingRequests.map { request -> card(request, bookingById, ids, b.organization) ?: return unavailable }

        // Saved reports of exactly this range (iOS `rangeReports`).
        val rangeReports = pay.madeBy(b, reports.filter { it.text("rangeStart") == page.rangeStart && it.text("rangeEnd") == page.rangeEnd }) ?: return unavailable
        val copy = engine.payePagesCopy() ?: return unavailable
        return PayLoad.Ready(
            Unchecked(page.copy(
                lines = items,
                jobs = directJobs(items, jobs),
                bookings = bookings,
                personIds = ids,
                organization = b.organization,
                totalText = "${total}h",
                totalLabel = totalLabel,
                emptyMessage = empty,
                requests = requests,
                pending = cards,
                canDecide = canDecide,
                hasLineManager = hasLineManager,
                person = person,
                roster = b.users,
                timeZone = zone,
                reportsTitle = copy.savedReportsForRange,
                reportChecking = copy.savedReportChecking,
                reportsUnchecked = copy.savedReportsUnchecked,
                evidence = ReportEvidence(
                    pay.reportReads(b, basis, page.personId, ids, labourRows, siteRows, rows[2], rows[3]), ids, bookings, reviews, requests,
                    b.organization.takeIf { it.isNotEmpty() },
                ),
                // The bookings, requests and reviews the lines come from; a saved report that failed shows none, as on the iPhone.
                incomplete = (rows.drop(2).take(2) + labourRows + siteRows).any { it.failedSources > 0 },
            ), rangeReports, copy),
            offline = b.offline || offline,
            // No line is "no overtime" only once the bookings were read (known issue 1410). Other pages keep some days of theirs
            // here, so some bookings on this phone are not all of them (row 1763).
            unread = if (items.isEmpty()) missingNotReadAmong(labourRows, siteRows) else null,
        )
    }

    /** The page with its saved reports checked against what it holds (`overtimeReportCheck`), each with the rows of its PDF. */
    internal suspend fun checked(load: PayLoad<Unchecked>): PayLoad<OvertimePage> {
        val (page, reports, copy) = when (load) {
            PayLoad.Loading -> return PayLoad.Loading
            PayLoad.RulesUnavailable -> return PayLoad.RulesUnavailable
            is PayLoad.Ready -> load.value
        }
        val checks = engine.savedReportChecks(reports.map { it.report }, page.evidence, zone) ?: return PayLoad.RulesUnavailable
        val saved = reports.zip(checks) { stored, check ->
            val rows = engine.checkedReportRows(stored, check, page.evidence, zone, nowMs()) ?: return PayLoad.RulesUnavailable
            OvertimeSavedReport(stored.report.text("id").orEmpty(), stored.report, rows, check, pay.generatedText(stored.report, rows, copy))
        }
        return PayLoad.Ready(page.copy(reports = saved, stillReading = page.evidence.reads.reading), load.offline, load.unread)
    }

    /** A pending request's open lines (not applied or dropped by an earlier Return), as iOS `requestReviewCard`. */
    private suspend fun card(request: JsonObject, bookingById: Map<String?, JsonObject>, ids: List<String>, organization: JsonObject): OvertimeRequestCard? {
        val done = (texts(request["appliedBookingIds"]) + texts(request["droppedBookingIds"])).map { it.lowercase() }.toSet()
        val all = (request["lines"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val withBooking = all.map { it to it.text("bookingId")?.lowercase()?.let(bookingById::get) }
        val present = withBooking.mapNotNull { it.second }
        val theirs = engine.overtimeBookingsAreTheirs(present, ids) ?: return null
        val stale = engine.overtimeLinesStale(withBooking.filter { it.second != null }.map { (line, booking) -> line.text("fingerprint").orEmpty() to booking })
            ?: return null
        val asks = engine.overtimeRequestLineTexts(all) ?: return null
        // Only of their own bookings, as on the website: a line that is left out has no overtime to list.
        val listed = withBooking.mapNotNull { (line, booking) -> booking?.let { line to it } }.filterIndexed { i, _ -> theirs[i] }
        val parts = (engine.overtimeRequestPartLines(listed, organization, zone) ?: return null).iterator()
        var k = 0
        val items = withBooking.mapIndexed { i, (line, booking) ->
            if (booking == null) OvertimeRequestLineItem(line, null, theirs = false, stale = false, text = asks[i])
            else OvertimeRequestLineItem(line, booking, theirs[k], stale[k], asks[i], if (theirs[k]) parts.next() else emptyList()).also { k++ }
        }
        val skip = items.filter { it.booking == null || !it.theirs }.map { it.bookingId }
        val start = request.text("rangeStart").orEmpty()
        val end = request.text("rangeEnd").orEmpty()
        val range = pay.rangeTitle(start, end) ?: return null
        val title = engine.overtimeRequestTitle(start, end) ?: return null
        return OvertimeRequestCard(request, range, items.filter { it.bookingId.lowercase() !in done }, skip, title)
    }

    private fun directJobs(items: List<OvertimeLineItem>, jobs: List<JsonObject>): List<JsonObject> {
        val ids = items.filter { it.mode == DIRECT }.mapNotNull { it.line.text("jobId")?.lowercase() }.toSet()
        return if (ids.isEmpty()) emptyList() else jobs.filter { it.text("id")?.lowercase() in ids }
    }

    private fun texts(value: JsonElement?): List<String> =
        (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

    companion object {
        const val REQUEST = "request"
        const val DIRECT = "direct"
        const val NONE = "none"
    }
}

/**
 * How the two overtime notices name a person (`requesterName`, `deciderName`): `rosterPersonName`, else the email. Null
 * without an answer. A saved report's names are `personSignatureName`, which is not the rule for a notice (RULEBOOK §13
 * names people with `noticePersonName`; known issue #72 (3)).
 */
internal suspend fun overtimePersonName(engine: RulebookEngine, user: JsonObject): String? {
    val name = engine.rosterPersonName(user) ?: return null
    return name.ifBlank { user.text("email").orEmpty() }
}
