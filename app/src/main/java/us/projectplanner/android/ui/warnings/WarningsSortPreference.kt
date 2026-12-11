package us.projectplanner.android.ui.warnings

import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.parseWarningsSortDirection

/** Where this phone keeps each person's Warnings sort (iOS `UserDefaults.standard`). */
interface WarningsSortStore {
    /** The stored text, or null when this key was never written. */
    fun get(key: String): String?
    fun set(key: String, value: String)
}

/**
 * Each person's Warnings sort, Oldest or Newest, kept on this phone (wave 4 slice 2, parity A34). The twin of iOS
 * `WarningsSortPreference`: the key is `warningsSortDirection:{uid}`, the stored text is read with the rulebook's
 * `parseWarningsSortDirection` (nothing stored reads as its default, `oldest`), and a choice is stored only when the
 * rulebook reads it back unchanged, so a guessed direction never overwrites one the person made. Null: no answer.
 */
class WarningsSortPreference(private val engine: RulebookEngine, private val store: WarningsSortStore) {
    /** This person's direction; null when the rulebook does not answer (never a guessed direction). */
    suspend fun direction(uid: String): String? {
        val id = uid.trim()
        if (id.isEmpty()) return engine.parseWarningsSortDirection(null)
        return engine.parseWarningsSortDirection(store.get(key(id)))
    }

    /** Stores [direction] for this person; the stored direction, or null when nothing was stored. */
    suspend fun save(uid: String, direction: String): String? {
        val id = uid.trim()
        if (id.isEmpty()) return null
        val trimmed = direction.trim()
        val parsed = engine.parseWarningsSortDirection(trimmed) ?: return null
        if (parsed != trimmed) return null
        store.set(key(id), parsed)
        return parsed
    }

    companion object {
        /** iOS `WarningsSortPreference.storageKey(userId:)`. */
        fun key(uid: String) = "warningsSortDirection:${uid.trim()}"
    }
}
