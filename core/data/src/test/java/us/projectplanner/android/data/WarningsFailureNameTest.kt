package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        // Every check ran and every family is listed (after P166): a real all clear.
        assertEquals(HomeWarningsCount.Count(0), homeWarningsCountOf(readyWith(emptyList(), emptyList()).copy(unlisted = emptyList())))
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(WarningsState.RulesUnavailable("users")))
        assertEquals(HomeWarningsCount.Scanning, homeWarningsCountOf(WarningsState.Loading))
    }
}
