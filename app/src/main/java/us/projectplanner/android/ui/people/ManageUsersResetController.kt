package us.projectplanner.android.ui.people

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.data.SignUpEmailResult
import us.projectplanner.android.ui.feedback.Feedback

/** The two emails a row of Manage users can send: the purple key and the blue envelope (iOS `ManageUserRowView`). Display only. */
data class RowResetUi(
    /** Whose rows have the key (`PeopleData.passwordResettable`). */
    val offered: Set<String> = emptySet(),
    /** The person whose email is being sent: their button turns into a wheel, and no other is sent meanwhile. */
    val sending: String? = null,
    /** What came of it, for the "Email" alert (iOS `rowEmailFeedback`). */
    val said: String? = null,
    /** Whose rows have the envelope (`PeopleData.signUpResendable`): nobody who has the key. */
    val signUpOffered: Set<String> = emptySet(),
)

/** The words of both, as the iPhone's. */
interface RowResetWords {
    fun sent(email: String): String
    fun notSent(why: String): String
    fun signUpSent(email: String): String
    fun signUpNotSent(why: String): String
    val signUpUnconfirmed: String
    val rules: String
    suspend fun offline(): String
}

/**
 * "Send password reset email" from a row of Manage users (parity A55; iOS `sendPasswordResetFromRow`): the
 * email Edit user sends too ([reset], by the person's id). For somebody who has not set a password, "Resend sign-up email"
 * (iOS `sendSignUpEmail`): [signUp]. [offered] and [signUpOffered] are the rulebook's answers; online only, as iOS.
 */
class ManageUsersResetController(
    private val scope: CoroutineScope,
    offered: Flow<Set<String>>,
    private val reset: suspend (userId: String) -> AuthResult,
    signUpOffered: Flow<Set<String>>,
    private val signUp: suspend (email: String, passedOn: () -> Unit) -> SignUpEmailResult,
    private val online: StateFlow<Boolean>,
    private val words: RowResetWords,
    sharing: SharingStarted = SharingStarted.WhileSubscribed(5_000),
    /** Once the page has closed: whose sign-up email did not go, and why ([LateInvitations]). */
    private val late: (person: String, why: String) -> Unit = { _, _ -> },
) {
    private val state = MutableStateFlow(RowResetUi())
    val ui: StateFlow<RowResetUi> = combine(offered, signUpOffered, state) { ids, pending, now -> now.copy(offered = ids, signUpOffered = pending) }
        .stateIn(scope, sharing, RowResetUi())

    fun send(id: String, email: String) = once(id, email, { it.offered }) { address ->
        when (val result = reset(id)) {
            AuthResult.Done -> true to words.sent(address)
            AuthResult.Offline -> false to words.offline()
            is AuthResult.Failed -> false to if (result.unconfirmed) result.message else words.notSent(result.message)
        }
    }

    /** Once started it finishes, as the iPhone's; the page closed meanwhile, a failure is told over the page the person is on. */
    fun resendSignUp(id: String, email: String, name: String) = once(id, email, { it.signUpOffered }) { address ->
        // Asked again meanwhile, from Edit user or from here opened anew: the answer is told there.
        var passedOn = false
        withContext(NonCancellable) {
            val answer = when (val result = signUp(address) { passedOn = true }) {
                SignUpEmailResult.Sent -> true to words.signUpSent(address)
                SignUpEmailResult.Offline -> false to words.offline()
                SignUpEmailResult.RulesUnavailable -> false to words.rules
                is SignUpEmailResult.NoInvitation -> false to result.message
                is SignUpEmailResult.NotSent -> false to words.signUpNotSent(result.why)
                SignUpEmailResult.Unconfirmed -> false to words.signUpUnconfirmed
            }
            answer.also { (sent, said) -> if (!sent && !passedOn && !scope.isActive) late(name, said) }
        }
    }

    /** One email at a time. [work]: whether it went, and what to say. */
    private fun once(id: String, email: String, offered: (RowResetUi) -> Set<String>, work: suspend (String) -> Pair<Boolean, String>) {
        val address = email.trim()
        if (address.isEmpty() || !online.value || state.value.sending != null || id !in offered(ui.value)) return
        state.value = RowResetUi(sending = id)
        scope.launch {
            val (sent, said) = try {
                work(address)
            } catch (e: Throwable) {
                state.value = RowResetUi()
                throw e
            }
            Feedback.saved(sent)
            state.value = RowResetUi(said = said)
        }
    }

    fun saidShown() = state.update { it.copy(said = null) }
}
