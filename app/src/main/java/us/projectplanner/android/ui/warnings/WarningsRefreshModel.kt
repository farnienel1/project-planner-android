package us.projectplanner.android.ui.warnings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.WarningsScanDays
import us.projectplanner.android.data.WarningsState

/** What a Refresh found, for "Updated · 3 active · Full week · 7 Dec – 11 Dec" (iOS `refreshMessage`). */
data class WarningsUpdated(val active: Int, val scanned: WarningsScanDays)

/**
 * The Refresh button (iOS `warnings.refresh`, `WarningsDetailView.refreshWarningsTodayOnly`): one at a time, it starts a
 * new scan, waits for a list every input's server answer is in, and says what it found, or that it is still loading.
 * App plumbing only: the scan, its days and every row are [us.projectplanner.android.data.WarningsData]'s.
 */
class WarningsRefreshModel(
    private val online: () -> Boolean,
    /** Attaches the page's reads again and starts a new scan; null while the page may not show one. */
    private val rescan: () -> Scan?,
    /** How long a refresh waits for the server: `WARNINGS_WEAK_SIGNAL_SECONDS`, as the page's own first wait. */
    private val waitSeconds: suspend () -> Int?,
    private val say: suspend (WarningsMessageKind, WarningsUpdated?) -> Unit,
) {
    /** A new scan's answers as they come, its "loading" included, and the days it covers (null: no answer). */
    class Scan(val states: Flow<WarningsState>, val days: suspend () -> WarningsScanDays?)

    private val busy = MutableStateFlow(false)

    /** True from the tap until the message: the button spins and takes no tap. */
    val refreshing: StateFlow<Boolean> = busy.asStateFlow()

    suspend fun refresh() {
        if (!busy.compareAndSet(expect = false, update = true)) return
        try {
            // Offline nothing can be read from the server, so it never says "Updated" (known issue #281).
            if (!online()) return say(WarningsMessageKind.ONLINE_ONLY, null)
            val seconds = waitSeconds() ?: return say(WarningsMessageKind.RULES_UNAVAILABLE, null)
            val scan = rescan() ?: return
            val answer = withTimeoutOrNull(seconds * 1_000L) { scan.states.first { it is WarningsState.RulesUnavailable || it.fromServer() } }
            // The page itself says "Couldn't load the rules — try again" then.
            if (answer is WarningsState.RulesUnavailable) return
            if (answer !is WarningsState.Ready) return say(WarningsMessageKind.STILL_LOADING, null)
            val days = scan.days() ?: return say(WarningsMessageKind.RULES_UNAVAILABLE, null)
            say(WarningsMessageKind.UPDATED, WarningsUpdated(answer.counts?.total ?: answer.active.size, days))
        } finally {
            busy.value = false
        }
    }

    /** The list on screen stays while a refresh runs, as on the iPhone: the new scan's "loading" does not blank it. */
    fun keepingTheList(states: Flow<WarningsState>): Flow<WarningsState> = states.filterNot { it == WarningsState.Loading && busy.value }

    /** Every check has run, on the server's answer to every read. */
    private fun WarningsState.fromServer(): Boolean =
        this is WarningsState.Ready && waiting.isEmpty() && failedSources == 0 && !cacheOnly && !fromCache
}
