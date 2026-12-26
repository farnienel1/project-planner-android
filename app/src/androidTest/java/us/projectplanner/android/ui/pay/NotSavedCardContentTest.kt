package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.NotSavedNotice
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.rulebook.TimesheetEntryListTitles
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/** What a save of a timesheet could not keep, over the sheet until it is closed (rulebook 1.190.0, point 41). */
@RunWith(AndroidJUnit4::class)
class NotSavedCardContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val sheet = PageState.Ready(SheetDetail(
        documentId = "sheet1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = true, operativeSignedBy = "Sam Self", operativeSignedDayKey = "2026-12-16",
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, timeZone = "Europe/London",
        labour = SheetLabour.Ready(emptyList(), SheetLabourTotals("£510.00", null, "£510.00", "Extras (price work & expenses)", "£0.00", "£0.00"), emptyList(), false),
    ))
    private val words = "Someone else changed this timesheet at the same time, so your decision on “Parking” was not saved. Please check it and decide again."

    @Test fun whatWasNotSavedStandsOverTheSheetUntilItIsClosed() {
        var notice by mutableStateOf<NotSavedNotice?>(NotSavedNotice(words))
        var closed = 0
        rule.setContent { SheetContent(sheet, onBack = {}, notSaved = notice, onCloseNotSaved = { closed++; notice = null }) }
        rule.onNodeWithTag("pay.sheet.notSaved.message").assertTextEquals(words)
        notice = NotSavedNotice(null)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.notSaved.message").assertTextEquals(rule.activity.getString(R.string.engine_failed))
        rule.onNodeWithTag("pay.sheet.notSaved.close").assertTextEquals("Close").performClick()
        rule.waitForIdle()
        assertEquals(1, closed)
        assertEquals(0, rule.onAllNodesWithTag("pay.sheet.notSaved").fetchSemanticsNodes().size)
    }

    /** Failed before: the card came in at the top, out of sight of whoever had just pressed ✓ further down. */
    @Test fun thePageGoesToTheCardOnceForEachSaveThatLostSomething() {
        val long = PageState.Ready(sheet.value.copy(listTitles = TimesheetEntryListTitles("Price Work", "Expenses"), expenses = List(30) { SheetEntry("e$it", "Expense $it", "Van to site", "2026-12-04", "£20.00", "pending", kind = "expense", shownAmount = "£20.00") }))
        var notice by mutableStateOf<NotSavedNotice?>(null)
        rule.setContent { SheetContent(long, onBack = {}, notSaved = notice, onCloseNotSaved = { notice = null }) }
        fun down() = rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.signatures"))
        down()
        rule.onAllNodesWithTag("pay.sheet.notSaved").assertCountEquals(0)
        notice = NotSavedNotice(words, loss = 1)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.notSaved.message").assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.notSaved.close").assertIsDisplayed()
        // The person goes on further down: nothing pulls them back until another save loses something, though it is the same thing.
        down()
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.notSaved").assertDoesNotExist()
        notice = NotSavedNotice(words, loss = 2)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.notSaved.message").assertIsDisplayed()
    }

    @Test fun itReadsUnderEachPhoneCondition() = rule.showUnderEachCondition(content = { SheetContent(sheet, onBack = {}, notSaved = NotSavedNotice(words)) }) {
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.notSaved.close"))
        rule.assertTextsNotCut("pay.sheet.notSaved")
        rule.onNodeWithTag("pay.sheet.notSaved.close").assertUsable()
    }
}
