package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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

    @Test fun claimsMustAnswerForThePersonsCurrentIdOnly() {
        val reads = TeamTimesheetReads.underEveryId("priceWorkItems", listOf("now", "old", "operative-row", "old")).map { it as PlannedQuery.Where }
        assertEquals(listOf("now" to false, "old" to true, "operative-row" to true), reads.map { it.values.single() to it.skipRefused })
        assertTrue(reads.all { it.collection == "priceWorkItems" && it.field == "userId" && it.op == "==" })
    }

    @Test fun myOwnIdMustAnswerButAnOlderLoginMayBeRefused() {
        assertEquals(listOf("me" to false, "old" to true), TeamTimesheetReads.own("me", listOf("me", "old", "")).map { it as PlannedQuery.Where }.map { it.values.single() to it.skipRefused })
    }
}
