package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.MyNotificationsContent
import us.projectplanner.android.ui.notifications.NotificationsEdit
import us.projectplanner.android.ui.profile.MyProfileContent
import us.projectplanner.android.ui.profile.ProfileEdit

/**
 * iOS `settingsUnsavedLeave` on the three own-account edit pages (known issue #48): Back with an unsaved draft asks
 * "Unsaved changes" with Cancel / Continue; Back with nothing changed leaves at once.
 */
@RunWith(AndroidJUnit4::class)
class UnsavedLeaveContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var left = 0

    private fun assertAsksThenLeaves(backTag: String) {
        rule.onNodeWithTag(backTag).performClick()
        rule.onNodeWithText("Unsaved changes").assertIsDisplayed()
        rule.onNodeWithText("You have changes that have not been saved. Leave this page and discard them?").assertIsDisplayed()
        assertEquals(0, left)
        rule.onNodeWithTag("settingsUnsavedLeave.cancel").performClick()
        rule.onNodeWithTag("settingsUnsavedLeave.alert").assertDoesNotExist()
        assertEquals(0, left)
        rule.onNodeWithTag(backTag).performClick()
        rule.onNodeWithTag("settingsUnsavedLeave.continue").performClick()
        assertEquals(1, left)
    }

    /** Known issue #1554: each of the three pages, its save ended while a notice's page covers it: a tab is shown without a question. */
    @Test fun aSaveThatEndsUnderANoticeLeavesNothingToAskAbout() {
        var unsaved = true
        var shown by mutableIntStateOf(0)
        val tabs = mutableListOf<String>()
        lateinit var nav: Navigator
        rule.setContent {
            PageHost(
                selectTab = { tabs += it },
                tabs = { LocalNavigator.current.let { SideEffect { nav = it } }; Text("Tabs", Modifier.testTag("tabs")) },
                page = { page ->
                    if (page.route == Routes.WARNINGS) Text("Pushed page", Modifier.testTag("pushed"))
                    else when (shown) {
                        0 -> ChangePasswordContent("Sign-in & password", PasswordForm(current = "a"), blocked = null, onBack = {}, stillUnsaved = { unsaved })
                        1 -> MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(mobile = "0711"), stillUnsaved = { unsaved })
                        else -> MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, edit = NotificationsEdit(draft = mapOf("bookedOntoJob" to true)), stillUnsaved = { unsaved })
                    }
                },
            )
        }
        for (page in 0..2) {
            unsaved = true
            rule.runOnIdle { shown = page; nav.open(Routes.MY_PROFILE) }
            rule.runOnIdle { nav.showTab("Home") }
            rule.onNodeWithTag("mainTab.discard.keep").performClick()
            rule.runOnIdle { nav.openPush(Page(Routes.WARNINGS)) }
            rule.onNodeWithTag("pushed").assertIsDisplayed()
            unsaved = false
            rule.runOnIdle { nav.showTab("Home") }
            rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
            rule.onNodeWithTag("tabs").assertIsDisplayed()
            assertEquals(page + 1, tabs.size)
        }
    }

    @Test fun changePasswordAsksBeforeLeavingWhatWasTyped() {
        rule.setContent { ChangePasswordContent("Sign-in & password", PasswordForm(current = "a"), blocked = null, onBack = { left++ }) }
        assertAsksThenLeaves("changePassword.back")
    }

    @Test fun anEmptyChangePasswordLeavesAtOnce() {
        rule.setContent { ChangePasswordContent("Sign-in & password", PasswordForm(), blocked = null, onBack = { left++ }) }
        rule.onNodeWithTag("changePassword.back").performClick()
        rule.onNodeWithTag("settingsUnsavedLeave.alert").assertDoesNotExist()
        assertEquals(1, left)
    }

    private val toggle = NotificationToggle("bookedOntoJob", "Booked onto a job", "When you are booked", on = false)

    @Test fun myNotificationsAsksBeforeLeavingAFlippedSwitch() {
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = { left++ }, edit = NotificationsEdit(draft = mapOf("bookedOntoJob" to true)))
        }
        assertAsksThenLeaves("settingsNotificationsHub.back")
    }

    @Test fun myNotificationsWithNothingFlippedLeavesAtOnce() {
        rule.setContent { MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = { left++ }) }
        rule.onNodeWithTag("settingsNotificationsHub.back").performClick()
        assertEquals(1, left)
    }

    private fun profile() = MyProfile(
        displayName = "Ann Smith", email = "ann@example.com", mobile = "0700", photoUrl = null, organizationName = "Acme",
        rateBasis = null, rate = null, employment = null, qualifications = emptyList(), billingVisible = false,
        vat = "", utr = "", exportOptionLabel = "Include tax IDs", mobileSaved = "0700",
    )

    @Test fun myProfileAsksBeforeLeavingAnUnsavedNumber() {
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile()), onBack = { left++ }, edit = ProfileEdit(mobile = "0711")) }
        assertAsksThenLeaves("settingsProfileDetail.back")
    }

    @Test fun myProfileWithNothingChangedLeavesAtOnce() {
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile()), onBack = { left++ }) }
        rule.onNodeWithTag("settingsProfileDetail.back").performClick()
        assertEquals(1, left)
    }

    @Test fun theAlertDoesNotComeBackAfterThePageBecameCleanWhileItWasOpen() {
        val dirty = mutableStateOf(true)
        rule.setContent {
            UnsavedLeaveGuard(dirty = dirty.value, onLeave = { left++ }) { back ->
                TextButton(onClick = back, modifier = Modifier.testTag("guard.back")) { Text("Back") }
            }
        }
        rule.onNodeWithTag("guard.back").performClick()
        rule.onNodeWithTag("settingsUnsavedLeave.alert").assertIsDisplayed()
        // A save finishes while the alert is open: the page is clean, so the alert goes.
        rule.runOnIdle { dirty.value = false }
        rule.onNodeWithTag("settingsUnsavedLeave.alert").assertDoesNotExist()
        // The next keystroke makes it dirty again: no alert until Back is pressed.
        rule.runOnIdle { dirty.value = true }
        rule.waitForIdle()
        rule.onNodeWithTag("settingsUnsavedLeave.alert").assertDoesNotExist()
        assertEquals(0, left)
        rule.onNodeWithTag("guard.back").performClick()
        rule.onNodeWithTag("settingsUnsavedLeave.alert").assertIsDisplayed()
        rule.onNodeWithTag("settingsUnsavedLeave.continue").performClick()
        assertEquals(1, left)
    }
}
