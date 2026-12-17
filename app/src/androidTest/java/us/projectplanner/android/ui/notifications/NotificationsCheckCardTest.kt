package us.projectplanner.android.ui.notifications

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont

/**
 * My notifications › Notifications check (iOS `NotificationsCheckCard`, the permission row) on its own, in each of its
 * four states. The permission is the phone's (device state, not a rulebook answer), so the card is fed it directly.
 */
@RunWith(AndroidJUnit4::class)
class NotificationsCheckCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var opened = 0

    private fun show(permission: NotificationPermission?, largeFont: Boolean = false) = rule.setContent {
        val card = @Composable { Column { NotificationsCheckCard(NotificationsCheckUi(permission, onOpenSettings = { opened++ })) } }
        if (largeFont) SmallPhoneLargeFont(card) else card()
    }

    @Test fun checkAgainAndOpenSettingsEachDoTheirOwnThing() {
        var again = 0
        rule.setContent {
            Column {
                NotificationsCheckCard(
                    NotificationsCheckUi(
                        NotificationPermission.TurnedOff,
                        onOpenSettings = { opened++ },
                        push = PushCheckUi(tokenSuffix = "abcd", savedOnAccount = true),
                        onCheckAgain = { again++ },
                    ),
                )
            }
        }
        rule.onNodeWithTag("notificationsCheck.refresh").performClick()
        assertEquals("Check again", 1, again)
        assertEquals("Check again must not open the settings", 0, opened)
        rule.onNodeWithTag("notificationsCheck.openSettings").performClick()
        assertEquals("Open notification settings", 1, opened)
        assertEquals("Open notification settings must not check again", 1, again)
    }

    @Test fun whileItIsReadItSaysChecking() {
        show(null)
        rule.onNodeWithText("NOTIFICATIONS CHECK").assertIsDisplayed()
        rule.onNodeWithText("Permission").assertIsDisplayed()
        rule.onNodeWithTag("notificationsCheck.permission.value").assertTextEquals("Checking…")
        rule.onNodeWithTag("notificationsCheck.comingLater").assertIsDisplayed()
        rule.onNodeWithTag("notificationsCheck.openSettings").assertDoesNotExist()
    }

    @Test fun allowedHasNoSettingsButton() {
        show(NotificationPermission.Allowed)
        rule.onNodeWithTag("notificationsCheck.permission.value").assertTextEquals("Allowed")
        rule.onNodeWithTag("notificationsCheck.openSettings").assertDoesNotExist()
    }

    @Test fun notAskedYetHasNoSettingsButton() {
        show(NotificationPermission.NotAskedYet)
        rule.onNodeWithTag("notificationsCheck.permission.value").assertTextEquals("Not asked yet")
        rule.onNodeWithTag("notificationsCheck.openSettings").assertDoesNotExist()
    }

    @Test fun turnedOffOffersTheSettingsAsANamedButton() {
        show(NotificationPermission.TurnedOff)
        rule.onNodeWithTag("notificationsCheck.permission.value").assertTextEquals("Turned off in phone settings")
        rule.onNodeWithTag("notificationsCheck.openSettings")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertTextEquals("Open notification settings")
            .performClick()
        assertEquals(1, opened)
    }

    @Test fun atTwiceTheFontSizeTheValueDoesntRunIntoItsLabelAndTheButtonStillWorks() {
        show(NotificationPermission.TurnedOff, largeFont = true)
        val label = rule.onNodeWithText("Permission").assertIsDisplayed().getUnclippedBoundsInRoot()
        val value = rule.onNodeWithTag("notificationsCheck.permission.value").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("\"Permission\" ($label) runs into its value ($value)", label.right <= value.left)
        rule.onNodeWithTag("notificationsCheck.openSettings").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }
}
