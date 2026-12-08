package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.text
import java.time.LocalDate
import java.time.YearMonth
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveTeamEmptyMessage
import us.projectplanner.android.rulebook.annualLeaveTeamPeople
import us.projectplanner.android.rulebook.annualLeaveTeamTabVisible
import us.projectplanner.android.rulebook.catalogueOperativeSubjects
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.leaveDaysInRange
import us.projectplanner.android.rulebook.leaveDecisionQueue
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.leaveRecordsForAccounts
import us.projectplanner.android.rulebook.leaveDayKinds
import us.projectplanner.android.rulebook.leaveYearBounds
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.rosterPeopleRows

/**
 * One Team person off on a day (iOS `TeamLeaveEntry`): `leaveDayKind` over that person's records gave [kind]
 * (`approvedFull`, `pendingHalf`…); [timeSlot] is the deciding record's own (`recordId`).
 */
data class TeamDayEntry(val person: JsonObject, val kind: String, val timeSlot: String?)

/** One of the person's leave records with its leave days (`leaveDaysInRange` over the record's own days). */
data class LeaveRecordRow(val record: JsonObject, val days: Double)

/** The Annual leave screen, read only. */
sealed interface AnnualLeaveState {
    data object Loading : AnnualLeaveState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : AnnualLeaveState

    data class Ready(
        /** The organisation's today (`dayKeyInOrganizationZone`). */
        val todayKey: String,
        /** `leaveYearBounds` for today, from the organisation's `parseAnnualLeaveDefaults` months. */
        val yearStartKey: String,
        val yearEndKey: String,
        /** `leaveRecordsForAccount`: the signed-in person's records, in the order the reader gave them. */
        val mine: List<LeaveRecordRow>,
        /** The month shown (`YYYY-MM`), counted from the organisation's today. */
        val monthKey: String,
        /** `leaveDayKind` for each day of [monthKey], in order. */
        val dayKinds: Map<String, JsonObject>,
        /** `annualLeaveTeamTabVisible`. */
        val teamVisible: Boolean,
        /** `annualLeaveTeamPeople`. */
        val teamPeople: List<JsonObject>,
        /** `leaveDecisionQueue`: requests waiting for this person's decision (shown, not decided: writes come later). */
        val waiting: List<JsonObject>,
        /** `annualLeaveTeamEmptyMessage`. */
        val teamEmptyMessage: String,
        /** The Team calendar's month (`YYYY-MM`) and, for each of its days, who on the Team list is off. */
        val teamMonthKey: String,
        val teamDays: Map<String, List<TeamDayEntry>>,
        /** Team people with approved leave today, half days included (iOS `teamAwayTodayCount`). */
        val awayToday: Int,
        /** The roster the screen names people from. */
        val users: List<JsonObject>,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : AnnualLeaveState
}

/**
 * Annual leave (RULEBOOK §9), read only: the person's own leave, a month of the leave calendar, and the Team list.
 * iOS: `HolidayView` through `CanonicalBusinessEngine.leaveDayAnswer`, `leaveRecordsForAccount`, `annualLeaveTeamPeople`,
 * `annualLeaveTeamTabVisible`, `annualLeaveTeamEmptyMessage` and `leaveDecisionQueue`. Kotlin decides nothing.
 *
 * Not here yet: balances (`annualLeaveBalance` needs the region's bank holidays, proposal P18, known issue #9, so
 * [bankHolidayDayKeys] is empty for now); booking, deciding and cancelling (writes, wave 3); iOS's "Upcoming leave" and
 * "Your requests" filters, which are written in Swift (proposal P20), so Android lists every record with its status.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AnnualLeaveData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val bankHolidayDayKeys: Flow<List<String>>,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .mapLatest { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The Team list's leave records per person, with the inputs they were worked out from. */
    @Volatile private var teamRecordsCache: Pair<Any, List<Pair<JsonObject, List<JsonObject>>>>? = null

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The screen, with the month [monthOffset] months from the organisation's today answered by `leaveDayKind`. */
    fun state(monthOffset: Int, teamMonthOffset: Int = 0): Flow<AnnualLeaveState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.leave, bankHolidayDayKeys, midnight,
        )
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(monthOffset, teamMonthOffset, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(monthOffset: Int, teamMonthOffset: Int, values: List<Any?>): AnnualLeaveState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 5).map { it as Live? }
        @Suppress("UNCHECKED_CAST")
        val nonWorking = values[5] as List<String>
        val now = values[6] as Long
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return AnnualLeaveState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return AnnualLeaveState.Loading
        val (orgDoc, users, operatives, leave) = lists.map { it as Live.Rows }
        // A missing or refused organisation document gives the defaults, as iOS's `?? .default` (never a spinner).
        val orgData = orgDoc.items.firstOrNull()
        val zone = session.timeZone
        val unavailable = AnnualLeaveState.RulesUnavailable

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // iOS: `currentOrganization?.settings.annualLeaveDefaults` (the whole document gives the defaults, not the org's).
        val defaultsData = (orgData?.get("settings") as? JsonObject)?.get("annualLeaveDefaults") as? JsonObject
        val defaults = engine.parseAnnualLeaveDefaults(defaultsData) ?: return unavailable
        val year = engine.leaveYearBounds(defaults["startMonth"] ?: JsonNull, defaults["endMonth"] ?: JsonNull, today) ?: return unavailable
        val yearStart = year.text("startDayKey") ?: return unavailable
        val yearEnd = year.text("endDayKey") ?: return unavailable

        // The account as `OrganizationData` builds it for the booking download (iOS `myBookings(account:operatives:)`).
        val read = viewer.viewer
        val ids = (read.viewer["ids"] as? JsonArray) ?: JsonArray(emptyList())
        val account = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "email" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
            "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to ids,
        ))
        val operativeRows = operatives.items.map { row ->
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
        }
        val mineRecords = engine.leaveRecordsForAccount(leave.items, account, operativeRows) ?: return unavailable
        val mine = mineRecords.map { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            LeaveRecordRow(record, engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable)
        }
        // The month's days: calendar counting on the organisation's day key, no zone involved.
        val month = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(monthOffset.toLong()) }.getOrNull() ?: return unavailable
        val dayKeys = (1..month.lengthOfMonth()).map { month.atDay(it).toString() }
        val dayKinds = dayKeys.zip(engine.leaveDayKinds(dayKeys.map { mineRecords to it }, zone, nonWorking) ?: return unavailable).toMap()

        // Team: the viewer as iOS `AnnualLeaveTeamViewer` passes it, same-email ids from `rosterPeople`.
        val roster = engine.rosterPeopleRows(users.items) ?: return unavailable
        val sameEmail = roster.firstOrNull { it.text("id") == session.uid }?.get("sameEmailUserIds") ?: JsonArray(emptyList())
        val role = read.viewer["role"] ?: return unavailable
        val teamViewer = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "email" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
            "formerUserIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "sameEmailUserIds" to sameEmail,
            "role" to role,
        ))
        // Catalogue operatives with no account are Team people too (admins see them, iOS `candidateRows`): the rulebook
        // picks the rows; the operative row gives their name and active flag.
        val catalogue = engine.catalogueOperativeSubjects(operatives.items, users.items) ?: return unavailable
        val operativesById = operatives.items.associateBy { it.text("id") }
        val cataloguePeople = catalogue.map { subject -> JsonObject((operativesById[subject.text("id")] ?: JsonObject(emptyMap())) + subject) }
        val teamInput = JsonObject(mapOf(
            "viewer" to teamViewer,
            "people" to JsonArray(users.items + cataloguePeople),
            "roster" to JsonArray(users.items),
        ))
        val teamVisible = engine.annualLeaveTeamTabVisible(teamInput) ?: return unavailable
        val teamPeople = engine.annualLeaveTeamPeople(teamInput) ?: return unavailable
        val waiting = engine.leaveDecisionQueue(
            JsonObject(mapOf("id" to JsonPrimitive(session.uid), "role" to role)),
            // Your own requests never wait for you (iOS `decidableRequests` drops `isOwnRequest`): the records
            // `leaveRecordsForAccount` gave as yours are left out first.
            leave.items.filter { record -> mineRecords.none { it.text("id") == record.text("id") } },
            users.items,
        ) ?: return unavailable
        val empty = engine.annualLeaveTeamEmptyMessage(teamViewer) ?: return unavailable

        // The Team calendar, as iOS `teamLeave(on:)` / `teamAway(on:)`: each listed person's records under every id they
        // go by (`leaveRecordsForAccount`), then `leaveDayKind` for each day. Only people with records are asked.
        val teamMonth = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(teamMonthOffset.toLong()) }.getOrNull() ?: return unavailable
        val teamDayKeys = (1..teamMonth.lengthOfMonth()).map { teamMonth.atDay(it).toString() }
        // Every id a person goes by: their former ids and same-email accounts (`rosterPeople`), as iOS `myBookings` passes.
        val sameEmailById = roster.associate { (it.text("id") ?: "") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
        val people = if (teamVisible) teamPeople else emptyList()
        val accounts = people.map { person ->
            JsonObject(mapOf(
                "id" to (person["id"] ?: JsonNull),
                "email" to (person["email"] ?: JsonNull),
                "formerIds" to (person["formerUserIds"] ?: JsonArray(emptyList())),
                "aliasIds" to (sameEmailById[person.text("id")] ?: JsonArray(emptyList())),
            ))
        }
        // Kept until the leave, the people or the catalogue change (iOS caches `teamLeaveRecords` the same way), so a
        // month tap or the midnight tick doesn't ask again.
        val recordsKey = Triple(leave.items, accounts, operativeRows)
        val teamRecords: List<Pair<JsonObject, List<JsonObject>>> = teamRecordsCache?.takeIf { it.first == recordsKey }?.second ?: run {
            val perPerson = engine.leaveRecordsForAccounts(leave.items, accounts, operativeRows) ?: return unavailable
            people.zip(perPerson).filter { it.second.isNotEmpty() }.also { teamRecordsCache = recordsKey to it }
        }
        // `leaveDayKind` for each day of the month (and today) for each person with records, in one trip.
        val askDays = (teamDayKeys + today).distinct()
        val asks = askDays.flatMap { day -> teamRecords.map { (_, records) -> records to day } }
        val answers = engine.leaveDayKinds(asks, zone, nonWorking) ?: return unavailable
        val byDay = askDays.withIndex().associate { (d, day) ->
            day to teamRecords.indices.mapNotNull { p ->
                val (person, records) = teamRecords[p]
                val answer = answers[d * teamRecords.size + p]
                val kind = answer.text("kind") ?: return unavailable
                if (kind == "none") null else TeamDayEntry(person, kind, records.firstOrNull { it.text("id") == answer.text("recordId") }?.text("timeSlot"))
            }
        }
        val teamDays = teamDayKeys.associateWith { byDay.getValue(it) }
        val todayOff = byDay.getValue(today)
        val awayToday = todayOff.count { it.kind == "approvedFull" || it.kind == "approvedHalf" }

        val rows = listOf(orgDoc, users, operatives, leave)
        return AnnualLeaveState.Ready(
            todayKey = today,
            yearStartKey = yearStart,
            yearEndKey = yearEnd,
            mine = mine,
            monthKey = month.toString(),
            dayKinds = dayKinds,
            teamVisible = teamVisible,
            teamPeople = teamPeople,
            waiting = waiting,
            teamEmptyMessage = empty,
            teamMonthKey = teamMonth.toString(),
            teamDays = teamDays,
            awayToday = awayToday,
            users = users.items + cataloguePeople,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
        )
    }
}
