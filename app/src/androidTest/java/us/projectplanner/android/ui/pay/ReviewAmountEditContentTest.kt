package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.EntryReviewRequest
import us.projectplanner.android.data.ManagerSheet
import us.projectplanner.android.data.ManagerSheetRequest
import us.projectplanner.android.data.ManagerSignOff
import us.projectplanner.android.data.ManagerTotals
import us.projectplanner.android.data.ManagerWait
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetReview
import us.projectplanner.android.data.SheetReviewer
import us.projectplanner.android.data.shownToReviewer
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * Review Timesheet's ⚙ (A67): the amount box iOS opens (`TimesheetManagerAmountEditSheet`), what the reviewer taps, and
 * the phone conditions check. The sheet's content is drawn on the sheet's own colour, outside its window.
 */
@RunWith(AndroidJUnit4::class)
class ReviewAmountEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val parking = SheetEntry(
        "e1", "Parking", "NCP", "2026-12-05", "£12.50", "approved", kind = "expense", jobNumber = "J-1", decidedAmount = "£12.50",
        editAmount = 12.5, editAmountText = "£12.50",
    )
    private val wall = SheetEntry(
        "p1", "Extra wall", "", "2026-12-04", "£100.00", "edited", kind = "priceWork", jobNumber = "J-2", agreedManagerName = "Mia",
        decidedAmount = "£80.00", editAmount = 80.0, editAmountText = "£80.00",
    )

    private fun sheet() = SheetDetail(
        documentId = "timesheet_ollie_1", personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = true, operativeSignedBy = "Ollie Op", operativeSignedDayKey = "2026-12-07",
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true,
        priceWork = listOf(wall), expenses = listOf(parking),
        labourTotal = null, extrasTotal = null, total = null, managerNote = null,
        review = SheetReview(SheetReviewer(reviewer = true, subjectSelfSigned = false), canDecide = true, heldForBookingCheck = false),
        currencySymbol = "£",
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun theBoxOpensWithTheAmountItPaysAndSavesWhatIsTyped() {
        val saved = mutableListOf<String>()
        var cancelled = 0
        rule.setContentWithoutKeyboard {
            Surface(color = BottomSheetDefaults.ContainerColor) { AmountEditBody(wall, "£", onCancel = { cancelled++ }, onSave = { saved += it }) }
        }
        rule.onNodeWithText("Edit price work").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.amountEdit.subtitle").assertTextContains("Extra wall")
        rule.onNodeWithTag("pay.review.amountEdit.symbol").assertTextContains("£")
        // The revised amount with two decimals, else the entry's own; "Original:" shows the same.
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("80.00")
        rule.onNodeWithText("Original: £80.00").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement("65.5")
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        rule.onNodeWithTag("pay.review.amountEdit.cancel").performClick()
        assertEquals(listOf("65.5"), saved)
        assertEquals(1, cancelled)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun anExpenseIsTitledAsOne() {
        rule.setContent { Surface(color = BottomSheetDefaults.ContainerColor) { AmountEditBody(parking, "£", onCancel = {}, onSave = {}) } }
        rule.onNodeWithText("Edit expense").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("12.50")
    }

    @Test fun theCogOpensTheBoxForThatEntryAndItsSaveGoesToTheReviewer() {
        var editing: String? = null
        val edits = mutableListOf<Pair<String, String>>()
        rule.setContent {
            SheetContent(
                PageState.Ready(sheet()),
                onBack = {},
                review = SheetReviewActions(onEditing = { editing = it }, onEditAmount = { _, entry, text -> edits += entry.id to text }),
            )
        }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.expenses.e1"))
        rule.onNodeWithTag("pay.review.expenses.e1.edit").assertIsEnabled().performClick()
        assertEquals("expense:e1", editing)
        assertEquals(emptyList<Pair<String, String>>(), edits)
    }

    @Test fun anOpenBoxSavesThroughTheReviewerAndCloses() {
        var ui by mutableStateOf(SheetReviewUi())
        val edits = mutableListOf<Pair<String, String>>()
        rule.setContent {
            var editing by rememberReviewOpen("timesheet_ollie_1", ui).editing
            SheetContent(
                PageState.Ready(sheet()),
                onBack = {},
                review = SheetReviewActions(ui = ui, editing = editing, onEditing = { editing = it }, onEditAmount = { _, entry, text ->
                    edits += entry.id to text
                    ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = "priceWork:p1", closed = "priceWork:p1")
                }),
            )
        }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.priceWork.p1"))
        rule.onNodeWithTag("pay.review.priceWork.p1.edit").performClick()
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        assertEquals(listOf("p1" to "80.00"), edits)
        rule.onNodeWithTag("pay.review.amountEdit.title").assertDoesNotExist()
    }

    /** The stored sheet as the page read it, for a test only its price work's amount. */
    private fun shown(amount: String) = JsonObject(mapOf("amount" to JsonPrimitive(amount)))

    private fun page(entry: SheetEntry, amount: String, stored: JsonObject = shown(amount), readAtMs: Long? = null): SheetDetail {
        val who = SheetReviewer(reviewer = true, subjectSelfSigned = false)
        val request = EntryReviewRequest("timesheet_ollie_1", "ollie", listOf("ollie"), "2026-11-30", "2026-12-06", who, stored, readAtMs)
        return sheet().copy(priceWork = listOf(entry), review = SheetReview(who, canDecide = true, request = request))
    }

    private val changedWall = wall.copy(amount = "£300.00", decidedAmount = "£300.00", editAmount = 300.0, editAmountText = "£300.00")

    /**
     * RULEBOOK §8 1.171.0: Ollie changed the amount while the box was open. It keeps the entry it opened with, and its save is
     * made on that sheet, so the rule can say that it changed since. Failed before: the new £300 was decided on unseen.
     */
    @Test fun theBoxSavesOverTheSheetItOpenedWith() {
        var state by mutableStateOf(page(wall, "100"))
        val saved = mutableListOf<Triple<JsonObject?, SheetEntry, String>>()
        rule.setContentWithoutKeyboard {
            SheetContent(
                PageState.Ready(state),
                onBack = {},
                review = SheetReviewActions(editing = "priceWork:p1", onEditAmount = { sheet, entry, text -> saved += Triple(sheet.shownToReviewer, entry, text) }),
            )
        }
        rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement("65.5")
        state = page(changedWall, "300")
        rule.onNodeWithText("Original: £80.00").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("65.5")
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        assertEquals(listOf(Triple(shown("100"), wall, "65.5")), saved)
    }

    /** [page] as a line manager's own: the pay run's labour is read with it, and [wait] says that its bookings are not in yet. */
    private fun managed(entry: SheetEntry, amount: String, wait: String? = null): SheetDetail {
        val none = JsonObject(emptyMap())
        val inputs = OwnLabourInputs(
            person = none, payProfile = null, aliasUserIds = null, roster = emptyList(), bookings = emptyList(), managerSiteBookings = emptyList(),
            operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = none, bookingsLoaded = wait == null,
            bookingsFailed = false, bookingsFromServer = wait == null, payProfileLoaded = true, rateHistoryLoaded = true,
        )
        val who = SheetReviewer(reviewer = true, subjectSelfSigned = false)
        return sheet().copy(
            priceWork = listOf(entry),
            review = SheetReview(who, canDecide = wait == null, heldForBookingCheck = false),
            manager = ManagerSheet(
                wait = wait?.let { ManagerWait(it, failed = false) }, lines = emptyList(),
                totals = if (wait != null) null else ManagerTotals(0, "0.00", "£0.00", "£0.00", "£0.00", "£80.00", "£12.50", "£92.50", 0),
                notices = emptyList(), canReview = wait == null, lateExtras = emptyList(), lateExtrasNote = null,
                signOff = ManagerSignOff.Open(again = false, enabled = wait == null, decisionsPending = false), signerName = "Pat Lee", currency = "GBP",
                request = ManagerSheetRequest("timesheet_ollie_1", "ollie", listOf("ollie"), "2026-11-30", "2026-12-06", inputs, who, shown(amount)),
            ),
        )
    }

    /**
     * The app was left for a minute with an amount typed: when it is back the sheet is read again, then its bookings, and until
     * they are in nothing on the page may be decided. The box stays all that time, says why, and saves after it. Failed before:
     * the box closed and opened again with the old amount (known issue #1240). If Ollie changed the amount meanwhile the save is
     * still made on the sheet the box opened with, so the rule can say that it changed.
     */
    @Test fun theBoxAndWhatIsTypedStayWhileTheSheetIsReadAgain() {
        var state by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(managed(wall, "100")))
        val saved = mutableListOf<Triple<JsonObject?, SheetEntry, String>>()
        rule.setContentWithoutKeyboard {
            SheetContent(
                state,
                onBack = {},
                review = SheetReviewActions(editing = "priceWork:p1", onEditAmount = { sheet, entry, text -> saved += Triple(sheet.shownToReviewer, entry, text) }),
            )
        }
        rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement("65.5")
        fun held(words: String) {
            rule.onNodeWithTag("pay.review.amountEdit.held").assertTextEquals(words)
            rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("65.5")
            rule.onNodeWithTag("pay.review.amountEdit.save").assertIsNotEnabled()
        }
        for (after in listOf(managed(wall, "100"), managed(changedWall, "300"))) {
            state = PageState.Loading
            held("Loading…")
            state = PageState.Ready(managed(wall, "100", wait = "Loading bookings…"))
            held("Loading bookings…")
            state = PageState.Ready(after)
            rule.onNodeWithTag("pay.review.amountEdit.held").assertDoesNotExist()
            rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("65.5")
            rule.onNodeWithTag("pay.review.amountEdit.save").assertIsEnabled().performClick()
            assertEquals(Triple(shown("100"), wall, "65.5"), saved.last())
        }
        assertEquals(2, saved.size)
    }

    /**
     * A rotation keeps the box while the page still shows the sheet it opened with. If Ollie changed that sheet meanwhile the
     * box closes. Failed before: the amount was saved over the new £300, so the rule could not say that it had changed.
     */
    @Test fun afterARotationTheBoxStaysOnlyOverTheSheetItOpenedWith() {
        // Read when the page is drawn anew, as after a rotation.
        var now = page(wall, "100")
        var editing by mutableStateOf<String?>("priceWork:p1")
        val saved = mutableListOf<Triple<JsonObject?, SheetEntry, String>>()
        val tester = StateRestorationTester(rule)
        tester.setContentWithoutKeyboard {
            SheetContent(
                PageState.Ready(now),
                onBack = {},
                review = SheetReviewActions(editing = editing, onEditing = { editing = it }, onEditAmount = { sheet, entry, text -> saved += Triple(sheet.shownToReviewer, entry, text) }),
            )
        }
        fun save(text: String) {
            rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement(text)
            rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        }
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        save("65.5")
        assertEquals(listOf(Triple(shown("100"), wall, "65.5")), saved)

        now = page(changedWall, "300")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.review.amountEdit.title").assertDoesNotExist()
        assertEquals(null, editing)
        // Opened again: over the sheet of now.
        rule.runOnIdle { editing = "priceWork:p1" }
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("300.00")
        save("70")
        assertEquals(Triple(shown("300"), changedWall, "70"), saved.last())
    }

    /**
     * An entry with no date stored reads as dated the moment the page read it, so after a restart the same sheet has another date.
     * Failed before: its box closed on every restart, with nothing changed.
     */
    @Test fun afterARestartTheBoxStaysOverASheetWithoutADate() {
        fun read(at: String, ms: Long) = page(wall, "100", JsonObject(shown("100") + ("startDate" to JsonPrimitive(at))), ms)
        var now = read("2026-12-24T22:00:00.000Z", 1798149600000)
        var editing by mutableStateOf<String?>("priceWork:p1")
        val tester = StateRestorationTester(rule)
        tester.setContent { SheetContent(PageState.Ready(now), onBack = {}, review = SheetReviewActions(editing = editing, onEditing = { editing = it })) }
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
        now = read("2026-12-24T22:05:00.250Z", 1798149900250)
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
        // The date is stored since: that is a change.
        now = read("2026-12-04T00:00:00.000Z", 1798149900250)
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("pay.review.amountEdit.title").assertDoesNotExist()
        assertEquals(null, editing)
    }

    /** iOS keeps the box open when the save is refused: the rule's words show in it, and it closes only once saved. */
    @Test fun aRefusedSaveKeepsTheBoxOpenWithTheRulesWords() {
        var editing: String? = "priceWork:p1"
        var saves = 0
        rule.setContentWithoutKeyboard {
            SheetContent(
                PageState.Ready(sheet()),
                onBack = {},
                review = SheetReviewActions(
                    ui = SheetReviewUi(documentId = "timesheet_ollie_1", message = "Enter an amount of 0 or more.", entryKey = "priceWork:p1"),
                    editing = editing,
                    onEditing = { editing = it },
                    onEditAmount = { _, _, _ -> saves++ },
                ),
            )
        }
        rule.onNodeWithTag("pay.review.amountEdit.message").assertTextContains("Enter an amount of 0 or more.")
        rule.onNodeWithTag("pay.review.amountEdit.amount").performTextReplacement("-1")
        rule.onNodeWithTag("pay.review.amountEdit.save").performClick()
        assertEquals(1, saves)
        assertEquals("priceWork:p1", editing)
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
    }

    @Test fun anotherEntrysRefusalIsNotShownInTheBox() {
        rule.setContent {
            SheetContent(
                PageState.Ready(sheet()),
                onBack = {},
                review = SheetReviewActions(
                    ui = SheetReviewUi(documentId = "timesheet_ollie_1", message = "Enter an amount of 0 or more.", entryKey = "expense:e1"),
                    editing = "priceWork:p1",
                ),
            )
        }
        rule.onNodeWithTag("pay.review.amountEdit.title").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTag("pay.review.amountEdit.message").fetchSemanticsNodes().size)
    }

    /**
     * While the reviewer may not see this person's pay there is no ⚙ (its box would show the amount; iOS doesn't ask and
     * always shows it, known issue #797); while a save runs it waits, greyed.
     */
    @Test fun thereIsNoCogWhilePayIsHiddenAndItWaitsWhileASaveIsRunning() {
        rule.setContent {
            SheetContent(
                PageState.Ready(sheet().copy(expenses = listOf(parking.copy(editAmount = null, editAmountText = null)))),
                onBack = {},
                review = SheetReviewActions(ui = SheetReviewUi(documentId = "timesheet_ollie_1", busy = "priceWork:p1")),
            )
        }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.expenses.e1"))
        rule.onNodeWithTag("pay.review.expenses.e1.edit").assertDoesNotExist()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.priceWork.p1"))
        rule.onNodeWithTag("pay.review.priceWork.p1.edit").assertIsNotEnabled()
    }

    /** A line stored without an amount reads as 0 (`parseTimesheetEntries`): its ⚙ is there and the box opens at 0.00, as on the iPhone. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun aLineStoredWithoutAnAmountHasItsCogToo() {
        val nought = parking.copy(amount = "£0.00", decidedAmount = "£0.00", editAmount = 0.0, editAmountText = "£0.00")
        var box by mutableStateOf(false)
        rule.setContent {
            if (box) Surface(color = BottomSheetDefaults.ContainerColor) { AmountEditBody(nought, "£", onCancel = {}, onSave = {}) }
            else SheetContent(PageState.Ready(sheet().copy(expenses = listOf(nought))), onBack = {}, review = SheetReviewActions(onEditing = { box = true }))
        }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.expenses.e1"))
        rule.onNodeWithTag("pay.review.expenses.e1.edit").assertIsEnabled().performClick()
        rule.onNodeWithTag("pay.review.amountEdit.amount").assertTextContains("0.00")
        rule.onNodeWithText("Original: £0.00").assertIsDisplayed()
    }

    /** The largest text, dark mode and a small phone: every word whole, Cancel and Save pressable. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun theAmountBoxStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val saved = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            Surface(color = BottomSheetDefaults.ContainerColor) { AmountEditBody(wall, "£", onCancel = {}, onSave = { saved += it }) }
        }) { condition ->
            rule.onNodeWithTag("pay.review.amountEdit.cancel").assertUsable()
            rule.onNodeWithTag("pay.review.amountEdit.save").assertUsable().performClick()
            rule.onNodeWithTag("pay.review.amountEdit.title").assertTextNotCut()
            rule.onNodeWithTag("pay.review.amountEdit.subtitle").assertTextNotCut()
            rule.onNodeWithTag("pay.review.amountEdit.original").assertTextNotCut()
            rule.assertTextsNotCut("pay.review.amountEdit.cancel")
            rule.assertTextsNotCut("pay.review.amountEdit.save")
            rule.onNodeWithTag("pay.review.amountEdit.amount").assertUsable()
            if (condition.dark) rule.onNode(hasText("Edit price work"), useUnmergedTree = true).assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { "80.00" }, saved)
    }

    /** Why the amount was refused, and what Save waits for, in the box. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun aRefusedAmountIsReadUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            Surface(color = BottomSheetDefaults.ContainerColor) { AmountEditBody(wall, "£", onCancel = {}, onSave = {}, message = "Enter an amount of 0 or more.", held = "Loading bookings…") }
        }) { condition ->
            rule.onNodeWithTag("pay.review.amountEdit.message").assertUsable().assertTextNotCut()
            if (condition.dark) rule.onNodeWithTag("pay.review.amountEdit.message").assertStandsOutInDark()
            rule.onNodeWithTag("pay.review.amountEdit.held").assertUsable().assertTextNotCut()
            if (condition.dark) rule.onNodeWithTag("pay.review.amountEdit.held").assertStandsOutInDark()
            rule.onNodeWithTag("pay.review.amountEdit.save").assertUsable()
        }
    }
}
