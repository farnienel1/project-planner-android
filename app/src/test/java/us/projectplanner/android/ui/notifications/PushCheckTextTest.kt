package us.projectplanner.android.ui.notifications

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.push.PushTestResult

/** My notifications › Notifications check, "Saved to your account" (A15; iOS `NotificationsCheckCard.savedText`). */
class PushCheckTextTest {
    @Test fun savedReadsYes() {
        assertEquals(R.string.notifications_check_saved_yes to null, savedOnAccountText(PushCheckUi("…abc123", savedOnAccount = true)))
    }

    @Test fun notSavedShowsTheLastSaveError() {
        assertEquals(R.string.notifications_check_saved_no to null, savedOnAccountText(PushCheckUi("…abc123", savedOnAccount = false)))
        assertEquals(
            R.string.notifications_check_saved_no_error to "denied",
            savedOnAccountText(PushCheckUi("…abc123", savedOnAccount = false, saveError = "denied")),
        )
    }

    @Test fun aReadThatCouldNotBeMadeIsNeverShownAsAnAnswer() {
        assertEquals(R.string.notifications_check_no_token_yet to null, savedOnAccountText(PushCheckUi(null)))
        assertEquals(R.string.notifications_check_checking to null, savedOnAccountText(PushCheckUi("…abc123", checking = true)))
        assertEquals(R.string.notifications_check_cant_check_offline to null, savedOnAccountText(PushCheckUi("…abc123", saveError = "x")))
    }

    @Test fun theTestsResultUsesTheIPhonesWords() {
        // iOS `sendTemporaryPushDiagnosticToCurrentUser`'s words.
        assertEquals(null, pushTestText(null))
        assertEquals(R.string.notifications_check_test_sent to emptyList<String>(), pushTestText(PushTestResult.Sent))
        assertEquals(R.string.notifications_check_test_pending to listOf("Pending sync"), pushTestText(PushTestResult.PendingSync("Pending sync")))
        assertEquals(R.string.notifications_check_test_no_org to emptyList<String>(), pushTestText(PushTestResult.NoOrganisation))
        assertEquals(R.string.notifications_check_test_not_signed_in to emptyList<String>(), pushTestText(PushTestResult.NotSignedIn))
        assertEquals(
            R.string.notifications_check_test_mismatch to listOf("uid-a", "uid-b"),
            pushTestText(PushTestResult.AccountMismatch("uid-a", "uid-b")),
        )
        assertEquals(R.string.notifications_check_test_failed to listOf("denied"), pushTestText(PushTestResult.Failed("denied")))
        assertEquals(R.string.notifications_check_test_failed_plain to emptyList<String>(), pushTestText(PushTestResult.Failed(null)))
    }

    @Test fun noRulebookAnswerSaysSoAndOfflineShowsTheRulebooksWords() {
        assertEquals(R.string.engine_failed to emptyList<String>(), pushTestText(PushTestResult.RulesUnavailable))
        assertEquals(
            R.string.notifications_check_test_failed to listOf("Connect to the internet to change this"),
            pushTestText(PushTestResult.OnlineOnly("Connect to the internet to change this")),
        )
    }
}
