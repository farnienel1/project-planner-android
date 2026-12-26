package us.projectplanner.android.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The last whole list of warnings stays while a newer one can't be made ([WarningsKept]; iOS `WarningsService`, known issue #360). */
class WarningsKeptTest {
    private val row = NoticeRow("q1", NoticeRow.QUALIFICATION, "2026-12-21", "Qualification expired", "x")
    private val list = WarningsState.Ready(listOf(row), emptyList(), null, fromCache = false, failedSources = 0)
    private val unread = WarningsState.Ready(emptyList(), emptyList(), null, fromCache = false, failedSources = 1, notChecked = WarningsNotChecked.Bookings)
    private val kept = WarningsKept()

    private suspend fun shown(vararg states: WarningsState) = kept.over(flowOf(*states)).toList()

    @Test fun beforeAnyListEverythingIsSaidAsItIs() = runTest {
        assertEquals(
            listOf(WarningsState.Loading, unread, WarningsState.RulesUnavailable("users")),
            shown(WarningsState.Loading, unread, WarningsState.RulesUnavailable("users")),
        )
    }

    @Test fun bookingsThatCannotBeReadLeaveTheLastListAndSayWhy() = runTest {
        assertEquals(listOf(list, list.copy(notChecked = WarningsNotChecked.Bookings)), shown(list, unread))
    }

    @Test fun noRulebookAnswerLeavesTheLastList() = runTest {
        assertEquals(listOf(list, list.copy(notChecked = WarningsNotChecked.Rules("users"))), shown(list, WarningsState.RulesUnavailable("users")))
    }

    /** The page was away for some seconds: its reads start again, and the list does not blink back to "Loading warnings…". */
    @Test fun readingAgainKeepsTheList() = runTest {
        shown(list)
        val next = list.copy(active = emptyList())
        assertEquals(listOf(list, next), shown(WarningsState.Loading, next))
        // Another company, or the page opened afresh: nothing of the last list.
        kept.forget()
        assertEquals(listOf(WarningsState.Loading), shown(WarningsState.Loading))
    }

    /** A kept empty list with bookings that can't be read is not "All clear" on Home. */
    @Test fun homeDoesNotCallAnUncheckedListClear() = runTest {
        val clear = list.copy(active = emptyList())
        assertEquals(listOf(HomeWarningsCount.Count(0), HomeWarningsCount.Unavailable), shown(clear, unread).map(::homeWarningsCountOf))
        assertEquals(listOf(HomeWarningsCount.Count(1), HomeWarningsCount.Count(1)), WarningsKept().let { k -> k.over(flowOf(list, unread)).toList() }.map(::homeWarningsCountOf))
    }

    @Test fun theLabourBookingsAreNamedFirst() {
        fun rows(failed: Int) = Live.Rows(emptyList(), fromCache = false, failedSources = failed)
        assertNull(WarningsData.bookingsNotRead(rows(0), rows(0)))
        assertEquals(WarningsNotChecked.Bookings, WarningsData.bookingsNotRead(rows(1), rows(1)))
        assertEquals(WarningsNotChecked.ManagerSchedules, WarningsData.bookingsNotRead(rows(0), rows(1)))
    }
}
