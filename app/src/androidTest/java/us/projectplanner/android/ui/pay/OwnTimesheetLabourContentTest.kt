package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourLine
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetLineRate
import us.projectplanner.android.data.SheetNoSignal
import us.projectplanner.android.data.SheetNotice
import us.projectplanner.android.rulebook.TimesheetEntryListTitles
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The person's own timesheet "This period" card (iOS `MyTimesheetView`, InvoicingView.swift:3318–3455) with made-up
 * states and no Firebase or rulebook: every word and amount below stands in for the rulebook's answer, which the card only
 * shows ([us.projectplanner.android.data.OwnTimesheetLabour]).
 */
@RunWith(AndroidJUnit4::class)
class OwnTimesheetLabourContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val changed = "One or more bookings have changed since you signed your timesheet. Please review and sign again, or speak to your line manager if something isn't correct."

    private fun line(id: String, removed: Boolean = false, rate: SheetLineRate = SheetLineRate.PerDay("£255.00"), overlapping: Boolean = false) = SheetLabourLine(
        id = id, dayKey = "2026-11-02", title = "J-1 · Station Rd", times = "Full day 07:30–16:00", hours = "8h", rate = rate,
        overtimeText = null, rateHighlighted = rate is SheetLineRate.Paye || rate is SheetLineRate.NotSet, overlapping = overlapping,
        amount = "£255.00", removed = removed,
    )

    private fun sheet(labour: SheetLabour) = SheetDetail(
        documentId = "timesheet_sam_1", personName = "Sam Self", startDayKey = "2026-11-01", endDayKey = "2026-11-15", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = true, operativeSignedBy = "Sam Self", operativeSignedDayKey = "2026-11-16",
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, labour = labour,
    )

    private val ready = SheetLabour.Ready(
        lines = listOf(
            line("a"),
            line("b", rate = SheetLineRate.NotSet, overlapping = true),
            line("c", removed = true),
            line("d", removed = true).copy(amount = "£0.00", amountWas = "£255.00", decision = "declined"),
        ),
        totals = SheetLabourTotals("£510.00", "£12.00", "£522.00", extrasLabel = "Approved extras", priceWork = "£0.00", expenses = "£12.00", extrasWas = "£20.00", note = "Includes line manager adjustments"),
        notices = listOf(SheetNotice("change", changed)),
        mustSignAgain = true,
    )

    @Test fun theLinesTotalsAndChangeNoteShow() {
        rule.setContent { SheetContent(PageState.Ready(sheet(ready)), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.notice.change").assertIsDisplayed()
        rule.onNodeWithText(changed).assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.line.a"))
        rule.onNodeWithTag("pay.sheet.line.a.rate", useUnmergedTree = true).assertTextEquals("8h · £255.00/day")
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.line.b"))
        rule.onNodeWithTag("pay.sheet.line.b.rate", useUnmergedTree = true).assertTextEquals("8h · rate not set")
        rule.onNodeWithTag("pay.sheet.line.b.overlap", useUnmergedTree = true).assertTextEquals("Overlaps another booking")
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.line.c"))
        rule.onNodeWithTag("pay.sheet.line.c.amount", useUnmergedTree = true).assertTextEquals("£255.00")
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.grandTotal"))
        rule.onNode(hasText("Approved extras") and hasAnyAncestor(hasTestTag("pay.sheet.extrasTotal")), useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasText("£522.00") and hasAnyAncestor(hasTestTag("pay.sheet.grandTotal")), useUnmergedTree = true).assertIsDisplayed()
        // The own sheet's card replaces the "not shown on Android yet" note.
        rule.onNodeWithTag("pay.sheet.labourNotShown").assertDoesNotExist()
    }

    /** What the line manager changed (known issue #403): the new amount under the old one, on the line, the entry and the totals. */
    @Test fun theLineManagersChangesShowBothAmounts() {
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(reviewed), onBack = {}) }) {
            listOf("pay.sheet.line.d.amount" to "was £255.00, now £0.00", "pay.sheet.extrasTotal.amount" to "was £20.00, now £12.00",
                "pay.sheet.expenses.e1.amount" to "was £20.00, now £12.00").forEach { (tag, spoken) ->
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasAnyDescendant(hasTestTag(tag)))
                rule.onNodeWithTag(tag).assertContentDescriptionEquals(spoken)
                rule.assertTextsNotCut(tag)
            }
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasAnyDescendant(hasTestTag("pay.sheet.totalNote")))
            rule.onNodeWithTag("pay.sheet.totalNote").assertTextEquals("Includes line manager adjustments")
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasText("Expenses (after review)", ignoreCase = true))
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.expenses.e1"))
            rule.onNode(hasText("Edited") and hasAnyAncestor(hasTestTag("pay.sheet.expenses.e1")), useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            // iOS leaves a card with no entries out.
            rule.onNodeWithTag("pay.sheet.priceWork").assertDoesNotExist()
        }
    }

    private val reviewed get() = sheet(ready).copy(
        managerSigned = true,
        decisionsApply = true,
        expenses = listOf(SheetEntry("e1", "Fuel", "Van to site", "2026-11-04", "£20.00", "edited", kind = "expense", shownAmount = "£12.00", shownAmountWas = "£20.00")),
        entryTitles = TimesheetEntryListTitles("Price work (after review)", "Expenses (after review)"),
    )

    @Test fun theAmountStandsBesideTheWordsAndIsReadAfterThem() {
        rule.setContent { SheetContent(PageState.Ready(sheet(ready)), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.line.a"))
        // TalkBack reads a traversal group whole: the day, job, times and rate, then the amount beside them.
        rule.onNodeWithTag("pay.sheet.line.a.words", useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true))
        rule.onNode(hasTestTag("pay.sheet.line.a.rate") and hasAnyAncestor(hasTestTag("pay.sheet.line.a.words")), useUnmergedTree = true).assertExists()
        rule.onNode(hasTestTag("pay.sheet.line.a.amount") and hasAnyAncestor(hasTestTag("pay.sheet.line.a.words")), useUnmergedTree = true).assertDoesNotExist()
        // At the usual text size the amount is at the top end of the line, not under the words.
        val words = rule.onNodeWithTag("pay.sheet.line.a.words", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val amount = rule.onNodeWithTag("pay.sheet.line.a.amount", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(words.top.value, amount.top.value, 1f)
        assertTrue("the amount starts at ${amount.left}, the words end at ${words.right}", amount.left >= words.right)
    }

    @Test fun noBookingsSaysSo() {
        val empty = SheetLabour.Ready(emptyList(), SheetLabourTotals("£0.00", null, "£0.00", "Extras (price work & expenses)", "£0.00", "£0.00"), emptyList(), false)
        rule.setContent { SheetContent(PageState.Ready(sheet(empty)), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.labour.empty"))
        rule.onNodeWithTag("pay.sheet.labour.empty").assertTextEquals(
            "No bookings found for this payment period yet. Hours from site, office, site survey and other schedule entries will appear here automatically.",
        )
        rule.onNodeWithTag("pay.sheet.extrasTotal").assertDoesNotExist()
        rule.onNodeWithText("Extras (price work & expenses)").assertDoesNotExist()
    }

    @Test fun waitingAndFailedShowTheRulebooksWords() {
        var labour: SheetLabour by mutableStateOf(SheetLabour.Waiting("Loading bookings…", failed = false))
        rule.setContent { SheetContent(PageState.Ready(sheet(labour)), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.labour.waiting"))
        rule.onNodeWithTag("pay.sheet.labour.waiting").assertTextEquals("Loading bookings…")
        labour = SheetLabour.Failed("The timesheet lines could not be worked out.")
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.labour.failed"))
        rule.onNodeWithTag("pay.sheet.labour.failed").assertTextEquals("The timesheet lines could not be worked out.")
        rule.onNodeWithTag("pay.sheet.grandTotal").assertDoesNotExist()
    }

    /** Known issues #401 and #793: no signal. The iPhone's banner with Retry, over the last bookings the phone has. */
    @Test fun withNoSignalTheLastLinesShowUnderABannerWithRetry() {
        var asked = 0
        val words = "Can't check the bookings on this timesheet right now — you may be offline. Check your connection and tap Retry."
        val held = SheetLabour.Waiting("Loading bookings…", failed = false)
        var shown by mutableStateOf(sheet(ready.copy(mustSignAgain = false, notices = emptyList(), held = held)).copy(noSignal = SheetNoSignal.BOOKINGS))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}, refresh = PageRefresh(false) { asked++ }) }
        fun onSheet(tag: String) = rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
        onSheet("pay.sheet.labour.waiting").assertTextEquals(words)
        onSheet("pay.sheet.retry").performClick()
        assertEquals(1, asked)
        onSheet("pay.sheet.line.a").assertExists()
        onSheet("pay.sheet.leave.notLoaded").assertExists()
        // The phone may not hold every booking of the pay run: no figure of the period, which could be short.
        for (tag in listOf("labourTotal", "extrasTotal", "grandTotal")) rule.onNodeWithTag("pay.sheet.$tag").assertDoesNotExist()
        rule.onNodeWithTag("pay.sheet.sign").assertDoesNotExist()
        // None on the phone: the banner alone, never "no bookings".
        shown = sheet(held).copy(noSignal = SheetNoSignal.BOOKINGS)
        onSheet("pay.sheet.labour.waiting").assertTextEquals(words)
        rule.onNodeWithTag("pay.sheet.labour.empty").assertDoesNotExist()
        rule.onNodeWithTag("pay.sheet.grandTotal").assertDoesNotExist()
    }

    @Test fun theCardStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet(ready)), onBack = {}) }) { condition ->
            rule.onNodeWithTag("pay.sheet.notice.change").assertUsable()
            rule.assertTextsNotCut("pay.sheet.notice.change")
            listOf("a", "b", "c").forEach { id ->
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.line.$id"))
                rule.onNodeWithTag("pay.sheet.line.$id").assertUsable()
                rule.assertTextsNotCut("pay.sheet.line.$id")
            }
            listOf("labourTotal", "extrasTotal", "grandTotal").forEach { row ->
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.$row"))
                rule.onNodeWithTag("pay.sheet.$row").assertUsable()
                rule.assertTextsNotCut("pay.sheet.$row")
            }
            if (condition.dark) {
                rule.onNode(hasText("£522.00") and hasAnyAncestor(hasTestTag("pay.sheet.grandTotal")), useUnmergedTree = true).assertStandsOutInDark()
                // The totals are below the lines: bring line b back on screen before its picture is taken.
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.line.b"))
                rule.onNodeWithTag("pay.sheet.line.b.overlap", useUnmergedTree = true).assertUsable().assertStandsOutInDark()
                rule.onNodeWithTag("pay.sheet.line.b.rate", useUnmergedTree = true).assertUsable().assertStandsOutInDark()
            }
        }
    }
}
