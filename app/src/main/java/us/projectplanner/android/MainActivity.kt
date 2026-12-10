package us.projectplanner.android

import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.os.Build
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import us.projectplanner.android.ui.AppRoot
import us.projectplanner.android.ui.applock.AndroidDeviceLock
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.offline.NotSyncedOpener
import us.projectplanner.android.ui.push.PushTapInbox
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

/**
 * A [FragmentActivity] (a ComponentActivity with fragments) because the app lock's BiometricPrompt needs one (parity A6).
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var pushTaps: PushTapInbox
    @Inject lateinit var notSynced: NotSyncedOpener
    @Inject lateinit var appLock: AppLockService
    @Inject lateinit var deviceLock: AndroidDeviceLock

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        watchAppLock()
        // A tapped push opens the app with the push's data as extras. Only on a fresh start: after a rotation or a
        // restore, or when Recents reopens the app with the old intent, the same push must not route again.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        // The "Not synced" notification opens its page and is never read as a push (RULEBOOK §2 1.86.0).
        if (savedInstanceState == null && !fromRecents && !notSynced.offer(intent)) pushTaps.offer(intent.extras)
        // Every screen starts with the navy header (iOS Midnight), so the status bar text is always light.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            // Always light for now: the shared page colours (`PPInk`) are fixed light, so Settings → Appearance offers
            // Light only and shows Dark / System as coming later.
            ProjectPlannerTheme(darkTheme = false) {
                AppRoot()
            }
        }
    }

    /** A push tapped while the app is open (single top) arrives here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!notSynced.offer(intent)) pushTaps.offer(intent.extras)
    }

    /**
     * The app lock follows this activity (iOS `scenePhase`): resumed is iOS `.active`, stopped is `.background`. While
     * the lock is on, Recents shows no picture of the app (iOS `AppPrivacyCover` in the app switcher): Android 13 and
     * later turn the Recents picture off; Android 10–12 have no such switch, so the window is marked secure, which also
     * blocks screenshots of the app while the lock is on.
     */
    private fun watchAppLock() {
        deviceLock.attach(this)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) = appLock.appDidBecomeActive()
            override fun onPause(owner: LifecycleOwner) = appLock.appWillResignActive()
            override fun onStop(owner: LifecycleOwner) = appLock.appDidEnterBackground()
            override fun onDestroy(owner: LifecycleOwner) = deviceLock.detach(this@MainActivity)
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                appLock.state.map { it.uid != null && it.enabled }.distinctUntilChanged().collect { hideFromRecents(it) }
            }
        }
    }

    private fun hideFromRecents(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!hide)
        } else if (hide) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
