package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The booking save's sheets (S4; iOS BookingConflictRowsView, MultiPersonBookingBlocksView, BookingConfirmationView,
 * ScheduleBookingSaveAlert), hosted with hand-made content that stands in for the `bookingSavePlan` answers and the
 * rulebook's words (1.124.0 pack). Each is checked under every phone condition: large text, dark mode, a small phone.
 */
@RunWith(AndroidJUnit4::class)
class BookingSaveSheetsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val heading = "Some selected days clash. Tick to confirm, or ✕ to drop that day."
    /** `OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE` and `OFFLINE_REPLACE_WHILE_SENDING_MESSAGE` (AppFixedWordsRulesTest holds them to the pack). */
    private val replaceOfUnsentReplace =
        "That booking is still waiting to sync from an earlier Replace. Connect to the internet, or undo the earlier Replace, then try again."
    private val replaceWhileSending = "That booking is being sent right now. Try Replace again in a moment."
    private val clash = ConflictRowUi(
        "r1", ConflictKind.DOUBLE_BOOKING, "Ollie Op", "Mon 14 Dec",
        "Already booked · 08:00 – 12:00 · J-2 Riverside", replaceOffered = true, clashBookingIds = listOf("B-9"),
    )
    private val leave = ConflictRowUi("r2", ConflictKind.ANNUAL_LEAVE, "Mia Manager", "Tue 15 Dec", "Annual leave requested · Full day", pending = true)

    private fun ui(decisions: Map<String, String> = emptyMap(), replaceEnabled: Boolean = true) = CheckDaysUi(
        heading = heading,
        rows = listOf(clash, leave).map { it.copy(decision = decisions[it.id]) },
        canBook = decisions.size == 2,
        replaceEnabled = replaceEnabled,
        replaceLabel = "Replace",
        replaceHelp = "Replace the existing booking with this one",
        replaceChosenText = "replaces the existing booking",
        bookedLegend = "Already booked",
    )

    @Test fun checkTheseDaysShowsBothKindsOfRowWithTheirChoices() {
        var decisions by mutableStateOf(mapOf<String, String>())
        var books = 0
        rule.setContent {
            CheckDaysContent(ui(decisions), onDecide = { id, answer -> decisions = decisions + (id to answer.value) }, onBook = { books++ }, onCancel = {})
        }
        rule.onNodeWithText("Check these days").assertExists()
        rule.onNodeWithTag("checkDays.heading").assertTextEquals(heading)
        rule.onNodeWithTag("checkDays.row.r1.title").assertTextEquals("Ollie Op · Mon 14 Dec")
        rule.onNodeWithTag("checkDays.row.r1.detail").assertTextEquals("Already booked · 08:00 – 12:00 · J-2 Riverside")
        rule.onNodeWithTag("checkDays.row.r2.replace").assertDoesNotExist()
        rule.onNodeWithTag("checkDays.book").assertIsNotEnabled()

        rule.onNodeWithTag("checkDays.row.r1.replace").performClick()
        rule.onNodeWithTag("checkDays.row.r1.replace").assertIsSelected()
        rule.onNodeWithTag("checkDays.row.r1.detail")
            .assertTextEquals("Already booked · 08:00 – 12:00 · J-2 Riverside · replaces the existing booking")
        rule.onNodeWithTag("checkDays.row.r2.drop").performClick()
        rule.onNodeWithTag("checkDays.row.r2.detail").assertTextEquals("Annual leave requested · Full day · day dropped")
        rule.onNodeWithTag("checkDays.book").assertIsEnabled().performClick()
        assertEquals(1, books)
        assertEquals(mapOf("r1" to BookingConflictDecision.REPLACE, "r2" to BookingConflictDecision.DROP), decisions)
    }

    /** §5, 1.200.1 (P964): a colleague's booking comes in after ✓. The row is open again, Book is off, and the next answer is given for both. */
    @Test fun aRowWhoseAnswerNoLongerHoldsIsAskedAgain() {
        val given = mutableListOf<Pair<String, BookingConflictAnswer>>()
        var row by mutableStateOf(clash)
        rule.setContent {
            CheckDaysContent(ui().copy(rows = listOf(row), canBook = row.decision != null), onDecide = { id, answer ->
                given += id to answer
                row = row.copy(decision = answer.value)
            }, onBook = {}, onCancel = {})
        }
        rule.onNodeWithTag("checkDays.row.r1.confirm").performClick()
        rule.onNodeWithTag("checkDays.row.r1.confirm").assertIsSelected()
        rule.onNodeWithTag("checkDays.book").assertIsEnabled()
        val both = "Already booked · 08:00 – 12:00 · J-2 Riverside · 13:00 – 15:00 · J-3 Mill"
        rule.runOnIdle { row = row.copy(detail = both, clashBookingIds = listOf("B-9", "B-10"), decision = null) }
        rule.onNodeWithTag("checkDays.row.r1.confirm").assertIsNotSelected()
        rule.onNodeWithTag("checkDays.row.r1.detail").assertTextEquals(both)
        rule.onNodeWithTag("checkDays.book").assertIsNotEnabled()
        rule.onNodeWithTag("checkDays.row.r1.replace").performClick().assertIsSelected()
        rule.onNodeWithTag("checkDays.book").assertIsEnabled()
        assertEquals(
            listOf("r1" to BookingConflictAnswer(BookingConflictDecision.CONFIRM, listOf("B-9")), "r1" to BookingConflictAnswer(BookingConflictDecision.REPLACE, listOf("B-9", "B-10"))),
            given,
        )
    }

    /** ✓ on a day of leave was given for no booking: a clash that comes in opens the row again, now with Replace. */
    @Test fun leaveThatWasAcceptedIsAskedAboutAgainOnceABookingComesIn() {
        val given = mutableListOf<BookingConflictAnswer>()
        var row by mutableStateOf(leave)
        rule.setContent {
            CheckDaysContent(ui().copy(rows = listOf(row), canBook = row.decision != null), onDecide = { _, answer ->
                given += answer
                row = row.copy(decision = answer.value)
            }, onBook = {}, onCancel = {})
        }
        rule.onNodeWithTag("checkDays.row.r2.replace").assertDoesNotExist()
        rule.onNodeWithTag("checkDays.row.r2.confirm").performClick().assertIsSelected()
        rule.onNodeWithTag("checkDays.book").assertIsEnabled()
        rule.runOnIdle { row = clash.copy(id = "r2") }
        rule.onNodeWithTag("checkDays.row.r2.confirm").assertIsNotSelected()
        rule.onNodeWithTag("checkDays.row.r2.replace").assertIsNotSelected()
        rule.onNodeWithTag("checkDays.book").assertIsNotEnabled()
        rule.onNodeWithTag("checkDays.row.r2.confirm").performClick().assertIsSelected()
        assertEquals(listOf(BookingConflictAnswer(BookingConflictDecision.CONFIRM, emptyList()), BookingConflictAnswer(BookingConflictDecision.CONFIRM, listOf("B-9"))), given)
    }

    @Test fun replaceIsNamedAndOffOnlyWhenTheRulebookSaysSo() {
        rule.setContent { CheckDaysContent(ui(replaceEnabled = false), onDecide = { _, _ -> }, onBook = {}, onCancel = {}) }
        rule.onNodeWithContentDescription("Replace the existing booking with this one: Mon 14 Dec for Ollie Op").assertExists()
        rule.onNodeWithTag("checkDays.row.r1.replace").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithContentDescription("Drop Mon 14 Dec for Ollie Op").assertExists()
        rule.onNodeWithContentDescription("Confirm Tue 15 Dec for Mia Manager").assertExists()
    }

    /** iOS `HStack(alignment: .top)`: the buttons start level with the first line, however long the words under it. */
    @Test fun theChoicesStartAtTheTopOfTheRow() {
        val long = clash.copy(detail = List(12) { "Already booked" }.joinToString(" · "))
        rule.setContent { CheckDaysContent(ui().copy(rows = listOf(long)), onDecide = { _, _ -> }, onBook = {}, onCancel = {}) }
        val row = rule.onNodeWithTag("checkDays.row.r1").fetchSemanticsNode().boundsInRoot
        val title = rule.onNodeWithTag("checkDays.row.r1.title").fetchSemanticsNode().boundsInRoot
        val drop = rule.onNodeWithTag("checkDays.row.r1.drop").fetchSemanticsNode().boundsInRoot
        assertTrue("the words make the row taller than its buttons", row.height > drop.height * 1.5f)
        assertTrue("the ✕ is level with the name, not halfway down", drop.top < title.bottom)
    }

    @Test fun checkTheseDaysUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            CheckDaysContent(ui(mapOf("r1" to BookingConflictDecision.CONFIRM)), onDecide = { _, _ -> }, onBook = {}, onCancel = {})
        }) { condition ->
            rule.onNodeWithTag("checkDays.row.r1").assertUsable()
            rule.onNodeWithTag("checkDays.row.r1.replace").assertUsable()
            rule.onNodeWithTag("checkDays.row.r2.confirm").assertUsable()
            rule.assertTextsNotCut("checkDays")
            if (condition.dark) {
                rule.textOf("checkDays.row.r1.title").scrollIntoReach().assertStandsOutInDark()
                rule.textOf("checkDays.row.r2.detail").scrollIntoReach().assertStandsOutInDark()
            }
        }
    }

    @Test fun theBlocksNameEachPersonAndRemoveThem() {
        val removed = mutableListOf<String>()
        val message = "This user already has hours booked for this day. Remove this user from the selection to continue with the booking. The user will have to be booked separately."
        rule.showUnderEachCondition(content = {
            Column {
                MultiPersonBlocks(listOf(BlockUi("U-2", "Bob Builder", "Mon 14 Dec, Tue 15 Dec", message)), "Remove", onRemove = { removed += it })
                MultiPersonBlocks(null, "Remove", onRemove = {})
            }
        }) { condition ->
            rule.onNodeWithTag("multiPersonBlocks.U-2.title").assertTextEquals("Bob Builder · Mon 14 Dec, Tue 15 Dec")
            rule.onNodeWithTag("multiPersonBlocks.U-2.remove").assertUsable().performClick()
            rule.onNodeWithTag("multiPersonBlocks.unavailable").assertTextEquals("Couldn't load the rules — try again")
            rule.assertTextsNotCut("multiPersonBlocks")
            if (condition.dark) rule.textOf("multiPersonBlocks.U-2.message").assertStandsOutInDark()
        }
        assertEquals(List(5) { "U-2" }, removed)
    }

    @Test fun theConfirmationUnderEachCondition() {
        var done = 0
        rule.showUnderEachCondition(content = { BookingConfirmationContent("Booking Confirmed", "Operatives have been successfully booked.", onDone = { done++ }) }) { condition ->
            rule.onNodeWithTag("bookingConfirmation.title").assertTextEquals("Booking Confirmed")
            rule.onNodeWithTag("bookingConfirmation.message").assertTextEquals("Operatives have been successfully booked.")
            rule.onNodeWithTag("bookingConfirmation.done").assertUsable().performClick()
            rule.assertTextsNotCut("bookingConfirmation")
            if (condition.dark) rule.textOf("bookingConfirmation.title").assertStandsOutInDark()
        }
        assertEquals(5, done)
    }

    /** A partly refused save's words (`bookingSaveOutcome`, 1.200.0): who was refused and why, and who is saved. */
    private val named = "Ben Cole — Tue 15 Dec: This booking could not be saved. " +
        "Already saved: Ann Admin — Mon 14 Dec; Ann Admin — Tue 15 Dec; Ben Cole — Mon 14 Dec. The rest were not saved."

    /** The rulebook's `bookingSaveOutcome` answers, as BookingSaverAnswers holds them. */
    private fun finished(kind: String, title: String, message: String, closes: Boolean) =
        BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, title, message, clearsSelection = closes, closesScreen = closes))

    @Test fun eachOutcomeShowsTheRulebooksWords() {
        var outcome by mutableStateOf<BookingSaveOutcome>(
            finished(BookingSaveOutcomeText.NOTHING_TO_SAVE, "Nothing to save", "Nothing booked. Every clashing day was dropped.", true),
        )
        val closes = mutableListOf<Boolean>()
        rule.setContent { BookingSaveOutcomeAlert(outcome) { closes += it } }
        rule.onNodeWithText("Nothing to save").assertExists()
        rule.onNodeWithText("Nothing booked. Every clashing day was dropped.").assertExists()
        rule.onNodeWithTag("bookingSaveAlert.ok").performClick()
        rule.runOnIdle { outcome = finished(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "This booking could not be saved.", false) }
        rule.onNodeWithText("Booking not saved").assertExists()
        rule.onNodeWithText("This booking could not be saved.").assertExists()
        rule.onNodeWithTag("bookingSaveAlert.ok").performClick()
        rule.runOnIdle {
            outcome = finished(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "Saved on this phone. Pending sync — the server has not confirmed it yet.", true)
        }
        rule.onNodeWithText("Booking saved — Pending sync").assertExists()
        rule.onNodeWithText("Saved on this phone. Pending sync — the server has not confirmed it yet.").assertExists()
        rule.onNodeWithTag("bookingSaveAlert.ok").performClick()
        rule.runOnIdle { outcome = finished(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved", named, false) }
        rule.onNodeWithText("Some bookings not saved").assertExists()
        rule.onNodeWithTag("bookingSaveAlert.message").assertTextEquals(named)
        rule.onNodeWithTag("bookingSaveAlert.ok").performClick()
        // No answer from the rulebook after writing: "Couldn't load the rules — try again", and the screen stays open.
        rule.runOnIdle { outcome = BookingSaveOutcome.Unworded }
        rule.onNodeWithText("Couldn't load the rules — try again").assertExists()
        rule.onNodeWithTag("bookingSaveAlert.ok").performClick()
        rule.waitForIdle()
        // Somebody refused: the page stays open with what was chosen (RULEBOOK §37, 1.200.0).
        assertEquals(listOf(true, false, true, false, false), closes)
    }

    /** A Replace refused before it is queued (1.175.0, P60): the whole reason can be read, and OK can be tapped. */
    private fun showsTheRefusedReplaceUnderEachCondition(words: String) {
        rule.showUnderEachCondition(
            content = { BookingSaveOutcomeAlert(finished(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", words, false)) {} },
        ) { _ ->
            rule.onNodeWithText("Booking not saved").assertExists()
            rule.onNodeWithText(words).assertExists()
            rule.onNodeWithTag("bookingSaveAlert.ok").assertUsable()
            rule.assertTextsNotCut("bookingSaveAlert")
        }
    }

    @Test fun replacingAWaitingReplacesBookingSaysWhyUnderEachCondition() = showsTheRefusedReplaceUnderEachCondition(replaceOfUnsentReplace)

    @Test fun replacingABookingBeingSentSaysWhyUnderEachCondition() = showsTheRefusedReplaceUnderEachCondition(replaceWhileSending)

    @Test fun aRefusedOfflineReplaceKeepsThePageOpen() {
        val closes = mutableListOf<Boolean>()
        rule.setContent {
            BookingSaveOutcomeAlert(finished(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", replaceOfUnsentReplace, false)) { closes += it }
        }
        rule.onNodeWithTag("bookingSaveAlert.ok").performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), closes)
    }

    @Test fun theOutcomeAlertUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookingSaveOutcomeAlert(finished(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved", named, false)) {} }) { _ ->
            rule.onNodeWithTag("bookingSaveAlert.message").assertTextEquals(named)
            rule.onNodeWithTag("bookingSaveAlert.ok").assertUsable()
            rule.assertTextsNotCut("bookingSaveAlert")
        }
    }
}
