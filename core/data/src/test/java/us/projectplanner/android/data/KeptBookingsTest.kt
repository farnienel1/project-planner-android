package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** [holding]: a page's bookings are read once its list has heard of what the save before has just kept, or after five seconds. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KeptBookingsTest {
    private class Lists(val labour: Live.Rows, val schedule: Live.Rows)

    private fun rows(vararg ids: String) =
        Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = ids.map { StoredDocument(it, JsonObject(emptyMap())) })

    private val before = Lists(rows("A"), rows())
    private val list = MutableStateFlow<Lists?>(before)

    private fun TestScope.asked(kept: Set<String>) = async { list.holding(kept) { listOf(it.labour, it.schedule) } }

    @Test fun withNothingJustKeptItIsTheListAsItIs() = runTest {
        assertEquals(before, asked(emptySet()).await())
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun itWaitsUntilBothListsTogetherHoldThemAll() = runTest {
        val read = asked(setOf("B", "C"))
        runCurrent()
        list.value = Lists(rows("A", "B"), rows())
        runCurrent()
        assertFalse("C is still missing", read.isCompleted)
        val both = Lists(rows("A", "B"), rows("C"))
        list.value = both
        assertEquals(both, read.await())
    }

    /** A booking deleted since never comes: the newest list then, never the first. */
    @Test fun afterFiveSecondsItIsTheNewestList() = runTest {
        val read = asked(setOf("B"))
        runCurrent()
        val newest = Lists(rows(), rows())
        list.value = newest
        advanceTimeBy(KEPT_HEARD_WITHIN_MS - 1)
        assertFalse(read.isCompleted)
        assertEquals(newest, read.await())
        assertEquals(KEPT_HEARD_WITHIN_MS, testScheduler.currentTime)
    }
}
