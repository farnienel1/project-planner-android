package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ExportOptions
import us.projectplanner.android.data.ExportSheet
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * User timesheets' export parts (A66): what the exporter sees and taps on Signed off and Exported, the words after a run,
 * "Rebuild this PDF?", and the phone conditions check.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetExportContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun row(id: String, name: String, bucket: String, revision: String = "") =
        SheetRow("$id|2026-11-30|2026-12-06", "timesheet_${id}_1", id, name, "2026-11-30", "2026-12-06", bucket, revision)

    private val luke = row("luke", "Luke Baldino", "signed")
    private val ann = row("ann", "Ann Wood", "signed")
    private val done = row("ollie", "Ollie Op", "exported", "REV 1")
    private val lists = UserTimesheets("2026-12-08", true, emptyList(), listOf(luke, ann), listOf(done))
    private val own = "Your own timesheet is not in this export — nobody exports their own sheet. Your line manager or another admin exports it."
    private val open = ExportOptions(ActionGate.Enabled, "Include UTR and VAT number", own)

    private val interrupted = "Your last export (Luke Baldino, Ann Wood) was interrupted before sending finished, so some PDFs or the email may not have been sent. Open Exported to download any timesheet again (PDF)."

    private fun show(export: () -> TimesheetExportActions?, tab: UserTimesheetsTab = UserTimesheetsTab.Signed, users: UserTimesheets = lists) = rule.setContent {
        UserTimesheetsContent(PageState.Ready(users), tab, "Europe/London", onTab = {}, onBack = {}, onOpen = {}, export = export())
    }

    private fun to(tag: String) = rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun none(tag: String) = assertEquals(tag, 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)

    @Test fun theButtonExportsEverySignedOffSheetWithTheSwitchAsItStands() {
        val pressed = mutableListOf<List<SheetRow>>()
        var tax by mutableStateOf(false)
        show({ TimesheetExportActions(options = open, includeTaxIds = tax, onIncludeTaxIds = { tax = it }, onExport = { pressed += it }) })
        to("pay.users.export.taxIds").assertIsOff().performClick()
        rule.onNodeWithTag("pay.users.export.taxIds").assertIsOn()
        to("pay.users.export.button").assertIsEnabled().assertTextContains("Email and export 2 timesheets").performClick()
        assertEquals(listOf(listOf(luke, ann)), pressed)
        to("pay.users.export.ownSheet").assertTextEquals(own)
        none("pay.users.export.held")
    }

    @Test fun whoeverMayNotSeeTaxIdsHasNoSwitch() {
        show({ TimesheetExportActions(options = open.copy(taxIdsLabel = null, ownSheetNotice = null)) })
        to("pay.users.export.button").assertIsDisplayed()
        none("pay.users.export.taxIds")
        none("pay.users.export.ownSheet")
    }

    /** iOS draws "Email and export" with the list. Until it is known whether it may be pressed it is grey, and nothing else is there. */
    @Test fun theButtonIsThereAtOnceAndGreyUntilItIsKnownWhetherItMayBePressed() {
        var pressed = 0
        var export by mutableStateOf<TimesheetExportActions?>(TimesheetExportActions(onExport = { pressed++ }))
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(PageState.Ready(lists), UserTimesheetsTab.Signed, "Europe/London", {}, {}, {}, export = export)
        }) {
            to("pay.users.export.button").assertUsable().assertIsNotEnabled().assertTextContains("Email and export 2 timesheets").performClick()
            rule.assertTextsNotCut("pay.users.export.button")
            for (unknown in listOf("taxIds", "held", "ownSheet")) none("pay.users.export.$unknown")
        }
        assertEquals(0, pressed)
        export = TimesheetExportActions(options = open, onExport = { pressed++ })
        rule.waitForIdle()
        to("pay.users.export.button").assertIsEnabled().performClick()
        assertEquals(1, pressed)
        export = null
        rule.waitForIdle()
        none("pay.users.export.button")
    }

    @Test fun noSignedOffSheetHasNoButton() {
        show({ TimesheetExportActions(options = open) }, users = lists.copy(signed = emptyList()))
        to("pay.users.export.ownSheet").assertIsDisplayed()
        none("pay.users.export.button")
        none("pay.users.export.taxIds")
    }

    @Test fun offlineOrWithoutTheRulesTheButtonSaysWhyItIsOff() {
        var gate by mutableStateOf<ActionGate>(ActionGate.Disabled("Connect to the internet to change this"))
        var pressed = 0
        show({ TimesheetExportActions(options = open.copy(gate = gate), onExport = { pressed++ }) })
        to("pay.users.export.button").assertIsNotEnabled().performClick()
        to("pay.users.export.held").assertTextEquals("Connect to the internet to change this")
        gate = ActionGate.RulesUnavailable
        to("pay.users.export.button").assertIsNotEnabled()
        to("pay.users.export.held").assertTextEquals("Couldn't load the rules — try again")
        assertEquals(0, pressed)
    }

    @Test fun whileItSendsNothingElseCanBePressed() {
        show({ TimesheetExportActions(ui = TimesheetExportUi(exporting = true), options = open) })
        to("pay.users.export.taxIds").assertIsNotEnabled()
        to("pay.users.export.button").assertIsNotEnabled().assertTextContains("Sending timesheets…")
        // The button says it: not a second time above the list.
        none("pay.users.export.sending")
    }

    /** An exported sheet leaves Signed off at once and takes the button with it, before its email is out: the words stay, on every list, and when they come back. */
    @Test fun whileItSendsEveryListSaysSo() {
        var tab by mutableStateOf(UserTimesheetsTab.Signed)
        var ui by mutableStateOf(TimesheetExportUi(exporting = true))
        rule.setContent {
            UserTimesheetsContent(
                PageState.Ready(lists.copy(signed = emptyList())), tab, "Europe/London", onTab = {}, onBack = {}, onOpen = {}, export = TimesheetExportActions(ui = ui, options = open),
            )
        }
        for (list in listOf(UserTimesheetsTab.Signed, UserTimesheetsTab.Exported, UserTimesheetsTab.Awaiting)) {
            tab = list
            rule.waitForIdle()
            to("pay.users.export.sending").assertIsDisplayed().assertTextEquals("Sending timesheets…")
            none("pay.users.export.button")
        }
        ui = TimesheetExportUi(message = "2 exported.")
        rule.waitForIdle()
        to("pay.users.export.message").assertTextEquals("2 exported.")
        none("pay.users.export.sending")
        // A PDF being fetched is not an export.
        ui = TimesheetExportUi(downloading = done.documentId)
        rule.waitForIdle()
        none("pay.users.export.sending")
    }

    @Test fun theOutcomeAndEveryoneLeftOutAreSaidAboveTheList() {
        val said = "1 exported. Couldn't send: the email (the email service did not confirm the send — check your inbox before sending again)."
        show({ TimesheetExportActions(ui = TimesheetExportUi(message = said, failed = true, left = listOf("Not exported — no longer signed off. (Ann Wood)")), options = open) })
        rule.onNodeWithTag("pay.users.export.message").assertTextEquals(said)
        rule.onNodeWithTag("pay.users.export.left.0").assertTextEquals("Not exported — no longer signed off. (Ann Wood)")
    }

    /** An export the app was closed in is told until it is dismissed; an ordinary outcome has nothing to dismiss. */
    @Test fun anInterruptedExportIsSaidUntilItIsDismissed() {
        var dismissed = 0
        var ui by mutableStateOf(TimesheetExportUi(message = interrupted, failed = true, unfinished = true))
        show({ TimesheetExportActions(ui = ui, options = open, onDismissUnfinished = { dismissed++ }) })
        rule.onNodeWithTag("pay.users.export.message").assertTextEquals(interrupted)
        to("pay.users.export.dismiss").assertTextEquals("Dismiss").performClick()
        assertEquals(1, dismissed)
        ui = TimesheetExportUi(message = "2 exported.")
        rule.waitForIdle()
        none("pay.users.export.dismiss")
    }

    @Test fun anExportedRowOffersItsPdf() {
        val pressed = mutableListOf<SheetRow>()
        var export by mutableStateOf(TimesheetExportActions(options = open, onDownload = { pressed += it }))
        show({ export }, UserTimesheetsTab.Exported)
        val tag = "pay.users.row.${done.key}.pdf"
        rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.list"))
        rule.onNodeWithTag(tag).assertContentDescriptionEquals("Download PDF of Ollie Op, ${PayFormat.compactRun("2026-11-30", "2026-12-06")}, REV 1").performClick()
        assertEquals(listOf(done), pressed)
        // No export parts on this tab, and one PDF at a time.
        none("pay.users.export.button")
        export = export.copy(ui = TimesheetExportUi(downloading = done.documentId))
        rule.onNodeWithTag(tag).assertIsNotEnabled()
    }

    @Test fun anOldExportAsksBeforeItIsRebuilt() {
        val sheet = ExportSheet("timesheet_ollie_1", "ollie", "Ollie Op", "2026-11-30", "2026-12-06")
        val rebuilt = mutableListOf<ExportSheet>()
        var cancelled = 0
        show({ TimesheetExportActions(ui = TimesheetExportUi(rebuild = sheet to "It may differ from the one sent at the time."), options = open, onRebuild = { rebuilt += it }, onDismissRebuild = { cancelled++ }) }, UserTimesheetsTab.Exported)
        rule.onNodeWithText("Rebuild this PDF?").assertIsDisplayed()
        rule.onNodeWithTag("pay.users.export.rebuild.message").assertTextEquals("It may differ from the one sent at the time.")
        rule.onNodeWithTag("pay.users.export.rebuild.cancel").performClick()
        rule.onNodeWithTag("pay.users.export.rebuild").performClick()
        assertEquals(1, cancelled)
        assertEquals(listOf(sheet), rebuilt)
    }

    // MARK: - Phone conditions

    @Test fun phoneConditionsSignedOff() {
        val ui = TimesheetExportUi(message = "2 exported. Sent: 2 emailed to boss@example.test for filing.", left = listOf("Not exported — no longer signed off. (Christopher Whitehead)"))
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(PageState.Ready(lists), UserTimesheetsTab.Signed, "Europe/London", {}, {}, {}, export = TimesheetExportActions(ui = ui, options = open.copy(gate = ActionGate.Disabled("Connect to the internet to change this"))))
        }) { condition ->
            for (tag in listOf("pay.users.export.message", "pay.users.export.left.0", "pay.users.export.held", "pay.users.export.ownSheet")) {
                val text = to(tag).assertIsDisplayed().assertTextNotCut()
                if (condition == PhoneCondition.Dark) text.assertStandsOutInDark()
            }
        }
    }

    @Test fun phoneConditionsAnInterruptedExport() {
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(PageState.Ready(lists), UserTimesheetsTab.Signed, "Europe/London", {}, {}, {}, export = TimesheetExportActions(ui = TimesheetExportUi(message = interrupted, failed = true, unfinished = true), options = open))
        }) { condition ->
            val text = to("pay.users.export.message").assertIsDisplayed().assertTextNotCut()
            if (condition == PhoneCondition.Dark) text.assertStandsOutInDark()
            to("pay.users.export.dismiss").assertUsable()
            rule.assertTextsNotCut("pay.users.export.dismiss")
        }
    }

    @Test fun phoneConditionsTheButtonAndTheSwitch() {
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(PageState.Ready(lists), UserTimesheetsTab.Signed, "Europe/London", {}, {}, {}, export = TimesheetExportActions(options = open))
        }) {
            to("pay.users.export.taxIds").assertUsable()
            rule.assertTextsNotCut("pay.users.export.taxIds")
            to("pay.users.export.button").assertUsable()
            rule.assertTextsNotCut("pay.users.export.button")
        }
    }

    @Test fun phoneConditionsWhileItSends() {
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(
                PageState.Ready(lists.copy(signed = emptyList())), UserTimesheetsTab.Signed, "Europe/London", {}, {}, {},
                export = TimesheetExportActions(ui = TimesheetExportUi(exporting = true), options = open),
            )
        }) { condition ->
            val text = to("pay.users.export.sending").assertIsDisplayed().assertTextNotCut()
            if (condition == PhoneCondition.Dark) text.assertStandsOutInDark()
        }
    }

    @Test fun phoneConditionsAnExportedRow() {
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(PageState.Ready(lists), UserTimesheetsTab.Exported, "Europe/London", {}, {}, {}, export = TimesheetExportActions(options = open))
        }) {
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.list"))
            // Its drawn word is not a text of its own: the button is read out as one sentence.
            rule.onNodeWithTag("pay.users.row.${done.key}.pdf").assertUsable()
        }
    }
}
