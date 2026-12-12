package us.projectplanner.android.ui.offline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.offline.OfflineSyncControl
import javax.inject.Inject

/**
 * One screen's refresh (Home's ↻ and pull to refresh, iOS `HomeView.refreshHomeConnection`): [sync] runs the
 * connection refresh, then the screen's own [refresh] step, while [refreshing] is true (the ↻ spinner, the pull
 * indicator). A second refresh while one runs is ignored, as iOS disables the button while busy.
 *
 * App plumbing only: whether anything is sent is [OfflineSyncControl.refreshConnectionAndSync]'s (online only), and
 * the screen's step only asks its own lists or the rulebook again. Nothing here decides a rule.
 */
class ConnectionRefresh(private val scope: CoroutineScope, private val sync: suspend () -> Unit) {
    private val busy = MutableStateFlow(false)

    /** True from the tap or pull until the sync and the screen's step are done. */
    val refreshing: StateFlow<Boolean> = busy.asStateFlow()

    /** Starts a refresh: the sync first, then [then] (iOS: `refreshConnectionAndSync`, then `refreshHomeDerivedData`). */
    fun refresh(then: () -> Unit = {}) {
        if (busy.value) return
        busy.value = true
        scope.launch {
            try {
                try {
                    sync()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The queue file couldn't be read; the screen's own step still runs, and the next trigger tries again.
                }
                then()
            } finally {
                busy.value = false
            }
        }
    }
}

/**
 * [ConnectionRefresh] for a screen: the sync is [OfflineSyncControl.refreshConnectionAndSync] for the signed-in
 * account (iOS `SmartCacheService.refreshConnectionAndSync()`), the same pass as the sync list's Retry now.
 */
@HiltViewModel
class ConnectionRefreshViewModel @Inject constructor(
    control: OfflineSyncControl,
    auth: AuthRepository,
) : ViewModel() {
    private val runner = ConnectionRefresh(viewModelScope) { control.refreshConnectionAndSync(auth.user.first()?.uid) }

    val refreshing: StateFlow<Boolean> = runner.refreshing

    fun refresh(then: () -> Unit = {}) = runner.refresh(then)
}
