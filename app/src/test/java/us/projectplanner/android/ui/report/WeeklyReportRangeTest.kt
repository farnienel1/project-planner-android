package us.projectplanner.android.ui.report

import org.junit.Assert.assertEquals
import org.junit.Test

/** The custom range as iOS `WeeklyReportView` keeps it. */
class WeeklyReportRangeTest {
    @Test fun aStartAfterTheEndMovesTheEnd() {
        assertEquals("2026-12-20" to "2026-12-20", WeeklyReportViewModel.customRange("2026-12-20", "2026-12-13"))
    }

    @Test fun anOrderedRangeIsKept() {
        assertEquals("2026-12-07" to "2026-12-13", WeeklyReportViewModel.customRange("2026-12-07", "2026-12-13"))
        assertEquals("2026-12-07" to "2026-12-07", WeeklyReportViewModel.customRange("2026-12-07", "2026-12-07"))
    }
}
