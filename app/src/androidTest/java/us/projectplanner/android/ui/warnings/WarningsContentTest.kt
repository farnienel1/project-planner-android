package us.projectplanner.android.ui.warnings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ClashBooking
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.offline.ActionGate

@RunWith(AndroidJUnit4::class)
class WarningsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val clash = ClashCard("b1|b2", "operative", "2026-12-08", "Ollie Op", listOf(
        ClashBooking("b1", "C1 One", "07:30", "16:00", "8h"),
        ClashBooking("b2", "C2 Two", "07:30", "16:00", "8h"),
    ))
    private val old = ClashCard("b3|b4", "operative", "2026-12-01", "Mia Manager", emptyList())

    private val sorts = mutableListOf<String>()
    private val approved = mutableListOf<String>()
    private val unapproved = mutableListOf<String>()
    private val removed = mutableListOf<Pair<String, String>>()
    private val actions = WarningsContentActions(
        onApprove = { approved += it },
        onUnapprove = { unapproved += it },
        onRemove = { card, booking -> removed += card to booking },
    )
    private fun show(ui: WarningsUi, message: WarningsMessage? = null) =
        rule.setContent { WarningsContent(ui, onClose = {}, onSort = { sorts += it }, actions = actions, message = message) }

    // The rulebook's own words for Sam's qualification (`qualificationExpiryRows`, run with node).
    private val qualification = NoticeRow("qual-op1-cscs", NoticeRow.QUALIFICATION, "2026-12-05", "Qualification expired", "Sam Hill's CSCS expired 3 days ago")
    private val offline = ActionGate.Disabled("Connect to the internet to change this")

    @Test fun aClashCardListsItsBookings() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithText("Warnings").assertIsDisplayed()
        rule.onNodeWithTag("warnings.hero").assertIsDisplayed()
        rule.onNodeWithText("All · 1").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2"))
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2").assertIsDisplayed()
        rule.onNodeWithText("C2 Two").assertIsDisplayed()
    }

    @Test fun theSortChipsAskForTheOtherOrder() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.sort.newest").performClick()
        assertEquals(listOf("newest"), sorts)
    }

    @Test fun nothingActiveSaysSoAndListsTheApproved() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", "Couldn't use the saved number of days.", false))
        rule.onNodeWithText("No active warnings").assertIsDisplayed()
        rule.onNodeWithTag("warnings.fallback").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4"))
        rule.onNodeWithText("Approved clashes").assertIsDisplayed()
    }

    @Test fun aBookingWithNoTimesShowsItsHoursOnly() {
        // `slotInterval` null (an overtime slot when the day ends at 20:00 or later): no time range, never a blank screen.
        val late = ClashCard("b5|b6", "operative", "2026-12-08", "Ollie Op", listOf(
            ClashBooking("b5", "C1 One", null, null, "2h"),
            ClashBooking("b6", "C2 Two", "07:30", "16:00", "8h"),
        ))
        show(WarningsUi.Ready(listOf(late), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b5|b6"))
        rule.onNodeWithTag("warnings.clash.b5|b6.booking.b5").assertIsDisplayed()
        rule.onNodeWithText("2h").assertIsDisplayed()
    }

    @Test fun approveForWeeklyReportAsksWithTheClashKey() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve"))
        rule.onNodeWithText("Approve for weekly report").assertIsDisplayed()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").performClick()
        assertEquals(listOf("b1|b2"), approved)
    }

    @Test fun offlineApproveAndUnapproveAreGreyedWithTheRulebooksWords() {
        show(WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, approveGate = offline))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve"))
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.offline").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4.unapprove"))
        rule.onNodeWithTag("warnings.approved.b3|b4.unapprove").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.approved.b3|b4.offline").assertIsDisplayed()
    }

    @Test fun unapproveAsksWithTheKeyAndSpinsWhileItRuns() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4.unapprove"))
        rule.onNodeWithText("Un-approve").assertIsEnabled()
        rule.onNodeWithTag("warnings.approved.b3|b4.unapprove").performClick()
        assertEquals(listOf("b3|b4"), unapproved)
    }

    @Test fun anUnapproveRunningShowsProgress() {
        val other = ClashCard("b7|b8", "operative", "2026-12-02", "Ollie Op", emptyList())
        show(WarningsUi.Ready(emptyList(), listOf(old, other), "oldest", null, false, unapproving = "b3|b4"))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4.busy"))
        rule.onNodeWithTag("warnings.approved.b3|b4.busy").assertIsDisplayed()
        // One at a time (iOS `unapprovingKey`).
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b7|b8.unapprove"))
        rule.onNodeWithTag("warnings.approved.b7|b8.unapprove").assertIsNotEnabled()
    }

    @Test fun theTrashConfirmsThenAsksWithTheClashAndTheBooking() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, removable = setOf("b2")))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.booking.b2"))
        // Only the booking the person may delete has the trash.
        assertEquals(0, rule.onAllNodes(hasTestTag("warnings.clash.b1|b2.booking.b1.delete")).fetchSemanticsNodes().size)
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2.delete").performClick()
        rule.onNodeWithText("Delete this booking?").assertIsDisplayed()
        rule.onNodeWithTag("warnings.delete.keep").performClick()
        assertEquals(emptyList<Pair<String, String>>(), removed)
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2.delete").performClick()
        rule.onNodeWithTag("warnings.delete.confirm").performClick()
        assertEquals(listOf("b1|b2" to "b2"), removed)
    }

    @Test fun offlineTheTrashIsGreyed() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, trashGate = offline, removable = setOf("b2")))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.booking.b2"))
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2.delete").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.delete.offline").assertIsDisplayed()
    }

    @Test fun aQualificationRowShowsTheRulebooksWordsAndItsFilter() {
        show(WarningsUi.Ready(listOf(qualification, clash), emptyList(), "oldest", null, false))
        rule.onNodeWithText("Qualifications · 1").assertIsDisplayed()
        rule.onNodeWithText("Clashes · 1").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.qual-op1-cscs"))
        rule.onNodeWithText("Qualification expired").assertIsDisplayed()
        rule.onNodeWithText("Sam Hill's CSCS expired 3 days ago").assertIsDisplayed()
        rule.onNodeWithTag("warnings.filter.qualifications").performClick()
        assertEquals(0, rule.onAllNodes(hasTestTag("warnings.clash.b1|b2")).fetchSemanticsNodes().size)
        rule.onNodeWithTag("warnings.filter.clashes").performClick()
        assertEquals(0, rule.onAllNodes(hasTestTag("warnings.notice.qual-op1-cscs")).fetchSemanticsNodes().size)
    }

    /** The snackbar stays up for its short duration; the clock is driven by hand so it is read while showing. */
    @Test fun aRefusedApproveSaysIosWords() {
        rule.mainClock.autoAdvance = false
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), WarningsMessage(1, WarningsMessageKind.APPROVE_REFUSED))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Only admins and managers can approve clashes.").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        show(WarningsUi.RulesUnavailable)
        rule.onNodeWithTag("warnings.rulesUnavailable").assertIsDisplayed()
    }
}
