package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.EarlierVersion
import us.projectplanner.android.data.OwnSheetAdjustments
import us.projectplanner.android.data.OwnSheetCards
import us.projectplanner.android.data.OwnSheetCorrection
import us.projectplanner.android.data.OwnSheetStatus
import us.projectplanner.android.data.SheetChangeRow
import us.projectplanner.android.data.SheetChanges
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetLeaveLine
import us.projectplanner.android.data.SheetNotice
import us.projectplanner.android.data.SheetPayRun
import us.projectplanner.android.data.SheetPayRuns
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.rulebook.OwnTimesheetCorrection
import us.projectplanner.android.rulebook.TimesheetEntryAdjustment
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPSystem
import kotlin.math.abs

/** The status, changes, versions, leave and payment cards of the person's own sheet (A65), with made-up rulebook answers. */
@RunWith(AndroidJUnit4::class)
class OwnSheetCardsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val changes = SheetChanges(
        "Changed since you signed", "4 bookings changed", (1..4).map { SheetChangeRow("Mon $it Nov", "J-$it · Station Rd", "8h", "4h", "Changed", "amber", "row $it") }, 3, "Show all (4)",
    )
    private val cards = OwnSheetCards(
        status = OwnSheetStatus("Your turn: sign again — 4 bookings changed", "action"),
        changes = changes,
        earlierTitle = "Earlier versions",
        earlier = listOf(EarlierVersion("sheet0", "Original", 1_793_527_200_000.0)),
        byManager = changes.copy(heading = "Changed by your line manager", rows = changes.rows.take(1), showAllLabel = null),
        leave = listOf(SheetLeaveLine("h1", "2026-11-04", "Annual leave (morning)")),
    )
    private val adjustments = OwnSheetAdjustments(
        "Line manager adjustments", "Pat Lee reviewed your timesheet. Struck-through amounts are what you submitted; coloured amounts are what will be paid.",
        listOf(TimesheetEntryAdjustment("Expense: Parking", "declined", null), TimesheetEntryAdjustment("Price work: Extra first fix", "edited", "£80.00 → £60.00")),
    )
    private val runs = SheetPayRuns(listOf(SheetPayRun("1" to "15", payoutDay = "20"), SheetPayRun("16" to "31")), "Send every sheet by Monday noon.")

    private fun sheet(cards: OwnSheetCards?, runs: SheetPayRuns? = this.runs) = SheetDetail(
        documentId = "sheet1", personName = "Sam Self", startDayKey = "2026-11-01", endDayKey = "2026-11-15", revisionLabel = "REV 1",
        exists = true, bucket = "pending", operativeSigned = true, operativeSignedBy = "Sam Self", operativeSignedDayKey = "2026-11-16",
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, timeZone = "Europe/London",
        labour = SheetLabour.Ready(emptyList(), SheetLabourTotals("£0.00", null, "£0.00", "Extras (price work & expenses)", "£0.00", "£0.00"), listOf(SheetNotice("change", "Please sign again.")), true),
        cards = cards, payRuns = runs,
    )

    private fun to(tag: String) = rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag, useUnmergedTree = true) }
    private fun none(tag: String) = assertEquals(tag, 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)

    /** The iPhone's corners: 14 round the card at the top, 12 round the earlier versions and the pay runs (`timesheetCardChrome`, `paymentSummary`). */
    @Test fun theCardsHaveThePhonesCorners() {
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize().background(PPInk.Page).padding(top = 20.dp)) {
                timesheetTopCard(cards.status, changes = null, notices = emptyList()) {}
                item { EarlierVersionsCard(cards.earlierTitle, cards.earlier, "Europe/London") }
                item { SheetPayRunsCard(runs) }
            }
        }
        rule.assertCornerRadius("pay.sheet.topCard", 14.dp)
        for (tag in listOf("pay.sheet.earlier", "pay.sheet.payRuns")) rule.assertCornerRadius(tag, 12.dp)
    }

    @Test fun whoseTurnWhatChangedAndTheVersionsShowInTheIPhonesOrder() {
        rule.setContent { SheetContent(PageState.Ready(sheet(cards)), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.statusCard.kicker", useUnmergedTree = true).assertTextEquals("YOUR TURN")
        rule.onNodeWithTag("pay.sheet.statusCard.text", useUnmergedTree = true).assertTextEquals("Your turn: sign again — 4 bookings changed")
        val status = rule.onNodeWithTag("pay.sheet.statusCard").getUnclippedBoundsInRoot()
        assertTrue("the changes follow whose turn it is", rule.onNodeWithTag("pay.sheet.changes").getUnclippedBoundsInRoot().top >= status.bottom)
        none("pay.sheet.changes.row.3")
        to("pay.sheet.changes.showAll").performClick()
        to("pay.sheet.changes.row.3").assertIsDisplayed()
        to("pay.sheet.notice.change").assertIsDisplayed()
        to("pay.sheet.earlier").assertIsDisplayed()
        rule.onNodeWithText("Original", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Exported 1 Nov 2026, 10:00", useUnmergedTree = true).assertExists()
        to("pay.sheet.changedByManager").assertIsDisplayed()
    }

    /** iOS's page says once whose turn it is, on its card: no second pill in the heading. */
    @Test fun theCardAloneSaysToSignAgain() {
        rule.setContent { SheetContent(PageState.Ready(sheet(cards).copy(signAgain = "Bookings changed — sign again")), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.operativeSigned").assertIsDisplayed()
        to("pay.sheet.statusCard").assertIsDisplayed()
        none("pay.sheet.status")
        rule.onNodeWithText("Bookings changed — sign again", useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS `TimesheetManagerAdjustmentSummaryCard`, under "Changed by your line manager": each entry with its decision, an edited one with both amounts. */
    @Test fun theAdjustmentsCardStandsUnderTheirChanges() {
        var shown by mutableStateOf(OwnSheetCards(byManager = cards.byManager, adjustments = adjustments))
        rule.setContent { LazyColumn(Modifier.fillMaxSize().background(PPInk.Page).padding(top = 20.dp)) { ownSheetTopCards(sheet(shown)) } }
        rule.onNodeWithTag("pay.sheet.adjustments.heading").assertTextEquals("Line manager adjustments")
        rule.onNodeWithTag("pay.sheet.adjustments.summary").assertTextEquals(adjustments.summary)
        rule.onNodeWithTag("pay.sheet.adjustments.row.0").assertTextEquals("Declined", "Expense: Parking")
        rule.onNodeWithTag("pay.sheet.adjustments.row.1").assertTextEquals("Edited", "Price work: Extra first fix", "£80.00 → £60.00")
        val above = rule.onNodeWithTag("pay.sheet.changedByManager").getUnclippedBoundsInRoot()
        assertTrue(rule.onNodeWithTag("pay.sheet.adjustments").getUnclippedBoundsInRoot().top >= above.bottom)
        rule.assertCornerRadius("pay.sheet.adjustments", 14.dp, fill = PPInk.BlueTint)
        shown = shown.copy(adjustments = null)
        rule.waitForIdle()
        none("pay.sheet.adjustments")
    }

    @Test fun leaveStandsAmongThePeriodsLinesAndThePaymentRunUnderIt() {
        rule.setContent { SheetContent(PageState.Ready(sheet(cards)), onBack = {}) }
        to("pay.sheet.leave.h1").assertExists()
        rule.onNodeWithText("Annual leave (morning)", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("No hours or pay", useUnmergedTree = true).assertExists()
        none("pay.sheet.labour.empty")
        to("pay.sheet.payRuns.run.0").assertTextEquals("• Run: 1 - 15")
        to("pay.sheet.payRuns.payout.0").assertTextEquals("• Payout day 20")
        to("pay.sheet.payRuns.run.1").assertTextEquals("• Run: 16 - 31")
        none("pay.sheet.payRuns.payout.1")
        none("pay.sheet.payRuns.noRules")
        to("pay.sheet.payRuns.note").assertTextEquals("Send every sheet by Monday noon.")
    }

    /** A weekly run in the rulebook's words, paid on the organisation's weekday. */
    @Test fun aWeeklyRunSaysItsWeekAndItsPayday() {
        rule.setContent { SheetContent(PageState.Ready(sheet(cards, SheetPayRuns(listOf(SheetPayRun(week = "In arrears: Monday to Sunday (of the previous week)", payoutWeekday = "Friday")), null))), onBack = {}) }
        to("pay.sheet.payRuns.run.0").assertTextEquals("• In arrears: Monday to Sunday (of the previous week)")
        to("pay.sheet.payRuns.payout.0").assertTextEquals("• Payout every Friday")
    }

    /** iOS `TimesheetTopCard`: whose turn it is, what changed and the notices are inside one card; the other cards are not. */
    @Test fun whoseTurnWhatChangedAndTheNoticesAreOneCard() {
        rule.setContent { SheetContent(PageState.Ready(sheet(cards)), onBack = {}) }
        val inTop = hasAnyAncestor(hasTestTag("pay.sheet.topCard"))
        val card = rule.onNodeWithTag("pay.sheet.topCard").getUnclippedBoundsInRoot()
        val parts = listOf("pay.sheet.statusCard", "pay.sheet.changes", "pay.sheet.notices").map { tag ->
            rule.onNode(hasTestTag(tag) and inTop, useUnmergedTree = true).assertExists().getUnclippedBoundsInRoot()
        }
        for (part in parts) assertEquals("a part is as wide as the card", card.right.value - card.left.value, part.right.value - part.left.value, 0.75f)
        for ((above, below) in parts.zipWithNext()) assertTrue("the changes, then the notices, each under a line", below.top > above.bottom)
        to("pay.sheet.earlier")
        rule.onNode(hasTestTag("pay.sheet.earlier") and inTop, useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS `TimesheetNextStepCard`'s bar of 4 down the left edge, and `TimesheetNoticesCard`'s dot of 8 before plain words. */
    @Test fun theStatusHasItsColouredBarAndEachNoticeItsDot() {
        rule.setContent {
            Column(Modifier.fillMaxSize().background(PPInk.Page).padding(top = 20.dp)) {
                OwnStatusCard(cards.status!!)
                SheetNoticesCard(listOf(SheetNotice("change", "Please sign again."), SheetNotice("revedit", "You can change the bookings.", info = true)))
            }
        }
        assertColour("pay.sheet.statusCard", PPSystem.Blue, 2.dp, 24.dp)
        assertColour("pay.sheet.statusCard", PPInk.Card, 8.dp, 24.dp)
        // The middle of the dot: 12 in and 10 down, 5 more to sit by the first line, then half of its 8.
        for ((tag, colour) in listOf("pay.sheet.notice.change" to PPSystem.Orange, "pay.sheet.notice.revedit" to PPInk.Blue)) {
            assertColour(tag, colour, 16.dp, 19.dp)
            assertColour(tag, PPInk.Card, 6.dp, 19.dp)
        }
    }

    private fun assertColour(tag: String, expected: Color, x: Dp, y: Dp) {
        val pixels = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        val at = with(rule.density) { pixels[x.roundToPx(), y.roundToPx()] }
        val off = maxOf(abs(at.red - expected.red), abs(at.green - expected.green), abs(at.blue - expected.blue))
        assertTrue("$tag is $at at $x, $y, not $expected", off < 0.02f)
    }

    /** A failed or late read of the leave is said under the period's lines, never shown as no leave. */
    @Test fun leaveThatCouldNotBeLoadedIsSaid() {
        var shown by mutableStateOf(sheet(cards))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}) }
        to("pay.sheet.leave.h1").assertExists()
        none("pay.sheet.leave.notLoaded")
        shown = sheet(OwnSheetCards(leaveNotLoaded = true))
        rule.waitForIdle()
        to("pay.sheet.leave.notLoaded").assertTextEquals("Annual leave could not be loaded, so a day off may be missing here. Check your connection, then reopen this page.")
    }

    @Test fun aSheetWaitsForNoCard() {
        var shown by mutableStateOf(sheet(null, SheetPayRuns(null, null)))
        var asks = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { SheetContent(PageState.Ready(shown), onBack = {}) } }
        rule.onNodeWithTag("pay.sheet.notice.change").assertIsDisplayed()
        none("pay.sheet.statusCard")
        none("pay.sheet.topCard")
        to("pay.sheet.labour.empty").assertExists()
        to("pay.sheet.payRuns.noRules").assertTextEquals("Couldn't load the rules — try again")
        // Known issue #792: with something to tap.
        to("pay.sheet.payRuns.retry").performClick()
        assertEquals(1, asks)
        none("pay.sheet.payRuns.note")
        shown = sheet(OwnSheetCards(rulesUnavailable = true))
        rule.waitForIdle()
        to("pay.sheet.cards.failed").assertExists()
        rule.onNodeWithText("Couldn't load the rules — try again").assertExists()
    }

    private fun correcting(action: String, button: Boolean = true) = cards.copy(
        correction = OwnSheetCorrection(OwnTimesheetCorrection(action, "Correct this timesheet", "This creates REV 2 — you sign it, then Mia Manager signs it off.", button), "sheet0".takeIf { action == "reviewAndSignAgain" }),
    )

    @Test fun correctThisTimesheetMakesTheUpdateOrSaysWhomToAsk() {
        var shown by mutableStateOf(correcting("reviewAndSignAgain"))
        var ui by mutableStateOf(SheetCorrectionUi())
        val made = mutableListOf<String>()
        rule.setContent { SheetContent(PageState.Ready(sheet(shown)), onBack = {}, correct = SheetCorrectionActions(ui) { made += it }) }
        to("pay.sheet.correct.help").assertTextEquals("This creates REV 2 — you sign it, then Mia Manager signs it off.")
        to("pay.sheet.correct").performClick()
        assertEquals("the exported version, not the page's own", listOf("sheet0"), made)
        ui = SheetCorrectionUi("sheet1", busy = true)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.correct").assertIsNotEnabled()
        rule.onNodeWithText("Working…", useUnmergedTree = true).assertExists()
        ui = SheetCorrectionUi("sheet1", message = "Connect to the internet to change this")
        rule.waitForIdle()
        to("pay.sheet.correct.message").assertTextEquals("Connect to the internet to change this")
        shown = correcting("askLineManager", button = false)
        rule.waitForIdle()
        none("pay.sheet.correct")
        to("pay.sheet.correct.label").assertTextEquals("Correct this timesheet")
    }

    /** iOS's choice: price work or an expense, each then going the way "Add" goes. */
    @Test fun lateExtrasAskWhichKindFirst() {
        val chosen = mutableListOf<String>()
        rule.setContent { OwnCorrectionEntry(correcting("addLateExtras").correction!!, SheetCorrectionActions()) { chosen += it } }
        rule.onNodeWithTag("pay.sheet.correct").performClick()
        rule.onNodeWithTag("pay.sheet.correct.cancel").performClick()
        none("pay.sheet.correct.expense")
        for (kind in listOf("priceWork", "expense")) {
            rule.onNodeWithTag("pay.sheet.correct").performClick()
            rule.onNodeWithTag("pay.sheet.correct.$kind").performClick()
        }
        assertEquals(listOf(TimesheetEntryKinds.PRICE_WORK, TimesheetEntryKinds.EXPENSE), chosen)
    }

    @Test fun theCardsStayReadableAtTheLargestTextInDarkModeAndOnASmallPhone() = rule.showUnderEachCondition(content = {
        SheetContent(PageState.Ready(sheet(correcting("reviewAndSignAgain").copy(adjustments = adjustments, leaveNotLoaded = true))), onBack = {})
    }) { condition ->
        for (tag in listOf("pay.sheet.topCard", "pay.sheet.statusCard", "pay.sheet.changes", "pay.sheet.notices", "pay.sheet.correct", "pay.sheet.earlier", "pay.sheet.adjustments", "pay.sheet.leave.h1", "pay.sheet.leave.notLoaded", "pay.sheet.payRuns")) {
            to(tag).assertExists()
            rule.assertTextsNotCut(tag)
        }
        if (condition.dark) {
            to("pay.sheet.notice.change").assertExists()
            rule.textOf("pay.sheet.notice.change").assertStandsOutInDark()
            for (tag in listOf("pay.sheet.adjustments.summary", "pay.sheet.adjustments.row.0", "pay.sheet.adjustments.row.1")) {
                to(tag).assertExists()
                rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }
}
