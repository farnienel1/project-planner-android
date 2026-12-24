package us.projectplanner.android.ui.leave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** My leave while Retry or a pull asks again (iOS `HolidayStore.loadData()` clears `errorMessage` before it reads). */
class LeaveWhileAskingTest {
    private fun ready(failed: Boolean, offline: Boolean = failed, held: Boolean = true) = LeaveUi.Ready(
        page = LeavePage.Mine, teamVisible = false, waitingCount = 0, monthTitle = "December 2026", leadingBlanks = 1, days = emptyList(),
        upcoming = emptyList(), requests = emptyList(), waiting = emptyList(), team = TeamListUi(trades = emptyList(), people = emptyList()),
        teamEmptyMessage = "", teamMonthTitle = "December 2026", teamLeadingBlanks = 1, teamDays = emptyList(), teamHero = null,
        offline = offline, leaveFailed = failed, leaveHeld = held,
    )

    @Test fun theNotSyncedCardGoesWhileItAsksAndComesBackIfItFailsAgain() {
        val asking = ready(failed = true).whileAsking(true) as LeaveUi.Ready
        assertFalse(asking.leaveFailed)
        assertFalse(asking.offline)
        assertEquals(ready(failed = true), ready(failed = true).whileAsking(false))
    }

    /** Fails without the fix: the warning went and the page looked as if there was no leave. */
    @Test fun aFailedPageThatHoldsNothingIsLoadingWhileItAsks() {
        assertEquals(LeaveUi.Loading, ready(failed = true, held = false).whileAsking(true))
        assertEquals("and says so again when it fails", ready(failed = true, held = false), ready(failed = true, held = false).whileAsking(false))
        assertEquals("no leave at all is not a failure", ready(failed = false, held = false), ready(failed = false, held = false).whileAsking(true))
    }

    /** Leave held from before keeps its "Last updated" line, and nothing else changes. */
    @Test fun aPageThatDidNotFailStaysAsItIs() {
        assertEquals(ready(failed = false, offline = true), ready(failed = false, offline = true).whileAsking(true))
        assertEquals(LeaveUi.Loading, LeaveUi.Loading.whileAsking(true))
    }
}
