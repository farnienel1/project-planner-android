package us.projectplanner.android.ui.home

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where this phone keeps an admin's chosen Home figures (iOS `UserDefaults.standard`, `HomeView.savePersistedAdminOverviewMetrics`):
 * on the phone only, never in Firestore. The key is the rulebook's (`homeOverviewMetricsStorageKey`); what was stored is
 * cleaned by the rulebook (`homeOverviewChosenMetrics`), never here.
 */
interface HomeMetricsStore {
    /** The stored ids, or null when nothing (or nothing readable) was stored under [key]. */
    fun get(key: String): List<String>?
    fun set(key: String, ids: List<String>)
}

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off). */
class SharedPreferencesHomeMetricsStore(context: Context) : HomeMetricsStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(key: String): List<String>? {
        val raw = prefs.getString(key, null) ?: return null
        val list = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return null
        return list.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    override fun set(key: String, ids: List<String>) {
        prefs.edit { putString(key, JsonArray(ids.map(::JsonPrimitive)).toString()) }
    }

    private companion object {
        const val FILE = "home"
    }
}
