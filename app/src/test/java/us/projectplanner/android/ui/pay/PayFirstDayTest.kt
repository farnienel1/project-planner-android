package us.projectplanner.android.ui.pay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes

/** Which pay pages ask for the bookings back to their first day (known issue #723): their jobs are named from those. */
class PayFirstDayTest {
    private fun page(route: String, start: String? = "2026-12-07") = Page(route, listOfNotNull(start?.let { "start" to it }).toMap())

    @Test fun overtimeAndThePersonsOwnTimesheetAskForTheirFirstDay() {
        assertEquals("2026-12-07", firstDayToDownload(page(Routes.TIMESHEET), ownPage = true))
        for (own in listOf(true, false)) assertEquals("2026-12-07", firstDayToDownload(page(Routes.OVERTIME_LINES), own))
    }

    @Test fun otherPagesAndAPageWithNoDaysAskForNothing() {
        assertNull("a reviewer's page has no labour lines", firstDayToDownload(page(Routes.TIMESHEET), ownPage = false))
        assertNull(firstDayToDownload(page(Routes.TIMESHEET, start = null), ownPage = true))
        assertNull(firstDayToDownload(page(Routes.OVERTIME_LINES, start = " "), ownPage = true))
        assertNull(firstDayToDownload(page(Routes.TIMESHEETS), ownPage = true))
    }
}
