package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.DayKeyRange
import us.projectplanner.android.rulebook.ListedSheet
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.overtimePersonIds
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDaysEach
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMaps
import us.projectplanner.android.rulebook.timesheetLoadedSheetsForList
import us.projectplanner.android.rulebook.timesheetPaymentRunPeriodsFromWindow
import us.projectplanner.android.rulebook.timesheetPayrollLinesEach
import us.projectplanner.android.rulebook.timesheetRowFigureLines
import us.projectplanner.android.rulebook.timesheetTotalsEach
import java.time.Instant

/** The company's bookings and pay as the rows of User / Operative timesheets need them. */
internal sealed interface TeamBookings {
    /**
     * Whose pay is not known here, so nothing is worked out for them: this viewer has not been given it
     * ([RosterPayProfiles.Read.answered]), or their change of employment type has no day any calendar has ([payTypeUnread]).
     */
    val payUnread: Set<String> get() = emptySet()

    /** Nobody's pay is known: it, or whether it is private, is still being read or could not be read as a whole (web `payProfilesStatusFor`). */
    val everyPayUnread: Boolean get() = false

    fun payUnreadOf(personId: String) = everyPayUnread || personId in payUnread

    data object RulesUnavailable : TeamBookings {
        override val everyPayUnread get() = true
    }

    /** Not here yet; [failed]: a read failed, so the rows stay without what they need them for and the page says "Last updated". */
    data class Waiting(val failed: Boolean, override val payUnread: Set<String> = emptySet(), override val everyPayUnread: Boolean = false) : TeamBookings

    data class Ready(
        val labour: List<JsonObject>,
        val site: List<JsonObject>,
        val jobs: List<JsonObject>,
        /** Everyone on the roster (`PayrunSnapshotBuilder.people`), and the pay profiles while `privatePay` is on. */
        val people: List<JsonObject>,
        val profiles: Map<String, JsonObject>?,
        /** The first organisation day the bookings hold: `""` for every day. */
        val from: String,
        /** The server gave them; only then can they say that a signed sheet's bookings changed. */
        val answered: Boolean,
        override val payUnread: Set<String> = emptySet(),
    ) : TeamBookings {
        /**
         * [members] with the employment their pay profile holds while `privatePay` is on: without it a PAYE person reads as
         * self-employed and their sheets are listed (iOS and web lay the roster's pay over first).
         */
        fun withEmployment(members: List<JsonObject>): List<JsonObject> {
            if (profiles == null) return members
            val paid = people.associateBy { it.text("id") }
            return members.map { member -> JsonObject(member + paid[member.text("id")].orEmpty().filterKeys(EMPLOYMENT::contains)) }
        }
    }
}

/** One stored sheet of the lists: its document, the pay run it covers and the person it is of. */
internal data class TeamSheet(val documentId: String, val data: JsonObject, val start: String, val end: String, val personId: String)

/**
 * What the rows of User / Operative timesheets say beside their list (parity A66; iOS `OperativeTimesheetsView`
 * `operativeSummary`, `statusPillCore` and `SignedTimesheetChangeContext.queueChange`):
 *
 * - whether a signed sheet's bookings changed ([changes]): `payrunSnapshotBookingChanges`, the rulebook's one call for many
 *   stored sheets, over the last six pay runs only, "the same on every screen and both apps" (RULEBOOK §8). An older sheet
 *   gets none: `userTimesheetQueue` then reads its late extras itself;
 * - its figures ([figures]): `timesheetRowFigures` over `timesheetTotals` (`decided`) of `timesheetPayrollLines`. A pay run
 *   that starts before the loaded bookings has none, never "Hrs 0".
 *
 * With a stored date no calendar has (1.190.0) neither is worked out: in the bookings for nobody, in a person's change of
 * employment type for them, on a sheet (`datesUnread`) for that sheet's figures.
 * Somebody whose pay this viewer has not been given has neither: their pay type decides which days are on the sheet, so their
 * rows stay as they were before the pay was read.
 *
 * Reads and shapes only; null means the engine had no answer.
 */
internal class TeamTimesheetFacts(
    private val engine: RulebookEngine, private val org: OrganizationData, private val session: Session, listener: PlannedListener,
) {
    private val zone = session.timeZone
    private val builder = PayrunSnapshotBuilder(engine, zone)
    private val figureReads = FigureReads(engine)
    private val ownPay = OwnPayProfile(engine, listener, session.organizationId)

    private data class Pay(val profiles: RosterPayProfiles, val unread: Set<String> = emptySet())

    /** Everyone on the roster ([TeamBookings.Ready.people]) and whose change of employment type has no readable day. */
    private data class People(val rows: List<JsonObject>, val noPayType: Set<String>)

    /** The company's live bookings and jobs ([OrganizationData]) with everyone's pay, from [profiles]. Waits first. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun reads(b: PayData.Base, profiles: Flow<RosterPayProfiles>): Flow<TeamBookings> {
        val roster = profiles.distinctUntilChanged().flatMapLatest { known(b, it) }.distinctUntilChanged().mapLatest { it to people(b, it.profiles) }
        return combine(org.bookings, org.managerBookings, org.jobs, roster) { labour, site, jobs, (pay, people) -> ready(listOf(labour, site, jobs), pay, people) }
            .onStart { emit(TeamBookings.Waiting(failed = false, everyPayUnread = true)) }
            .distinctUntilChanged()
    }

    /**
     * [profiles] with the people whose pay it does not hold for this viewer. The plan asks for everybody under the id they have
     * now, so somebody with no profile there and a login id from before has theirs looked for under that one ([OwnPayProfile]).
     * With private pay off (`kept`) the only people asked for are those whose own company is another one: a read of theirs that
     * failed among the others is not tried again there, so each is asked for alone and has their figures once it answers.
     */
    private suspend fun known(b: PayData.Base, profiles: RosterPayProfiles): Flow<Pay> {
        val read = profiles as? RosterPayProfiles.Read
        val answered = read?.answered ?: return flowOf(Pay(profiles))
        val (asked, unread) = b.users.filter { it.text("id") !in read.bySubject && !read.offFor(it.text("id")) }.partition { it.text("id") in answered }
        // Only whom the viewer's plan names: a line manager is never the one to ask for anybody else's pay.
        val again = unread.filter { it.text("id") in read.planned }
        val refused = (unread - again.toSet()).mapNotNullTo(HashSet()) { it.text("id") }
        val alone = again + asked.filter { !(it["formerUserIds"] as? JsonArray).isNullOrEmpty() }
        if (alone.isEmpty()) return flowOf(Pay(read, refused))
        return combine(alone.map { ownPay.read(it, read) }) { pays ->
            if (pays.any { it == null }) return@combine Pay(RosterPayProfiles.RulesUnavailable)
            val found = pays.mapNotNull { it?.profile }.associateBy { it.text("subjectId").orEmpty() }
            Pay(read.copy(bySubject = read.bySubject + found), refused + alone.filterIndexed { i, _ -> pays[i]?.loaded != true }.mapNotNull { it.text("id") })
        }
    }

    private suspend fun people(b: PayData.Base, pay: RosterPayProfiles): People? {
        val bySubject = when (pay) {
            RosterPayProfiles.Off -> null
            is RosterPayProfiles.Read -> pay.bySubject
            else -> return null
        }
        val rows = builder.people(b.users, bySubject, session.organizationId, b.organization.text("creatorUserId"), organizationAnnualLeaveDefaultsMap(b.organization)) ?: return null
        val unread = builder.payTypeUnread(b.users, bySubject) ?: return null
        return People(rows, b.users.filterIndexed { i, _ -> unread[i] }.mapNotNull { it.text("id") }.toSet())
    }

    private suspend fun ready(lists: List<Live?>, known: Pay, people: People?): TeamBookings {
        val pay = known.profiles
        if (pay == RosterPayProfiles.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return TeamBookings.RulesUnavailable
        val rows = lists.filterIsInstance<Live.Rows>()
        val payUnread = known.unread + people?.noPayType.orEmpty()
        fun waiting(failed: Boolean) = TeamBookings.Waiting(failed, payUnread, everyPayUnread = people == null)
        // Unread pay is never read as "no pay": a PAYE person's day would be on the sheet.
        val failed = pay is RosterPayProfiles.Unavailable || rows.any { it.failedSources > 0 }
        if (failed || rows.size < lists.size || pay is RosterPayProfiles.Loading || pay is RosterPayProfiles.SwitchLoading) return waiting(failed)
        val (labour, site, jobs) = rows
        if (figureReads.datesUnread("bookings" to labour, "managerSiteBookings" to site) ?: return TeamBookings.RulesUnavailable) return waiting(failed = true)
        val from = engine.bookingsHeldFrom(listOf(labour, site), zone) ?: return TeamBookings.RulesUnavailable
        return TeamBookings.Ready(
            labour.items, site.items, jobs.items, (people ?: return TeamBookings.RulesUnavailable).rows, (pay as? RosterPayProfiles.Read)?.bySubject,
            from = from.value ?: return waiting(failed = false),
            answered = rows.all { it.serverAnswered },
            payUnread = payUnread,
        )
    }

    /** The first day of the last six pay runs (`TIMESHEET_CHANGE_SCAN_RUNS`), whose sheets are checked for booking changes. */
    suspend fun scanFrom(b: PayData.Base): String? {
        val earlier = TeamTimesheetReads.earlierRuns(engine) ?: return null
        return engine.timesheetPaymentRunPeriodsFromWindow(b.invoicing, b.today, earlier, zone)?.minOfOrNull { it.first }
    }

    /** The booking change of each of [sheets] that has one, by document id. [scanFrom] is [scanFrom]'s answer. */
    suspend fun changes(b: PayData.Base, live: TeamBookings.Ready, sheets: List<TeamSheet>, scanFrom: String): Map<String, JsonObject>? {
        val recent = sheets.filter { it.start >= scanFrom && it.personId !in live.payUnread }
        if (!live.answered || recent.isEmpty()) return emptyMap()
        val answer = builder.bookingChanges(
            stored = recent.map { StoredDocument(it.documentId, it.data) }, people = live.people, profiles = live.profiles, organization = b.organization,
            invoicing = b.invoicing, labour = live.labour, site = live.site, jobs = live.jobs, operatives = b.operatives,
            todayKey = b.today, nowMs = now(b), bookingsLoadedFrom = maxOf(live.from, scanFrom),
        ) ?: return null
        return answer.sheets.mapNotNull { row -> (row["bookingsChange"] as? JsonObject)?.let { (row.text("documentId") ?: return null) to it } }.toMap()
    }

    /**
     * The figures line of each of [sheets] whose pay run the bookings hold ("Hrs 80 · OT 2 · PW £0.00 · Exp £0.00"), by
     * document id. A sheet whose lines the rules could not work out has none, and none has any until the server has answered
     * for the bookings: the phone's own copy may hold only some of them.
     */
    suspend fun figures(b: PayData.Base, live: TeamBookings.Ready, sheets: List<TeamSheet>, currency: String): Map<String, String>? {
        if (!live.answered) return emptyMap()
        val roster = (builder.withPay(live.people, live.profiles) ?: return null).associateBy { it.text("id") }
        val held = sheets.filter { it.personId !in live.payUnread }
            .mapNotNull { sheet -> roster[sheet.personId]?.takeIf { live.from <= sheet.start }?.let { sheet to OwnTimesheetLabour.timesheetPerson(it) } }
        if (held.isEmpty()) return emptyMap()
        val policyState = engine.parsePayrollTimePolicyState(b.organization, zone) ?: return null
        val labour = live.labour.groupBy { filed(it.text("operativeId")) }
        val site = live.site.groupBy { filed(it.text("userId")) }
        val emails = JsonArray(live.people.map { person -> JsonObject(listOf("id", "email").associateWith { person[it] ?: JsonNull }) })
        val operatives = JsonArray(b.operatives)
        val ids = held.map { it.second }.distinctBy { it.text("id") }.associate { person ->
            person.text("id") to (engine.overtimePersonIds(person, b.users, b.operatives) ?: return null)
        }
        val lines = engine.timesheetPayrollLinesEach(held.map { (sheet, person) ->
            val own = ids.getValue(sheet.personId).map(::filed).distinct()
            val booked = own.flatMap { labour[it].orEmpty() }
            val visits = own.flatMap { site[it].orEmpty() }
            val places = (booked.mapNotNull { it.text("projectId") } + visits.mapNotNull { it.text("locationId") }).toSet()
            JsonObject(mapOf(
                "person" to person,
                "roster" to emails,
                "bookings" to JsonArray(booked.map(OwnTimesheetLabour::withInstants)),
                "managerSiteBookings" to JsonArray(visits.map(OwnTimesheetLabour::withInstants)),
                "operatives" to operatives,
                "jobs" to JsonArray(live.jobs.filter { it.text("id") in places }.map { job -> JsonObject(listOf("id", "jobNumber", "siteName").associateWith { job[it] ?: JsonNull }) }),
                // Hours only: a list loads no rate history and prices nothing (RULEBOOK §8, 1.99.0).
                "payRateHistory" to JsonArray(emptyList()),
                "policyState" to policyState,
                "period" to JsonObject(mapOf("startDayKey" to JsonPrimitive(sheet.start), "endDayKey" to JsonPrimitive(sheet.end))),
                "timeZone" to JsonPrimitive(zone),
            ))
        }) ?: return null
        val loaded = engine.timesheetLoadedSheetsForList(held.map { (sheet, _) -> ListedSheet(sheet.documentId, sheet.data, ids.getValue(sheet.personId)) }, zone, now(b)) ?: return null
        val prints = engine.timesheetEntryFingerprintMaps(loaded.map { sheet ->
            listOf("priceWorkEntries", "expenseEntries").flatMap { (sheet[it] as? JsonArray).orEmpty() }.mapNotNull { it as? JsonObject }
        }) ?: return null
        val days = engine.timesheetDaysEach(held.map { (sheet, person) -> person to DayKeyRange(sheet.start, sheet.end) }, zone) ?: return null
        val worked = held.indices.filter { lines[it].flag("calculationFailed") != true && loaded[it].flag("datesUnread") != true }
        val totals = engine.timesheetTotalsEach(worked.map { i ->
            JsonObject(buildMap {
                put("sheet", loaded[i])
                put("payrollLines", lines[i]["lines"] ?: JsonArray(emptyList()))
                put("extrasMode", JsonPrimitive("decided"))
                put("timeZone", JsonPrimitive(zone))
                put("timesheetDays", days[i])
                if (prints[i].isNotEmpty()) put("entryFingerprints", prints[i])
            })
        }) ?: return null
        val texts = engine.timesheetRowFigureLines(totals, currency) ?: return null
        return worked.mapIndexed { n, i -> held[i].first.documentId to texts[n] }.toMap()
    }

    private fun now(b: PayData.Base) = Instant.parse(b.nowIso).toEpochMilli()

    /** The id a booking is filed under, as the rulebook compares ids: trimmed and in any letter case (as [ownsSheet]). */
    private fun filed(id: String?) = id?.trim()?.lowercase().orEmpty()
}
