package us.projectplanner.android.ui.applock

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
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
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.offline.OfflineFrame
import us.projectplanner.android.ui.offline.OfflineSyncUi

/**
 * Review of #62: a dialog that opens by itself while the app lock (or its privacy cover) is up must not be added above
 * the lock's window. It waits, and shows once the app is unlocked.
 */
@RunWith(AndroidJUnit4::class)
class AppLockDeferralTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val covering = mutableStateOf(true)

    private fun unlock() {
        rule.runOnIdle { covering.value = false }
        rule.waitForIdle()
    }

    @Test fun theMainWindowIsCoveredWhileLocked() {
        var taps = 0
        rule.setContent {
            AppLockMainWindowCover(covering.value) {
                Button(onClick = { taps++ }, modifier = Modifier.fillMaxSize().testTag("under.button")) { Text("Bookings") }
            }
        }
        // Covered: the page-coloured sheet is there, the content is hidden from the tree, and a tap does not reach it.
        rule.onNodeWithTag("appLock.mainWindowCover").assertIsDisplayed().performClick()
        rule.onNodeWithTag("under.button").assertDoesNotExist()
        rule.onNodeWithText("Bookings").assertDoesNotExist()
        assertEquals(0, taps)
        unlock()
        rule.onNodeWithTag("appLock.mainWindowCover").assertDoesNotExist()
        rule.onNodeWithTag("under.button").assertIsDisplayed().performClick()
        assertEquals(1, taps)
    }

    @Test fun aRefusedReplayAlertWaitsForTheUnlock() {
        val entry = OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", kotlinx.serialization.json.JsonObject(emptyMap()), 0L)
        val ui = OfflineSyncUi(refused = listOf(RefusedReplay(entry, "This was deleted on another device.", 0L)))
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                OfflineFrame(ui = ui, pendingSyncLabel = null, onRetryNow = {}, onRetry = {}, onDiscard = {}, onAcknowledge = {}) {}
            }
        }
        rule.onNodeWithText("This was deleted on another device.").assertDoesNotExist()
        unlock()
        rule.onNodeWithText("This was deleted on another device.").assertIsDisplayed()
        rule.onNodeWithTag("offlineBanner.refusedOK").assertIsDisplayed()
    }

    @Test fun aBookingAnswerAlertWaitsForTheUnlock() {
        val notice = BookingEditRouting.Notice(1, BookingEditRouting.Outcome.DeletedWithWarning("Inside a signed timesheet."))
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                BookingEditNotice(notice, onShownId = {}, tag = "notice")
            }
        }
        rule.onNodeWithText("Inside a signed timesheet.").assertDoesNotExist()
        unlock()
        rule.onNodeWithText("Inside a signed timesheet.").assertIsDisplayed()
    }
}
