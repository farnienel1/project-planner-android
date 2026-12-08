package us.projectplanner.android

import android.os.Bundle
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import us.projectplanner.android.ui.AppRoot
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
}
