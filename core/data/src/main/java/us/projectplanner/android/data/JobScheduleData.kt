package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingOccupiesDay
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.jobScheduleLeaveMarks
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.scheduleCellHours
import us.projectplanner.android.rulebook.scheduleDayCell
import us.projectplanner.android.rulebook.scheduleRowPerson
import us.projectplanner.android.rulebook.subcontractorScheduleCell
import us.projectplanner.android.rulebook.text

/** One person-day tile of the job's week grid. */
data class GridCell(
    val dayKey: String,
    /** `scheduleDayCell` (people) or `subcontractorScheduleCell` (firms); null with no booking that day. */
    val cell: JsonObject?,
    /** `jobScheduleLeaveMarks`' mark for the day, when `onLeave`. */
    val leave: JsonObject?,
)

/** One row of the grid: a person (`scheduleRowPerson`'s key) or a subcontractor firm. */
data class GridRow(
    val key: String,
    /** The person's or firm's name; for a row nobody resolves, the rulebook's label ("Unknown person · 6A96…"). */
    val name: String,
    /** `scheduleRowPerson(...).unresolved`. */
    val unresolved: Boolean,
    val cells: List<GridCell>,
)

sealed interface JobScheduleState {
    data object Loading : JobScheduleState
    data object RulesUnavailable : JobScheduleState

    /** The job is not one this person can read (or it does not exist). */
    data object NotFound : JobScheduleState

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
         * out without them, with a notice). Loaded when nobody is on the grid (no marks are asked for).
         */
        val bankHolidayStatus: HolidayStatus,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : JobScheduleState
}

/**
 * A job's scheduling page, read only (RULEBOOK §21): the week's grid of everyone booked on the job. iOS:
 * `ProjectDetailView` scheduling grid (`schedulingOpsAndManagersRows`, `schedulingSubcontractorRows`).
 *
 * The job's bookings are those whose `bookingJobId` is the job (`normalizeDocumentId` on both sides); cancelled labour
 * bookings are left out (`bookingOccupiesDay`). Rows: one per person, `scheduleRowPerson` (former ids, same-email
 * accounts and catalogue rows are one person); one per firm for subcontractor bookings. Tiles: `payrollHoursResult` →
 * `scheduleCellHours`, `payrollMultipliedHours` → `scheduleDayCell`; firms `subcontractorScheduleCell`; leave
 * `jobScheduleLeaveMarks`, with the region's bank holidays as non-working days ([bankHolidays], known issue #9; when they
 * cannot be loaded the marks are worked out without them and [JobScheduleState.Ready.bankHolidayStatus] says so; they load on their own, so the grid never waits for Nager.Date).
 *
 * Not here (Swift-only on iPhone): the people and subcontractor counts and the day headcounts (iOS counts them in
 * Swift), the role badges (iOS `ScheduleWeekAccountRole`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobScheduleData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
) {
    private val org = sources.org
    private val zone get() = sources.zone

    /** The calendar years of the weeks opened so far. */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** The region's bank holidays, loaded on their own (starts with nothing known). */
    private val holidays: Flow<BankHolidayYears> =
        bankHolidays.watch(sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)

    fun week(jobId: String, dayKey: String): Flow<JobScheduleState> {
        val inputs: List<Flow<Any?>> = listOf(
            sources.organizationDocument, org.users, org.operatives, org.managers, org.subcontractors, org.bookings,
            org.managerBookings, org.subcontractorBookings, org.leave, org.jobs, sources.midnight, holidays,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(jobId, dayKey, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(jobId: String, dayKey: String, values: List<Any?>): JobScheduleState {
        val lists = values.subList(0, 10).map { it as Live? }
        val now = values[10] as Long
        val holidayYearsLoaded = values[11] as BankHolidayYears
        val unavailable = JobScheduleState.RulesUnavailable
        if (lists.any { it is Live.RulesUnavailable } || holidayYearsLoaded.rulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return JobScheduleState.Loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]; val firms = rows[4]
        val labour = rows[5]; val schedule = rows[6]; val subBookings = rows[7]; val leave = rows[8]; val jobs = rows[9]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else JobScheduleState.Loading
        val job = jobs.items.firstOrNull { sources.sameId(it.text("id"), jobId) ?: return unavailable } ?: return JobScheduleState.NotFound

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val week = engine.organizationWeek(dayKey, zone) ?: return unavailable
        val weekStart = week.text("startDayKey") ?: return unavailable
        val weekEnd = week.text("endDayKey") ?: return unavailable
        val dayKeys = (week["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: return unavailable
        val settings = sources.settings(orgData, dayKeys, now) ?: return unavailable
        fun policyOn(key: String) = settings.getValue(key)["payrollPolicy"] ?: JsonNull

        val jobKey = engine.normalizeDocumentId(job.text("id").orEmpty()) ?: return unavailable
        suspend fun onJob(booking: JsonObject, collection: String): Boolean? {
            val id = (sources.jobIdOf(booking, collection) ?: return null).value ?: return false
            return engine.normalizeDocumentId(id)?.let { it == jobKey }
        }
        val labourOnJob = (sources.onDays(labour.items, weekStart, weekEnd) ?: return unavailable).filter { b ->
            (engine.bookingOccupiesDay(b["status"]) ?: return unavailable) && (onJob(b, "bookings") ?: return unavailable)
        }
        val scheduleOnJob = (sources.onDays(schedule.items, weekStart, weekEnd) ?: return unavailable).filter { b ->
            onJob(b, "managerSiteBookings") ?: return unavailable
        }
        val subsOnJob = (sources.onDays(subBookings.items, weekStart, weekEnd) ?: return unavailable).filter { b ->
            (engine.bookingOccupiesDay(b["status"]) ?: return unavailable) && (sources.sameId(b.text("projectId"), jobId) ?: return unavailable)
        }

        // People rows: each booking's stored person id, resolved by `scheduleRowPerson`.
        val people = sources.people(users.items, operatives.items, managers.items) ?: return unavailable
        data class Entry(val booking: JsonObject, val personId: String)
        val entries = labourOnJob.map { Entry(it, it.text("operativeId").orEmpty()) } + scheduleOnJob.map { Entry(it, it.text("userId").orEmpty()) }
        val byRow = LinkedHashMap<String, Pair<JsonObject, MutableList<Entry>>>()
        for (entry in entries) {
            val person = engine.scheduleRowPerson(entry.personId, people) ?: return unavailable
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
                val figures = rowEntries.filter { it.booking.text("dayKey") == day }.map { entry ->
                    val priced = sources.price(entry.booking, day, policyOn(day)) ?: return unavailable
                    val cellHours = engine.scheduleCellHours(priced.result) ?: return unavailable
                    JsonObject(buildMap {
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
                }
                val cell = if (figures.isEmpty()) null else {
                    (engine.scheduleDayCell(JsonObject(mapOf("bookings" to JsonArray(figures), "onLeave" to JsonPrimitive(mark != null)))) ?: return unavailable).value
                }
                GridCell(day, cell, mark)
            }
            val unresolved = (person["unresolved"] as? JsonPrimitive)?.content == "true"
            GridRow(key, if (unresolved) person.text("label").orEmpty() else nameOf(person, users.items, operatives.items, managers.items), unresolved, cells)
        }.sortedBy { it.name.lowercase() }

        // Subcontractor rows: one per firm.
        val firmRows = subsOnJob.groupBy { it.text("subcontractorId").orEmpty() }.map { (firmId, firmBookings) ->
            val firm = firms.items.firstOrNull { sources.sameId(it.text("id"), firmId) ?: return unavailable }
            val cells = dayKeys.map { day ->
                val onDay = firmBookings.filter { it.text("dayKey") == day }
                val cell = if (onDay.isEmpty()) null else {
                    (engine.subcontractorScheduleCell(JsonObject(mapOf(
                        "bookings" to JsonArray(onDay.map { b ->
                            JsonObject(mapOf("timeSlot" to (b["timeSlot"] ?: JsonNull), "workStartTime" to (b["workStartTime"] ?: JsonNull), "workEndTime" to (b["workEndTime"] ?: JsonNull)))
                        }),
                        "day" to policyOn(day),
                        "dayKey" to JsonPrimitive(day),
                    ))) ?: return unavailable).value
                }
                GridCell(day, cell, null)
            }
            GridRow("sub:$firmId", firm?.text("name") ?: SUBCONTRACTOR, unresolved = false, cells = cells)
        }.sortedBy { it.name.lowercase() }

        val legend = engine.constantStrings("JOB_SCHEDULE_LEGEND") ?: return unavailable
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
