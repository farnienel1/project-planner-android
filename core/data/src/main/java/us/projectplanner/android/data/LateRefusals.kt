package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A booking write the server refused after its wait had run out (the save already showed "Pending sync"). iOS posts
 * `SDKPendingWrites.lateRefusalNotification` and shows its app-wide "Change not saved" alert once; Android counts
 * the refusals here and the app's alert host shows the rulebook's words (`LATE_REFUSAL_TITLE`, `LATE_REFUSAL_MESSAGE`)
 * once for the refusals not yet shown. One per app ([BookingSaver]'s `lateRefusal`). A booking page left while it was
 * saving tells it too, when something was not saved ([refusedFor]): there is no page left to say it on.
 */
class LateRefusals(
    /** The account signed in now; null: not checked. */
    private val signedInUid: (() -> String?)? = null,
) {
    private val unseen = MutableStateFlow(0)

    /** How many late refusals have not been shown yet. */
    val pending: StateFlow<Int> = unseen.asStateFlow()

    /** A late refusal was heard. */
    fun refused() {
        unseen.update { it + 1 }
    }

    /** A save of [uid]'s was refused after they had left its page. Not told to another account that has signed in since. */
    fun refusedFor(uid: String) {
        if (signedInUid == null || signedInUid.invoke() == uid) refused()
    }

    /** The alert was dismissed: every refusal heard so far has been shown. */
    fun shown() {
        unseen.value = 0
    }
}
