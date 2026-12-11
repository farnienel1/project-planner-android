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

    private val a = AppIconNumber.sessionKey("u1", "orgA")
    private val b = AppIconNumber.sessionKey("u1", "orgB")

    private fun signedIn(key: String = a, count: Int? = 3, clears: Boolean? = false) {
        number.sessionStarted(key)
        number.clearsOnForegroundRead(clears)
        number.unreadChanged(key, count)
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
        number.sessionStarted(a)
        assertNull(number.numberForPost())
    }

    @Test fun aNewSessionDropsThePreviousCount() {
        signedIn(key = AppIconNumber.sessionKey("u1", "orgA"), count = 5)
        number.sessionStarted(AppIconNumber.sessionKey("u2", "orgA"))
        assertNull(number.numberForPost())
        // A late answer for the previous session is ignored.
        number.unreadChanged(AppIconNumber.sessionKey("u1", "orgA"), 7)
        assertNull(number.numberForPost())
        number.unreadChanged(AppIconNumber.sessionKey("u2", "orgA"), 2)
        assertEquals(2, number.numberForPost())
    }

    @Test fun theCountGoesWhenTheSessionEnds() {
        // A switch starts, or a gate shows, or the screen goes: nothing is posted with company A's count meanwhile.
        signedIn(key = a, count = 5)
        number.sessionEnded(a)
        assertNull(number.numberForPost())
        // A late answer for A after it ended is ignored.
        number.unreadChanged(a, 6)
        assertNull(number.numberForPost())
        assertEquals(0, cleared)
    }

    @Test fun anOldSessionEndingLeavesTheNewOne() {
        signedIn(key = a, count = 5)
        number.sessionStarted(b)
        number.unreadChanged(b, 2)
        // A's host is disposed after B's started: B's count stays.
        number.sessionEnded(a)
        assertEquals(2, number.numberForPost())
    }

    @Test fun theSameAccountInAnotherCompanyIsAnotherSession() {
        signedIn(key = a, count = 5)
        number.sessionStarted(b)
        // A late answer for the same person in company A is not company B's count.
        number.unreadChanged(a, 9)
        assertNull(number.numberForPost())
        number.unreadChanged(b, 1)
        assertEquals(1, number.numberForPost())
    }

    @Test fun signOutClearsThePostedNotificationsAndTheCount() {
        signedIn(count = 4)
        number.signedOut()
        assertEquals(1, cleared)
        assertNull(number.numberForPost())
        // A late answer after sign-out is ignored.
        number.unreadChanged(a, 4)
        assertNull(number.numberForPost())
    }

    @Test fun whenTheRulebookSaysItClearsAPostWhileOpenHasNoNumber() {
        signedIn(count = 3, clears = true)
        assertEquals(3, number.numberForPost())
        number.foregroundChanged(true)
        // While open, a notification carries no number (iOS sets 0 while active)…
        assertNull(number.numberForPost())
        number.foregroundChanged(false)
        assertEquals(3, number.numberForPost())
        // …and nothing already posted is removed ("Not synced" stays, as on iOS).
        assertEquals(0, cleared)
    }

    @Test fun comingToTheFrontNeverRemovesNotifications() {
        signedIn(count = 3, clears = false)
        number.foregroundChanged(true)
        number.foregroundChanged(false)
        number.foregroundChanged(true)
        number.clearsOnForegroundRead(true)
        assertEquals(0, cleared)
    }
}
