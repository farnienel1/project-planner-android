package us.projectplanner.android.ui.warnings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.WarningsScanDays
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.rulebook.WarningSeverityCounts

/** Warnings' Refresh button ([WarningsRefreshModel]; iOS `refreshWarningsTodayOnly`): what it waits for and what it says. */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsRefreshModelTest {
    private val states = MutableSharedFlow<WarningsState>(replay = 1)
    private val week = WarningsScanDays("endOfWorkingWeek", "2026-12-07", "2026-12-11")
    private val list = WarningsState.Ready(
        active = listOf(NoticeRow("u1", NoticeRow.UNBOOKED, "2026-12-08", "", "Ada is missing 8h."), NoticeRow("u2", NoticeRow.UNBOOKED, "2026-12-08", "", "Bob is missing 8h.")),
        approved = emptyList(), fallbackNotice = null, fromCache = false, failedSources = 0,
    )
    private var online = true
    private var days: WarningsScanDays? = week
    private var open = true
    private var scans = 0
    private val said = mutableListOf<Pair<WarningsMessageKind, WarningsUpdated?>>()

    /** `WARNINGS_WEAK_SIGNAL_SECONDS`. */
    private var waitSeconds: Int? = 10
    private val model = WarningsRefreshModel(
        online = { online },
        rescan = { if (open) { scans++; WarningsRefreshModel.Scan(states) { days } } else null },
        waitSeconds = { waitSeconds },
        say = { kind, updated -> said += kind to updated },
    )

    private fun TestScope.tap() = launch { model.refresh() }.also { runCurrent() }

    @Test fun itSpinsUntilTheServersListIsInThenSaysWhatItFound() = runTest {
        tap()
        assertTrue(model.refreshing.value)
        states.emit(WarningsState.Loading)
        // A check still loading its records, this phone's copy, and a read that failed are not the server's whole answer.
        states.emit(list.copy(waiting = listOf("unbooked labour")))
        states.emit(list.copy(fromCache = true, cacheOnly = true))
        // A read that failed is attached again: its saved rows come first, marked only `fromCache`.
        states.emit(list.copy(fromCache = true))
        states.emit(list.copy(failedSources = 1))
        runCurrent()
        assertTrue(model.refreshing.value)
        assertTrue(said.isEmpty())
        states.emit(list)
        runCurrent()
        assertFalse(model.refreshing.value)
        assertEquals(listOf(WarningsMessageKind.UPDATED to WarningsUpdated(2, week)), said)
    }

    /** The number is the hero's: a row repeating a key counts once (`warningSeverityCounts`). */
    @Test fun theNumberIsTheHeros() = runTest {
        tap()
        states.emit(list.copy(counts = WarningSeverityCounts(1, 0, 0, 1)))
        runCurrent()
        assertEquals(1, said.single().second?.active)
    }

    @Test fun aSecondTapWhileItRunsDoesNothing() = runTest {
        tap()
        tap()
        assertEquals(1, scans)
        states.emit(list)
        runCurrent()
        tap()
        assertEquals(2, scans)
    }

    @Test fun noServerAnswerInTimeSaysStillLoading() = runTest {
        tap()
        states.emit(WarningsState.Loading)
        advanceTimeBy(10_001)
        runCurrent()
        assertFalse(model.refreshing.value)
        assertEquals(listOf(WarningsMessageKind.STILL_LOADING to null), said)
    }

    @Test fun offlineItNeverSaysUpdatedAndScansNothing() = runTest {
        online = false
        tap()
        assertEquals(0, scans)
        assertFalse(model.refreshing.value)
        assertEquals(listOf(WarningsMessageKind.ONLINE_ONLY to null), said)
    }

    /** The page says it itself when the rules had no answer; days with no answer are never guessed. */
    @Test fun noRulesIsNeverUpdated() = runTest {
        tap()
        states.emit(WarningsState.RulesUnavailable("warningScopeFor"))
        runCurrent()
        assertFalse(model.refreshing.value)
        assertTrue(said.isEmpty())
        days = null
        states.emit(list)
        tap()
        assertEquals(listOf(WarningsMessageKind.RULES_UNAVAILABLE to null), said)
    }

    /** 1.196.0: how long it waits is the rulebook's; without it nothing is scanned, and the page says why. */
    @Test fun noAnswerForTheWaitScansNothing() = runTest {
        waitSeconds = null
        tap()
        assertEquals(0, scans)
        assertFalse(model.refreshing.value)
        assertEquals(listOf(WarningsMessageKind.RULES_UNAVAILABLE to null), said)
    }

    @Test fun aPageThatIsNotOpenYetDoesNothing() = runTest {
        open = false
        tap()
        assertFalse(model.refreshing.value)
        assertTrue(said.isEmpty())
    }

    /** The list stays while a refresh runs; the first load still says "Loading warnings…". */
    @Test fun theListStaysOnScreenWhileItRuns() = runTest {
        val page = MutableSharedFlow<WarningsState>()
        val shown = mutableListOf<WarningsState>()
        backgroundScope.launch { model.keepingTheList(page).toList(shown) }
        runCurrent()
        page.emit(WarningsState.Loading)
        page.emit(list)
        runCurrent()
        tap()
        page.emit(WarningsState.Loading)
        runCurrent()
        assertEquals(listOf(WarningsState.Loading, list), shown)
    }
}
