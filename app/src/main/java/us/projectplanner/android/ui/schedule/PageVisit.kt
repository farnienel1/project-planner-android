package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transform

/**
 * One visit of a pushed page. Page view models live in the session's store, so they outlast the page: opening the page
 * again (or another job) must start afresh, while rotation and pages pushed above it keep the visit. The page passes a
 * token it keeps with `rememberSaveable` (forgotten when the page closes); a new token cancels the last visit's work
 * (its listeners included) and gives a fresh [scope].
 */
internal class PageVisit(private val parent: CoroutineScope) {
    private val current = MutableStateFlow<String?>(null)
    private var job: Job? = null

    /** The visit being shown, for the screen to show Loading until its own visit has started. */
    val visit: StateFlow<String?> = current

    /** The current visit's scope: cancelled when the next visit starts. */
    var scope: CoroutineScope = parent
        private set

    /**
     * Starts [token]'s visit unless it is the one already shown: the last visit's work is cancelled, then [reset] puts the
     * view model back to its first state. True when a new visit started.
     */
    fun start(token: String, reset: () -> Unit): Boolean {
        if (current.value == token) return false
        job?.cancel()
        reset()
        val next = SupervisorJob(parent.coroutineContext[Job])
        job = next
        scope = CoroutineScope(parent.coroutineContext + next)
        current.value = token
        return true
    }
}

/**
 * The booking days a page asks for (`SessionDataViewModel.need`), only while its screen is subscribed: the days are
 * asked for as they change, and withdrawn when the page's `ui` stops (5 s after the page leaves the screen), so a page
 * that was left does not keep its bookings window open for the rest of the session. Emits nothing itself.
 */
internal fun <T> Flow<List<String>>.askedWhileShown(need: () -> ((List<String>) -> Unit)?): Flow<T> =
    onEach { days -> need()?.invoke(days) }
        .onCompletion { need()?.invoke(emptyList()) }
        .transform { }
