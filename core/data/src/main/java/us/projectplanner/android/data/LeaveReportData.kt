package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.NullableAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveEmploymentInput
import us.projectplanner.android.rulebook.annualLeaveReportYearMonths
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.leaveReportRows
import us.projectplanner.android.rulebook.leaveReportYears
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.personDedupeKeys
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text

/** The Annual leave report, read only. */
sealed interface LeaveReportState {
    data object Loading : LeaveReportState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : LeaveReportState

    /** Not an account on the viewer's Team list (`annualLeaveTeamPeople`): nothing is shown. */
    data object NotOnTeam : LeaveReportState

    data class Ready(
        /** The person's users row (`parseUserDocument`). */
        val user: JsonObject,
        /** `leaveReportYears`, newest first: `{ startDayKey, endDayKey, yearKey }`. */
        val years: List<JsonObject>,
        /** The chosen year (the asked one when offered, else the newest), or null when no year is offered. */
        val selected: JsonObject?,
        /** `leaveReportRows` for [selected]: `{ rows: [{ id, startDayKey, endDayKey, timeSlot, status, days }], totalDays }`. */
        val report: JsonObject?,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : LeaveReportState
}

/**
 * The Annual leave report (iOS `HolidayReportView`), read only: the person's approved leave in a leave year.
 *
 * - The leave year's months: `annualLeaveReportYearMonths` (the balance's year) over the person's users row, the
 *   organisation's `parseAnnualLeaveDefaults`, and the employment input `annualLeaveEmploymentInput` from the pay
 *   profile (`payProfilePath`) while `securitySwitchOn(…, "privatePay")`, as iOS `AnnualLeaveEmploymentModel`.
 * - The years: `leaveReportYears` from the person's join day (their catalogue row's start date, the row matched by
 *   `personDedupeKey`; else the account's creation) to today, in the organisation's zone.
 * - The rows: `leaveReportRows` under every id the person goes by (`personIdSet` and `bookingIdsForAccount`).
 *
 * Only an account `annualLeaveTeamPeople` lists for the viewer is reported. Bank holidays come from
 * [bankHolidayDayKeys] (empty until proposal P18, known issue #9), so a range over a bank holiday counts it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LeaveReportData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    /** `platformConfig/app` (null when missing or unreadable). */
    platformConfig: Flow<JsonObject?>,
    private val bankHolidayDayKeys: Flow<List<String>>,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long to wait for `platformConfig/app` before reading the switches as off (iOS waits 5 s too). */
    switchWaitMs: Long = 5_000,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs).shareIn(scope, sharing, 1)

    /** The config as read, or [Unread] until it is (then, after [switchWaitMs], as missing: the switches read as off). */
    private sealed interface ConfigRead {
        data object Unread : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    /** `securitySwitchOn(config, org, "privatePay")`: true / false, null with no answer; [Waiting] before the read. */
    private val privatePay: Flow<Any?> = combine(
        platformConfig.map<JsonObject?, ConfigRead> { ConfigRead.Read(it) }.onStart { emit(ConfigRead.Unread) },
        flow { emit(false); delay(switchWaitMs); emit(true) },
    ) { read, waited ->
        when {
            read is ConfigRead.Read -> read.config to true
            waited -> null to true
            else -> null to false
        }
    }.distinctUntilChanged()
        .mapLatest { (config, known) -> if (!known) Waiting else engine.securitySwitchOn(config, session.organizationId, "privatePay") }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private data object Waiting

    /** The pay profile read: `On(read, fields)` while private pay is on, [Off] when it is off. */
    private sealed interface PayRead {
        data object Loading : PayRead
        data object RulesUnavailable : PayRead
        data object Off : PayRead
        data class On(val read: Boolean, val fields: JsonObject?) : PayRead
    }

    /** iOS `AnnualLeaveEmploymentModel.load`: `payProfiles/{id}` for the person's id then each former id, first found. */
    private fun payProfile(ids: List<String>): Flow<PayRead> = privatePay.flatMapLatest { on ->
        when (on) {
            Waiting -> flowOf(PayRead.Loading)
            false -> flowOf(PayRead.Off)
            true -> flow { emit(ids.map { id -> engine.payProfilePath(session.organizationId, id) }) }.flatMapLatest { paths ->
                if (paths.any { it == null }) flowOf(PayRead.RulesUnavailable)
                else combine(paths.map { listener.listenDocument(it!!) }) { rows ->
                    // A refused read counts as not read (iOS `read: false`); the first document found gives the fields.
                    PayRead.On(rows.any { it.failedSources == 0 }, rows.firstNotNullOfOrNull { it.documents.firstOrNull()?.data })
                }
            }
            else -> flowOf(PayRead.RulesUnavailable)
        }
    }

    /** The person's own id and former ids, from the users list, for the pay-profile read. */
    private fun payIds(userId: String): Flow<List<String>> = org.users.map { live ->
        val row = (live as? Live.Rows)?.items?.firstOrNull { it.text("id") == userId }
        listOf(userId) + ((row?.get("formerUserIds") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) } ?: emptyList())
    }.distinctUntilChanged()

    /** The report for [userId], the year starting [selectedYearStart] (null: the newest). */
    fun state(userId: String, selectedYearStart: String?): Flow<LeaveReportState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.leave,
            payIds(userId).flatMapLatest { payProfile(it) }, privatePay, bankHolidayDayKeys, midnight,
        )
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(userId, selectedYearStart, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(userId: String, selectedYearStart: String?, values: List<Any?>): LeaveReportState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 5).map { it as Live? }
        val pay = values[5] as PayRead
        val privatePayOn = values[6]
        @Suppress("UNCHECKED_CAST")
        val nonWorking = values[7] as List<String>
        val now = values[8] as Long
        val unavailable = LeaveReportState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || pay is PayRead.RulesUnavailable) return unavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null } || pay is PayRead.Loading) return LeaveReportState.Loading
        val (orgDoc, users, operatives, leave) = lists.map { it as Live.Rows }
        val zone = session.timeZone

        val team = LeaveTeam.of(engine, session, viewer.viewer, users.items, operatives.items) ?: return unavailable
        if (team.openable.none { it.text("id") == userId }) return LeaveReportState.NotOnTeam
        val user = users.items.firstOrNull { it.text("id") == userId } ?: return LeaveReportState.NotOnTeam

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable

        // The employment input (iOS `AnnualLeaveEmployment(user)` laid over by the pay profile).
        val stored = JsonObject(mapOf(
            "employmentType" to (user["employmentType"] ?: JsonNull),
            "employmentTypeTransitionFrom" to (user["employmentTypeTransitionFrom"] ?: JsonNull),
            "employmentTypeEffectiveAt" to (user["employmentTypeEffectiveAtMs"] ?: JsonNull),
        ))
        val employment = when (pay) {
            PayRead.Off -> engine.annualLeaveEmploymentInput(stored, null, privatePay = false, payProfileRead = false)
            is PayRead.On -> engine.annualLeaveEmploymentInput(stored, pay.fields, privatePay = privatePayOn == true, payProfileRead = pay.read)
            else -> return unavailable
        }
        if (employment !is NullableAnswer.Value) return unavailable

        // iOS: `currentOrganization?.settings.annualLeaveDefaults ?? .default`.
        val defaultsData = ((orgDoc.items.firstOrNull()?.get("settings") as? JsonObject)?.get("annualLeaveDefaults")) as? JsonObject
        val defaults = engine.parseAnnualLeaveDefaults(defaultsData) ?: return unavailable
        val monthsInput = buildMap<String, JsonElement> {
            put("onDayKey", JsonPrimitive(today))
            put("timeZone", JsonPrimitive(zone))
            user["annualLeaveEnabled"]?.let { put("annualLeaveEnabled", it) }
            user["annualLeaveYearStartMonth"]?.let { put("startMonth", it) }
            user["annualLeaveYearEndMonth"]?.let { put("endMonth", it) }
            defaults["startMonth"]?.let { put("orgStartMonth", it) }
            defaults["endMonth"]?.let { put("orgEndMonth", it) }
            employment.json?.let { put("employment", it) }
        }
        val months = engine.annualLeaveReportYearMonths(JsonObject(monthsInput)) ?: return unavailable
        val startMonth = months["startMonth"] ?: return unavailable

        // The join day: the person's catalogue row's start date (the row `personDedupeKey` matches), else the account's
        // creation (iOS `joinDate`), as the organisation's day.
        val people = listOf(user) + operatives.items
        val keys = engine.personDedupeKeys(people.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }) ?: return unavailable
        val own = keys.first().takeIf(String::isNotEmpty)?.let { key -> operatives.items.withIndex().firstOrNull { keys[it.index + 1] == key }?.value }
        val joinMs = (own?.get("startDateMs") as? JsonPrimitive)?.content?.toDoubleOrNull()
            ?: (user["createdAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull()
        val firstDay = joinMs?.let { engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(it.toLong()), zone) ?: return unavailable }

        val years = engine.leaveReportYears(firstDay, today, startMonth) ?: return unavailable
        val selected = years.firstOrNull { it.text("startDayKey") == selectedYearStart } ?: years.firstOrNull()

        // Every id the person goes by (iOS `RulebookPeople.ownerIds` plus operative ids on their email).
        val ownerIds = engine.personIdSet(user, JsonArray(users.items)) ?: return unavailable
        val account = JsonObject(mapOf(
            "id" to JsonPrimitive(userId),
            "email" to (user["email"] ?: JsonNull),
            "formerIds" to (user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to JsonArray(ownerIds.map(::JsonPrimitive)),
        ))
        val personIds = engine.bookingIdsForAccount(account, JsonArray(team.operativeRows)) ?: return unavailable
        val report = selected?.let { year ->
            val start = year.text("startDayKey") ?: return unavailable
            engine.leaveReportRows(leave.items, personIds, start, startMonth, zone, nonWorking) ?: return unavailable
        }

        val read = listOf(orgDoc, users, operatives, leave)
        return LeaveReportState.Ready(
            user = user,
            years = years,
            selected = selected,
            report = report,
            fromCache = read.any { it.fromCache },
            failedSources = read.sumOf { it.failedSources },
        )
    }
}
