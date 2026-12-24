package us.projectplanner.android.ui.pay

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.UnfinishedExports

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off). */
class SharedPreferencesUnfinishedExports(context: Context) : UnfinishedExports {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // `commit`: on disk before the first sheet is stamped.
    override fun start(owner: String, names: List<String>) = prefs.edit(commit = true) { putString(owner, JsonArray(names.map(::JsonPrimitive)).toString()) }

    override fun end(owner: String) = prefs.edit { remove(owner) }

    override fun names(owner: String): List<String>? = prefs.getString(owner, null)?.let { stored ->
        runCatching { (Json.parseToJsonElement(stored) as JsonArray).map { (it as JsonPrimitive).content } }.getOrDefault(emptyList())
    }

    override fun clear() = prefs.edit { clear() }

    private companion object {
        const val FILE = "unfinished_timesheet_exports"
    }
}
