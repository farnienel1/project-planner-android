package us.projectplanner.android.ui.shell

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The booking toast (iOS `ContentView`'s top overlay): the row's message in full on the green fill, at the largest
 * text, in dark mode and on a small phone. Look only: which row raises it is [BookingToastTracker]'s (JVM test).
 */
@RunWith(AndroidJUnit4::class)
class BookingToastContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val message = "You've been booked on C1 One Street for Monday 21 December, 08:00 to 16:30"

    @Test fun theToastShowsTheWholeMessageUnderEachCondition() = rule.showUnderEachCondition(content = {
        Box(Modifier.fillMaxSize().background(PPInk.Page)) { BookingToastBanner(message) }
    }) {
        rule.onNodeWithTag("bookingToast").assertUsable()
        rule.onNodeWithText(message).assertIsDisplayed()
        rule.assertTextsNotCut("bookingToast")
    }
}
