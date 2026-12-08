package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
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
        val fromCache: Boolean,
        val failedSources: Int,
    ) : PersonLeaveState
}

/**
 * A Team person's leave calendar (iOS `OperativeAnnualLeaveCalendarView`), read only: the person's records under every id
 * they go by (`leaveRecordsForAccount`, as iOS `holidayStore.myBookings(account:)`), and the month's `leaveDayKind`.
 * Only a person `annualLeaveTeamPeople` lists for the viewer is shown ([LeaveTeam.openable]). Kotlin decides nothing.
 *
 * Not here: the balance hero (needs the region's bank holidays, known issue #15), adjustments and the day panel's
 * book / change / approve / remove (writes), and iOS's Swift-only status split and "Upcoming" filter (proposal P20).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonLeaveData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val session: Session,
    private val bankHolidayDayKeys: Flow<List<String>>,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    fun state(personId: String, monthOffset: Int): Flow<PersonLeaveState> {
        val sources: List<Flow<Any?>> = listOf(org.viewer, org.users, org.operatives, org.leave, bankHolidayDayKeys, midnight)
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(personId, monthOffset, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(personId: String, monthOffset: Int, values: List<Any?>): PersonLeaveState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 4).map { it as Live? }
        @Suppress("UNCHECKED_CAST")
        val nonWorking = values[4] as List<String>
        val now = values[5] as Long
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return PersonLeaveState.RulesUnavailable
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
        val rows = records.map { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            LeaveRecordRow(record, engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable)
        }
        // The month's days: calendar counting on the organisation's day key, no zone involved.
        val month = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(monthOffset.toLong()) }.getOrNull() ?: return unavailable
        val dayKeys = (1..month.lengthOfMonth()).map { month.atDay(it).toString() }
        val dayKinds = dayKeys.zip(engine.leaveDayKinds(dayKeys.map { records to it }, zone, nonWorking) ?: return unavailable).toMap()

        val read = listOf(users, operatives, leave)
        return PersonLeaveState.Ready(
            person = person,
            canOpenReport = canOpenReport,
            todayKey = today,
            monthKey = month.toString(),
            dayKinds = dayKinds,
            records = rows,
            fromCache = read.any { it.fromCache },
            failedSources = read.sumOf { it.failedSources },
        )
    }
}
