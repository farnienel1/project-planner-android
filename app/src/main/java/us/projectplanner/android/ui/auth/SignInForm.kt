package us.projectplanner.android.ui.auth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.signInEmailMessage
import us.projectplanner.android.rulebook.signInFormMessages

/**
 * The sign-in and reset-password pages.
 *
 * [ready]: the rulebook had nothing to say about what is typed, so Sign In is bright (iOS `isFormValid`); it is dim
 * until it has answered. [offlineMessage]: the phone has no internet and this is the rulebook's sentence for it, so
 * Sign In is off with the sentence under it (iOS `.onlineOnly(isOnline:)`, RULEBOOK §2).
 */
data class SignInUi(
    val email: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val ready: Boolean = false,
    val offlineMessage: String? = null,
)

data class ResetUi(val busy: Boolean = false, val error: String? = null, val sentTo: String? = null)

/** What the pages ask for: signing in ([us.projectplanner.android.data.AuthRepository]) and the reset email ([us.projectplanner.android.data.PasswordResetSender]). */
interface SignInAuth {
    suspend fun signIn(email: String, password: String): AuthResult
    suspend fun sendPasswordReset(email: String): AuthResult
}

/** What signing in with a password tells the app lock and the sign-in chord. */
interface SignInMoments {
    /** Said before the call: Firebase reports the account before the call returns. */
    fun starting()
    fun failed()
    fun signedIn()
}

/**
 * The state behind iOS `AuthenticationView` and `PasswordResetView`. Which messages the typed form gets is the
 * rulebook's (`signInFormMessages`, `signInEmailMessage`; RULEBOOK §14). With no answer nothing is sent and the page
 * says "Couldn't load the rules — try again".
 */
class SignInForm(
    private val engine: RulebookEngine,
    private val auth: SignInAuth,
    private val moments: SignInMoments,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val notice: SignedOutNotice = SignedOutNotice(),
) {
    private val _ui = MutableStateFlow(SignInUi())
    val ui: StateFlow<SignInUi> = _ui.asStateFlow()

    private val _reset = MutableStateFlow(ResetUi())
    val reset: StateFlow<ResetUi> = _reset.asStateFlow()

    private var checking: Job? = null
    private var resetJob: Job? = null

    init {
        scope.launch {
            online.collect { isOnline ->
                val message = if (isOnline) null else offlineMessage()
                _ui.update { it.copy(offlineMessage = message) }
            }
        }
    }

    init {
        scope.launch {
            notice.message.collect { message -> if (message != null) _ui.update { it.copy(error = message) } }
        }
    }

    fun onEmail(value: String) = typed { it.copy(email = value) }
    fun onPassword(value: String) = typed { it.copy(password = value) }

    private fun typed(change: (SignInUi) -> SignInUi) {
        val before = _ui.value
        notice.clear()
        _ui.update { change(it).copy(error = null) }
        val now = _ui.value
        if (now.email == before.email && now.password == before.password) return
        checking?.cancel()
        checking = scope.launch {
            val ready = engine.signInFormMessages(now.email, now.password)?.isEmpty() == true
            _ui.update { if (it.email == now.email && it.password == now.password) it.copy(ready = ready) else it }
        }
    }

    /** iOS `AuthenticationView.signIn`: no internet first, then the form's messages one a line, then Firebase. */
    fun signIn() {
        val current = _ui.value
        if (current.busy) return
        notice.clear()
        _ui.update { it.copy(busy = true, error = null) }
        scope.launch {
            val refusal = refusalBeforeSignIn(current)
            if (refusal != null) {
                _ui.update { it.copy(busy = false, error = refusal) }
                return@launch
            }
            moments.starting()
            val error = when (val result = auth.signIn(current.email, current.password)) {
                AuthResult.Done -> null
                AuthResult.Offline -> offlineMessage()
                is AuthResult.Failed -> result.message
            }
            if (error != null) moments.failed() else moments.signedIn()
            // On success the session screen takes over and the form starts empty next time, as iOS's view does.
            // A session that ended while this was answering (a locked company) keeps its own words.
            val said = notice.message.value ?: error
            _ui.update { if (error == null) SignInUi(offlineMessage = it.offlineMessage, error = said) else it.copy(busy = false, error = said) }
        }
    }

    private suspend fun refusalBeforeSignIn(form: SignInUi): String? {
        if (!online.value) return offlineMessage()
        val messages = engine.signInFormMessages(form.email, form.password) ?: return RULES_UNAVAILABLE
        return messages.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** A fresh reset page; a send still running from an earlier one is dropped, so it can't land here. */
    fun startReset() {
        resetJob?.cancel()
        _reset.value = ResetUi()
    }

    /** iOS `PasswordResetView.sendPasswordReset`. */
    fun sendReset(email: String) {
        if (_reset.value.busy) return
        _reset.update { it.copy(busy = true, error = null) }
        resetJob?.cancel()
        resetJob = scope.launch {
            val checked = engine.signInEmailMessage(email)
            _reset.value = when {
                checked == null -> ResetUi(error = RULES_UNAVAILABLE)
                checked.value != null -> ResetUi(error = checked.value)
                else -> when (val result = auth.sendPasswordReset(email)) {
                    AuthResult.Done -> ResetUi(sentTo = email.trim())
                    AuthResult.Offline -> ResetUi(error = offlineMessage())
                    is AuthResult.Failed -> ResetUi(error = result.message)
                }
            }
        }
    }

    private suspend fun offlineMessage(): String = engine.offlineOnlineOnlyMessage() ?: RULES_UNAVAILABLE

    private companion object {
        const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"
    }
}
