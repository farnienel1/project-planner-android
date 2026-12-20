package us.projectplanner.android.ui.home

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where this phone keeps a person's Home quick-action order (iOS `LocalLayoutPreferences`, `UserDefaults`
 * `homeQuickActionOrder.{uid}`) and whether Customise's "Quick actions" hint was shown (`homeQuickActionCustomizeHint.{uid}`):
 * on the phone only, never in Firestore, as [HomeMetricsStore]. What was stored is read by the rulebook
 * (`homeQuickActionLayout`), never cleaned here. The keys are iOS's: the rulebook has no storage-key export for them yet
 * (web proposal P301).
 */
interface HomeQuickActionStore {
    /** The stored ids under this person's key, or null when nothing (or nothing readable) was stored. */
    fun order(uid: String): List<String>?
    fun setOrder(uid: String, ids: List<String>)
    fun hintShown(uid: String): Boolean
    fun markHintShown(uid: String)

    companion object {
        /** iOS `LocalLayoutPreferences.quickActionOrderKey(userId:)`. */
        fun orderKey(uid: String) = "homeQuickActionOrder.$uid"

        /** iOS `HomeView.quickActionCustomizeHintKey`. */
        fun hintKey(uid: String) = "homeQuickActionCustomizeHint.$uid"
    }
}

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off), the file [HomeMetricsStore] uses. */
class SharedPreferencesHomeQuickActionStore(context: Context) : HomeQuickActionStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun order(uid: String): List<String>? {
        val raw = prefs.getString(HomeQuickActionStore.orderKey(uid), null) ?: return null
        val list = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return null
        return list.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    override fun setOrder(uid: String, ids: List<String>) {
        prefs.edit { putString(HomeQuickActionStore.orderKey(uid), JsonArray(ids.map(::JsonPrimitive)).toString()) }
    }

    override fun hintShown(uid: String): Boolean = prefs.getBoolean(HomeQuickActionStore.hintKey(uid), false)

    override fun markHintShown(uid: String) {
        prefs.edit { putBoolean(HomeQuickActionStore.hintKey(uid), true) }
    }

    private companion object {
        const val FILE = "home"
    }
}
