package us.projectplanner.android.ui.report

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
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
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.offline.assertSaysLastUpdatedOffline
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import us.projectplanner.android.rulebook.PaymentRunRow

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
        rule.onNodeWithTag("report.thisWeek.notSelected", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("report.lastWeek.notSelected", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("30 Nov – 6 Dec 2026").assertIsDisplayed()
    }

    /** Known issue #970, as iOS: without a connection the page says when its rows are from. */
    @Test fun offlineSaysWhenTheRowsAreFrom() = rule.assertSaysLastUpdatedOffline("report.lastUpdated") {
        WeeklyReportContent(WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, QuickRange.ThisWeek, thisWeek, false), onClose = {}, onPick = {}, onCustom = { _, _ -> })
    }

    @Test fun pickingARangeAsksForIt() {
        show()
        rule.onNodeWithTag("report.lastWeek").performClick()
        rule.onNodeWithTag("report.invoicing").performClick()
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.custom"))
        rule.onNodeWithTag("report.custom").performClick()
        assertEquals(listOf(QuickRange.LastWeek, QuickRange.Invoicing, QuickRange.Custom), picks)
    }

    /** The rulebook's words for two runs, and for a weekly one (`paymentRunScheduleRows`). */
    private val twoRuns = listOf(PaymentRunRow("Period 1", "1st – 15th of each month"), PaymentRunRow("Period 2", "16th – 31st of each month"))
    private val weekly = listOf(PaymentRunRow("Schedule", "In arrears: Wednesday to Wednesday (of the previous week)"))

    private fun card(runs: List<PaymentRunRow>): @Composable () -> Unit = {
        WeeklyReportContent(
            WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, QuickRange.ThisWeek, thisWeek, false, paymentRuns = runs),
            onClose = {}, onPick = { picks += it }, onCustom = { _, _ -> },
        )
    }

    private fun toCurrentPeriod() = rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.payrunCard"))

    /** iOS `invoicingPeriodCard`: a line for each payment run above the current period. */
    @Test fun theCardListsThePaymentRuns() {
        var runs by mutableStateOf(twoRuns)
        rule.setContent { card(runs)() }
        toCurrentPeriod()
        rule.onNodeWithTag("report.paymentRun.0").assertTextEquals("Period 1", "1st – 15th of each month")
        rule.onNodeWithTag("report.paymentRun.1").assertTextEquals("Period 2", "16th – 31st of each month")
        runs = weekly
        rule.onNodeWithTag("report.paymentRun.0").assertTextEquals("Schedule", "In arrears: Wednesday to Wednesday (of the previous week)")
        rule.onNodeWithTag("report.paymentRun.1").assertDoesNotExist()
        // Two dates not set yet: no line, and the current period stays.
        runs = emptyList()
        rule.onNodeWithTag("report.paymentRun.0").assertDoesNotExist()
        rule.onNodeWithTag("report.currentPeriod").assertExists()
    }

    /** iOS: a tap on a payment run does nothing; only the green part is a button. */
    @Test fun onlyTheCurrentPeriodPicksTheRange() {
        rule.setContent(card(twoRuns))
        toCurrentPeriod()
        rule.onNodeWithTag("report.paymentRun.0").assertHasNoClickAction()
        rule.onNodeWithTag("report.paymentRun.1").performTouchInput { click() }
        assertEquals(emptyList<QuickRange>(), picks)
        rule.onNodeWithTag("report.currentPeriod").performClick()
        assertEquals(listOf(QuickRange.Invoicing), picks)
    }

    @Test fun thePaymentRunsFitEveryPhone() = rule.showUnderEachCondition(content = card(twoRuns + weekly)) {
        listOf("report.paymentRun.0", "report.paymentRun.1", "report.paymentRun.2", "report.currentPeriod").forEach { tag ->
            rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.invoicingCard"))
            rule.onNodeWithTag(tag).assertUsable()
            rule.assertTextsNotCut(tag)
        }
    }

    /** iOS: Start and End show only while Custom range is picked. */
    @Test fun theTwoDaysShowOnlyForACustomRange() {
        var quick by mutableStateOf(QuickRange.ThisWeek)
        rule.setContent {
            WeeklyReportContent(WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, quick, thisWeek, false), onClose = {}, onPick = { quick = it }, onCustom = { _, _ -> })
        }
        rule.onNodeWithTag("report.start").assertDoesNotExist()
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.custom"))
        rule.onNodeWithTag("report.custom").performClick()
        rule.onNodeWithTag("report.start.day", useUnmergedTree = true).assertTextEquals("7 Dec 2026")
        rule.onNodeWithTag("report.end.day", useUnmergedTree = true).assertTextEquals("13 Dec 2026")
    }

    /** iOS `brandHeader`: PROJECT PLANNER, the company, its logo or WEEKLY REPORT, and the chosen days. */
    @Test fun theHeadingNamesTheCompanyAndShowsItsLogoWhenThereIsOne() {
        var heading by mutableStateOf(ReportHeading("Acme Ltd"))
        rule.setContent {
            WeeklyReportContent(WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, QuickRange.ThisWeek, thisWeek, false, heading = heading), onClose = {}, onPick = {}, onCustom = { _, _ -> })
        }
        rule.onNodeWithTag("report.brand.name").assertTextEquals("PROJECT PLANNER")
        rule.onNodeWithTag("report.brand.organization").assertTextEquals("Acme Ltd")
        rule.onNodeWithText("WEEKLY").assertIsDisplayed()
        rule.onNodeWithText("REPORT").assertIsDisplayed()
        rule.onNodeWithTag("report.range").assertTextEquals("7 Dec 2026  →  13 Dec 2026")
        heading = heading.copy(logo = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888))
        rule.onNodeWithTag("report.brand.logo").assertIsDisplayed()
        rule.onNodeWithTag("report.brand.words").assertDoesNotExist()
    }

    @Test fun theHeadingAndTheParagraphFitEveryPhone() = rule.showUnderEachCondition(content = {
        WeeklyReportContent(
            WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, QuickRange.Custom, invoicing, false, heading = ReportHeading("Northern Mechanical and Electrical Contractors Ltd")),
            onClose = {}, onPick = {}, onCustom = { _, _ -> },
        )
    }) {
        listOf("report.brand.name", "report.brand.organization", "report.range").forEach { tag ->
            rule.onNodeWithTag(tag).assertIsDisplayed()
            rule.assertTextsNotCut(tag)
        }
        listOf("report.start", "report.end").forEach { tag ->
            rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.quick"))
            rule.onNodeWithTag(tag).assertUsable()
            rule.assertTextsNotCut(tag)
        }
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.calculatedWhen"))
        rule.onNodeWithTag("report.calculatedWhen", useUnmergedTree = true).assertTextNotCut()
    }

    private var generated = 0
    private fun page(step: ReportGenerate): @Composable () -> Unit = {
        WeeklyReportContent(
            WeeklyReportUi.Ready(thisWeek, lastWeek, invoicing, QuickRange.ThisWeek, thisWeek, false, generate = step),
            onClose = {}, onPick = {}, onCustom = { _, _ -> }, onGenerate = { generated++ },
        )
    }

    private fun toGenerate() = rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.generate"))

    /** iOS `generateSection`: the chosen days, the button and what it makes. */
    @Test fun generateReportAsksForTheChosenRange() {
        rule.setContent(page(ReportGenerate.Idle))
        toGenerate()
        rule.onNodeWithTag("report.generate.range", useUnmergedTree = true).assertTextEquals("7 Dec 2026  →  13 Dec 2026")
        rule.onNodeWithText("Generates Excel (.xlsx) and PDF files ready to share.").assertExists()
        rule.onNodeWithText("Generate Report").performClick()
        assertEquals(1, generated)
    }

    @Test fun whileItWorksItSaysSoAndCannotBeTappedAgain() {
        rule.setContent(page(ReportGenerate.Working))
        toGenerate()
        rule.onNodeWithText("Generating Report…").assertExists()
        rule.onNodeWithTag("report.generate").assertIsNotEnabled()
    }

    @Test fun noReportSaysWhyAndOffersTryAgain() {
        rule.setContent(page(ReportGenerate.Stopped(refused)))
        toGenerate()
        rule.onNodeWithText(refused).assertExists()
        rule.onNodeWithText("Try again").performClick()
        assertEquals(1, generated)
    }

    @Test fun noRulesWhileGeneratingSaysSo() {
        rule.setContent(page(ReportGenerate.RulesUnavailable))
        toGenerate()
        rule.onNodeWithText("Couldn't load the rules — try again").assertExists()
        rule.onNodeWithText("Try again").assertExists()
    }

    private val refused = "Could not load pay-rate history, approved clashes and timesheets for Jo Lee, Al Lee, so this report cannot be built yet. Try again."

    @Test fun generatingStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = page(ReportGenerate.Stopped(refused))) {
            toGenerate()
            rule.onNodeWithTag("report.generate").assertUsable().performClick()
            rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.generate.problem"))
            rule.onNodeWithTag("report.generate.problem", useUnmergedTree = true).assertTextNotCut()
        }
        assertEquals(PhoneCondition.entries.size, generated)
    }

    private val unread = "The details of Jo Lee and Christopher Featherstonehaugh could not be read, so their pay is not in this report. Their hours are listed as \"Unknown\"."

    /** RULEBOOK §7: a report made without somebody the server refuses says so where Generate's messages are, with no Try again. */
    @Test fun whoIsNotInTheReportIsSaidOnThePage() {
        var step by mutableStateOf<ReportGenerate>(ReportGenerate.Made(ReportFiles(made("excel"), made("pdf")), unread))
        rule.setContent { page(step)() }
        toGenerate()
        rule.onNodeWithTag("report.generate.notice", useUnmergedTree = true).assertTextEquals(unread)
        rule.onNodeWithText("Try again").assertDoesNotExist()
        // The files closed: it stays, and Generate Report makes another.
        step = ReportGenerate.Closed(unread)
        rule.onNodeWithTag("report.generate.notice", useUnmergedTree = true).assertTextEquals(unread)
        rule.onNodeWithText("Generate Report").performClick()
        assertEquals(1, generated)
        // Nobody missing: no line.
        step = ReportGenerate.Made(ReportFiles(made("excel"), made("pdf")))
        rule.onNodeWithTag("report.generate.notice", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun whoIsNotInTheReportFitsEveryPhone() = rule.showUnderEachCondition(content = page(ReportGenerate.Closed(unread))) {
        toGenerate()
        rule.onNodeWithTag("report.generate").assertUsable()
        rule.onNodeWithTag("report.page").performScrollToNode(hasTestTag("report.generate.notice"))
        rule.onNodeWithTag("report.generate.notice", useUnmergedTree = true).assertTextNotCut()
    }

    private fun made(name: String) = ReportFile.Made(File(name), "type/$name", failed = "The $name file is gone.")
    private val shared = mutableListOf<ReportFile.Made>()
    private val opened = mutableListOf<ReportFile.Made>()

    /** iOS `reportGeneratedSuccessSheet`: the tick, and Share for each file. */
    @Test fun aFinishedReportOffersBothFiles() {
        rule.setContent { ReportMadeContent(ReportFiles(made("excel"), made("pdf")), onShare = { shared += it; true }, onOpen = { opened += it; ReportOpened.Yes }) }
        rule.onNodeWithText("Report Generated Successfully").assertIsDisplayed()
        rule.onNodeWithText("Your weekly report is ready to share.").assertIsDisplayed()
        rule.onNodeWithTag("report.excel.share").performClick()
        rule.onNodeWithTag("report.pdf.share").performClick()
        assertEquals(listOf("excel", "pdf"), shared.map { it.file.name })
    }

    /** One file failed: it says why and has no Share; the other is still offered. */
    @Test fun aFileThatFailedSaysWhy() {
        rule.setContent { ReportMadeContent(ReportFiles(made("excel"), ReportFile.Failed("The PDF could not be made.")), onShare = { true }, onOpen = { ReportOpened.Yes }) }
        rule.onNodeWithText("The PDF could not be made.").assertIsDisplayed()
        rule.onNodeWithTag("report.pdf.share").assertDoesNotExist()
        rule.onNodeWithTag("report.excel.share").assertIsDisplayed()
    }

    @Test fun neitherFileMadeIsNotCalledASuccess() {
        rule.setContent { ReportMadeContent(ReportFiles(ReportFile.Failed("No Excel."), ReportFile.Failed("No PDF.")), onShare = { true }, onOpen = { ReportOpened.Yes }) }
        rule.onNodeWithText("Report Generated Successfully").assertDoesNotExist()
        rule.onNodeWithText("No Excel.").assertIsDisplayed()
        rule.onNodeWithText("No PDF.").assertIsDisplayed()
    }

    /** The phone cleared the copy (after an hour): Share says so instead of doing nothing. */
    @Test fun aFileThatIsGoneSaysSoAtShare() {
        rule.setContent { ReportMadeContent(ReportFiles(made("excel"), made("pdf")), onShare = { false }, onOpen = { ReportOpened.Gone }) }
        rule.onNodeWithTag("report.excel.share").performClick()
        rule.onNodeWithText("The excel file is gone.").assertIsDisplayed()
        rule.onNodeWithTag("report.excel.share").assertDoesNotExist()
    }

    /** Known issue #1172: each file opens in the phone's own app too, without being sent anywhere first. */
    @Test fun eachFileOpensBesideItsShare() {
        rule.setContent { ReportMadeContent(ReportFiles(made("excel"), made("pdf")), onShare = { shared += it; true }, onOpen = { opened += it; ReportOpened.Yes }) }
        rule.onNodeWithTag("report.excel.open").assertContentDescriptionEquals("Open the Excel file").performClick()
        rule.onNodeWithTag("report.pdf.open").assertContentDescriptionEquals("Open the PDF").performClick()
        assertEquals(listOf("excel", "pdf"), opened.map { it.file.name })
        assertEquals(emptyList<ReportFile.Made>(), shared)
        rule.onNodeWithTag("report.pdf.problem").assertDoesNotExist()
    }

    /** No app for it: said under that file only, and Share is still there. A copy that is gone says so, as at Share. */
    @Test fun aFileThatDoesNotOpenSaysWhy() {
        rule.setContent {
            ReportMadeContent(ReportFiles(made("excel"), made("pdf")), onShare = { true }, onOpen = { if (it.file.name == "excel") ReportOpened.NoApp else ReportOpened.Gone })
        }
        rule.onNodeWithTag("report.excel.open").performClick()
        rule.onNodeWithTag("report.excel.problem").assertTextEquals("No app on this phone can open this file. Share it to save it or send it on.")
        rule.onNodeWithTag("report.pdf.problem").assertDoesNotExist()
        rule.onNodeWithTag("report.excel.share").assertIsDisplayed()
        rule.onNodeWithTag("report.pdf.open").performClick()
        rule.onNodeWithTag("report.pdf.problem").assertTextEquals("The pdf file is gone.")
        rule.onNodeWithTag("report.pdf.open").assertDoesNotExist()
    }

    @Test fun theFinishedReportStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            ReportMadeContent(ReportFiles(made("excel"), ReportFile.Failed("The PDF could not be made. Check your connection and try again.")), onShare = { shared += it; true }, onOpen = { opened += it; ReportOpened.Yes })
        }) {
            rule.onNodeWithTag("report.excel.share").assertUsable().performClick()
            rule.onNodeWithTag("report.excel.open").assertUsable().performClick()
            rule.onNodeWithTag("report.pdf.problem").assertUsable()
            rule.assertTextsNotCut("report.made")
        }
        assertEquals(PhoneCondition.entries.size to PhoneCondition.entries.size, shared.size to opened.size)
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
        rule.onNodeWithTag("report.rulesUnavailable").assertIsDisplayed().assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("report.invoicingCard").assertDoesNotExist()
    }

    @Test fun whileItOpensItSaysSoAsTheIphone() {
        // iOS `WeeklyReportOpenShell` (`WeeklyReportLaunch.swift`): "Opening weekly report…" while it settles.
        rule.setContent { WeeklyReportContent(WeeklyReportUi.Loading, onClose = {}, onPick = {}, onCustom = { _, _ -> }) }
        rule.onNodeWithTag("report.loading").assertIsDisplayed()
        rule.onNodeWithText("Opening weekly report…").assertIsDisplayed()
    }
}
