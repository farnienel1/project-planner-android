package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/*
 * Annual leave as the apps show it (RULEBOOK §9 "Leave as the apps show it", 1.144.0, web P20;
 * web lib/canonical/leaveDisplay.ts): a person's own rows, who on the team is away soon, who else is off beside a
 * request, what a calendar day is coloured, and the Team list's search, trade and order. Display only: nothing here
 * decides leave.
 *
 * iOS twins: none yet. The iPhone still works these out in Swift (`HolidayView.upcomingLeaveSection`,
 * `ownRequestsSection`, `HolidayRowView`, `teamHero`, `teamRequestCard`, `teamDayCell`, `filteredTeamPeople`).
 *
 * Kotlin passes the inputs and reads the answers back; null is "no answer", never a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.asCount(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** The `status` a leave row may have (`leaveRowStatus`): what its word and colour stand for. */
object LeaveRowStatus {
    /** Cancelling it was asked for and is still waiting: comes before the stored status. */
    const val CANCELLING = "cancelling"
    const val APPROVED = "approved"
    const val PENDING = "pending"
    const val REJECTED = "rejected"
}

/** The `tone` of a leave row's status word. Each app maps it to its own colour. */
object LeaveRowTone {
    const val AMBER = "amber"
    const val GREEN = "green"
    const val RED = "red"
}

/** `leaveCalendarDayColour`'s answers: one key per calendar day. Each app maps the keys to its own colours. */
object LeaveCalendarColour {
    const val OUTSIDE = "outside"
    const val SELECTED = "selected"
    const val TEAM_ONE = "teamOne"
    const val TEAM_ONE_PENDING = "teamOnePending"
    const val TEAM_MANY = "teamMany"
    const val TEAM_MANY_PENDING = "teamManyPending"
    const val BANK_HOLIDAY = "bankHoliday"
    const val APPROVED_FULL = "approvedFull"
    const val APPROVED_HALF = "approvedHalf"
    const val PENDING = "pending"
    const val WEEKEND = "weekend"
    const val NONE = "none"
}

/** A record's status word and colour, as `leaveRowStatus` answers: [status] ([LeaveRowStatus]), [text], [tone] ([LeaveRowTone]). */
data class LeaveRowStatusAnswer(val status: String, val text: String, val tone: String)

/** One leave record as a row (`leaveRowsForPerson`), every word the rulebook's. */
data class LeavePersonRow(
    val id: String,
    /** [spanText], with its leave days when it is more than one day: "Mon 8 Dec – Fri 12 Dec · 5 days", else "Mon 8 Dec". */
    val title: String,
    /** "Mon 8 Dec – Fri 12 Dec", or "Mon 8 Dec". */
    val spanText: String,
    /** The leave days it uses (`leaveDaysInRange`): weekends and the bank holidays given are out of a longer record. */
    val days: Double,
    /** "Full day", "AM" or "PM". */
    val slotText: String,
    /** One of [LeaveRowStatus]. */
    val status: String,
    val statusText: String,
    /** One of [LeaveRowTone]. */
    val tone: String,
)

/** [LeavePersonRows.upcoming]'s rows of one start month: "December 2026", "2.5 days". */
data class LeaveMonth(val monthKey: String, val label: String, val days: Double, val daysText: String, val rowIds: List<String>)

/**
 * The lists of a person's own leave page (`leaveRowsForPerson`), each in the rulebook's own order. One row per record.
 * - [upcoming]: not declined and not over before today, earliest first; [months] is the same rows by start month.
 * - [requests]: waiting for an answer (pending, or a cancellation asked for), whatever the dates, in the order given.
 * - [declined]: declined and not over before today, earliest first.
 */
data class LeavePersonRows(
    val upcoming: List<LeavePersonRow>,
    val requests: List<LeavePersonRow>,
    val declined: List<LeavePersonRow>,
    val months: List<LeaveMonth>,
)

/** `teamLeaveSoon`'s answer: who on the Team list is away today and in the next days, each person once, in list order. */
data class TeamLeaveSoon(
    val awayTodayIds: List<String>,
    val soonIds: List<String>,
    val awayTodayCount: Int,
    val soonCount: Int,
    /** "3 soon". */
    val soonText: String,
)

/** `leaveAlsoOff`'s answer: [names] by name, [text] "Also off: Bob Fox" ("" when nobody is). */
data class LeaveAlsoOff(val names: List<String>, val text: String)

/** What `leaveCalendarDayColour` is asked about one day. Leave [teamCount] out on a person's own calendar. */
data class LeaveDayColourInput(
    /** `leaveDayKind`'s `kind` for the person's own leave that day. */
    val kind: String? = null,
    /** Team calendar: how many people are on leave that day, and whether any of it is still a request. */
    val teamCount: Int? = null,
    val teamPending: Boolean = false,
    val bankHoliday: Boolean = false,
    val weekend: Boolean = false,
    /** Picked by the person looking. */
    val selected: Boolean = false,
    /** False for a day of the month before or after. */
    val inMonth: Boolean = true,
)

/** `annualLeaveTeamFilter`'s orders. */
object AnnualLeaveTeamSort {
    const val FIRST_NAME = "firstName"
    const val SURNAME = "surname"
    const val TRADE = "trade"
}

internal fun readLeaveRowStatus(answer: JsonElement?): LeaveRowStatusAnswer? {
    val o = answer as? JsonObject ?: return null
    return LeaveRowStatusAnswer(o["status"].asText() ?: return null, o["text"].asText() ?: return null, o["tone"].asText() ?: return null)
}

private fun readRow(o: JsonObject): LeavePersonRow? = LeavePersonRow(
    id = o["id"].asText() ?: return null,
    title = o["title"].asText() ?: return null,
    spanText = o["spanText"].asText() ?: return null,
    days = o["days"].asNumber() ?: return null,
    slotText = o["slotText"].asText() ?: return null,
    status = o["status"].asText() ?: return null,
    statusText = o["statusText"].asText() ?: return null,
    tone = o["tone"].asText() ?: return null,
)

/** `leaveRowsForPerson`'s answer, all or nothing: a row or list that cannot be read is no answer, never a shorter list. */
internal fun readLeavePersonRows(answer: JsonElement?): LeavePersonRows? {
    val o = answer as? JsonObject ?: return null
    fun rows(key: String): List<LeavePersonRow>? = o[key].asObjects()?.map { readRow(it) ?: return null }
    return LeavePersonRows(
        upcoming = rows("upcoming") ?: return null,
        requests = rows("requests") ?: return null,
        declined = rows("declined") ?: return null,
        months = o["months"].asObjects()?.map { month ->
            LeaveMonth(
                monthKey = month["monthKey"].asText() ?: return null,
                label = month["label"].asText() ?: return null,
                days = month["days"].asNumber() ?: return null,
                daysText = month["daysText"].asText() ?: return null,
                rowIds = month["rowIds"].asTexts() ?: return null,
            )
        } ?: return null,
    )
}

internal fun readTeamLeaveSoon(answer: JsonElement?): TeamLeaveSoon? {
    val o = answer as? JsonObject ?: return null
    return TeamLeaveSoon(
        awayTodayIds = o["awayTodayIds"].asTexts() ?: return null,
        soonIds = o["soonIds"].asTexts() ?: return null,
        awayTodayCount = o["awayTodayCount"].asCount() ?: return null,
        soonCount = o["soonCount"].asCount() ?: return null,
        soonText = o["soonText"].asText() ?: return null,
    )
}

internal fun readLeaveAlsoOff(answer: JsonElement?): LeaveAlsoOff? {
    val o = answer as? JsonObject ?: return null
    return LeaveAlsoOff(o["names"].asTexts() ?: return null, o["text"].asText() ?: return null)
}

/** `LEAVE_ROW_STATUS_LABELS`: each [LeaveRowStatus] → its word ("Awaiting approval"). iOS twin: none (`HolidayRowView.statusText`). */
suspend fun RulebookEngine.leaveRowStatusLabels(): Map<String, String>? =
    (constant("LEAVE_ROW_STATUS_LABELS").valueOrNull() as? JsonObject)?.mapValues { (_, word) -> word.asText() ?: return null }

/** `TEAM_LEAVE_SOON_DAYS`: how many days ahead "soon" looks, today and that day included. iOS twin: none. */
suspend fun RulebookEngine.teamLeaveSoonDays(): Int? = constant("TEAM_LEAVE_SOON_DAYS").valueOrNull().asCount()

/** `leaveRowStatus(record)`: a record's status word and colour, a waiting cancellation first. iOS twin: none (`HolidayRowView`). */
suspend fun RulebookEngine.leaveRowStatus(record: JsonObject): LeaveRowStatusAnswer? = leaveRowStatuses(listOf(record))?.single()

/** [leaveRowStatus] for each of [records], in order. Null when any had no answer. */
suspend fun RulebookEngine.leaveRowStatuses(records: List<JsonObject>): List<LeaveRowStatusAnswer>? =
    batchInTrips(records.map { RuleCall("leaveRowStatus", args(it)) }).map { readLeaveRowStatus(it.valueOrNull()) ?: return null }

/** `leaveSpanText(record)`: "Mon 8 Dec", or "Mon 8 Dec – Fri 12 Dec". iOS twin: none (`AnnualLeaveDateFormat`). */
suspend fun RulebookEngine.leaveSpanText(record: JsonObject): String? = leaveSpanTexts(listOf(record))?.single()

/** [leaveSpanText] for each of [records], in order. Null when any had no answer. */
suspend fun RulebookEngine.leaveSpanTexts(records: List<JsonObject>): List<String>? =
    batchInTrips(records.map { RuleCall("leaveSpanText", args(it)) }).map { it.valueOrNull().asText() ?: return null }

/** `leaveDaysText(days)` for each of [days]: "1 day", "0.5 days", "3 days". iOS twin: none (`AnnualLeaveDateFormat.dayCount`). */
suspend fun RulebookEngine.leaveDaysTexts(days: List<Double>): List<String>? =
    batchInTrips(days.map { RuleCall("leaveDaysText", args(JsonPrimitive(it))) }).map { it.valueOrNull().asText() ?: return null }

/** [leaveDaysTexts] for one figure. */
suspend fun RulebookEngine.leaveDaysText(days: Double): String? = leaveDaysTexts(listOf(days))?.single()

/**
 * `leaveRowsForPerson({ records, todayDayKey, timeZone, nonWorkingDayKeys })`: the lists of a person's own leave page.
 * [records] are that person's (`leaveRecordsForAccount`), [todayDayKey] the organisation's today, [nonWorkingDayKeys] the
 * region's bank holidays. iOS twin: none (`HolidayView.upcomingLeaveSection`, `ownRequestsSection`, in Swift).
 */
suspend fun RulebookEngine.leaveRowsForPerson(
    records: List<JsonObject>,
    todayDayKey: String,
    timeZone: String,
    nonWorkingDayKeys: List<String>,
): LeavePersonRows? = readLeavePersonRows(
    call("leaveRowsForPerson", args(JsonObject(mapOf(
        "records" to JsonArray(records),
        "todayDayKey" to JsonPrimitive(todayDayKey),
        "timeZone" to JsonPrimitive(timeZone),
        "nonWorkingDayKeys" to strings(nonWorkingDayKeys),
    )))).valueOrNull(),
)

/**
 * `teamLeaveSoon({ records, people, todayDayKey, timeZone, nonWorkingDayKeys, roster })`: who on the Team list
 * ([people], `annualLeaveTeamPeople`) has approved leave today and in the next [teamLeaveSoonDays] days. A person may
 * carry `leaveIds`, every id their leave is filed under. iOS twin: none (`HolidayView.teamAwayTodayCount`, `teamAwaySoonCount`).
 */
suspend fun RulebookEngine.teamLeaveSoon(
    records: List<JsonObject>,
    people: List<JsonObject>,
    todayDayKey: String,
    timeZone: String,
    nonWorkingDayKeys: List<String>,
    roster: List<JsonObject>,
): TeamLeaveSoon? = readTeamLeaveSoon(
    call("teamLeaveSoon", args(JsonObject(mapOf(
        "records" to JsonArray(records),
        "people" to JsonArray(people),
        "todayDayKey" to JsonPrimitive(todayDayKey),
        "timeZone" to JsonPrimitive(timeZone),
        "nonWorkingDayKeys" to strings(nonWorkingDayKeys),
        "roster" to JsonArray(roster),
    )))).valueOrNull(),
)

/**
 * `leaveAlsoOff({ record, teamRecords, people, roster, timeZone, nonWorkingDayKeys })` for each of [requests], in order:
 * the other people who share a line manager with the person asking and have approved leave on one of the same leave days.
 * [people] need a `name`. Every call carries the team's records and people, so as many go per trip as [tripSizeCarrying]
 * allows. Null when any had no answer. iOS twin: none (`HolidayView.teamRequestCard`'s "Also off").
 */
suspend fun RulebookEngine.leaveAlsoOff(
    requests: List<JsonObject>,
    teamRecords: List<JsonObject>,
    people: List<JsonObject>,
    roster: List<JsonObject>,
    timeZone: String,
    nonWorkingDayKeys: List<String>,
): List<LeaveAlsoOff>? {
    if (requests.isEmpty()) return emptyList()
    val shared = mapOf(
        "teamRecords" to JsonArray(teamRecords),
        "people" to JsonArray(people),
        "roster" to JsonArray(roster),
        "timeZone" to JsonPrimitive(timeZone),
        "nonWorkingDayKeys" to strings(nonWorkingDayKeys),
    )
    return batchInTrips(requests.map { RuleCall("leaveAlsoOff", args(JsonObject(shared + ("record" to it)))) }, tripSizeCarrying(JsonObject(shared)))
        .map { readLeaveAlsoOff(it.valueOrNull()) ?: return null }
}

/**
 * `leaveCalendarDayColour({ kind, teamCount, teamPending, bankHoliday, weekend, selected, inMonth })` for each of
 * [days], in order: one of [LeaveCalendarColour]. Null when any had no answer. iOS twin: none
 * (`HolidayView.faceVisual`, `teamDayCell`, in Swift).
 */
suspend fun RulebookEngine.leaveCalendarDayColours(days: List<LeaveDayColourInput>): List<String>? =
    batchInTrips(days.map { day ->
        RuleCall("leaveCalendarDayColour", args(JsonObject(buildMap {
            day.kind?.let { put("kind", JsonPrimitive(it)) }
            day.teamCount?.let {
                put("teamCount", JsonPrimitive(it))
                put("teamPending", JsonPrimitive(day.teamPending))
            }
            put("bankHoliday", JsonPrimitive(day.bankHoliday))
            put("weekend", JsonPrimitive(day.weekend))
            put("selected", JsonPrimitive(day.selected))
            put("inMonth", JsonPrimitive(day.inMonth))
        })))
    }).map { it.valueOrNull().asText() ?: return null }

/** `leaveRecordColour(record)`: one record's colour on its own days ([LeaveCalendarColour]). iOS twin: none. */
suspend fun RulebookEngine.leaveRecordColour(record: JsonObject): String? = call("leaveRecordColour", args(record)).valueOrNull().asText()

/**
 * `annualLeaveTeamFilter({ people, search, trade, sort })`: the Team list for a search (any part of the name, the line
 * under it or the trade, without case), a trade and an order ([AnnualLeaveTeamSort]). [people] need `displayName`,
 * `subtitle`, `tradeLabel`, `firstNameSort` and `surnameSort`. iOS twin: none (`HolidayView.filteredTeamPeople`).
 */
suspend fun RulebookEngine.annualLeaveTeamFilter(people: List<JsonObject>, search: String?, trade: String?, sort: String): List<JsonObject>? =
    call("annualLeaveTeamFilter", args(JsonObject(buildMap {
        put("people", JsonArray(people))
        search?.let { put("search", JsonPrimitive(it)) }
        trade?.let { put("trade", JsonPrimitive(it)) }
        put("sort", JsonPrimitive(sort))
    }))).valueOrNull().asObjects()

/** `annualLeaveTeamSorted(people, sort)`: the Team list in one order ([AnnualLeaveTeamSort]). iOS twin: none. */
suspend fun RulebookEngine.annualLeaveTeamSorted(people: List<JsonObject>, sort: String): List<JsonObject>? =
    call("annualLeaveTeamSorted", args(JsonArray(people), JsonPrimitive(sort))).valueOrNull().asObjects()

/** `annualLeaveTeamTrades(people)`: the trades offered above the Team list, each once, A to Z. iOS twin: none. */
suspend fun RulebookEngine.annualLeaveTeamTrades(people: List<JsonObject>): List<String>? =
    call("annualLeaveTeamTrades", args(JsonArray(people))).valueOrNull().asTexts()
