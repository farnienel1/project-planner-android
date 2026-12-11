package us.projectplanner.android.ui.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.DataParityLogStore

/**
 * This phone's data-check log, one entry per organisation, in the app's private preferences (never Firestore). The twin
 * of iOS `UserDefaults` `pp.dataParity.v1.{orgId}` (`DataParityMonitor.saveLog`). The rows are the rulebook's
 * (`dataParityLogAppend`), stored as they are; an unreadable copy reads as no log.
 */
class SharedPreferencesDataParityLogStore(context: Context) : DataParityLogStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(organizationId: String): List<JsonObject> {
        val text = prefs.getString(key(organizationId), null) ?: return emptyList()
        val rows = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyList()
        return rows.filterIsInstance<JsonObject>()
    }

    override fun save(organizationId: String, log: List<JsonObject>) {
        prefs.edit { putString(key(organizationId), JsonArray(log).toString()) }
    }

    /** iOS `logKey(normalizedOrganizationId(_:))`: one log per organisation (the id trimmed). */
    private fun key(organizationId: String) = "pp.dataParity.v1." + organizationId.trim()

    private companion object {
        const val FILE = "data_check"
    }
}
