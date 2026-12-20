package us.projectplanner.android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle

/**
 * Says when the app comes back to the foreground: the first activity started after none was, but not a rotation (an
 * activity stopped only to be made again), and not the first start of a process launched to show the app (launch
 * already sends the queue). A process started in the background (a push, a scheduled job) counts the person's first
 * open as a foreground, as iOS posts `willEnterForegroundNotification` when an app launched in the background is opened.
 * iOS: `UIApplication.willEnterForegroundNotification`, which `SmartCacheService` answers with `refreshConnectionAndSync`
 * (the offline replay, parity A81).
 *
 * [onBackground] is told when the last activity stops for good (not for a rotation): the app has left the screen.
 *
 * @param startedInForeground false when the process was started in the background.
 */
class AppForegroundTracker(
    startedInForeground: Boolean = true,
    private val onBackground: () -> Unit = {},
    private val onForeground: () -> Unit,
) {
    private var started = 0
    private var launched = !startedInForeground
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
        val wasStarted = started > 0
        if (started > 0) started--
        if (started == 0) rotating = changingConfigurations
        if (wasStarted && started == 0 && !changingConfigurations) onBackground()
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

/**
 * True when this process was started to show the app (its importance is foreground while `Application.onCreate` runs);
 * false when it was started in the background, for example by a push.
 */
internal fun processStartedInForeground(): Boolean {
    val info = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(info)
    return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
}
