package us.projectplanner.android.walk

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory
import kotlin.concurrent.thread

/**
 * The walk's own build only (`-PwholeAppWalk`; no other build has this file): the app started from its icon, without the test
 * runner, also talks to the Firebase emulators and to nothing else. Steps 52 and 62 of docs/release/PHONE_WALKTHROUGH.md
 * stop the app and open it again, which no test inside the app can do (scripts/whole-app-walk-hand.py).
 *
 * Android starts it before Firebase's own start-up (`initOrder` in the walk's AndroidManifest.xml). Started by `WalkRunner`,
 * Firebase is there already and this only checks it is the invented project.
 */
class WalkStart : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = checkNotNull(context)
        if (FirebaseApp.getApps(app).isEmpty()) {
            URL.setURLStreamHandlerFactory(OnlyTheEmulatorsAnswer(URL("https://$STORAGE/")))
            requireCutOff()
            FirebaseApp.initializeApp(
                app,
                FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("A" + "0".repeat(38)).setStorageBucket("$PROJECT.appspot.com").build(),
            )
            FirebaseAuth.getInstance().useEmulator(HOST, 9099)
            FirebaseFirestore.getInstance().useEmulator(HOST, 8080)
        }
        check(FirebaseApp.getApps(app).all { it.options.projectId == PROJECT }) { "Not the emulators' project. Nothing was started." }
        return true
    }

    /** As `WalkRunner.OnlyTheEmulatorsAnswer`, which is in the tests and not there now: any other address is a closed port of this phone. */
    private class OnlyTheEmulatorsAnswer(private val builtIn: URL) : URLStreamHandlerFactory {
        override fun createURLStreamHandler(protocol: String): URLStreamHandler? = if (protocol.equals("https", ignoreCase = true)) Https() else null

        private inner class Https : URLStreamHandler() {
            private fun open(url: URL): URLConnection {
                val host = url.host.lowercase()
                if (host == STORAGE) return URL("http://$HOST:9199${url.file}").openConnection()
                if (host in ALLOWED) return URL(builtIn, url.toExternalForm()).openConnection()
                return URL(builtIn, "https://127.0.0.1:9/").openConnection(Proxy.NO_PROXY)
            }

            override fun openConnection(url: URL): URLConnection = open(url)
            override fun openConnection(url: URL, proxy: Proxy): URLConnection = open(url)
            override fun getDefaultPort() = 443
        }
    }

    /** The app does not start if an address that is not allowed answers (an address made for examples, never the real website). */
    private fun requireCutOff() {
        var answer: Int? = null
        thread {
            try {
                answer = (URL("https://example.com/").openConnection() as HttpURLConnection).run { connectTimeout = 3_000; readTimeout = 3_000; responseCode }
            } catch (_: IOException) {
            }
        }.join()
        check(answer == null) { "The phone reached an address outside the walk. The app was not started." }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    private companion object {
        const val PROJECT = "demo-pp-walk"
        const val HOST = "10.0.2.2"
        const val STORAGE = "firebasestorage.googleapis.com"
        val ALLOWED = setOf(HOST, "localhost", "127.0.0.1")
    }
}
