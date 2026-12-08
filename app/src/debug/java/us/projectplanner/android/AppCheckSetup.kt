package us.projectplanner.android

import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Debug builds: the App Check debug provider. On first launch it prints a debug token to Logcat
 * ("Enter this debug secret into the allow list"); the owner adds it in Firebase console → App Check → Apps →
 * Manage debug tokens. App Check is monitoring only, so nothing is refused without it.
 */
internal fun installAppCheck() {
    Firebase.appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
}
