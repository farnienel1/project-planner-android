package us.projectplanner.android.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.PasswordResetSender
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.feedback.SignInWelcome
import javax.inject.Inject

/** The sign-in and reset-password pages with the app's own Firebase, app lock and connection; [SignInForm] decides. */
@HiltViewModel
class SignInViewModel @Inject constructor(
    auth: AuthRepository,
    passwordReset: PasswordResetSender,
    @ForPages engine: RulebookEngine,
    appLock: AppLockService,
    connectivity: Connectivity,
    signedOutNotice: SignedOutNotice,
) : ViewModel() {
    private val form = SignInForm(
        engine = engine,
        auth = object : SignInAuth {
            override suspend fun signIn(email: String, password: String) = auth.signIn(email, password)
            override suspend fun sendPasswordReset(email: String) = passwordReset.send(email)
        },
        moments = object : SignInMoments {
            // A password typed just now: the app lock doesn't lock straight away and offers itself instead (iOS
            // `noteInteractiveSignIn`).
            override fun starting() = appLock.noteInteractiveSignIn()
            override fun failed() = appLock.cancelInteractiveSignIn()

            // Feedback guide §2.1 (iOS `SignInWelcome.signedIn()`): the sign-in chord, once, for this sign-in only; it
            // plays when Home first draws, while Sounds is on.
            override fun signedIn() = SignInWelcome.signedIn()
        },
        online = connectivity.isOnline,
        scope = viewModelScope,
        notice = signedOutNotice,
    )

    val ui: StateFlow<SignInUi> = form.ui
    val reset: StateFlow<ResetUi> = form.reset

    fun onEmail(value: String) = form.onEmail(value)
    fun onPassword(value: String) = form.onPassword(value)
    fun signIn() = form.signIn()
    fun startReset() = form.startReset()
    fun sendReset(email: String) = form.sendReset(email)
}
