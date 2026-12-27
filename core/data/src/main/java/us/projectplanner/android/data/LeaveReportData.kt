package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveEmploymentInput
import us.projectplanner.android.rulebook.annualLeaveReportYearMonths
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.canViewAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.leaveDaysTexts
import us.projectplanner.android.rulebook.leaveReportRows
import us.projectplanner.android.rulebook.leaveReportYears
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.leaveReportFirstDayKey
import us.projectplanner.android.rulebook.memberDetailsNotLoadedMessage
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text

/** The Annual leave report, read only. */
sealed interface LeaveReportState {
    data object Loading : LeaveReportState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : LeaveReportState

    /** Not an account, or `canViewAnnualLeaveAdjustments` says the viewer may not see their leave history: nothing is shown. */
    data object NotOnTeam : LeaveReportState

    /** As [NotOnTeam], but the people were not read, for [why]: nobody knows whether they are on it (known issue 1410). */
    data class Unread(val why: NotRead) : LeaveReportState

    /**
     * What this company keeps of somebody whose own company is another one could not be read, so their leave year here is not
     * known (RULEBOOK §4.4, §11, 1.195.0): no days. [message]: `MEMBER_DETAILS_NOT_LOADED_MESSAGE`.
     */
    data class DetailsNotRead(val message: String) : LeaveReportState

    data class Ready(
        /** The person's users row (`parseUserDocument`). */
        val user: JsonObject,
        /** `leaveReportYears`, newest first: `{ startDayKey, endDayKey, yearKey }`. */
        val years: List<JsonObject>,
        /** The chosen year (the asked one when offered, else the newest), or null when no year is offered. */
        val selected: JsonObject?,
        /** `leaveReportRows` for [selected]: `{ rows: [{ id, startDayKey, endDayKey, timeSlot, status, days }], totalDays }`. */
        val report: JsonObject?,
        /** [report]'s total in words, "5 days" (`leaveDaysText`, 1.144.0 P20); no year chosen: that of 0. */
        val totalText: String,
        /** Each of [report]'s rows' days in words, in its order. */
        val rowDaysTexts: List<String>,
        val fromCache: Boolean,
        val failedSources: Int,
        /**
         * Some bank holidays of [selected] could not be loaded: [report] was counted without them (as iOS counts with
         * what `BankHolidayService` has). The page says nothing of it, as the website and iOS (known issue #95).
         */
        val holidaysMissing: Boolean = false,
        /** No leave record is on this phone and none was read: [report] and its total then say nothing (known issue 1410). */
        val unread: NotRead? = null,
    ) : LeaveReportState
}

/**
 * The Annual leave report (iOS `HolidayReportView`), read only: the person's approved leave in a leave year.
 *
 * - The leave year's months: `annualLeaveReportYearMonths` (the balance's year) over the person's users row, the
 *   organisation's `parseAnnualLeaveDefaults`, and the employment input `annualLeaveEmploymentInput` from the pay
 *   profile (`payProfilePath`) while `securitySwitchOn(…, "privatePay")`, as iOS `AnnualLeaveEmploymentModel`.
 * - The years: `leaveReportYears` from `leaveReportFirstDayKey` (1.133.0, P29 pt 3: the earlier of the person's start
 *   date and their oldest leave record, else today). Kotlin never picks the first day itself.
 * - The rows: `leaveReportRows` under every id the person goes by (`personIdSet` and `bookingIdsForAccount`).
 *
 * Only an account whose leave history `canViewAnnualLeaveAdjustments` lets the viewer see is reported (the subject
 * themself, an admin, or their line manager), as web `OperativeAnnualLeaveCalendar`.
 *
 * Bank holidays: the organisation region's (`bankHolidaysForRegion`, through [bankHolidays]) for the calendar years of
 * the chosen leave year are `leaveReportRows`' non-working days, as iOS passes `OrganizationBankHolidays.dayKeys`. iOS
 * has them loaded when the organisation opens; Android loads them here, so the report waits while they load (it is
 * only figures: a total that drops a day a moment later would mislead), and when one could not be had it is counted
 * without it, silently, as the website and iOS ([LeaveReportState.Ready.holidaysMissing]; known issue #95, Q149).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LeaveReportData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    /** `platformConfig/app` with where each answer came from ([PlatformConfigRepository.configSnapshots]). */
    platformConfig: Flow<PlatformConfigSnapshot>,
    bankHolidays: BankHolidays,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /**
     * How long to wait for `platformConfig/app` from the server before reading the switches as off (iOS waits 5 s too),
     * and for the pay profile from the server before reading it as not read.
     */
    private val switchWaitMs: Long = 5_000,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs).shareIn(scope, sharing, 1)

    /** The calendar years whose bank holidays the report has asked for (the leave years chosen so far). */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** The region's bank holidays, loaded on their own. */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays
        .watch(organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears, asked = org.asked)
        .stateIn(scope, sharing, BankHolidayYears())

    /**
     * The config as read, or [Unread] until it is (then, after [switchWaitMs], as missing: the switches read as off).
     * A "no document" from the phone's cache only, or a failed read, is not a read: the wait decides, so private pay is
     * never read as off before the server had its 5 s (iOS reads `platformConfig/app` from the server).
     */
    private sealed interface ConfigRead {
        data object Unread : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    /** `securitySwitchOn(config, org, "privatePay")`: true / false, null with no answer; [Waiting] before the read. */
    private val privatePay: Flow<Any?> = combine(
        platformConfig
            .map<PlatformConfigSnapshot, ConfigRead?> { snap -> if (snap.failed || (snap.config == null && snap.fromCache)) null else ConfigRead.Read(snap.config) }
            .filterNotNull()
            .onStart { emit(ConfigRead.Unread) },
        flow { emit(false); delay(switchWaitMs); emit(true) },
    ) { read, waited ->
        when {
            read is ConfigRead.Read -> read.config to true
            waited -> null to true
            else -> null to false
        }
    }.distinctUntilChanged()
        .mapLatestAgain<Pair<JsonObject?, Boolean>, Any?>(org.asked, { it == null }) { (config, known) -> if (!known) Waiting else engine.securitySwitchOn(config, session.organizationId, "privatePay") }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private data object Waiting

    /**
     * The pay profile read: `On(read, profile)` while private pay is on, [Off] when it is off. [On.profile] is the
     * rulebook reader's answer (`parsePayProfileDocument`: `{ subjectId, fields }`), null when no document was found.
     */
    private sealed interface PayRead {
        data object Loading : PayRead
        data object RulesUnavailable : PayRead
        data object Off : PayRead
        data class On(val read: Boolean, val profile: JsonObject?) : PayRead
    }

    /** iOS `AnnualLeaveEmploymentModel.load`: `payProfiles/{id}` for the person's id then each former id, first found. */
    private fun payProfile(ids: List<String>, elsewhere: Boolean): Flow<PayRead> = privatePay.flatMapLatest { on ->
        when {
            on == Waiting -> flowOf(PayRead.Loading)
            // Of somebody whose own company is another one the type is on this company's profile with private pay off too (1.195.0).
            on == false && !elsewhere -> flowOf(PayRead.Off)
            on is Boolean -> flow { emit(ids.map { id -> engine.payProfilePath(session.organizationId, id) }) }.flatMapLatest { paths ->
                if (paths.any { it == null }) flowOf<PayRead>(PayRead.RulesUnavailable)
                else combine(
                    listener.listenPayProfiles(paths.filterNotNull()),
                    flow { emit(false); delay(switchWaitMs); emit(true) },
                ) { rows, waited ->
                    // Read only once the server answered (iOS reads `.server`); a read refused under the person's own id
                    // counts as not read (iOS `read: false`). With only the phone's copy, wait up to [switchWaitMs] for the
                    // server, then not read. The document is read by the rulebook's `parsePayProfileDocument`, as Annual
                    // leave and My Profile (AGENTS.md Rule 0); with no answer from the reader, "Couldn't load the rules"
                    // (known issue #111). Stricter than iOS, whose `AnnualLeaveEmploymentModel` passes the raw document
                    // (`readPayProfileForLeave`) as `fields` (proposal P167); the figures agree, since the rule reads only
                    // the three employment fields the reader keeps.
                    when (val answer = payProfileAnswer(rows)) {
                        PayProfileAnswer.Waiting -> if (waited) PayRead.On(read = false, profile = null) else PayRead.Loading
                        PayProfileAnswer.Unread -> PayRead.On(read = false, profile = null)
                        is PayProfileAnswer.Answered -> {
                            val stored = answer.document
                            if (stored == null) PayRead.On(read = true, profile = null)
                            else engine.parsePayProfileDocument(stored.id, stored.data)?.let { PayRead.On(read = true, profile = it) } ?: PayRead.RulesUnavailable
                        }
                    }
                }
            }
            else -> flowOf(PayRead.RulesUnavailable)
        }
    }

    /**
     * The input of `annualLeaveEmploymentInput({ person, payProfile, privatePay, payProfileRead })`; [profile] is
     * `parsePayProfileDocument`'s answer or null. Only passes values in: the rule decides what counts.
     */
    private fun employmentInput(person: JsonObject, profile: JsonObject?, privatePay: Boolean, payProfileRead: Boolean, companies: LeaveCompanies?) =
        LeaveBalanceInputs.employmentInput(LeavePayRecord.On(profile, payProfileRead, privatePay), person, companies)

    /** The person's own id and former ids, from the users list, for the pay-profile read, and whether their own company is another one. */
    private fun payIds(userId: String): Flow<Pair<List<String>, Boolean>> = org.users.map { live ->
        val row = (live as? Live.Rows)?.items?.firstOrNull { it.text("id") == userId }
        val ids = listOf(userId) + ((row?.get("formerUserIds") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) } ?: emptyList())
        ids to (row?.detailsHere != null)
    }.distinctUntilChanged()

    /** The report for [userId], the year starting [selectedYearStart] (null: the newest). */
    fun state(userId: String, selectedYearStart: String?): Flow<LeaveReportState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.leave,
            payIds(userId).flatMapLatest { (ids, elsewhere) -> payProfile(ids, elsewhere) }, privatePay, holidays, midnight,
        )
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(userId, selectedYearStart, values) }
            .startedAgain(org.asked) { it == LeaveReportState.RulesUnavailable }
            .distinctUntilChanged()
    }

    private suspend fun build(userId: String, selectedYearStart: String?, values: List<Any?>): LeaveReportState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 5).map { it as Live? }
        val pay = values[5] as PayRead
        val privatePayOn = values[6]
        val holidays = values[7] as BankHolidayYears
        val now = values[8] as Long
        val unavailable = LeaveReportState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || pay is PayRead.RulesUnavailable) return unavailable
        if (holidays.rulesUnavailable) return unavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null } || pay is PayRead.Loading) return LeaveReportState.Loading
        val (orgDoc, users, operatives, leave) = lists.map { it as Live.Rows }
        val zone = session.timeZone

        val team = LeaveTeam.of(engine, session, viewer.viewer, users.items, operatives.items) ?: return unavailable
        // The report is per account (iOS `HolidayReportView(user:)`). Web also shows it for a catalogue person with no
        // account to admins; Android doesn't yet (known issue #28).
        val notOnTeam = users.missingNotRead()?.let(LeaveReportState::Unread) ?: LeaveReportState.NotOnTeam
        val user = users.items.firstOrNull { it.text("id") == userId } ?: return notOnTeam
        // Who may see it: `canViewAnnualLeaveAdjustments`, as web `OperativeAnnualLeaveCalendar` gates its report button.
        val allowed = engine.canViewAnnualLeaveAdjustments(team.viewer, user, users.items) ?: return unavailable
        if (!allowed) return notOnTeam
        // Their leave year in this company: not known until what it keeps of them is read.
        if (user.detailsHere == MemberDetailsRead.Failed) return engine.memberDetailsNotLoadedMessage()?.let(LeaveReportState::DetailsNotRead) ?: unavailable
        if (!LeaveBalanceInputs.settingsRead(user)) return LeaveReportState.Loading

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable

        // The employment input (iOS `AnnualLeaveEmployment(user)` laid over by the pay profile), as the balances' own.
        val stored = LeaveBalanceInputs.storedEmployment(user)
        // `annualLeaveEmploymentInput` (LeaveRules.kt), with the pay profile as the reader gave it, as Annual leave does.
        val employmentInput = when (pay) {
            PayRead.Off -> employmentInput(stored, null, privatePay = false, payProfileRead = false, companies = null)
            is PayRead.On -> employmentInput(stored, pay.profile, privatePay = privatePayOn == true, payProfileRead = pay.read, leaveCompanies(session, user))
            else -> return unavailable
        }
        val employment = engine.annualLeaveEmploymentInput(employmentInput) ?: return unavailable

        // iOS: `currentOrganization?.settings.annualLeaveDefaults ?? .default`, filled from the document's top-level
        // `annualLeaveDefaults` (`organizationSettingsFromOrgDocument`, known issue #103).
        val defaultsData = organizationAnnualLeaveDefaultsMap(orgDoc.items.firstOrNull())
        val defaults = engine.parseAnnualLeaveDefaults(defaultsData) ?: return unavailable
        val monthsInput = buildMap<String, JsonElement> {
            put("onDayKey", JsonPrimitive(today))
            put("timeZone", JsonPrimitive(zone))
            user["annualLeaveEnabled"]?.let { put("annualLeaveEnabled", it) }
            user["annualLeaveYearStartMonth"]?.let { put("startMonth", it) }
            user["annualLeaveYearEndMonth"]?.let { put("endMonth", it) }
            defaults["startMonth"]?.let { put("orgStartMonth", it) }
            defaults["endMonth"]?.let { put("orgEndMonth", it) }
            employment.value?.let { put("employment", it) }
        }
        val months = engine.annualLeaveReportYearMonths(JsonObject(monthsInput)) ?: return unavailable
        val startMonth = months["startMonth"] ?: return unavailable

        // Every id the person goes by (iOS `RulebookPeople.ownerIds` plus operative ids on their email).
        val ownerIds = engine.personIdSet(user, JsonArray(users.items)) ?: return unavailable
        val account = JsonObject(mapOf(
            "id" to JsonPrimitive(userId),
            "email" to (user["email"] ?: JsonNull),
            "formerIds" to (user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to JsonArray(ownerIds.map(::JsonPrimitive)),
        ))

        // The report's first day (1.133.0, P29 pt 3): `leaveReportFirstDayKey` over the person's start date and their
        // leave records (`leaveRecordsForAccount`), as iOS `HolidayReportView.firstDayKey` passes
        // `employmentStartDate` and `myBookings(account:operatives:)`. Earlier leave years can then be chosen.
        val records = engine.leaveRecordsForAccount(leave.items, account, OwnLeave.operativeRows(operatives.items)) ?: return unavailable
        val firstDay = engine.leaveReportFirstDayKey(
            employmentStartDayKey = user.text("employmentStartDayKey"),
            recordStartDayKeys = records.mapNotNull { it.text("startDayKey") },
            todayDayKey = today,
        ) ?: return unavailable
        val years = engine.leaveReportYears(firstDay, today, startMonth) ?: return unavailable
        val selected = years.firstOrNull { it.text("startDayKey") == selectedYearStart } ?: years.firstOrNull()
        val personIds = engine.bookingIdsForAccount(account, JsonArray(team.operativeRows)) ?: return unavailable
        // The chosen leave year's bank holidays: every calendar year from its first to its last day (the rulebook's
        // `leaveReportYears` bounds). Asked for here; the report waits for them, then counts with what loaded.
        val neededYears = selected?.let { year ->
            val first = year.text("startDayKey")?.take(4)?.toIntOrNull() ?: return unavailable
            val last = year.text("endDayKey")?.take(4)?.toIntOrNull() ?: return unavailable
            (first..maxOf(first, last)).toSet()
        }.orEmpty()
        holidayYears.update { it + neededYears }
        val holidayStatus = holidays.status(neededYears)
        if (holidayStatus == HolidayStatus.Loading) return LeaveReportState.Loading
        val nonWorking = holidays.dayKeys

        val report = selected?.let { year ->
            val start = year.text("startDayKey") ?: return unavailable
            engine.leaveReportRows(leave.items, personIds, start, startMonth, zone, nonWorking) ?: return unavailable
        }

        // The total, then each row's days, in the rulebook's words (iOS `formatDays`).
        val daysTexts = engine.leaveDaysTexts(leaveReportDays(report) ?: return unavailable) ?: return unavailable

        val read = listOf(orgDoc, users, operatives, leave)
        return LeaveReportState.Ready(
            user = user,
            years = years,
            selected = selected,
            report = report,
            totalText = daysTexts.first(),
            rowDaysTexts = daysTexts.drop(1),
            fromCache = read.any { it.fromCache },
            failedSources = read.sumOf { it.failedSources },
            holidaysMissing = holidayStatus == HolidayStatus.Missing,
            unread = leave.wholeNotRead(),
        )
    }
}

/** `leaveReportRows`' total, then each row's days, in its order; just 0 with no [report] (no year chosen). Null when any is not a number: never guessed. */
internal fun leaveReportDays(report: JsonObject?): List<Double>? {
    if (report == null) return listOf(0.0)
    fun JsonObject.days(name: String) = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    val rows = report["rows"] as? JsonArray ?: return null
    return listOf(report.days("totalDays") ?: return null) + rows.map { (it as? JsonObject)?.days("days") ?: return null }
}
