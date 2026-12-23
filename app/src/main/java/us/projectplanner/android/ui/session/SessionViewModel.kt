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
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.SwitchTarget
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SessionRepository
import us.projectplanner.android.data.SignedInUser
import us.projectplanner.android.data.SignOutCacheClear
import us.projectplanner.android.AppRestart
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.push.AppIconNumber
import us.projectplanner.android.ui.push.PushTapInbox
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface SessionUi {
    data object Checking : SessionUi

    /** A switch of organisation is opening the session again (iOS `AppLaunchSplashView`, "Loading your jobs"). */
    data object Switching : SessionUi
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
    private val switcher: OrganizationSwitcher,
    private val pushTaps: PushTapInbox,
    private val appLock: AppLockService,
    private val iconNumber: AppIconNumber,
    private val cacheClear: SignOutCacheClear,
    private val restart: AppRestart,
) : ViewModel() {
    private val attempt = MutableStateFlow(0)
    private var lastUser: SignedInUser? = null
    private var lastTarget: SwitchTarget? = null

    /**
     * The switch a session has already opened for. From then on it is no longer passed as the explicit choice: the
     * rulebook's `chooseSessionOrganization` has remembered it (`persistOrganizationId`), so a later "Try again" or the
     * terms being accepted opens as any other launch would. Kept here rather than clearing [OrganizationSwitcher.target],
     * which would reopen the session once more.
     */
    private var settled: SwitchTarget? = null

    /**
     * Started at once and kept while the app runs (not stopped in the background): the gates are worked out on
     * sign-in, a change of account, "Try again" and a switch of organisation ([OrganizationSwitcher.target], iOS
     * `performQueuedOrganizationSwitch`), never again just because the app came back to the front (as iOS).
     */
    val state: StateFlow<SessionUi> = combine(auth.user, attempt, switcher.target) { user, _, target -> user to target }
        .flatMapLatest { (user, target) ->
            flow {
                val previous = lastUser
                lastUser = user
                if (user == null) {
                    // The app lock lets go; the person's on/off choice stays on this phone (iOS `appLock.deactivate()`
                    // in the root view's auth listener).
                    appLock.deactivate()
                    // Any sign-out, ours or Firebase's (iOS does this in its auth listener).
                    if (previous != null) {
                        sessions.afterSignOut()
                        // After Firebase Auth signed out, as iOS (`.appDidSignOut` → `resetInbox(clearIconBadge: true)`):
                        // the app's posted notifications go, and with them the launcher's number (wave 8 slice 6).
                        iconNumber.signedOut()
                        // Our sign-out marked Firestore's on-phone cache for clearing (every write had reached the
                        // server): the app starts again and clears it before Firestore is used, so the next account
                        // never reads this one's cached documents (owner's request of 23 Dec 2026; an Android addition).
                        // A sign-out Firebase started itself keeps the cache for that account (its unsent changes).
                        cacheClear.signedOut(previous.uid)
                    }
                    // Whenever a sign-out's mark holds a uid, even with no account seen before (a mark is never left).
                    cacheClear.restartIfMarked(restart::now)
                    // A tap kept across a switch belonged to the account that signed out.
                    pushTaps.dropAfterSwitch()
                    settled = null
                    // After the rulebook's sign-out step: clearing restarts this flow, which must not cut it short.
                    switcher.clear()
                    emit(SessionUi.SignedOut)
                } else {
                    // The person is known: the app lock reads their choice, locks a restored session and offers itself
                    // after a password sign-in (iOS `activateAppLockIfSignedIn` on the auth uid). Same person again: no-op.
                    appLock.activate(user.uid)
                    // A cache-clear mark left by another account never acts for this one (its unsent writes stay).
                    cacheClear.signedIn(user.uid)
                    // A switch belongs to the person who asked for it, until a session has opened for it.
                    val pending = target?.takeIf { it.uid == user.uid && it != settled }
                    val switching = pending != null && target != lastTarget
                    lastTarget = target
                    emit(if (switching) SessionUi.Switching else SessionUi.Checking)
                    val gate = sessions.open(user, pending?.organizationId)
                    if (pending != null && (gate is SessionGate.Open || gate is SessionGate.LegalTerms)) settled = pending
                    emit(SessionUi.SignedIn(user, gate))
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
            // iOS `AppSignOut.perform`: the lock lets go at once (the auth listener above does it again).
            appLock.deactivate()
        }
    }
}
