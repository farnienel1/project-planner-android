package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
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
import us.projectplanner.android.data.WarningsData.Companion.changesTogether
import us.projectplanner.android.data.WarningsData.Companion.wholeList

/** When the Warnings scan starts again (`WarningsData.clashes`): once for changes that come together, never later for the first list. */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsChangesTogetherTest {
    /** The lists a scan reads: the bookings, and the person's own approvals. */
    private data class Lists(val bookings: Int, val approvals: Int = 0)

    private val changes = Channel<Lists>(Channel.UNLIMITED)
    private var listed = false

    /** Each scan as it started, and when. */
    private val scans = mutableListOf<Pair<Lists, Long>>()

    private fun TestScope.follow() {
        backgroundScope.launch {
            changes.consumeAsFlow()
                .changesTogether({ listed }) { before, now -> before.approvals != now.approvals }
                .mapLatest { scans += it to currentTime; delay(50); it }
                .collect { listed = true }
        }
        runCurrent()
    }

    @Test fun theFirstListIsNeverHeldBack() = runTest {
        follow()
        // The lists answer one after the other, before anything is shown: each goes on at once, as before.
        for (n in 1..3) { changes.send(Lists(n)); advanceTimeBy(10); runCurrent() }
        assertEquals(listOf(Lists(1) to 0L, Lists(2) to 10L, Lists(3) to 20L), scans)
        advanceTimeBy(60)
        assertTrue(listed)
    }

    /** Failed before: five scans, one for each. */
    @Test fun changesThatComeTogetherAreScannedOnce() = runTest {
        follow()
        changes.send(Lists(0))
        advanceTimeBy(1_000)
        scans.clear()
        for (n in 1..5) { changes.send(Lists(n)); advanceTimeBy(100); runCurrent() }
        assertEquals("not while they still come", emptyList<Pair<Lists, Long>>(), scans)
        advanceTimeBy(1_000)
        assertEquals("the last, a moment after it came", listOf(Lists(5) to 1_400L + CHANGES_TOGETHER_MS), scans)
        // A change on its own later is one scan too.
        changes.send(Lists(6))
        advanceTimeBy(1_000)
        assertEquals(Lists(6), scans.last().first)
        assertEquals(2, scans.size)
    }

    /** An approval or a dismissal shows at once, with whatever else was waiting. */
    @Test fun whatThePersonDidIsScannedAtOnce() = runTest {
        follow()
        changes.send(Lists(0))
        advanceTimeBy(1_000)
        scans.clear()
        changes.send(Lists(1))
        advanceTimeBy(100)
        changes.send(Lists(1, approvals = 1))
        runCurrent()
        assertEquals(listOf(Lists(1, approvals = 1) to 1_100L), scans)
        advanceTimeBy(1_000)
        assertEquals("the change that waited came with it", 1, scans.size)
    }

    @Test fun aListIsWholeOnceEveryCheckHasRunOnTheServersAnswers() {
        val ready = WarningsState.Ready(emptyList(), emptyList(), null, fromCache = false, failedSources = 0)
        assertTrue(wholeList(ready))
        assertFalse(wholeList(ready.copy(waiting = listOf(WarningsData.CHECK_UNBOOKED))))
        assertFalse(wholeList(ready.copy(cacheOnly = true)))
        assertFalse(wholeList(WarningsState.Loading))
        assertFalse(wholeList(WarningsState.RulesUnavailable("users")))
    }
}
