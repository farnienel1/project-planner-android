package us.projectplanner.android.ui.home

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where this phone keeps a person's Home quick-action order and whether Customise's "Quick actions" hint was shown: on
 * the phone only, never in Firestore, as [HomeMetricsStore] (iOS `LocalLayoutPreferences`, `UserDefaults`). The keys are
 * the rulebook's (`homeQuickActionOrderStorageKey(uid)`, `homeQuickActionHintStorageKey(uid)`, RULEBOOK 1.141.0 §38,
 * P301), passed in by [HomeQuickActionsViewModel]; this store only reads and writes under them. What was stored is read
 * by the rulebook (`homeQuickActionLayout`), never cleaned here.
 */
interface HomeQuickActionStore {
    /** The stored ids under [key], or null when nothing (or nothing readable) was stored. */
    fun order(key: String): List<String>?
    fun setOrder(key: String, ids: List<String>)
    fun hintShown(key: String): Boolean
    fun markHintShown(key: String)
}

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off), the file [HomeMetricsStore] uses. */
class SharedPreferencesHomeQuickActionStore(context: Context) : HomeQuickActionStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun order(key: String): List<String>? {
        val raw = prefs.getString(key, null) ?: return null
        val list = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return null
        return list.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    override fun setOrder(key: String, ids: List<String>) {
        prefs.edit { putString(key, JsonArray(ids.map(::JsonPrimitive)).toString()) }
    }

    override fun hintShown(key: String): Boolean = prefs.getBoolean(key, false)

    override fun markHintShown(key: String) {
        prefs.edit { putBoolean(key, true) }
    }

    private companion object {
        const val FILE = "home"
    }
}
