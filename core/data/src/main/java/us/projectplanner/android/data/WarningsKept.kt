package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transform
import java.util.concurrent.atomic.AtomicReference

/** Why the newest scan made no list (iOS `WarningsDataCompleteness.blockingReason`): what could not be read, said over the last list. */
sealed interface WarningsNotChecked {
    /** The labour bookings could not be read: without them everybody would look unbooked. */
    data object Bookings : WarningsNotChecked

    /** The managers' own bookings could not be read. */
    data object ManagerSchedules : WarningsNotChecked

    /** A rule every check needs had no answer, or another input every check needs could not be read ([WarningsState.RulesUnavailable.failed]). */
    data class Rules(val failed: String) : WarningsNotChecked
}

/**
 * The last whole list of warnings, kept while a newer scan cannot be made (iOS `WarningsService`: a scan that was skipped or
 * waits leaves "the previous complete scan" on screen, never a scan of partial data). In this process only: a page opened
 * afresh, or another company, starts with none ([forget]).
 *
 * What a scan says is passed on as it is, but once a whole list has been shown:
 * - "Couldn't load the rules", or bookings that could not be read, leaves that list with [WarningsState.Ready.notChecked] saying why;
 * - "loading" leaves it as it stands: the page was away for some seconds and its reads start again (known issue #1241).
 */
class WarningsKept {
    private val last = AtomicReference<WarningsState.Ready?>(null)

    fun forget() = last.set(null)

    fun over(states: Flow<WarningsState>): Flow<WarningsState> = states.transform { state ->
        val kept = last.get()
        emit(
            when (state) {
                WarningsState.Loading -> kept ?: state
                is WarningsState.RulesUnavailable -> kept?.copy(notChecked = WarningsNotChecked.Rules(state.failed)) ?: state
                is WarningsState.Ready -> if (state.notChecked != null) kept?.copy(notChecked = state.notChecked) ?: state else state.also(last::set)
            },
        )
    }.distinctUntilChanged()
}
