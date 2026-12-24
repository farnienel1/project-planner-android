package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.OwnSignRequest
import us.projectplanner.android.data.SheetChangeRow
import us.projectplanner.android.data.SheetChanges
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetSigning
import us.projectplanner.android.data.SignOffer
import us.projectplanner.android.data.SignPage
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * Signing your own timesheet (iOS `MyTimesheetView`'s sign area and `SignTimesheetView`) with made-up states and no
 * Firebase or rulebook: every figure, name and change below stands in for the rulebook's answer.
 */
@RunWith(AndroidJUnit4::class)
class OwnSheetSignContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val none = JsonObject(emptyMap())
    private val request = OwnSignRequest(
        "timesheet_sam_1", "sam", listOf("sam"), "2026-12-01", "2026-12-15",
        OwnLabourInputs(
            person = none, payProfile = null, aliasUserIds = null, roster = emptyList(), bookings = emptyList(), managerSiteBookings = emptyList(),
            operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = none, bookingsLoaded = true, bookingsFailed = false,
            bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
        ),
        shown = none, stored = true, readAtMs = 1,
    )
    private val page = SignPage("Sam Self", "£510.00", "£5.00", "£7.00", "£522.00", changes = null, request = request)

    private fun change(n: Int, tone: String = "amber", chip: String = "Changed") =
        SheetChangeRow("Mon $n Dec", "J-$n · Station Rd", "07:30–16:00", "07:30–19:00", chip, tone, "Monday $n December, J-$n: times changed")

    private val changes = SheetChanges("Changed by your line manager", "4 bookings changed by Pat Lee", (1..4).map { change(it) }, 3, "Show all (4)")

    private fun sheet(signing: SheetSigning, managerSigned: Boolean = false, labour: SheetLabour = SheetLabour.Ready(
        emptyList(), SheetLabourTotals("£510.00", "£12.00", "£522.00", false, "£5.00", "£7.00"), emptyList(), false,
    )) = SheetDetail(
        documentId = "timesheet_sam_1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = signing.offer == SignOffer.Signed, operativeSignedBy = "Sam Self", operativeSignedDayKey = "2026-12-16",
        managerSigned = managerSigned, managerSignedBy = "Pat Lee", managerSignedDayKey = "2026-12-17", payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, labour = labour,
        signing = signing, operativeSignedAtMs = 1797415200000.0, managerSignedAtMs = 1797501600000.0, timeZone = "Europe/London",
    )

    private fun open(again: Boolean = false, counterSigned: Boolean = true) = SheetSigning(counterSigned, SignOffer.Open(again, page))
    private fun onSheet(tag: String) = rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun onPage(tag: String) = rule.onNodeWithTag("pay.sign.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun draw() = onPage("pay.sign.pad").performTouchInput { swipe(Offset(width * 0.2f, height * 0.5f), Offset(width * 0.8f, height * 0.4f)) }

    @Test fun theNoteAndTheButtonAreAtTheBottomOfTheSheet() {
        var opened = 0
        var signing by mutableStateOf(open())
        rule.setContent { SheetContent(PageState.Ready(sheet(signing)), onBack = {}, sign = SheetSignActions(onOpen = { if (it) opened++ })) }
        onSheet("pay.sheet.signNote").assertTextEquals(
            "If you don't agree with the hours shown, contact your line manager to amend your booking schedule before signing. Agreed changes appear on a new timesheet.",
        )
        onSheet("pay.sheet.sign").assertTextContains("Continue to sign").performClick()
        assertEquals(1, opened)
        // Changed since it was signed; and a person who signs for themselves.
        signing = open(again = true, counterSigned = false)
        onSheet("pay.sheet.sign").assertTextContains("Review and sign again")
        onSheet("pay.sheet.signNote").assertTextEquals("If you don't agree with the hours shown, amend your booking schedule before signing. Agreed changes appear on a new timesheet.")
    }

    @Test fun whileSomethingHoldsItThereAreWordsAndNoButton() {
        val held = SheetSigning(true, SignOffer.Held("Loading bookings…", failed = false))
        rule.setContent { SheetContent(PageState.Ready(sheet(held, labour = SheetLabour.Waiting("Loading bookings…", false))), onBack = {}) }
        onSheet("pay.sheet.signHeld").assertTextEquals("Loading bookings…")
        rule.onNodeWithTag("pay.sheet.sign").assertDoesNotExist()
    }

    @Test fun aSignedSheetShowsWhoSignedAndWhen() {
        rule.setContent { SheetContent(PageState.Ready(sheet(SheetSigning(true, SignOffer.Signed), managerSigned = true)), onBack = {}) }
        onSheet("pay.sheet.signedBy").assertTextEquals("Signed by Sam Self on 16 Dec 2026, 10:00")
        onSheet("pay.sheet.managerSigned").assertTextContains("Pat Lee", substring = true)
        rule.onNodeWithTag("pay.sheet.sign").assertDoesNotExist()
    }

    /** iOS: a self-signed person's sheet shows no line manager, nor one whose signature the changed bookings undid. */
    @Test fun aLineManagersOldSignatureIsNotShown() {
        val reopened = SheetLabour.Ready(emptyList(), SheetLabourTotals("£0.00", null, "£0.00", true, "£0.00", "£0.00"), emptyList(), mustSignAgain = true, reopened = true)
        var shown by mutableStateOf(sheet(open(again = true), managerSigned = true, labour = reopened))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}) }
        onSheet("pay.sheet.sign")
        rule.onNodeWithTag("pay.sheet.managerSigned").assertDoesNotExist()
        shown = sheet(SheetSigning(counterSigned = false, offer = SignOffer.Signed), managerSigned = true)
        onSheet("pay.sheet.signedBy")
        rule.onNodeWithTag("pay.sheet.managerSigned").assertDoesNotExist()
    }

    @Test fun thePageShowsWhatIsApprovedAndSignsOnlyWithADrawing() {
        val drawings = mutableListOf<String>()
        rule.setContent { SignTimesheetContent(page, "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi(), onBack = {}, onSign = { drawings += it }) }
        val figures = listOf("period" to "1–15 Dec 2026", "hours" to "£510.00", "priceWork" to "£5.00", "expenses" to "£7.00", "total" to "£522.00")
        for ((tag, words) in figures) {
            onPage("pay.sign.$tag")
            rule.onNode(hasText(words) and (hasTestTag("pay.sign.$tag") or hasAnyAncestor(hasTestTag("pay.sign.$tag"))), useUnmergedTree = true).assertExists()
        }
        rule.onNodeWithTag("pay.sign.changes").assertDoesNotExist()
        onPage("pay.sign.signingAs").assertTextEquals("Signing as Sam Self")
        onPage("pay.sign.statement").assertTextEquals("By signing you confirm these hours match the work you carried out.")
        onPage("pay.sign.confirm").assertTextContains("Confirm and send to line managers").assertIsNotEnabled()
        draw()
        onPage("pay.sign.confirm").assertIsEnabled().performClick()
        assertTrue("a base64 PNG", drawings.single().startsWith("iVBOR"))
        onPage("pay.sign.clear").performClick()
        onPage("pay.sign.confirm").assertIsNotEnabled()
        assertEquals(1, drawings.size)
    }

    @Test fun aSelfSignedPersonApprovesAndAFailureKeepsThePage() {
        var ui by mutableStateOf(SheetSignUi())
        rule.setContent { SignTimesheetContent(page, "1–15 Dec 2026", counterSigned = false, ui = ui, onBack = {}, onSign = {}) }
        onPage("pay.sign.confirm").assertTextContains("Confirm Signature and Approve")
        draw()
        ui = SheetSignUi("timesheet_sam_1", saving = true)
        onPage("pay.sign.confirm").assertTextContains("Saving…").assertIsNotEnabled()
        ui = SheetSignUi("timesheet_sam_1", message = "Connect to the internet to change this")
        onPage("pay.sign.message").assertTextEquals("Connect to the internet to change this")
        // The drawing is still there to try again with.
        onPage("pay.sign.confirm").assertIsEnabled()
    }

    /** Nobody signs figures they had not seen: when they move under the open page, the drawing goes. */
    @Test fun aDrawingIsForTheFiguresItWasMadeUnder() {
        var shown by mutableStateOf(page)
        rule.setContent { SignTimesheetContent(shown, "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi(), onBack = {}, onSign = {}) }
        draw()
        onPage("pay.sign.confirm").assertIsEnabled()
        shown = page.copy(total = "£762.00", labour = "£750.00")
        onPage("pay.sign.confirm").assertIsNotEnabled()
        draw()
        onPage("pay.sign.confirm").assertIsEnabled()
        shown = shown.copy(changes = changes)
        onPage("pay.sign.confirm").assertIsNotEnabled()
    }

    @Test fun theLineManagersChangesShowAFewUntilAllAreAskedFor() {
        rule.setContent { SignTimesheetContent(page.copy(changes = changes), "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi(), onBack = {}, onSign = {}) }
        onPage("pay.sign.changes")
        rule.onNodeWithText("4 bookings changed by Pat Lee").assertExists()
        rule.onNodeWithTag("pay.sign.changes.row.2").assertContentDescriptionEquals("Monday 3 December, J-3: times changed")
        rule.onNodeWithTag("pay.sign.changes.row.3").assertDoesNotExist()
        rule.onNodeWithTag("pay.sign.changes.showAll").assertHasClickAction().assertTextContains("Show all (4)").performClick()
        rule.onNodeWithTag("pay.sign.changes.row.3").assertExists()
        rule.onNodeWithTag("pay.sign.changes.showAll").assertTextContains("Show fewer")
    }

    /** The button opens the page over the sheet; once the sheet no longer offers signing, the page goes. */
    @Test fun thePageOpensOverTheSheetAndGoesWhenItIsSigned() {
        var signing by mutableStateOf(open())
        var isOpen by mutableStateOf(false)
        rule.setContent {
            SheetContent(PageState.Ready(sheet(signing)), onBack = {}, sign = SheetSignActions(open = isOpen, onOpen = { isOpen = it }))
        }
        rule.onNodeWithTag("pay.sign.page").assertDoesNotExist()
        onSheet("pay.sheet.sign").performClick()
        rule.onNodeWithTag("pay.sign.page").assertExists()
        signing = SheetSigning(true, SignOffer.Signed)
        rule.onNodeWithTag("pay.sign.page").assertDoesNotExist()
    }

    @Test fun theSheetsButtonStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet(open())), onBack = {}) }) { condition ->
            onSheet("pay.sheet.signNote").assertUsable()
            rule.assertTextsNotCut("pay.sheet.signNote")
            if (condition.dark) rule.onNodeWithTag("pay.sheet.signNote").assertStandsOutInDark()
            onSheet("pay.sheet.sign").assertUsable()
            rule.assertTextsNotCut("pay.sheet.sign")
        }
    }

    @Test fun thePageStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val mixed = changes.copy(rows = listOf(change(1), change(2, "red", "Removed"), change(3, "green", "Added"), change(4)))
        rule.showUnderEachCondition(content = {
            SignTimesheetContent(page.copy(changes = mixed), "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi("s", message = "Couldn't load the rules — try again"), onBack = {}, onSign = {})
        }) { condition ->
            for (tag in listOf("period", "hours", "priceWork", "expenses", "total", "changes.row.0", "changes.row.1", "changes.row.2", "signingAs", "statement", "message", "confirm")) {
                onPage("pay.sign.$tag").assertUsable()
                rule.assertTextsNotCut("pay.sign.$tag")
            }
            onPage("pay.sign.pad").assertUsable()
            if (condition.dark) for (tag in listOf("signingAs", "statement", "message")) onPage("pay.sign.$tag").assertStandsOutInDark()
        }
    }
}
