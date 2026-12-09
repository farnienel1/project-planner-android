package us.projectplanner.android

import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import us.projectplanner.android.ui.AppRoot
import us.projectplanner.android.ui.offline.NotSyncedOpener
import us.projectplanner.android.ui.push.PushTapInbox
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var pushTaps: PushTapInbox
    @Inject lateinit var notSynced: NotSyncedOpener

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
}
