package us.projectplanner.android.ui.report

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.ReportRange
import us.projectplanner.android.data.WeeklyReport
import us.projectplanner.android.data.WeeklyReportResult

/** Generate Report's steps ([ReportGeneration]): one report at a time, only ever for the range chosen. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportGenerationTest {
    private val week = ReportRange("2026-11-16", "2026-11-22", "16–22 Nov 2026")
    private val next = ReportRange("2026-11-23", "2026-11-29", "23–29 Nov 2026")
    private val report = WeeklyReport("2026-11-16", "2026-11-22", "Raccord", "", "", "", emptyList(), emptyList(), "", emptyMap(), "a.pdf", "a.xlsx")
    private val files = ReportFiles(ReportFile.Failed("excel failed"), ReportFile.Failed("pdf failed"))

    private val asked = mutableListOf<Pair<String, String>>()
    private val answers = mutableListOf<CompletableDeferred<WeeklyReportResult>>()
    private val made = mutableListOf<WeeklyReport>()
    private var locked = 0

    private fun TestScope.generation() = ReportGeneration(
        backgroundScope,
        generate = { start, end ->
            asked += start to end
            CompletableDeferred<WeeklyReportResult>().also { answers += it }.await()
        },
        files = { made += it; files },
    )

    private fun run(test: TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private fun ReportGeneration.start(range: ReportRange) = start(range) { locked += 1 }

    @Test fun aReportIsMadeThenOffered() = run {
        val run = generation()
        assertEquals(ReportGenerate.Idle, run.state.value.step)
        run.start(week)
        assertEquals(ReportGenerate.Working, run.state.value.step)
        assertTrue(run.state.value.isFor(week))
        answers.single().complete(WeeklyReportResult.Ready(report))
        assertEquals(ReportGenerate.Made(files), run.state.value.step)
        assertEquals(listOf(report), made)
        run.clear()
        assertEquals(ReportGenerate.Idle, run.state.value.step)
    }

    /** RULEBOOK §7: the line about somebody the server refuses stays on the page after the files are closed. */
    @Test fun whoIsNotInTheReportStaysOnThePage() = run {
        val run = generation()
        run.start(week)
        answers[0].complete(WeeklyReportResult.Ready(report.copy(unreadNotice = "Jo Lee's details could not be read.")))
        assertEquals(ReportGenerate.Made(files, "Jo Lee's details could not be read."), run.state.value.step)
        run.close()
        assertEquals(ReportGenerate.Closed("Jo Lee's details could not be read."), run.state.value.step)
        assertTrue(run.state.value.isFor(week))
        // The next report has its own answer, and another range nothing.
        run.start(week)
        assertEquals(ReportGenerate.Working, run.state.value.step)
        answers[1].complete(WeeklyReportResult.Ready(report))
        run.close()
        assertEquals(ReportGenerate.Idle, run.state.value.step)
        run.start(week)
        answers[2].complete(WeeklyReportResult.Ready(report.copy(unreadNotice = "Jo Lee's details could not be read.")))
        run.close()
        run.clear()
        assertEquals(ReportGenerate.Idle, run.state.value.step)
    }

    @Test fun aSecondTapWhileItWorksDoesNothing() = run {
        val run = generation()
        run.start(week)
        run.start(week)
        assertEquals(listOf("2026-11-16" to "2026-11-22"), asked)
    }

    @Test fun whyThereIsNoReportIsShownAndTryAgainAsksAgain() = run {
        val run = generation()
        run.start(week)
        answers[0].complete(WeeklyReportResult.Stopped("Could not load timesheets for Jo Lee, so this report cannot be built yet. Try again."))
        assertEquals(ReportGenerate.Stopped("Could not load timesheets for Jo Lee, so this report cannot be built yet. Try again."), run.state.value.step)
        assertTrue(made.isEmpty())
        run.start(week)
        answers[1].complete(WeeklyReportResult.RulesUnavailable)
        assertEquals(ReportGenerate.RulesUnavailable, run.state.value.step)
        assertEquals(2, asked.size)
    }

    /** Another range chosen while one is being made: the first is dropped, even when it answers later. */
    @Test fun anotherRangeDropsTheFirst() = run {
        val run = generation()
        run.start(week)
        run.clear()
        assertEquals(ReportGenerate.Idle, run.state.value.step)
        run.start(next)
        answers[0].complete(WeeklyReportResult.Ready(report))
        assertEquals(ReportGenerate.Working, run.state.value.step)
        assertTrue(run.state.value.isFor(next))
        assertFalse(run.state.value.isFor(week))
        assertTrue(made.isEmpty())
    }

    @Test fun someoneNoLongerAllowedClosesThePage() = run {
        val run = generation()
        run.start(week)
        answers.single().complete(WeeklyReportResult.Locked)
        assertEquals(1, locked)
        assertEquals(ReportGenerate.Idle, run.state.value.step)
    }
}
