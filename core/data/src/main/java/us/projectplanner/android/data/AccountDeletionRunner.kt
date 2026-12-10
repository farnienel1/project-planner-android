package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sends Delete my account (A22) once at a time, for the whole app, outside any page's scope (iOS keeps one
 * `DeleteMyAccountView` with its `isDeleting` for as long as the request runs).
 *
 * - While a press is being sent, [deleting] is true and another [send] is refused, whichever page or gate asks:
 *   leaving the page and coming back shows "Deleting…" rather than a second button.
 * - The request and the clean-up after the server said the login is gone ([afterDeleted]: forget this phone's queue,
 *   sign out; iOS `finishDeletedLogin`) run in [scope], which lives as long as the app, so leaving the page (or a gate
 *   clearing its view models) cannot cancel them.
 *
 * Every check and every answer is [AccountDeleter]'s (the rulebook's and the server's); this only decides when a press
 * may be sent.
 */
class AccountDeletionRunner(
    private val deleter: AccountDeleter,
    private val scope: CoroutineScope,
    private val afterDeleted: suspend () -> Unit,
) {
    private val running = MutableStateFlow(false)

    /** A press is being sent and has not answered yet. */
    val deleting: StateFlow<Boolean> = running.asStateFlow()

    /**
     * Sends one press. Returns false, sending nothing, while an earlier press is still being sent. [onOutcome] gets the
     * answer (after [afterDeleted] when it is [DeletionOutcome.Deleted]) before [deleting] turns false.
     */
    fun send(
        uid: String,
        typedConfirmation: String,
        password: String,
        companies: List<CompanyToDelete>,
        typedNames: Map<String, String>,
        onOutcome: (DeletionOutcome) -> Unit,
    ): Boolean {
        if (!running.compareAndSet(expect = false, update = true)) return false
        scope.launch {
            try {
                val outcome = deleter.delete(uid, typedConfirmation, password, companies, typedNames)
                if (outcome == DeletionOutcome.Deleted) afterDeleted()
                onOutcome(outcome)
            } finally {
                running.value = false
            }
        }
        return true
    }
}
