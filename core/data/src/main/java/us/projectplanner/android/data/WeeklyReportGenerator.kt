package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.DayKeyRange
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.canOpenWeeklyReport
import us.projectplanner.android.rulebook.catalogueOperativeSubjects
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.memberNamesCollection
import us.projectplanner.android.rulebook.employmentTypeChangeUnread
import us.projectplanner.android.rulebook.parseFormerPeople
import us.projectplanner.android.rulebook.parseMemberNames
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parsePayProfiles
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.payProfileReadPlan
import us.projectplanner.android.rulebook.payRunsOverlapping
import us.projectplanner.android.rulebook.personPayProfileIdsEach
import us.projectplanner.android.rulebook.recordDatesOffCalendar
import us.projectplanner.android.rulebook.reportReadsCheck
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.weeklyReportOrganization
import us.projectplanner.android.rulebook.weeklyReportPersonName
import us.projectplanner.android.rulebook.weeklyReportTimesheetReads
import us.projectplanner.android.rulebook.weeklyReportUnreadNames
import us.projectplanner.android.rulebook.weeklyReportUnreadNotice
import us.projectplanner.android.rulebook.weeklyReportWords
import us.projectplanner.android.rulebook.withMemberNames

/** What the app already holds live of the report's lists. */
class WeeklyReportLists(
    /** The open organisation's document ([ScheduleSources.organizationDocument]). */
    val organization: Flow<Live>,
    /** The stored `users` documents that name the organisation; [AnchoredPeople] gives the rest of the roster. */
    val users: Flow<PlannedRows>,
    /** The Operatives list, its documents kept as stored. */
    val operatives: Flow<Live>,
    val bookings: Flow<Live?>,
    val managerBookings: Flow<Live?>,
    val subcontractorBookings: Flow<Live?>,
    val subcontractors: Flow<Live>,
    val jobs: Flow<Live?>,
    val leave: Flow<Live?>,
    /** [OrganizationData.downloadStartUnanswered]. */
    val downloadStartUnanswered: Flow<Boolean>,
) {
    constructor(sources: ScheduleSources, listener: PlannedListener, organizationId: String) : this(
        organization = sources.organizationDocument,
        users = listener.listenUsers(organizationId),
        operatives = sources.org.operatives,
        bookings = sources.org.bookings,
        managerBookings = sources.org.managerBookings,
        subcontractorBookings = sources.org.subcontractorBookings,
        subcontractors = sources.org.subcontractors,
        jobs = sources.org.jobs,
        leave = sources.org.leave,
        downloadStartUnanswered = sources.org.downloadStartUnanswered,
    )
}

/**
 * Generate Report (parity A35, RULEBOOK §7): gathers what the report is worked out from, as web's
 * `WeeklyReportScreen.handleGenerateReport` and `loadWeeklyReportInputs` do, and hands it to [WeeklyReportBuilder].
 *
 * Every list must be the server's whole answer. One that is still the phone's copy, or was refused, stops the report
 * after [waitMs]: a report never leaves out a figure without saying so. Whose timesheets are read is
 * `weeklyReportTimesheetReads`. Whether the company's settings, bookings, jobs, operatives, sub contractors, leave, bank
 * holidays, pay-rate history, approved clashes, people and timesheets that were read are enough is `reportReadsCheck`,
 * which names what is missing (the list of people itself has no sentence: `WEEKLY_REPORT_GENERATE_FAILED_MESSAGE`). Somebody the server
 * refuses is left out and named in the report ([unreadInput], `weeklyReportUnreadNotice`). Bookings are loaded from the
 * first pay run that touches the range ([needDays]), so a signed sheet is checked against its whole run. Two reads never
 * stop it, as on web and iPhone: the names of deleted people (P621) and this company's own names for its people ([named]).
 * Writes nothing.
 *
 * @param holidays the bank holidays of some years for an organisation's document, asked for now ([BankHolidays]).
 * @param needDays asks the booking download to hold these organisation days (`SessionDataViewModel.need`).
 * @param reads one-off reads from the server.
 */
class WeeklyReportGenerator(
    private val engine: RulebookEngine,
    private val lists: WeeklyReportLists,
    private val reads: UserDeleteReads,
    private val holidays: BankHolidaysNow,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val session: Session,
    private val needDays: (List<String>) -> Unit,
    private val waitMs: suspend () -> Long,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val zone = session.timeZone
    private val orgId = session.organizationId
    private val builder = WeeklyReportBuilder(engine, zone)

    /** Ends the gathering: there is no report, and this is why. */
    private class Stop(val result: WeeklyReportResult) : Exception()

    private fun rules(): Nothing = throw Stop(WeeklyReportResult.RulesUnavailable)

    /** Something could not be read: `WEEKLY_REPORT_GENERATE_FAILED_MESSAGE` (web `handleGenerateReport`). */
    private suspend fun notRead(): Nothing =
        throw Stop(engine.weeklyReportWords(WeeklyReportWords.GenerateFailed)?.let(WeeklyReportResult::Stopped) ?: WeeklyReportResult.RulesUnavailable)

    suspend fun generate(startDayKey: String, endDayKey: String): WeeklyReportResult = try {
        when (engine.canOpenWeeklyReport(session.userDocument)) {
            null -> WeeklyReportResult.RulesUnavailable
            false -> WeeklyReportResult.Locked
            true -> gathered(DayKeyRange(startDayKey, endDayKey))
        }
    } catch (stop: Stop) {
        stop.result
    } finally {
        needDays(emptyList())
    }

    private suspend fun gathered(range: DayKeyRange): WeeklyReportResult = coroutineScope {
        val wait = waitMs()
        val now = nowMs()
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))

        // Without its settings nothing else can be worked out: said at once.
        val document = wholeOrNull(wait, lists.organization)?.items?.firstOrNull()
            ?: throw Stop(engine.reportReadsCheck(settingsFailed = true)?.message?.let(WeeklyReportResult::Stopped) ?: WeeklyReportResult.RulesUnavailable)
        val organization = engine.weeklyReportOrganization(document, now) ?: rules()
        val invoicing = organization["invoicing"] as? JsonObject ?: rules()
        val runs = engine.payRunsOverlapping(range, invoicing, zone) ?: rules()
        val from = runs.firstOrNull()?.startDayKey ?: rules()
        needDays(listOf(from, range.endDayKey).distinct())

        // Everything held by the app, each whole and from the server, at once.
        val bookings = async { covering(wait, lists.bookings, from).forFigures("bookings") }
        val managerBookings = async { covering(wait, lists.managerBookings, from).forFigures("managerSiteBookings") }
        val subcontractorBookings = async { covering(wait, lists.subcontractorBookings, from).forFigures("subcontractorBookings") }
        val subcontractors = async { wholeOrNull(wait, lists.subcontractors) }
        val jobs = async { wholeOrNull(wait, lists.jobs) }
        val leave = async { wholeOrNull(wait, lists.leave).forFigures("holidayBookings") }
        val operatives = async { wholeOrNull(wait, lists.operatives) }
        val users = async { stored(wait, lists.users) }
        val bankHolidays = async { bankHolidays(wait, document, range) }
        val memberNames = async { reads.collection(orgId, engine.memberNamesCollection() ?: rules()) }
        val roster = roster(users.await(), document)
        val unread = async { readUnreadPeople(reads, orgId, roster.unread) }
        val people = named(people(wait, roster.documents, operatives.await()?.stored.orEmpty(), document, viewer), memberNames.await())

        val timesheetUsers = builder.timesheetUsers(people) ?: rules()
        val wanted = engine.weeklyReportTimesheetReads(JsonObject(mapOf(
            "users" to JsonArray(timesheetUsers),
            "range" to JsonObject(mapOf("startDayKey" to JsonPrimitive(range.startDayKey), "endDayKey" to JsonPrimitive(range.endDayKey))),
            "invoicing" to invoicing,
            "timeZone" to JsonPrimitive(zone),
        ))) ?: rules()
        val timesheets = async { readTimesheetsOf(engine, reads, orgId, wanted) ?: rules() }
        val history = async {
            val collection = engine.textConstant("PAY_RATE_HISTORY_COLLECTION") ?: rules()
            reads.collection(orgId, collection)?.takeUnless { engine.recordDatesOffCalendar(collection, it) ?: rules() }
        }
        val formerPeople = async { reads.collection(orgId, engine.textConstant("DELETED_PEOPLE_COLLECTION") ?: rules()) }
        val approvals = async { readClashApprovals(engine, reads, orgId, zone) }

        val sheets = timesheets.await()
        val usersById = people.users.associateBy { it.text("id") }
        val decisions = approvals.await()
        if (decisions is ReportClashDecisions.RulesUnavailable) rules()
        // Null: the server did not give them whole in time, so all there is of them is the phone's own copy. Nothing worked
        // out above without the operatives is used: the check below stops the report.
        val labour = bookings.await()
        val site = managerBookings.await()
        val firms = subcontractorBookings.await()
        val work = jobs.await()
        val off = leave.await()
        val catalogue = operatives.await()
        val firmNames = subcontractors.await()
        val holidays = bankHolidays.await()
        val missing = unread.await().takeIf { it.isNotEmpty() }?.let { unreadInput(it, people, memberNames.await(), formerPeople.await(), labour, site, off, range) }
        // Whose change of employment type has no day: which pay counts is not known (web `employmentTypeUnreadNames`).
        val noPayType = engine.employmentTypeChangeUnread(people.users) ?: rules()
        val check = engine.reportReadsCheck(
            timesheetsFailedNames = sheets.failedPersonIds.map { engine.weeklyReportPersonName(usersById[it], null) ?: rules() },
            payRateHistoryFailed = history.await() == null,
            clashApprovalsFailed = decisions is ReportClashDecisions.Failed,
            bookingsFailed = listOf(labour, site, firms, work).any { it == null },
            operativesFailed = catalogue == null,
            subcontractorsFailed = firmNames == null,
            leaveFailed = off == null,
            bankHolidaysFailed = holidays == null,
            payFailedNames = missing?.let { engine.weeklyReportUnreadNames(it) ?: rules() }.orEmpty() +
                people.users.filterIndexed { i, _ -> noPayType[i] }.map { engine.weeklyReportPersonName(it, null) ?: rules() },
        ) ?: rules()
        if (!check.ready) throw Stop(check.message?.let(WeeklyReportResult::Stopped) ?: WeeklyReportResult.RulesUnavailable)
        if (labour == null || site == null || firms == null || work == null || catalogue == null || firmNames == null || off == null || holidays == null) notRead()

        builder.build(
            range,
            WeeklyReportSources(
                viewer = viewer,
                people = people,
                organization = organization,
                bookings = labour.items,
                managerBookings = site.items,
                subcontractorBookings = firms.items,
                bookingsCoverFromDayKey = listOf(labour, site).maxOf { coveredFrom(it) ?: rules() },
                subcontractors = firmNames.items,
                jobs = work.items,
                leave = off.items,
                bankHolidayDayKeys = holidays,
                // Not read: a deleted person's leave loses "Former: …", as on web (`loadFormerPeople`) and iPhone (P621).
                formerPeople = formerPeople.await().orEmpty(),
                timesheets = sheets.documents,
                payRateHistory = history.await() ?: notRead(),
                decisions = (decisions as? ReportClashDecisions.Read)?.decisions ?: notRead(),
                unreadNotice = missing?.let { engine.weeklyReportUnreadNotice(it) ?: rules() }?.value,
            ),
            now,
        )
    }

    /** The list once the server has given all of it, or null when it does not in time. */
    private suspend fun wholeOrNull(wait: Long, list: Flow<Live?>): Live.Rows? {
        val answer = withTimeoutOrNull(wait) {
            list.firstOrNull { it is Live.RulesUnavailable || (it is Live.Rows && !it.fromCache && it.failedSources == 0) }
        }
        return when (answer) {
            is Live.Rows -> answer
            Live.RulesUnavailable -> rules()
            null -> null
        }
    }

    /** Not read when one of its records has a stored date no calendar has: it may be in the period or not (RULEBOOK §7, 1.190.0). */
    private suspend fun Live.Rows?.forFigures(collection: String): Live.Rows? =
        this?.takeUnless { engine.recordDatesOffCalendar(collection, it.stored) ?: rules() }

    /** A booking list whose download holds every day from [from] on, or null when the server does not give it in time. */
    private suspend fun covering(wait: Long, list: Flow<Live?>, from: String): Live.Rows? {
        val answer = withTimeoutOrNull(wait) {
            combine(list, lists.downloadStartUnanswered) { rows, unanswered -> rows to unanswered }.firstOrNull { (rows, unanswered) ->
                unanswered || rows is Live.RulesUnavailable ||
                    (rows is Live.Rows && !rows.fromCache && rows.failedSources == 0 && (coveredFrom(rows)?.let { it <= from } ?: false))
            }
        } ?: return null
        val rows = answer.first as? Live.Rows
        if (answer.second || rows == null) rules()
        return rows
    }

    /** The first organisation day a booking list holds whole: '' for every day; null while its download is not known. */
    private suspend fun coveredFrom(rows: Live.Rows): String? {
        val window = rows.window ?: return null
        val fromMs = window.fromMs ?: return ""
        return engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(fromMs), zone)
    }

    private suspend fun stored(wait: Long, rows: Flow<PlannedRows>): List<StoredDocument> =
        withTimeoutOrNull(wait) { rows.firstOrNull { !it.fromCache && it.failedSources == 0 } }?.documents ?: notRead()

    /**
     * Everyone on the company's roster: the [listed] documents and the people who are always on it though their document
     * names another company ([AnchoredPeople]), with who of those could not be read.
     */
    private suspend fun roster(listed: List<StoredDocument>, organization: JsonObject): AnchoredPeopleFound {
        val rows = listed.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val found = AnchoredPeople(engine, reads, orgId).readEach(rows, organization, session.uid) ?: rules()
        return AnchoredPeopleFound(listed + found.documents, found.unread)
    }

    /**
     * What the two rules about [unread] people read (web `loadWeeklyReportInputs`): whether something of theirs is in the
     * period, and this company's name for them. Lists that did not load are given empty: they stop the report themselves.
     */
    private suspend fun unreadInput(
        unread: List<JsonObject>, people: WeeklyReportPeople, memberNames: List<StoredDocument>?, formerPeople: List<StoredDocument>?,
        labour: Live.Rows?, site: Live.Rows?, leave: Live.Rows?, range: DayKeyRange,
    ): JsonObject {
        fun rows(list: Live.Rows?) = JsonArray(list?.items.orEmpty().map(OwnTimesheetLabour::withInstants))
        return JsonObject(mapOf(
            "unread" to JsonArray(unread),
            "users" to JsonArray(people.users),
            "operatives" to JsonArray(people.operatives),
            "formerPeople" to JsonArray(engine.parseFormerPeople(formerPeople.orEmpty()) ?: rules()),
            "memberNames" to (engine.parseMemberNames(memberNames.orEmpty()) ?: rules()),
            "bookings" to rows(labour),
            "managerSiteBookings" to rows(site),
            "leave" to JsonArray(leave?.items.orEmpty()),
            "range" to JsonObject(mapOf("startDayKey" to JsonPrimitive(range.startDayKey), "endDayKey" to JsonPrimitive(range.endDayKey))),
            "timeZone" to JsonPrimitive(zone),
        ))
    }

    /**
     * [people] as this company names them (RULEBOOK §11 "Names per organisation", `applyMemberNames` over the folded roster,
     * as `rosterMembersForOrganization`), so the report prints the name every other page shows. Somebody with no entry, and
     * everybody while the entries cannot be read ([entries] null), keeps the name on their users document. iOS:
     * `MemberNameOverlay` over `UserStore.organizationUsers`, which `WeeklyReportView` prints from.
     */
    private suspend fun named(people: WeeklyReportPeople, entries: List<StoredDocument>?): WeeklyReportPeople {
        if (entries.isNullOrEmpty()) return people
        return WeeklyReportPeople(engine.withMemberNames(people.users, entries) ?: rules(), people.operatives, people.userIdAliases, people.visitors)
    }

    /**
     * The region's bank holidays of the range's years, so one inside a week of leave is not counted as leave. Null when a
     * year failed, or is still loading when the wait ends. A country with no list has none (`bankHolidayServiceAnswer`).
     */
    private suspend fun bankHolidays(wait: Long, organization: JsonObject, range: DayKeyRange): List<String>? {
        val years = (range.startDayKey.take(4).toInt()..range.endDayKey.take(4).toInt()).toSet()
        var latest = BankHolidayYears()
        withTimeoutOrNull(wait) {
            holidays.watchNow(organization, years).onEach { latest = it }.firstOrNull { it.rulesUnavailable || it.status(years) != HolidayStatus.Loading }
        }
        if (latest.rulesUnavailable) rules()
        return latest.dayKeys.takeIf { latest.status(years) == HolidayStatus.Loaded }
    }

    /**
     * The people with their own pay. The `privatePay` switch must be the server's answer; while it is on, every pay
     * profile is read whole (`payProfileReadPlan` is `all` for everyone this page opens for). While it is off only the
     * people whose own company is another one have theirs here on a profile (RULEBOOK §8, 1.189.0; web `companyPayProfileOf`),
     * and only theirs are read ([visitorsPay]). Anything less is "the pay could not be read", never a rate from a document
     * without its pay, nor "Rate not set".
     */
    private suspend fun people(
        wait: Long, users: List<StoredDocument>, operatives: List<StoredDocument>, organization: JsonObject, viewer: JsonObject,
    ): WeeklyReportPeople {
        val config = withTimeoutOrNull(wait) { platformConfig.firstOrNull { !it.failed && !it.fromCache } } ?: throw Stop(builder.payFailed(viewer))
        val privatePay = engine.securitySwitchOn(config.config, orgId, "privatePay") ?: rules()
        val visitors = builder.visitors(users, orgId) ?: rules()
        suspend fun paid(profiles: Map<String, JsonObject>?) = builder.people(users, operatives, profiles, organization, orgId, visitors, privatePay) ?: rules()
        if (!privatePay) return paid(if (visitors.isEmpty()) null else visitorsPay(users.filter { it.id in visitors }, viewer))
        val asStored = paid(null)
        val subjects = asStored.users + (engine.catalogueOperativeSubjects(asStored.operatives, asStored.users) ?: rules())
        val plan = engine.payProfileReadPlan(viewer, subjects, asStored.users) ?: rules()
        if (plan.text("kind") != "all") throw Stop(builder.payFailed(viewer))
        val documents = reads.collection(orgId, engine.textConstant("PAY_PROFILES_COLLECTION") ?: rules()) ?: throw Stop(builder.payFailed(viewer))
        return paid((engine.parsePayProfiles(documents) ?: rules()).associateBy { it.text("subjectId").orEmpty() })
    }

    /**
     * This company's pay profiles of the [people] who have one, by `subjectId`: each under their own id, else under a login id
     * they had before (`personPayProfileIds`, in its order), read one by one. One that was refused or did not arrive ends the
     * report; a former id the server refuses holds none, as on web (`payProfileReadFailures`).
     */
    private suspend fun visitorsPay(people: List<StoredDocument>, viewer: JsonObject): Map<String, JsonObject> = coroutineScope {
        val ids = engine.personPayProfileIdsEach(people.map {
            JsonObject(mapOf("id" to JsonPrimitive(it.id), "formerUserIds" to (it.data["formerUserIds"] ?: JsonArray(emptyList()))))
        }) ?: rules()
        people.mapIndexed { i, person -> async { payProfileOf(person.id, ids[i], viewer) } }.awaitAll().filterNotNull().associateBy { it.text("subjectId").orEmpty() }
    }

    private suspend fun payProfileOf(own: String, ids: List<String>, viewer: JsonObject): JsonObject? {
        for (id in ids) when (val read = reads.document(engine.payProfilePath(orgId, id) ?: rules())) {
            is ServerRead.Found -> read.value?.let { return engine.parsePayProfileDocument(id, it) ?: rules() }
            is ServerRead.Failed -> if (id == own || !read.refused) throw Stop(builder.payFailed(viewer))
        }
        return null
    }
}
