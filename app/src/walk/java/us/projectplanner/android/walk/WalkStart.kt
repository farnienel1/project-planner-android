package us.projectplanner.android.walk

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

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
            ProxySelector.setDefault(OnlyTheEmulators)
            FirebaseApp.initializeApp(
                app,
                FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("A" + "0".repeat(38)).setStorageBucket("$PROJECT.appspot.com").build(),
            )
            FirebaseAuth.getInstance().useEmulator(HOST, 9099)
            FirebaseFirestore.getInstance().useEmulator(HOST, 8080)
            FirebaseStorage.getInstance().useEmulator(HOST, 9199)
        }
        check(FirebaseApp.getApps(app).all { it.options.projectId == PROJECT }) { "Not the emulators' project. Nothing was started." }
        return true
    }

    private object OnlyTheEmulators : ProxySelector() {
        /** A closed port of this phone: the connection fails at once, as without a network. */
        private val nowhere = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 9)))

        override fun select(uri: URI): List<Proxy> = if (uri.host in ALLOWED) listOf(Proxy.NO_PROXY) else nowhere
        override fun connectFailed(uri: URI?, address: SocketAddress?, error: IOException?) = Unit
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    private companion object {
        const val PROJECT = "demo-pp-walk"
        const val HOST = "10.0.2.2"
        val ALLOWED = setOf(HOST, "localhost", "127.0.0.1", "date.nager.at", "tile.openstreetmap.org")
    }
}
