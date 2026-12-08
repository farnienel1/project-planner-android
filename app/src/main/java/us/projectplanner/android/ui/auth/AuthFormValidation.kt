package us.projectplanner.android.ui.auth

/**
 * The sign-in form's own checks, copied word for word from iOS `AuthFormValidation.swift`. This is form input, not a
 * business rule: the rulebook has no export for it (listed as a proposal in the PR so web, iOS and Android share one).
 */
internal object AuthFormValidation {
    const val EMAIL_REQUIRED = "Please enter your email address."
    const val EMAIL_INVALID = "Please add a valid email address."
    const val PASSWORD_REQUIRED = "Please enter your password."

    private val emailPattern = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")

    fun emailMessage(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return EMAIL_REQUIRED
        if (trimmed.length > 254 || !emailPattern.matches(trimmed)) return EMAIL_INVALID
        return null
    }

    fun loginMessages(email: String, password: String): List<String> =
        listOfNotNull(emailMessage(email), if (password.trim().isEmpty()) PASSWORD_REQUIRED else null)
}
