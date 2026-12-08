package us.projectplanner.android

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import us.projectplanner.android.rulebook.RulebookEngine
import javax.inject.Inject

@HiltAndroidApp
class ProjectPlannerApp : Application() {
    @Inject lateinit var engine: RulebookEngine

    /** Lives as long as the app. */
    val appScope = CoroutineScope(SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        // Firebase itself starts from google-services.json before this runs; App Check goes in before any read.
        installAppCheck()
        // Warm the rule engine in the background at launch (about 0.6–0.7 s); screens wait for it to be ready.
        appScope.launch { engine.start() }
    }
}
