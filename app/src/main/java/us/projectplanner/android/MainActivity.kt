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
import us.projectplanner.android.ui.push.PushTapInbox
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var pushTaps: PushTapInbox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A tapped push opens the app with the push's data as extras. Only on a fresh start: after a rotation or a
        // restore the same intent comes back and must not route again.
        if (savedInstanceState == null) pushTaps.offer(intent.extras)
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
        pushTaps.offer(intent.extras)
    }
}
