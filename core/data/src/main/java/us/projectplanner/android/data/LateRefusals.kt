package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A booking write the server refused after its wait had run out (the save already showed "Pending sync"). iOS posts
 * `SDKPendingWrites.lateRefusalNotification` and shows its app-wide "Change not saved" alert once; Android counts
 * the refusals here and the app's alert host shows the rulebook's words (`LATE_REFUSAL_TITLE`, `LATE_REFUSAL_MESSAGE`)
 * once for the refusals not yet shown. One per app ([BookingSaver]'s `lateRefusal`).
 */
class LateRefusals {
    private val unseen = MutableStateFlow(0)

    /** How many late refusals have not been shown yet. */
    val pending: StateFlow<Int> = unseen.asStateFlow()

    /** A late refusal was heard. */
    fun refused() {
        unseen.update { it + 1 }
    }

    /** The alert was dismissed: every refusal heard so far has been shown. */
    fun shown() {
        unseen.value = 0
    }
}
