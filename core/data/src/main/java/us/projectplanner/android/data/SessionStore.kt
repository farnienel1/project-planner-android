package us.projectplanner.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.sessionPreferences by preferencesDataStore(name = "session")

/**
 * What this phone remembers between launches: the organisation last opened and whose it was. The keys have the iOS
 * UserDefaults names (`cached_organizationId`, `cached_organizationOwnerUserId`). When to keep or clear them is the
 * rulebook's decision (`shouldClearRememberedOrganization`, `rememberedOrganizationSurvivesSignOut`, and `organizationOpenDecision`
 * for a company the server says the person is not in).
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

    suspend fun rememberedOrganizationId(): String? = store.data.first()[organizationKey]?.trim()?.ifEmpty { null }

    suspend fun ownerUserId(): String? = store.data.first()[ownerKey]?.trim()?.ifEmpty { null }

    suspend fun rememberOrganization(organizationId: String) {
        store.edit { it[organizationKey] = organizationId }
    }

    suspend fun setOwner(userId: String) {
        store.edit { it[ownerKey] = userId }
    }

    /** iOS `clearLocalOrganizationCache`: forget the organisation, keep the owner. */
    suspend fun forgetOrganization() {
        store.edit { it.remove(organizationKey) }
    }
}
