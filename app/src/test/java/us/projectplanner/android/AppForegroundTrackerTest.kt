package us.projectplanner.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** When the app counts as back in the foreground (the offline replay's trigger, A81; iOS `willEnterForegroundNotification`). */
class AppForegroundTrackerTest {
    private var count = 0
    private val tracker = AppForegroundTracker { count++ }

    @Test fun theFirstStartIsNotAReturn() {
        tracker.activityStarted()
        assertEquals(0, count)
    }

    @Test fun comingBackAfterEveryActivityStoppedIsAReturn() {
        tracker.activityStarted()
        tracker.activityStopped(changingConfigurations = false)
        tracker.activityStarted()
        assertEquals(1, count)
        tracker.activityStopped(changingConfigurations = false)
        tracker.activityStarted()
        assertEquals(2, count)
    }

    @Test fun aRotationIsNotAReturn() {
        tracker.activityStarted()
        tracker.activityStopped(changingConfigurations = true)
        tracker.activityStarted()
        assertEquals(0, count)
        // The next real return still counts.
        tracker.activityStopped(changingConfigurations = false)
        tracker.activityStarted()
        assertEquals(1, count)
    }

    @Test fun movingBetweenActivitiesIsNotAReturn() {
        tracker.activityStarted()
        tracker.activityStarted()
        tracker.activityStopped(changingConfigurations = false)
        assertEquals(0, count)
    }

    /** Started in the background (a push): the person's first open is a foreground, as iOS `willEnterForeground`. */
    @Test fun aProcessStartedInTheBackgroundCountsTheFirstOpen() {
        val background = AppForegroundTracker(startedInForeground = false) { count++ }
        background.activityStarted()
        assertEquals(1, count)
        background.activityStopped(changingConfigurations = true)
        background.activityStarted()
        assertEquals(1, count)
    }

    /** The last activity stopping for good is the app leaving the screen; a rotation or moving between activities is not. */
    @Test fun leavingTheAppIsToldButNotARotationOrAMoveBetweenActivities() {
        var left = 0
        val t = AppForegroundTracker(onBackground = { left++ }) { count++ }
        t.activityStarted()
        t.activityStopped(changingConfigurations = true)
        assertEquals(0, left)
        t.activityStarted()
        t.activityStarted()
        t.activityStopped(changingConfigurations = false)
        assertEquals(0, left)
        t.activityStopped(changingConfigurations = false)
        assertEquals(1, left)
        // A stray stop with nothing started tells nothing.
        t.activityStopped(changingConfigurations = false)
        assertEquals(1, left)
        t.activityStarted()
        assertEquals(1, count)
    }
}
