package us.projectplanner.android.ui.offline

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.rulebook.EngineState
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
    /** Every queued change (iOS `OfflineOutboxStore.pendingCount`, `entries.count`). */
    val pendingCount: Int get() = changes.size

    /** Changes whose last try failed (iOS `OfflineOutboxStore.failedCount`: a last error is set). */
    val failedCount: Int get() = changes.count { it.lastError != null }

    /** iOS `showOfflineBanner`. */
    val showsBanner: Boolean get() = !online || syncing || pendingCount > 0 || failedCount > 0
}

@HiltViewModel
class OfflineSyncViewModel @Inject constructor(
    connectivity: Connectivity,
    private val control: OfflineSyncControl,
    private val auth: AuthRepository,
    engine: RulebookEngine,
) : ViewModel() {
    val ui: StateFlow<OfflineSyncUi> = combine(
        connectivity.isOnline, control.syncing, control.entries, control.refused,
    ) { online, syncing, entries, refused ->
        OfflineSyncUi(online, syncing, entries.map(::row), refused)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, OfflineSyncUi())

    /**
     * The rulebook's "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`), asked each time the engine is ready (so a restart
     * after "Try again" is heard); null until it answers, and no badge is guessed.
     */
    val pendingSyncLabel: StateFlow<String?> = engine.state.filterIsInstance<EngineState.Ready>()
        .map { engine.offlinePendingSyncLabel() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun row(entry: OutboxEntry) =
        QueuedChange(entry.id, entry.actionId, entry.lastError?.ifBlank { null }, control.reachedAttemptLimit(entry))

    fun retryNow() {
        viewModelScope.launch { control.retryNow(auth.user.first()?.uid) }
    }

    fun retry(id: String) = control.retry(id)

    fun discard(id: String) = control.discard(id)

    fun acknowledge(ids: Set<String>) = control.acknowledge(ids)

    private val finishing = MutableStateFlow(false)
    private val askAgain = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * The sign-out flow with changes waiting (iOS `SignOutConfirmation`). It runs in this view model, which lives as
     * long as the signed-in screens, so turning the phone during "Finishing sync…" never drops it.
     */
    val signOutQueue: SignOutQueue = object : SignOutQueue {
        override val waiting: StateFlow<Int> = control.entries.map { it.size }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

        override val finishing: StateFlow<Boolean> = this@OfflineSyncViewModel.finishing.asStateFlow()

        override val askAgain: Flow<Unit> = this@OfflineSyncViewModel.askAgain

        override fun syncNow() = finish {
            val left = control.syncBeforeSignOut(auth.user.first()?.uid)
            // Still waiting (offline or refused): ask again with the new count.
            if (left > 0) askAgain.tryEmit(Unit) else signOut()
        }

        override fun signOutAnyway() = finish {
            control.waitUntilIdle()
            signOut()
        }
    }

    private fun finish(block: suspend () -> Unit) {
        if (finishing.value) return
        finishing.value = true
        viewModelScope.launch {
            try {
                block()
            } finally {
                finishing.value = false
            }
        }
    }

    /** As `SessionViewModel.signOut`: the queue goes first, then Firebase signs out. */
    private suspend fun signOut() {
        control.clearOnSignOut()
        auth.signOut()
    }
}

/** What the sign-out button needs from the queue (iOS `PendingSyncCount`, `SignOutConfirmation`). */
interface SignOutQueue {
    /** Changes a sign-out would discard. */
    val waiting: StateFlow<Int>

    /** True while Sync now or Sign out anyway waits ("Finishing sync…"). */
    val finishing: StateFlow<Boolean>

    /** Sync now ended with changes still waiting: the warning opens again. */
    val askAgain: Flow<Unit>

    /** Sends what is waiting (at most the iOS limit), then signs out, or asks again if changes are left. */
    fun syncNow()

    /** Lets a send in progress finish (at most the iOS limit), then signs out, discarding what is waiting. */
    fun signOutAnyway()
}

/** Nothing queued: screens shown before the queue exists (and tests) sign out as before. */
object NoSignOutQueue : SignOutQueue {
    override val waiting: StateFlow<Int> = MutableStateFlow(0)
    override val finishing: StateFlow<Boolean> = MutableStateFlow(false)
    override val askAgain: Flow<Unit> = emptyFlow()
    override fun syncNow() = Unit
    override fun signOutAnyway() = Unit
}

val LocalSignOutQueue = staticCompositionLocalOf<SignOutQueue> { NoSignOutQueue }
