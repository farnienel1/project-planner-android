package us.projectplanner.android.data.offline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Where [LastSynced] keeps an organisation's moment on this phone. */
interface LastSyncedStore {
    fun get(organizationId: String): Long?
    fun set(organizationId: String, atMs: Long)
}

/**
 * When the server last answered with an organisation's bookings, kept on this phone (iOS `SmartCacheService.markSynced` /
 * `lastSyncedAt`, `offline_last_synced_at_{org}`): the moment the pages that can only be read offline say after "Last
 * updated" (RULEBOOK §2; the words are `offlineLastUpdatedLabel`'s). A mark on this phone only, never written to the server.
 */
class LastSynced(private val store: LastSyncedStore, private val nowMs: () -> Long = System::currentTimeMillis) {
    private val heard = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** The server (not this phone's copy) answered for [organizationId]. */
    fun mark(organizationId: String) {
        val now = nowMs()
        heard.update { it + (organizationId to now) }
        store.set(organizationId, now)
    }

    /** The last such moment, from before the app was closed too; null: never on this phone. */
    fun at(organizationId: String): Flow<Long?> = heard.map { it[organizationId] ?: store.get(organizationId) }.distinctUntilChanged()
}
