package us.projectplanner.android.ui.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import us.projectplanner.android.rulebook.TextOrNone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Why the app signed the person out by itself (a locked company or a second trial, an expired session): the sign-in
 * page shows it in place of an error until something is typed (iOS `FirebaseBackend.errorMessage`, which outlives the
 * sign-out and which `AuthenticationView` shows). Kept in memory only.
 */
@Singleton
class SignedOutNotice @Inject constructor() {
    private val text = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = text.asStateFlow()

    private var reason: String? = null
    private var kept: String? = null
    private var unanswered = false

    @Synchronized fun say(message: String) {
        reason = message
        show()
    }

    /**
     * Under the reason: that changes of theirs stay on this phone, and until when (`waitingChangesKeptText`, RULEBOOK §2
     * "Signed out by the app"). The first answer said for a sign-out stands. Null, no answer: that the rules couldn't be loaded,
     * until an answer comes, as something was kept and nothing here can say what.
     */
    @Synchronized fun sayKept(answer: TextOrNone?) {
        if (kept != null) return
        unanswered = answer == null
        kept = answer?.text
        show()
    }

    @Synchronized fun clear() {
        reason = null
        kept = null
        unanswered = false
        show()
    }

    private fun show() {
        text.value = listOfNotNull(reason, kept ?: RULES_UNAVAILABLE.takeIf { unanswered }).joinToString("\n\n").ifEmpty { null }
    }

    private companion object {
        const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"
    }
}
