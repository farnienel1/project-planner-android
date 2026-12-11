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

    private fun signedIn(key: String = a, count: Int? = 3, clears: Boolean? = false): AppIconNumber.Start {
        val start = number.sessionStarted(key)
        number.clearsOnForegroundRead(clears)
        number.unreadChanged(start, count)
        return start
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
        val first = signedIn(key = AppIconNumber.sessionKey("u1", "orgA"), count = 5)
        val second = number.sessionStarted(AppIconNumber.sessionKey("u2", "orgA"))
        assertNull(number.numberForPost())
        // A late answer for the previous session is ignored.
        number.unreadChanged(first, 7)
        assertNull(number.numberForPost())
        number.unreadChanged(second, 2)
        assertEquals(2, number.numberForPost())
    }

    @Test fun theCountGoesWhenTheSessionEnds() {
        // A switch starts, or a gate shows, or the screen goes: nothing is posted with company A's count meanwhile.
        val start = signedIn(key = a, count = 5)
        number.sessionEnded(start)
        assertNull(number.numberForPost())
        // A late answer for A after it ended is ignored.
        number.unreadChanged(start, 6)
        assertNull(number.numberForPost())
        assertEquals(0, cleared)
    }

    @Test fun anOldSessionEndingLeavesTheNewOne() {
        val first = signedIn(key = a, count = 5)
        val second = number.sessionStarted(b)
        number.unreadChanged(second, 2)
        // A's host is disposed after B's started: B's count stays.
        number.sessionEnded(first)
        assertEquals(2, number.numberForPost())
    }

    @Test fun theSameAccountInAnotherCompanyIsAnotherSession() {
        val first = signedIn(key = a, count = 5)
        val second = number.sessionStarted(b)
        // A late answer for the same person in company A is not company B's count.
        number.unreadChanged(first, 9)
        assertNull(number.numberForPost())
        number.unreadChanged(second, 1)
        assertEquals(1, number.numberForPost())
    }

    @Test fun aRecreatedActivityKeepsTheNumberWhenTheOldStartEndsLate() {
        // Rotation, dark mode or a font change: the host starts again with the same session before the old one's
        // `finally` has run.
        val first = number.sessionStarted(a)
        number.clearsOnForegroundRead(false)
        val second = number.sessionStarted(a)
        number.sessionEnded(first)
        number.unreadChanged(second, 3)
        assertEquals(3, number.numberForPost())
        // A late answer from the first start is ignored too.
        number.unreadChanged(first, 8)
        assertEquals(3, number.numberForPost())
    }

    @Test fun signOutClearsThePostedNotificationsAndTheCount() {
        val start = signedIn(count = 4)
        number.signedOut()
        assertEquals(1, cleared)
        assertNull(number.numberForPost())
        // A late answer after sign-out is ignored.
        number.unreadChanged(start, 4)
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
