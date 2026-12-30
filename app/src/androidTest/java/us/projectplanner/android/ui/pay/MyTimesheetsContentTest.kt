package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.MyTimesheets
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnPayWait
import us.projectplanner.android.data.OwnSheetChange
import us.projectplanner.android.data.PayRun
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.offline.WithSignal

/** My Timesheets (A65, iOS `MyTimesheetsHubView`): this pay run, the sheets that wait, and every run before this one. */
@RunWith(AndroidJUnit4::class)
class MyTimesheetsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun row(start: String, end: String, doc: String, bucket: String, revision: String = "") = SheetRow("$start|$end|$doc", doc, "sam", "Sam Self", start, end, bucket, revision)

    /** Sam never opened the run of 23 November; after a change of schedule two runs share the sheet of 1 November. */
    private val untouched = row("2026-11-23", "2026-11-29", "sheet23", "unsigned")
    private val waiting = row("2026-11-30", "2026-12-06", "sheet30", "awaiting")
    private val fortnight = row("2026-11-01", "2026-11-15", "sheet1", "exported", "REV 1")
    private val week = row("2026-11-01", "2026-11-07", "sheet1", "exported", "REV 1")
    private val mine = MyTimesheets(
        PayRun("2026-12-07", "2026-12-13", "Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec"), "sheet7", listOf(waiting), listOf(waiting, untouched, fortnight, week),
    )
    private val opened = mutableListOf<String>()

    /** Both apps' words (`SIGNED_TIMESHEET_CHANGED_…`, `TIMESHEET_REVISION_DUE_…`). */
    private val again = OwnSheetChange("Bookings changed — sign again", "Bookings changed since you signed", "One or more bookings have changed since you signed your timesheet.")
    private val update = OwnSheetChange("Update to sign", "Update to your exported timesheet", "A booking has changed since this timesheet was exported.")

    private fun to(card: String) = rule.onNodeWithTag("pay.mine.page").performScrollToNode(hasTestTag(card)).let { rule.onNodeWithTag(card) }
    private fun status(run: SheetRow) = to("pay.mine.past.${run.key}").let { rule.onNodeWithTag("pay.mine.past.${run.key}.status", useUnmergedTree = true) }

    @Test fun aPastPayRunNobodyOpenedIsListedAndOpens() {
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine), onBack = {}, onOpen = { doc, start, end -> opened += "$doc $start $end" }) }
        rule.onNodeWithTag("pay.mine.pastCount", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("4").assertIsDisplayed()
        to("pay.mine.pending.${waiting.key}").performClick()
        status(untouched).assertTextEquals("Saved draft")
        for (run in mine.past) to("pay.mine.past.${run.key}").performClick()
        status(waiting).assertTextEquals("Timesheet pending manager signature")
        assertEquals(
            listOf("sheet30 2026-11-30 2026-12-06", "sheet30 2026-11-30 2026-12-06", "sheet23 2026-11-23 2026-11-29", "sheet1 2026-11-01 2026-11-15", "sheet1 2026-11-01 2026-11-07"),
            opened,
        )
    }

    /**
     * Known issue #819: somebody whose login was replaced. The page has one card for each pay run, and the card of a run whose
     * only sheet is under the old login opens that sheet, never an empty one of the new login's.
     */
    @Test fun aSheetUnderAnOlderLoginOpensFromItsOnePayRunsCard() {
        val now = row("2026-11-30", "2026-12-06", "timesheet_sam_30", "signed")
        val before = row("2026-11-23", "2026-11-29", "timesheet_sam-old_23", "exported")
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine.copy(pending = emptyList(), past = listOf(now, before))), onBack = {}, onOpen = { doc, start, end -> opened += "$doc $start $end" }) }
        rule.onNodeWithTag("pay.mine.pastCount", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("2").assertIsDisplayed()
        status(now).assertTextEquals("Signed off")
        status(before).assertTextEquals("Exported")
        for (run in listOf(now, before)) to("pay.mine.past.${run.key}").performClick()
        assertEquals(listOf("timesheet_sam_30 2026-11-30 2026-12-06", "timesheet_sam-old_23 2026-11-23 2026-11-29"), opened)
    }

    /** A past run's page has "Generate Timesheet" too (#778), so its row says so in the iPhone's words (#866). */
    @Test fun aPastPayRunSaysTheTimesheetCanBeMadeAgain() {
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine.copy(past = listOf(untouched))), onBack = {}, onOpen = { _, _, _ -> }) }
        to("pay.mine.past.${untouched.key}").assertIsDisplayed()
        rule.onNodeWithText("View breakdown, signatures, and generate the timesheet again.").assertExists()
    }

    /** On PAYE for the whole pay run, opened from an old notification: why there is nothing to sign, not a card that opens an empty sheet. The runs they have stay. */
    @Test fun somebodyOnPayeIsToldWhyThereIsNoTimesheet() {
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine.copy(noneThisRun = true)), {}) { _, _, _ -> } }
        rule.onNodeWithText("Timesheets follow employment type").assertIsDisplayed()
        rule.onNodeWithTag("pay.mine.current").assertDoesNotExist()
        to("pay.mine.past.${mine.past.first().key}").assertIsDisplayed()
    }

    /** Their sheets could not be read: there may be one of this run, so its card stays. */
    @Test fun aRunWhoseSheetsWereNotReadKeepsItsCard() {
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine.copy(noneThisRun = true), unread = NotRead.FAILED), {}) { _, _, _ -> } }
        to("pay.mine.current").assertIsDisplayed()
        rule.onNodeWithText("Timesheets follow employment type").assertDoesNotExist()
    }

    /**
     * RULEBOOK §4.5 (1.204.0; web `currentUnsure`): the payment runs were changed and their sheets could not be read, so nobody knows which run is
     * theirs. Fails without the fix: the card named the organisation's run and opened it, a second timesheet for days already sent.
     */
    @Test fun aRunNobodyKnowsIsNotNamedAndNotOpened() {
        var unread by mutableStateOf<NotRead?>(NotRead.FAILED)
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine.copy(runUnread = NotRead.FAILED), unread = unread), {}) { doc, _, _ -> opened += doc } }
        to("pay.mine.current").assertIsDisplayed().assertHasNoClickAction()
        rule.onNodeWithTag("pay.mine.current.status", useUnmergedTree = true).assertDoesNotExist()
        // The sheets this phone keeps are listed below: the card itself says why it opens nothing.
        unread = null
        to("pay.mine.current").assertHasNoClickAction()
        rule.onNodeWithTag("pay.mine.current.status", useUnmergedTree = true).assertTextEquals("Could not load this list")
        rule.onAllNodesWithText(mine.run.label, substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(PayFormat.compactRun(mine.run.startDayKey, mine.run.endDayKey), substring = true).assertCountEquals(0)
        assertEquals(emptyList<String>(), opened)
    }

    /**
     * iOS `hubCard` and `SignedTimesheetChangedTriangle` (known issue #837): a sheet whose bookings changed says so in both
     * lists, and its yellow triangle, not the card under it, says why. Fails without the fix: the row read "Signed off".
     */
    @Test fun aSheetWhoseBookingsChangedSaysSoWithATriangle() {
        val signed = row("2026-11-30", "2026-12-06", "sheet30", "signed").copy(change = again)
        val due = fortnight.copy(change = update)
        val now = row("2026-12-07", "2026-12-13", "sheet7", "awaiting", "REV 2").copy(change = again)
        rule.setContent {
            MyTimesheetsContent(PageState.Ready(mine.copy(current = now, pending = listOf(now, signed, due), past = listOf(signed, untouched, due))), onBack = {}, onOpen = { doc, _, _ -> opened += doc })
        }
        fun says(card: String, status: String, change: OwnSheetChange) {
            to(card)
            rule.onNodeWithTag("$card.status", useUnmergedTree = true).assertTextEquals(status)
            rule.onNodeWithTag("$card.changed").performClick()
            // A pending row says the message too, so look in the pop-up.
            for (words in listOf(change.label, change.message)) rule.onNode(hasText(words) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            rule.onNodeWithTag("$card.changed.ok").performClick()
            rule.onNodeWithTag("$card.changed.ok").assertDoesNotExist()
        }
        says("pay.mine.current", mine.run.label, again)
        rule.onNodeWithTag("pay.mine.current.rev", useUnmergedTree = true).assertTextEquals("REV 2")
        for (list in listOf("pending", "past")) {
            says("pay.mine.$list.${signed.key}", "Bookings changed — sign again", again)
            says("pay.mine.$list.${due.key}", "Update to sign", update)
        }
        to("pay.mine.past.${untouched.key}")
        rule.onNodeWithTag("pay.mine.past.${untouched.key}.changed").assertDoesNotExist()
        assertEquals("the triangle opens no sheet", emptyList<String>(), opened)
        to("pay.mine.past.${due.key}").performClick()
        assertEquals(listOf("sheet1"), opened)
    }

    /** Known issue #1410: sheets this phone had never read left every past pay run as "Saved draft", also the signed ones. */
    @Test fun sheetsThatWereNotReadAreNotDraftsNorNone() {
        rule.setContent { WithSignal(online = false) { MyTimesheetsContent(PageState.Ready(mine.copy(pending = emptyList(), past = listOf(untouched)), unread = NotRead.WAITING), onBack = {}, onOpen = { doc, _, _ -> opened += doc }) } }
        assertEquals("no 0", 2, rule.onAllNodesWithText("–", useUnmergedTree = true).fetchSemanticsNodes().size)
        to("pay.mine.notRead").assertIsDisplayed()
        rule.onNodeWithTag("pay.mine.past.${untouched.key}").assertDoesNotExist()
        to("pay.mine.current").performClick()
        assertEquals("this pay run still opens", listOf("sheet7"), opened)
    }

    /** iOS `ownPayReady`: no list, and no count, before the person's own pay is known. */
    @Test fun whileTheirOwnPayIsNotKnownThePageSaysSo() {
        var wait by mutableStateOf(OwnPayWait(failed = false, "Loading pay details…"))
        rule.setContent { MyTimesheetsContent(PageState.Ready(mine.copy(pending = emptyList(), past = emptyList(), ownPay = wait)), onBack = {}, onOpen = { _, _, _ -> }) }
        rule.onNodeWithText("Loading pay details…").assertIsDisplayed()
        rule.onNodeWithTag("pay.mine.current").assertDoesNotExist()
        assertEquals(2, rule.onAllNodesWithText("–", useUnmergedTree = true).fetchSemanticsNodes().size)
        wait = wait.copy(failed = true)
        rule.onNodeWithTag("pay.mine.ownPay.failed").assertIsDisplayed()
        rule.onNodeWithTag("pay.mine.current").assertDoesNotExist()
    }

    /** iOS leaves the heading out with nothing under it: the words are then only the count's in the header. */
    @Test fun withNoRunBeforeThisOneThereIsNoPastHeading() {
        var shown by mutableStateOf(mine.copy(pending = emptyList(), past = emptyList()))
        rule.setContent { MyTimesheetsContent(PageState.Ready(shown), onBack = {}, onOpen = { _, _, _ -> }) }
        fun words() = rule.onAllNodesWithText("Past timesheets", ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals(1, words())
        shown = shown.copy(past = listOf(untouched))
        assertEquals(2, words())
    }

    @Test fun theListStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val changed = row("2026-11-16", "2026-11-22", "sheet16", "signed", "REV 1").copy(change = again)
        rule.showUnderEachCondition(content = {
            MyTimesheetsContent(PageState.Ready(mine.copy(past = mine.past + changed)), onBack = {}, onOpen = { doc, _, _ -> opened += doc })
        }) {
            to("pay.mine.past.${changed.key}")
            rule.onNodeWithTag("pay.mine.past.${changed.key}.changed").assertUsable()
            rule.assertTextsNotCut("pay.mine.past.${changed.key}")
            for (tag in listOf("pay.mine.current", "pay.mine.pending.${waiting.key}", "pay.mine.past.${untouched.key}", "pay.mine.past.${week.key}")) {
                to(tag).assertUsable().performClick()
                rule.assertTextsNotCut(tag)
            }
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("sheet7", "sheet30", "sheet23", "sheet1") }.flatten(), opened)
    }
}
