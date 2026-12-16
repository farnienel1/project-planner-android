package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookingBreakDeductionText
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.bookingLoadStart
import us.projectplanner.android.rulebook.bookingOccupiesDay
import us.projectplanner.android.rulebook.canDeleteBooking
import us.projectplanner.android.rulebook.customHoursPrefillForDays
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isBookablePeople
import us.projectplanner.android.rulebook.labourBookingKinds
import us.projectplanner.android.rulebook.listedCurrentLabourPeople
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.overtimeMultiplierCreateFields
import us.projectplanner.android.rulebook.overtimeRateCreateControl
import us.projectplanner.android.rulebook.personDedupeKeys
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.personSignUpPendingEach
import us.projectplanner.android.rulebook.taskViewerRoles
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userLevelLabel
import us.projectplanner.android.rulebook.weekendBookingNotes

/**
 * One person the Schedule booking wizard offers (iOS `ScheduleBookablePerson`).
 *
 * @property key `personDedupeKey`: one row per email, else per id (RULEBOOK §11).
 * @property personId the id the request is filed under before `bookingPersonIdForWrite` (the catalogue row's id, or the
 *   account's id for a person with no catalogue row).
 * @property personIds every id their bookings may be stored under (`bookingIdsForAccount` plus [personId]).
 * @property role `userLevelLabel` of their account ("Admin", "Manager", "Operative"); "Operative" with no account (iOS).
 * @property trade the catalogue row's trade as stored (display only), or null.
 * @property onJob they have a booking on this job that holds its day (the "On this job" filter).
 */
data class SchedulablePerson(
    val key: String,
    val personId: String,
    val personIds: List<String>,
    val name: String,
    val email: String?,
    val role: String,
    val trade: String?,
    val onJob: Boolean,
)

/** Everything the wizard reads, as last loaded. */
data class ScheduleBookingSnapshot(
    /** `parseJobDocument`'s row. */
    val job: JsonObject,
    /** `projects` or `smallWorks`. */
    val jobCollection: String,
    val todayKey: String,
    val now: Long,
    val organization: JsonObject,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
    val managers: List<JsonObject>,
    val jobs: List<JsonObject>,
    val labour: Live.Rows,
    val schedule: Live.Rows,
    val leave: List<JsonObject>,
    /** The stored `users` and `operatives` documents (`bookingPersonIdForWrite`'s context). */
    val storedUsers: List<StoredDocument>,
    val storedOperatives: List<StoredDocument>,
    /** The read plans' viewer (`canDeleteBooking`); null while it loads (nothing may then be replaced). */
    val viewer: JsonObject?,
    /** The region's bank holidays for this year and next (the quick-select chips skip them). */
    val bankHolidays: BankHolidayYears,
    val people: List<SchedulablePerson>,
    val fromCache: Boolean,
    val failedSources: Int,
    /** Where this year's and next year's bank holidays stand: the quick-select chips wait for both. */
    val holidayStatus: HolidayStatus = HolidayStatus.Loaded,
    /** [OrganizationData.downloadStartUnanswered]: no answer for moving the booking download back to the days asked. */
    val downloadUnanswered: Boolean = false,
)

sealed interface ScheduleBookingState {
    data object Loading : ScheduleBookingState
    data object RulesUnavailable : ScheduleBookingState
    data object NotFound : ScheduleBookingState
    data class Ready(val snapshot: ScheduleBookingSnapshot) : ScheduleBookingState
}

/**
 * The hours one booking takes (iOS `OperativeDayBookingChoice`): a named slot, or custom hours with their times, the
 * unpaid break switch and the overtime rate the Hours sheet left. Values only, as the booker set them; what they cost and
 * what is stored is the rulebook's.
 *
 * @property timeSlot the `BOOKING_TIME_SLOTS` word stored (`FULL DAY`, or `CUSTOM_HOURS` for custom hours).
 * @property start custom hours' start ("HH:mm"), null for a named slot.
 * @property end custom hours' end ("HH:mm"), null for a named slot.
 * @property breakRemoved the Unpaid break switch is off (`isBreakRemoved`).
 * @property rate the overtime rate the sheet left (`overtimeMultiplierCreateFields` there); null is the organisation's.
 *   What each day stores is asked again per day at save ([buildScheduleRequests]).
 */
data class ScheduleHoursChoice(
    val timeSlot: String,
    val start: String? = null,
    val end: String? = null,
    val breakRemoved: Boolean = false,
    val rate: Double? = null,
) {
    /** The booking as the hours rules take it (`{ timeSlot, workStartTime?, workEndTime?, isBreakRemoved, otMultiplierOverride? }`). */
    fun json(): JsonObject = JsonObject(buildMap {
        put("timeSlot", JsonPrimitive(timeSlot))
        start?.let { put("workStartTime", JsonPrimitive(it)) }
        end?.let { put("workEndTime", JsonPrimitive(it)) }
        put("isBreakRemoved", JsonPrimitive(breakRemoved))
        rate?.let { put("otMultiplierOverride", JsonPrimitive(it)) }
    })
}

/** `customHoursPrefillForDays`' answer: the kind of days ("weekday", "weekend", "none" for a mix) and the times to open on. */
data class ScheduleHoursPrefill(val kind: String?, val start: String?, val end: String?)

/**
 * What the booker picked: the organisation days, the people and the hours: one choice for everyone (iOS
 * `sharedBulkChoice`), and per person and day the custom hours set for one person (iOS `operativeSlotOverrides`).
 */
data class ScheduleBookingSelection(
    val dayKeys: List<String>,
    val people: List<SchedulablePerson>,
    val hours: ScheduleHoursChoice,
    /** [ScheduleBookingData.requestId] → that person's hours on that day, where they differ from [hours]. */
    val overrides: Map<String, ScheduleHoursChoice> = emptyMap(),
) {
    /** The slot word everyone shares. */
    val timeSlot: String get() = hours.timeSlot

    /** The hours [personKey] takes on [dayKey]. */
    fun hoursFor(personKey: String, dayKey: String): ScheduleHoursChoice =
        overrides[ScheduleBookingData.requestId(personKey, dayKey)] ?: hours
}

/**
 * One day's figures for the chosen slot (`ScheduleSources.price`): paid hours, the label, the times, and the unpaid
 * break line (`bookingBreakDeductionText`; null when none applies).
 */
data class ScheduleDayHours(
    val dayKey: String,
    val paidHours: Double,
    val label: String,
    val start: String?,
    val end: String?,
    val breakText: String? = null,
)

/** What the Schedule booking wizard reads (a fake in its tests). [ScheduleBookingData] is the app's. */
interface ScheduleBookingSource {
    fun state(): Flow<ScheduleBookingState>

    /** [choice] priced on each day. Null: no answer. */
    suspend fun hours(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, choice: ScheduleHoursChoice): List<ScheduleDayHours>?

    /**
     * The organisation's working hours for each of [dayKeys] (`dailyOverviewSettings`): `payrollPolicy` (the
     * `OrgPayrollTimePolicy` in effect that day) and `payrollPolicyState`, by day. Null: no answer.
     */
    suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Map<String, JsonObject>?

    /** `weekendBookingNotes` for the days. Null: no answer. */
    suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): List<String>?

    /**
     * Whether both booking downloads hold every one of [dayKeys] and the day before each (an overnight booking from
     * the day before reaches into the first): true, ready; false, still loading (the download is moving back); null,
     * no answer (the rulebook could not say where the download starts, or whether it covers the days).
     */
    suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Boolean?

    /**
     * `customHoursPrefillForDays` for the chosen days under the first day's working-hours state, as iOS
     * `applyCustomHoursPrefillOnKindChange` and the Hours sheet read it: the kind ("weekday", "weekend" or "none" for a
     * mix) and the times. [Answered.value] null with no days; null: no answer.
     */
    suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Answered<ScheduleHoursPrefill>?

    /** The save plan's input. Null: no answer, or the bookings do not yet cover the days ([covered]). */
    suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        selection: ScheduleBookingSelection,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput?
}

/**
 * The Schedule booking wizard's data (slice S5; iOS `ScheduleOperativeView` and `SelectOperativesView` with their stores):
 * the job, the organisation's people, their bookings and leave, and the request the save plan is asked about.
 *
 * Every rule is the rulebook's: who is offered (`listedCurrentLabourPeople`, `isBookablePerson`, `personSignUpPending`,
 * `personDedupeKey`, `permissionLevelOf`, `userLevelLabel`, `bookingIdsForAccount`), the days a stored booking falls on
 * (`ScheduleSources.onDays`, `dayKeyInOrganizationZone`), who may replace it (`canDeleteBooking`), the hours
 * (`payrollHoursResult` through `ScheduleSources.price`). The order of the list is iOS's
 * (`ScheduleBookablePersonBuilder.build`: active catalogue rows by name, then managers); a packed `schedulablePeople`
 * rule is web proposal (S5 PR), web `buildSchedulablePeople` being app code too.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleBookingData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
    private val jobId: String,
    /** `projects` or `smallWorks`. */
    private val jobCollection: String,
    /** The stored `users` documents (`PlannedListener.listenUsers`). */
    private val storedUsers: Flow<List<StoredDocument>> =
        sources.listener.listenUsers(sources.session.organizationId).map { it.documents }.distinctUntilChanged(),
) : ScheduleBookingSource {
    private val org = sources.org
    private val zone get() = sources.zone
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())
    private val holidays: Flow<BankHolidayYears> =
        bankHolidays.watch(sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)

    override fun state(): Flow<ScheduleBookingState> {
        val inputs: List<Flow<Any?>> = listOf(
            sources.organizationDocument, org.users, org.operatives, org.managers, org.bookings, org.managerBookings,
            org.leave, org.jobs, sources.midnight, holidays, org.viewer, storedUsers, org.downloadStartUnanswered,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(jobId, jobCollection, values) }
            .distinctUntilChanged()
    }

    private var peopleCache: Pair<List<Any>, List<SchedulablePerson>>? = null

    @Suppress("UNCHECKED_CAST")
    private suspend fun build(jobId: String, jobCollection: String, values: List<Any?>): ScheduleBookingState {
        val lists = values.subList(0, 8).map { it as Live? }
        val now = values[8] as Long
        val years = values[9] as BankHolidayYears
        val viewer = (values[10] as? ViewerState.Ready)?.viewer?.viewer
        val stored = values[11] as List<StoredDocument>
        val downloadUnanswered = values[12] as Boolean
        val unavailable = ScheduleBookingState.RulesUnavailable
        if (lists.any { it is Live.RulesUnavailable } || years.rulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return ScheduleBookingState.Loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]
        val labour = rows[4]; val schedule = rows[5]; val leave = rows[6]; val jobs = rows[7]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else ScheduleBookingState.Loading
        val job = jobs.items.firstOrNull { sources.sameId(it.text("id"), jobId) ?: return unavailable } ?: return ScheduleBookingState.NotFound
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // This year's and next year's bank holidays: the chips can run past the new year.
        val year = today.take(4).toIntOrNull() ?: return unavailable
        holidayYears.update { it + setOf(year, year + 1) }
        val key = listOf<Any>(users.items, operatives.items, labour.items, jobId)
        val people = peopleCache?.takeIf { it.first == key }?.second
            ?: (engine.schedulablePeople(users.items, operatives.items, labour.items, jobId) ?: return unavailable).also { peopleCache = key to it }
        return ScheduleBookingState.Ready(ScheduleBookingSnapshot(
            job = job,
            jobCollection = jobCollection,
            todayKey = today,
            now = now,
            organization = orgData,
            users = users.items,
            operatives = operatives.items,
            managers = managers.items,
            jobs = jobs.items,
            labour = labour,
            schedule = schedule,
            leave = leave.items,
            storedUsers = stored,
            storedOperatives = operatives.stored,
            viewer = viewer,
            bankHolidays = years,
            people = people,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            holidayStatus = years.status(setOf(year, year + 1)),
            downloadUnanswered = downloadUnanswered,
        ))
    }

    /**
     * The organisation's working-hours state for each of [dayKeys] (`dailyOverviewSettings`): `payrollPolicy` and
     * `payrollPolicyState` by day. Null: no answer.
     */
    override suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Map<String, JsonObject>? =
        sources.settings(snapshot.organization, dayKeys, snapshot.now)

    /**
     * [choice] priced on each day under that day's working hours (`ScheduleSources.price`: `payrollHoursResult` with the
     * custom times, break and rate when there are some). Null: no answer.
     */
    override suspend fun hours(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, choice: ScheduleHoursChoice): List<ScheduleDayHours>? {
        if (dayKeys.isEmpty()) return emptyList()
        val settings = settings(snapshot, dayKeys) ?: return null
        val booking = choice.json()
        return dayKeys.map { day ->
            val policy = settings.getValue(day)["payrollPolicy"] ?: JsonNull
            val priced = sources.price(booking, day, policy) ?: return null
            val paid = (priced.result["totalPaidHours"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val breakText = (engine.bookingBreakDeductionText(policy, day, booking, zone) ?: return null).value
            ScheduleDayHours(day, paid, priced.hoursLabel, priced.start, priced.end, breakText?.ifBlank { null })
        }
    }

    /** `weekendBookingNotes(policyState, dayKeys, zone)` under the first day's working-hours state. */
    override suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): List<String>? {
        if (dayKeys.isEmpty()) return emptyList()
        val settings = settings(snapshot, dayKeys) ?: return null
        return engine.weekendBookingNotes(settings.getValue(dayKeys.min())["payrollPolicyState"] ?: JsonNull, dayKeys, zone)
    }

    /**
     * The save plan's input for [selection] (iOS `proceedWithBooking`'s requests, all in the labour `bookings` collection
     * on this job): one request per person and day ([requestId]), the stored labour and manager schedule bookings of
     * those people from the day before the first to the day after the last (overnight bookings), each with
     * `canDeleteBooking`, the leave, the booker, `bookingPersonIdForWrite`'s context and the notices' context.
     * Null: no rulebook answer.
     */
    override suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Answered<ScheduleHoursPrefill>? {
        if (dayKeys.isEmpty()) return Answered(null)
        val settings = settings(snapshot, dayKeys) ?: return null
        val state = settings.getValue(dayKeys.min())["payrollPolicyState"] ?: JsonNull
        val prefill = engine.customHoursPrefillForDays(state, dayKeys, zone) ?: return null
        return Answered(prefill.value?.let { ScheduleHoursPrefill(it.text("kind"), it.text("start"), it.text("end")) })
    }

    override suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Boolean? =
        bookingsCover(engine, listOf(snapshot.labour.window, snapshot.schedule.window), dayKeys, snapshot.downloadUnanswered, zone)

    override suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        selection: ScheduleBookingSelection,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput? {
        val days = selection.dayKeys.sorted()
        if (days.isEmpty() || selection.people.isEmpty()) return null
        // Never a plan on bookings that do not reach the days yet (the screen waits for [covered] first).
        if (covered(snapshot, days) != true) return null
        val settings = settings(snapshot, days) ?: return null
        val place = listOf(snapshot.job.text("jobNumber").orEmpty(), snapshot.job.text("siteName").orEmpty()).filter(String::isNotBlank).joinToString(" ")
        val jobId = snapshot.job.text("id") ?: return null
        val requests = buildScheduleRequests(
            engine, selection.copy(dayKeys = days), jobId, snapshot.jobCollection, place, snapshot.organization, zone,
        ) { choice, choiceDays -> hours(snapshot, choiceDays, choice) } ?: return null
        val ids = selection.people.flatMap { it.personIds }.distinct()
        val context = bookingPlanContext(
            engine, sources, saver, session, days, ids, snapshot.labour, snapshot.schedule, snapshot.viewer, snapshot.jobs,
            snapshot.managers, snapshot.users, snapshot.operatives, snapshot.storedUsers, snapshot.storedOperatives,
        ) ?: return null
        return BookingSaveInput(
            requests = requests,
            existing = context.existing,
            decisions = decisions,
            booker = session.user,
            holidays = snapshot.leave,
            roster = context.roster,
            day = settings.getValue(days.first())["payrollPolicyState"] as? JsonObject,
            notices = BookingSaveNoticeContext(snapshot.users, snapshot.operatives, snapshot.job, snapshot.jobCollection),
            personContext = context.personContext,
            people = context.people,
        )
    }

    companion object {
        /** iOS's role for a catalogue row with no account (`ScheduleBookablePersonBuilder`). Display only. */
        const val OPERATIVE = "Operative"

        /** The request id of [personKey] on [dayKey]: the plan returns it unchanged. */
        fun requestId(personKey: String, dayKey: String) = "$personKey|$dayKey"
    }
}

/**
 * STOPGAP pending web proposal `schedulablePeople`; owner decision required.
 *
 * Who Schedule booking offers. Web builds this list in app code (`buildSchedulablePeople`) and the rulebook packs no
 * rule for it, so Android copies iOS `ScheduleBookablePersonBuilder.operativesForScheduling` and `.build`
 * (ScheduleBookingConflictSupport.swift) step by step, and every decision in it is a packed rule call:
 * `listedCurrentLabourPeople`, `personSignUpPending`, `isBookablePerson`, `labourBookingKind`, `personDedupeKey`
 * (also the email key: the rule's own reading of an email), `bookingIdsForAccount`, `personIdSet` (the same-email
 * ids), `userLevelLabel`, `bookingOccupiesDay` and `normalizeDocumentId`. What is Kotlin is iOS's plumbing: the
 * order, the "seen" sets, and the inputs built as iOS builds them. It goes when web packs `schedulablePeople`.
 *
 * 1. Catalogue rows the list shows, less those on a pending-only email (a pending invite no signed-up account shares).
 * 2. Bookable accounts whose `labourBookingKind` is "operative", on an email no row has, added under their account
 *    id when `bookingIdsForAccount` counts it (else skipped), each id once.
 * 3. Those rows that are active, by name (case ignored), each with the signed-up account on its email, else the
 *    account whose id is the row's id; role from that account (`userLevelLabel`), else "Operative".
 * 4. Then bookable signed-up accounts whose kind is "manager", unless their key is already listed: under the row on
 *    their email, else under their account id when `bookingIdsForAccount` counts it, else skipped.
 *
 * One row per `personDedupeKey`. "On this job": a booking here that holds its day under any of the person's ids.
 */
internal suspend fun RulebookEngine.schedulablePeople(users: List<JsonObject>, operatives: List<JsonObject>, labour: List<JsonObject>, jobId: String): List<SchedulablePerson>? {
    val engine = this
    val operativesJson = JsonArray(operatives.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) })
    val usersJson = JsonArray(users)
    suspend fun emailKeys(rows: List<JsonObject>): List<String>? {
        val keys = engine.personDedupeKeys(rows.map { JsonObject(mapOf("email" to (it["email"] ?: JsonNull))) }) ?: return null
        return keys
    }
    suspend fun account(user: JsonObject): JsonObject? = engine.bookingAccount(user, usersJson)
    // iOS `AccountLabourBooking.bookingOperativeId`: the account id, only when `bookingIdsForAccount` counts it.
    // Outer null: no answer; inner null: not bookable under the account.
    suspend fun bookingId(user: JsonObject): Answered<String>? {
        val id = user.text("id")?.trim().orEmpty()
        if (id.isEmpty()) return Answered(null)
        val counted = engine.bookingIdsForAccount(account(user) ?: return null, operativesJson) ?: return null
        for (c in counted) if (engine.sameDocument(c, id)) return Answered(id)
        return Answered(null)
    }
    // 1. `operativesForScheduling`.
    val allPending = engine.personSignUpPendingEach(users) ?: return null
    val allEmails = emailKeys(users) ?: return null
    val acceptedEmails = users.indices.filter { !allPending[it] && allEmails[it].isNotEmpty() }.map { allEmails[it] }.toSet()
    val pendingOnly = users.indices.filter { allPending[it] && allEmails[it].isNotEmpty() }.map { allEmails[it] }.toSet() - acceptedEmails
    val listedOps = engine.listedCurrentLabourPeople(operatives) ?: return null
    val listedOpEmails = emailKeys(listedOps) ?: return null
    val listedUsers = engine.listedCurrentLabourPeople(users) ?: return null
    val listedUserEmails = emailKeys(listedUsers) ?: return null
    val bookable = engine.isBookablePeople(listedUsers) ?: return null
    val pending = engine.personSignUpPendingEach(listedUsers) ?: return null
    // iOS `labourKind` builds the input from the account's toggles in Swift; the rulebook's only builder of that role is
    // `taskViewerRole` (from `permissionLevelOf`, proposal P15), so Android asks it, with `isActive` from
    // `isBookablePerson` (only bookable accounts are asked their kind). iOS and the rulebook differ for an operative-level
    // account with the manager toggle: iOS books it as a manager, the rulebook level as an operative (PR #208).
    val roles = engine.taskViewerRoles(listedUsers) ?: return null
    val kinds = engine.labourBookingKinds(roles.mapIndexed { j, role -> JsonObject(role + ("isActive" to JsonPrimitive(bookable[j]))) }) ?: return null

    /** A row of the scheduling list: a catalogue row, or an account under its id (iOS `operativeRecord`). */
    class Row(val id: String, val name: String, val email: String?, val emailKey: String, val active: Boolean, val trade: String?)
    fun catalogue(op: JsonObject, emailKey: String) = op.text("id")?.let { id ->
        Row(id, op.text("name").orEmpty(), op.text("email"), emailKey, (op["isActive"] as? JsonPrimitive)?.booleanOrNull != false,
            op.text("tradeTypeCustom")?.ifBlank { null } ?: op.text("tradeTypePreset")?.ifBlank { null })
    }
    fun record(user: JsonObject, id: String, emailKey: String) = Row(
        // iOS `operativeRecord`: `Operative(firstName: user.firstName, lastName: user.surname)`, shown as its
        // `fullName` ("first last"); the stored displayName is not used.
        id, "${user.text("firstName").orEmpty()} ${user.text("surname").orEmpty()}",
        user.text("email"), emailKey, (user["isActive"] as? JsonPrimitive)?.booleanOrNull != false,
        user.text("tradeTypeCustom")?.ifBlank { null } ?: user.text("tradeTypePreset")?.ifBlank { null },
    )

    val rows = ArrayList<Row>()
    listedOps.forEachIndexed { i, op -> if (listedOpEmails[i] !in pendingOnly) catalogue(op, listedOpEmails[i])?.let(rows::add) }
    val seenEmails = rows.map { it.emailKey }.filter { it.isNotEmpty() }.toMutableSet()
    val seenIds = rows.map { engine.normalizeDocumentId(it.id) ?: return null }.toMutableSet()
    for (j in listedUsers.indices) {
        if (!bookable[j] || kinds[j] != "operative") continue
        val email = listedUserEmails[j]
        if (email.isNotEmpty() && email in seenEmails) continue
        val id = (bookingId(listedUsers[j]) ?: return null).value ?: continue
        if (!seenIds.add(engine.normalizeDocumentId(id) ?: return null)) continue
        rows += record(listedUsers[j], id, email)
        if (email.isNotEmpty()) seenEmails += email
    }

    // 2. `build`.
    val accepted = listedUsers.indices.filter { !pending[it] }
    val jobKey = engine.normalizeDocumentId(jobId) ?: return null
    val onJobIds = HashSet<String>()
    for (b in labour) {
        val project = b.text("projectId") ?: continue
        if (engine.normalizeDocumentId(project) != jobKey) continue
        if (engine.bookingOccupiesDay(b["status"]) != true) continue
        b.text("operativeId")?.let { id -> engine.normalizeDocumentId(id)?.let(onJobIds::add) }
    }
    val out = ArrayList<SchedulablePerson>()
    val seenKeys = HashSet<String>()
    suspend fun append(row: Row, user: JsonObject?, role: String): Boolean {
        val key = engine.personDedupeKeys(listOf(JsonObject(mapOf("id" to JsonPrimitive(row.id), "email" to (row.email?.let(::JsonPrimitive) ?: JsonNull)))))?.single() ?: return false
        if (key.isEmpty() || !seenKeys.add(key)) return true
        val ids = LinkedHashSet<String>()
        if (user != null) ids += engine.bookingIdsForAccount(account(user) ?: return false, operativesJson) ?: return false
        ids += row.id
        val normalized = ids.map { engine.normalizeDocumentId(it) ?: return false }
        out += SchedulablePerson(key, row.id, ids.toList(), row.name.ifEmpty { row.email.orEmpty() }, row.email, role, row.trade, normalized.any { it in onJobIds })
        return true
    }
    for (row in rows.filter { it.active }.sortedBy { it.name.lowercase() }) {
        val j = accepted.firstOrNull { row.emailKey.isNotEmpty() && listedUserEmails[it] == row.emailKey }
            ?: accepted.firstOrNull { engine.sameDocument(listedUsers[it].text("id"), row.id) }
        val user = j?.let { listedUsers[it] }
        val role = if (user == null) ScheduleBookingData.OPERATIVE else engine.userLevelLabel(user) ?: return null
        if (!append(row, user, role)) return null
    }
    for (j in accepted) {
        if (!bookable[j] || kinds[j] != "manager") continue
        val user = listedUsers[j]
        val key = engine.personDedupeKeys(listOf(user))?.single() ?: return null
        if (key in seenKeys) continue
        val email = listedUserEmails[j]
        val row = rows.firstOrNull { email.isNotEmpty() && it.emailKey == email }
            ?: (bookingId(user) ?: return null).value?.let { record(user, it, email) }
            ?: continue
        if (!append(row, user, engine.userLevelLabel(user) ?: return null)) return null
    }
    return out
}

/**
 * A `users` document as `bookingIdsForAccount` takes it (iOS `AccountLabourBooking`): its id, email, former ids and the
 * same-email ids `personIdSet` finds in [users]. Null: no answer.
 */
internal suspend fun RulebookEngine.bookingAccount(user: JsonObject, users: JsonArray): JsonObject? = JsonObject(mapOf(
    "id" to (user["id"] ?: JsonNull),
    "email" to (user["email"] ?: JsonNull),
    "formerIds" to (user["formerUserIds"] ?: JsonArray(emptyList())),
    "aliasIds" to JsonArray((personIdSet(user, users) ?: return null).map(::JsonPrimitive)),
))

/**
 * The `otMultiplierOverride` a new booking with the rate [rate] stores on [dayKey] (iOS `createOtMultiplierOverride(chosen:on:)`):
 * `overtimeRateCreateControl` for that day's organisation rate, then `overtimeMultiplierCreateFields` (nothing stored
 * when it is the organisation's). Null: no answer.
 */
internal suspend fun RulebookEngine.storedCreateRate(organization: JsonObject, rate: Double, dayKey: String, timeZone: String): Answered<Double>? {
    val control = overtimeRateCreateControl(organization, dayKey, timeZone) ?: return null
    val orgRate = (control["organizationMultiplier"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
    val fields = overtimeMultiplierCreateFields(rate, orgRate) ?: return null
    return Answered((fields["otMultiplierOverride"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull)
}

/** A stored booking of the chosen people near the chosen days, before the plan's reader reads it. */
internal data class ExistingCandidate(val collection: String, val id: String, val stored: JsonObject, val mayDelete: Boolean)

/**
 * [candidates] as the save plan reads them ([BookingSaving.existing]). A booking the reader rejects is left out, as
 * every list leaves it out; no answer for any of them is no list (null), so the screen says "Couldn't load the rules —
 * try again" and nothing is planned without a booking that may clash.
 */
internal suspend fun readExistingBookings(saver: BookingSaving, candidates: List<ExistingCandidate>, timeZone: String): List<BookingSaveExisting>? =
    candidates.mapNotNull { c -> (saver.existing(c.collection, c.id, c.stored, c.mayDelete, timeZone) ?: return null).value }

/** What every booking save plan takes besides its requests: the stored bookings near the days and the people context. */
internal data class BookingPlanContext(
    val existing: List<BookingSaveExisting>,
    val roster: List<JsonObject>,
    val personContext: JsonObject,
    val people: BookingSavePeople,
)

/**
 * The save plan's context for the people [ids] on [days] (shared by Schedule booking and Book labour): their stored
 * labour and manager schedule bookings from the day before the first day to the day after the last (overnight
 * bookings), each with `canDeleteBooking` for [viewer] ([readExistingBookings]); the roster `bookingSavePlan` reads; and
 * `bookingPersonIdForWrite`'s context (`{ organizationId, operatives, users, matchUsersByEmail: true }`, iOS
 * `BookingPersonIdContext`). Null: no rulebook answer.
 */
internal suspend fun bookingPlanContext(
    engine: RulebookEngine,
    sources: ScheduleSources,
    saver: BookingSaving,
    session: Session,
    days: List<String>,
    ids: List<String>,
    labour: Live.Rows,
    schedule: Live.Rows,
    viewer: JsonObject?,
    jobs: List<JsonObject>,
    managers: List<JsonObject>,
    users: List<JsonObject>,
    operatives: List<JsonObject>,
    storedUsers: List<StoredDocument>,
    storedOperatives: List<StoredDocument>,
): BookingPlanContext? {
    val from = engine.addCalendarDayKeys(days.first(), -1) ?: return null
    val to = engine.addCalendarDayKeys(days.last(), 1) ?: return null
    val candidates = ArrayList<ExistingCandidate>()
    for ((collection, live, personField) in listOf(
        Triple(BookingCollection.LABOUR, labour, "operativeId"),
        Triple(BookingCollection.MANAGER_SCHEDULE, schedule, "userId"),
    )) {
        val storedById = live.stored.associate { it.id to it.data }
        for (row in sources.onDays(live.items, from, to) ?: return null) {
            if (!(sources.idIn(row.text(personField), ids) ?: return null)) continue
            val id = row.text("id") ?: continue
            val stored = storedById[id] ?: continue
            val mayDelete = viewer?.let { v ->
                val bookingJob = sources.jobIdOf(row, collection)?.value
                val job = bookingJob?.let { b -> jobs.firstOrNull { sources.sameId(it.text("id"), b) == true } }
                engine.canDeleteBooking(v, JsonObject(row + ("collection" to JsonPrimitive(collection))), job, managers) ?: return null
            } ?: false
            candidates += ExistingCandidate(collection, id, stored, mayDelete)
        }
    }
    val existing = readExistingBookings(saver, candidates, sources.zone) ?: return null
    val roster = users.map { u ->
        JsonObject(mapOf(
            "id" to (u["id"] ?: JsonNull), "email" to (u["email"] ?: JsonNull),
            "formerUserIds" to (u["formerUserIds"] ?: JsonArray(emptyList())),
            "sameEmailUserIds" to (u["sameEmailUserIds"] ?: JsonArray(emptyList())),
        ))
    } + operatives.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
    fun documents(list: List<StoredDocument>) = JsonArray(list.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    return BookingPlanContext(
        existing = existing,
        roster = roster,
        personContext = JsonObject(mapOf(
            "organizationId" to JsonPrimitive(session.organizationId),
            "operatives" to documents(storedOperatives),
            "users" to documents(storedUsers),
            "matchUsersByEmail" to JsonPrimitive(true),
        )),
        people = BookingSavePeople(users, operatives),
    )
}

/**
 * The save plan's requests for [selection] (iOS `proceedWithBooking`'s loop over people and their effective days): one
 * labour request per person and day ([ScheduleBookingData.requestId]) with that person's hours that day
 * ([ScheduleBookingSelection.hoursFor]): the slot word, and for custom hours their times and break. The rate a custom
 * booking stores is asked per day, as iOS `createOtMultiplierOverride(chosen:on:)` asks it: `overtimeRateCreateControl`
 * for that day's organisation rate, then `overtimeMultiplierCreateFields` (nothing stored when it is the
 * organisation's). [price] gives each choice's times for "Not synced" (`ScheduleSources.price`). Null: no answer
 * (nothing is planned or saved on a guess).
 */
internal suspend fun buildScheduleRequests(
    engine: RulebookEngine,
    selection: ScheduleBookingSelection,
    jobId: String,
    jobCollection: String,
    place: String,
    organization: JsonObject,
    timeZone: String,
    price: suspend (ScheduleHoursChoice, List<String>) -> List<ScheduleDayHours>?,
): List<BookingSaveRequest>? {
    val days = selection.dayKeys
    // Each choice priced once on the days it is booked.
    val daysOf = LinkedHashMap<ScheduleHoursChoice, MutableSet<String>>()
    for (person in selection.people) for (day in days) daysOf.getOrPut(selection.hoursFor(person.key, day)) { LinkedHashSet() } += day
    val priced = HashMap<Pair<ScheduleHoursChoice, String>, ScheduleDayHours>()
    for ((choice, on) in daysOf) {
        val sorted = on.sorted()
        val hours = price(choice, sorted) ?: return null
        for (h in hours) priced[choice to h.dayKey] = h
    }
    // The stored rate per (rate, day): only a choice with a rate asks.
    val stored = HashMap<Pair<Double, String>, Double?>()
    suspend fun storedRate(rate: Double?, day: String): Answered<Double>? {
        rate ?: return Answered(null)
        val key = rate to day
        if (key !in stored) stored[key] = (engine.storedCreateRate(organization, rate, day, timeZone) ?: return null).value
        return Answered(stored[key])
    }
    return selection.people.flatMap { person ->
        days.map { day ->
            val choice = selection.hoursFor(person.key, day)
            val times = priced[choice to day] ?: return null
            BookingSaveRequest(
                requestId = ScheduleBookingData.requestId(person.key, day),
                collection = BookingCollection.LABOUR,
                personId = person.personId,
                personIds = person.personIds,
                personName = person.name,
                dayKey = day,
                timeSlot = choice.timeSlot,
                workStartTime = choice.start,
                workEndTime = choice.end,
                isBreakRemoved = choice.breakRemoved,
                locationId = jobId,
                otMultiplierOverride = (storedRate(choice.rate, day) ?: return null).value,
                jobCollection = jobCollection,
                summary = SyncSummaryBooking(day, place, times.start, times.end, choice.timeSlot),
            )
        }
    }
}

/**
 * Whether booking downloads starting at [windows] hold every one of [dayKeys] and the day before the first (an
 * overnight booking from the day before reaches into it): `bookingLoadStart` with each start as what is loaded asks for
 * no reload, as [MyProfileFiguresBuilder.covers] reads it. A download not started yet (a null window) is still loading.
 * False while the download moves back; null with no answer, or when the rulebook gave no answer for moving it
 * ([downloadUnanswered], known issue #97 a), so the screen says "Couldn't load the rules — try again".
 */
internal suspend fun bookingsCover(engine: RulebookEngine, windows: List<DownloadStart.From?>, dayKeys: List<String>, downloadUnanswered: Boolean, timeZone: String): Boolean? {
    val first = dayKeys.minOrNull() ?: return true
    val dayBefore = engine.addCalendarDayKeys(first, -1) ?: return null
    val needed = (listOf(dayBefore) + dayKeys).distinct().sorted()
    for (window in windows) {
        window ?: return if (downloadUnanswered) null else false
        val fromMs = window.fromMs ?: continue
        val loadedFrom = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(fromMs), timeZone) ?: return null
        val start = engine.bookingLoadStart(loadedFrom, needed) ?: return null
        if (start.reload) return if (downloadUnanswered) null else false
    }
    return true
}

/** Both ids name the same document (`normalizeDocumentId`); false when either is blank or there is no answer. */
private suspend fun RulebookEngine.sameDocument(a: String?, b: String?): Boolean {
    if (a.isNullOrBlank() || b.isNullOrBlank()) return false
    val left = normalizeDocumentId(a) ?: return false
    return left.isNotEmpty() && left == normalizeDocumentId(b)
}
