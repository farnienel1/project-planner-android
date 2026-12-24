package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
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
import us.projectplanner.android.data.PayRun
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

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
        rule.showUnderEachCondition(content = {
            MyTimesheetsContent(PageState.Ready(mine), onBack = {}, onOpen = { doc, _, _ -> opened += doc })
        }) {
            for (tag in listOf("pay.mine.current.open", "pay.mine.pending.${waiting.key}", "pay.mine.past.${untouched.key}", "pay.mine.past.${week.key}")) {
                to(tag).assertUsable().performClick()
                rule.assertTextsNotCut(tag)
            }
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("sheet7", "sheet30", "sheet23", "sheet1") }.flatten(), opened)
    }
}
