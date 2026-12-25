package us.projectplanner.android.ui.offline

import android.content.Context
import androidx.core.content.edit
import us.projectplanner.android.data.offline.LastSyncedStore

/** [LastSyncedStore] in the app's own preferences on this phone. iOS: `UserDefaults`, `offline_last_synced_at_{org}`. */
class SharedPreferencesLastSyncedStore(context: Context) : LastSyncedStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(organizationId: String): Long? = prefs.getLong(KEY + organizationId, 0L).takeIf { it > 0 }

    override fun set(organizationId: String, atMs: Long) = prefs.edit { putLong(KEY + organizationId, atMs) }

    private companion object {
        const val FILE = "offline"
        const val KEY = "offline_last_synced_at_"
    }
}
