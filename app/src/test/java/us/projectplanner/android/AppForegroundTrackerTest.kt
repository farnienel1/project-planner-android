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
}
