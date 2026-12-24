package us.projectplanner.android.ui.tasks

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.parseTaskFilters
import us.projectplanner.android.rulebook.parseTaskSort

/** Where this phone keeps the Tasks filters and sort (iOS `UserDefaults.standard`). */
interface TaskFilterStore {
    /** The stored text, or null when this key was never written. */
    fun get(key: String): String?
    fun set(key: String, value: String)
}

/**
 * The Tasks filters and sort remembered on this phone, per organisation and per screen (RULEBOOK 1.91.0 §34: "each app
 * keeps the choice on its device"; parity A42). The twin of iOS `TaskViewingRulebook.rememberedFilters` /
 * `rememberFilters` / `rememberedSort` / `rememberSort`: the keys are `pp.tasks.filters.{scope}.{org}` and
 * `pp.tasks.sort.{scope}.{org}`, the scope [MAIN] (the Tasks hub) or [LOCATION] (a job's Tasks tab), and what was
 * stored is read back with the rulebook's `parseTaskFilters` / `parseTaskSort` (unknown values dropped; nothing stored
 * reads as no filters and the default sort). Device only: nothing here is written to Firestore. Null: no answer.
 */
class TaskFilterPreference(private val engine: RulebookEngine, private val store: TaskFilterStore) {
    /** The remembered filters for [scope] in [organizationId], through `parseTaskFilters`. */
    suspend fun filters(scope: String, organizationId: String): TaskFilterSet? {
        val raw = organizationId.trim().takeIf { it.isNotEmpty() }?.let { store.get(filtersKey(scope, it)) }
        return engine.parseTaskFilters(raw?.let(::parsed))
    }

    /** The remembered sort for [scope] in [organizationId], through `parseTaskSort`. */
    suspend fun sort(scope: String, organizationId: String): String? {
        val raw = organizationId.trim().takeIf { it.isNotEmpty() }?.let { store.get(sortKey(scope, it)) }
        return engine.parseTaskSort(raw)
    }

    /** Keeps [filters] for [scope] in [organizationId] (iOS stores the six keys as a dictionary; here one JSON text). */
    fun saveFilters(scope: String, organizationId: String, filters: TaskFilterSet) {
        val org = organizationId.trim().takeIf { it.isNotEmpty() } ?: return
        store.set(filtersKey(scope, org), filters.json().toString())
    }

    /**
     * Keeps [sort] for [scope] in [organizationId] when the rulebook reads it back unchanged (a `TASK_SORTS` key), so a
     * guessed value never overwrites the person's choice. The stored sort, or null when nothing was stored.
     */
    suspend fun saveSort(scope: String, organizationId: String, sort: String): String? {
        val org = organizationId.trim().takeIf { it.isNotEmpty() } ?: return null
        val parsed = engine.parseTaskSort(sort) ?: return null
        if (parsed != sort) return null
        store.set(sortKey(scope, org), parsed)
        return parsed
    }

    /** "My tasks" / "Everyone" as last chosen on this phone (iOS `TasksDetailView.scopeChoice`); who may use it is `taskScopeFor`'s. */
    fun shownTo(): String? = store.get(SCOPE)

    fun saveShownTo(scope: String) = store.set(SCOPE, scope)

    companion object {
        /** iOS `TasksDetailView.scopeDefaultsKey`: one for the phone, not one per organisation. */
        const val SCOPE = "pp.tasks.scope"

        /** iOS `TasksDetailView.filterScope`. */
        const val MAIN = "main"

        /** iOS `ProjectDetailView.jobTaskFilterScope`. */
        const val LOCATION = "location"

        /** iOS `TaskViewingRulebook.defaultsKey(scope, organizationId:, "filters")`. */
        fun filtersKey(scope: String, organizationId: String) = "pp.tasks.filters.$scope.${organizationId.trim()}"

        /** iOS `TaskViewingRulebook.defaultsKey(scope, organizationId:, "sort")`. */
        fun sortKey(scope: String, organizationId: String) = "pp.tasks.sort.$scope.${organizationId.trim()}"

        /** The stored text as JSON; text that isn't a JSON object reads as nothing stored. */
        private fun parsed(raw: String): JsonElement? = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
    }
}

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off). */
class SharedPreferencesTaskFilterStore(context: Context) : TaskFilterStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(key: String): String? = if (prefs.contains(key)) prefs.getString(key, null) else null

    override fun set(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    private companion object {
        const val FILE = "tasks"
    }
}
