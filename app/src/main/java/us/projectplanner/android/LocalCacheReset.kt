package us.projectplanner.android

import android.content.Context
import android.content.Intent
import us.projectplanner.android.data.CacheClearMarker

/** [CacheClearMarker] in this app's own preferences, written with `commit` so it is on the phone before a restart. */
class SharedPreferencesCacheClearMarker(context: Context) : CacheClearMarker {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun requested(): String? = prefs.getString(KEY, null)

    override fun request(uid: String) {
        prefs.edit().putString(KEY, uid).commit()
    }

    override fun done() {
        prefs.edit().remove(KEY).commit()
    }

    override fun keptFor(): Set<String> = prefs.getStringSet(KEPT_FOR, null)?.toSet().orEmpty()

    override fun keepFor(uids: Set<String>) {
        prefs.edit().putStringSet(KEPT_FOR, uids.toSet()).commit()
    }

    private companion object {
        const val FILE = "local_cache_reset"
        const val KEY = "clearCachesAfterSignOutOf"
        const val KEPT_FOR = "cacheKeptForUnsentChangesOf"
    }
}

/** Starts the app again from its first screen in a new process, after a sign-out marked the cache for clearing. */
fun interface AppRestart {
    fun now()
}

/** The real one: opens the launcher screen in a new task, then ends this process; the system starts a new one. */
class ProcessAppRestart(private val context: Context) : AppRestart {
    override fun now() {
        val app = context.applicationContext
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component
        if (launch != null) app.startActivity(Intent.makeRestartActivityTask(launch))
        Runtime.getRuntime().exit(0)
    }
}
