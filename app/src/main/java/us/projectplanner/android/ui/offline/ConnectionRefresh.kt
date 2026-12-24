package us.projectplanner.android.ui.offline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.offline.OfflineSyncControl
import javax.inject.Inject

/**
 * One screen's refresh: Home's ↻, pull to refresh, Retry and Try again (iOS `HomeView.refreshHomeConnection` and each
 * store's `loadData()`). [askReads] asks again for every live read that failed and every rulebook question that had no
 * answer ([ReadRetries]), [sync] runs the connection refresh beside it, then the screen's own [refresh] step, while
 * [refreshing] is true (the ↻ spinner, the pull indicator, a page's loading state). A second refresh while one runs is
 * ignored, as iOS disables the button while busy.
 *
 * App plumbing only: whether anything is sent is [OfflineSyncControl.refreshConnectionAndSync]'s (online only), and
 * the screen's step only asks its own lists or the rulebook again. Nothing here decides a rule.
 */
class ConnectionRefresh(
    private val scope: CoroutineScope,
    private val askReads: suspend () -> Unit = {},
    private val sync: suspend () -> Unit,
) {
    private val busy = MutableStateFlow(false)

    /** True from the tap or pull until the sync and the screen's step are done and the reads asked again have answered. */
    val refreshing: StateFlow<Boolean> = busy.asStateFlow()

    /** Starts a refresh: the reads and the sync at once, then [then] (iOS: `refreshConnectionAndSync`, then `refreshHomeDerivedData`). */
    fun refresh(then: () -> Unit = {}) {
        if (busy.value) return
        busy.value = true
        scope.launch {
            try {
                // Asked before anything else, not after a sync that has nothing to wait for.
                val reads = launch(start = CoroutineStart.UNDISPATCHED) { askReads() }
                try {
                    sync()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The queue file couldn't be read; the screen's own step still runs, and the next trigger tries again.
                }
                then()
                reads.join()
            } finally {
                busy.value = false
            }
        }
    }
}

/**
 * [ConnectionRefresh] for a screen: the sync is [OfflineSyncControl.refreshConnectionAndSync] for the signed-in
 * account (iOS `SmartCacheService.refreshConnectionAndSync()`), the same pass as the sync list's Retry now, and the reads
 * are the app's one [ReadRetries].
 */
@HiltViewModel
class ConnectionRefreshViewModel @Inject constructor(
    control: OfflineSyncControl,
    auth: AuthRepository,
    retries: ReadRetries,
) : ViewModel() {
    private val runner = ConnectionRefresh(viewModelScope, retries::askAndWait) { control.refreshConnectionAndSync(auth.user.first()?.uid) }

    val refreshing: StateFlow<Boolean> = runner.refreshing

    fun refresh(then: () -> Unit = {}) = runner.refresh(then)
}
