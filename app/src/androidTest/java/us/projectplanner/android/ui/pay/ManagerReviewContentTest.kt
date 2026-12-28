package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.BookingChanges
import us.projectplanner.android.data.BookingRemoval
import us.projectplanner.android.data.EarlierVersion
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerCancelChanges
import us.projectplanner.android.data.ManagerCards
import us.projectplanner.android.data.ManagerCorrection
import us.projectplanner.android.data.ManagerDraftRevision
import us.projectplanner.android.data.ManagerLabourLine
import us.projectplanner.android.data.ManagerLateExtra
import us.projectplanner.android.data.ManagerSheet
import us.projectplanner.android.data.ManagerSheetRequest
import us.projectplanner.android.data.ManagerSignOff
import us.projectplanner.android.data.ManagerTotals
import us.projectplanner.android.data.ManagerWait
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.OwnSheetStatus
import us.projectplanner.android.data.PayInputFailed
import us.projectplanner.android.data.ReviewLeave
import us.projectplanner.android.data.SheetChangeRow
import us.projectplanner.android.data.SheetChanges
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetLeaveLine
import us.projectplanner.android.data.SheetNotice
import us.projectplanner.android.data.SheetReview
import us.projectplanner.android.data.SheetReviewer
import us.projectplanner.android.data.making
import us.projectplanner.android.rulebook.ReviewBookingWarning
import us.projectplanner.android.rulebook.ReviewedBooking
import us.projectplanner.android.rulebook.RevisionDraft
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * Review Timesheet for a line manager (A67, iOS `OperativeTimesheetReviewView`): the labour lines and figures, ✓ on a line,
 * the late extras, "Sign off & finalise" and the Sign Off page, and the phone conditions check.
 */
@RunWith(AndroidJUnit4::class)
class ManagerReviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val who = SheetReviewer(reviewer = true, subjectSelfSigned = false)
    private val request = ManagerSheetRequest(
        "timesheet_ollie_1", "ollie", listOf("ollie"), "2026-11-30", "2026-12-06",
        OwnLabourInputs(
            person = JsonObject(emptyMap()), payProfile = null, aliasUserIds = null, roster = emptyList(), bookings = emptyList(), managerSiteBookings = emptyList(),
            operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()), bookingsLoaded = true,
            bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
        ),
        who, shown = JsonObject(mapOf("operativeSignedAt" to JsonPrimitive("2026-12-07T09:00:00.000Z"))),
    )
    private val monday = ManagerLabourLine(
        "op-b1-normal", "2026-11-30", "J-1 · Station Road refurbishment", "Full day 07:30–16:00", "", overlapping = false, removed = false, decision = "",
        amount = "£255.00", amountWas = null, canApprove = true, canRemoveBooking = true, canEditBooking = true,
    )
    private val overtime = monday.copy(
        id = "op-b1-ot", title = "J-1 · Station Road refurbishment (Overtime)", times = "16:00–19:00", calculation = "6.5h × 2 − 0.5h break = 12.5h", overlapping = true,
        removed = true, decision = "declined", amount = "£0.00", amountWas = "£191.25",
    )
    private val tolls = ManagerLateExtra(
        SheetEntry("l1", "Tolls", "", "2026-12-04", "£9.00", "pending", kind = "expense", jobNumber = "J-1", editAmount = 9.0, editAmountText = "£9.00"),
        reviewable = true, label = null,
    )
    private val wall = ManagerLateExtra(
        SheetEntry("l2", "Extra wall", "", "2026-12-05", "£100.00", "declined", kind = "priceWork", jobNumber = "J-2", agreedManagerName = "Mia"),
        reviewable = false, label = "Can't be reviewed — same reference as a signed item",
    )
    private val open = ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false)
    private val managed = ManagerSheet(
        wait = null, lines = listOf(monday, overtime),
        totals = ManagerTotals(5, "42.50", "£1,275.00", "£191.25", "£1,466.25", "£100.00", "£12.50", "£1,578.75", 0),
        notices = listOf(SheetNotice("overlap", "Two bookings overlap. Both are paid.")), canReview = true, lateExtras = emptyList(), lateExtrasNote = null,
        signOff = open, signerName = "Pat Lee", currency = "GBP", request = request, changes = BookingChanges.OPEN,
    )
    private val parking = SheetEntry(
        "e1", "Parking", "NCP", "2026-12-05", "£12.50", "approved", kind = "expense", jobNumber = "J-1", decidedAmount = "£12.50", editAmount = 12.5, editAmountText = "£12.50",
    )

    private fun sheet(managed: ManagerSheet = this.managed, managerSigned: Boolean = false) = SheetDetail(
        documentId = "timesheet_ollie_1", personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = true, operativeSignedBy = "Ollie Op", operativeSignedDayKey = "2026-12-07",
        managerSigned = managerSigned, managerSignedBy = if (managerSigned) "Pat Lee" else "", managerSignedDayKey = if (managerSigned) "2026-12-08" else null, payVisible = true,
        priceWork = emptyList(), expenses = listOf(parking), labourTotal = null, extrasTotal = null, total = null, managerNote = "Two sites on Monday",
        review = SheetReview(who, canDecide = managed.canReview, heldForBookingCheck = false), currencySymbol = "£", manager = managed,
    )

    private val saves = mutableListOf<Pair<String, ManagerAction>>()

    private var ui by mutableStateOf(SheetReviewUi())
    private lateinit var reviewOpen: ReviewOpen

    /** The page with what is open over it as the app keeps it; [onSave] answers with the state the view model leaves. */
    @Composable
    private fun Page(sheet: SheetDetail, onSave: (ManagerSheetRequest, String) -> SheetReviewUi) {
        reviewOpen = rememberReviewOpen("timesheet_ollie_1", ui)
        var editing by reviewOpen.editing
        var signOpen by reviewOpen.signOpen
        var makingOn by reviewOpen.makingOn
        SheetContent(PageState.Ready(sheet).making(makingOn), onBack = {}, review = SheetReviewActions(ui = ui), manager = ManagerReviewActions(
            editing = editing, onEditing = { if (it != null) ui = ui.opened("timesheet_ollie_1"); editing = it },
            signOpen = signOpen, onSignOpen = { if (it) ui = ui.opened("timesheet_ollie_1"); signOpen = it },
            onSave = { request, key, action -> saves += key to action; ui = onSave(request, key) },
            onMakeChanges = { if (it != null) ui = ui.opened("timesheet_ollie_1"); makingOn = it },
            onCancelChanges = { ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = CANCEL_KEY) },
        ))
    }

    /** What a save of [key] leaves that closes what it was pressed in. */
    private fun closed(key: String, message: String? = null) = SheetReviewUi(documentId = "timesheet_ollie_1", message = message, entryKey = key, closed = key)

    private fun show(sheet: SheetDetail, ui: SheetReviewUi = SheetReviewUi()) = rule.setContent {
        SheetContent(PageState.Ready(sheet), onBack = {}, review = SheetReviewActions(ui = ui), manager = ManagerReviewActions(onSave = { _, key, action -> saves += key to action }))
    }

    private fun onSheet(tag: String) = rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun onSign(tag: String) = rule.onNodeWithTag("pay.managerSign.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun draw() = onSign("pay.sign.pad").performTouchInput { swipe(Offset(width * 0.2f, height * 0.5f), Offset(width * 0.8f, height * 0.4f)) }
    private fun words(tag: String, text: String) = rule.onNode(hasText(text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true).assertExists()

    @Test fun theLabourLinesAndFiguresShowWhatTheSignatureWillPay() {
        show(sheet())
        onSheet("pay.manager.line.op-b1-normal")
        words("pay.manager.line.op-b1-normal", "J-1 · Station Road refurbishment")
        words("pay.manager.line.op-b1-normal", "Full day 07:30–16:00")
        words("pay.manager.line.op-b1-normal", "£255.00")
        rule.onNodeWithTag("pay.manager.line.op-b1-normal.was").assertDoesNotExist()
        onSheet("pay.manager.line.op-b1-ot")
        words("pay.manager.line.op-b1-ot", "6.5h × 2 − 0.5h break = 12.5h")
        words("pay.manager.line.op-b1-ot", "£0.00")
        words("pay.manager.line.op-b1-ot", "£191.25")
        for ((tag, figures) in listOf(
            "hours" to listOf("Hours · 5 shifts (42.50h)", "£1,275.00"), "overtime" to listOf("Overtime", "£191.25"), "priceWork" to listOf("Price work · 0", "£100.00"),
            "expenses" to listOf("Expenses · 1", "£12.50"), "total" to listOf("Total", "£1,578.75"),
        )) {
            onSheet("pay.manager.$tag")
            figures.forEach { words("pay.manager.$tag", it) }
        }
        onSheet("pay.sheet.note")
        words("pay.sheet.note", "Two sites on Monday")
        onSheet("pay.review.expenses.e1")
        rule.onNodeWithTag("pay.sheet.labourNotShown").assertDoesNotExist()
        rule.onNodeWithTag("pay.review.heldForBookingCheck").assertDoesNotExist()
    }

    /** A signed copy without its labour is saved built again once per visit (web and iOS), never under an open box or another save. */
    @Test fun aFrozenSignedCopyIsBuiltAgainOncePerVisit() {
        val asked = mutableListOf<String>()
        var doc by mutableStateOf("timesheet_ollie_1")
        var needed by mutableStateOf(false)
        var idle by mutableStateOf(false)
        val restoration = StateRestorationTester(rule)
        restoration.setContent { RebuildSignedCopyOnce(doc, needed, idle) { asked += doc } }
        rule.runOnIdle { needed = true }
        rule.runOnIdle { assertEquals("something is open", emptyList<String>(), asked) }
        rule.runOnIdle { idle = true }
        rule.runOnIdle { assertEquals(listOf("timesheet_ollie_1"), asked) }
        // Its own save makes the page busy and idle again; then the phone is turned.
        rule.runOnIdle { idle = false }
        rule.runOnIdle { idle = true }
        restoration.emulateSavedInstanceStateRestore()
        rule.runOnIdle { assertEquals("once per visit", listOf("timesheet_ollie_1"), asked) }
        rule.runOnIdle { doc = "timesheet_ollie_2" }
        rule.runOnIdle { assertEquals(listOf("timesheet_ollie_1", "timesheet_ollie_2"), asked) }
    }

    @Test fun aTickApprovesThatLine() {
        show(sheet())
        onSheet("pay.manager.line.op-b1-normal.approve").assertIsEnabled().performClick()
        assertEquals(listOf<Pair<String, ManagerAction>>("line:op-b1-normal" to ManagerAction.ApproveLine("op-b1-normal")), saves)
    }

    /** ✕ asks the rulebook's question first; "Go back" changes nothing; what came of it is told once. */
    @Test fun aCrossAsksBeforeTheBookingIsRemoved() {
        var removal by mutableStateOf(BookingRemovalUi())
        val asked = mutableListOf<ManagerLabourLine>()
        var removed = 0
        rule.setContent {
            SheetContent(PageState.Ready(sheet()), onBack = {}, manager = ManagerReviewActions(
                removal = removal, onAskRemoval = { from, line -> assertEquals(request, from); asked += line }, onRemove = { removed++ }, onCloseRemoval = { removal = BookingRemovalUi() },
            ))
        }
        onSheet("pay.manager.line.op-b1-normal.remove").assertIsEnabled().performClick()
        assertEquals(listOf(monday), asked)
        rule.onNodeWithTag("pay.manager.removeBooking").assertDoesNotExist()

        rule.runOnIdle { removal = BookingRemovalUi(request = request, removal = bookingRemoval) }
        for (text in listOf("Remove this booking?", "Mon 30 Nov · J-1", "This deletes the booking from the schedule.", "This cannot be undone. A manager can book it again.")) rule.onNodeWithText(text).assertExists()
        rule.onNodeWithTag("pay.manager.removeBooking.cancel").assertTextContains("Go back").performClick()
        rule.onNodeWithTag("pay.manager.removeBooking").assertDoesNotExist()
        assertEquals(0, removed)

        rule.runOnIdle { removal = BookingRemovalUi(request = request, removal = bookingRemoval) }
        rule.onNodeWithTag("pay.manager.removeBooking.confirm").assertTextContains("Remove booking").performClick()
        assertEquals(1, removed)
        rule.runOnIdle { removal = BookingRemovalUi(notice = "Booking updated.") }
        rule.onNodeWithText("Booking updated.").assertExists()
        rule.onNodeWithTag("pay.manager.bookingNotice.ok").performClick()
        rule.onNodeWithTag("pay.manager.bookingNotice").assertDoesNotExist()
    }

    /** A line with no booking of its own (`removeBooking` false) has no ✕. */
    @Test fun aLineThatNamesNoBookingHasNoCross() {
        show(sheet(managed.copy(lines = listOf(monday.copy(canRemoveBooking = false)))))
        onSheet("pay.manager.line.op-b1-normal.approve")
        rule.onNodeWithTag("pay.manager.line.op-b1-normal.remove").assertDoesNotExist()
    }

    /** ⚙ opens that line's hours; a line with no booking of its own has none. */
    @Test fun aCogOpensTheHoursOfThatLinesBooking() {
        val asked = mutableListOf<ManagerLabourLine>()
        rule.setContent {
            SheetContent(
                PageState.Ready(sheet(managed.copy(lines = listOf(monday, overtime.copy(canEditBooking = false))))), onBack = {},
                manager = ManagerReviewActions(onEditHours = { from, line -> assertEquals(request, from); asked += line }),
            )
        }
        onSheet("pay.manager.line.op-b1-normal.edit").assertIsEnabled().performClick()
        assertEquals(listOf(monday), asked)
        onSheet("pay.manager.line.op-b1-ot.remove")
        rule.onNodeWithTag("pay.manager.line.op-b1-ot.edit").assertDoesNotExist()
    }

    private val signedOff = managed.copy(
        lines = listOf(monday.copy(canApprove = false)), canReview = false, signOff = ManagerSignOff.Done, changes = BookingChanges.AFTER_MAKE_CHANGES,
        correction = ManagerCorrection(
            label = "Correct this timesheet", action = "makeChanges", stopLabel = "Stop making changes", signedOff = "2026-12-08T09:00:00.000Z",
            help = "Change or remove bookings, price work or expenses on this timesheet with ⚙ and ✕, then sign it off again. The person does not sign again; they are told it was changed and signed off.",
            activeNote = "Making changes: use ⚙ to change a booking, price work or expense, or ✕ to remove it. The timesheet stays signed off until you change something; then sign it off again.",
        ),
    )

    /** RULEBOOK §8 1.76.0: nothing may be pressed on a signed-off sheet until Make changes; then ✕ and ⚙, never ✓. */
    @Test fun makeChangesOpensASignedOffSheetAndStopClosesIt() {
        var making by mutableStateOf<String?>(null)
        rule.setContent {
            SheetContent(PageState.Ready(sheet(signedOff.making(making), managerSigned = true)), onBack = {}, manager = ManagerReviewActions(onMakeChanges = { making = it }))
        }
        onSheet("pay.manager.line.op-b1-normal")
        for (button in listOf("approve", "remove", "edit")) rule.onNodeWithTag("pay.manager.line.op-b1-normal.$button").assertDoesNotExist()
        rule.onNodeWithTag("pay.review.expenses.e1.edit").assertDoesNotExist()
        // While it can be corrected, "Signed off. Once exported…" is not said, as on the iPhone.
        onSheet("pay.review.signedOff")
        rule.onNodeWithTag("pay.review.signedOffNote").assertDoesNotExist()
        onSheet("pay.manager.correct.help").assertTextContains("sign it off again", substring = true)
        onSheet("pay.manager.correct.button").assertTextContains("Correct this timesheet").performClick()
        assertEquals("2026-12-08T09:00:00.000Z", making)

        onSheet("pay.manager.correct.active").assertTextContains("Making changes", substring = true)
        onSheet("pay.manager.line.op-b1-normal.edit").assertIsEnabled()
        onSheet("pay.manager.line.op-b1-normal.remove").assertIsEnabled()
        rule.onNodeWithTag("pay.manager.line.op-b1-normal.approve").assertDoesNotExist()
        onSheet("pay.review.expenses.e1.decline").assertIsEnabled()
        onSheet("pay.review.expenses.e1.edit").assertIsEnabled()
        rule.onNodeWithTag("pay.review.expenses.e1.approve").assertDoesNotExist()
        onSheet("pay.manager.correct.stop").assertTextContains("Stop making changes").performClick()
        assertEquals(null, making)
        rule.onNodeWithTag("pay.manager.line.op-b1-normal.edit").assertDoesNotExist()
    }

    /** A sheet that cannot be corrected here says why, and has no button. */
    @Test fun anOldSignedSheetSaysWhyItCannotBeCorrectedHere() {
        show(sheet(signedOff.copy(changes = BookingChanges.NONE, correction = signedOff.correction!!.copy(action = null, help = "This timesheet was signed before 14 Nov.")), managerSigned = true))
        onSheet("pay.manager.correct.label").assertTextEquals("Correct this timesheet")
        onSheet("pay.manager.correct.help").assertTextEquals("This timesheet was signed before 14 Nov.")
        rule.onNodeWithTag("pay.manager.correct.button").assertDoesNotExist()
        onSheet("pay.review.signedOff")
        rule.onNodeWithTag("pay.review.signedOffNote").assertDoesNotExist()
    }

    /** iOS and web: a person who signs for themselves has no line manager's signature part; everybody else has. */
    @Test fun aSelfSignedPersonsSheetHasNoLineManagersSignature() {
        var self by mutableStateOf(true)
        rule.setContent {
            val page = sheet(managed.copy(signOff = ManagerSignOff.None))
            SheetContent(PageState.Ready(page.copy(review = page.review!!.copy(who = who.copy(subjectSelfSigned = self)))), onBack = {})
        }
        onSheet("pay.review.signatures")
        rule.onNodeWithTag("pay.review.managerSignatureBox").assertDoesNotExist()
        rule.runOnIdle { self = false }
        onSheet("pay.review.managerSignatureBox").assertExists()
    }

    private val cancelling = managed.copy(cancelChanges = ManagerCancelChanges("Cancel changes", "Cancel the 2 changes you made? Bookings go back to how they were."))

    /** RULEBOOK §8 1.90.0: Cancel changes asks first. */
    @Test fun cancelChangesAsksFirst() {
        val cancelled = mutableListOf<ManagerSheetRequest>()
        var ui by mutableStateOf(SheetReviewUi())
        rule.setContent { SheetContent(PageState.Ready(sheet(cancelling)), onBack = {}, review = SheetReviewActions(ui = ui), manager = ManagerReviewActions(onCancelChanges = { cancelled += it })) }
        onSheet("pay.manager.cancelChanges").assertIsEnabled().performClick()
        rule.onNodeWithText("Cancel the 2 changes you made?", substring = true).assertExists()
        rule.onNodeWithTag("pay.manager.cancelChanges.keep").performClick()
        rule.onNodeWithTag("pay.manager.cancelChanges.ask").assertDoesNotExist()
        assertTrue(cancelled.isEmpty())
        onSheet("pay.manager.cancelChanges").performClick()
        rule.onNodeWithTag("pay.manager.cancelChanges.confirm").performClick()
        assertEquals(listOf(request), cancelled)
        rule.runOnIdle { ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = CANCEL_KEY) }
        onSheet("pay.manager.cancelChanges").assertIsNotEnabled()
        onSheet("pay.manager.cancelChanges.saving").assertTextEquals("Saving…")
    }

    /** Turned, the phone is too short to show the end of the page. Failed before: the question went, and came up later on scrolling down. */
    @Test fun cancelChangesStaysAskedOnATurnedPhone() {
        val cancelled = mutableListOf<ManagerSheetRequest>()
        val long = managed.copy(lines = List(12) { monday.copy(id = "op-b$it-normal") }, cancelChanges = cancelling.cancelChanges)
        var tall by mutableStateOf(true)
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            Box(if (tall) Modifier else Modifier.requiredHeight(300.dp)) { SheetContent(PageState.Ready(sheet(long)), onBack = {}, manager = ManagerReviewActions(onCancelChanges = { cancelled += it })) }
        }
        onSheet("pay.manager.cancelChanges").performClick()
        rule.runOnIdle { tall = false }
        restoration.emulateSavedInstanceStateRestore()
        // At its top again, the button is not drawn.
        rule.onNodeWithTag("pay.sheet.page").performScrollToIndex(0)
        rule.onNodeWithTag("pay.manager.cancelChanges").assertDoesNotExist()
        rule.onNodeWithTag("pay.manager.cancelChanges.ask").assertIsDisplayed()
        rule.onNodeWithTag("pay.manager.cancelChanges.confirm").performClick()
        assertEquals(listOf(request), cancelled)
        onSheet("pay.manager.cancelChanges")
        rule.onNodeWithTag("pay.manager.cancelChanges.ask").assertDoesNotExist()
    }

    /** The sheet is read again under the question: it stays, and waits as the ⚙ box does. Nothing left to cancel closes it for good. */
    @Test fun cancelChangesWaitsWhileTheSheetIsReadAgain() {
        val waiting = managed.copy(wait = ManagerWait("Loading bookings…", false), lines = emptyList(), totals = null, notices = emptyList())
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(sheet(cancelling)))
        rule.setContent { SheetContent(state, onBack = {}) }
        onSheet("pay.manager.cancelChanges").performClick()
        rule.onNodeWithTag("pay.manager.cancelChanges.confirm").assertIsEnabled()
        for (reading in listOf(PageState.Loading, PageState.Ready(sheet(waiting)))) {
            rule.runOnIdle { state = reading }
            rule.onNodeWithText("Cancel the 2 changes you made?", substring = true).assertIsDisplayed()
            rule.onNodeWithTag("pay.manager.cancelChanges.confirm").assertIsNotEnabled()
        }
        rule.onNodeWithTag("pay.manager.cancelChanges.held").assertTextEquals("Loading bookings…")
        rule.runOnIdle { state = PageState.Ready(sheet(cancelling)) }
        rule.onNodeWithTag("pay.manager.cancelChanges.held").assertDoesNotExist()
        rule.onNodeWithTag("pay.manager.cancelChanges.confirm").assertIsEnabled()

        rule.runOnIdle { state = PageState.Ready(sheet(managed)) }
        rule.onNodeWithTag("pay.manager.cancelChanges.ask").assertDoesNotExist()
        rule.runOnIdle { state = PageState.Ready(sheet(cancelling)) }
        onSheet("pay.manager.cancelChanges").assertIsEnabled()
        rule.onNodeWithTag("pay.manager.cancelChanges.ask").assertDoesNotExist()
    }

    /** iOS `reviewSignOffSection`: while changes are made, what is on, Stop and then Cancel changes stand at the end, not at the top. */
    @Test fun whatIsOnWhileMakingChangesStandsUnderSignedOff() {
        val shown = signedOff.copy(cancelChanges = cancelling.cancelChanges, cards = cards)
        var making by mutableStateOf<String?>(null)
        rule.setContent { SheetContent(PageState.Ready(sheet(shown.making(making), managerSigned = true)), onBack = {}) }
        onSheet("pay.manager.correct.button")
        rule.onNode(hasTestTag("pay.manager.correct") and hasAnyAncestor(hasTestTag("pay.sheet.topCard")), useUnmergedTree = true).assertExists()
        making = shown.correction!!.signedOff
        rule.waitForIdle()
        onSheet("pay.sheet.topCard")
        rule.onNodeWithTag("pay.manager.correct", useUnmergedTree = true).assertDoesNotExist()
        onSheet("pay.manager.cancelChanges")
        val order = listOf("pay.review.signedOff", "pay.manager.correct.active", "pay.manager.correct.stop", "pay.manager.cancelChanges")
            .map { rule.onNodeWithTag(it, useUnmergedTree = true).getUnclippedBoundsInRoot() }
        order.zipWithNext { above, under -> assertTrue("$above is not over $under", under.top >= above.bottom - 0.6.dp) }
    }

    /** Known issue 858: the phone is turned while Cancel changes runs. The answer ends Make changes on the new screen too; pressed again, it stays on. */
    @Test fun cancelChangesAnsweredOnATurnedPhoneEndsMakeChanges() {
        val changed = sheet(signedOff.copy(cancelChanges = cancelling.cancelChanges), managerSigned = true)
        val restoration = StateRestorationTester(rule)
        restoration.setContent { Page(changed) { _, key -> closed(key) } }
        onSheet("pay.manager.correct.button").performClick()
        onSheet("pay.manager.cancelChanges").performClick()
        rule.onNodeWithTag("pay.manager.cancelChanges.confirm").performClick()
        onSheet("pay.manager.cancelChanges.saving").assertTextEquals("Saving…")

        restoration.emulateSavedInstanceStateRestore()
        onSheet("pay.manager.correct.stop").assertIsNotEnabled()
        rule.runOnIdle { ui = SheetReviewUi(documentId = "timesheet_ollie_1", closed = CANCEL_KEY) }
        onSheet("pay.manager.correct.button").assertIsEnabled()
        rule.onNodeWithTag("pay.manager.correct.stop").assertDoesNotExist()

        onSheet("pay.manager.correct.button").performClick()
        restoration.emulateSavedInstanceStateRestore()
        onSheet("pay.manager.correct.stop").assertIsEnabled()
    }

    /** RULEBOOK §8 1.167.0: declined, then changed by its owner. It pays nothing, and neither ✓ nor ✕ is chosen. */
    @Test fun anEntryChangedSinceItWasDeclinedSaysItWaits() {
        val waiting = parking.copy(decision = "pending", decidedAmount = "£0.00", declinedWaiting = "Declined, changed since, waiting for review")
        show(sheet().copy(expenses = listOf(waiting)))
        onSheet("pay.review.expenses.e1.waiting").assertTextEquals("Declined, changed since, waiting for review")
        onSheet("pay.review.expenses.e1.amount").assertTextEquals("£12.50")
        for (button in listOf("approve", "decline", "edit")) onSheet("pay.review.expenses.e1.$button").assertIsEnabled()
    }

    @Test fun theCorrectionCardHoldsUnderEachPhoneCondition() {
        val shown = signedOff.copy(cancelChanges = cancelling.cancelChanges, cards = cards)
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet(shown.making(shown.correction!!.signedOff), managerSigned = true)), onBack = {}) }) { condition ->
            onSheet("pay.manager.line.op-b1-normal.edit").assertUsable()
            onSheet("pay.manager.correct.active")
            rule.assertTextsNotCut("pay.manager.making")
            onSheet("pay.manager.correct.stop").assertUsable()
            onSheet("pay.manager.cancelChanges").assertUsable()
            if (condition.dark) {
                onSheet("pay.manager.correct.stop")
                rule.onNode(hasText("Stop making changes"), useUnmergedTree = true).assertStandsOutInDark()
            }
        }
    }

    /** iOS `ClaimEvidenceLinks`: the files under an entry and a late extra, to open before deciding. */
    @Test fun theEvidenceOfAnEntryOpensFromUnderIt() {
        val ticket = Json.parseToJsonElement("""{"name":"Parking ticket","path":"p/1.jpg","kind":"photo"}""").jsonObject
        val audit = Json.parseToJsonElement("""{"name":"Wall audit","path":"p/2.pdf","kind":"personalSiteAudit"}""").jsonObject
        val late = listOf(tolls.copy(entry = tolls.entry.copy(evidence = listOf(audit))), wall.copy(entry = wall.entry.copy(legacyReceipt = "Older receipt, not stored")))
        show(sheet(managed.copy(lateExtras = late)).copy(expenses = listOf(parking.copy(evidence = listOf(ticket)))))
        onSheet("pay.review.expenses.e1.file.0").assertTextEquals("Parking ticket").assertHasClickAction()
        onSheet("pay.manager.late.0.file.0").assertTextContains("Wall audit", substring = true).assertHasClickAction()
        onSheet("pay.manager.late.1.legacyReceipt").assertTextEquals("Older receipt, not stored")
    }

    private val drafted = managed.copy(
        draft = ManagerDraftRevision(
            RevisionDraft(bookingEdits = 1, canSend = true, sendLabel = "Save changes and send timesheet to Ollie", help = "Sends REV 1 to Ollie to review and sign. You sign it off after.", cancelLabel = "Cancel revision"),
            question = "Cancel REV 1? The revision is deleted and nothing is sent.", previousId = "timesheet_ollie_0",
        ),
    )

    /** RULEBOOK §8 1.77.0: an exported sheet is corrected in a revision, which the same button makes. */
    @Test fun anExportedSheetIsCorrectedInARevision() {
        val created = mutableListOf<ManagerSheetRequest>()
        var ui by mutableStateOf(SheetReviewUi())
        val exported = signedOff.copy(changes = BookingChanges.NONE, correction = signedOff.correction!!.copy(action = "createRevision", help = "This creates REV 1 as a draft."))
        rule.setContent {
            SheetContent(PageState.Ready(sheet(exported, managerSigned = true)), onBack = {}, review = SheetReviewActions(ui = ui), manager = ManagerReviewActions(onCreateRevision = { created += it }))
        }
        onSheet("pay.manager.correct.help").assertTextEquals("This creates REV 1 as a draft.")
        onSheet("pay.manager.correct.button").assertTextContains("Correct this timesheet").performClick()
        assertEquals(listOf(request), created)
        rule.runOnIdle { ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = REVISION_KEY) }
        onSheet("pay.manager.correct.button").assertIsNotEnabled()
        onSheet("pay.manager.correct.saving").assertTextEquals("Saving…")
    }

    /**
     * The phone is turned while "Correct this timesheet" (or "Cancel revision") runs: the version it gives takes the page's place on
     * the new screen. Failed before: it was opened on the pages of the old one. A page that was left opens nothing.
     */
    @Test fun aNewVersionTakesThePagesPlaceOnATurnedPhone() {
        var version by mutableStateOf<VersionToOpen?>(null)
        lateinit var nav: Navigator
        val tester = StateRestorationTester(rule)
        tester.setContent {
            PageHost(selectTab = {}, tabs = {}, always = { nav = LocalNavigator.current }, page = { page ->
                OpensVersion(page, version, onOpened = { version = null })
                Text(page.arg("doc").orEmpty(), Modifier.testTag("doc"))
            })
        }
        fun visit(): String = rule.runOnIdle {
            nav.open(Routes.TIMESHEET, "doc" to "exported", "person" to "ollie")
            nav.top!!.visit
        }
        val asked = visit()
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { version = VersionToOpen(asked, "revision") }
        rule.onNodeWithTag("doc").assertTextEquals("revision")
        rule.runOnIdle { assertEquals(Triple(1, "ollie", null), Triple(nav.depth, nav.top?.arg("person"), version)) }

        val left = visit()
        rule.runOnIdle { nav.back() }
        visit()
        rule.runOnIdle { version = VersionToOpen(left, "revision") }
        rule.onNodeWithTag("doc").assertTextEquals("exported")
    }

    /** RULEBOOK §8 1.90.0, 1.98.0: a draft is sent once something differs, and cancelled after a question. */
    @Test fun aDraftRevisionIsSentOrCancelledAfterAQuestion() {
        val sent = mutableListOf<ManagerSheetRequest>()
        val cancelled = mutableListOf<Pair<ManagerSheetRequest, String>>()
        var shown by mutableStateOf(drafted.copy(draft = drafted.draft!!.run { copy(draft = draft.copy(canSend = false, help = "Change a booking first.")) }))
        rule.setContent {
            SheetContent(PageState.Ready(sheet(shown)), onBack = {}, manager = ManagerReviewActions(onSendRevision = { sent += it }, onCancelRevision = { from, previous -> cancelled += from to previous }))
        }
        onSheet("pay.manager.revision.send").assertIsNotEnabled()
        onSheet("pay.manager.revision.help").assertTextEquals("Change a booking first.")
        rule.runOnIdle { shown = drafted }
        onSheet("pay.manager.revision.send").assertTextContains("Save changes and send timesheet to Ollie").assertIsEnabled().performClick()
        assertEquals(listOf(request), sent)

        onSheet("pay.manager.revision.cancel").performClick()
        rule.onNodeWithText("Cancel REV 1? The revision is deleted and nothing is sent.").assertExists()
        rule.onNodeWithTag("pay.manager.revision.cancel.keep").performClick()
        rule.onNodeWithTag("pay.manager.revision.cancel.ask").assertDoesNotExist()
        assertTrue(cancelled.isEmpty())
        onSheet("pay.manager.revision.cancel").performClick()
        rule.onNodeWithTag("pay.manager.revision.cancel.confirm").performClick()
        assertEquals(listOf(request to "timesheet_ollie_0"), cancelled)
    }

    /** As Cancel changes: the question is the page's, so it stays while the draft is read again or is scrolled out of sight. */
    @Test fun cancelRevisionStaysAskedWhileTheDraftIsReadAgain() {
        val cancelled = mutableListOf<String>()
        val long = sheet(drafted.copy(lines = List(12) { monday.copy(id = "op-b$it-normal") }))
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(long))
        rule.setContent { SheetContent(state, onBack = {}, manager = ManagerReviewActions(onCancelRevision = { _, previous -> cancelled += previous })) }
        onSheet("pay.manager.revision.cancel").performClick()
        rule.runOnIdle { state = PageState.Loading }
        rule.onNodeWithTag("pay.manager.revision.cancel.confirm").assertIsNotEnabled()
        rule.runOnIdle { state = PageState.Ready(long) }
        onSheet("pay.review.signatures")
        rule.onNodeWithTag("pay.manager.revision.send").assertDoesNotExist()
        rule.onNodeWithTag("pay.manager.revision.cancel.confirm").assertIsEnabled().performClick()
        assertEquals(listOf("timesheet_ollie_0"), cancelled)
        rule.onNodeWithTag("pay.manager.revision.cancel.ask").assertDoesNotExist()
    }

    private val cards = ManagerCards(
        OwnSheetStatus("Your turn: check the changes", "action"),
        SheetChanges("What changed", "1 booking changed", listOf(SheetChangeRow("Mon 30 Nov", "J-1 · Station Road refurbishment", "8h", "6h", "Changed", "amber", "Monday, changed")), 1, null),
        "Earlier versions", listOf(EarlierVersion("timesheet_ollie_0", "Original", 1796300000000.0)),
    )

    @Test fun theTopOfThePageSaysWhoseTurnItIsWhatChangedAndTheEarlierVersions() {
        show(sheet(managed.copy(cards = cards)))
        onSheet("pay.sheet.statusCard")
        rule.onNodeWithTag("pay.sheet.statusCard.text", useUnmergedTree = true).assertTextEquals("Your turn: check the changes")
        onSheet("pay.sheet.changes")
        for (text in listOf("1 booking changed", "J-1 · Station Road refurbishment")) words("pay.sheet.changes", text)
        onSheet("pay.sheet.earlier.timesheet_ollie_0")
        words("pay.sheet.earlier", "Earlier versions")
        words("pay.sheet.earlier", "Original")
    }

    /** iOS `TimesheetTopCard` on Review Timesheet: whose turn it is, its buttons, what changed and the notices; the earlier versions under it. */
    @Test fun theTopOfTheReviewIsOneCard() {
        show(sheet(drafted.copy(cards = cards, notices = listOf(SheetNotice("change", "Bookings changed since it was signed.")))))
        val inTop = hasAnyAncestor(hasTestTag("pay.sheet.topCard"))
        for (tag in listOf("pay.sheet.statusCard", "pay.manager.revision", "pay.manager.revision.send", "pay.sheet.changes", "pay.sheet.notices")) {
            rule.onNode(hasTestTag(tag) and inTop, useUnmergedTree = true).assertExists()
        }
        onSheet("pay.sheet.earlier")
        rule.onNode(hasTestTag("pay.sheet.earlier") and inTop, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theDraftRevisionHoldsUnderEachPhoneCondition() {
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet(drafted.copy(cards = cards))), onBack = {}) }) { condition ->
            onSheet("pay.manager.revision.send").assertUsable()
            onSheet("pay.manager.revision.cancel").assertUsable()
            rule.assertTextsNotCut("pay.manager.revision")
            rule.assertTextsNotCut("pay.sheet.topCard")
            if (condition.dark) rule.onNode(hasText("Cancel revision"), useUnmergedTree = true).assertStandsOutInDark()
        }
    }

    private val bookingRemoval = BookingRemoval(
        "op-b1-normal",
        ReviewBookingWarning("Remove this booking?", "Mon 30 Nov · J-1", "This deletes the booking from the schedule.", listOf("This cannot be undone. A manager can book it again."), "Remove booking", "Go back"),
        ReviewedBooking("bookings", "b1"), JsonObject(emptyMap()), trim = null,
    )

    @Test fun nothingIsPressedTwiceWhileASaveRunsAndItsWordsShow() {
        var ui by mutableStateOf(SheetReviewUi(documentId = "timesheet_ollie_1", busy = "line:op-b1-normal"))
        rule.setContent { SheetContent(PageState.Ready(sheet()), onBack = {}, review = SheetReviewActions(ui = ui)) }
        onSheet("pay.manager.line.op-b1-normal.approve").assertIsNotEnabled()
        rule.onNodeWithTag("pay.manager.line.op-b1-normal.saving").assertTextEquals("Saving…")
        onSheet("pay.manager.signOff").assertIsNotEnabled()
        ui = SheetReviewUi(documentId = "timesheet_ollie_1", message = "Connect to the internet to change this", entryKey = "line:op-b1-normal")
        onSheet("pay.review.message").assertTextEquals("Connect to the internet to change this")
        onSheet("pay.manager.signOff").assertIsEnabled()
    }

    @Test fun beforeTheBookingsAreInTheCardSaysSoAndNothingMayBePressed() {
        show(sheet(managed.copy(
            wait = ManagerWait("Loading bookings…", failed = false), lines = emptyList(), totals = null, notices = emptyList(), canReview = false,
            signOff = ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false),
        )))
        onSheet("pay.manager.waiting").assertTextEquals("Loading bookings…")
        rule.onNodeWithTag("pay.manager.noBookings").assertDoesNotExist()
        rule.onNodeWithTag("pay.manager.total").assertDoesNotExist()
        rule.onNodeWithTag("pay.review.help").assertDoesNotExist()
        onSheet("pay.manager.signOff").assertTextContains("Sign off & finalise").assertIsNotEnabled()
        // The card can be off a small screen: what it waits for is said under the grey button too.
        onSheet("pay.manager.signOff.waiting").assertTextEquals("Loading bookings…")
    }

    @Test fun aButtonThatMayBePressedSaysNothingUnderIt() {
        show(sheet())
        onSheet("pay.manager.signOff").assertIsEnabled()
        rule.onNodeWithTag("pay.manager.signOff.waiting").assertDoesNotExist()
    }

    /** iOS `operativeHasSigned`: before the person has signed, the button stays grey whatever is read. */
    @Test fun aSheetThePersonHasNotSignedWaitsForNothingUnderTheButton() {
        val waiting = managed.copy(
            wait = ManagerWait("Loading bookings…", failed = false), lines = emptyList(), totals = null, notices = emptyList(), canReview = false,
            signOff = ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false),
        )
        show(sheet(waiting).copy(operativeSigned = false))
        onSheet("pay.manager.signOff").assertIsNotEnabled()
        rule.onNodeWithTag("pay.manager.signOff.waiting").assertDoesNotExist()
    }

    @Test fun whatTheButtonWaitsForHoldsUnderEachPhoneCondition() {
        val waiting = managed.copy(
            wait = ManagerWait("Loading bookings…", failed = false), lines = emptyList(), totals = null, notices = emptyList(), canReview = false,
            signOff = ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false),
        )
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet(waiting)), onBack = {}) }) { condition ->
            onSheet("pay.manager.signOff.waiting").assertIsDisplayed()
            rule.assertTextsNotCut("pay.manager.signOff.waiting")
            if (condition.dark) rule.onNodeWithTag("pay.manager.signOff.waiting").assertStandsOutInDark()
        }
    }

    /** iOS `OperativeTimesheetReviewView`'s title: somebody else's sheet never opens as "Timesheet" first. */
    @Test fun somebodyElsesSheetIsReviewTimesheetBeforeItIsRead() {
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Loading)
        var others by mutableStateOf(true)
        rule.setContent { SheetContent(state, onBack = {}, someoneElses = others) }
        rule.onNodeWithText("Review Timesheet").assertIsDisplayed()
        state = PageState.Ready(sheet())
        rule.onNodeWithText("Review Timesheet").assertIsDisplayed()
        // Their own, opened as an older login id of theirs.
        state = PageState.Ready(sheet().copy(review = null, manager = null, signElsewhere = true))
        rule.onNodeWithText("Timesheet").assertIsDisplayed()
        others = false
        state = PageState.Loading
        rule.onNodeWithText("Timesheet").assertIsDisplayed()
    }

    private val halfDay = SheetLeaveLine("h1", "2026-12-02", "Annual leave (PM) · 11:45–16:00")

    /** iOS `TimesheetLeaveInfoRows` after the lines (InvoicingView.swift:7462): the day, the leave, and that it is no hours and no pay. */
    @Test fun approvedLeaveShowsAfterTheLines() {
        show(sheet().copy(reviewLeave = ReviewLeave(listOf(halfDay))))
        onSheet("pay.sheet.leave.h1")
        words("pay.sheet.leave.h1", "Annual leave (PM) · 11:45–16:00")
        words("pay.sheet.leave.h1", "No hours or pay")
        rule.onNodeWithTag("pay.manager.noBookings").assertDoesNotExist()
        rule.onNodeWithTag("pay.sheet.leave.notLoaded").assertDoesNotExist()
        onSheet("pay.manager.line.op-b1-normal.approve").assertIsEnabled()
    }

    /** iOS :7465: the sentence only with no line and no leave, in the iPhone's words for a reviewer. */
    @Test fun onlyAPeriodWithNoBookingsAndNoLeaveSaysSo() {
        var shown by mutableStateOf(sheet(managed.copy(lines = emptyList())))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}) }
        onSheet("pay.manager.noBookings").assertTextEquals("No bookings found for this period.")
        shown = shown.copy(reviewLeave = ReviewLeave(listOf(halfDay)))
        onSheet("pay.sheet.leave.h1").assertIsDisplayed()
        rule.onNodeWithTag("pay.manager.noBookings").assertDoesNotExist()
        shown = shown.copy(reviewLeave = ReviewLeave(notLoaded = true))
        onSheet("pay.sheet.leave.notLoaded").assertTextEquals("Annual leave could not be loaded, so a day off may be missing here. Check your connection, then reopen this page.")
        shown = shown.copy(reviewLeave = ReviewLeave(rulesUnavailable = true))
        onSheet("pay.manager.leave.noRules").assertTextEquals("Couldn't load the rules — try again")
    }

    /** The rulebook's longest label (`timesheetLeaveLabel`), with its hours. */
    @Test fun theLeaveRowsHoldUnderEachPhoneCondition() = rule.showUnderEachCondition(content = {
        val fullDay = SheetLeaveLine("h2", "2026-12-02", "Annual leave (full day) · 07:30–16:00")
        SheetContent(PageState.Ready(sheet().copy(reviewLeave = ReviewLeave(listOf(halfDay, fullDay), notLoaded = true))), onBack = {})
    }) {
        for (tag in listOf("pay.sheet.leave.h1", "pay.sheet.leave.h2", "pay.sheet.leave.notLoaded")) {
            onSheet(tag).assertUsable()
            rule.assertTextsNotCut(tag)
        }
    }

    /** iOS's `PayInputsFailureBanner` on Review Timesheet: the bookings to check, or the person's pay, could not be read. */
    @Test fun whatCouldNotBeReadIsSaidWithRetry() {
        var asked = 0
        fun failed(inputs: OwnLabourInputs, wait: ManagerWait) = sheet(managed.copy(
            wait = wait, lines = emptyList(), totals = null, notices = emptyList(), canReview = false,
            signOff = ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false), request = request.copy(inputs = inputs),
        ))
        var shown by mutableStateOf(failed(request.inputs.copy(bookingsLoaded = false, bookingsFailed = true), ManagerWait("Could not load the bookings", failed = true)))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}, refresh = PageRefresh(false) { asked++ }) }
        onSheet("pay.manager.waiting").assertTextEquals("Can't check the bookings on this timesheet right now — you may be offline. Check your connection and tap Retry.")
        onSheet("pay.sheet.retry").performClick()
        assertEquals(1, asked)
        shown = failed(request.inputs.copy(payProfileLoaded = false, payFailed = PayInputFailed.PROFILE), ManagerWait("Loading pay settings…", failed = false))
        onSheet("pay.manager.waiting").assertTextEquals("Pay details for Ollie Op could not be loaded, so their pay cannot be worked out. Check your connection and try again.")
        onSheet("pay.sheet.retry").assertIsEnabled()
        onSheet("pay.manager.signOff").assertIsNotEnabled()
        // Nothing is being read any more: no spinner under the button.
        rule.onNodeWithTag("pay.manager.signOff.waiting").assertDoesNotExist()
    }

    @Test fun aLateExtraIsApprovedDeclinedOrGivenAnotherAmount() {
        val late = managed.copy(
            canReview = false, lateExtras = listOf(tolls, wall), lateExtrasNote = "Approve or decline each one — only what you approve is paid.", signOff = ManagerSignOff.None,
            totals = managed.totals!!.copy(latePending = 1),
        )
        rule.setContentWithoutKeyboard { Page(sheet(late, managerSigned = true)) { _, key -> closed(key) } }
        onSheet("pay.manager.latePending").assertTextEquals("1 added after sign-off waiting for a decision (not in the total)")
        words("pay.manager.total", "Approved total")
        onSheet("pay.manager.late.note").assertTextEquals("Approve or decline each one — only what you approve is paid.")
        onSheet("pay.manager.late.0")
        words("pay.manager.late.0", "Expense · 4 Dec 2026 · J-1")
        onSheet("pay.manager.late.0.approve").performClick()
        onSheet("pay.manager.late.0.decline").performClick()
        onSheet("pay.manager.late.0.edit").performClick()
        assertEquals("late:l1", reviewOpen.editing.value)
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("9.00").performTextReplacement("5")
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        val list = TimesheetAmountEditLists.LATE_EXTRAS
        assertEquals(
            listOf(ManagerAction.Decide(list, "l1", "approved"), ManagerAction.Decide(list, "l1", "declined"), ManagerAction.Amount(list, "l1", "5")).map { "late:l1" to it }, saves,
        )
        rule.onNodeWithTag("pay.review.amountEdit.title").assertDoesNotExist()
        assertEquals("the box closes once it is saved", null, reviewOpen.editing.value)
        // One nobody may decide says why, and offers nothing.
        onSheet("pay.manager.late.1.label").assertTextEquals("Can't be reviewed — same reference as a signed item")
        rule.onNodeWithTag("pay.manager.late.1.approve").assertDoesNotExist()
        // Only late extras wait: there is no second signature.
        rule.onNodeWithTag("pay.manager.signOff").assertDoesNotExist()
    }

    /** iOS `lateExtraReviewRow`: a late extra's ✓ ✕ ⚙ are round icons with no box behind them; the one chosen is filled. */
    @Test fun aLateExtrasMarksAreRoundIconsWithoutABox() {
        var decision by mutableStateOf("pending")
        val pressed = mutableListOf<ManagerAction>()
        rule.showUnderEachCondition(content = {
            val late = managed.copy(canReview = false, lateExtras = listOf(tolls.copy(entry = tolls.entry.copy(decision = decision))), signOff = ManagerSignOff.None)
            SheetContent(PageState.Ready(sheet(late, managerSigned = true)), onBack = {}, manager = ManagerReviewActions(onSave = { _, _, action -> pressed += action }))
        }) {
            pressed.clear()
            onSheet("pay.manager.late.0.approve").assertUsable().performClick()
            onSheet("pay.manager.late.0.decline").assertUsable().performClick()
            onSheet("pay.manager.late.0.edit").assertUsable()
            assertEquals(listOf("approved", "declined"), pressed.map { (it as ManagerAction.Decide).decision })
            for (mark in listOf("approve", "decline", "edit")) {
                val px = rule.onNodeWithTag("pay.manager.late.0.$mark").captureToImage().toPixelMap()
                assertEquals("$mark has nothing behind it", PPInk.Card, px[px.width / 2, px.height / 12])
            }
        }
        for ((chosen, mark) in listOf("approved" to "approve", "declined" to "decline")) {
            decision = chosen
            onSheet("pay.manager.late.0.$mark").assertIsSelected()
        }
    }

    /**
     * As the box of a line that was signed for: a late extra's stays with what is typed while the sheet is read again, then its
     * bookings (#1240). Until they are in, no late extra may be decided on the page behind it.
     */
    @Test fun aLateExtrasBoxStaysWhileTheSheetIsReadAgain() {
        val late = sheet(managed.copy(canReview = false, lateExtras = listOf(tolls), signOff = ManagerSignOff.None), managerSigned = true)
        val waiting = sheet(late.manager!!.copy(
            wait = ManagerWait("Loading bookings…", false), lines = emptyList(), totals = null, notices = emptyList(), lateExtras = listOf(tolls.copy(reviewable = false)),
        ), managerSigned = true)
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(late))
        rule.setContentWithoutKeyboard {
            SheetContent(state, onBack = {}, manager = ManagerReviewActions(editing = "late:l1", onSave = { _, key, action -> saves += key to action }))
        }
        rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement("5")
        state = PageState.Loading
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("5")
        rule.onNodeWithTag("pay.review.amountEdit.save").assertIsNotEnabled()
        state = PageState.Ready(waiting)
        rule.onNodeWithTag("pay.review.amountEdit.held").assertTextEquals("Loading bookings…")
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("5")
        rule.onNodeWithTag("pay.review.amountEdit.save").assertIsNotEnabled()
        state = PageState.Ready(late)
        rule.onNodeWithTag("pay.review.amountEdit.held").assertDoesNotExist()
        rule.onNodeWithTag("pay.review.amountEdit.save").assertIsEnabled().performClick()
        assertEquals(listOf<Pair<String, ManagerAction>>("late:l1" to ManagerAction.Amount(TimesheetAmountEditLists.LATE_EXTRAS, "l1", "5")), saves)
    }

    @Test fun somethingStillToDecideIsAskedForInsteadOfTheSignature() {
        var opened = 0
        rule.setContent {
            SheetContent(PageState.Ready(sheet(managed.copy(signOff = open.copy(decisionsPending = true)))), onBack = {}, manager = ManagerReviewActions(onSignOpen = { opened++ }))
        }
        onSheet("pay.review.pending").assertIsDisplayed()
        onSheet("pay.manager.signOff").performClick()
        rule.onNodeWithText("Please approve, decline or edit each expense and price-work item using the buttons provided.").assertIsDisplayed()
        rule.onNodeWithTag("pay.manager.reviewRequired.ok").performClick()
        rule.onNodeWithTag("pay.manager.reviewRequired").assertDoesNotExist()
        assertEquals(0, opened)
    }

    @Test fun signingOffNeedsADrawingAndClosesOnceItIsSaved() {
        val asked = mutableListOf<ManagerSheetRequest>()
        rule.setContent { Page(sheet()) { request, key -> asked += request; closed(key) } }
        onSheet("pay.manager.signOff").assertTextContains("Sign off & finalise").performClick()
        onSign("pay.managerSign.as").assertTextEquals("Sign as Pat Lee to finalise this timesheet.")
        onSign("pay.managerSign.confirm").assertIsNotEnabled()
        draw()
        onSign("pay.managerSign.confirm").assertIsEnabled().performClick()
        val (key, action) = saves.single()
        assertEquals("sign", key)
        assertTrue("a base64 PNG", (action as ManagerAction.SignOff).signaturePngBase64.startsWith("iVBOR"))
        assertEquals(listOf(request), asked)
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        assertEquals(false, reviewOpen.signOpen.value)
    }

    /** RULEBOOK §8 (1.189.0): days without a rate are said on the Sign Off page and never hold it back; such a line says so too. */
    @Test fun daysWithNoRateAreSaidBeforeTheSignOff() {
        val note = "Rate not set for 1 day, so the total does not include it."
        val noRate = managed.copy(rateNote = note, lines = listOf(monday.copy(calculation = "1.00 day · Rate not set", amount = "£0.00")))
        rule.setContent { Page(sheet(noRate)) { _, key -> closed(key) } }
        onSheet("pay.manager.line.op-b1-normal")
        words("pay.manager.line.op-b1-normal", "1.00 day · Rate not set")
        onSheet("pay.manager.signOff").assertIsEnabled().performClick()
        onSign("pay.managerSign.rateNote")
        words("pay.managerSign.rateNote", note)
        draw()
        onSign("pay.managerSign.confirm").assertIsEnabled().performClick()
        assertEquals("sign", saves.single().first)
    }

    @Test fun aRefusedSignOffKeepsThePageAndItsDrawing() {
        var ui by mutableStateOf(SheetReviewUi())
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(sheet()))
        rule.setContent { SheetContent(state, onBack = {}, review = SheetReviewActions(ui = ui), manager = ManagerReviewActions(signOpen = true)) }
        draw()
        ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = "sign")
        onSign("pay.managerSign.confirm").assertTextContains("Saving…").assertIsNotEnabled()
        ui = SheetReviewUi(documentId = "timesheet_ollie_1", message = "Connect to the internet to change this", entryKey = "sign")
        onSign("pay.managerSign.message").assertTextEquals("Connect to the internet to change this")
        onSign("pay.managerSign.confirm").assertIsEnabled()
        // The signal goes: the page waits, says why, and goes on where it was.
        state = PageState.Ready(sheet(managed.copy(wait = ManagerWait("Loading bookings…", false), totals = null, signOff = open.copy(enabled = false))))
        onSign("pay.managerSign.held").assertTextEquals("Loading bookings…")
        onSign("pay.managerSign.confirm").assertIsNotEnabled()
        state = PageState.Ready(sheet())
        onSign("pay.managerSign.confirm").assertIsEnabled()
        // Other figures, or another signature of the person: the drawing was not made for them.
        state = PageState.Ready(sheet(managed.copy(totals = managed.totals!!.copy(total = "£1,323.75"))))
        onSign("pay.managerSign.confirm").assertIsNotEnabled()
    }

    /** A page of [request] that loaded a newer sheet: Ollie changed the note meanwhile. */
    private val newer = request.copy(shown = JsonObject(request.shown + ("managerNote" to JsonPrimitive("Three sites"))))

    /**
     * RULEBOOK §8 1.171.0: the signature is for the sheet the page opened with, so the rule can say that it changed since. Failed
     * before: whatever the page had loaded meanwhile was signed for.
     */
    @Test fun theSignOffPageSignsTheSheetItOpenedWith() {
        var signing by mutableStateOf(true)
        var state by mutableStateOf(sheet())
        val asked = mutableListOf<ManagerSheetRequest>()
        rule.setContent {
            SheetContent(PageState.Ready(state), onBack = {}, manager = ManagerReviewActions(signOpen = signing, onSignOpen = { signing = it }, onSave = { request, _, _ -> asked += request }))
        }
        draw()
        state = sheet(managed.copy(request = newer))
        onSign("pay.managerSign.confirm").assertIsEnabled().performClick()
        assertEquals(request, asked.single())
        // Closed and opened again: the sheet of now.
        rule.runOnIdle { signing = false }
        rule.waitForIdle()
        rule.runOnIdle { signing = true }
        draw()
        onSign("pay.managerSign.confirm").performClick()
        assertEquals(newer, asked.last())
    }

    /**
     * Android closed the app while the Sign Off page was open and brings it back: the sheet is read again first, then its bookings.
     * Failed before: the page closed at once, with nothing changed, and the mark it left closed the next one.
     */
    @Test fun theSignOffPageWaitsForTheSheetWhenAndroidBringsTheAppBack() {
        var signing by mutableStateOf(true)
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(sheet()))
        val tester = StateRestorationTester(rule)
        tester.setContent { SheetContent(state, onBack = {}, manager = ManagerReviewActions(signOpen = signing, onSignOpen = { signing = it })) }
        fun startsAgain() {
            rule.runOnIdle { state = PageState.Loading }
            tester.emulateSavedInstanceStateRestore()
            rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
            assertTrue("waits for the sheet", signing)
        }
        rule.onNodeWithTag("pay.managerSign.page").assertExists()
        startsAgain()
        rule.runOnIdle { state = PageState.Ready(sheet(managed.copy(wait = ManagerWait("Loading bookings…", false), totals = null, signOff = open.copy(enabled = false)))) }
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        assertTrue("waits for its bookings", signing)
        rule.runOnIdle { state = PageState.Ready(sheet()) }
        rule.onNodeWithTag("pay.managerSign.page").assertExists()

        // Another manager signed it off meanwhile: the page goes.
        startsAgain()
        rule.runOnIdle { state = PageState.Ready(sheet(signedOff, managerSigned = true)) }
        rule.waitForIdle()
        assertEquals(false, signing)
        // The person signed it again since: opened now, the page stays.
        rule.runOnIdle { state = PageState.Ready(sheet(managed.copy(request = newer))) }
        rule.runOnIdle { signing = true }
        rule.onNodeWithTag("pay.managerSign.page").assertExists()

        // The sheet changed meanwhile: nothing is signed for unseen.
        startsAgain()
        rule.runOnIdle { state = PageState.Ready(sheet()) }
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        assertEquals(false, signing)
    }

    /** The sheet changed since the page opened: the page goes, and the rulebook's words stand by the button, over the new figures. */
    @Test fun aSheetThatChangedClosesTheSignOffPageAndSaysWhy() {
        val words = "This timesheet changed after you opened it, so nothing was saved."
        rule.setContent { Page(sheet()) { _, key -> closed(key, words) } }
        onSheet("pay.manager.signOff").performClick()
        draw()
        onSign("pay.managerSign.confirm").performClick()
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        onSheet("pay.manager.signOff.message").assertTextEquals(words).assertIsDisplayed()
        rule.onNodeWithTag("pay.review.message").assertDoesNotExist()
    }

    /**
     * The phone is turned while a save runs: its answer closes the box or page it was pressed in on the screen that shows it then.
     * Failed before: it closed the one that was gone, so ⚙ stayed open after a save that worked, and Sign Off after "changed".
     */
    @Test fun aSaveAnsweredOnATurnedPhoneClosesWhatItWasPressedIn() {
        val tester = StateRestorationTester(rule)
        tester.setContent { Page(sheet(managed.copy(lateExtras = listOf(tolls)))) { _, key -> SheetReviewUi(documentId = "timesheet_ollie_1", busy = key) } }
        onSheet("pay.manager.late.0.edit").performClick()
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
        // Saved; its row waits for the page to show it.
        rule.runOnIdle { ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = "late:l1", closed = "late:l1") }
        rule.onNodeWithTag("pay.review.amountEdit.title").assertDoesNotExist()

        rule.runOnIdle { ui = closed("late:l1") }
        onSheet("pay.manager.signOff").performClick()
        draw()
        onSign("pay.managerSign.confirm").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.managerSign.page").assertExists()
        rule.runOnIdle { ui = closed("sign", "This timesheet changed after you opened it, so nothing was saved.") }
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        onSheet("pay.manager.signOff.message").assertIsDisplayed()
        // Opened again after that answer, it stays open on the next turn.
        onSheet("pay.manager.signOff").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.managerSign.page").assertExists()
    }

    /** The late extra's box: the amount and the sheet it opened with, whatever the page loads while the reviewer types. */
    @Test fun aLateExtrasBoxSavesOverTheSheetItOpenedWith() {
        val asked = mutableListOf<ManagerSheetRequest>()
        val late = managed.copy(lateExtras = listOf(tolls))
        var state by mutableStateOf(sheet(late))
        rule.setContentWithoutKeyboard {
            SheetContent(PageState.Ready(state), onBack = {}, manager = ManagerReviewActions(editing = "late:l1", onSave = { request, _, _ -> asked += request }))
        }
        rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement("5")
        state = sheet(late.copy(request = newer, lateExtras = listOf(tolls.copy(entry = tolls.entry.copy(editAmount = 90.0, editAmountText = "£90.00")))))
        rule.onNodeWithText("Original: £9.00").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("5")
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        assertEquals(request, asked.single())
    }

    /**
     * After a rotation, as ⚙ on an entry ([ReviewAmountEditContentTest]): the Sign Off page and a late extra's box go on over the
     * sheet they opened with, and close when it changed meanwhile. Failed before: the new one was signed or decided on unseen.
     */
    @Test fun afterARotationTheSignOffPageAndTheBoxStayOnlyOverTheSheetTheyOpenedWith() {
        val asked = mutableListOf<ManagerSheetRequest>()
        val opened = sheet(managed.copy(lateExtras = listOf(tolls)))
        val changed = sheet(managed.copy(request = newer, lateExtras = listOf(tolls)))
        // Read when the page is drawn anew, as after a rotation.
        var now = opened
        var signing by mutableStateOf(true)
        var editing by mutableStateOf<String?>(null)
        val tester = StateRestorationTester(rule)
        tester.setContent {
            SheetContent(PageState.Ready(now), onBack = {}, manager = ManagerReviewActions(
                editing = editing, onEditing = { editing = it }, signOpen = signing, onSignOpen = { signing = it }, onSave = { request, _, _ -> asked += request },
            ))
        }
        tester.emulateSavedInstanceStateRestore()
        draw()
        onSign("pay.managerSign.confirm").performClick()
        assertEquals(listOf(request), asked)
        now = changed
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        assertEquals(false, signing)

        now = opened
        rule.runOnIdle { editing = "late:l1" }
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        assertEquals(listOf(request, request), asked)
        now = changed
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.review.amountEdit.title").assertDoesNotExist()
        assertEquals(null, editing)
        assertEquals(2, asked.size)
    }

    @Test fun thePageGoesWhenTheSheetMayNoLongerBeSigned() {
        var signing by mutableStateOf(true)
        var state by mutableStateOf(sheet())
        rule.setContent { SheetContent(PageState.Ready(state), onBack = {}, manager = ManagerReviewActions(signOpen = signing, onSignOpen = { signing = it })) }
        onSign("pay.managerSign.confirm")
        state = sheet(managed.copy(signOff = ManagerSignOff.None, canReview = false))
        rule.waitForIdle()
        assertEquals(false, signing)
        rule.onNodeWithTag("pay.managerSign.page").assertDoesNotExist()
        rule.onNodeWithTag("pay.manager.signOff").assertDoesNotExist()
    }

    @Test fun aSheetSignedBeforeIsCounterSignedAgainAndADoneOneSaysSo() {
        var state by mutableStateOf(sheet(managed.copy(signOff = open.copy(again = true)), managerSigned = true))
        rule.setContent { SheetContent(PageState.Ready(state), onBack = {}) }
        onSheet("pay.manager.signOff").assertTextContains("Counter-sign again").assertIsEnabled()
        state = sheet(managed.copy(signOff = ManagerSignOff.Done, canReview = false), managerSigned = true)
        rule.onNodeWithTag("pay.manager.signOff").assertDoesNotExist()
        onSheet("pay.review.signedOff")
    }

    /** The largest text, dark mode and a small phone: every word whole, every button pressable. */
    @Test fun thePageStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val late = managed.copy(lateExtras = listOf(tolls, wall), lateExtrasNote = "Approve or decline each one — only what you approve is paid.")
        rule.showUnderEachCondition(content = {
            SheetContent(PageState.Ready(sheet(late)), onBack = {}, manager = ManagerReviewActions(onSave = { _, key, action -> saves += key to action }))
        }) { condition ->
            for (tag in listOf("pay.manager.line.op-b1-normal", "pay.manager.line.op-b1-ot", "pay.manager.hours", "pay.manager.expenses", "pay.manager.total", "pay.manager.late.0", "pay.manager.late.1")) {
                onSheet(tag)
                rule.assertTextsNotCut(tag)
            }
            onSheet("pay.manager.line.op-b1-normal.approve").assertUsable().performClick()
            onSheet("pay.manager.late.0.edit").assertUsable()
            onSheet("pay.manager.signOff").assertUsable()
            rule.assertTextsNotCut("pay.manager.signOff")
            if (condition.dark) {
                onSheet("pay.manager.total")
                rule.onNode(hasText("£1,578.75"), useUnmergedTree = true).assertStandsOutInDark()
            }
        }
        assertEquals(PhoneCondition.entries.size, saves.size)
    }

    /** The rulebook's longest question (overtime that takes the whole booking, asked of somebody who can't book it again). */
    @Test fun theRemovalQuestionHoldsUnderEachPhoneCondition() {
        val longest = bookingRemoval.copy(warning = bookingRemoval.warning.copy(notes = listOf(
            "The whole booking is overtime, so removing the overtime removes the booking.", "This cannot be undone.", "You do not manage this job, so only a manager of the job can book it again.",
        )))
        rule.showUnderEachCondition(content = {
            SheetContent(PageState.Ready(sheet()), onBack = {}, manager = ManagerReviewActions(removal = BookingRemovalUi(request = request, removal = longest)))
        }) { _ ->
            rule.onNodeWithText("Mon 30 Nov · J-1").assertExists()
            rule.assertTextsNotCut("pay.manager.removeBooking")
            rule.onNodeWithTag("pay.manager.removeBooking.confirm").assertUsable()
            rule.onNodeWithTag("pay.manager.removeBooking.cancel").assertUsable()
        }
    }

    /** Turning the phone: the signature stays, for the same person's sheet, total and signature only. */
    @Test fun theSignatureStaysWhenThePhoneTurnsUnlessTheSheetMoved() {
        var shown = managed
        val tester = StateRestorationTester(rule)
        tester.setContent { ManagerSignContent(shown, SheetReviewUi(), onBack = {}, onSign = {}) }
        draw()
        tester.emulateSavedInstanceStateRestore()
        onSign("pay.managerSign.confirm").assertIsEnabled()
        val signedAgain = JsonObject(request.shown + ("operativeSignedAt" to JsonPrimitive("2026-12-09T08:30:00.000Z")))
        for (other in listOf(
            managed.copy(totals = managed.totals!!.copy(total = "£1,600.00")),
            managed.copy(request = request.copy(shown = signedAgain)),
            managed.copy(request = request.copy(documentId = "timesheet_nia_1")),
        )) {
            shown = other
            tester.emulateSavedInstanceStateRestore()
            onSign("pay.managerSign.confirm").assertIsNotEnabled()
            shown = managed
            tester.emulateSavedInstanceStateRestore()
            onSign("pay.managerSign.confirm").assertIsNotEnabled()
            draw()
            onSign("pay.managerSign.confirm").assertIsEnabled()
        }
    }

    /** iOS `ManagerTimesheetSignOffView`: the heading and who signs on the page, a card of 12 round the signature alone. */
    @Test fun theSignOffPagesCardIsRoundTheSignatureOnly() {
        rule.setContent { ManagerSignContent(managed, SheetReviewUi(), onBack = {}, onSign = {}) }
        rule.assertCornerRadius("pay.managerSign.card", 12.dp)
        val inTheCard = hasAnyAncestor(hasTestTag("pay.managerSign.card"))
        rule.onNode(hasTestTag("pay.sign.pad") and inTheCard, useUnmergedTree = true).assertExists()
        words("pay.managerSign.words", "Manager sign-off")
        rule.onNode(hasText("Manager sign-off") and inTheCard, useUnmergedTree = true).assertDoesNotExist()
        rule.onNode(hasTestTag("pay.managerSign.as") and inTheCard, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theSignOffPageStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val noted = managed.copy(rateNote = "Rate not set for 2 days, so the total does not include them.")
        rule.showUnderEachCondition(content = { ManagerSignContent(noted, SheetReviewUi(), onBack = {}, onSign = {}) }) { condition ->
            onSign("pay.managerSign.rateNote").assertUsable()
            rule.assertTextsNotCut("pay.managerSign.rateNote")
            if (condition.dark) onSign("pay.managerSign.rateNote").assertStandsOutInDark()
            onSign("pay.managerSign.as")
            rule.assertTextsNotCut("pay.managerSign.words")
            onSign("pay.managerSign.card").assertUsable()
            rule.assertTextsNotCut("pay.managerSign.card")
            onSign("pay.managerSign.confirm").assertUsable()
            rule.assertTextsNotCut("pay.managerSign.confirm")
            if (condition.dark) {
                onSign("pay.managerSign.words")
                rule.onNode(hasText("Manager sign-off"), useUnmergedTree = true).assertStandsOutInDark()
            }
        }
    }
}
