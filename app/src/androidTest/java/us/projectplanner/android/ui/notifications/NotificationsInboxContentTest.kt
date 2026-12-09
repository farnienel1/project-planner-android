package us.projectplanner.android.ui.notifications

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.data.NotificationToggle
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class NotificationsInboxContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val row = InboxRow(
        id = "n1", type = "booked_onto_job", title = "Booked onto a job", message = "You are on Acme Street on Friday",
        detail = null, createdAtMs = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli(), isRead = false, destination = null,
    )

    @Test fun rowsShowAndOpen() {
        val opened = mutableListOf<String>()
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(listOf(row)), "Europe/London", onBack = {}, onOpen = { opened += it.id }) }
        rule.onNodeWithText("Booked onto a job").assertIsDisplayed()
        rule.onNodeWithTag("notifications.row.n1").performClick()
        assertEquals(listOf("n1"), opened)
    }

    @Test fun anEmptyInboxSaysSo() {
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(emptyList()), "Europe/London", onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("notifications.empty").assertIsDisplayed()
    }

    @Test fun myNotificationTogglesAreReadOnly() {
        val toggles = listOf(NotificationToggle("bookedOntoJob", "Booked onto a job", "When you are booked", on = false))
        rule.setContent { MyNotificationsContent(AccountLoad.Ready(toggles), onBack = {}) }
        rule.onNodeWithText("Booked onto a job").assertIsDisplayed()
        rule.onNodeWithTag("settingsNotificationsHub.row.bookedOntoJob.toggle").assertIsNotEnabled()
    }
}
