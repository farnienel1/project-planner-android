package us.projectplanner.android.ui.report

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.ReportRange

/** The custom range as iOS `WeeklyReportView` keeps it. */
class WeeklyReportRangeTest {
    @Test fun aStartAfterTheEndMovesTheEnd() {
        assertEquals("2026-12-20" to "2026-12-20", WeeklyReportViewModel.customRange("2026-12-20", "2026-12-13"))
    }

    @Test fun anOrderedRangeIsKept() {
        assertEquals("2026-12-07" to "2026-12-13", WeeklyReportViewModel.customRange("2026-12-07", "2026-12-13"))
        assertEquals("2026-12-07" to "2026-12-07", WeeklyReportViewModel.customRange("2026-12-07", "2026-12-07"))
    }

    /**
     * With no answer for the range's words the page said "Couldn't load the rules — try again" for good: nothing asked
     * again. Now Try again asks at once, and the page comes back with the range.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aCustomRangeWithNoAnswerIsAskedForAgainOnTryAgain() = runTest {
        val tryAgain = MutableSharedFlow<Unit>()
        val answers = ArrayDeque(listOf(null, null, "13–20 Dec 2026"))
        val askedFor = mutableListOf<Pair<String, String>>()
        var misses = 0
        val range = async {
            WeeklyReportViewModel.askCustomRange("2026-12-13", "2026-12-20", onMiss = { misses++ }, asked = tryAgain) { start, end ->
                askedFor += start to end
                answers.removeFirst()
            }
        }
        runCurrent()
        assertEquals("the page is told", 1, misses)
        tryAgain.emit(Unit)
        runCurrent()
        assertEquals(2, misses)
        assertFalse(range.isCompleted)
        tryAgain.emit(Unit)
        runCurrent()
        assertEquals(ReportRange("2026-12-13", "2026-12-20", "13–20 Dec 2026"), range.await())
        assertEquals("at once, not after a wait", 0L, currentTime)
        assertEquals(List(3) { "2026-12-13" to "2026-12-20" }, askedFor)
    }

    /** iOS `applyQuickRange(.custom)` leaves the two dates as they are: last week shown, last week to start from. */
    @Test fun customRangeOpensWithTheDaysShown() {
        val thisWeek = ReportRange("2026-12-07", "2026-12-13", "7–13 Dec 2026")
        val lastWeek = ReportRange("2026-11-30", "2026-12-06", "30 Nov – 6 Dec 2026")
        val period = ReportRange("2026-12-01", "2026-12-31", "1–31 Dec 2026")
        fun page(quick: QuickRange, selected: ReportRange) = WeeklyReportUi.Ready(thisWeek, lastWeek, period, quick, selected, offline = false)
        assertEquals("2026-12-07" to "2026-12-13", WeeklyReportViewModel.customStart(page(QuickRange.ThisWeek, thisWeek)))
        assertEquals("2026-11-30" to "2026-12-06", WeeklyReportViewModel.customStart(page(QuickRange.LastWeek, lastWeek)))
        assertEquals("2026-12-01" to "2026-12-31", WeeklyReportViewModel.customStart(page(QuickRange.Invoicing, period)))
        // Tapped again, a custom range keeps the days it has.
        assertNull(WeeklyReportViewModel.customStart(page(QuickRange.Custom, ReportRange("2026-12-03", "2026-12-04", "3–4 Dec 2026"))))
        assertNull(WeeklyReportViewModel.customStart(WeeklyReportUi.Loading))
    }
}
