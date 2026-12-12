package us.projectplanner.android.ui.tabs

import android.content.Context
import androidx.core.content.edit

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off). iOS: `UserDefaults`. */
class SharedPreferencesTabOrderStore(context: Context) : TabOrderStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(key: String): String? = if (prefs.contains(key)) prefs.getString(key, null) else null

    override fun set(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    private companion object {
        const val FILE = "layout"
    }
}
