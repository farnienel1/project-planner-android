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
import us.projectplanner.android.data.SignUpPerson
import us.projectplanner.android.ui.feedback.Feedback

/** The person the key's question names. [email] as it is sent to; [name] empty: the question has the address alone. */
data class RowResetAsk(val id: String, val email: String, val name: String)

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
    /** "Send a password reset email?": the key was touched, and nothing goes until the answer. */
    val asking: RowResetAsk? = null,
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
    private val signUp: suspend (person: SignUpPerson, passedOn: () -> Unit) -> SignUpEmailResult,
    private val online: StateFlow<Boolean>,
    private val words: RowResetWords,
    sharing: SharingStarted = SharingStarted.WhileSubscribed(5_000),
    /** Whether the page is still open. [scope] cannot tell: a list's view model outlives its page (`StartsAgain`). */
    private val pageOpen: () -> Boolean = { true },
    /** Once the page has closed: whose email did not go, why, and whether it was the password reset ([LateInvitations]). */
    private val late: (person: String, why: String, passwordReset: Boolean) -> Unit = { _, _, _ -> },
) {
    private val state = MutableStateFlow(RowResetUi())
    val ui: StateFlow<RowResetUi> = combine(offered, signUpOffered, state) { ids, pending, now ->
        // The key went (a colleague deleted or changed them): its question goes with it, as the iPhone's goes with its row.
        val asking = now.asking?.takeIf { it.id in ids }
        if (asking !== now.asking) state.update { if (it.asking === now.asking) it.copy(asking = null) else it }
        now.copy(offered = ids, signUpOffered = pending, asking = asking)
    }
        .stateIn(scope, sharing, RowResetUi())

    /** The key: one touch only asks, as the iPhone's and the website's (owner, 31 Dec 2026). Never for an email that could not go. */
    fun ask(id: String, email: String, name: String) {
        val address = email.trim()
        if (mayGo(id, address) { it.offered }) state.update { it.copy(asking = RowResetAsk(id, address, name.trim().takeIf { n -> n != address }.orEmpty())) }
    }

    /** "Send email": without a signal the question stays. */
    fun answerYes() {
        val asked = state.value.asking?.takeIf { online.value } ?: return
        dontAsk()
        send(asked.id, asked.email, asked.name.ifEmpty { asked.email })
    }

    /** "Cancel", or the page has closed: nothing goes. */
    fun dontAsk() = state.update { it.copy(asking = null) }

    private fun send(id: String, email: String, name: String) = once(id, email, name, passwordReset = true, { it.offered }) { address ->
        when (val result = reset(id)) {
            AuthResult.Done -> Answer(true, words.sent(address))
            AuthResult.Offline -> Answer(false, words.offline())
            is AuthResult.Failed -> Answer(false, if (result.unconfirmed) result.message else words.notSent(result.message))
        }
    }

    fun resendSignUp(id: String, email: String, name: String) = once(id, email, name, passwordReset = false, { it.signUpOffered }) { address ->
        // Asked again meanwhile, from Edit user: the answer is told there.
        var passedOn = false
        when (val result = signUp(SignUpPerson(id, address)) { passedOn = true }) {
            SignUpEmailResult.Sent -> Answer(true, words.signUpSent(address), passedOn)
            SignUpEmailResult.Offline -> Answer(false, words.offline(), passedOn)
            SignUpEmailResult.RulesUnavailable -> Answer(false, words.rules, passedOn)
            is SignUpEmailResult.NoInvitation -> Answer(false, result.message, passedOn)
            is SignUpEmailResult.NotSent -> Answer(false, words.signUpNotSent(result.why), passedOn)
            SignUpEmailResult.Unconfirmed -> Answer(false, words.signUpUnconfirmed, passedOn)
        }
    }

    /** What came of an email: whether it went, and what to say. [passedOn]: somebody who asked later says it. */
    private class Answer(val sent: Boolean, val said: String, val passedOn: Boolean = false)

    /**
     * One email at a time. Once started it finishes, as the iPhone's. The page closed meanwhile, a failure is told over the
     * page the person is on ([late]), and nothing is left to be said at the next visit, which finds this same controller; the
     * page opened again before the answer, it is said there.
     */
    private fun once(id: String, email: String, name: String, passwordReset: Boolean, offered: (RowResetUi) -> Set<String>, work: suspend (String) -> Answer) {
        val address = email.trim()
        if (!mayGo(id, address, offered)) return
        state.value = RowResetUi(sending = id)
        scope.launch {
            val (sent, said) = try {
                withContext(NonCancellable) {
                    val answer = work(address)
                    val left = !(scope.isActive && pageOpen())
                    if (left && !answer.sent && !answer.passedOn) late(name, answer.said, passwordReset)
                    answer.sent to answer.said.takeUnless { left || answer.passedOn }
                }
            } catch (e: Throwable) {
                state.value = RowResetUi()
                throw e
            }
            Feedback.saved(sent)
            state.value = RowResetUi(said = said)
        }
    }

    private fun mayGo(id: String, address: String, offered: (RowResetUi) -> Set<String>) =
        address.isNotEmpty() && online.value && state.value.sending == null && id in offered(ui.value)

    fun saidShown() = state.update { it.copy(said = null) }
}
