package us.projectplanner.android.ui.pay

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.NoteDraft
import us.projectplanner.android.data.NoteDrafts

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off). */
class SharedPreferencesNoteDrafts(context: Context) : NoteDrafts {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun put(key: String, draft: NoteDraft) = prefs.edit {
        putString(key, JsonObject(mapOf(TEXT to JsonPrimitive(draft.text), KNOWN to JsonArray(draft.known.map(::JsonPrimitive)))).toString())
    }

    override fun get(key: String): NoteDraft? = prefs.getString(key, null)?.let { stored ->
        runCatching {
            val draft = Json.parseToJsonElement(stored) as JsonObject
            NoteDraft((draft.getValue(TEXT) as JsonPrimitive).content, (draft.getValue(KNOWN) as JsonArray).mapTo(LinkedHashSet()) { (it as JsonPrimitive).content })
        }.getOrNull()
    }

    override fun remove(key: String) = prefs.edit { remove(key) }

    override fun clear() = prefs.edit { clear() }

    private companion object {
        const val FILE = "unsaved_timesheet_notes"
        const val TEXT = "text"
        const val KNOWN = "known"
    }
}
