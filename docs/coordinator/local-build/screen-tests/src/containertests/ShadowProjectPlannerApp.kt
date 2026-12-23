package containertests

import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowApplication
import org.robolectric.util.ReflectionHelpers.ClassParameter
import us.projectplanner.android.ProjectPlannerApp

/**
 * Robolectric starts the app before its content providers, where a phone starts Firebase's provider first. So Firebase
 * is started here, with a project that does not exist: the screen tests can never reach the live one.
 */
@Implements(ProjectPlannerApp::class)
class ShadowProjectPlannerApp : ShadowApplication() {
    @RealObject lateinit var app: ProjectPlannerApp

    @Implementation
    fun onCreate() {
        val nowhere = FirebaseOptions.Builder()
            .setProjectId("demo-no-project")
            .setApplicationId("1:100000000000:android:0000000000000000000001")
            .setApiKey("not-a-key")
            .setGcmSenderId("100000000000")
            .setStorageBucket("demo-no-project.invalid")
            .build()
        // Tests share a process, and Firebase stays from one to the next.
        if (FirebaseApp.getApps(app).isEmpty()) FirebaseApp.initializeApp(app, nowhere)
        Shadow.directlyOn<Unit, ProjectPlannerApp>(app, ProjectPlannerApp::class.java, "onCreate", *emptyArray<ClassParameter<*>>())
    }
}
