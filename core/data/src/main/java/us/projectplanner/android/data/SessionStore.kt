package us.projectplanner.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first

/** A file that cannot be understood starts again empty; without this no later start could read or change it. */
private val Context.sessionPreferences by preferencesDataStore(
    name = "session", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * What this phone remembers between launches: the organisation last opened and whose it was. The keys have the iOS
 * UserDefaults names (`cached_organizationId`, `cached_organizationOwnerUserId`). When to keep or clear them is the
 * rulebook's decision (`shouldClearRememberedOrganization`, `rememberedOrganizationSurvivesSignOut`, and `organizationOpenDecision`
 * for a company the server says the person is not in).
 *
 * The app opens without this file too: one that cannot be read remembers nothing, and what a full phone cannot write is
 * remembered while the app is open. Neither reaches the caller, which opens the session.
 */
class SessionStore internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.sessionPreferences)

    // The rulebook's IOS_SESSION_ORGANIZATION_STORAGE_KEY. A DataStore key must be fixed before the engine starts,
    // so it is written out here; `SessionRepositoryTest.theStoredKeyIsTheRulebooksIosKey` (emulator) checks it still equals the rulebook's value.
    private val organizationKey = stringPreferencesKey(ORGANIZATION_KEY)
    private val ownerKey = stringPreferencesKey("cached_organizationOwnerUserId")

    companion object {
        const val ORGANIZATION_KEY = "cached_organizationId"
    }

    /** What the file could not take, by key ("": forgotten). It stands in the file's place until that key is written again. */
    private val notKept = ConcurrentHashMap<Preferences.Key<String>, String>()

    suspend fun rememberedOrganizationId(): String? = read(organizationKey)

    suspend fun ownerUserId(): String? = read(ownerKey)

    suspend fun rememberOrganization(organizationId: String) = keep(organizationKey, organizationId)

    suspend fun setOwner(userId: String) = keep(ownerKey, userId)

    /** iOS `clearLocalOrganizationCache`: forget the organisation, keep the owner. */
    suspend fun forgetOrganization() = keep(organizationKey, null)

    private suspend fun read(key: Preferences.Key<String>): String? {
        val stored = notKept[key] ?: try {
            store.data.first()[key]
        } catch (_: IOException) {
            null
        }
        return stored?.trim()?.ifEmpty { null }
    }

    private suspend fun keep(key: Preferences.Key<String>, value: String?) {
        try {
            store.edit {
                if (value == null) it.remove(key) else it[key] = value
                // With the write and not after it: left half way, an older one never stands here over the newer one in the file.
                notKept.remove(key)
            }
        } catch (_: IOException) {
            notKept[key] = value.orEmpty()
        }
    }
}
