package us.projectplanner.android.crash

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.BuildConfig

/**
 * Crash reports (owner's request of 23 Dec 2026) are collected from release builds only: the debug build these tests
 * run on says no to Crashlytics in its manifest, so a developer's or tester's crash is never sent.
 */
@RunWith(AndroidJUnit4::class)
class CrashReportsOffInDebugTest {
    @Test fun theDebugBuildCollectsNoCrashReports() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertEquals("debug", BuildConfig.BUILD_TYPE)
        assertEquals(false, info.metaData.getBoolean("firebase_crashlytics_collection_enabled", true))
    }
}
