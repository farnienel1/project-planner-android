package us.projectplanner.android.ui.settings

import us.projectplanner.android.rulebook.Answered

/**
 * The Change password form (A21, iOS `ChangePasswordView`). The length rule is the rulebook's `passwordPolicyError`
 * (RULEBOOK §14), passed in as [policy]; this only holds what was typed and orders the checks as iOS does.
 */
data class PasswordForm(
    val current: String = "",
    val new: String = "",
    val confirm: String = "",
    val saving: Boolean = false,
    /** Shown before anything is sent (iOS `localErrorMessage`). */
    val problem: PasswordProblem? = null,
    /** Firebase's refusal, or the session-expired sentence (iOS `firebaseBackend.errorMessage`). */
    val failure: String? = null,
    /** "Password changed successfully"; the page closes two seconds later. */
    val changed: Boolean = false,
) {
    /** iOS `isDirty`: any field typed in. */
    val dirty: Boolean get() = current.isNotEmpty() || new.isNotEmpty() || confirm.isNotEmpty()

    /**
     * iOS `changePassword()` before it sends: the rulebook's password message first, then "do not match"; null when the
     * form may be sent. [policy] is `passwordPolicyError(new, email)`, or null when the rules could not answer.
     * An empty current password sends nothing and says nothing (iOS `isFormValid`).
     */
    fun check(policy: Answered<String>?): PasswordCheck = when {
        new.isNotEmpty() && policy == null -> PasswordCheck.Problem(PasswordProblem.RulesUnavailable)
        new.isNotEmpty() && policy?.value != null -> PasswordCheck.Problem(PasswordProblem.Policy(policy?.value.orEmpty()))
        new.isNotEmpty() && new != confirm -> PasswordCheck.Problem(PasswordProblem.Mismatch)
        current.isEmpty() || new.isEmpty() -> PasswordCheck.Incomplete
        else -> PasswordCheck.Send
    }

    fun cleared(): PasswordForm = PasswordForm(changed = changed)
}

sealed interface PasswordProblem {
    /** The rulebook's sentence, e.g. "Password must be at least 8 characters." */
    data class Policy(val message: String) : PasswordProblem

    /** "The new passwords do not match." */
    data object Mismatch : PasswordProblem

    /** "Couldn't load the rules — try again": the password is never let through unchecked. */
    data object RulesUnavailable : PasswordProblem
}

sealed interface PasswordCheck {
    data object Send : PasswordCheck

    data object Incomplete : PasswordCheck

    data class Problem(val problem: PasswordProblem) : PasswordCheck
}
