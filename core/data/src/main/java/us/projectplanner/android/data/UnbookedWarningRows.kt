package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.isWarningActiveEach
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.unbookedLabourInputFromRecords
import us.projectplanner.android.rulebook.unbookedLabourRows
import us.projectplanner.android.rulebook.unbookedScanDays

/**
 * Warnings' unbooked-labour rows (RULEBOOK §5, §17; parity A34, known issue #108), every step the rulebook's:
 *
 * 1. the roster folded one per email (`rosterPeople`: the kept people and `userIdAliases`), as web's roster and iOS's
 *    `unbookedPeopleOnePerEmail` give the rule;
 * 2. the rule's input from the records (`unbookedLabourInputFromRecords`, 1.143.0, [UnbookedLabourInput.records]);
 * 3. the rows (`unbookedLabourRows`), in the viewer's scope (`warningScopeFor`, passed as `scope`);
 * 4. only the rows not dismissed (`isWarningActive` with the row's id as its `resolutionKey`, as web
 *    `activeOrgWarnings` and iOS's `resolutionKey: id`).
 *
 * Each row is listed with the rulebook's own `message` and `severity`. The iPhone's card words (one card per day,
 * "N people are not booked on …", the "(missing Xh)" badge, the "Unbooked labour" title, "Book labour for this day",
 * "Open daily overview") and Dismiss are Swift with no export (P64, P63), so they are not shown. iOS twin of the whole:
 * `WarningsComputation.unbookedRows`, which builds the input in Swift; web `computeUnbookedLabourWarnings`.
 */
internal class UnbookedWarningRows(private val engine: RulebookEngine, private val zone: String) {
    /** The rows, or null when any rule had no answer (the family is then left out and named, never guessed). */
    suspend fun rows(
        window: JsonObject,
        detection: JsonObject,
        daySettings: JsonObject,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        labour: List<JsonObject>,
        managerBookings: List<JsonObject>,
        holidays: List<JsonObject>,
        scope: JsonObject,
        bankHolidayDayKeys: List<String>,
        decisions: JsonObject,
    ): List<NoticeRow>? {
        val start = window.text("startDayKey") ?: return null
        val end = window.text("endDayKey") ?: return null
        val folded = engine.rosterPeople(withAdminMarks(users)) ?: return null
        val people = folded.people ?: return null
        val aliases = folded.userIdAliases ?: return null
        val input = engine.unbookedLabourInputFromRecords(UnbookedLabourInput.records(
            timeZone = zone,
            startDayKey = start,
            endDayKey = end,
            bookings = labour,
            managerSiteBookings = managerBookings,
            operatives = operatives,
            users = people,
            userIdAliases = aliases,
            holidays = holidays,
            warningDetection = detection,
            payrollPolicy = daySettings["payrollPolicy"] ?: JsonNull,
            payrollPolicyState = daySettings["payrollPolicyState"] ?: JsonNull,
            scope = scope,
            bankHolidayDayKeys = bankHolidayDayKeys,
        )) ?: return null
        val rows = engine.unbookedLabourRows(input) ?: return null
        val keyed = rows.map { row -> row to row.text("id")?.takeIf { it.isNotEmpty() } }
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
                kind = NoticeRow.UNBOOKED,
                dayKey = row.text("dayKey") ?: return null,
                title = "",
                message = row.text("message") ?: return null,
                severity = row.text("severity"),
                rule = row,
            )
        }
    }

    companion object {
        /**
         * `unbookedScanDays` for the organisation document at [now]: the Warnings window (`clashLookaheadMode`,
         * `clashLookaheadDays`, the payment runs), with weekends and their "Hours to cover" toggles and the region's
         * [bankHolidayDayKeys] (null: asked without them, for the window's first and last day only, as the bank holidays
         * of those years are what is then loaded). Null without an answer. Web `computeUnbookedScanWindow`.
         */
        suspend fun window(engine: RulebookEngine, orgData: JsonObject, detection: JsonObject, now: Long, zone: String, bankHolidayDayKeys: List<String>?): JsonObject? {
            val invoicing = engine.parseInvoicing(orgData["invoicing"] as? JsonObject) ?: return null
            return engine.unbookedScanDays(JsonObject(buildMap {
                put("referenceIso", JsonPrimitive(DailyOverviewInput.iso(now)))
                put("timeZone", JsonPrimitive(zone))
                put("clashLookaheadMode", detection["clashLookaheadMode"] ?: JsonNull)
                put("clashLookaheadDays", detection["clashLookaheadDays"] ?: JsonNull)
                put("paymentRunMode", invoicing["paymentRunMode"] ?: JsonNull)
                put("ranges", invoicing["paymentRunDateRanges"] ?: JsonArray(emptyList()))
                put("recurringRunStartDay", invoicing["recurringRunStartDay"] ?: JsonNull)
                put("recurringRunEndDay", invoicing["recurringRunEndDay"] ?: JsonNull)
                put("includeWeekends", detection["includeWeekendsForUnbookedLabour"] ?: JsonNull)
                put("weekendCoverage", detection["weekendCoverage"] ?: JsonNull)
                put("bankHolidayDayKeys", JsonArray((bankHolidayDayKeys ?: emptyList()).map(::JsonPrimitive)))
            }))
        }

        /** The calendar years from [window]'s first to last day (the bank holiday years to load). Plumbing only. */
        fun years(window: JsonObject): Set<Int>? {
            val first = window.text("startDayKey")?.take(4)?.toIntOrNull() ?: return null
            val last = window.text("endDayKey")?.take(4)?.toIntOrNull() ?: return null
            return if (last < first) null else (first..last).toSet()
        }
    }
}
