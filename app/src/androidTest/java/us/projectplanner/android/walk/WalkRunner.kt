package us.projectplanner.android.walk

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.util.Log
import androidx.test.runner.AndroidJUnitRunner
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory

/**
 * Starts the real app against the Firebase emulators, for [WholeAppWalkTest] only (`-PwholeAppWalk`).
 *
 * **It can never reach the production project.** Android asks the runner for the [Application] before it starts any content
 * provider, so the default [FirebaseApp] is made here, with a `demo-` project and invented keys, before Firebase's own
 * start-up (`FirebaseInitProvider`) looks: that one finds an app and never reads `google-services.json`. Before the app's
 * `onCreate`, every [FirebaseApp] is checked to be a `demo-` one, or the run stops ([requireDemo]). And no connection the app
 * makes itself leaves for anywhere but [ALLOWED_HOSTS] ([OnlyTheEmulatorsAnswer]): the website and Google's servers answer as
 * if they were not there. Every start of the walk proves that first ([requireCutOff]). This is the second lock: the phone's
 * own firewall lets nothing but the emulators through (scripts/whole-app-walk-lock.sh).
 */
class WalkRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application {
        ProxySelector.setDefault(OnlyTheEmulators)
        URL.setURLStreamHandlerFactory(OnlyTheEmulatorsAnswer(URL("https://$STORAGE/")))
        requireStorageOfTheEmulators()
        val app = super.newApplication(cl, className, context)
        check(PROJECT.startsWith("demo-"))
        FirebaseApp.initializeApp(
            BeforeItsOwnContext(app),
            FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("A" + "0".repeat(38)).setStorageBucket("$PROJECT.appspot.com").build(),
        )
        requireDemo(app)
        FirebaseAuth.getInstance().useEmulator(HOST, 9099)
        FirebaseFirestore.getInstance().useEmulator(HOST, 8080)
        return app
    }

    override fun callApplicationOnCreate(app: Application) {
        requireDemo(app)
        super.callApplicationOnCreate(app)
        requireDemo(app)
    }

    /** While the [app] is being made it is not yet anybody's `applicationContext`; Firebase asks for one. */
    private class BeforeItsOwnContext(private val app: Application) : Application() {
        init {
            attachBaseContext(app.baseContext)
        }

        override fun getApplicationContext(): Context = app.applicationContext ?: this
        override fun registerActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) = app.registerActivityLifecycleCallbacks(callback)
        override fun unregisterActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) = app.unregisterActivityLifecycleCallbacks(callback)
        override fun registerComponentCallbacks(callback: ComponentCallbacks?) = app.registerComponentCallbacks(callback)
        override fun unregisterComponentCallbacks(callback: ComponentCallbacks?) = app.unregisterComponentCallbacks(callback)

        /**
         * Android files a receiver under the context's owner, which is set just after `newApplication`: Firebase's messaging
         * registers one before that and takes it off after it, so Android does not find it. It is spent by then either way.
         */
        override fun unregisterReceiver(receiver: BroadcastReceiver?) {
            runCatching { super.unregisterReceiver(receiver) }.onFailure { Log.i(TAG, "receiver from before the app: ${it.message}") }
        }
    }

    /**
     * For what does not go through [OnlyTheEmulatorsAnswer]. Not enough by itself: when the proxies it names fail, Android's
     * own `HttpURLConnection` goes on to try without one, so an address "blocked" here alone is still reached.
     */
    private object OnlyTheEmulators : ProxySelector() {
        private val nowhere = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 9)))

        override fun select(uri: URI): List<Proxy> {
            if (uri.host in ALLOWED_HOSTS) return listOf(Proxy.NO_PROXY)
            Log.i(TAG, "no proxy for: ${uri.host}")
            return nowhere
        }

        override fun connectFailed(uri: URI?, address: SocketAddress?, error: IOException?) = Unit
    }

    /**
     * Every `https:` connection the app opens. An address that is not one of [ALLOWED_HOSTS] is a closed port of this phone
     * instead, so nothing of the request leaves it and the app sees what it sees without a network. (`http:` ones go to the
     * emulators only: the walk's network_security_config allows no other.)
     *
     * Google's file store is the Storage emulator. The emulator's own links are `http:` ones, which the rulebook rightly never
     * opens (`safeExternalUrl`), so with `useEmulator` no stored photo or file could be shown. This way the links are as in
     * real use; the app is not even made unless that is in place ([requireStorageOfTheEmulators]). [builtIn] was made before
     * this, so it keeps the phone's own way for the addresses that may be reached.
     */
    private class OnlyTheEmulatorsAnswer(private val builtIn: URL) : URLStreamHandlerFactory {
        override fun createURLStreamHandler(protocol: String): URLStreamHandler? = if (protocol.equals("https", ignoreCase = true)) Https() else null

        private inner class Https : URLStreamHandler() {
            private fun open(url: URL): URLConnection {
                val host = url.host.lowercase()
                if (host == STORAGE) return URL("http://$HOST:9199${url.file}").openConnection()
                if (host in ALLOWED_HOSTS) return URL(builtIn, url.toExternalForm()).openConnection()
                Log.i(TAG, "blocked: $host")
                return URL(builtIn, "https://127.0.0.1:9/").openConnection(Proxy.NO_PROXY)
            }

            override fun openConnection(url: URL): URLConnection = open(url)
            override fun openConnection(url: URL, proxy: Proxy): URLConnection = open(url)
            override fun getDefaultPort() = 443
        }
    }

    companion object {
        const val TAG = "WALK"
        const val PROJECT = "demo-pp-walk"

        /** The runner machine, as the phone emulator reaches it. */
        const val HOST = "10.0.2.2"

        /** Where a stored file's link points; see [OnlyTheEmulatorsAnswer]. */
        const val STORAGE = "firebasestorage.googleapis.com"

        /** The emulators. Bank holidays and map pictures are the outside world too: here the app has to do without. */
        private val ALLOWED_HOSTS = setOf(HOST, "localhost", "127.0.0.1")

        /**
         * Stops the run if an address that is not allowed answers. Asked of an address made for examples, never of the real
         * website. Not on the main thread.
         */
        fun requireCutOff() {
            val answer = try {
                (URL("https://example.com/").openConnection() as HttpURLConnection).run {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    responseCode
                }
            } catch (_: IOException) {
                null
            }
            check(answer == null) { "The phone reached an address outside the walk (it answered $answer). Nothing was run." }
        }

        /** Stops the run unless a link to Google's file store opens the emulator's. Looks at where it would go; nothing is sent. */
        private fun requireStorageOfTheEmulators() {
            val goesTo = URL("https://$STORAGE/v0/b/$PROJECT.appspot.com/o").openConnection().url
            check(goesTo.host == HOST && goesTo.port == 9199) { "A stored file's link goes to $goesTo, not to the Storage emulator. Nothing was run." }
        }

        /** Stops the run unless Firebase is the invented project and nothing else. */
        fun requireDemo(context: Context) {
            val projects = FirebaseApp.getApps(context).map { it.options.projectId }
            check(projects.isNotEmpty() && projects.all { it == PROJECT && it.startsWith("demo-") }) { "Not the emulators' project: $projects. Nothing was run." }
        }
    }
}
