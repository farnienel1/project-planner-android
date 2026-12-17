package us.projectplanner.android.ui.notifications

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.R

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
}
