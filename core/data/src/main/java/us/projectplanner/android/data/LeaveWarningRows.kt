package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.isWarningActiveEach
import us.projectplanner.android.rulebook.isWarningRowInScopeEach
import us.projectplanner.android.rulebook.labourHolidayInputs
import us.projectplanner.android.rulebook.leaveCoverageRowsForDays
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

/**
 * Warnings' annual-leave rows (RULEBOOK §5, §9; known issues #108, #109, #394, proposal P166, rulebook 1.148.0), every
 * step the rulebook's:
 *
 * 1. the roster folded one per email (`rosterPeople`: the kept people and `userIdAliases`). `leavePeopleFrom` does not
 *    join two logins on one email itself, so without the fold a person with two logins, on leave under one and booked
 *    under the other, would read a false "Half-day unbooked" (1.148.0 hand-off);
 * 2. each leave record as the rule reads it (`labourHolidayInput`, after `parseHolidayDocument`);
 * 3. the rows (`leaveCoverageRowsForDays`) over the Warnings window, with every list sent (empty when there are none),
 *    each booking with its organisation-zone `dayKey` and the job ids as stored;
 * 4. the rows in the viewer's scope (`isWarningRowInScope`: the person under any id, or the job of a clashing booking,
 *    as iOS `WarningsComputation.leaveRows` and web `generateOrgWarnings`);
 * 5. only the rows not dismissed (`isWarningActive` with the row's id as its `resolutionKey`, as iOS).
 *
 * Each row is listed with the rulebook's own `title`, `message` and `severity`. iOS twin of the whole:
 * `WarningsComputation.leaveRows` (iOS main cd9b924, which builds the people and bookings in Swift); web
 * `computeLeaveCoverageWarnings`.
 */
internal class LeaveWarningRows(private val engine: RulebookEngine, private val zone: String) {
    /** The rows, or null when any rule had no answer (the family is then left out and named, never guessed). */
    suspend fun rows(
        startDayKey: String,
        endDayKey: String,
        detection: JsonObject,
        daySettings: JsonObject,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        jobs: List<JsonObject>,
        labour: List<JsonObject>,
        managerBookings: List<JsonObject>,
        holidays: List<JsonObject>,
        scope: JsonObject,
        bankHolidayDayKeys: List<String>,
        decisions: JsonObject,
        /** The job a booking is on (`bookingJobId`, [ScheduleSources.jobIdOf]); null without an answer. */
        jobIdOf: suspend (booking: JsonObject, collection: String) -> Maybe<String>?,
    ): List<NoticeRow>? {
        val folded = engine.rosterPeople(withAdminMarks(users)) ?: return null
        val people = folded.people ?: return null
        val aliases = folded.userIdAliases ?: return null
        val leave = engine.labourHolidayInputs(holidays) ?: return null
        val input = JsonObject(mapOf(
            "bookings" to JsonArray(labour),
            "managerSiteBookings" to JsonArray(managerBookings),
            "operatives" to JsonArray(operatives),
            "users" to JsonArray(people),
            "userIdAliases" to aliases,
            "projects" to JsonArray(jobs.map { job ->
                JsonObject(mapOf("id" to (job["id"] ?: JsonNull), "jobNumber" to (job["jobNumber"] ?: JsonNull), "siteName" to (job["siteName"] ?: JsonNull)))
            }),
            "leave" to JsonArray(leave),
            "includeWeekends" to (detection["includeWeekendsForUnbookedLabour"] ?: JsonNull),
            "excludedUserIds" to (detection["excludedUserIdsFromUnbookedWarnings"] ?: JsonArray(emptyList())),
            "payrollPolicy" to (daySettings["payrollPolicy"] ?: JsonNull),
            "payrollPolicyState" to (daySettings["payrollPolicyState"] ?: JsonNull),
            "startDayKey" to JsonPrimitive(startDayKey),
            "endDayKey" to JsonPrimitive(endDayKey),
            "timeZone" to JsonPrimitive(zone),
            "bankHolidayDayKeys" to JsonArray(bankHolidayDayKeys.map(::JsonPrimitive)),
        ))
        val rows = engine.leaveCoverageRowsForDays(input) ?: return null
        val labourById = labour.associateBy { it.text("id") }
        val managerById = managerBookings.associateBy { it.text("id") }
        val scopeRows = rows.map { row ->
            val jobIds = (row["clashes"] as? JsonArray).orEmpty().mapNotNull { entry ->
                val id = (entry as? JsonObject)?.text("bookingId") ?: return@mapNotNull null
                val (booking, collection) = labourById[id]?.let { it to "bookings" }
                    ?: managerById[id]?.let { it to "managerSiteBookings" }
                    ?: return@mapNotNull null
                (jobIdOf(booking, collection) ?: return null).value?.let(::JsonPrimitive)
            }
            val personIds = listOf("userId", "operativeId", "personKey").mapNotNull { key -> row.text(key)?.takeIf { it.isNotEmpty() } }
            JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(personIds.map(::JsonPrimitive))))
        }
        val inScope = engine.isWarningRowInScopeEach(scope, scopeRows) ?: return null
        val scoped = rows.filterIndexed { index, _ -> inScope[index] }
        val keyed = scoped.map { row -> row to row.text("id")?.takeIf { it.isNotEmpty() } }
        val active = engine.isWarningActiveEach(
            keyed.mapNotNull { (_, key) -> key?.let { JsonObject(mapOf("resolutionKey" to JsonPrimitive(it))) } },
            decisions,
        ) ?: return null
        var next = 0
        return keyed.mapNotNull { (row, key) ->
            key ?: return@mapNotNull null
            if (!active[next++]) return@mapNotNull null
            NoticeRow(
                key = key,
                kind = NoticeRow.LEAVE,
                dayKey = row.text("dayKey") ?: return null,
                title = row.text("title") ?: return null,
                message = row.text("message") ?: return null,
                severity = row.text("severity"),
                rule = row,
            )
        }
    }
}
