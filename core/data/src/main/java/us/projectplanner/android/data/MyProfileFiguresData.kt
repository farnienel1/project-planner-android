package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.MyProfileSummary
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveEmploymentInput
import us.projectplanner.android.rulebook.bookingLoadStart
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.organizationWeekStartDayKeyOf
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.leaveAllowanceDaysText
import us.projectplanner.android.rulebook.leaveDaysTexts
import us.projectplanner.android.rulebook.myProfileBankHolidayRange
import us.projectplanner.android.rulebook.myProfileSummary
import us.projectplanner.android.rulebook.parseAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull

/** My Profile's "Your figures" card (parity A18). iOS: `MyProfileFiguresCard`. */
sealed interface MyProfileFiguresState {
    /** Still loading: no card, as iOS shows nothing until `myProfileSummary` has answered. */
    data object Loading : MyProfileFiguresState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : MyProfileFiguresState

    /**
     * No card, and none will come until something changes: the person's leave adjustments could not be read (iOS and web
     * show nothing then, review r306 #9).
     */
    data object NotShown : MyProfileFiguresState

    /** [summary] is `myProfileSummary`'s answer as given; [hoursText] is `formatOverviewHours(summary.hoursThisWeek)`. */
    data class Ready(
        val summary: MyProfileSummary, val hoursText: String, val fromCache: Boolean, val leave: LeaveWords,
        /** What was not read ([NotRead]): that figure is a dash, never 0 and never the whole allowance. */
        val unread: Unread = Unread(),
    ) : MyProfileFiguresState

    /** Each list the figures count that was not read and of which the phone holds nothing; null: read. */
    data class Unread(val leave: NotRead? = null, val hours: NotRead? = null, val tasks: NotRead? = null, val qualifications: NotRead? = null)

    /**
     * The leave figure in the rulebook's words (P160): [remaining] "23 days" and [pending] "1 day" are `leaveDaysText`,
     * [used] "2.5" is `leaveAllowanceDaysText` (iOS writes the same in Swift, `MyProfileFiguresCard.daysText`).
     */
    data class LeaveWords(val remaining: String, val pending: String, val used: String)
}

/**
 * Where the person's pay record stands for the leave figure's employment type (iOS `AnnualLeaveEmploymentModel`).
 * Which type applies is the rulebook's (`annualLeaveEmploymentInput`); this only says what was read.
 */
sealed interface LeaveEmploymentRead {
    /** The switches or the pay record have not answered yet (at most a few seconds). */
    data object Waiting : LeaveEmploymentRead

    data object RulesUnavailable : LeaveEmploymentRead

    /** `privatePay` is off: the users document's own fields. */
    data object Off : LeaveEmploymentRead

    /**
     * `privatePay` is on. [profile]: `parsePayProfileDocument`'s answer, null when none is stored; [read] false when every
     * read failed or did not answer in time (iOS `payProfileRead` false). [privatePay]: false only for somebody whose own
     * company is another one: their type is on this company's profile with the switch off too (1.195.0).
     */
    data class PayRecord(val profile: JsonObject?, val read: Boolean, val privatePay: Boolean = true) : LeaveEmploymentRead
}

/** The person's own leave adjustments (iOS `AnnualLeaveAdjustmentsModel`). */
sealed interface AdjustmentsRead {
    data object Waiting : AdjustmentsRead
    data object RulesUnavailable : AdjustmentsRead

    /** The read was refused or failed: no figures (iOS `isLoaded` stays false; web "a refused read shows nothing"). */
    data object Failed : AdjustmentsRead

    /** `parseAnnualLeaveAdjustmentDocument` rows. */
    data class Rows(val rows: List<JsonObject>) : AdjustmentsRead
}

/** Everything one build of the card reads, as the readers give it. */
class MyProfileFiguresInputs(
    /** The signed-in person's `users/{uid}` document as stored. */
    val storedUser: JsonObject,
    /** The organisation document as stored; null when there is none. */
    val organization: JsonObject?,
    /** `parseUserDocument` rows of the organisation (unfolded). */
    val users: List<JsonObject>,
    /** `parseOperativeDocument` rows. */
    val operatives: List<JsonObject>,
    val managers: List<JsonObject>,
    /** `parseHolidayDocument` rows (organisation-zone day keys). */
    val leave: List<JsonObject>,
    /** `parseTaskDocument` rows. */
    val tasks: List<JsonObject>,
    /** `parseBookingDocument` and `parseManagerSiteBookingDocument` rows. */
    val bookings: List<JsonObject>,
    val managerBookings: List<JsonObject>,
    val employment: LeaveEmploymentRead,
    val adjustments: AdjustmentsRead,
    /** The region's bank holidays that have loaded, and which years could not be. */
    val holidays: BankHolidayYears,
    /** True once the card has waited [MyProfileFiguresData]'s few seconds for the bank holidays (iOS `waitCap`). */
    val holidayWaitOver: Boolean,
    val fromCache: Boolean = false,
    /**
     * The downloads the labour and manager booking rows came from ([Live.Rows.window]); null while unknown. The figures
     * wait until both cover this week's Monday, as iOS's launch download starts there (Android's starts today).
     */
    val bookingWindows: List<DownloadStart.From?> = listOf(DownloadStart.From(null), DownloadStart.From(null)),
    /**
     * [OrganizationData.downloadStartUnanswered]: the rulebook gave no answer for moving the download back to a day a
     * screen needs. A download that does not reach Monday is then "Couldn't load the rules — try again", not loading.
     */
    val downloadUnanswered: Boolean = false,
    /**
     * False when the rulebook gave no Monday when the card asked the download for it ([MyProfileFiguresData]'s week),
     * so the download was never asked to reach back: "Couldn't load the rules — try again", which asks again.
     */
    val mondayAsked: Boolean = true,
    /** [MyProfileFiguresState.Unread] of the lists above. */
    val unread: MyProfileFiguresState.Unread = MyProfileFiguresState.Unread(),
    /**
     * How far the read of what the open company keeps of the person is, their leave settings in it, when it is not their own
     * company (RULEBOOK §4.4, §11, 1.195.0); null: those are on [storedUser]. No figures before it is loaded.
     */
    val details: MemberDetailsRead? = null,
)

/**
 * Builds the card from plain inputs. Every figure is `myProfileSummary`'s (RULEBOOK §12); Kotlin only maps the readers'
 * rows into the script's plain rows, as iOS `MyProfileSummaryInput.build` maps its stores, and waits as iOS
 * `MyProfileFiguresCard.computeSummary` waits: for the bank holidays (or a few seconds), the pay record and the
 * adjustments.
 */
class MyProfileFiguresBuilder(
    private val engine: RulebookEngine,
    private val session: Session,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** The state, and the bank holiday years `myProfileBankHolidayRange` asked for (null before it answered). */
    data class Built(val state: MyProfileFiguresState, val holidayYears: List<Int>? = null)

    // Each kept until its list changes, so the midnight tick or another list's change does not ask again.
    @Volatile private var operativeRowsCache: Pair<List<JsonObject>, List<JsonObject>>? = null
    @Volatile private var labourDaysCache: Pair<List<JsonObject>, List<String?>>? = null
    @Volatile private var managerDaysCache: Pair<List<JsonObject>, List<String?>>? = null

    suspend fun build(inputs: MyProfileFiguresInputs): Built {
        val unavailable = Built(MyProfileFiguresState.RulesUnavailable)
        val zone = session.timeZone
        // `organizations/{orgId}.annualLeaveDefaults` (RULEBOOK §4.4): the top-level map, as iOS
        // `FirebaseBackend` (`data["annualLeaveDefaults"]`) and web `useMyProfileSummary` read it.
        val defaultsData = organizationAnnualLeaveDefaultsMap(inputs.organization)
        val defaults = engine.parseAnnualLeaveDefaults(defaultsData) ?: return unavailable
        val read = withDetailsRead(engine.parseUserDocument(session.uid, inputs.storedUser, defaultsData, zone) ?: return unavailable, inputs.details)
        val person = (LeaveBalanceInputs.withCarryOver(engine, read, defaults) ?: return unavailable).value ?: read
        val roster = engine.rosterPeople(inputs.users)?.people ?: return unavailable
        val stored = storedEmployment(person)
        val user = userRow(person, roster.firstOrNull { it.text("id") == session.uid }, stored)
        // iOS floors now to the minute (`nowMsFlooredToMinute`): never ahead of now, so no day boundary comes early.
        val now = nowMs().let { it - Math.floorMod(it, 60_000L) }
        val range = engine.myProfileBankHolidayRange(JsonObject(mapOf(
            "nowMs" to JsonPrimitive(now),
            "timeZone" to JsonPrimitive(zone),
            "user" to user,
            "leaveDefaults" to defaults,
        ))) ?: return unavailable
        val years = range.years
        fun built(state: MyProfileFiguresState) = Built(state, years)
        when (inputs.details) {
            // As the website: nothing of the card until this company's leave settings of them are read.
            MemberDetailsRead.Loading -> return Built(MyProfileFiguresState.Loading)
            MemberDetailsRead.Failed -> return Built(MyProfileFiguresState.NotShown)
            MemberDetailsRead.Loaded, null -> Unit
        }

        if (inputs.holidays.rulesUnavailable) return built(MyProfileFiguresState.RulesUnavailable)
        // iOS review r306 #2: the employment type from the pay record while `privatePay` is on.
        val employment: JsonElement = when (val read = inputs.employment) {
            LeaveEmploymentRead.Waiting -> return built(MyProfileFiguresState.Loading)
            LeaveEmploymentRead.RulesUnavailable -> return built(MyProfileFiguresState.RulesUnavailable)
            LeaveEmploymentRead.Off -> stored
            is LeaveEmploymentRead.PayRecord -> (engine.annualLeaveEmploymentInput(
                LeaveBalanceInputs.employmentInput(LeavePayRecord.On(read.profile, read.read, read.privatePay), stored, leaveCompanies(session, person)),
            ) ?: return built(MyProfileFiguresState.RulesUnavailable)).value ?: JsonNull
        }
        val adjustments = when (val read = inputs.adjustments) {
            AdjustmentsRead.Waiting -> return built(MyProfileFiguresState.Loading)
            AdjustmentsRead.RulesUnavailable -> return built(MyProfileFiguresState.RulesUnavailable)
            AdjustmentsRead.Failed -> return built(MyProfileFiguresState.NotShown)
            is AdjustmentsRead.Rows -> read.rows
        }
        // Until the bank holidays load, one inside a leave record could still count as leave: no figures yet (iOS
        // `bankHolidaysReady`), except after the few seconds' wait, when the figures use the years that did load.
        if (inputs.holidays.status(years) == HolidayStatus.Loading && !inputs.holidayWaitOver) return built(MyProfileFiguresState.Loading)
        // "Hours booked this week" counts from Monday: no figures until both booking downloads reach back to it, or a
        // download that started today would show too few hours first (`bookingLoadStart` decides what is covered).
        val weekStart = weekStartDayKey() ?: return built(MyProfileFiguresState.RulesUnavailable)
        // The download was never asked for Monday (no answer then): "try again" asks again (known issue #97 b).
        if (!inputs.mondayAsked) return built(MyProfileFiguresState.RulesUnavailable)
        for (window in inputs.bookingWindows) {
            when (covers(window ?: return built(MyProfileFiguresState.Loading), weekStart)) {
                null -> return built(MyProfileFiguresState.RulesUnavailable)
                // Not there yet: loading while the download moves back; no answer for the move is "try again" (#97 a).
                false -> return built(if (inputs.downloadUnanswered) MyProfileFiguresState.RulesUnavailable else MyProfileFiguresState.Loading)
                true -> Unit
            }
        }

        val operatives = operativeRows(inputs.operatives) ?: return built(MyProfileFiguresState.RulesUnavailable)
        val labourDays = dayKeys(inputs.bookings, labourDaysCache)?.also { labourDaysCache = inputs.bookings to it }
            ?: return built(MyProfileFiguresState.RulesUnavailable)
        val managerDays = dayKeys(inputs.managerBookings, managerDaysCache)?.also { managerDaysCache = inputs.managerBookings to it }
            ?: return built(MyProfileFiguresState.RulesUnavailable)
        val input = JsonObject(mapOf(
            "nowMs" to JsonPrimitive(now),
            "timeZone" to JsonPrimitive(zone),
            "viewer" to JsonObject(mapOf("id" to JsonPrimitive(session.uid), "email" to (person["email"] ?: JsonNull))),
            "user" to user,
            "roster" to JsonArray(inputs.users),
            "operatives" to JsonArray(operatives),
            "managers" to JsonArray(inputs.managers.map { row ->
                JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
            }),
            "leaveDefaults" to defaults,
            "holidays" to JsonArray(inputs.leave),
            "nonWorkingDayKeys" to JsonArray(inputs.holidays.dayKeys.map(::JsonPrimitive)),
            "leaveAdjustments" to JsonArray(adjustments.map { row ->
                JsonObject(mapOf("days" to (row["days"] ?: JsonNull), "yearKey" to (row["yearKey"] ?: JsonNull)))
            }),
            "leaveEmployment" to employment,
            "tasks" to JsonArray(inputs.tasks.map(::taskRow)),
            "bookings" to JsonArray(inputs.bookings.zip(labourDays) { booking, day ->
                bookingRow(booking, "operativeId", day, withStatus = true)
            }),
            "managerSiteBookings" to JsonArray(inputs.managerBookings.zip(managerDays) { booking, day ->
                bookingRow(booking, "userId", day, withStatus = false)
            }),
            // The organisation document itself: `myProfileSummary` reads its working hours with
            // `parsePayrollTimePolicyState` (iOS passes that state already read; web passes the document, as here).
            "policyState" to (inputs.organization ?: JsonObject(emptyMap())),
        ))
        val summary = engine.myProfileSummary(input) ?: return built(MyProfileFiguresState.RulesUnavailable)
        val hours = engine.formatOverviewHours(summary.hoursThisWeek) ?: return built(MyProfileFiguresState.RulesUnavailable)
        val days = engine.leaveDaysTexts(listOf(summary.leave.remaining ?: 0.0, summary.leave.pending)) ?: return built(MyProfileFiguresState.RulesUnavailable)
        val used = engine.leaveAllowanceDaysText(summary.leave.usedThisYear) ?: return built(MyProfileFiguresState.RulesUnavailable)
        return built(MyProfileFiguresState.Ready(summary, hours, inputs.fromCache, MyProfileFiguresState.LeaveWords(days[0], days[1], used), inputs.unread))
    }

    /**
     * The Monday of the organisation's week holding today (`organizationWeekDayKeys`, organisation zone, never the
     * phone's). Null without an answer.
     */
    suspend fun weekStartDayKey(): String? {
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return null
        return engine.organizationWeek(today, session.timeZone)?.let(::organizationWeekStartDayKeyOf)
    }

    /**
     * Whether a booking download starting at [window] holds [dayKey]: `bookingLoadStart` with that start as what is
     * loaded asks for no reload. Null without an answer.
     */
    internal suspend fun covers(window: DownloadStart.From, dayKey: String): Boolean? {
        val fromMs = window.fromMs ?: return true
        val loadedFrom = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(fromMs), session.timeZone) ?: return null
        return engine.bookingLoadStart(loadedFrom, listOf(dayKey))?.let { !it.reload }
    }

    /**
     * The person's users document fields the figures read, as iOS `MyProfileSummaryInput.userRow` passes them, from
     * `parseUserDocument`'s answer (read with the organisation's leave defaults). [rosterRow] is the person's
     * `rosterPeople` row, for `sameEmailUserIds`. A data mapping, not a rule.
     */
    private fun userRow(person: JsonObject, rosterRow: JsonObject?, employment: JsonObject): JsonObject = JsonObject(buildMap {
        put("id", JsonPrimitive(session.uid))
        put("email", person["email"] ?: JsonNull)
        put("formerUserIds", person["formerUserIds"] ?: JsonArray(emptyList()))
        put("sameEmailUserIds", rosterRow?.get("sameEmailUserIds") ?: JsonArray(emptyList()))
        for (key in USER_FIELDS) person[key]?.let { put(key, it) }
        person["assignedManagerUserId"]?.takeUnless { it is JsonNull }?.let { put("assignedManagerUserId", it) }
        person["annualLeaveYearAllowance"]?.takeUnless { it is JsonNull }?.let { put("annualLeaveYearAllowance", it) }
        person["annualLeaveYearAllowanceKey"]?.takeUnless { it is JsonNull }?.let { put("annualLeaveYearAllowanceKey", it) }
        // `parseUserDocument`'s `employmentStartDayKey` is iOS `AppUser.employmentStartDate` (an organisation day key).
        person["employmentStartDayKey"]?.takeUnless { it is JsonNull }?.let { put("employmentStartDate", it) }
        putAll(employment)
    })

    /** iOS `AnnualLeaveEmployment(user).json`: the stored type and any scheduled change. */
    private fun storedEmployment(person: JsonObject) = JsonObject(listOfNotNull(
        "employmentType" to (person["employmentType"] ?: JsonNull),
        "employmentTypeTransitionFrom" to (person["employmentTypeTransitionFrom"] ?: JsonNull),
        "employmentTypeEffectiveAt" to (person["employmentTypeEffectiveAtMs"] ?: JsonNull),
    ).filter { it.second != JsonNull }.toMap())

    /**
     * Each operatives row as iOS `Operative.rulebookQualificationRow` passes it ([qualificationExpiryOperative], as every
     * page's). Kept until the operatives change. Null without an answer.
     */
    private suspend fun operativeRows(operatives: List<JsonObject>): List<JsonObject>? {
        operativeRowsCache?.takeIf { it.first == operatives }?.let { return it.second }
        val rows = engine.qualificationExpiryOperatives(operatives) ?: return null
        operativeRowsCache = operatives to rows
        return rows
    }

    /**
     * Each booking's organisation day (`dayKeyInOrganizationZone` of its stored moment, in trips of 250), as iOS passes
     * `OrganizationRulebookContext.dayKey(booking.date)`. A booking with no moment has no day. Null when any moment had no
     * answer (never a booking left without its day).
     */
    private suspend fun dayKeys(bookings: List<JsonObject>, cache: Pair<List<JsonObject>, List<String?>>?): List<String?>? {
        cache?.takeIf { it.first == bookings }?.let { return it.second }
        val moments = bookings.map { (it["dateMs"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() }
        val known = moments.filterNotNull()
        val days = engine.dayKeysInOrganizationZone(known.map(DailyOverviewInput::iso), session.timeZone) ?: return null
        val iterator = days.iterator()
        return moments.map { if (it == null) null else iterator.next() }
    }

    private fun taskRow(task: JsonObject) = JsonObject(mapOf(
        "status" to (task["status"] ?: JsonNull),
        // `parseTaskDocument`'s `dueDateMs` is the stored moment iOS passes as `dueDate` (epoch ms).
        "dueDate" to (task["dueDateMs"] ?: JsonNull),
        "assignedOperativeIds" to (task["assignedOperativeIds"] ?: JsonArray(emptyList())),
        "assignedOperativeId" to (task["assignedOperativeId"] ?: JsonNull),
        "assignedManagerIds" to (task["assignedManagerIds"] ?: JsonArray(emptyList())),
        "assignedManagerId" to (task["assignedManagerId"] ?: JsonNull),
    ))

    private fun bookingRow(booking: JsonObject, personField: String, dayKey: String?, withStatus: Boolean) = JsonObject(buildMap {
        put(personField, booking[personField] ?: JsonNull)
        put("dayKey", dayKey?.let(::JsonPrimitive) ?: JsonNull)
        if (withStatus) put("status", booking["status"] ?: JsonNull)
        put("timeSlot", booking["timeSlot"] ?: JsonNull)
        put("workStartTime", booking["workStartTime"] ?: JsonNull)
        put("workEndTime", booking["workEndTime"] ?: JsonNull)
        put("isBreakRemoved", booking["isBreakRemoved"] ?: JsonPrimitive(false))
    })

    private companion object {
        /** The `parseUserDocument` fields iOS `userRow` always passes. */
        val USER_FIELDS = listOf(
            "annualLeaveEnabled", "annualLeaveDaysPerYear", "annualLeaveYearStartMonth", "annualLeaveYearEndMonth",
            "annualLeaveCarriesOver", "assignedManagerUserIds", "hasNoLineManager", "isActive",
        )
    }
}

/** The session lists the card reads: [OrganizationData]'s ([of]), or a test's. Each is null while it loads. */
class MyProfileFiguresLists(
    val users: Flow<Live?>,
    val operatives: Flow<Live?>,
    val managers: Flow<Live?>,
    val leave: Flow<Live?>,
    val tasks: Flow<Live?>,
    /** Labour and manager bookings, each with its download ([Live.Rows.window]). */
    val bookings: Flow<Live?>,
    val managerBookings: Flow<Live?>,
    /** [OrganizationData.downloadStartUnanswered]: no rulebook answer for moving the booking download back. */
    val downloadUnanswered: Flow<Boolean> = flowOf(false),
) {
    companion object {
        fun of(org: OrganizationData) = MyProfileFiguresLists(
            org.users, org.operatives, org.managers, org.leave, org.tasks, org.bookings, org.managerBookings,
            org.downloadStartUnanswered,
        )
    }
}

/**
 * My Profile's "Your figures" card, live (RULEBOOK 1.35.0 §12; iOS `MyProfileFiguresCard`, web `useMyProfileSummary`).
 * Reads the session's lists ([MyProfileFiguresLists]: people, operatives, managers, leave, tasks, labour and manager
 * bookings), the person's own `users/{uid}` and organisation documents, their pay record while `privatePay` is on, their
 * leave adjustments and the region's bank holidays, and hands them to [MyProfileFiguresBuilder]. Kotlin decides nothing.
 *
 * Before the first build it asks [need] for this week's Monday (`organizationWeekDayKeys`), as iOS's launch download
 * starts there; the figures wait until the booking downloads reach it. [retry] reads the switches, the pay record, the
 * adjustments and the bank holidays again, not just the answers already held, and asks the rulebook again for this
 * week's Monday and for where the booking download starts ([retryDownload]).
 *
 * @param watchHolidays [BankHolidays.watch]: the region's holidays for the organisation document and the years asked.
 * @param need asks the session's booking download for these organisation days (`SessionDataViewModel.need`).
 * @param waitMs how long the card waits for the switches, the pay record, the adjustments and the bank holidays (iOS
 *   waits 5 s for the switches and the bank holidays).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyProfileFiguresData(
    private val engine: RulebookEngine,
    private val lists: MyProfileFiguresLists,
    private val listener: PlannedListener,
    private val session: Session,
    private val watchHolidays: (Flow<JsonObject?>, Flow<Set<Int>>) -> Flow<BankHolidayYears>,
    /** `platformConfig/app` with where each answer came from, for the `privatePay` switch. Collected afresh each try. */
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val need: (List<String>) -> Unit,
    scope: CoroutineScope,
    /** [OrganizationData.retryDownloadStart]: "try again" also asks the rulebook again where the download starts. */
    private val retryDownload: () -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val waitMs: Long = 5_000,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    private val builder = MyProfileFiguresBuilder(engine, session, nowMs)

    /**
     * The person's own `users/{uid}`, live (as `AccountData.storedUser`); the session's copy until it answers. In
     * another company each snapshot is read as that company sees it ([sessionUserDocument], review M2), with its own details
     * of them ([ownDocument]).
     */
    private val storedUser: Flow<OwnDocument> = ownDocument(engine, listener, session)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    /**
     * The organisation's day, moving on at its midnight, with the Monday of its week; [need] is asked for that Monday
     * before the figures are built from it. Made afresh for each try, so "try again" asks for the Monday again when
     * the rulebook had no answer for it (known issue #97 b), not only at the organisation's next midnight.
     */
    private fun week(): Flow<Pair<Long, String?>> = organizationMidnights(engine, session.timeZone, nowMs)
        .mapLatest { now -> now to builder.weekStartDayKey() }
        .onEach { (_, monday) -> monday?.let { need(listOf(it)) } }

    /**
     * The `privatePay` switch, then the pay record (iOS `AnnualLeaveEmploymentModel`): a copy of `platformConfig/app`
     * (cached or the server's) or the server's "none" is an answer; a cache-only "none" is not. If nothing better comes
     * within [waitMs], `securitySwitchOn` is asked with no document, as the iPhone (`waitForSwitches`, the same 5 s) and
     * the website (`securitySwitchesReady`, 3 s) do, and as [LeaveBalanceSource]; the real answer still replaces it when
     * it comes (known issues #30, #97). While it is on, `payProfiles/{id}` for the person's id, then their former ids
     * (`payProfilePath`), the first that exists. A read that fails everywhere, or has only the phone's cache after
     * [waitMs], is "not read".
     */
    private fun employment(): Flow<LeaveEmploymentRead> = platformConfig
        .map { if (it.failed || it.config != null || !it.fromCache) Gate.Known(it.config) else Gate.Waiting }
        .orAfter(waitMs, Gate.Known(null)) { it is Gate.Known }
        .distinctUntilChanged()
        .mapLatest { gate ->
            when (gate) {
                Gate.Waiting -> Switch.Waiting
                is Gate.Known -> when (engine.securitySwitchOn(gate.config, session.organizationId, "privatePay")) {
                    null -> Switch.RulesUnavailable
                    false -> Switch.Off
                    true -> Switch.On
                }
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { switch ->
            when (switch) {
                Switch.Waiting -> flowOf(LeaveEmploymentRead.Waiting)
                Switch.RulesUnavailable -> flowOf(LeaveEmploymentRead.RulesUnavailable)
                Switch.Off ->
                    if (session.otherCompany?.details == null) flowOf(LeaveEmploymentRead.Off)
                    else payRecord().map { if (it is LeaveEmploymentRead.PayRecord) it.copy(privatePay = false) else it }
                Switch.On -> payRecord()
            }
        }
        .onStart { emit(LeaveEmploymentRead.Waiting) }

    private sealed interface Gate {
        data object Waiting : Gate
        data class Known(val config: JsonObject?) : Gate
    }

    private enum class Switch { Waiting, RulesUnavailable, Off, On }

    private fun payRecord(): Flow<LeaveEmploymentRead> = flow {
        val former = (session.user["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.ifEmpty { null } }.orEmpty()
        val paths = (listOf(session.uid) + former).distinct().map { engine.payProfilePath(session.organizationId, it) }
        if (paths.any { it == null }) {
            emit(LeaveEmploymentRead.RulesUnavailable)
            return@flow
        }
        emit(LeaveEmploymentRead.Waiting)
        listener.listenPayProfiles(paths.filterNotNull())
            .mapLatest(::payRecordOf)
            .orAfter(waitMs, LeaveEmploymentRead.PayRecord(null, read = false)) { it !is LeaveEmploymentRead.Waiting }
            .collect { emit(it) }
    }

    private suspend fun payRecordOf(reads: List<PlannedRows>): LeaveEmploymentRead = when (val answer = payProfileAnswer(reads)) {
        PayProfileAnswer.Waiting -> LeaveEmploymentRead.Waiting
        // iOS `payProfileRead` false (the rulebook decides what that means for the figure).
        PayProfileAnswer.Unread -> LeaveEmploymentRead.PayRecord(null, read = false)
        is PayProfileAnswer.Answered -> {
            val stored = answer.document
            if (stored == null) LeaveEmploymentRead.PayRecord(null, read = true)
            else engine.parsePayProfileDocument(stored.id, stored.data)?.let { LeaveEmploymentRead.PayRecord(it, read = true) }
                ?: LeaveEmploymentRead.RulesUnavailable
        }
    }

    /**
     * The person's adjustments: `userId == uid` (iOS `MyProfileFiguresCard` listens to the account id, as web
     * `useAnnualLeaveAdjustments(orgId, user.id)`), read by `parseAnnualLeaveAdjustmentDocument`. A refused or failed read
     * is [AdjustmentsRead.Failed]; an empty answer from the phone's cache alone counts as failed after [waitMs].
     */
    private fun adjustments(): Flow<AdjustmentsRead> = flow {
        val collection = (engine.constant("ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION").valueOrNull() as? JsonPrimitive)?.content
        if (collection == null) {
            emit(AdjustmentsRead.RulesUnavailable)
            return@flow
        }
        listener.listen(session.organizationId, listOf(PlannedQuery.Where(collection, "userId", "==", listOf(session.uid))))
            .mapLatest { rows ->
                when {
                    rows.failedSources > 0 -> AdjustmentsRead.Failed
                    rows.fromCache && rows.documents.isEmpty() -> AdjustmentsRead.Waiting
                    else -> engine.parseAnnualLeaveAdjustments(rows.documents)?.let(AdjustmentsRead::Rows) ?: AdjustmentsRead.RulesUnavailable
                }
            }
            .orAfter(waitMs, AdjustmentsRead.Failed) { it !is AdjustmentsRead.Waiting }
            .collect { emit(it) }
    }.onStart { emit(AdjustmentsRead.Waiting) }.distinctUntilChanged()

    /** The bank holiday years `myProfileBankHolidayRange` asked for. */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** iOS `loadBankHolidays`' `waitCap`: after [waitMs] the figures show with the bank holidays that have loaded. */
    private fun holidayWait(): Flow<Boolean> = flow {
        emit(false)
        delay(waitMs)
        emit(true)
    }

    /** Bumped by [retry]: every read below is made again. */
    private val attempts = MutableStateFlow(0)

    /** "Couldn't load the rules — try again": reads the switches, pay record, adjustments and bank holidays again. */
    fun retry() {
        retryDownload()
        attempts.update { it + 1 }
    }

    val state: Flow<MyProfileFiguresState> = attempts
        .flatMapLatest { gather() }
        .distinctUntilChanged()

    /** One try: fresh reads of what can fail on its own (the switches, pay record, adjustments, bank holidays). */
    private fun gather(): Flow<MyProfileFiguresState> {
        val holidays = watchHolidays(organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)
        return combine(
            listOf<Flow<Any?>>(
                storedUser, organizationDocument, lists.users, lists.operatives, lists.managers, lists.leave, lists.tasks,
                lists.bookings, lists.managerBookings, employment(), adjustments(), holidays, holidayWait(), week(),
                lists.downloadUnanswered,
            ),
        ) { it.toList() }
            .mapLatest(::build)
    }

    private suspend fun build(values: List<Any?>): MyProfileFiguresState {
        val own = values[0] as OwnDocument
        val lists = values.subList(1, 9).map { it as Live? }
        if (lists.any { it is Live.RulesUnavailable }) return MyProfileFiguresState.RulesUnavailable
        if (lists.any { it == null }) return MyProfileFiguresState.Loading
        val rows = lists.map { it as Live.Rows }
        val built = builder.build(MyProfileFiguresInputs(
            storedUser = own.user,
            details = own.details,
            organization = rows[0].items.firstOrNull(),
            users = rows[1].items,
            operatives = rows[2].items,
            managers = rows[3].items,
            leave = rows[4].items,
            tasks = rows[5].items,
            bookings = rows[6].items,
            managerBookings = rows[7].items,
            employment = values[9] as LeaveEmploymentRead,
            adjustments = values[10] as AdjustmentsRead,
            holidays = values[11] as BankHolidayYears,
            holidayWaitOver = values[12] as Boolean,
            fromCache = rows.any { it.fromCache },
            bookingWindows = listOf(rows[6].window, rows[7].window),
            downloadUnanswered = values[14] as Boolean,
            mondayAsked = (values[13] as Pair<*, *>).second != null,
            // Their hours are one figure over both lists: one of them unread and the other empty is not "0 hours", and while a read of
            // either has said nothing yet, what is here is only a part of them.
            unread = MyProfileFiguresState.Unread(
                leave = rows[4].wholeNotRead(),
                hours = (if (rows[6].items.isEmpty() && rows[7].items.isEmpty()) rows[6].notRead() ?: rows[7].notRead() else null)
                    ?: NotRead.WAITING.takeUnless { rows[6].everySourceSpoke && rows[7].everySourceSpoke },
                tasks = rows[5].wholeNotRead(),
                // On the person's row of the operatives list.
                qualifications = rows[2].notRead(),
            ),
        ))
        built.holidayYears?.let { years -> holidayYears.update { it + years } }
        return built.state
    }
}
