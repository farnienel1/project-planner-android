package us.projectplanner.android.ui.report

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ReportRange

@RunWith(AndroidJUnit4::class)
class WeeklyReportContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val thisWeek = ReportRange("2026-12-07", "2026-12-13", "7–13 Dec 2026")
    private val lastWeek = ReportRange("2026-11-30", "2026-12-06", "30 Nov – 6 Dec 2026")
    private val invoicing = ReportRange("2026-12-01", "2026-12-31", "1–31 Dec 2026")

    private val picks = mutableListOf<QuickRange>()
    private fun show(quick: QuickRange = QuickRange.ThisWeek, selected: ReportRange = thisWeek) = rule.setContent {
        WeeklyReportContent(WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, quick, selected, false), onClose = {}, onPick = { picks += it }, onCustom = { _, _ -> })
    }

    @Test fun theQuickRangesShowTheRulebooksText() {
        show()
        rule.onNodeWithText("Weekly Report").assertIsDisplayed()
        rule.onNodeWithTag("report.range").assertIsDisplayed()
        rule.onNodeWithTag("report.thisWeek.selected", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("30 Nov – 6 Dec 2026").assertIsDisplayed()
    }

    @Test fun pickingARangeAsksForIt() {
        show()
        rule.onNodeWithTag("report.lastWeek").performClick()
        rule.onNodeWithTag("report.invoicing").performClick()
        assertEquals(listOf(QuickRange.LastWeek, QuickRange.Invoicing), picks)
    }

    @Test fun generatingSaysItComesLater() {
        show()
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.generate"))
        rule.onNodeWithTag("report.generate").performClick()
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.generateLater"))
        rule.onNodeWithTag("report.generateLater").assertIsDisplayed()
    }

    /** iOS `payrunSnapshotButton`: the PAYRUN card's row carries the rulebook's label and opens the Snapshot. */
    @Test fun thePayrunRowOpensTheSnapshot() {
        var opened = 0
        rule.setContent {
            WeeklyReportContent(
                WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, QuickRange.ThisWeek, thisWeek, false, payrunLabel = "Payrun Snapshot"),
                onClose = {}, onPick = {}, onCustom = { _, _ -> }, onPayrun = { opened++ },
            )
        }
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.payrunSnapshot"))
        rule.onNodeWithText("Payrun Snapshot").assertIsDisplayed()
        rule.onNodeWithText("Where everyone's timesheet, overtime, expenses and price work stand").assertIsDisplayed()
        rule.onNodeWithTag("report.payrunSnapshot").performClick()
        assertEquals(1, opened)
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { WeeklyReportContent(WeeklyReportUi.RulesUnavailable, onClose = {}, onPick = {}, onCustom = { _, _ -> }) }
        rule.onNodeWithTag("report.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun whileItOpensItSaysSoAsTheIphone() {
        // iOS `WeeklyReportOpenShell` (`WeeklyReportLaunch.swift`): "Opening weekly report…" while it settles.
        rule.setContent { WeeklyReportContent(WeeklyReportUi.Loading, onClose = {}, onPick = {}, onCustom = { _, _ -> }) }
        rule.onNodeWithTag("report.loading").assertIsDisplayed()
        rule.onNodeWithText("Opening weekly report…").assertIsDisplayed()
    }
}
