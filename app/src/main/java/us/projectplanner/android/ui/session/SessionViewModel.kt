package us.projectplanner.android.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SessionRepository
import us.projectplanner.android.data.SignedInUser
import us.projectplanner.android.data.offline.OfflineSyncControl
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface SessionUi {
    data object Checking : SessionUi
    data object SignedOut : SessionUi
    data class SignedIn(val user: SignedInUser, val gate: SessionGate) : SessionUi
}

/** Who is signed in and which gate they land on. Rebuilt on every sign-in, sign-out and "Try again". */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SessionViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val sessions: SessionRepository,
    private val offlineSync: OfflineSyncControl,
) : ViewModel() {
    private val attempt = MutableStateFlow(0)
    private var lastUser: SignedInUser? = null

    /**
     * Started at once and kept while the app runs (not stopped in the background): the gates are worked out on
     * sign-in, a change of account and "Try again", never again just because the app came back to the front (as iOS).
     */
    val state: StateFlow<SessionUi> = combine(auth.user, attempt) { user, _ -> user }
        .flatMapLatest { user ->
            flow {
                val previous = lastUser
                lastUser = user
                if (user == null) {
                    // Any sign-out, ours or Firebase's (iOS does this in its auth listener).
                    if (previous != null) sessions.afterSignOut()
                    emit(SessionUi.SignedOut)
                } else {
                    emit(SessionUi.Checking)
                    emit(SessionUi.SignedIn(user, sessions.open(user)))
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SessionUi.Checking)

    fun retry() {
        attempt.value++
    }

    /**
     * Firebase sign-out; the state above then keeps or clears the remembered organisation as the rulebook says. The
     * phone's queue goes first, so nothing replays as the next account (iOS `clearDeviceQueuesOnSignOut`); the
     * sign-out button has already said how many changes this discards.
     */
    fun signOut() {
        viewModelScope.launch {
            offlineSync.clearOnSignOut()
            auth.signOut()
        }
    }
}
