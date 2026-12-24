package us.projectplanner.android.ui.session

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionGate

/**
 * Counts the times an open session was replaced because the person's access changed
 * ([us.projectplanner.android.data.SessionAccessWatch]). The count only goes up while the app runs, so a session opened
 * again later never lands on the pages of an earlier one ([sessionScopeKey]).
 */
internal class AccessCount {
    private var value = 0

    /** [gates] with the count for each: the first keeps it (the session opened), each later one raises it. */
    fun count(gates: Flow<SessionGate>): Flow<Pair<SessionGate, Int>> = flow {
        var opened = false
        gates.collect { gate ->
            if (opened) value++
            opened = true
            emit(gate to value)
        }
    }
}

/**
 * The [SessionViewModelScope] of the open app: the person, the organisation and [access]. Under a new key every page,
 * sheet and view model of the old session is made again for the new one; [OpenPlace] keeps where the person was.
 */
internal fun sessionScopeKey(session: Session, access: Int): String =
    "${session.uid}/${session.organizationId}" + if (access == 0) "" else "/$access"
