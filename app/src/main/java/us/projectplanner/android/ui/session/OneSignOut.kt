package us.projectplanner.android.ui.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "Sign Out" with nothing waiting to be sent: [signOut] once, however often it is pressed. [running] from the press until it is
 * over: this phone's push token is taken off the account first, which without a signal takes as long as the rulebook lets it
 * (`WRITE_TIMINGS.signOutCleanupSeconds`), and until then the page would stand there as if nothing had been pressed.
 */
internal class OneSignOut(private val scope: CoroutineScope, private val signOut: suspend () -> Unit) {
    private val busy = MutableStateFlow(false)
    val running: StateFlow<Boolean> = busy.asStateFlow()

    fun start() {
        if (!busy.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                signOut()
            } finally {
                busy.value = false
            }
        }
    }
}
