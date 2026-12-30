package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ExportOptions
import us.projectplanner.android.data.ExportedVersion
import us.projectplanner.android.data.LeftPerson
import us.projectplanner.android.data.RunChoice
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/** User timesheets' Exported tab (A66): search, sort, payment run, and each pay run's versions with their PDFs. */
@RunWith(AndroidJUnit4::class)
class ExportedListContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private fun row(id: String, first: String, last: String, start: String, end: String, at: Double, versions: List<ExportedVersion> = emptyList()) = SheetRow(
        "timesheet_$id", "timesheet_$id", id, "$first $last", start, end, "exported", if (versions.isEmpty()) "" else "REV 1",
        lineManager = "Mia Manager", exportedAtMs = at, versions = versions, firstName = first, surname = last, email = "$id@example.test",
    )

    private val versions = listOf(
        ExportedVersion("timesheet_ollie_0", "Original", false, "TS-100200", 1_795_000_000_000.0, "Total not available (older export)", null),
        ExportedVersion("timesheet_ollie", "REV 1", true, "TS-100200-REV1", 1_795_100_000_000.0, "£1,250.00", "Difference not available (older export)", "REV 1"),
    )
    private val ollie = row("ollie", "Ollie", "Young", "2026-11-16", "2026-11-30", 1_795_200_000_000.0, versions)
    private val ann = row("ann", "Ann", "Zed", "2026-11-01", "2026-11-15", 1_794_000_000_000.0)
    private val runs = listOf(RunChoice("2026-12-01", "2026-12-15"), RunChoice("2026-11-16", "2026-11-30"), RunChoice("2026-11-01", "2026-11-15"))
    private val users = UserTimesheets("2026-12-08", true, emptyList(), emptyList(), listOf(ollie, ann), runs)
    private val options = ExportOptions(ActionGate.Enabled, null, null)

    private fun show(users: UserTimesheets = this.users, onDownload: (SheetRow) -> Unit = {}) = rule.setContentWithoutKeyboard {
        UserTimesheetsContent(
            PageState.Ready(users), UserTimesheetsTab.Exported, "Europe/London", onTab = {}, onBack = {}, onOpen = {},
            export = TimesheetExportActions(options = options, onDownload = onDownload),
        )
    }

    private fun to(tag: String) = rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun none(tag: String) = assertEquals(tag, 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)

    @Test fun typingANameLeavesOnlyThatPersonAndClearingBringsTheListBack() {
        show()
        to("pay.users.exported.search").performTextInput("zed")
        to("pay.users.row.timesheet_ann").assertIsDisplayed()
        none("pay.users.row.timesheet_ollie")
        to("pay.users.exported.search").performTextInput("xx")
        to("pay.users.exported.noMatch")
        rule.onNodeWithText("Try another name, sort, or payment run.", substring = true).assertIsDisplayed()
        to("pay.users.exported.search.clear").performClick()
        to("pay.users.row.timesheet_ollie").assertIsDisplayed()
    }

    /** The row reads "16–30 Nov 2026"; the month typed in full finds it too. */
    @Test fun typingTheMonthInFullFindsItsPaymentRun() {
        val october = row("zoe", "Zoe", "Adams", "2026-10-01", "2026-10-15", 1_793_000_000_000.0).copy(periodText = "1 – 15 October 2026")
        show(users.copy(exported = listOf(ollie.copy(periodText = "16 – 30 November 2026"), october)))
        to("pay.users.exported.search").performTextInput("November")
        to("pay.users.row.timesheet_ollie").assertIsDisplayed()
        none("pay.users.row.timesheet_zoe")
    }

    @Test fun aSortIsChosenAndAPaymentRunNarrowsTheList() {
        show()
        to("pay.users.exported.sort.DateNewest").assertIsSelected()
        to("pay.users.exported.sort.FirstName").performClick().assertIsSelected()
        to("pay.users.exported.run").performClick()
        rule.onNodeWithTag("pay.users.exported.runs.all").assertIsSelected()
        rule.onNodeWithTag("pay.users.exported.runs.2026-11-01|2026-11-15").performClick()
        rule.waitForIdle()
        to("pay.users.row.timesheet_ann").assertIsDisplayed()
        none("pay.users.row.timesheet_ollie")
        rule.onNodeWithTag("pay.users.exported.run.value", useUnmergedTree = true).assertTextEquals("1–15 Nov 2026")
    }

    @Test fun theVersionsOpenOnARequestAndEachDownloadsItsOwnPdf() {
        val downloaded = mutableListOf<Pair<String, String>>()
        show { downloaded += it.documentId to it.revisionLabel }
        none("pay.users.row.timesheet_ollie.versionList")
        none("pay.users.row.timesheet_ann.versions")
        to("pay.users.row.timesheet_ollie.versions").assertContentDescriptionEquals("Versions of this pay run, 2").performClick()
        rule.onNodeWithText("Versions of this pay run · 2").assertExists()
        rule.onNodeWithText("Total not available (older export)", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("£1,250.00", useUnmergedTree = true).assertExists()
        to("pay.users.version.timesheet_ollie_0.pdf").assertUsable().performClick()
        to("pay.users.version.timesheet_ollie.pdf").assertUsable().performClick()
        assertEquals(listOf("timesheet_ollie_0" to "", "timesheet_ollie" to "REV 1"), downloaded)
        to("pay.users.row.timesheet_ollie.versions").performClick()
        none("pay.users.row.timesheet_ollie.versionList")
    }

    /** Every sheet the company ever exported is on this list: only what is on the screen is drawn, and the last one is reached. */
    @Test fun aLongListDrawsOnlyWhatIsOnTheScreen() {
        val many = (1..150).map { row("p$it", "Person", "No $it", "2026-11-16", "2026-11-30", 1_795_000_000_000.0 - it) }
        show(users.copy(exported = many))
        to("pay.users.row.timesheet_p150").assertIsDisplayed()
        val drawn = many.count { rule.onAllNodesWithTag("pay.users.row.${it.key}").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("$drawn rows are drawn", drawn in 1..60)
    }

    /** A date of a version could not be read (RULEBOOK §7, 1.190.0): "—" for the money, as on the website; the PDF stays. */
    @Test fun aPayRunThatCannotBeReadShowsADashForTheMoney() {
        val downloaded = mutableListOf<String>()
        show(users.copy(exported = listOf(ollie.copy(versions = versions.map { it.copy(total = null, difference = null) }), ann))) { downloaded += it.documentId }
        to("pay.users.row.timesheet_ollie.versions").performClick()
        to("pay.users.version.timesheet_ollie.pdf").assertUsable().performClick()
        assertEquals(listOf("timesheet_ollie"), downloaded)
        assertEquals("one for each version", 2, rule.onAllNodesWithText("—", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("£1,250.00", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Difference not available (older export)", useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS: a deleted person's row carries the "Former person" chip and opens no page; its PDF stays. */
    @Test fun aRowOfSomeoneWhoHasLeftOpensNothingButKeepsItsPdf() {
        val downloaded = mutableListOf<String>()
        val jane = row("jane", "Former: Jane Smith", "", "2026-11-16", "2026-11-30", 1_795_300_000_000.0).copy(name = "Former: Jane Smith", lineManager = "—", left = LeftPerson("Former person"))
        show(users.copy(exported = listOf(jane, ann))) { downloaded += it.documentId }
        to("pay.users.row.timesheet_jane").assertHasNoClickAction()
        rule.onNodeWithTag("pay.users.row.timesheet_jane.former", useUnmergedTree = true).assertTextEquals("Former person")
        rule.onNodeWithText("Line manager: —", useUnmergedTree = true).assertExists()
        to("pay.users.row.timesheet_jane.pdf").performClick()
        assertEquals(listOf("timesheet_jane"), downloaded)
        to("pay.users.row.timesheet_ann").assertHasClickAction()
        none("pay.users.row.timesheet_ann.former")
    }

    /** Every row's PDF is off for one reason, so the reason stands over the list (launch check 7.7). */
    @Test fun aPdfThatCannotBePressedSaysWhy() {
        var gate by mutableStateOf<ActionGate>(ActionGate.Disabled("Connect to the internet to change this"))
        rule.setContent {
            UserTimesheetsContent(
                PageState.Ready(users), UserTimesheetsTab.Exported, "Europe/London", onTab = {}, onBack = {}, onOpen = {},
                export = TimesheetExportActions(options = options.copy(gate = gate)),
            )
        }
        to("pay.users.export.held").assertTextEquals("Connect to the internet to change this")
        to("pay.users.row.timesheet_ann.pdf").assertIsNotEnabled()
        gate = ActionGate.RulesUnavailable
        rule.waitForIdle()
        to("pay.users.export.held").assertTextEquals("Couldn't load the rules — try again")
        gate = ActionGate.Enabled
        rule.waitForIdle()
        none("pay.users.export.held")
        to("pay.users.row.timesheet_ann.pdf").assertIsEnabled()
    }

    @Test fun nothingExportedSaysSoUnderTheFilters() {
        show(users.copy(exported = emptyList()))
        to("pay.users.empty")
        rule.onNodeWithText("No Exported Timesheets", substring = true).assertIsDisplayed()
    }

    @Test fun theExportedTabStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() = rule.showUnderEachCondition(content = {
        UserTimesheetsContent(
            PageState.Ready(users), UserTimesheetsTab.Exported, "Europe/London", onTab = {}, onBack = {}, onOpen = {}, export = TimesheetExportActions(options = options),
        )
    }) {
        to("pay.users.exported.search").assertUsable()
        to("pay.users.exported.run").assertUsable()
        rule.assertTextsNotCut("pay.users.exported.run")
        to("pay.users.row.timesheet_ollie.versions").assertUsable().performClick()
        rule.onNodeWithTag("pay.users.row.timesheet_ollie.pdf").assertUsable()
        rule.onNodeWithTag("pay.users.version.timesheet_ollie.pdf").assertUsable()
        rule.assertTextsNotCut("pay.users.row.timesheet_ollie.versionList")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun thePaymentRunListStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() = rule.showUnderEachCondition(content = {
        Surface(color = BottomSheetDefaults.ContainerColor) { RunChoiceContent(runs, runs[1].key) {} }
    }) {
        rule.onNodeWithTag("pay.users.exported.runs.2026-11-16|2026-11-30").assertUsable().assertIsSelected()
        rule.onNodeWithTag("pay.users.exported.runs.2026-11-01|2026-11-15").assertUsable()
        rule.assertTextsNotCut("pay.users.exported.runs")
    }
}
