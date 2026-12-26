package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.WarningsData.Companion.CHANGES_TOGETHER_MS
import us.projectplanner.android.data.WarningsData.Companion.CHANGES_WAIT_AT_MOST_MS
import us.projectplanner.android.data.WarningsData.Companion.scannedTogether
import us.projectplanner.android.data.WarningsData.Companion.wholeList

/**
 * When the Warnings scan starts again ([scannedTogether], which `WarningsData.clashes` runs in): once for changes that come
 * together, never later for the first list. The scan itself is a stand-in of 50 milliseconds.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsChangesTogetherTest {
    private fun rows(n: Int) = Live.Rows(emptyList(), fromCache = false, failedSources = n)

    /** What `clashes` reads, in its order and of its kinds. */
    private val inputs: List<MutableStateFlow<Any?>> = listOf(
        ViewerState.Loading, rows(0), rows(0), rows(0), rows(0), rows(0), rows(0), rows(0),
        DecisionsState.NotLoaded, 0L, PlannedRows(emptyList(), fromCache = false, failedSources = 0), MaterialReads.Loading, rows(0), BankHolidayYears(),
    ).map { MutableStateFlow(it) }
    private val bookings = inputs[5]

    /** Another answer of the same kind. */
    private fun another(now: Any?, n: Int): Any = when (now) {
        is ViewerState -> ViewerState.RulesUnavailable
        is DecisionsState -> DecisionsState.Failed
        is Long -> now + n
        is PlannedRows -> now.copy(failedSources = n)
        is MaterialReads -> MaterialReads.RulesUnavailable
        is BankHolidayYears -> BankHolidayYears(missing = setOf(n))
        else -> rows(n)
    }

    private val whole = WarningsState.Ready(emptyList(), emptyList(), null, fromCache = false, failedSources = 0)

    /** The scans as they started: when, and with how many of the bookings. */
    private val scans = mutableListOf<Pair<Long, Int>>()
    private fun last() = scans.last().second

    private fun TestScope.follow(list: WarningsState = whole) {
        backgroundScope.launch {
            scannedTogether(inputs, testScheduler.timeSource) { changes ->
                changes.mapLatest { scans += currentTime to (it[5] as Live.Rows).failedSources; delay(50); list }
            }.collect {}
        }
        advanceTimeBy(1_000)
        assertEquals(listOf(0L to 0), scans)
        scans.clear()
    }

    /** Until a whole list is out each answer goes on at once, as before: a check that still waits, this phone's copy, no answer. */
    @Test fun theFirstListIsNeverHeldBack() = runTest {
        val unfinished = listOf(whole.copy(waiting = listOf(WarningsData.CHECK_UNBOOKED)), whole.copy(cacheOnly = true), WarningsState.Loading, WarningsState.RulesUnavailable("users"))
        for (list in unfinished) {
            assertFalse(wholeList(list))
            bookings.value = rows(0)
            scans.clear()
            val began = currentTime
            val following = backgroundScope.launch {
                scannedTogether(inputs, testScheduler.timeSource) { changes -> changes.mapLatest { scans += currentTime - began to (it[5] as Live.Rows).failedSources; list } }.collect {}
            }
            runCurrent()
            for (n in 1..3) { advanceTimeBy(100); bookings.value = rows(n); runCurrent() }
            following.cancel()
            assertEquals("$list", listOf(0L to 0, 100L to 1, 200L to 2, 300L to 3), scans)
        }
        assertTrue(wholeList(whole))
    }

    /** Failed before: five scans, one for each. */
    @Test fun changesThatComeTogetherAreScannedOnce() = runTest {
        follow()
        for (n in 1..5) { bookings.value = rows(n); advanceTimeBy(100); runCurrent() }
        assertEquals("not while they still come", emptyList<Pair<Long, Int>>(), scans)
        advanceTimeBy(1_000)
        assertEquals("the last, a moment after it came", listOf(1_400L + CHANGES_TOGETHER_MS to 5), scans)
        // A change on its own later is one scan too, after a whole wait of its own.
        val at = currentTime
        bookings.value = rows(6)
        advanceTimeBy(1_000)
        assertEquals(at + CHANGES_TOGETHER_MS to 6, scans.last())
        assertEquals(2, scans.size)
    }

    /** Failed before: no scan at all until the changes stopped. */
    @Test fun changesThatKeepComingAreScannedEverySecond() = runTest {
        follow()
        for (n in 1..35) { bookings.value = rows(n); advanceTimeBy(100) }
        assertEquals("a second after the first that waited, and again", listOf(2_000L, 3_000L, 4_000L), scans.map { it.first })
        assertEquals(1_000L, CHANGES_WAIT_AT_MOST_MS)
        advanceTimeBy(1_000)
        assertEquals("and the last is never left out", 35, last())
    }

    /** An approval or a dismissal shows at once, with whatever else was waiting; every other input waits. */
    @Test fun onlyWhatThePersonDidIsScannedAtOnce() = runTest {
        follow()
        inputs.forEachIndexed { i, input ->
            bookings.value = rows(100 + i)
            advanceTimeBy(100)
            assertEquals("the change of the bookings waits", 0, scans.size)
            val theirs = input.value is DecisionsState || input.value is PlannedRows
            val at = currentTime
            input.value = another(input.value, 200 + i)
            advanceTimeBy(1_000)
            assertEquals("input $i", listOf(if (theirs) at else at + CHANGES_TOGETHER_MS), scans.map { it.first })
            scans.clear()
        }
    }
}
