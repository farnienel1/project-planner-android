package us.projectplanner.android.ui.offline

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/** "Change not saved" over the app: a booking refused late, and a save that failed once its page had been left ([LateReason]). */
@RunWith(AndroidJUnit4::class)
class LateRefusalAlertTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val booking = "This change couldn't be saved. Please check the booking and try again."
    private val title = "Change not saved"

    @Test fun itSaysWhyUnderWhatItWasAbout() {
        val rules = rule.activity.getString(R.string.engine_failed)
        val ui = mutableStateOf(LateRefusalUi(title, booking))
        var read = 0
        rule.setContent { LateRefusalAlert(ui.value) { read++ } }
        rule.onNodeWithText(title).assertExists()
        for ((shown, words) in listOf(
            LateRefusalUi(title, booking) to booking,
            LateRefusalUi(title, booking, LateReason.BookingOf("Sam Lee, Wed 9 Dec")) to "Sam Lee, Wed 9 Dec\n$booking",
            LateRefusalUi(title, booking, LateReason.BookingOf("Sam Lee, Wed 9 Dec"), listOf(LateReason.BookingOf("Ann Ay, Thu 10 Dec"))) to
                "Sam Lee, Wed 9 Dec\nAnn Ay, Thu 10 Dec\n$booking",
            LateRefusalUi(title, null, LateReason.Words("You don't have permission")) to "You don't have permission",
            LateRefusalUi(title, null, LateReason.Words("You don't have permission", about = "Acme Ltd")) to "Acme Ltd\nYou don't have permission",
            LateRefusalUi(title, null, LateReason.Own(R.string.deadline_not_allowed, about = "First fix")) to "First fix\n" + rule.activity.getString(R.string.deadline_not_allowed),
            LateRefusalUi(title, null, LateReason.Own(R.string.job_form_error_failed_project, about = " ", detail = "Offline")) to
                rule.activity.getString(R.string.job_form_error_failed_project, "Offline"),
            LateRefusalUi(title, null, LateReason.NoRules(about = "Ann Ay")) to "Ann Ay\n$rules",
        )) {
            ui.value = shown
            rule.waitForIdle()
            rule.onNodeWithTag("lateRefusal.message").assertTextEquals(words)
        }
        rule.onNodeWithTag("lateRefusal.ok").performClick()
        rule.waitForIdle()
        assertEquals(1, read)
    }

    /** A Replace, or a delete, that worked: "Booking deleted" and the warning, not "Change not saved". */
    @Test fun aWarningAboutAChangeThatWasMadeStandsUnderItsOwnTitle() {
        val ui = mutableStateOf(LateRefusalUi(title, null, LateReason.Warning(R.string.booking_deleted, "This day is on a signed timesheet.")))
        rule.setContent { LateRefusalAlert(ui.value) {} }
        rule.onNodeWithText(rule.activity.getString(R.string.booking_deleted)).assertExists()
        rule.onNodeWithText(title).assertDoesNotExist()
        rule.onNodeWithTag("lateRefusal.message").assertTextEquals("This day is on a signed timesheet.")
        // An audit saved, or kept on the phone, once its page had gone; without a name its title is enough.
        ui.value = LateRefusalUi(title, null, LateReason.Warning(R.string.site_audit_saved, "Site audit · Mill Lane", R.string.site_audit_kept_note))
        rule.waitForIdle()
        rule.onNodeWithText("Saved").assertExists()
        rule.onNodeWithTag("lateRefusal.message").assertTextEquals("Site audit · Mill Lane\n" + rule.activity.getString(R.string.site_audit_kept_note))
        ui.value = LateRefusalUi(title, null, LateReason.Warning(R.string.site_audit_saved, ""))
        rule.waitForIdle()
        rule.onNodeWithTag("lateRefusal.message").assertDoesNotExist()
    }

    @Test fun itReadsUnderEachPhoneCondition() = rule.showUnderEachCondition(
        content = { LateRefusalAlert(LateRefusalUi(title, null, LateReason.Words("Ben Cole: This booking could not be saved. Already saved: Ann Admin. The rest were not saved.", about = "Some bookings not saved\nTue 15 Dec")), onOk = {}) },
    ) {
        rule.assertTextsNotCut("lateRefusal")
        rule.onNodeWithTag("lateRefusal.ok").assertUsable()
    }
}
