package us.projectplanner.android.data

import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.isWeekendDayKeys
import us.projectplanner.android.rulebook.payrollBreakOnDay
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
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SchedulablePersonRow
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookingBreakDeductionText
import us.projectplanner.android.rulebook.bookingLoadStart
import us.projectplanner.android.rulebook.canDeleteBookings
import us.projectplanner.android.rulebook.customHoursPrefillForDays
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.schedulablePeople
import us.projectplanner.android.rulebook.scheduleQuickAddTargets
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.overtimeMultiplierCreateFields
import us.projectplanner.android.rulebook.overtimeRateCreateControl
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weekendBookingNotes

/**
 * One person the Schedule booking wizard offers: one `schedulablePeople` entry (RULEBOOK §37, 1.125.0, P193; iOS
 * `ScheduleBookablePerson`).
 *
 * @property key the entry's `id`, the screen's key for the person (request ids are `key|day`).
 * @property personId the id to book (`id`: their Operatives row, else their account), filed with `bookingPersonIdForWrite`.
 * @property personIds every id their bookings may be filed under (`bookingIds`).
 * @property role the badge beside the name (`badge`: "Admin", "Manager", "Operative").
 * @property trade `staffTradeLabel` as the rulebook gave it.
 * @property onJob they already have a booking on this job (`hasBookingOnJob`, the "On this job" filter).
 * @property kind "operative" or "manager" (`kind`).
 * @property ghostBadge "No app login" for a ghost operative (`ghostBadge`), else null.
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
    val kind: String = "operative",
    val ghostBadge: String? = null,
) {
    /** The person as `scheduleQuickAddTarget` takes a `schedulablePeople` entry (`people`). */
    internal fun targetEntry(): JsonObject = JsonObject(mapOf(
        "id" to JsonPrimitive(personId),
        "kind" to JsonPrimitive(kind),
        "name" to JsonPrimitive(name),
        "bookingIds" to JsonArray(personIds.map(::JsonPrimitive)),
    ))

    companion object {
        /** The wizard's person for one `schedulablePeople` entry: its fields as given. */
        fun of(row: SchedulablePersonRow) = SchedulablePerson(
            key = row.id,
            personId = row.id,
            personIds = row.bookingIds,
            name = row.name,
            email = row.email.ifEmpty { null },
            role = row.badge,
            trade = row.trade,
            onJob = row.hasBookingOnJob,
            kind = row.kind,
            ghostBadge = row.ghostBadge,
        )
    }
}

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
    /** The small works whose id one of the [jobs] has too ([Live.Rows.twinSmallWorks]), for a booking on one of them ([jobOfBooking]). */
    val twinSmallWorks: List<JsonObject> = emptyList(),
    /** [people] has nobody in it and the people list was not read ([NotRead]). */
    val peopleUnread: NotRead? = null,
    /** A new booking may be made on [job] ([jobIsBookable]); null while the [viewer] loads. */
    val bookable: Boolean? = null,
    /** The server has not said yet what is booked on the days asked for ([BookingsWait]): somebody without a clash here may have one. */
    val awaitingServer: Boolean = false,
)

sealed interface ScheduleBookingState {
    data object Loading : ScheduleBookingState
    data object RulesUnavailable : ScheduleBookingState
    data object NotFound : ScheduleBookingState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : ScheduleBookingState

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
 *
 * @property segments `payrollHoursResult`'s segments, for the drawing of the day.
 * @property dayBreak `payrollBreakOnDay` of the first day when a break is taken off it, for the same drawing.
 * @property overtimeText `payrollMultipliedHours`' words ("2h × 1.5 = 3h"); null with no hours at a multiplier.
 */
data class ScheduleDayHours(
    val dayKey: String,
    val paidHours: Double,
    val label: String,
    val start: String?,
    val end: String?,
    val breakText: String? = null,
    val segments: List<JsonObject> = emptyList(),
    val dayBreak: JsonObject? = null,
    val overtimeText: String? = null,
)

/** What the Schedule booking wizard reads (a fake in its tests). [ScheduleBookingData] is the app's. */
interface ScheduleBookingSource {
    fun state(): Flow<ScheduleBookingState>

    /** [choice] priced on each day. Null: no answer. */
    suspend fun hours(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, choice: ScheduleHoursChoice): List<ScheduleDayHours>?

    /**
     * "How the hours add up" for the days (`bookingHoursBreakdownDays` groups) when one of them is a weekend day
     * (`isWeekendDayKeys`), as iOS shows it in place of the green line; empty on weekdays. Null: no answer.
     */
    suspend fun weekendBreakdown(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, choice: ScheduleHoursChoice): List<JsonObject>? = emptyList()

    /**
     * The organisation's working hours for each of [dayKeys] (`dailyOverviewSettings`): `payrollPolicy` (the
     * `OrgPayrollTimePolicy` in effect that day) and `payrollPolicyState`, by day. Null: no answer.
     */
    suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Map<String, JsonObject>?

    /** `weekendBookingNotes` for the days. Null: no answer. */
    suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): List<String>?

    /**
     * Whether both booking downloads hold every one of [dayKeys] and the day before each (an overnight booking from
     * the day before reaches into the first): true, ready; false, still loading (the download is moving back, or the
     * server has not answered it yet, [ScheduleBookingSnapshot.awaitingServer]); null,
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
        decisions: Map<String, BookingConflictAnswer>,
        saver: BookingSaving,
    ): BookingSaveInput?
}

/**
 * The Schedule booking wizard's data (slice S5; iOS `ScheduleOperativeView` and `SelectOperativesView` with their stores):
 * the job, the organisation's people, their bookings and leave, and the request the save plan is asked about.
 *
 * Every rule is the rulebook's: who is offered and in what order (`schedulablePeople`, 1.125.0 P193), the days a stored
 * booking falls on (`ScheduleSources.onDays`, `dayKeyInOrganizationZone`), who may replace it (`canDeleteBooking`), the
 * hours (`payrollHoursResult` through `ScheduleSources.price`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleBookingData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
    private val jobId: String,
    /** `projects` or `smallWorks`. */
    private val jobCollection: String,
    /** The stored `users` documents ([OrganizationData.storedRoster]), with whether the listener failed. */
    private val storedUsers: Flow<PlannedRows> =
        sources.org.storedRoster.map { it.rows }.distinctUntilChanged(),
) : ScheduleBookingSource {
    private val org = sources.org
    private val zone get() = sources.zone
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())
    private val holidays: Flow<BankHolidayYears> =
        bankHolidays.watch(sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)

    override fun state(): Flow<ScheduleBookingState> {
        val inputs: List<Flow<Any?>> = listOf(
            sources.organizationDocument, org.users, org.operatives, org.managers, sources.bookings, sources.managerBookings,
            org.leave, org.jobs, sources.midnight, holidays, org.viewer, storedUsers, org.downloadStartUnanswered,
            sources.stillAwaited,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(jobId, jobCollection, values) }
            .startedAgain(org.asked) { it == ScheduleBookingState.RulesUnavailable }
            .distinctUntilChanged()
    }

    private var peopleCache: Pair<List<Any>, List<SchedulablePerson>>? = null

    @Suppress("UNCHECKED_CAST")
    private suspend fun build(jobId: String, jobCollection: String, values: List<Any?>): ScheduleBookingState {
        val lists = values.subList(0, 8).map { it as Live? }
        val now = values[8] as Long
        val years = values[9] as BankHolidayYears
        val viewer = (values[10] as? ViewerState.Ready)?.viewer?.viewer
        val storedRows = values[11] as PlannedRows
        val stored = storedRows.documents
        val downloadUnanswered = values[12] as Boolean
        val unavailable = ScheduleBookingState.RulesUnavailable
        if (lists.any { it is Live.RulesUnavailable } || years.rulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return ScheduleBookingState.Loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]
        val labour = rows[4]; val schedule = rows[5]; val leave = rows[6]; val jobs = rows[7]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else ScheduleBookingState.Loading
        val job = jobs.jobsKindFirst(jobCollection).firstOrNull { sources.sameId(it.text("id"), jobId) ?: return unavailable }
            ?: return jobs.missingNotRead()?.let { ScheduleBookingState.Unread(it) } ?: ScheduleBookingState.NotFound
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // This year's and next year's bank holidays: the chips can run past the new year.
        val year = today.take(4).toIntOrNull() ?: return unavailable
        holidayYears.update { it + setOf(year, year + 1) }
        val key = listOf<Any>(stored, storedRows.failedSources > 0, operatives.stored, labour.items, schedule.stored, jobId)
        val people = peopleCache?.takeIf { it.first == key }?.second
            ?: (schedulablePeopleOf(engine, storedRows, operatives.stored, labour.items, schedule.stored, jobId) ?: return unavailable).also { peopleCache = key to it }
        val bookable = viewer?.let { engine.jobIsBookable(job, it, managers.items, operatives.items) ?: return unavailable }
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
            fromCache = rows.any { it.fromCache } || storedRows.fromCache,
            failedSources = rows.sumOf { it.failedSources } + storedRows.failedSources,
            holidayStatus = years.status(setOf(year, year + 1)),
            downloadUnanswered = downloadUnanswered,
            twinSmallWorks = jobs.twinSmallWorks,
            peopleUnread = storedRows.notRead().takeIf { people.isEmpty() },
            bookable = bookable,
            awaitingServer = (values[13] as BookingsWait).awaits(labour, schedule),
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
        return dayKeys.mapIndexed { i, day ->
            val policy = settings.getValue(day)["payrollPolicy"] ?: JsonNull
            val priced = sources.price(booking, day, policy) ?: return null
            val paid = (priced.result["totalPaidHours"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val breakText = (engine.bookingBreakDeductionText(policy, day, booking, zone) ?: return null).value
            // Only the first day is drawn (iOS `PPDayTimelineBar`).
            val taken = i == 0 && !breakText.isNullOrBlank() && policy is JsonObject
            val dayBreak = if (taken) (engine.payrollBreakOnDay(policy as JsonObject, day, zone) ?: return null).value else null
            ScheduleDayHours(
                day, paid, priced.hoursLabel, priced.start, priced.end, breakText?.ifBlank { null },
                segments = (priced.result["segments"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject },
                dayBreak = dayBreak,
                overtimeText = priced.overtime?.text("text")?.ifBlank { null },
            )
        }
    }

    override suspend fun weekendBreakdown(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, choice: ScheduleHoursChoice): List<JsonObject>? {
        if ((engine.isWeekendDayKeys(dayKeys, zone) ?: return null).isEmpty()) return emptyList()
        val settings = settings(snapshot, dayKeys) ?: return null
        val state = settings.getValue(dayKeys.min()).let { it["payrollPolicyState"].takeIf { s -> s is JsonObject } ?: it["payrollPolicy"] } ?: JsonNull
        val answer = engine.bookingHoursBreakdownDays(state, dayKeys, choice.json(), zone) ?: return null
        return (answer.value?.get("groups") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    }

    /** `weekendBookingNotes(policyState, dayKeys, zone)` under the first day's working-hours state. */
    override suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): List<String>? {
        if (dayKeys.isEmpty()) return emptyList()
        val settings = settings(snapshot, dayKeys) ?: return null
        return engine.weekendBookingNotes(settings.getValue(dayKeys.min())["payrollPolicyState"] ?: JsonNull, dayKeys, zone)
    }

    override suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Answered<ScheduleHoursPrefill>? {
        if (dayKeys.isEmpty()) return Answered(null)
        val settings = settings(snapshot, dayKeys) ?: return null
        val state = settings.getValue(dayKeys.min())["payrollPolicyState"] ?: JsonNull
        val prefill = engine.customHoursPrefillForDays(state, dayKeys, zone) ?: return null
        return Answered(prefill.value?.let { ScheduleHoursPrefill(it.text("kind"), it.text("start"), it.text("end")) })
    }

    override suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Boolean? =
        bookingsCover(engine, listOf(snapshot.labour.window, snapshot.schedule.window), dayKeys, snapshot.downloadUnanswered, zone)?.let { it && !snapshot.awaitingServer }

    /**
     * The save plan's input for [selection] ([buildScheduleRequests]: one request per person and day on this job, an
     * operative's in `bookings`, a manager's or admin's in `managerSiteBookings`), the stored labour and manager
     * schedule bookings of those people from the day before the first to the day after the last (overnight bookings),
     * each with `canDeleteBooking`, the leave, the booker, `bookingPersonIdForWrite`'s context and the notices' context.
     * Null: no rulebook answer.
     */
    override suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        selection: ScheduleBookingSelection,
        decisions: Map<String, BookingConflictAnswer>,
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
            snapshot.twinSmallWorks, snapshot.managers, snapshot.users, snapshot.operatives, snapshot.storedUsers, snapshot.storedOperatives,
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
        /** The request id of [personKey] on [dayKey]: the plan returns it unchanged. */
        fun requestId(personKey: String, dayKey: String) = "$personKey|$dayKey"

        /**
         * `schedulablePeople` (RULEBOOK §37, 1.125.0, P193) over the organisation's `operatives` and `users` documents
         * as stored (each with its id) and the loaded bookings, for `hasBookingOnJob`: the labour ones (`operativeId`,
         * `projectId`, `status`) and the manager schedule ones as stored (1.168.0, P713; which of them are on the job is
         * the rule's). When the `users` listener failed with nothing read, the rule is not run on an empty roster: nobody
         * is listed, and the failure shows as the screen's offline state (as the organisation's `users` list).
         * Null: no answer.
         */
        internal suspend fun schedulablePeopleOf(
            engine: RulebookEngine,
            users: PlannedRows,
            operatives: List<StoredDocument>,
            labour: List<JsonObject>,
            schedule: List<StoredDocument>,
            jobId: String,
        ): List<SchedulablePerson>? {
            if (users.documents.isEmpty() && users.failedSources > 0) return emptyList()
            fun withIds(list: List<StoredDocument>) = list.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
            val bookings = labour.map { b ->
                JsonObject(mapOf("operativeId" to (b["operativeId"] ?: JsonNull), "projectId" to (b["projectId"] ?: JsonNull), "status" to (b["status"] ?: JsonNull)))
            }
            return engine.schedulablePeople(withIds(operatives), withIds(users.documents), jobId, bookings, schedule.map { it.data })
                ?.map(SchedulablePerson::of)
        }
    }
}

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
data class ExistingCandidate(val collection: String, val id: String, val stored: JsonObject, val mayDelete: Boolean)

/**
 * [candidates] as the save plan reads them ([BookingSaving.existingEach]). A booking the reader rejects is left out, as
 * every list leaves it out; no answer for any of them is no list (null), so the screen says "Couldn't load the rules —
 * try again" and nothing is planned without a booking that may clash.
 */
internal suspend fun readExistingBookings(saver: BookingSaving, candidates: List<ExistingCandidate>, timeZone: String): List<BookingSaveExisting>? =
    saver.existingEach(candidates, timeZone)?.mapNotNull { it.value }

/** A booking of the chosen people near the chosen days: as [stored], and the reader's [row]. */
private class NearBooking(val collection: String, val id: String, val stored: JsonObject, val row: JsonObject)

/**
 * `canDeleteBooking` for [viewer] of each of [near], in order, about the job it is on ([jobsOfBookings]). One whose job had no answer, or that has none,
 * is asked about without a job (admins only). Null: no answer to the rest.
 */
private suspend fun mayDeleteEach(
    engine: RulebookEngine, sources: ScheduleSources, near: List<NearBooking>, viewer: JsonObject, jobs: List<JsonObject>, twinSmallWorks: List<JsonObject>, managers: List<JsonObject>,
): List<Boolean>? {
    val jobIds = sources.jobIdOfEach(near.map { it.row to it.collection }).map { it?.value?.takeIf(String::isNotBlank) }
    val onJobs = near.zip(jobIds).mapNotNull { (booking, jobId) -> jobId?.let { booking to it } }
    val found = engine.jobsOfBookings(onJobs.map { (booking, jobId) -> booking.stored to jobId }, jobs, twinSmallWorks) ?: return null
    val jobOf = onJobs.map { it.first }.zip(found).toMap()
    return engine.canDeleteBookings(viewer, near.map { JsonObject(it.row + ("collection" to JsonPrimitive(it.collection))) to jobOf[it] }, managers)
}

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
 * bookings), each with `canDeleteBooking` for [viewer] and its own job ([jobsOfBookings], [readExistingBookings]); the
 * roster `bookingSavePlan` reads; and `bookingPersonIdForWrite`'s context (`{ organizationId, operatives, users,
 * matchUsersByEmail: true }`, iOS `BookingPersonIdContext`). Each question is asked for all the bookings at once (known issue
 * #1720). Null: no rulebook answer.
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
    twinSmallWorks: List<JsonObject>,
    managers: List<JsonObject>,
    users: List<JsonObject>,
    operatives: List<JsonObject>,
    storedUsers: List<StoredDocument>,
    storedOperatives: List<StoredDocument>,
): BookingPlanContext? {
    val from = engine.addCalendarDayKeys(days.first(), -1) ?: return null
    val to = engine.addCalendarDayKeys(days.last(), 1) ?: return null
    val near = ArrayList<NearBooking>()
    for ((collection, live, personField) in listOf(
        Triple(BookingCollection.LABOUR, labour, "operativeId"),
        Triple(BookingCollection.MANAGER_SCHEDULE, schedule, "userId"),
    )) {
        val storedById = live.stored.associate { it.id to it.data }
        for (row in sources.rowsOf(sources.onDays(live.items, from, to) ?: return null, personField, ids) ?: return null) {
            val id = row.text("id") ?: continue
            near += NearBooking(collection, id, storedById[id] ?: continue, row)
        }
    }
    val mayDelete = if (viewer == null) near.map { false } else mayDeleteEach(engine, sources, near, viewer, jobs, twinSmallWorks, managers) ?: return null
    val candidates = near.zip(mayDelete) { booking, may -> ExistingCandidate(booking.collection, booking.id, booking.stored, may) }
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
 * request per person and day ([ScheduleBookingData.requestId]), where `scheduleQuickAddTarget` (RULEBOOK §21) books
 * that person, under the id it gives: an operative in `bookings`, a manager or admin in `managerSiteBookings` with the
 * job's `locationType`. Each has that person's hours that day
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
    // Where each person is booked. No answer, or nowhere: no requests (never the other kind of booking on a guess).
    val targets = engine.scheduleQuickAddTargets(selection.people.map { person ->
        JsonObject(mapOf(
            "personIds" to JsonArray(person.personIds.map(::JsonPrimitive)),
            "people" to JsonArray(listOf(person.targetEntry())),
            "jobCollection" to JsonPrimitive(jobCollection),
        ))
    }) ?: return null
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
    return selection.people.zip(targets).flatMap { (person, target) ->
        val booked = target?.takeIf { it.collection == BookingCollection.LABOUR || it.collection == BookingCollection.MANAGER_SCHEDULE } ?: return null
        days.map { day ->
            val choice = selection.hoursFor(person.key, day)
            val times = priced[choice to day] ?: return null
            BookingSaveRequest(
                requestId = ScheduleBookingData.requestId(person.key, day),
                collection = booked.collection,
                personId = booked.personId,
                personIds = (person.personIds + booked.personId).distinct(),
                personName = person.name,
                dayKey = day,
                timeSlot = choice.timeSlot,
                workStartTime = choice.start,
                workEndTime = choice.end,
                isBreakRemoved = choice.breakRemoved,
                locationType = booked.locationType,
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

/**
 * How far the booking [lists] can be trusted to hold everything on [dayKeys] (My Schedule's week, the site map's day):
 * [WeekBookings.Loading] until each comes from a download that reaches the days and the day before them ([bookingsCover])
 * and has a server answer or has failed ([Live.Rows.serverAnswered]; Firestore gives this phone's saved rows first, even
 * online).
 */
internal suspend fun bookingsArrived(engine: RulebookEngine, lists: List<Live.Rows>, dayKeys: List<String>, downloadUnanswered: Boolean, timeZone: String): WeekBookings {
    val covered = bookingsCover(engine, lists.map { it.window }, dayKeys, downloadUnanswered, timeZone) ?: return WeekBookings.RulesUnavailable
    return when {
        !covered || lists.any { !it.serverAnswered } -> WeekBookings.Loading
        lists.any { it.failedSources > 0 } -> WeekBookings.MayBeMissing
        else -> WeekBookings.Arrived
    }
}
