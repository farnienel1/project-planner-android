package us.projectplanner.android

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.graphics.Color
import android.os.Build
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import us.projectplanner.android.ui.components.AppNameInitials
import us.projectplanner.android.ui.components.LocalNameInitials
import us.projectplanner.android.ui.feedback.FeedbackHost
import us.projectplanner.android.ui.offline.NotSyncedOpener
import us.projectplanner.android.ui.push.PushTapInbox
import us.projectplanner.android.ui.settings.AppearancePreference
import us.projectplanner.android.ui.theme.PPAppearance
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
    @Inject lateinit var appearance: AppearancePreference
    @Inject lateinit var nameInitials: AppNameInitials

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        watchAppLock()
        // A tapped push opens the app with the push's data as extras. Only on a fresh start: after a rotation or a
        // restore, or when Recents reopens the app with the old intent, the same push must not route again.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        // The "Not synced" notification opens its page and is never read as a push (RULEBOOK §2 1.86.0).
        if (savedInstanceState == null && !fromRecents && !notSynced.offer(intent)) pushTaps.offer(intent.extras)
        applyAppearance()
        setContent {
            // Settings → Appearance (iOS `applyToKeyWindows()`): the whole app follows it, gates, the app lock and the
            // privacy cover included (they are drawn inside this theme). Generated PDFs and .xlsx files never read it.
            val dark = PPAppearance.isDark
            DisposableEffect(dark) {
                windowColours(dark)
                onDispose {}
            }
            ProjectPlannerTheme {
                CompositionLocalProvider(LocalNameInitials provides nameInitials.names) { AppRoot() }
            }
        }
    }

    /**
     * The saved mode and the phone's own mode, read on every create. The phone switching between light and dark
     * recreates this activity, so "System" follows it at once (iOS `.unspecified`). From here on the window behind
     * Compose and the system bars follow the app's mode. The starting window (and the Android 12+ splash) is drawn by
     * the system before this runs, from the phone's own mode (`values` / `values-night`), so a phone in the other mode
     * can show its own colour for a moment at launch (known issue #83).
     */
    private fun applyAppearance() {
        PPAppearance.systemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        PPAppearance.choice = appearance.load()
        windowColours(PPAppearance.isDark)
    }

    /**
     * The window behind Compose and the system bars, in the app's mode. Runs at create and again whenever the mode
     * changes (Settings → Appearance), so the window never keeps the old mode's colour.
     *
     * Every screen starts with the navy header (iOS Midnight), the same in both modes, so the status bar icons are
     * always light. The navigation bar sits on the page or the tab bar, so its icons follow the app's mode, not the
     * phone's (Android's default would follow the phone, which is wrong when the person picked a mode). With gesture
     * navigation the bar stays clear; with three-button navigation Android adds its own scrim.
     */
    private fun windowColours(dark: Boolean) {
        window.setBackgroundDrawable(ColorDrawable(if (dark) Color.BLACK else WINDOW_LIGHT))
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(NAV_LIGHT_SCRIM, NAV_DARK_SCRIM) { dark },
        )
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
            override fun onResume(owner: LifecycleOwner) {
                // Outcome haptics play on this window while it is showing (feedback guide §3).
                FeedbackHost.attach(window.decorView)
                appLock.appDidBecomeActive()
            }
            override fun onPause(owner: LifecycleOwner) {
                FeedbackHost.detach(window.decorView)
                appLock.appWillResignActive()
            }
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

    private companion object {
        /** `@color/window_background` (light). */
        val WINDOW_LIGHT = Color.rgb(0xF2, 0xF2, 0xF7)

        /**
         * androidx.activity's own default scrims. `SystemBarStyle.auto` uses them only below Android 10; this app starts
         * at Android 10, where the bar is clear with gesture navigation and Android draws its own scrim behind three
         * buttons. Kept so the call matches androidx's defaults.
         */
        val NAV_LIGHT_SCRIM = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
        val NAV_DARK_SCRIM = Color.argb(0x80, 0x1B, 0x1B, 0x1B)
    }
}
