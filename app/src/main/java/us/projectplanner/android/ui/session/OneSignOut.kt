package us.projectplanner.android.ui.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The app's one sign-out, whoever asks for it: a button ("Sign Out", the app lock's, "Sync now", "Sign out anyway"), a deleted
 * account, or the app by itself (a locked company or a second trial, an expired session), which is not `chosen`. [signOut] once,
 * however often it is asked for. [running] from then until it is over: this phone's push token is taken off the account first,
 * which without a signal takes as long as the rulebook lets it (`WRITE_TIMINGS.signOutCleanupSeconds`), and until then the page
 * would stand there as if nothing had been pressed.
 */
class OneSignOut(
    private val scope: CoroutineScope,
    private val onFailed: (Exception) -> Unit = {},
    /** `chosen`: the person asked for it. One the app makes by itself keeps their site audit drafts (RULEBOOK §29). */
    private val signOut: suspend (chosen: Boolean) -> Unit,
) {
    private val busy = MutableStateFlow(false)
    val running: StateFlow<Boolean> = busy.asStateFlow()

    fun start(chosen: Boolean = true) {
        if (!busy.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                signOut(chosen)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nobody above hears it, so it would close the app. The page is the person's again, and they can press once more.
                onFailed(e)
            } finally {
                busy.value = false
            }
        }
    }

    /** [start], until it is over; one that is already running is waited for. */
    suspend fun finish(chosen: Boolean = true) {
        start(chosen)
        running.first { !it }
    }
}
