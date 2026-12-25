package us.projectplanner.android.ui.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The app's one sign-out, whichever button asks for it ("Sign Out", the app lock's, "Sync now", "Sign out anyway"): [signOut]
 * once, however often it is pressed. [running] from the press until it is over: this phone's push token is taken off the account
 * first, which without a signal takes as long as the rulebook lets it (`WRITE_TIMINGS.signOutCleanupSeconds`), and until then the
 * page would stand there as if nothing had been pressed.
 */
class OneSignOut(
    private val scope: CoroutineScope,
    private val onFailed: (Exception) -> Unit = {},
    private val signOut: suspend () -> Unit,
) {
    private val busy = MutableStateFlow(false)
    val running: StateFlow<Boolean> = busy.asStateFlow()

    fun start() {
        if (!busy.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                signOut()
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
    suspend fun finish() {
        start()
        running.first { !it }
    }
}
