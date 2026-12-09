package us.projectplanner.android.ui.offline

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import javax.inject.Inject

/** One queued change as the sync list shows it. */
data class QueuedChange(val id: String, val actionId: String, val lastError: String?, val stuck: Boolean)

/** What the offline banner and the sync list show (iOS `OfflineStatusBanner`, `OfflineSyncQueueSheet`). */
data class OfflineSyncUi(
    val online: Boolean = true,
    val syncing: Boolean = false,
    val changes: List<QueuedChange> = emptyList(),
    val refused: List<RefusedReplay> = emptyList(),
) {
    /** Changes still trying on their own (iOS `pendingSyncCount`). */
    val pendingCount: Int get() = changes.count { !it.stuck }

    /** Changes that stopped trying and wait for Retry or Discard (iOS `failedSyncCount`). */
    val failedCount: Int get() = changes.count { it.stuck }

    /** iOS `showOfflineBanner`: offline, sending, or something waiting. */
    val showsBanner: Boolean get() = !online || syncing || changes.isNotEmpty()
}

@HiltViewModel
class OfflineSyncViewModel @Inject constructor(
    connectivity: Connectivity,
    private val control: OfflineSyncControl,
    private val auth: AuthRepository,
    private val engine: RulebookEngine,
) : ViewModel() {
    val ui: StateFlow<OfflineSyncUi> = combine(
        connectivity.isOnline, control.syncing, control.entries, control.refused,
    ) { online, syncing, entries, refused ->
        OfflineSyncUi(online, syncing, entries.map(::row), refused)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, OfflineSyncUi())

    /** The rulebook's "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`); null until it answers (no badge is guessed). */
    val pendingSyncLabel: StateFlow<String?> = kotlinx.coroutines.flow.flow { emit(engine.offlinePendingSyncLabel()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun row(entry: OutboxEntry) =
        QueuedChange(entry.id, entry.actionId, entry.lastError?.ifBlank { null }, control.reachedAttemptLimit(entry))

    fun retryNow() = withUser { control.retryNow(it) }

    fun retry(id: String) = control.retry(id)

    fun discard(id: String) = control.discard(id)

    fun acknowledge(ids: Set<String>) = control.acknowledge(ids)

    /** The queue as the sign-out button counts it. */
    val signOutQueue: SignOutQueue = object : SignOutQueue {
        override val waiting: StateFlow<Int> = control.entries.map { it.size }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

        override suspend fun syncNow(): Int = control.syncBeforeSignOut(auth.user.first()?.uid)

        override suspend fun waitUntilIdle() = control.waitUntilIdle()
    }

    private fun withUser(action: (String?) -> Unit) {
        viewModelScope.launch { action(auth.user.first()?.uid) }
    }
}

/** What the sign-out button needs from the queue (iOS `PendingSyncCount`, `SingleFlight.offlineSync`). */
interface SignOutQueue {
    /** Changes a sign-out would discard. */
    val waiting: StateFlow<Int>

    /** Sends what is waiting, at most the iOS limit; returns how many are still waiting. */
    suspend fun syncNow(): Int

    /** Lets a pass that is sending finish first, at most the iOS limit. */
    suspend fun waitUntilIdle()
}

/** Nothing queued: screens shown before the queue exists (and previews, tests) sign out as before. */
object NoSignOutQueue : SignOutQueue {
    override val waiting: StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0)
    override suspend fun syncNow(): Int = 0
    override suspend fun waitUntilIdle() = Unit
}

val LocalSignOutQueue = staticCompositionLocalOf<SignOutQueue> { NoSignOutQueue }
