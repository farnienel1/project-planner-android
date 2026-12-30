package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery

/** Which reads User timesheets and My Timesheets make ([TeamTimesheetReads]); what the rules refuse is `PlannedSourceStatesTest`. */
class TeamTimesheetReadsTest {
    private val phone = "6A9632BA-1111-4222-8333-444455556666"
    private fun List<PlannedQuery>.on(field: String) = map { it as PlannedQuery.Where }.filter { it.field == field }

    @Test fun everyIdIsAskedTenAtATimeAndARefusedOneMayBeLeftOut() {
        val ids = (1..12).map { "person$it" }
        val reads = TeamTimesheetReads.queries(ids + ids.take(1) + "", emptyList())
        assertEquals(listOf(ids.take(10), ids.drop(10)), reads.on("userId").map { it.values })
        assertTrue(reads.all { (it as PlannedQuery.Where).collection == "settings" && it.skipRefused })
    }

    @Test fun anIdAnIPhoneStoredIsAlsoAskedInTheOtherSpellingInAReadOfItsOwn() {
        assertEquals(listOf(listOf(phone, "ollie"), listOf(phone.lowercase())), TeamTimesheetReads.queries(listOf(phone, "ollie"), emptyList()).on("userId").map { it.values })
        assertEquals(emptyList<String>(), TeamTimesheetReads.caseVariants(listOf("Ab1Mixed", phone.lowercase(), phone)))
    }

    @Test fun anAdminAlsoReadsTheRecentRunsWhoeverTheyAreStoredUnder() {
        val reads = TeamTimesheetReads.queries(listOf("ollie"), listOf("2026-12-07", "2026-11-30", "2026-12-07"))
        assertEquals(listOf(listOf("2026-12-07"), listOf("2026-11-30")), reads.on("weekStartKey").map { it.values })
        assertTrue(reads.on("weekStartKey").all { it.op == "==" })
        assertEquals(emptyList<PlannedQuery>(), TeamTimesheetReads.queries(listOf("ollie"), emptyList()).on("weekStartKey"))
    }

    @Test fun theWholeCompanysExportedSheetsAreRead() {
        val read = TeamTimesheetReads.queries(emptyList(), emptyList()).single() as PlannedQuery.Where
        assertEquals(PlannedQuery.Where("settings", "exportedAt", "!=", emptyList(), skipRefused = true), read)
    }

    /**
     * RULEBOOK §4.5 (1.204.0): the recent runs are the listed ones, so after a change of the payment runs the ones before it are the
     * earlier setting's own. The rulebook's number counts the current run; without it the page says the rules could not be
     * loaded. Fails without the fix: the runs of the present setting were read, whose first days no sheet of before has.
     */
    @Test fun theRecentRunsAreTheListedOnesAsManyAsTheRulebookSays() = runTest {
        fun run(start: String, end: String) = JsonObject(mapOf("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end)))
        val listed = JsonArray(listOf(run("2026-10-05", "2026-10-11"), run("2026-10-01", "2026-10-04"), run("2026-09-16", "2026-09-30"), run("2026-09-01", "2026-09-15")))
        val history = JsonArray(listOf(JsonObject(mapOf("recordedAtDayKey" to JsonPrimitive("2026-10-05")))))
        val base = PayData.Base(
            "2026-10-08T09:00:00Z", "2026-10-08", JsonObject(emptyMap()), true, "GBP", JsonObject(mapOf("paymentRunHistory" to history)), PayRun("2026-10-05", "2026-10-11", "now"),
            JsonObject(emptyMap()), JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), emptyList(), offline = false,
        )
        val asked = mutableListOf<JsonObject>()
        suspend fun recent(b: PayData.Base, vararg rules: Pair<String, (JsonArray) -> JsonElement>) = TeamTimesheetReads.recentRuns(CannedEngine(mapOf(*rules)), b, "Europe/London")
        val list = "selectableTimesheetPaymentRunPeriods" to { a: JsonArray -> asked += a[0].jsonObject; listed }
        assertEquals(listOf("2026-10-05" to "2026-10-11", "2026-10-01" to "2026-10-04", "2026-09-16" to "2026-09-30"), recent(base, list, "TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(3) }))
        assertEquals("with the settings before", history, asked.single()["historicalWindows"])
        assertEquals(JsonPrimitive(4), asked.single()["lookbackCount"])
        // The run that holds today is one of them also when it is not listed yet (date ranges with days between them).
        assertEquals(
            listOf("2026-10-15" to "2026-10-22", "2026-10-05" to "2026-10-11"),
            recent(base.copy(run = PayRun("2026-10-15", "2026-10-22", "next")), list, "TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(2) }),
        )
        assertNull(recent(base, list))
        assertNull(recent(base, list, "TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(0) }))
        assertNull(recent(base, "TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(3) }))
    }
}
