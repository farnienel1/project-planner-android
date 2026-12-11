package us.projectplanner.android

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Says when the app comes back to the foreground: the first activity started after none was, but not the app's first
 * start and not a rotation (an activity stopped only to be made again). iOS: `UIApplication.willEnterForegroundNotification`,
 * which `SmartCacheService` answers with `refreshConnectionAndSync` (the offline replay, parity A81).
 */
class AppForegroundTracker(private val onForeground: () -> Unit) {
    private var started = 0
    private var launched = false
    private var rotating = false

    fun activityStarted() {
        started++
        if (started == 1) {
            if (launched && !rotating) onForeground()
            launched = true
        }
        rotating = false
    }

    fun activityStopped(changingConfigurations: Boolean) {
        if (started > 0) started--
        if (started == 0) rotating = changingConfigurations
    }
}

/** [AppForegroundTracker] fed from the app's activities (main thread). */
internal class AppForegroundCallbacks(private val tracker: AppForegroundTracker) : Application.ActivityLifecycleCallbacks {
    override fun onActivityStarted(activity: Activity) = tracker.activityStarted()
    override fun onActivityStopped(activity: Activity) = tracker.activityStopped(activity.isChangingConfigurations)
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
