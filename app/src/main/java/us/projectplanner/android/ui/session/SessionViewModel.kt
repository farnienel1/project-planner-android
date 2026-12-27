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
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.SwitchTarget
import us.projectplanner.android.data.SessionAccessWatch
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SessionRepository
import us.projectplanner.android.data.SignedInUser
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.auth.SignedOutNotice
import us.projectplanner.android.ui.push.AppIconNumber
import us.projectplanner.android.ui.push.PushTapInbox
import us.projectplanner.android.ui.reminders.endsReminders
import javax.inject.Inject

sealed interface SessionUi {
    data object Checking : SessionUi

    /** A switch of organisation is opening the session again (iOS `AppLaunchSplashView`, "Loading your jobs"). */
    data object Switching : SessionUi
    data object SignedOut : SessionUi

    /** [access] goes up each time the open session was replaced because the person's access changed ([SessionAccessWatch]). */
    data class SignedIn(val user: SignedInUser, val gate: SessionGate, val access: Int = 0) : SessionUi
}

/**
 * Who is signed in and which gate they land on. Rebuilt on every sign-in, sign-out and "Try again", and replaced, with
 * no "Checking" page, when the server says the person's access changed ([SessionAccessWatch]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SessionViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val sessions: SessionRepository,
    private val switcher: OrganizationSwitcher,
    private val pushTaps: PushTapInbox,
    private val appLock: AppLockService,
    private val iconNumber: AppIconNumber,
    private val signedOutNotice: SignedOutNotice,
    private val reminders: LocalReminderSchedule,
    private val accessWatch: SessionAccessWatch,
    private val oneSignOut: OneSignOut,
    private val memberships: OrganizationMemberships,
    retries: ReadRetries,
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

    private val access = AccessCount()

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
                    }
                    // A tap kept across a switch belonged to the account that signed out.
                    pushTaps.dropAfterSwitch()
                    settled = null
                    // After the rulebook's sign-out step: clearing restarts this flow, which must not cut it short.
                    switcher.clear()
                    emit(SessionUi.SignedOut)
                } else {
                    // The person is known: the app lock reads their choice, locks a restored session and offers itself
                    // after a password sign-in (iOS `activateAppLockIfSignedIn` on the auth uid). Same person again: no-op.
                    // Always before [SessionUi.SignedIn] below: the signed-in app is drawn only once this person's lock is off
                    // (`HeldUntilFirstUnlock`), so the lock must be theirs, and up if they use one, by then.
                    appLock.activate(user.uid)
                    // A switch belongs to the person who asked for it, until a session has opened for it.
                    val pending = target?.takeIf { it.uid == user.uid && it != settled }
                    val switching = pending != null && target != lastTarget
                    lastTarget = target
                    emit(if (switching) SessionUi.Switching else SessionUi.Checking)
                    // The gate the session opens with, then each new one while it is open: all handled here alike.
                    access.count(accessWatch.gates(user) { sessions.open(user, pending?.organizationId) }).collect { (gate, count) ->
                        if (pending != null && (gate is SessionGate.Open || gate is SessionGate.LegalTerms)) settled = pending
                        if (gate.endsReminders()) reminders.clear()
                        if (!signsOut(gate, { memberships.belongsElsewhere(user.uid, it) }, signedOutNotice, oneSignOut)) {
                            emit(SessionUi.SignedIn(user, gate, count))
                        }
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SessionUi.Checking)

    init {
        // The rules went while the session was being opened: Try again on their own page over the app is enough for it too.
        viewModelScope.launch { retries.asked.collect { if ((state.value as? SessionUi.SignedIn)?.gate == SessionGate.RulesUnavailable) retry() } }
    }

    fun retry() {
        if (state.value.opensAgain()) attempt.value++
    }

    /**
     * Firebase sign-out; the state above then keeps or clears the remembered organisation as the rulebook says. The
     * phone's queue goes first, so nothing replays as the next account (iOS `clearDeviceQueuesOnSignOut`); the
     * sign-out button has already said how many changes this discards.
     */
    fun signOut() = oneSignOut.start()

    /** While somebody is signed out, whoever asked for it, until it is done: the page is covered (`SigningOutCover`). */
    val signingOut: StateFlow<Boolean> = oneSignOut.running
}

/**
 * Whether "Try again" opens the session again: only from a gate's page. While it is already being opened a second press would
 * read everything twice, and accepting the terms can open the app from the server's copy before the terms page asks for it.
 */
internal fun SessionUi.opensAgain(): Boolean = this is SessionUi.SignedIn && gate !is SessionGate.Open

/**
 * Whether [gate] signs the person out ([signOutBlocked], started here): their company is closed to them and they have no other
 * one ([elsewhere], [OrganizationMemberships.belongsElsewhere]). With another one they stay, and the gate's page lets them
 * switch to it.
 */
internal suspend fun signsOut(gate: SessionGate, elsewhere: suspend (organizationId: String) -> Boolean, notice: SignedOutNotice, out: OneSignOut): Boolean {
    if (gate !is SessionGate.TrialBlocked || elsewhere(gate.organizationId)) return false
    signOutBlocked(gate, notice, out)
    return true
}

/**
 * iOS `rejectTrialBlockedOrganizationIfNeeded`: the person is signed out and the sign-in page says why. They did not choose
 * it, so their site audit drafts stay on this phone for when they are back (RULEBOOK §29). Not waited for: signing out ends
 * the session that asks.
 */
internal fun signOutBlocked(gate: SessionGate.TrialBlocked, notice: SignedOutNotice, out: OneSignOut) {
    notice.say(gate.message)
    out.start(chosen = false)
}
