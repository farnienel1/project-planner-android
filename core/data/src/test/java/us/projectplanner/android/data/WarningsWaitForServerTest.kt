package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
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

    /** `WARNINGS_WEAK_SIGNAL_SECONDS`. */
    private val tenSeconds = flowOf<Int?>(10)

    private fun ready(active: List<WarningRow>, fromCache: Boolean, failed: Int = 0) =
        WarningsState.Ready(active, emptyList(), null, fromCache = fromCache, failedSources = failed)

    @Test fun anEmptyCachedListIsNeverPublishedBeforeTheServerAnswers() = runTest {
        val scan = MutableStateFlow<WarningsState>(WarningsState.Loading)
        val seen = mutableListOf<WarningsState>()
        val job = launch { WarningsData.waitForServer(scan, flowOf(true), tenSeconds).toList(seen) }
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
        // Every family is listed since 1.148.0 (WarningsPrioritiesTest): a real 0.
        assertEquals(HomeWarningsCount.Count(0), homeWarningsCountOf(clear))
    }

    @Test fun aFailedInputKeepsTheExistingFailurePath() {
        // A source that failed and is retrying: the list is shown, with the page's offline label, as before.
        val failed = ready(listOf(row), fromCache = true, failed = 1)
        assertEquals(failed, WarningsData.untilServerAnswers(failed, online = true))
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(failed))
        // Nothing active in the lists that were read: Home said "All clear" for the one that was not. "–" now, as the
        // page, which shows no "No active warnings" then either.
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(ready(emptyList(), fromCache = false, failed = 1)))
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
        val job = launch { WarningsData.waitForServer(flowOf(cachedEmpty), online, tenSeconds).toList(seen) }
        runCurrent()
        // Offline: the page shows the cached list under its offline label; Home's chip shows "–", never "All clear".
        val shown = seen.last() as WarningsState.Ready
        assertTrue(shown.cacheOnly)
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(shown))
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(shown.copy(active = listOf(row))))
        // Back online with the server still to answer, inside the wait: waiting again.
        online.value = true
        runCurrent()
        job.cancel()
        assertEquals(WarningsState.Loading, seen.last())
    }

    @Test fun anUnconfirmedWriteAfterTheServerAnsweredNeverBlanksThePage() = runTest {
        val scan = MutableStateFlow<WarningsState>(ready(listOf(row), fromCache = false))
        val seen = mutableListOf<WarningsState>()
        val job = launch { WarningsData.waitForServer(scan, flowOf(true), tenSeconds).toList(seen) }
        runCurrent()
        // An approve, a booking write or a new job's material listener: some input is "cached" again.
        val afterWrite = ready(emptyList(), fromCache = true)
        scan.value = afterWrite
        runCurrent()
        scan.value = ready(listOf(row, row.copy(key = "q2")), fromCache = true)
        runCurrent()
        job.cancel()
        assertFalse("never Loading again", seen.drop(1).any { it == WarningsState.Loading })
        assertEquals(afterWrite, seen[1])
        assertFalse("not labelled offline", (seen.last() as WarningsState.Ready).cacheOnly)
    }

    @Test fun aServerThatNeverAnswersShowsTheCacheAfterTheWait() = runTest {
        val cached = ready(listOf(row), fromCache = true)
        val seen = mutableListOf<WarningsState>()
        // Online by the phone's reckoning, but Firestore can't connect.
        val job = launch { WarningsData.waitForServer(flowOf(cached), flowOf(true), tenSeconds).toList(seen) }
        runCurrent()
        assertEquals(WarningsState.Loading, seen.last())
        advanceTimeBy(10_000L - 1)
        runCurrent()
        assertEquals(WarningsState.Loading, seen.last())
        advanceTimeBy(2)
        runCurrent()
        job.cancel()
        assertEquals(cached.copy(cacheOnly = true), seen.last())
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(seen.last()))
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf((seen.last() as WarningsState.Ready).copy(active = emptyList())))
    }

    /** 1.196.0: how long it waits is the rulebook's. No answer, and only the cache to go by: "Couldn't load the rules", until it comes. */
    @Test fun howLongItWaitsIsNeverGuessed() = runTest {
        val seconds = MutableStateFlow<Int?>(null)
        val scan = MutableStateFlow<WarningsState>(ready(listOf(row), fromCache = true))
        val seen = mutableListOf<WarningsState>()
        val job = launch { WarningsData.waitForServer(scan, flowOf(true), seconds).toList(seen) }
        advanceTimeBy(60_000)
        assertEquals(WarningsState.RulesUnavailable("WARNINGS_WEAK_SIGNAL_SECONDS"), seen.last())
        seconds.value = 3
        runCurrent()
        assertEquals(WarningsState.Loading, seen.last())
        advanceTimeBy(3_001)
        assertEquals(ready(listOf(row), fromCache = true).copy(cacheOnly = true), seen.last())
        // The server's own list needs no wait, so it is shown without that answer.
        seconds.value = null
        scan.value = ready(listOf(row), fromCache = false)
        runCurrent()
        job.cancel()
        assertEquals(ready(listOf(row), fromCache = false), seen.last())
    }
}
