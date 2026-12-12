package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.components.PageState

/** A Team person's leave calendar (A63) and the Annual leave report (A64), read only, from plain UI state. */
@RunWith(AndroidJUnit4::class)
class PersonLeaveContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(key, d, if (d == 11) "approvedFull" else if (d == 18) "pendingHalf" else "none", isToday = d == 8, isWeekend = d % 7 in setOf(5, 6))
    }

    private fun person(canOpenReport: Boolean = true, records: List<LeaveRow> = listOf(LeaveRow("h1", null, "11 Dec 2026 – 15 Dec 2026", "FULL DAY", "approved", 3.0))) =
        PageState.Ready(PersonLeavePage.Shown("ollie", "Ollie Op", "ollie@example.test", canOpenReport, "December 2026", 1, days, records))

    private val months = mutableListOf<Int>()
    private val reports = mutableListOf<String>()
    private val years = mutableListOf<String>()

    private fun show(ui: PageState<PersonLeavePage>) =
        rule.setContent { PersonLeaveContent(ui, onBack = {}, onMonth = { months += it }, onReport = { reports += it }) }

    private fun showReport(ui: PageState<LeaveReportPage>) = rule.setContent { LeaveReportContent(ui, onBack = {}, onYear = { years += it }) }

    @Test fun thePersonsCalendarAndRecords() {
        show(person())
        rule.onNodeWithTag("personLeave.title").assertIsDisplayed()
        rule.onNodeWithText("Ollie Op").assertIsDisplayed()
        rule.onNodeWithText("December 2026").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.day.2026-12-11").assertExists()
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.record.h1"))
        rule.onNodeWithText("FULL DAY · 3 days").assertIsDisplayed()
    }

    @Test fun theMonthButtonsMoveTheMonth() {
        show(person())
        rule.onNodeWithTag("personLeave.month.next").performClick()
        rule.onNodeWithTag("personLeave.month.previous").performClick()
        assertEquals(listOf(1, -1), months)
    }

    @Test fun anAccountOpensTheReport() {
        show(person())
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.report"))
        rule.onNodeWithTag("personLeave.report").performClick()
        assertEquals(listOf("ollie"), reports)
    }

    @Test fun aCatalogueOperativeHasNoReport() {
        show(person(canOpenReport = false, records = emptyList()))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.records.empty"))
        rule.onNodeWithTag("personLeave.report").assertDoesNotExist()
    }

    /** Known issue #95: the region's bank holidays are marked; when some could not be loaded the page says so. */
    @Test fun theBankHolidaysOnThePersonsCalendar() {
        val withHoliday = days.map { if (it.dayKey == "2026-12-25") it.copy(bankHoliday = "Christmas Day") else it }
        val shown = person().value
        show(PageState.Ready(shown.copy(days = withHoliday)))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.day.2026-12-25"))
        rule.onNodeWithTag("personLeave.day.2026-12-25.bankHoliday", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("personLeave.holidaysMissing").assertDoesNotExist()
    }

    @Test fun missingBankHolidaysOnThePersonsCalendarSaySo() {
        val shown = person().value
        show(PageState.Ready(shown.copy(holidaysMissing = true)))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.holidaysMissing"))
        rule.onNodeWithText("Bank holidays could not be loaded, so a day off over one may be counted as leave. Check your connection, then reopen this page.").assertIsDisplayed()
    }

    @Test fun someoneOffTheTeamIsNotShown() {
        show(PageState.Ready(PersonLeavePage.NotOnTeam))
        rule.onNodeWithTag("personLeave.notOnTeam").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.calendar").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        show(PageState.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    // MARK: Annual leave report

    private val y2026 = ReportYear("2026-01-01", "2026")
    private val y2025 = ReportYear("2025-01-01", "2025")

    private fun report(rows: List<ReportRow> = listOf(ReportRow("h1", "11 Dec 2026 – 15 Dec 2026", 3.0)), total: Double = 3.0) =
        PageState.Ready(LeaveReportPage.Shown("Ollie Op", "ollie@example.test", listOf(y2026, y2025), y2026, total, rows))

    @Test fun theReportShowsTheYearsTotalAndRows() {
        showReport(report())
        rule.onNodeWithText("Ollie Op").assertIsDisplayed()
        rule.onNodeWithTag("leaveReport.year.2026").assertIsDisplayed()
        rule.onNodeWithText("3 days approved in 2026").assertIsDisplayed()
        rule.onNodeWithTag("leaveReport.row.h1").assertIsDisplayed()
        rule.onNodeWithText("11 Dec 2026 – 15 Dec 2026").assertIsDisplayed()
    }

    @Test fun aYearPillChoosesTheYear() {
        showReport(report())
        rule.onNodeWithTag("leaveReport.year.2025").performClick()
        assertEquals(listOf("2025-01-01"), years)
    }

    @Test fun anEmptyYearSaysSo() {
        showReport(report(rows = emptyList(), total = 0.0))
        rule.onNodeWithText("0 days approved in 2026").assertIsDisplayed()
        rule.onNodeWithText("No approved annual leave for 2026.").assertIsDisplayed()
    }

    @Test fun halfAndOneDay() {
        showReport(report(rows = listOf(ReportRow("h2", "2 Jun 2025 – 2 Jun 2025", 1.0)), total = 1.5))
        rule.onNodeWithText("1.5 days approved in 2026").assertIsDisplayed()
        rule.onNodeWithText("1 day").assertIsDisplayed()
    }

    @Test fun missingBankHolidaysOnTheReportSaySo() {
        showReport(PageState.Ready(report().value.copy(holidaysMissing = true)))
        rule.onNodeWithTag("leaveReport.holidaysMissing").assertIsDisplayed()
        rule.onNodeWithText("3 days approved in 2026").assertIsDisplayed()
    }

    @Test fun theReportIsOnlyForTheTeam() {
        showReport(PageState.Ready(LeaveReportPage.NotOnTeam))
        rule.onNodeWithTag("leaveReport.notOnTeam").assertIsDisplayed()
    }
}
