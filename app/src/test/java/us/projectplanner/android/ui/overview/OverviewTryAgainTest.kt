package us.projectplanner.android.ui.overview

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.offline.BookingPendingSync

/**
 * Daily Overview's "Couldn't load the rules — try again" when the day is read and only its words had no answer: Try again asks for
 * them. Without that only the day was asked for again, which had its answer, so the button did nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OverviewTryAgainTest {
    @Test fun tryAgainAsksForTheDaysWordsToo() = runTest(UnconfinedTestDispatcher()) {
        val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var answer: OverviewUi = OverviewUi.RulesUnavailable
        var times = 0
        val shown = mutableListOf<OverviewUi>()
        backgroundScope.launch {
            dayUi(MutableStateFlow(DailyOverviewState.Loading), flowOf(BookingPendingSync.NONE), asked) { _, _ -> times++; answer }.collect { shown += it }
        }
        assertEquals(listOf<OverviewUi>(OverviewUi.RulesUnavailable), shown)
        // Anything but "no rules" stands for the day with its words.
        answer = OverviewUi.Loading
        asked.emit(Unit)
        assertEquals(OverviewUi.Loading, shown.last())
        assertEquals(2, times)
        asked.emit(Unit)
        assertEquals("a day that has its answer is left alone", 2, times)
    }
}
