package us.projectplanner.android.ui.notifications

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.push.PushTestResult
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * My notifications › Notifications check (iOS `NotificationsCheckCard`) on its own: the permission row in each of its
 * four states, and the push rows with "Send test notification" and "Check again". The permission is the phone's (device
 * state, not a rulebook answer) and the test's result comes from `PushTestSender`, so the card is fed them directly.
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

    @Test fun sendTestSendsAndItsResultShowsUnderTheButtons() {
        var sent = 0
        var again = 0
        var push by mutableStateOf(PushCheckUi(tokenSuffix = "…abc123", savedOnAccount = true))
        rule.setContent {
            Column {
                NotificationsCheckCard(
                    NotificationsCheckUi(
                        NotificationPermission.Allowed,
                        push = push,
                        onCheckAgain = { again++ },
                        onSendTest = { sent++ },
                    ),
                )
            }
        }
        rule.onNodeWithTag("notificationsCheck.result").assertDoesNotExist()
        rule.onNodeWithText("later update", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("notificationsCheck.footer").assertIsDisplayed()
        rule.onNodeWithTag("notificationsCheck.sendTest")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertTextEquals("Send test notification")
            .performClick()
        assertEquals("Send test notification", 1, sent)
        assertEquals("Send test must not check again", 0, again)
        push = push.copy(sending = true)
        rule.onNodeWithTag("notificationsCheck.sendTest").assertTextEquals("Sending…").assertIsNotEnabled()
        push = push.copy(sending = false, testResult = PushTestResult.Sent)
        rule.onNodeWithTag("notificationsCheck.result").assertTextEquals("Sent — check your phone in a minute.")
        push = push.copy(testResult = PushTestResult.RulesUnavailable)
        rule.onNodeWithTag("notificationsCheck.result").assertTextEquals("Couldn't load the rules — try again")
    }

    @Test fun atTwiceTheFontSizeBothButtonsStillShowAndWork() {
        var sent = 0
        var again = 0
        rule.setContent {
            SmallPhoneLargeFont {
                Column {
                    NotificationsCheckCard(
                        NotificationsCheckUi(
                            NotificationPermission.Allowed,
                            push = PushCheckUi(tokenSuffix = "…abc123", savedOnAccount = true),
                            onCheckAgain = { again++ },
                            onSendTest = { sent++ },
                        ),
                    )
                }
            }
        }
        rule.onNodeWithTag("notificationsCheck.sendTest").assertIsDisplayed().performClick()
        rule.onNodeWithTag("notificationsCheck.refresh").assertIsDisplayed().performClick()
        assertEquals(1, sent)
        assertEquals(1, again)
    }

    @Test fun whileItIsReadItSaysChecking() {
        show(null)
        rule.onNodeWithText("NOTIFICATIONS CHECK").assertIsDisplayed()
        rule.onNodeWithText("Permission").assertIsDisplayed()
        rule.onNodeWithTag("notificationsCheck.permission.value").assertTextEquals("Checking…")
        rule.onNodeWithText("later update", substring = true).assertDoesNotExist()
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
        // The value goes under its label when their longest words have no room side by side (`TwoSides`).
        assertTrue("\"Permission\" ($label) runs into its value ($value)", label.right <= value.left || label.bottom <= value.top)
        rule.onNodeWithTag("notificationsCheck.permission.value").assertTextNotCut()
        rule.onNodeWithTag("notificationsCheck.openSettings").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test fun lastSavedShowsItsWordsAndEachConditionStaysUsable() {
        var push by mutableStateOf(PushCheckUi(tokenSuffix = "…abc123", savedOnAccount = true))
        val value = "notificationsCheck.lastSaved.value"
        rule.showUnderEachCondition(content = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NotificationsCheckCard(NotificationsCheckUi(NotificationPermission.TurnedOff, push = push))
            }
        }) { condition ->
            push = push.copy(lastSaved = null, testResult = PushTestResult.Sent)
            rule.onNodeWithTag(value).assertUsable().assertTextEquals("Not this session").also { if (condition.dark) it.assertStandsOutInDark() }
            push = push.copy(lastSaved = LastSavedText.At("24 Dec 2026, 09:05"))
            rule.onNodeWithTag(value).assertUsable().assertTextEquals("24 Dec 2026, 09:05").assertTextNotCut()
            push = push.copy(lastSaved = LastSavedText.RulesUnavailable)
            rule.onNodeWithTag(value).assertTextEquals("Couldn't load the rules — try again").assertTextNotCut()
            for (tag in listOf("notificationsCheck.token.value", "notificationsCheck.saved.value", "notificationsCheck.sendTest",
                "notificationsCheck.refresh", "notificationsCheck.result", "notificationsCheck.openSettings")) {
                rule.onNodeWithTag(tag).assertUsable()
            }
        }
    }
}
