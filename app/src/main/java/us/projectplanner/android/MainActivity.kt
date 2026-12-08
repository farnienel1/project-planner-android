package us.projectplanner.android

import android.os.Bundle
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import us.projectplanner.android.ui.AppRoot
import us.projectplanner.android.ui.settings.AppearanceStore
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** The colour mode chosen in Settings → Appearance (kept on this phone). */
    @Inject lateinit var appearance: AppearanceStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every screen starts with the navy header (iOS Midnight), so the status bar text is always light.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            val choice by appearance.choice.collectAsStateWithLifecycle()
            val dark = when (choice) {
                ThemeChoice.Light -> false
                ThemeChoice.Dark -> true
                ThemeChoice.System -> isSystemInDarkTheme()
            }
            ProjectPlannerTheme(darkTheme = dark) {
                AppRoot()
            }
        }
    }
}
