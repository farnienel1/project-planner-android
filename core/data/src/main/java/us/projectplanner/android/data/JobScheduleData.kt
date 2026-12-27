package us.projectplanner.android.data

import us.projectplanner.android.rulebook.rosterListKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isWeekendDayKeys
import us.projectplanner.android.rulebook.JobScheduleDay
import us.projectplanner.android.rulebook.jobScheduleDayList
import us.projectplanner.android.rulebook.jobScheduleLeaveMarks
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.resolveSubcontractorBookingPeople
import us.projectplanner.android.rulebook.scheduleCellHours
import us.projectplanner.android.rulebook.scheduleDayCell
import us.projectplanner.android.rulebook.scheduleRowPerson
import us.projectplanner.android.rulebook.subcontractorScheduleCell
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** One person-day tile of the job's week grid. */
data class GridCell(
    val dayKey: String,
    /** `scheduleDayCell` (people) or `subcontractorScheduleCell` (firms); null with no booking that day. */
    val cell: JsonObject?,
    /** `jobScheduleLeaveMarks`' mark for the day, when `onLeave`. */
    val leave: JsonObject?,
    /**
     * Every booking on the tile, in the order iOS lists them (labour, then manager schedule; a firm's in stored order):
     * a tap opens the one booking, or a chooser when there are several (RULEBOOK §21, iOS `allBookings`).
     */
    val bookings: List<GridBooking> = emptyList(),
)

/**
 * One booking on a tile: the stored document Edit booking opens ([EditableBooking]), the reader's row, and the chooser's
 * line from the rulebook's answers: [start] / [end] and [hours] (`ScheduleSources.price`: the times and
 * `bookingHoursLabel`), or for a firm's booking [hours] alone (`subcontractorScheduleCell`'s headline for that booking).
 */
data class GridBooking(
    val booking: EditableBooking,
    val row: JsonObject,
    val start: String?,
    val end: String?,
    val hours: String,
    /** A firm's booking: the names of the people booked (`resolveSubcontractorBookingPeople`); empty for firm-wide attendance. */
    val people: List<String> = emptyList(),
)

/** One row of the grid: a person (`scheduleRowPerson`'s key) or a subcontractor firm. */
data class GridRow(
    val key: String,
    /** The person's or firm's name; for a row nobody resolves, the rulebook's label ("Unknown person · 6A96…", "Former: Jane Smith"). */
    val name: String,
    /** `scheduleRowPerson(...).unresolved`. */
    val unresolved: Boolean,
    val cells: List<GridCell>,
    /** `scheduleRowPerson(...)`'s `accountId` / `operativeId` / `managerId` for a person's row (null for a firm). */
    val accountId: String? = null,
    val operativeId: String? = null,
    val managerId: String? = null,
    /** A firm's row: the firm as `parseSubcontractorDocument` gave it (Edit booking's "Operatives on site"); null when it is not loaded. */
    val firm: JsonObject? = null,
    /** The collection and id of every booking on the row, one no tile can open included: the day list names them all. */
    val listed: Set<Pair<String, String>> = emptySet(),
    /** `rosterListKind` of the row's account; `operatives` for a row with no account, as iOS; null for a firm or an unresolved row. */
    val listKind: String? = null,
    /** An unresolved row's chip: `FORMER_PERSON_CHIP` for a deleted person, else `UNRESOLVED_BOOKING_PERSON_CHIP`. */
    val chip: String? = null,
)

sealed interface JobScheduleState {
    data object Loading : JobScheduleState
    data object RulesUnavailable : JobScheduleState

    /** The job is not one this person can read (or it does not exist). */
    data object NotFound : JobScheduleState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : JobScheduleState

    data class Ready(
        /** `parseJobDocument`'s row. */
        val job: JsonObject,
        val todayKey: String,
        val weekStartKey: String,
        val dayKeys: List<String>,
        val people: List<GridRow>,
        val subcontractors: List<GridRow>,
        /** `JOB_SCHEDULE_LEGEND`. */
        val legend: List<String>,
        /**
         * The week's bank holidays: loading (the marks are worked out without them meanwhile), loaded, or missing (worked
         * out without them; the page says nothing of it, as the website and iOS). Loaded when nobody
         * is on the grid (no marks are asked for).
         */
        val bankHolidayStatus: HolidayStatus,
        val fromCache: Boolean,
        val failedSources: Int,
        /** This phone has no booking of anybody and none was read: nobody on [people] is not "nobody booked this week". */
        val peopleUnread: NotRead? = null,
        /** The same of the firms' bookings: none on [subcontractors] is not "no firm this week". */
        val subcontractorsUnread: NotRead? = null,
        /** The viewer as the read plans take them (`JobAccessViewer`, for `canWriteBooking`); null while loading or with [viewerUnanswered]. */
        val viewer: JsonObject? = null,
        /** The rulebook had no answer for the viewer, so nothing can be asked about who may book (not merely loading). */
        val viewerUnanswered: Boolean = false,
        /** The managers list rows (`canWriteBooking`). */
        val managers: List<JsonObject> = emptyList(),
        /** The organisation document (Edit booking's overtime rate). */
        val organization: JsonObject? = null,
        /** Each day's working hours in effect (`dailyOverviewSettings.payrollPolicy`), by day key, for Edit booking. */
        val policies: Map<String, JsonElement> = emptyMap(),
        /**
         * Edit booking's leave clash check (`bookingLeaveConflicts`, known issue #56): the organisation's leave records as
         * `parseHolidayDocuments` gave them (iOS `HolidayStore.bookings`), the `users` rows and the `operatives` rows.
         */
        val leave: List<JsonObject> = emptyList(),
        val users: List<JsonObject> = emptyList(),
        val operatives: List<JsonObject> = emptyList(),
        /** The days of [dayKeys] the rulebook calls a weekend (`isWeekendDayKey`, organisation zone): tile shading only. */
        val weekendDayKeys: Set<String> = emptySet(),
        /** `jobScheduleDayList`: the week's days as a list, by booking id (the names and the taps are the grid's rows). */
        val dayList: List<JobScheduleDay> = emptyList(),
    ) : JobScheduleState
}

/**
 * A job's scheduling page, read only (RULEBOOK §21): the week's grid of everyone booked on the job. iOS:
 * `ProjectDetailView` scheduling grid (`schedulingOpsAndManagersRows`, `schedulingSubcontractorRows`).
 *
 * The job's bookings are those whose `bookingJobId` is the job (`normalizeDocumentId` on both sides); cancelled labour
 * bookings are left out (`bookingOccupiesDay`). Rows: one per person, `scheduleRowPerson` (former ids, same-email
 * accounts and catalogue rows are one person); one per firm for subcontractor bookings. Tiles: `payrollHoursResult` →
 * `scheduleCellHours`, `payrollMultipliedHours` → `scheduleDayCell`; firms `subcontractorScheduleCell`, with who from the
 * firm is booked (`resolveSubcontractorBookingPeople`, the day list's names); the day list `jobScheduleDayList`; leave
 * `jobScheduleLeaveMarks`, with the region's bank holidays as non-working days ([bankHolidays], known issue #9; when they
 * cannot be loaded the marks are worked out without them and [JobScheduleState.Ready.bankHolidayStatus] says so; they load on their own, so the grid never waits for Nager.Date).
 *
 * Not here (Swift-only on iPhone): the people and subcontractor counts (iOS counts them in
 * Swift), the role badges (iOS `ScheduleWeekAccountRole`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobScheduleData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
    /** Where the page is worked out: away from the main thread in the app, where it is collected in the tests. */
    private val buildsOn: CoroutineContext = EmptyCoroutineContext,
) {
    private val org = sources.org
    private val zone get() = sources.zone

    /** The calendar years of the weeks opened so far. */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** The region's bank holidays, loaded on their own (starts with nothing known). */
    private val holidays: Flow<BankHolidayYears> =
        bankHolidays.watch(sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)

    /** [collection]: the page's job's, `projects` or `smallWorks` (a job stored in both under one id); null when not known. */
    fun week(jobId: String, dayKey: String, collection: String? = null): Flow<JobScheduleState> {
        val inputs: List<Flow<Any?>> = listOf(
            sources.organizationDocument, org.users, org.operatives, org.managers, org.subcontractors, sources.bookings,
            sources.managerBookings, org.subcontractorBookings, org.leave, org.jobs, sources.midnight, holidays, org.viewer, org.formerPeople,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(jobId, dayKey, collection, values) }
            .startedAgain(org.asked) { it == JobScheduleState.RulesUnavailable }
            .distinctUntilChanged()
            .flowOn(buildsOn)
    }

    private suspend fun build(jobId: String, dayKey: String, collection: String?, values: List<Any?>): JobScheduleState {
        val lists = values.subList(0, 10).map { it as Live? }
        val now = values[10] as Long
        val holidayYearsLoaded = values[11] as BankHolidayYears
        // Who may edit a tile's booking (`canWriteBooking`): the grid still shows without it (no tile opens).
        val viewer = (values[12] as? ViewerState.Ready)?.viewer?.viewer
        val unavailable = JobScheduleState.RulesUnavailable
        @Suppress("UNCHECKED_CAST")
        val formerPeople = values[13] as List<JsonObject>? ?: return unavailable
        if (lists.any { it is Live.RulesUnavailable } || holidayYearsLoaded.rulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return JobScheduleState.Loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]; val firms = rows[4]
        val labour = rows[5]; val schedule = rows[6]; val subBookings = rows[7]; val leave = rows[8]; val jobs = rows[9]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else JobScheduleState.Loading
        val job = (sources.rowsWithIds(jobs.jobsKindFirst(collection), listOf(jobId)) ?: return unavailable)[jobId]
            ?: return if (jobs.moreToCome) JobScheduleState.Loading else jobs.missingNotRead()?.let { JobScheduleState.Unread(it) } ?: JobScheduleState.NotFound

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val week = engine.organizationWeek(dayKey, zone) ?: return unavailable
        val weekStart = week.text("startDayKey") ?: return unavailable
        val weekEnd = week.text("endDayKey") ?: return unavailable
        val dayKeys = (week["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: return unavailable
        val settings = sources.settings(orgData, dayKeys, now) ?: return unavailable
        fun policyOn(key: String) = settings.getValue(key)["payrollPolicy"] ?: JsonNull

        val jobKey = engine.normalizeDocumentId(job.text("id").orEmpty()) ?: return unavailable
        // The week holds the whole company's bookings: each question is asked about all of them at once.
        suspend fun onJob(bookings: List<JsonObject>, collection: String): List<JsonObject>? {
            val jobIds = (sources.jobIdsOf(bookings, collection) ?: return null).map { it.value }
            val keys = sources.idKeys(jobIds.filterNotNull()) ?: return null
            return bookings.filterIndexed { at, _ -> jobIds[at]?.let(keys::get) == jobKey }
        }
        suspend fun occupyingOfWeek(rows: List<JsonObject>) = sources.onDays(rows, weekStart, weekEnd)?.let { sources.occupying(it) }
        val labourOnJob = onJob(occupyingOfWeek(labour.items) ?: return unavailable, "bookings") ?: return unavailable
        val scheduleOnJob = onJob(sources.onDays(schedule.items, weekStart, weekEnd) ?: return unavailable, "managerSiteBookings") ?: return unavailable
        val subsOnJob = sources.rowsOf(occupyingOfWeek(subBookings.items) ?: return unavailable, "projectId", listOf(jobId)) ?: return unavailable

        // People rows: each booking's stored person id, resolved by `scheduleRowPerson`.
        // A deleted person's id is named "Former: Jane Smith" (§11, `formerPeople`), as web's week grid.
        val people = JsonObject((sources.people(users.items, operatives.items, managers.items) ?: return unavailable) + ("formerPeople" to JsonArray(formerPeople)))
        data class Entry(val booking: JsonObject, val personId: String, val collection: String)
        val entries = labourOnJob.map { Entry(it, it.text("operativeId").orEmpty(), BookingCollection.LABOUR) } +
            scheduleOnJob.map { Entry(it, it.text("userId").orEmpty(), BookingCollection.MANAGER_SCHEDULE) }
        // The stored documents Edit booking opens (iOS keeps the booking itself on the tile).
        val storedDocs = mapOf(
            BookingCollection.LABOUR to labour.stored.associate { it.id to it.data },
            BookingCollection.MANAGER_SCHEDULE to schedule.stored.associate { it.id to it.data },
            BookingCollection.SUBCONTRACTOR to subBookings.stored.associate { it.id to it.data },
        )
        fun editable(collection: String, row: JsonObject): EditableBooking? {
            val id = row.text("id") ?: return null
            val stored = storedDocs[collection]?.get(id) ?: return null
            return EditableBooking(collection, id, stored)
        }
        val byRow = LinkedHashMap<String, Pair<JsonObject, MutableList<Entry>>>()
        val persons = HashMap<String, JsonObject>()
        for (entry in entries) {
            // Once for each person: the question carries the whole roster.
            val person = persons.getOrPut(entry.personId) { engine.scheduleRowPerson(entry.personId, people) ?: return unavailable }
            val key = person.text("key") ?: return unavailable
            byRow.getOrPut(key) { person to mutableListOf() }.second.add(entry)
        }

        // Leave on the grid's days for the people on it (`jobScheduleLeaveMarks`; leave never adds a row).
        val roster = users.items.map { u ->
            JsonObject(mapOf(
                "id" to (u["id"] ?: JsonNull), "email" to (u["email"] ?: JsonNull),
                "formerUserIds" to (u["formerUserIds"] ?: JsonArray(emptyList())),
                "sameEmailUserIds" to (u["sameEmailUserIds"] ?: JsonArray(emptyList())),
            ))
        } + operatives.items.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
        // The region's bank holidays for the week's calendar years (a week can cross the new year).
        val years = dayKeys.map { it.take(4).toIntOrNull() ?: return unavailable }.distinct()
        holidayYears.update { it + years }
        val holidays = holidayYearsLoaded.takeUnless { byRow.isEmpty() }
        val marks = if (holidays == null) emptyMap() else {
            val answer = engine.jobScheduleLeaveMarks(JsonObject(mapOf(
                "people" to JsonArray(byRow.map { (key, value) ->
                    JsonObject(mapOf("key" to JsonPrimitive(key), "ids" to JsonArray(value.second.map { JsonPrimitive(it.personId) }.distinct())))
                }),
                "holidays" to JsonArray(leave.items),
                "dayKeys" to JsonArray(dayKeys.map(::JsonPrimitive)),
                "timeZone" to JsonPrimitive(zone),
                "nonWorkingDayKeys" to JsonArray(holidays.dayKeys.map(::JsonPrimitive)),
                "roster" to JsonArray(roster),
                "day" to (settings.getValue(weekStart)["payrollPolicyState"] ?: JsonNull),
            ))) ?: return unavailable
            answer.associate { row -> row.text("key").orEmpty() to ((row["days"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()) }
        }

        val personRows = byRow.map { (key, value) ->
            val (person, rowEntries) = value
            val cells = dayKeys.map { day ->
                val mark = marks[key]?.firstOrNull { it.text("dayKey") == day }
                    ?.takeIf { (it["onLeave"] as? JsonPrimitive)?.content == "true" }
                val onTile = mutableListOf<GridBooking>()
                val figures = rowEntries.filter { it.booking.text("dayKey") == day }.map { entry ->
                    val priced = sources.price(entry.booking, day, policyOn(day)) ?: return unavailable
                    val cellHours = engine.scheduleCellHours(priced.result) ?: return unavailable
                    val figure = JsonObject(buildMap {
                        put("paidHours", priced.result["totalPaidHours"] ?: JsonPrimitive(0))
                        put("overtimeHours", cellHours["overtimeHours"] ?: JsonPrimitive(0))
                        put("timeSlot", entry.booking["timeSlot"] ?: JsonNull)
                        priced.overtime?.let { ot ->
                            put("overtime", JsonObject(mapOf(
                                "clockHours" to (ot["clockHours"] ?: JsonNull),
                                "multiplier" to (ot["multiplier"] ?: JsonNull),
                                "breakHours" to (ot["breakHours"] ?: JsonNull),
                            )))
                        }
                    })
                    editable(entry.collection, entry.booking)?.let {
                        onTile += GridBooking(it, entry.booking, priced.start, priced.end, priced.hoursLabel)
                    }
                    figure
                }
                val cell = if (figures.isEmpty()) null else {
                    (engine.scheduleDayCell(JsonObject(mapOf("bookings" to JsonArray(figures), "onLeave" to JsonPrimitive(mark != null)))) ?: return unavailable).value
                }
                // iOS lists the labour bookings, then the manager schedule ones (`schedulingCombinedDayCell`).
                GridCell(day, cell, mark, onTile.sortedBy { if (it.booking.collection == BookingCollection.LABOUR) 0 else 1 })
            }
            val unresolved = (person["unresolved"] as? JsonPrimitive)?.content == "true"
            val account = person.text("accountId")?.let { id -> users.items.firstOrNull { it.text("id") == id } }
            val listKind = if (unresolved) null else if (account == null) "operatives" else engine.rosterListKind(account) ?: return unavailable
            GridRow(
                key, if (unresolved) person.text("label").orEmpty() else nameOf(person, users.items, operatives.items, managers.items), unresolved, cells,
                accountId = person.text("accountId"), operativeId = person.text("operativeId"), managerId = person.text("managerId"),
                chip = when {
                    !unresolved -> null
                    person["former"] is JsonObject -> engine.textConstant("FORMER_PERSON_CHIP") ?: return unavailable
                    else -> engine.textConstant("UNRESOLVED_BOOKING_PERSON_CHIP") ?: return unavailable
                },
                listed = rowEntries.mapNotNull { e -> e.booking.text("id")?.let { e.collection to it } }.toSet(),
                listKind = listKind,
            )
        }.sortedBy { it.name.lowercase() }

        // Subcontractor rows: one per firm.
        val byFirm = subsOnJob.groupBy { it.text("subcontractorId").orEmpty() }
        val firmsById = sources.rowsWithIds(firms.items, byFirm.keys) ?: return unavailable
        val firmRows = byFirm.map { (firmId, firmBookings) ->
            val firm = firmsById[firmId]
            fun times(b: JsonObject) =
                JsonObject(mapOf("timeSlot" to (b["timeSlot"] ?: JsonNull), "workStartTime" to (b["workStartTime"] ?: JsonNull), "workEndTime" to (b["workEndTime"] ?: JsonNull)))
            suspend fun firmCell(bookings: List<JsonObject>, day: String): Maybe<JsonObject>? = engine.subcontractorScheduleCell(JsonObject(mapOf(
                "bookings" to JsonArray(bookings.map(::times)),
                "day" to policyOn(day),
                "dayKey" to JsonPrimitive(day),
            )))
            val cells = dayKeys.map { day ->
                val onDay = firmBookings.filter { it.text("dayKey") == day }
                val cell = if (onDay.isEmpty()) null else (firmCell(onDay, day) ?: return unavailable).value
                // Each booking's own line for the chooser: `subcontractorScheduleCell` of that booking alone (iOS).
                val onTile = if (onDay.isEmpty()) emptyList() else onDay.mapNotNull { b ->
                    val single = (firmCell(listOf(b), day) ?: return unavailable).value
                    val named = engine.resolveSubcontractorBookingPeople(b, firm) ?: return unavailable
                    editable(BookingCollection.SUBCONTRACTOR, b)?.let {
                        GridBooking(it, b, null, null, single?.text("headline").orEmpty(), named)
                    }
                }
                GridCell(day, cell, null, onTile)
            }
            GridRow(
                "sub:$firmId", firm?.text("name") ?: SUBCONTRACTOR, unresolved = false, cells = cells, firm = firm,
                listed = firmBookings.mapNotNull { b -> b.text("id")?.let { BookingCollection.SUBCONTRACTOR to it } }.toSet(),
            )
        }.sortedBy { it.name.lowercase() }

        // The day list under the grid: the job's bookings of the week, each day read under its own working hours.
        val dayList = engine.jobScheduleDayList(JsonObject(mapOf(
            "dayKeys" to JsonArray(dayKeys.map(::JsonPrimitive)),
            "bookings" to JsonArray(labourOnJob),
            "managerSiteBookings" to JsonArray(scheduleOnJob),
            "subcontractorBookings" to JsonArray(subsOnJob),
            "settings" to JsonObject(mapOf(
                "payrollPolicyState" to (settings.getValue(weekStart)["payrollPolicyState"] ?: JsonNull),
                "payrollPolicy" to policyOn(weekStart),
            )),
            "timeZone" to JsonPrimitive(zone),
            "todayKey" to JsonPrimitive(today),
        ))) ?: return unavailable

        val legend = engine.constantStrings("JOB_SCHEDULE_LEGEND") ?: return unavailable
        // Which tiles are shaded as a weekend is the rulebook's answer, as every other rule on the grid: none, no grid.
        val weekend = engine.isWeekendDayKeys(dayKeys, zone) ?: return unavailable
        return JobScheduleState.Ready(
            job = job,
            todayKey = today,
            weekStartKey = weekStart,
            dayKeys = dayKeys,
            people = personRows,
            subcontractors = firmRows,
            legend = legend,
            bankHolidayStatus = holidays?.status(years) ?: HolidayStatus.Loaded,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            viewer = viewer,
            viewerUnanswered = values[12] is ViewerState.RulesUnavailable,
            managers = managers.items,
            organization = orgData,
            policies = dayKeys.associateWith(::policyOn),
            leave = leave.items,
            users = users.items,
            operatives = operatives.items,
            weekendDayKeys = weekend,
            dayList = dayList,
            peopleUnread = notReadAmong(labour, schedule),
            subcontractorsUnread = subBookings.notRead(),
        )
    }

    /** The resolved person's name: the account's, else the catalogue row's, else the `managers` row's. Display only. */
    private fun nameOf(person: JsonObject, users: List<JsonObject>, operatives: List<JsonObject>, managers: List<JsonObject>): String {
        person.text("accountId")?.let { id -> users.firstOrNull { it.text("id") == id }?.let { u -> return u.text("displayName")?.ifBlank { null } ?: u.text("email").orEmpty() } }
        person.text("operativeId")?.let { id -> operatives.firstOrNull { it.text("id") == id }?.text("name")?.let { return it } }
        person.text("managerId")?.let { id -> managers.firstOrNull { it.text("id") == id }?.text("name")?.let { return it } }
        return person.text("label").orEmpty()
    }

    companion object {
        /** iOS's name for a firm that is not loaded. Display only. */
        const val SUBCONTRACTOR = "Subcontractor"
    }
}
