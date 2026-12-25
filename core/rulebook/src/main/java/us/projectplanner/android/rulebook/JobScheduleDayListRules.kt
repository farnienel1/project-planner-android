package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * A job's scheduling days as a list, a booking leaving its group, and the PAYE note on Edit booking (RULEBOOK §21, §25;
 * 1.149.0, P157 and P73; web lib/canonical/jobScheduleDayList.ts and bookingPersonPaye.ts). iOS twins: none yet. The
 * iPhone still works them out in Swift (`ProjectDetailView.schedulingDayCard`, `detachBookingFromGroupAndEdit`,
 * `LabourBookingEditOptions.isPaye`).
 */

/** The labour bookings made together on one day: [headerText] is "Group booking · 3 people". */
data class JobScheduleDayGroup(val id: String, val headerText: String)

/** One booking of a day. The rule names it by id; the person's or firm's name is the grid's. */
data class JobScheduleDayRow(
    val collection: String,
    val bookingId: String,
    /** "07:30–16:00 · no break", "FULL DAY"; a firm's start to finish only. */
    val timesText: String,
    /** "11h (8h + 2h × 1.5)"; null for a firm. */
    val hoursText: String?,
    val hasOvertime: Boolean,
    /** Set on every row of two or more labour bookings made together. */
    val group: JobScheduleDayGroup?,
    /** The group's header goes above this row. */
    val startsGroup: Boolean,
)

/** One `jobScheduleDayList` day: [title] "Tue · 17 Nov · Today", [countText] "3 booked", [overtimeText] "+2.5h OT (x1.5)". */
data class JobScheduleDay(
    val dayKey: String,
    val title: String,
    val isToday: Boolean,
    val countText: String,
    /** Null with none to show. */
    val overtimeText: String?,
    val rows: List<JobScheduleDayRow>,
)

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** A field that is text or null; anything else ([ok] false) is not an answer. */
private fun JsonObject.textOrNone(name: String): Maybe<String>? = when (val v = this[name]) {
    null, JsonNull -> Maybe(null)
    else -> v.string()?.let { Maybe(it) }
}

private fun JsonElement.dayRow(): JobScheduleDayRow? {
    val row = this as? JsonObject ?: return null
    val group = when (val g = row["group"]) {
        null, JsonNull -> null
        else -> (g as? JsonObject)?.let { JobScheduleDayGroup(it["id"].string() ?: return null, it["headerText"].string() ?: return null) } ?: return null
    }
    return JobScheduleDayRow(
        collection = row["collection"].string() ?: return null,
        bookingId = row["bookingId"].string() ?: return null,
        timesText = row["timesText"].string() ?: return null,
        hoursText = (row.textOrNone("hoursText") ?: return null).value,
        hasOvertime = row["hasOvertime"].flag() ?: return null,
        group = group,
        startsGroup = row["startsGroup"].flag() ?: return null,
    )
}

/**
 * `JOB_SCHEDULE_NO_BOOKINGS_TEXT`: "No bookings", what a day with none says in this list, and on My Schedule's operative
 * week. iOS: the same words in Swift (`MyScheduleView.dayRow`).
 */
suspend fun RulebookEngine.noBookingsText(): String? = textConstant("JOB_SCHEDULE_NO_BOOKINGS_TEXT")

/**
 * `jobScheduleDayList({ dayKeys, jobId?, bookings, managerSiteBookings, subcontractorBookings, settings, timeZone, todayKey })`:
 * the days in order, each with its bookings in the rulebook's order (managers, labour with the bookings made together
 * first, firms), counts and overtime. The bookings are the readers' rows. Null without an answer, or when a day does not
 * read.
 */
suspend fun RulebookEngine.jobScheduleDayList(input: JsonObject): List<JobScheduleDay>? =
    (call("jobScheduleDayList", JsonArray(listOf(input))).valueOrNull() as? JsonArray)?.map { element ->
        val day = element as? JsonObject ?: return null
        JobScheduleDay(
            dayKey = day["dayKey"].string() ?: return null,
            title = day["title"].string() ?: return null,
            isToday = day["isToday"].flag() ?: return null,
            countText = day["countText"].string() ?: return null,
            overtimeText = (day.textOrNone("overtimeText") ?: return null).value,
            rows = (day["rows"] as? JsonArray ?: return null).map { it.dayRow() ?: return null },
        )
    }

/**
 * `bookingLeaveGroupWriteFields(booking)` → `{ set, remove }`: what the saved edit of one booking of a group writes as
 * well, in the SAME update, so the booking leaves the group (owner, 23 Dec: only when the edit is saved). Nothing for a
 * booking in no group. [booking] is the reader's row or the stored document.
 */
suspend fun RulebookEngine.bookingLeaveGroupWriteFields(booking: JsonObject): JsonObject? =
    call("bookingLeaveGroupWriteFields", JsonArray(listOf(booking))).valueOrNull() as? JsonObject

/**
 * `bookingPersonIsPayeOnDay({ booking, operatives, users, dayKey, timeZone, userIdAliases })`: whether the person on a
 * labour booking is PAYE on [dayKey]; the note `BOOKING_PERSON_PAYE_NOTE` shows only when true. [Answered.value] null:
 * nobody matches, or their employment type cannot be read. Null without an answer. Either way no note.
 *
 * @param users the users rows with `employmentType`, `employmentTypeTransitionFrom` and `employmentTypeEffectiveAt`
 *   (ISO-8601 UTC); while pay is private, with their pay profile laid over.
 */
suspend fun RulebookEngine.bookingPersonIsPayeOnDay(
    operativeId: String,
    operatives: List<JsonObject>,
    users: List<JsonObject>,
    dayKey: String,
    timeZone: String,
    userIdAliases: JsonObject?,
): Answered<Boolean>? {
    val answer = call("bookingPersonIsPayeOnDay", JsonArray(listOf(JsonObject(mapOf(
        "booking" to JsonObject(mapOf("operativeId" to JsonPrimitive(operativeId))),
        "operatives" to JsonArray(operatives),
        "users" to JsonArray(users),
        "dayKey" to JsonPrimitive(dayKey),
        "timeZone" to JsonPrimitive(timeZone),
        "userIdAliases" to (userIdAliases ?: JsonNull),
    ))))).valueOrNull() ?: return null
    return if (answer is JsonNull) Answered(null) else Answered(answer.flag() ?: return null)
}
