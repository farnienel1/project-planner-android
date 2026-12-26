package us.projectplanner.android.ui.pay

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.OwnSignRequest
import us.projectplanner.android.data.PayInputFailed
import us.projectplanner.android.data.SheetChangeRow
import us.projectplanner.android.data.SheetChanges
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetSigning
import us.projectplanner.android.data.SignOffer
import us.projectplanner.android.data.SignPage
import us.projectplanner.android.data.SignShown
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageRefresh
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
    )
    private val shown = SignShown(JsonObject(mapOf("managerNote" to JsonPrimitive("as opened"))), bookings = JsonArray(emptyList()))
    private val page = SignPage("Sam Self", "£510.00", "£5.00", "£7.00", "£522.00", changes = null, request = request, shown = shown)

    private fun change(n: Int, tone: String = "amber", chip: String = "Changed") =
        SheetChangeRow("Mon $n Dec", "J-$n · Station Rd", "07:30–16:00", "07:30–19:00", chip, tone, "Monday $n December, J-$n: times changed")

    private val changes = SheetChanges("Changed by your line manager", "4 bookings changed by Pat Lee", (1..4).map { change(it) }, 3, "Show all (4)")

    private fun sheet(signing: SheetSigning, managerSigned: Boolean = false, labour: SheetLabour = SheetLabour.Ready(
        emptyList(), SheetLabourTotals("£510.00", "£12.00", "£522.00", "Extras (price work & expenses)", "£5.00", "£7.00"), emptyList(), false,
    )) = SheetDetail(
        documentId = "timesheet_sam_1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = signing.offer == SignOffer.Signed, operativeSignedBy = "Sam Self", operativeSignedDayKey = "2026-12-16",
        managerSigned = managerSigned, managerSignedBy = "Pat Lee", managerSignedDayKey = "2026-12-17", payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, labour = labour,
        signing = signing, operativeSignedAtMs = 1797415200000.0, managerSignedAtMs = 1797501600000.0, timeZone = "Europe/London",
    )

    private fun open(again: Boolean = false, counterSigned: Boolean = true) = SheetSigning(counterSigned, SignOffer.Open(again, page, "Review and sign again".takeIf { again }))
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

    private fun held(failed: Boolean, pay: PayInputFailed? = null, signed: Boolean = false) = sheet(
        SheetSigning(true, if (signed) SignOffer.Signed else SignOffer.Held("The rulebook's words", failed)),
        labour = SheetLabour.Waiting("The rulebook's words", failed, pay),
    )

    /** iOS `PayInputsFailureBanner`: why there are no figures, over Retry, which shows its wait. */
    @Test fun aPayHistoryThatFailedHasARetry() {
        var asking by mutableStateOf(false)
        rule.setContent { SheetContent(PageState.Ready(held(failed = false, pay = PayInputFailed.HISTORY)), onBack = {}, refresh = PageRefresh(asking) { asking = true }) }
        val words = "Pay history could not be loaded, so pay cannot be worked out. Check your connection and tap Retry."
        onSheet("pay.sheet.labour.waiting").assertTextEquals(words)
        onSheet("pay.sheet.signHeld").assertTextEquals(words)
        onSheet("pay.sheet.retry").assertTextEquals("Retry").performClick()
        assertTrue(asking)
        onSheet("pay.sheet.retry").assertTextEquals("Loading…").assertIsNotEnabled()
    }

    /** iOS `SignedTimesheetCheckAvailability.unavailableMessage`; before it is signed, the rulebook's own words. */
    @Test fun aSignedSheetWhoseBookingsCannotBeCheckedSaysSoWithRetry() {
        var asked = 0
        var shown by mutableStateOf(held(failed = true, signed = true))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}, refresh = PageRefresh(false) { asked++ }) }
        onSheet("pay.sheet.labour.waiting").assertTextEquals("Can't check the bookings on this timesheet right now — you may be offline. Check your connection and tap Retry.")
        onSheet("pay.sheet.retry").performClick()
        assertEquals(1, asked)
        shown = held(failed = true)
        onSheet("pay.sheet.labour.waiting").assertTextEquals("The rulebook's words")
        onSheet("pay.sheet.retry").assertIsEnabled()
        // Still loading is not a failure: nothing to press.
        shown = held(failed = false)
        onSheet("pay.sheet.labour.waiting").assertTextEquals("The rulebook's words")
        rule.onNodeWithTag("pay.sheet.retry").assertDoesNotExist()
    }

    /** iOS `TimesheetPeriodLoadFailedView`: only the words and Retry, no blank sheet to sign or add to. */
    @Test fun aSheetThatCouldNotBeReadShowsOnlyRetry() {
        var asking by mutableStateOf(false)
        rule.setContent { SheetContent(PageState.Ready(sheet(open()).copy(unread = true)), onBack = {}, refresh = PageRefresh(asking) { asking = true }) }
        onSheet("pay.sheet.unread.words").assertTextEquals("Couldn't check older timesheets — try again.")
        for (tag in listOf("pay.sheet.status", "pay.sheet.awaitingOperative", "pay.sheet.labourCard", "pay.sheet.sign")) rule.onNodeWithTag(tag).assertDoesNotExist()
        onSheet("pay.sheet.unread.retry").performClick()
        assertTrue(asking)
        onSheet("pay.sheet.unread.loading").assertExists()
        rule.onNodeWithTag("pay.sheet.unread.retry").assertDoesNotExist()
    }

    @Test fun theFailedStatesStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var unread by mutableStateOf(false)
        rule.showUnderEachCondition(content = {
            SheetContent(PageState.Ready(held(failed = true, signed = true).copy(unread = unread)), onBack = {}, refresh = PageRefresh(false) {})
        }) { condition ->
            for ((page, words, button) in listOf(
                Triple(false, "pay.sheet.labour.waiting", "pay.sheet.retry"), Triple(true, "pay.sheet.unread.words", "pay.sheet.unread.retry"),
            )) {
                rule.runOnIdle { unread = page }
                onSheet(words).assertUsable()
                rule.assertTextsNotCut(words)
                if (condition.dark) rule.onNodeWithTag(words).assertStandsOutInDark()
                onSheet(button).assertUsable()
                rule.assertTextsNotCut(button)
            }
        }
    }

    @Test fun aSignedSheetShowsWhoSignedAndWhen() {
        rule.setContent { SheetContent(PageState.Ready(sheet(SheetSigning(true, SignOffer.Signed), managerSigned = true)), onBack = {}) }
        onSheet("pay.sheet.signedBy").assertTextEquals("Signed by Sam Self on 16 Dec 2026, 10:00")
        onSheet("pay.sheet.managerSigned").assertTextContains("Pat Lee", substring = true)
        rule.onNodeWithTag("pay.sheet.sign").assertDoesNotExist()
    }

    /** iOS: a self-signed person's sheet shows no line manager, nor one whose signature the changed bookings undid. */
    @Test fun aLineManagersOldSignatureIsNotShown() {
        val reopened = SheetLabour.Ready(emptyList(), SheetLabourTotals("£0.00", null, "£0.00", "Approved extras", "£0.00", "£0.00"), emptyList(), mustSignAgain = true, reopened = true)
        var shown by mutableStateOf(sheet(open(again = true), managerSigned = true, labour = reopened))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}) }
        onSheet("pay.sheet.sign")
        rule.onNodeWithTag("pay.sheet.managerSigned").assertDoesNotExist()
        shown = sheet(SheetSigning(counterSigned = false, offer = SignOffer.Signed), managerSigned = true)
        onSheet("pay.sheet.signedBy")
        rule.onNodeWithTag("pay.sheet.managerSigned").assertDoesNotExist()
    }

    /** RULEBOOK §8 (1.189.0): days without a rate are said before the signature and never hold it back. */
    @Test fun daysWithNoRateAreSaidBeforeSigning() {
        val note = "Rate not set for 2 days, so the total does not include them."
        val drawings = mutableListOf<String>()
        var shown by mutableStateOf(page.copy(rateNote = note))
        rule.setContent { SignTimesheetContent(shown, "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi(), onBack = {}, onSign = { drawings += it }) }
        onPage("pay.sign.rateNote")
        rule.onNode(hasText(note) and (hasTestTag("pay.sign.rateNote") or hasAnyAncestor(hasTestTag("pay.sign.rateNote"))), useUnmergedTree = true).assertExists()
        draw()
        onPage("pay.sign.confirm").assertIsEnabled().performClick()
        assertEquals(1, drawings.size)
        shown = page
        rule.onNodeWithTag("pay.sign.rateNote").assertDoesNotExist()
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

    /**
     * 1.167.0 (P601): the open page keeps the figures and the drawing whatever the sheet behind it loads, and hands over what
     * it showed with the bookings as they are now, for the save to compare. Opened again, it is the new figures' page.
     */
    @Test fun theOpenPageKeepsWhatItOpenedWith() {
        var signing by mutableStateOf(open())
        var isOpen by mutableStateOf(true)
        var message by mutableStateOf<String?>(null)
        val signed = mutableListOf<SignPage>()
        rule.setContent {
            SheetContent(PageState.Ready(sheet(signing)), onBack = {}, sign = SheetSignActions(
                ui = SheetSignUi("timesheet_sam_1", message = message), open = isOpen, onOpen = { isOpen = it }, onSign = { page, _ -> signed += page },
            ))
        }
        draw()
        val newer = page.copy(total = "£762.00", request = request.copy(endDayKey = "2026-12-16"), shown = shown.copy(sheet = JsonObject(mapOf("managerNote" to JsonPrimitive("newer")))))
        signing = SheetSigning(true, SignOffer.Open(false, newer))
        fun total(words: String) {
            onPage("pay.sign.total")
            rule.onNode(hasText(words) and hasAnyAncestor(hasTestTag("pay.sign.total")), useUnmergedTree = true).assertExists()
        }
        total("£522.00")
        onPage("pay.sign.confirm").assertIsEnabled().performClick()
        assertEquals(listOf(page.copy(request = newer.request)), signed)

        // Refused: the message on the sheet, the page and its drawing gone.
        isOpen = false
        message = "This timesheet changed after you opened it. Check the new figures, then sign."
        onSheet("pay.sheet.signMessage").assertTextEquals(message!!)
        rule.onNodeWithTag("pay.sign.page").assertDoesNotExist()
        onSheet("pay.sheet.sign").performClick()
        total("£762.00")
        onPage("pay.sign.confirm").assertIsNotEnabled()
        draw()
        onPage("pay.sign.confirm").performClick()
        assertEquals(newer, signed.last())
    }

    /** Their own price work or expense is still being saved: signing opens once that is answered. */
    @Test fun signingWaitsForTheirOwnSave() {
        var waiting by mutableStateOf(true)
        rule.setContent { SheetContent(PageState.Ready(sheet(open())), onBack = {}, sign = SheetSignActions(waiting = waiting)) }
        onSheet("pay.sheet.sign").assertIsNotEnabled()
        waiting = false
        onSheet("pay.sheet.sign").assertIsEnabled()
    }

    /** The page's own state only: when the figures move under the open page, the drawing goes and the person draws again. */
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

    /** Turning the phone (sideways is how people make room to sign) makes the page again: the drawing stays, for the same sheet, figures and bookings only. */
    @Test fun theDrawingStaysWhenThePhoneTurnsUnlessTheFiguresMoved() {
        val shownFirst = page.shown
        var shown = page
        val drawings = mutableListOf<String>()
        val tester = StateRestorationTester(rule)
        tester.setContent { SignTimesheetContent(shown, "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi(), onBack = {}, onSign = { drawings += it }) }
        draw()
        tester.emulateSavedInstanceStateRestore()
        onPage("pay.sign.confirm").assertIsEnabled().performClick()
        assertTrue("a base64 PNG", drawings.single().startsWith("iVBOR"))
        for (other in listOf(
            page.copy(total = "£762.00", labour = "£750.00"),
            page.copy(changes = changes),
            page.copy(request = request.copy(documentId = "timesheet_sam_2")),
            // The same totals, but not the same sheet, or not the same bookings.
            page.copy(shown = shownFirst.copy(sheet = JsonObject(mapOf("managerNote" to JsonPrimitive("another"))))),
            page.copy(shown = shownFirst.copy(bookings = JsonArray(listOf(JsonObject(mapOf("day" to JsonPrimitive("2026-12-02"))))))),
        )) {
            shown = other
            tester.emulateSavedInstanceStateRestore()
            onPage("pay.sign.confirm").assertIsNotEnabled()
            // The first figures again: what was drawn before the others is not given back either.
            shown = page
            tester.emulateSavedInstanceStateRestore()
            onPage("pay.sign.confirm").assertIsNotEnabled()
            draw()
            onPage("pay.sign.confirm").assertIsEnabled()
        }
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

    /** Losing signal: the page stays with the drawing, the reason and no confirm, and goes on where it was once the signal is back. */
    @Test fun losingSignalKeepsThePageAndItsDrawing() {
        val ready = PageState.Ready(sheet(open()))
        var state by mutableStateOf<PageState<SheetDetail>>(ready)
        var isOpen by mutableStateOf(true)
        val drawings = mutableListOf<String>()
        rule.setContent { SheetContent(state, onBack = {}, sign = SheetSignActions(open = isOpen, onOpen = { isOpen = it }, onSign = { _, drawing -> drawings += drawing })) }
        draw()
        onPage("pay.sign.confirm").assertIsEnabled()
        // The bookings wait for the server again.
        state = PageState.Ready(sheet(SheetSigning(true, SignOffer.Held("Loading bookings…", failed = false)), labour = SheetLabour.Waiting("Loading bookings…", false)))
        onPage("pay.sign.held").assertTextEquals("Loading bookings…")
        onPage("pay.sign.confirm").assertIsNotEnabled()
        // A sheet that was never saved loads again whole.
        state = PageState.Loading
        onPage("pay.sign.held").assertTextEquals("Loading…")
        onPage("pay.sign.confirm").assertIsNotEnabled()
        state = PageState.RulesUnavailable
        onPage("pay.sign.held").assertTextEquals("Couldn't load the rules — try again")
        state = ready
        onPage("pay.sign.confirm").assertIsEnabled().performClick()
        rule.onNodeWithTag("pay.sign.held").assertDoesNotExist()
        assertEquals(1, drawings.size)
    }

    /** As the iPhone's pad (`image(from:scale: UIScreen.main.scale)`), up to its sharpest screen, not one pixel a dp. */
    @Test fun theDrawingIsSavedAtTheScreensOwnScale() {
        val drawings = mutableListOf<String>()
        var density = 0f
        rule.setContent {
            density = LocalDensity.current.density
            SignTimesheetContent(page, "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi(), onBack = {}, onSign = { drawings += it })
        }
        val padDp = onPage("pay.sign.pad").fetchSemanticsNode().size.width / density
        draw()
        onPage("pay.sign.confirm").performClick()
        val png = Base64.decode(drawings.single(), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        // The stroke crosses 60% of the pad, and its round ends are 1.5 dp each side.
        assertEquals((padDp * 0.6f + 3f) * density.coerceIn(1f, 3f), png.width.toFloat(), 2f * density + 2f)
    }

    /** What is not known is not claimed; once the sheet shows as signed the question is answered. */
    @Test fun wordsAboutAnUnconfirmedSignatureGoOnceItShowsAsSigned() {
        val words = "It may already be saved."
        var signing by mutableStateOf(open())
        rule.setContent { SheetContent(PageState.Ready(sheet(signing)), onBack = {}, sign = SheetSignActions(ui = SheetSignUi("timesheet_sam_1", message = words, untilSigned = true))) }
        onSheet("pay.sheet.signMessage").assertTextEquals(words)
        signing = SheetSigning(true, SignOffer.Signed)
        onSheet("pay.sheet.signedBy")
        rule.onNodeWithTag("pay.sheet.signMessage").assertDoesNotExist()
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
            SignTimesheetContent(page.copy(changes = mixed, rateNote = "Rate not set for 2 days, so the total does not include them."), "1–15 Dec 2026", counterSigned = true, ui = SheetSignUi("s", message = "Couldn't load the rules — try again"), onBack = {}, onSign = {}, held = "Loading bookings…")
        }) { condition ->
            for (tag in listOf("period", "hours", "priceWork", "expenses", "total", "changes.row.0", "changes.row.1", "changes.row.2", "rateNote", "signingAs", "statement", "message", "held", "confirm")) {
                onPage("pay.sign.$tag").assertUsable()
                rule.assertTextsNotCut("pay.sign.$tag")
            }
            onPage("pay.sign.pad").assertUsable()
            if (condition.dark) for (tag in listOf("rateNote", "signingAs", "statement", "message", "held")) onPage("pay.sign.$tag").assertStandsOutInDark()
        }
    }

    /** Turning the phone while the signature is being saved: the answer still closes the page, and it can be opened again. */
    @Test fun theAnswerClosesThePageOnATurnedPhone() {
        var ui by mutableStateOf(SheetSignUi())
        val tester = StateRestorationTester(rule)
        tester.setContent {
            val open = rememberSignPageOpen("s1", ui)
            Text(if (open.value) "open" else "closed", Modifier.testTag("page").clickable { ui = ui.opened("s1"); open.value = true })
        }
        rule.onNodeWithTag("page").assertTextEquals("closed").performClick()
        ui = SheetSignUi("s1", saving = true)
        rule.onNodeWithTag("page").assertTextEquals("open")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("page").assertTextEquals("open")
        ui = SheetSignUi("s1", message = "Check the new figures", closesPage = true)
        rule.onNodeWithTag("page").assertTextEquals("closed").performClick()
        rule.onNodeWithTag("page").assertTextEquals("open")
    }
}
