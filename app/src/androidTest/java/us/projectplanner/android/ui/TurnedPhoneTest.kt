package us.projectplanner.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.booking.BookingConfirmationContent
import us.projectplanner.android.ui.components.clearOfTheSides
import us.projectplanner.android.ui.leave.DeclineDraft
import us.projectplanner.android.ui.leave.DeclineRequestDialog

/** A phone turned on its side: what stands at its sides, and questions and sheets taller than it is. */
@RunWith(AndroidJUnit4::class)
class TurnedPhoneTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** The camera on the left and Android's three buttons on the right; the status bar above is each page's own. */
    @Test fun aPageStandsBesideTheCameraAndTheThreeButtons() {
        val sides = WindowInsets(left = 40.dp, top = 24.dp, right = 48.dp, bottom = 0.dp)
        rule.setContent {
            Box(Modifier.size(300.dp, 200.dp).clearOfTheSides(sides)) {
                // A page inside a page: the room is taken once.
                Box(Modifier.fillMaxSize().clearOfTheSides(sides).testTag("page"))
            }
        }
        rule.onNodeWithTag("page").assertLeftPositionInRootIsEqualTo(40.dp).assertTopPositionInRootIsEqualTo(0.dp).assertWidthIsEqualTo(212.dp)
    }

    /** "Booking saved" cannot be swiped away, so its Done has to be reached on a phone on its side at the largest text. */
    @Test fun bookingSavedsDoneIsReachedOnItsSide() {
        var done = 0
        rule.setContent {
            OnPhone(2f, dark = false, size = DpSize(568.dp, 320.dp)) {
                BookingConfirmationContent("Booking saved", "The booking was saved and everybody on it can see it in their schedule now.") { done++ }
            }
        }
        rule.onNodeWithTag("bookingConfirmation.done").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, done)
    }

    /** The question's words and its reason scroll together, so a low window cuts neither off. */
    @Test fun declineRequestScrolls() {
        rule.setContent { DeclineRequestDialog(DeclineDraft("h1", "Ollie Op", "21 Dec 2026"), enabled = true, onReason = {}, onCancel = {}, onConfirm = {}) }
        rule.onNode(hasScrollAction() and hasAnyDescendant(hasTestTag("leave.reason"))).assertExists()
        rule.onNodeWithTag("leave.reason").scrollIntoReach().assertIsDisplayed()
        rule.onNodeWithTag("leave.decline.confirm").assertIsDisplayed()
    }
}
