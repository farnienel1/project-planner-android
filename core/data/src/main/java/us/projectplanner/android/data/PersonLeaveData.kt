package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isWeekendDayKeys
import us.projectplanner.android.rulebook.leaveDayKinds
import us.projectplanner.android.rulebook.leaveDaysInRange
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.text
import java.time.LocalDate
import java.time.YearMonth

/** One person's leave calendar, read only. */
sealed interface PersonLeaveState {
    data object Loading : PersonLeaveState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : PersonLeaveState

    /** `annualLeaveTeamPeople` doesn't list this person for the viewer (or the Team page is hidden): nothing is shown. */
    data object NotOnTeam : PersonLeaveState

    data class Ready(
        /** The person as `annualLeaveTeamPeople` listed them (a users row, or a catalogue operative with no account). */
        val person: JsonObject,
        /**
         * The leave report can be opened: a users account (the report is per account, as iOS `HolidayReportView(user:)`)
         * whose leave history `canViewAnnualLeaveAdjustments` lets the viewer see (as web `OperativeAnnualLeaveCalendar`).
         */
        val canOpenReport: Boolean,
        val todayKey: String,
        /** The month shown (`YYYY-MM`), counted from the organisation's today. */
        val monthKey: String,
        /** `leaveDayKind` over the person's records for each day of [monthKey], in order. */
        val dayKinds: Map<String, JsonObject>,
        /** `leaveRecordsForAccount`: the person's records, in the reader's order, with `leaveDaysInRange` days. */
        val records: List<LeaveRecordRow>,
        /** The region's bank holidays that have loaded (day key → name), for the calendar. */
        val bankHolidays: Map<String, String> = emptyMap(),
        /**
         * The bank holidays of the month shown and of the person's records: still loading (the page shows and is
         * counted again as they arrive, as iOS), loaded, or missing (counted without them, with a notice).
         */
        val bankHolidayStatus: HolidayStatus = HolidayStatus.Loaded,
        val fromCache: Boolean,
        val failedSources: Int,
        /** The days of [monthKey] the rulebook calls a weekend (`isWeekendDayKey`, organisation zone): shading only (#116). */
        val weekendDayKeys: Set<String> = emptySet(),
    ) : PersonLeaveState
}

/**
 * A Team person's leave calendar (iOS `OperativeAnnualLeaveCalendarView`), read only: the person's records under every id
 * they go by (`leaveRecordsForAccount`, as iOS `holidayStore.myBookings(account:)`), and the month's `leaveDayKind`.
 * Only a person `annualLeaveTeamPeople` lists for the viewer is shown ([LeaveTeam.openable]). Kotlin decides nothing.
 *
 * The region's bank holidays ([bankHolidays], `bankHolidaysForRegion` for the organisation document's region) are the
 * non-working days of `leaveDaysInRange` and `leaveDayKind`, for the years of the month shown and of the person's
 * records. As iOS `OperativeAnnualLeaveCalendarView` (which counts with `OrganizationBankHolidays.dayKeys` as loaded and
 * redraws when `BankHolidayService` publishes), the page never waits for Nager.Date: it is counted again as each year
 * arrives, and says so when one could not be loaded (known issue #95).
 *
 * Not here: the balance hero (known issue #15), adjustments and the day panel's book / change / approve / remove
 * (writes), and iOS's Swift-only status split and "Upcoming" filter (proposal P20).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonLeaveData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    bankHolidays: BankHolidays,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private val organizationDocument: Flow<JsonObject?> = listener.listenOrganization(session.organizationId)
        .map { rows -> rows.documents.firstOrNull()?.data }
        .distinctUntilChanged()

    /** The calendar years whose bank holidays the page has asked for (the months shown and the person's records). */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** The region's bank holidays, loaded on their own (as Annual leave's): the page never waits for Nager.Date. */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays
        .watch(organizationDocument, holidayYears)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), BankHolidayYears())

    fun state(personId: String, monthOffset: Int): Flow<PersonLeaveState> {
        val sources: List<Flow<Any?>> = listOf(org.viewer, org.users, org.operatives, org.leave, holidays, midnight)
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(personId, monthOffset, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(personId: String, monthOffset: Int, values: List<Any?>): PersonLeaveState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 4).map { it as Live? }
        val holidays = values[4] as BankHolidayYears
        val now = values[5] as Long
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || holidays.rulesUnavailable) return PersonLeaveState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return PersonLeaveState.Loading
        val (users, operatives, leave) = lists.map { it as Live.Rows }
        val zone = session.timeZone
        val unavailable = PersonLeaveState.RulesUnavailable

        val team = LeaveTeam.of(engine, session, viewer.viewer, users.items, operatives.items) ?: return unavailable
        val person = team.openable.firstOrNull { it.text("id") == personId } ?: return PersonLeaveState.NotOnTeam
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val records = engine.leaveRecordsForAccount(leave.items, team.accountOf(person), team.operativeRows) ?: return unavailable
        // The report link: `canViewAnnualLeaveAdjustments` for an account (null answer: rules unavailable).
        val account = users.items.firstOrNull { it.text("id") == personId }
        val canOpenReport = account != null && (engine.canViewAnnualLeaveAdjustments(team.viewer, account, users.items) ?: return unavailable)
        // The month's days: calendar counting on the organisation's day key, no zone involved.
        val month = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(monthOffset.toLong()) }.getOrNull() ?: return unavailable

        // The bank holidays the page counts with: the month shown and the calendar years of each record's first and last
        // day (its own day keys, as the rulebook read them). Only those two per record, never every year in between, so a
        // record with a wrong end (say 2099) asks for one more year, not dozens; a record running through three or more
        // calendar years is counted without its middle years' holidays (known issue #95). Asked for here and loaded on
        // their own; until they arrive the days are counted with those already loaded, then again (iOS redraws on
        // `holidaysByDayKey`).
        val recordYears = records.flatMap { record ->
            val start = record.text("startDayKey")?.take(4)?.toIntOrNull() ?: return unavailable
            val end = record.text("endDayKey")?.take(4)?.toIntOrNull() ?: return unavailable
            listOf(start, end)
        }
        val neededYears = recordYears.toSet() + month.year
        holidayYears.update { it + neededYears }
        val nonWorking = holidays.dayKeys

        val rows = records.map { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            LeaveRecordRow(record, engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable)
        }
        val dayKeys = (1..month.lengthOfMonth()).map { month.atDay(it).toString() }
        val dayKinds = dayKeys.zip(engine.leaveDayKinds(dayKeys.map { records to it }, zone, nonWorking) ?: return unavailable).toMap()
        // Which cells are shaded as a weekend is the rulebook's answer; none, no page (as every other rule here).
        val weekend = engine.isWeekendDayKeys(dayKeys, zone) ?: return unavailable

        val read = listOf(users, operatives, leave)
        return PersonLeaveState.Ready(
            person = person,
            canOpenReport = canOpenReport,
            todayKey = today,
            monthKey = month.toString(),
            dayKinds = dayKinds,
            records = rows,
            bankHolidays = holidays.holidays.associate { it.dayKey to it.name },
            bankHolidayStatus = holidays.status(neededYears),
            fromCache = read.any { it.fromCache },
            failedSources = read.sumOf { it.failedSources },
            weekendDayKeys = weekend,
        )
    }
}
