package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner report 21 Dec: "initially Warnings says 0 but there are loads of warnings". The scan ran on the first snapshot
 * of each list, often only this phone's cache (empty or old), and published "0" / "All clear" before the server
 * answered. Now, as iOS `scanWhenInputsHaveLoaded` waits for `WarningInputsReadiness`, nothing is published online until
 * every input has a server answer or has failed ([WarningsData.waitForServer]). Data readiness only: which warnings
 * exist stays the rulebook's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsWaitForServerTest {
    private val row = NoticeRow("q1", NoticeRow.QUALIFICATION, "2026-12-21", "Qualification expired", "x")

    private fun ready(active: List<WarningRow>, fromCache: Boolean, failed: Int = 0) =
        WarningsState.Ready(active, emptyList(), null, fromCache = fromCache, failedSources = failed)

    @Test fun anEmptyCachedListIsNeverPublishedBeforeTheServerAnswers() = runTest {
        val scan = MutableStateFlow<WarningsState>(WarningsState.Loading)
        val seen = mutableListOf<WarningsState>()
        val job = launch { WarningsData.waitForServer(scan, flowOf(true)).toList(seen) }
        runCurrent()
        // The first snapshot: only the cache answered, and it holds nothing.
        scan.value = ready(emptyList(), fromCache = true)
        runCurrent()
        // The server's answer: one warning.
        scan.value = ready(listOf(row), fromCache = false)
        runCurrent()
        job.cancel()
        assertEquals(listOf(WarningsState.Loading, ready(listOf(row), fromCache = false)), seen)
        assertFalse("no 0 before the server", seen.any { it is WarningsState.Ready && it.active.isEmpty() })
        // Home's chip: "Scanning…" while waiting, then the server's count.
        assertEquals(listOf(HomeWarningsCount.Scanning, HomeWarningsCount.Count(1)), seen.map(::homeWarningsCountOf))
    }

    @Test fun aServerAllClearIsReal() {
        val clear = ready(emptyList(), fromCache = false)
        assertEquals(clear, WarningsData.untilServerAnswers(clear, online = true))
        assertEquals(HomeWarningsCount.Count(0), homeWarningsCountOf(clear))
    }

    @Test fun aFailedInputKeepsTheExistingFailurePath() {
        // A source that failed and is retrying: the list is shown, with the page's offline label, as before.
        val failed = ready(listOf(row), fromCache = true, failed = 1)
        assertEquals(failed, WarningsData.untilServerAnswers(failed, online = true))
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(failed))
        // An input that can't be read at all still says "Couldn't load the rules — try again".
        val unavailable = WarningsState.RulesUnavailable("users")
        assertEquals(unavailable, WarningsData.untilServerAnswers(unavailable, online = true))
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(unavailable))
    }

    @Test fun cachedRowsWaitOnlineToo() {
        assertEquals(WarningsState.Loading, WarningsData.untilServerAnswers(ready(listOf(row), fromCache = true), online = true))
    }

    @Test fun offlineTheCachedListStaysButHomeNeverSaysAllClear() = runTest {
        val online = MutableStateFlow(false)
        val cachedEmpty = ready(emptyList(), fromCache = true)
        val seen = mutableListOf<WarningsState>()
        val job = launch { WarningsData.waitForServer(flowOf(cachedEmpty), online).toList(seen) }
        runCurrent()
        // Offline: the page shows the cached list under its offline label; Home's chip shows "–", never "All clear".
        assertEquals(cachedEmpty, seen.last())
        assertTrue(seen.last() is WarningsState.Ready)
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(cachedEmpty))
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(ready(listOf(row), fromCache = true)))
        // Back online with the server still to answer: waiting again.
        online.value = true
        runCurrent()
        job.cancel()
        assertEquals(WarningsState.Loading, seen.last())
    }
}
