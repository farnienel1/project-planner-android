package us.projectplanner.android.ui.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The app-icon number (wave 8 slice 6) only passes the rulebook's answers on: `unreadNotificationBadgeCount` and
 * `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND`. With no answer, no number. Sign-out clears the posted notifications.
 */
class AppIconNumberTest {
    private var cleared = 0
    private val number = AppIconNumber { cleared++ }

    private fun signedIn(uid: String = "u1", count: Int? = 3, clears: Boolean? = false) {
        number.sessionStarted(uid)
        number.clearsOnForegroundRead(clears)
        number.unreadChanged(uid, count)
    }

    @Test fun aPostedNotificationCarriesTheRulebookCount() {
        signedIn(count = 3)
        assertEquals(3, number.numberForPost())
        number.foregroundChanged(true)
        // False today: the icon is the unread count while the app is open too (iOS 1.79.0).
        assertEquals(3, number.numberForPost())
        assertEquals(0, cleared)
    }

    @Test fun noCountAnswerMeansNoNumber() {
        signedIn(count = null)
        assertNull(number.numberForPost())
    }

    @Test fun noForegroundAnswerMeansNoNumber() {
        signedIn(count = 3, clears = null)
        assertNull(number.numberForPost())
    }

    @Test fun nothingUnreadLeavesTheNumberUnset() {
        signedIn(count = 0)
        assertNull(number.numberForPost())
    }

    @Test fun beforeTheInboxAnswersThereIsNoNumber() {
        number.clearsOnForegroundRead(false)
        number.sessionStarted("u1")
        assertNull(number.numberForPost())
    }

    @Test fun aNewSessionDropsThePreviousCount() {
        signedIn(uid = "u1", count = 5)
        number.sessionStarted("u2")
        assertNull(number.numberForPost())
        // A late answer for the previous session is ignored.
        number.unreadChanged("u1", 7)
        assertNull(number.numberForPost())
        number.unreadChanged("u2", 2)
        assertEquals(2, number.numberForPost())
    }

    @Test fun signOutClearsThePostedNotificationsAndTheCount() {
        signedIn(count = 4)
        number.signedOut()
        assertEquals(1, cleared)
        assertNull(number.numberForPost())
        // A late answer after sign-out is ignored.
        number.unreadChanged("u1", 4)
        assertNull(number.numberForPost())
    }

    @Test fun whenTheRulebookSaysItClearsComingToTheFrontClears() {
        signedIn(count = 3, clears = true)
        assertEquals(3, number.numberForPost())
        number.foregroundChanged(true)
        assertEquals(1, cleared)
        // While open, a notification carries no number (iOS sets 0 while active).
        assertNull(number.numberForPost())
        number.foregroundChanged(false)
        assertEquals(3, number.numberForPost())
        assertEquals(1, cleared)
    }

    @Test fun whenItDoesNotClearComingToTheFrontLeavesTheNotifications() {
        signedIn(count = 3, clears = false)
        number.foregroundChanged(true)
        number.foregroundChanged(false)
        number.foregroundChanged(true)
        assertEquals(0, cleared)
    }

    @Test fun anAnswerThatArrivesWhileOpenClearsAtOnce() {
        number.sessionStarted("u1")
        number.foregroundChanged(true)
        number.clearsOnForegroundRead(true)
        assertEquals(1, cleared)
    }
}
