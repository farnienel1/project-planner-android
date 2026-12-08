package us.projectplanner.android.ui.warnings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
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

@RunWith(AndroidJUnit4::class)
class WarningsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val clash = ClashCard("b1|b2", "operative", "2026-12-08", "Ollie Op", listOf(
        ClashBooking("b1", "C1 One", "07:30", "16:00", "8h"),
        ClashBooking("b2", "C2 Two", "07:30", "16:00", "8h"),
    ))
    private val old = ClashCard("b3|b4", "operative", "2026-12-01", "Mia Manager", emptyList())

    private val sorts = mutableListOf<String>()
    private fun show(ui: WarningsUi) = rule.setContent { WarningsContent(ui, onClose = {}, onSort = { sorts += it }) }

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

    @Test fun noRulesSaysSo() {
        show(WarningsUi.RulesUnavailable)
        rule.onNodeWithTag("warnings.rulesUnavailable").assertIsDisplayed()
    }
}
