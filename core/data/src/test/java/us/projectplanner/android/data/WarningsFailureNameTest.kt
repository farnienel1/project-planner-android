package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner report 21 Dec: Warnings said only "Couldn't load the rules — try again". The page now names the input that
 * could not be read ("Details: …", and the log), in [WarningsData.INPUTS] order, so the cause is found without a device
 * log. Load state only: which warnings exist stays the rulebook's.
 */
class WarningsFailureNameTest {
    private val rows: Live = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
    private val ready = DecisionsState.Ready(JsonObject(emptyMap()))

    private fun lists(failing: Int? = null) = List(WarningsData.INPUTS.size) { i -> if (i == failing) Live.RulesUnavailable else rows }

    @Test fun eachInputThatCantBeReadIsNamed() {
        val expected = listOf("organisation document", "users", "operatives", "managers", "bookings", "manager bookings", "jobs")
        expected.forEachIndexed { i, name ->
            assertEquals(name, WarningsData.missingInput(ViewerState.Loading, lists(failing = i), ready))
        }
    }

    @Test fun theViewerAndTheApprovalsAreNamed() {
        assertEquals("viewer", WarningsData.missingInput(ViewerState.RulesUnavailable, lists(), ready))
        assertEquals("approvals (warningResolutions / acceptedBookingClashes read)", WarningsData.missingInput(ViewerState.Loading, lists(), DecisionsState.Failed))
        assertEquals("approvals (warningResolutionRecords)", WarningsData.missingInput(ViewerState.Loading, lists(), DecisionsState.RulesUnavailable))
    }

    @Test fun stillLoadingIsNotAFailure() {
        assertNull(WarningsData.missingInput(ViewerState.Loading, List(WarningsData.INPUTS.size) { null }, DecisionsState.NotLoaded))
        assertNull(WarningsData.missingInput(ViewerState.Loading, lists(), ready))
    }

    @Test fun theFirstFailureIsTheOneNamed() {
        val two = lists(failing = 4).toMutableList().also { it[6] = Live.RulesUnavailable }
        assertEquals("bookings", WarningsData.missingInput(ViewerState.Loading, two, DecisionsState.Failed))
    }

    private fun readyWith(active: List<WarningRow>, skipped: List<String>) =
        WarningsState.Ready(active, emptyList(), null, fromCache = false, failedSources = 0, skipped = skipped)

    private val row = NoticeRow("q1", NoticeRow.QUALIFICATION, "2026-12-21", "Qualification expired", "x")

    @Test fun homeNeverSaysAllClearWhenSomeChecksCouldNotRun() {
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(readyWith(emptyList(), listOf(WarningsData.CHECK_MATERIALS))))
        // Rows that did load are counted.
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(readyWith(listOf(row), listOf(WarningsData.CHECK_MATERIALS))))
        // Every check ran and every family is listed (1.148.0): a real all clear.
        assertEquals(HomeWarningsCount.Count(0), homeWarningsCountOf(readyWith(emptyList(), emptyList())))
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(WarningsState.RulesUnavailable("users")))
        assertEquals(HomeWarningsCount.Scanning, homeWarningsCountOf(WarningsState.Loading))
    }

    /** One of tomorrow's jobs could not be read: its missing row was counted as none ("Materials · 0", "All clear"). */
    @Test fun aJobWhoseMaterialsCouldNotBeReadCountsAsNotRead() {
        val line = JsonObject(emptyMap())
        val read: Live = Live.Rows(listOf(line), fromCache = false, failedSources = 0)
        val refused: Live = Live.Rows(emptyList(), fromCache = true, failedSources = 1)

        val one = WarningsData.materialReadsOf(listOf(Triple("job-1", read, rows), Triple("job-2", refused, rows)))
        // The job that was read keeps its rows; the refused one has none, and waits for no server.
        assertEquals(MaterialReads.Ready(listOf("job-1" to line), emptyList(), setOf("job-1"), fromCache = false, unread = true), one)
        assertTrue(WarningsData.materialsNotRead(one))

        val all = WarningsData.materialReadsOf(listOf(Triple("job-1", read, rows), Triple("job-2", rows, rows)))
        assertEquals(setOf("job-1", "job-2"), (all as MaterialReads.Ready).loadedJobIds)
        assertFalse(WarningsData.materialsNotRead(all))
        // Send records that could not be read do not hide the lines that were.
        assertFalse(WarningsData.materialsNotRead(WarningsData.materialReadsOf(listOf(Triple("job-1", read, refused)))))
        // No job is booked tomorrow, or the rulebook has no answer (named already, as no input could be made).
        assertFalse(WarningsData.materialsNotRead(MaterialReads.Ready(emptyList(), emptyList(), emptySet())))
        assertFalse(WarningsData.materialsNotRead(WarningsData.materialReadsOf(listOf(Triple("job-1", Live.RulesUnavailable, rows)))))
    }
}
