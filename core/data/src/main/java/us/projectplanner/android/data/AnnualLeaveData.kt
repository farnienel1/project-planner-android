package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.annualLeaveAdjustmentLabel
import us.projectplanner.android.rulebook.annualLeaveBalance
import us.projectplanner.android.rulebook.annualLeaveBalanceNotes
import us.projectplanner.android.rulebook.annualLeaveBankHolidayRange
import us.projectplanner.android.rulebook.annualLeaveEmploymentInput
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.parseAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.parseHolidayDecisionNote
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull
import java.time.LocalDate
import java.time.YearMonth
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveTeamEmptyMessage
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isWeekendDayKeys
import us.projectplanner.android.rulebook.leaveDaysInRange
import us.projectplanner.android.rulebook.leaveDecisionQueue
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.leaveRecordsForAccounts
import us.projectplanner.android.rulebook.leaveDayKinds
import us.projectplanner.android.rulebook.leaveYearBounds
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults

/**
 * One Team person off on a day (iOS `TeamLeaveEntry`): `leaveDayKind` over that person's records gave [kind]
 * (`approvedFull`, `pendingHalf`…); [timeSlot] is the deciding record's own (`recordId`).
 */
data class TeamDayEntry(val person: JsonObject, val kind: String, val timeSlot: String?)

/**
 * One of the person's leave records with its leave days (`leaveDaysInRange` over the record's own days) and, on My
 * leave, the manager's decision note (`parseHolidayDecisionNote`, iOS `HolidayRowView` "Note: …"), null when none.
 */
data class LeaveRecordRow(val record: JsonObject, val days: Double, val note: String? = null)

/** The person's own balance (iOS `AnnualLeaveBalanceHero`), or why it is not shown. Never a guessed figure. */
sealed interface LeaveBalance {
    /**
     * [balance] is `annualLeaveBalance`'s answer as given, [notes] `annualLeaveBalanceNotes`', [adjustmentLabel]
     * `annualLeaveAdjustmentLabel(adjustmentDays)` when this leave year has adjustments.
     */
    data class Shown(val balance: JsonObject, val notes: JsonObject, val adjustmentLabel: String?) : LeaveBalance

    /** Still waiting for the switches, the pay record, the adjustments or the bank holidays (at most a few seconds). */
    data object Loading : LeaveBalance

    /**
     * The `privatePay` switch or the pay record could not be had (offline with nothing saved, or the read was refused):
     * the employment type is unknown, so no figure.
     */
    data object PayRecordUnavailable : LeaveBalance

    /** The bank holidays did not load: the days taken can't be counted, so no balance (and a notice). */
    data object HolidaysMissing : LeaveBalance

    /** The adjustments read was refused or failed (iOS `AnnualLeaveAdjustmentsModel.readError`). */
    data object AdjustmentsFailed : LeaveBalance
}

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
        /** The person's own balance for the leave year containing today. */
        val balance: LeaveBalance,
        /** The region's bank holidays that have loaded (day key → name), for the calendars. */
        val bankHolidays: Map<String, String>,
        /** The bank holidays of the months shown: still loading, loaded, or missing (none shown, with a notice). */
        val bankHolidayStatus: HolidayStatus,
        val fromCache: Boolean,
        val failedSources: Int,
        /**
         * Each waiting request's day count by record id: `leaveDaysInRange` over its own range with the region's bank
         * holidays, as [mine] (iOS `AnnualLeaveDateFormat.leaveDays` on the "Waiting for you" card).
         */
        val waitingDays: Map<String, Double> = emptyMap(),
        /**
         * The days of both calendars' months the rulebook calls a weekend (`isWeekendDayKey`, organisation zone): cell
         * shading only (known issue #116).
         */
        val weekendDayKeys: Set<String> = emptySet(),
    ) : AnnualLeaveState
}

/**
 * Annual leave (RULEBOOK §9), read only: the person's own leave, a month of the leave calendar, and the Team list.
 * iOS: `HolidayView` through `CanonicalBusinessEngine.leaveDayAnswer`, `leaveRecordsForAccount`, `annualLeaveTeamPeople`,
 * `annualLeaveTeamTabVisible`, `annualLeaveTeamEmptyMessage` and `leaveDecisionQueue`. Kotlin decides nothing.
 *
 * The balance (known issue #15) is `annualLeaveBalance` over the person's records, with the region's bank holidays
 * ([bankHolidays], `bankHolidaysForRegion`) as non-working days for the years `annualLeaveBankHolidayRange` names, the
 * employment type from the pay record (`annualLeaveEmploymentInput`, iOS `AnnualLeaveEmploymentModel`) and this
 * person's adjustments (`parseAnnualLeaveAdjustmentDocument`, iOS `AnnualLeaveAdjustmentsModel`).
 *
 * Not here yet: booking, deciding and cancelling (writes, wave 3); iOS's "Upcoming leave" and "Your requests" filters,
 * which are written in Swift (proposal P20), so Android lists every record with its status.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AnnualLeaveData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    bankHolidays: BankHolidays,
    /**
     * `platformConfig/app` with where each answer came from ([PlatformConfigRepository.configSnapshots]), for the
     * `privatePay` switch. A cache-only "no document" is not an answer; a copy (cached or the server's), the server's
     * "none" or a failed read is.
     */
    platformConfig: Flow<PlatformConfigSnapshot>,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long the balance waits for the switches, the pay record and the adjustments before it says so. */
    private val waitMs: Long = 5_000,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /**
     * The switches: a copy (cached or the server's) or the server's "none". A cache miss is unknown, never "off"; if
     * nothing better comes within [waitMs] they stay unknown ([Switches.Unknown]) and the balance says so (iOS
     * `AnnualLeaveEmploymentModel.waitForSwitches` waits the same 5 s, then reads them as off: known issue #30).
     */
    private val switches: Flow<Switches> = platformConfig
        .map { if (it.failed || it.config != null || !it.fromCache) Switches.Known(it.config) else Switches.Waiting }
        .orAfter(waitMs, Switches.Unknown) { it is Switches.Known }
        .distinctUntilChanged()

    private sealed interface Switches {
        data object Waiting : Switches
        data object Unknown : Switches
        data class Known(val config: JsonObject?) : Switches
    }

    /**
     * The person's pay record for the balance's employment type (iOS `AnnualLeaveEmploymentModel`): nothing while
     * `privatePay` is off (the users document holds it); while it is on, `payProfiles/{id}` for their id, then their former
     * ids, the first that exists. Only the balance waits for it, at most [waitMs]; then the read counts as failed.
     */
    private val payRecord: Flow<PayRecord> = switches
        .mapLatest { switches ->
            when (switches) {
                Switches.Waiting -> PayGate.Waiting
                Switches.Unknown -> PayGate.Unknown
                is Switches.Known -> when (engine.securitySwitchOn(switches.config, session.organizationId, "privatePay")) {
                    null -> PayGate.RulesUnavailable
                    false -> PayGate.Off
                    true -> PayGate.On
                }
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { gate ->
            when (gate) {
                PayGate.Waiting -> flowOf(PayRecord.Loading)
                PayGate.Unknown -> flowOf(PayRecord.Unavailable)
                PayGate.RulesUnavailable -> flowOf(PayRecord.RulesUnavailable)
                PayGate.Off -> flowOf(PayRecord.Off)
                PayGate.On -> {
                    val former = (session.user["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.ifEmpty { null } }.orEmpty()
                    val paths = (listOf(session.uid) + former).distinct().map { engine.payProfilePath(session.organizationId, it) }
                    if (paths.any { it == null }) flowOf(PayRecord.RulesUnavailable)
                    else combine(paths.map { listener.listenDocument(it!!) }) { it.toList() }
                        .mapLatest(::payRecordOf)
                        .orAfter(waitMs, PayRecord.Unavailable) { it !is PayRecord.Loading }
                }
            }
        }
        .onStart { emit(PayRecord.Loading) }
        .shareIn(scope, sharing, 1)

    private enum class PayGate { Waiting, Unknown, RulesUnavailable, Off, On }

    private suspend fun payRecordOf(reads: List<PlannedRows>): PayRecord {
        // A path only the phone's cache has answered (the server not heard from, no failure) is not known yet: a
        // cache miss is never "no pay record".
        if (reads.any { it.failedSources == 0 && it.fromCache }) return PayRecord.Loading
        // Every path failed: the read failed (iOS `payProfileRead` false); the balance says so rather than guess.
        if (reads.none { it.failedSources == 0 }) return PayRecord.Unavailable
        val stored = reads.firstNotNullOfOrNull { it.documents.firstOrNull() }
        val profile = stored?.let { engine.parsePayProfileDocument(it.id, it.data) ?: return PayRecord.RulesUnavailable }
        return PayRecord.On(profile)
    }

    private sealed interface PayRecord {
        data object Loading : PayRecord
        data object RulesUnavailable : PayRecord
        /** The switches or the pay record could not be had in time (offline, refused): no balance, with a notice. */
        data object Unavailable : PayRecord
        data object Off : PayRecord
        /** [profile]: `parsePayProfileDocument`'s answer, null when the server says none exists. */
        data class On(val profile: JsonObject?) : PayRecord
    }

    /**
     * The person's adjustments: one `userId ==` query per id they go by (iOS `listenAnnualLeaveAdjustments`, so one refused
     * id never hides the others), read by `parseAnnualLeaveAdjustmentDocument`. The ids are the viewer's (`personIdSet`).
     * An empty answer from the phone's cache alone is not known yet; after [waitMs] it counts as failed.
     */
    private val adjustments: Flow<Adjustments> = org.viewer
        .map { (it as? ViewerState.Ready)?.viewer?.viewer?.get("ids") as? JsonArray }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids == null) return@flatMapLatest flowOf(Adjustments.Loading)
            val collection = (engine.constant("ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION").valueOrNull() as? JsonPrimitive)?.content
                ?: return@flatMapLatest flowOf(Adjustments.RulesUnavailable)
            val queries = ids.mapNotNull { (it as? JsonPrimitive)?.content }.map { PlannedQuery.Where(collection, "userId", "==", listOf(it)) }
            listener.listen(session.organizationId, queries).mapLatest { rows ->
                if (rows.fromCache && rows.failedSources == 0 && rows.documents.isEmpty()) return@mapLatest Adjustments.Loading
                val parsed = engine.parseAnnualLeaveAdjustments(rows.documents) ?: return@mapLatest Adjustments.RulesUnavailable
                Adjustments.Rows(parsed, failed = rows.failedSources > 0)
            }.orAfter(waitMs, Adjustments.Rows(emptyList(), failed = true)) { it !is Adjustments.Loading }
        }
        .onStart { emit(Adjustments.Loading) }
        .shareIn(scope, sharing, 1)

    private sealed interface Adjustments {
        data object Loading : Adjustments
        data object RulesUnavailable : Adjustments
        data class Rows(val rows: List<JsonObject>, val failed: Boolean) : Adjustments
    }

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .mapLatest { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The calendar years whose bank holidays the screen has asked for (the balance's range and the months shown). */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** Bumped by [askBankHolidaysAgain]. */
    private val holidayAsks = MutableStateFlow(0)

    /**
     * Pull to refresh (iOS `HolidayView` `.refreshable`: `reloadBankHolidays(forceRefresh: true)`): the bank holiday
     * years that could not be had are asked for again. Loaded years and the live leave listeners are kept.
     */
    fun askBankHolidaysAgain() {
        holidayAsks.update { it + 1 }
    }

    /** The region's bank holidays, loaded on their own: the screen never waits for Nager.Date. */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays
        .watch(organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears, holidayAsks)
        .stateIn(scope, sharing, BankHolidayYears())

    /** The Team list's leave records per person, with the inputs they were worked out from. */
    @Volatile private var teamRecordsCache: Pair<Any, List<Pair<JsonObject, List<JsonObject>>>>? = null

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The screen, with the month [monthOffset] months from the organisation's today answered by `leaveDayKind`. */
    fun state(monthOffset: Int, teamMonthOffset: Int = 0): Flow<AnnualLeaveState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.leave, payRecord, adjustments, midnight, holidays,
        )
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(monthOffset, teamMonthOffset, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(monthOffset: Int, teamMonthOffset: Int, values: List<Any?>): AnnualLeaveState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 5).map { it as Live? }
        val pay = values[5] as PayRecord
        val adjustments = values[6] as Adjustments?
        val now = values[7] as Long
        val holidays = values[8] as BankHolidayYears
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return AnnualLeaveState.RulesUnavailable
        if (pay is PayRecord.RulesUnavailable || adjustments is Adjustments.RulesUnavailable || holidays.rulesUnavailable) return AnnualLeaveState.RulesUnavailable
        // Only the screen's own lists are waited for; the balance waits for the rest by itself.
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return AnnualLeaveState.Loading
        val (orgDoc, users, operatives, leave) = lists.map { it as Live.Rows }
        // A missing or refused organisation document gives the defaults, as iOS's `?? .default` (never a spinner).
        val orgData = orgDoc.items.firstOrNull()
        val zone = session.timeZone
        val unavailable = AnnualLeaveState.RulesUnavailable

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // The top-level `annualLeaveDefaults` map, as iOS `organizationSettingsFromOrgDocument` (`data["annualLeaveDefaults"]`)
        // fills `currentOrganization?.settings.annualLeaveDefaults` (known issue #103).
        val defaultsData = organizationAnnualLeaveDefaultsMap(orgData)
        val defaults = engine.parseAnnualLeaveDefaults(defaultsData) ?: return unavailable
        val year = engine.leaveYearBounds(defaults["startMonth"] ?: JsonNull, defaults["endMonth"] ?: JsonNull, today) ?: return unavailable
        val yearStart = year.text("startDayKey") ?: return unavailable
        val yearEnd = year.text("endDayKey") ?: return unavailable
        val month = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(monthOffset.toLong()) }.getOrNull() ?: return unavailable
        val teamMonth = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(teamMonthOffset.toLong()) }.getOrNull() ?: return unavailable

        // The balance's inputs, as iOS `HolidayView.annualLeaveSummary` passes them: the person read with the
        // organisation's leave defaults, the employment type from the pay record, the organisation's defaults.
        val person = engine.parseUserDocument(session.uid, session.userDocument, defaultsData, zone) ?: return unavailable
        val storedEmployment = JsonObject(listOfNotNull(
            "employmentType" to (person["employmentType"] ?: JsonNull),
            "employmentTypeTransitionFrom" to (person["employmentTypeTransitionFrom"] ?: JsonNull),
            "employmentTypeEffectiveAt" to (person["employmentTypeEffectiveAtMs"] ?: JsonNull),
        ).filter { it.second != JsonNull }.toMap())
        // Null while the pay record is not known: the balance waits (or says it can't be had); the rest of the page shows.
        val employment: JsonElement? = when (pay) {
            PayRecord.Off -> storedEmployment
            is PayRecord.On -> (engine.annualLeaveEmploymentInput(JsonObject(mapOf(
                "person" to storedEmployment,
                "payProfile" to (pay.profile ?: JsonNull),
                "privatePay" to JsonPrimitive(true),
                "payProfileRead" to JsonPrimitive(true),
            ))) ?: return unavailable).value ?: JsonNull
            PayRecord.Loading, PayRecord.Unavailable, PayRecord.RulesUnavailable -> null
        }
        val balanceBase = if (employment == null) null else mapOf(
            "annualLeaveEnabled" to person["annualLeaveEnabled"],
            "daysPerYear" to person["annualLeaveDaysPerYear"],
            "startMonth" to person["annualLeaveYearStartMonth"],
            "endMonth" to person["annualLeaveYearEndMonth"],
            "orgDaysPerYear" to defaults["daysPerYear"],
            "orgStartMonth" to defaults["startMonth"],
            "orgEndMonth" to defaults["endMonth"],
            "carriesOver" to person["annualLeaveCarriesOver"],
            "yearAllowance" to person["annualLeaveYearAllowance"],
            "yearAllowanceKey" to person["annualLeaveYearAllowanceKey"],
            "employmentStartDayKey" to person["employmentStartDayKey"],
            "maxCarryOverDays" to defaults["maxCarryOverDays"],
            "employment" to employment,
            "onDayKey" to JsonPrimitive(today),
            "timeZone" to JsonPrimitive(zone),
        ).filterValues { it != null && it != JsonNull }.mapValues { it.value!! }

        // The region's bank holidays: the years the balance needs (`annualLeaveBankHolidayRange`) and the months shown,
        // asked for here and loaded on their own (the page redraws as they arrive). Until then the days are counted
        // without them and the balance waits.
        val rangeYears = balanceBase?.let { base ->
            val range = engine.annualLeaveBankHolidayRange(JsonObject(base)) ?: return unavailable
            (range["years"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content?.toIntOrNull() ?: return unavailable } ?: return unavailable
        }
        val shownYears = setOf(month.year, teamMonth.year)
        holidayYears.update { it + shownYears + rangeYears.orEmpty() }
        val nonWorking = holidays.dayKeys

        // The account as `OrganizationData` builds it for the booking download (iOS `myBookings(account:operatives:)`).
        val read = viewer.viewer
        val ids = (read.viewer["ids"] as? JsonArray) ?: JsonArray(emptyList())
        val account = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "email" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
            "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to ids,
        ))
        val team = LeaveTeam.of(engine, session, read, users.items, operatives.items) ?: return unavailable
        val operativeRows = team.operativeRows
        val mineRecords = engine.leaveRecordsForAccount(leave.items, account, operativeRows) ?: return unavailable
        val mine = mineRecords.map { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            // The manager's note as the rulebook reads it (iOS `HolidayRowView`: `parseHolidayDecisionNote(booking.decisionNote)`).
            val note = engine.parseHolidayDecisionNote(record["decisionNote"]) ?: return unavailable
            LeaveRecordRow(record, engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable, note.value)
        }
        // The month's days: calendar counting on the organisation's day key, no zone involved.
        val dayKeys = (1..month.lengthOfMonth()).map { month.atDay(it).toString() }
        val dayKinds = dayKeys.zip(engine.leaveDayKinds(dayKeys.map { mineRecords to it }, zone, nonWorking) ?: return unavailable).toMap()

        val role = read.viewer["role"] ?: return unavailable
        val teamVisible = team.visible
        val teamPeople = team.people
        val waiting = engine.leaveDecisionQueue(
            JsonObject(mapOf("id" to JsonPrimitive(session.uid), "role" to role)),
            // Your own requests never wait for you (iOS `decidableRequests` drops `isOwnRequest`): the records
            // `leaveRecordsForAccount` gave as yours are left out first.
            leave.items.filter { record -> mineRecords.none { it.text("id") == record.text("id") } },
            users.items,
        ) ?: return unavailable
        val empty = engine.annualLeaveTeamEmptyMessage(team.viewer) ?: return unavailable
        val waitingDays = waiting.associate { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            record.text("id").orEmpty() to (engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable)
        }

        // The Team calendar, as iOS `teamLeave(on:)` / `teamAway(on:)`: each listed person's records under every id they
        // go by (`leaveRecordsForAccount`), then `leaveDayKind` for each day. Only people with records are asked.
        val teamDayKeys = (1..teamMonth.lengthOfMonth()).map { teamMonth.atDay(it).toString() }
        // Every id a person goes by: their former ids and same-email accounts (`rosterPeople`), as iOS `myBookings` passes.
        val people = team.openable
        val accounts = people.map(team::accountOf)
        // Kept until the leave, the people or the catalogue change (iOS caches `teamLeaveRecords` the same way), so a
        // month tap or the midnight tick doesn't ask again.
        val recordsKey = Triple(leave.items, accounts, operativeRows)
        val teamRecords: List<Pair<JsonObject, List<JsonObject>>> = teamRecordsCache?.takeIf { it.first == recordsKey }?.second ?: run {
            val perPerson = engine.leaveRecordsForAccounts(leave.items, accounts, operativeRows) ?: return unavailable
            people.zip(perPerson).filter { it.second.isNotEmpty() }.also { teamRecordsCache = recordsKey to it }
        }
        // `leaveDayKind` for each day of the month (and today) for each person with records, in trips of 250 (`leaveDayKinds`).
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
        // Which cells of both months are shaded as a weekend is the rulebook's answer, in one trip; none, no page.
        val weekend = engine.isWeekendDayKeys((dayKeys + teamDayKeys).distinct(), zone) ?: return unavailable
        val todayOff = byDay.getValue(today)
        val awayToday = todayOff.count { it.kind == "approvedFull" || it.kind == "approvedHalf" }

        // The balance (known issue #15): never shown without the pay record, the bank holidays of its own leave years (a
        // month browsed elsewhere does not count) or the adjustments (iOS review r306 #9).
        val rangeStatus = rangeYears?.let { holidays.status(it) }
        val balance = when {
            pay is PayRecord.Unavailable -> LeaveBalance.PayRecordUnavailable
            balanceBase == null || rangeStatus == null -> LeaveBalance.Loading
            rangeStatus == HolidayStatus.Loading -> LeaveBalance.Loading
            rangeStatus == HolidayStatus.Missing -> LeaveBalance.HolidaysMissing
            adjustments !is Adjustments.Rows -> LeaveBalance.Loading
            adjustments.failed -> LeaveBalance.AdjustmentsFailed
            else -> {
                val bookings = mineRecords.map { record ->
                    JsonObject(listOf("startDayKey", "endDayKey", "timeSlot", "status").mapNotNull { key -> record[key]?.let { key to it } }.toMap())
                }
                val adjustmentRows = adjustments.rows.map { JsonObject(mapOf("days" to (it["days"] ?: JsonNull), "yearKey" to (it["yearKey"] ?: JsonNull))) }
                val answer = engine.annualLeaveBalance(JsonObject(balanceBase + mapOf(
                    "bookings" to JsonArray(bookings),
                    "nonWorkingDayKeys" to JsonArray(nonWorking.map(::JsonPrimitive)),
                    "adjustments" to JsonArray(adjustmentRows),
                ))) ?: return unavailable
                // The person's own balance: they may see their own employment type (iOS `showsEmploymentType` true).
                val notes = engine.annualLeaveBalanceNotes(answer, showsEmploymentType = true) ?: return unavailable
                val adjusted = answer["adjustmentDays"]?.takeIf { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { d -> d != 0.0 } == true }
                val label = adjusted?.let { engine.annualLeaveAdjustmentLabel(it) ?: return unavailable }
                LeaveBalance.Shown(answer, notes, label)
            }
        }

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
            users = users.items + team.cataloguePeople,
            balance = balance,
            bankHolidays = holidays.holidays.associate { it.dayKey to it.name },
            bankHolidayStatus = holidays.status(shownYears),
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            waitingDays = waitingDays,
            weekendDayKeys = weekend,
        )
    }
}

/**
 * [this], but if no value [known] accepts comes within [ms], [fallback] is sent; values that are not yet known are then
 * held back, and a known value still replaces the fallback when it comes.
 */
internal fun <T> Flow<T>.orAfter(ms: Long, fallback: T, known: (T) -> Boolean): Flow<T> = channelFlow {
    val lock = Mutex()
    var settled = false
    var timedOut = false
    val timer = launch {
        delay(ms)
        lock.withLock { if (!settled) { timedOut = true; send(fallback) } }
    }
    collect { value ->
        lock.withLock {
            if (known(value)) {
                settled = true
                timer.cancel()
                send(value)
            } else if (!timedOut && !settled) {
                send(value)
            }
        }
    }
}
