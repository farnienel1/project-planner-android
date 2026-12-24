package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.DataHealth
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.rulebook.DataParitySummary
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.notifications.MyNotificationsContent
import us.projectplanner.android.ui.profile.MyProfileContent
import us.projectplanner.android.ui.showUnderEachCondition
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import us.projectplanner.android.ui.PhoneCondition

/**
 * Parity A18, A19, A21, A22, A25: the Settings pages' bar titles are iOS's. My Profile, My notifications, Sign-in &
 * password and Delete my account have iOS's inline title on the navy bar (`.navigationBarTitleDisplayMode(.inline)`,
 * `.ppNavyNavigationBar()`), a fixed 17 that does not grow with the text size, as UIKit's; Data health has the system
 * bar (iOS `DataHealthView` has no navy). Each title is whole and Back can be pressed at the largest text, in dark mode
 * and on a small phone.
 */
@RunWith(AndroidJUnit4::class)
class SettingsTitlesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun titleStaysWhole(tag: String, title: String, content: @Composable () -> Unit) {
        rule.showUnderEachCondition(content = content) {
            rule.onNodeWithTag("$tag.back").assertUsable()
            rule.onNodeWithTag("$tag.title").assertUsable().assertTextEquals(title).assertTextNotCut()
        }
    }

    @Test fun signInAndPassword() = titleStaysWhole("changePassword", "Sign-in & password") {
        ChangePasswordContent("Sign-in & password", PasswordForm(), blocked = null, onBack = {})
    }

    @Test fun deleteMyAccount() = titleStaysWhole("deleteMyAccount", "Delete your account?") {
        DeleteMyAccountContent(DeleteAccountForm(), blocked = null, onBack = {})
    }

    /** A gate's Delete my account: the same title, with "Close" in place of Back, still whole and pressable. */
    @Test fun deleteMyAccountOnAGateHasClose() {
        rule.showUnderEachCondition(content = { DeleteMyAccountContent(DeleteAccountForm(), blocked = null, onBack = {}, closeButton = true) }) {
            rule.onNodeWithTag("deleteMyAccount.close").assertUsable()
            rule.onNodeWithTag("deleteMyAccount.title").assertUsable().assertTextEquals("Delete your account?").assertTextNotCut()
            // Close (up to 1.3× at the largest text) never reaches under the title.
            val close = rule.onNodeWithTag("deleteMyAccount.close").fetchSemanticsNode().boundsInRoot
            val title = rule.onNodeWithTag("deleteMyAccount.title").fetchSemanticsNode().boundsInRoot
            assertTrue("Close ${close.right} overlaps the title ${title.left}", close.right <= title.left)
        }
    }

    @Test fun myNotifications() = titleStaysWhole("settingsNotificationsHub", "My notifications") {
        MyNotificationsContent(AccountLoad.Ready(listOf(NotificationToggle("bookedOntoJob", "Booked onto a job", "When you are booked", on = true))), onBack = {})
    }

    @Test fun myProfile() = titleStaysWhole("settingsProfileDetail", "My Profile") {
        MyProfileContent(AccountLoad.Loading, onBack = {})
    }

    @Test fun dataHealthHasTheSystemBar() {
        val summary = DataParitySummary("ok", "Data check: all lists match (checked 14:05)", emptyList())
        titleStaysWhole("dataHealth", "Data health") { DataHealthContent(AccountLoad.Ready(DataHealth(true, summary)), onBack = {}) }
        rule.onNodeWithTag("dataHealth.systemBar").assertExists()
    }

    @Test fun dataHealthsCheckStaysUsable() {
        val summary = DataParitySummary("warning", "Data check: 1 list does not match the server (checked 14:05)", listOf("Projects: server 7, this device 6"))
        var checks = 0
        rule.showUnderEachCondition(content = { DataHealthContent(AccountLoad.Ready(DataHealth(true, summary)), onBack = {}, onCheckNow = { checks++ }) }) {
            rule.onNodeWithTag("dataHealth.dataCheck.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("dataHealth.dataCheck.line.0").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("dataCheck.checkNow").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, checks)
    }
}
