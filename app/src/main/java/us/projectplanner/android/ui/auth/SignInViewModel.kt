package us.projectplanner.android.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.feedback.SignInWelcome
import javax.inject.Inject

data class SignInUi(
    val email: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

data class ResetUi(val busy: Boolean = false, val error: String? = null, val sentTo: String? = null)

@HiltViewModel
class SignInViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val engine: RulebookEngine,
    private val appLock: AppLockService,
) : ViewModel() {
    private val _ui = MutableStateFlow(SignInUi())
    val ui: StateFlow<SignInUi> = _ui.asStateFlow()

    private val _reset = MutableStateFlow(ResetUi())
    val reset: StateFlow<ResetUi> = _reset.asStateFlow()

    fun onEmail(value: String) = _ui.update { it.copy(email = value, error = null) }
    fun onPassword(value: String) = _ui.update { it.copy(password = value, error = null) }

    /** iOS `AuthenticationView.signIn`: form checks joined by new lines, then Firebase; offline is the rulebook's sentence. */
    fun signIn() {
        val current = _ui.value
        if (current.busy) return
        val problems = AuthFormValidation.loginMessages(current.email, current.password)
        if (problems.isNotEmpty()) {
            _ui.update { it.copy(error = problems.joinToString("\n")) }
            return
        }
        _ui.update { it.copy(busy = true, error = null) }
        // A password typed just now: the app lock doesn't lock straight away and offers itself instead (iOS
        // `noteInteractiveSignIn`). Said before the call, because Firebase reports the account before the call returns.
        appLock.noteInteractiveSignIn()
        viewModelScope.launch {
            val error = when (val result = auth.signIn(current.email, current.password)) {
                AuthResult.Done -> null
                AuthResult.Offline -> offlineMessage()
                is AuthResult.Failed -> result.message
            }
            if (error != null) appLock.cancelInteractiveSignIn()
            // Feedback guide §2.1 (iOS `SignInWelcome.signedIn()`): the sign-in chord, once, for this sign-in only; it
            // plays when Home first draws, while Sounds is on.
            else SignInWelcome.signedIn()
            // On success the session screen takes over and the form starts empty next time, as iOS's view does.
            _ui.update { if (error == null) SignInUi() else it.copy(busy = false, error = error) }
        }
    }

    private var resetJob: Job? = null

    /** A fresh reset screen; a send still running from an earlier one is dropped, so it can't land here. */
    fun startReset() {
        resetJob?.cancel()
        _reset.value = ResetUi()
    }

    /** iOS `PasswordResetView.sendPasswordReset`. */
    fun sendReset(email: String) {
        AuthFormValidation.emailMessage(email)?.let { message ->
            _reset.update { it.copy(error = message) }
            return
        }
        _reset.update { it.copy(busy = true, error = null) }
        resetJob?.cancel()
        resetJob = viewModelScope.launch {
            _reset.value = when (val result = auth.sendPasswordReset(email)) {
                AuthResult.Done -> ResetUi(sentTo = email.trim())
                AuthResult.Offline -> ResetUi(error = offlineMessage())
                is AuthResult.Failed -> ResetUi(error = result.message)
            }
        }
    }

    private suspend fun offlineMessage(): String = engine.offlineOnlineOnlyMessage() ?: RULES_UNAVAILABLE

    private companion object {
        const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"
    }
}
