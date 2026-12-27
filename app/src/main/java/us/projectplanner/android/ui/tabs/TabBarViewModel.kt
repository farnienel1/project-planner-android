package us.projectplanner.android.ui.tabs

import us.projectplanner.android.ui.feedback.Feedback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.data.PasswordResetSender
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import javax.inject.Inject

/** The "Reset password" alert's message (iOS `HomeView.resetPasswordMessage`). */
sealed interface ResetPasswordOutcome {
    /** "A password reset email has been sent to {email}." */
    data class Sent(val email: String) : ResetPasswordOutcome

    /** "The password reset email was not sent: {reason}". */
    data class NotSent(val reason: String) : ResetPasswordOutcome

    /** The email may have gone all the same: [message] by itself, never after "was not sent". */
    data class Unconfirmed(val message: String) : ResetPasswordOutcome

    companion object {
        /** What [result] is told as; [offline] is the rulebook's sentence, asked for only when it is needed. */
        suspend fun of(result: AuthResult, email: String, offline: suspend () -> String): ResetPasswordOutcome = when (result) {
            AuthResult.Done -> Sent(email)
            AuthResult.Offline -> NotSent(offline())
            is AuthResult.Failed -> if (result.unconfirmed) Unconfirmed(result.message) else NotSent(result.message)
        }
    }
}

/**
 * The bar's saved order for the signed-in account ([TabOrderPreference], iOS `LocalLayoutPreferences`) and the More
 * sheet's Reset password (iOS `HomeView` `.mainMenuResetPassword`). Display ordering and the reset email only: which tabs
 * a person gets is the rulebook's `navigationPages` answer, passed in as `pages`.
 */
@HiltViewModel
class TabBarViewModel @Inject constructor(
    private val preference: TabOrderPreference,
    private val passwordReset: PasswordResetSender,
    @param:ForPages private val engine: RulebookEngine,
) : ViewModel() {
    private val _order = MutableStateFlow<List<String>>(emptyList())

    /** The saved order (page keys), empty until the first [sync]: then [TabBarOrder.layout] uses iOS's default order. */
    val order: StateFlow<List<String>> = _order.asStateFlow()

    private val _reset = MutableStateFlow<ResetPasswordOutcome?>(null)
    val reset: StateFlow<ResetPasswordOutcome?> = _reset.asStateFlow()
    private var resetting: Job? = null

    /**
     * iOS `syncMovableTabOrderWithCurrentPermissions` (on appear, a new account, new permissions): the saved order
     * merged with [pages]' tabs and saved. While [pages] allows no movable tab the saved order is left alone.
     */
    fun sync(uid: String, pages: Set<String>) {
        _order.value = preference.sync(uid, pages) ?: preference.load(uid)
    }

    /** iOS `swapMovableTabs`: [source] dragged onto [destination]; saved at once. */
    fun swap(uid: String, pages: Set<String>, source: String, destination: String) {
        val updated = TabBarOrder.swapped(_order.value, TabBarOrder.defaults(pages), source, destination) ?: return
        _order.value = updated
        preference.save(uid, updated)
    }

    /**
     * Sends the app's own password reset email to [email], the signed-in address (nothing happens without one, as iOS),
     * and shows the outcome; the result is never swallowed ([PasswordResetSender]). No Firestore write.
     */
    fun resetPassword(email: String?) {
        if (email.isNullOrEmpty() || resetting?.isActive == true) return
        resetting = viewModelScope.launch {
            val result = passwordReset.send(email)
            // iOS `HomeView` (More › Reset password): `Feedback.saved(true)` / `saved(false)`.
            Feedback.saved(result == AuthResult.Done)
            _reset.value = ResetPasswordOutcome.of(result, email) { engine.offlineOnlineOnlyMessage() ?: RULES_UNAVAILABLE }
        }
    }

    fun dismissReset() {
        _reset.value = null
    }

    private companion object {
        const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"
    }
}
