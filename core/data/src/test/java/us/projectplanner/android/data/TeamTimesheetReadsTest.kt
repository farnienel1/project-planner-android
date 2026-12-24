package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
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

    /** The rulebook's number counts the current pay run; without it the page says the rules could not be loaded. */
    @Test fun howFarBackIsTheRulebooksNumberLessTheCurrentRun() = runTest {
        suspend fun earlier(vararg rules: Pair<String, (JsonArray) -> JsonElement>) = TeamTimesheetReads.earlierRuns(CannedEngine(mapOf(*rules)))
        assertEquals(3, earlier("TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(4) }))
        assertNull(earlier())
        assertNull(earlier("TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(0) }))
    }
}
