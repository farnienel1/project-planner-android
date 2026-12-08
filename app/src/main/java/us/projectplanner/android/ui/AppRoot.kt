package us.projectplanner.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.ui.home.HomeScreen
import us.projectplanner.android.ui.settings.SettingsScreen
import us.projectplanner.android.ui.startup.EngineFailedScreen
import us.projectplanner.android.ui.startup.StartingScreen
import us.projectplanner.android.ui.startup.StartupViewModel
import us.projectplanner.android.ui.startup.UnsupportedPhoneScreen

@Serializable data object HomeRoute

@Serializable data object SettingsRoute

/**
 * The gates come first, in the order iOS checks them. This skeleton has the rule-engine gate only; sign-in,
 * organisation, forced update (§18) and lapsed subscription (§19) arrive with the Firebase slice.
 */
@Composable
fun AppRoot(startup: StartupViewModel = hiltViewModel()) {
    val state by startup.engineState.collectAsStateWithLifecycle()
    when (val s = state) {
        EngineState.Starting -> StartingScreen()
        is EngineState.Unsupported -> UnsupportedPhoneScreen()
        is EngineState.Failed -> EngineFailedScreen(onRetry = startup::retry)
        is EngineState.Ready -> MainNavigation()
    }
}

@Composable
private fun MainNavigation() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = HomeRoute) {
        composable<HomeRoute> { HomeScreen(onOpenSettings = { nav.navigate(SettingsRoute) }) }
        composable<SettingsRoute> { SettingsScreen(onBack = { nav.popBackStack() }) }
    }
}
