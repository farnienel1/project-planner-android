package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Bookings that could not be read make no list of warnings, and the reason is named (iOS `WarningsDataCompleteness`, known issues #360, #1212). */
class WarningsNotCheckedTest {
    /** Nothing was checked: Home says neither "All clear" nor a number from before. */
    @Test fun homeDoesNotCallAnUncheckedListClear() {
        val unread = WarningsState.Ready(emptyList(), emptyList(), null, fromCache = false, failedSources = 0, notChecked = WarningsNotChecked.Bookings)
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(unread))
        assertEquals(HomeWarningsCount.Count(0), homeWarningsCountOf(unread.copy(notChecked = null)))
    }

    @Test fun theLabourBookingsAreNamedFirst() {
        fun rows(failed: Int) = Live.Rows(emptyList(), fromCache = false, failedSources = failed)
        assertNull(WarningsData.bookingsNotRead(rows(0), rows(0)))
        assertEquals(WarningsNotChecked.Bookings, WarningsData.bookingsNotRead(rows(1), rows(1)))
        assertEquals(WarningsNotChecked.ManagerSchedules, WarningsData.bookingsNotRead(rows(0), rows(1)))
    }
}
