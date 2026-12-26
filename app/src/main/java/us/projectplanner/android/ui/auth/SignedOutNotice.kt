package us.projectplanner.android.ui.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    @Synchronized fun say(message: String) {
        reason = message
        show()
    }

    /**
     * Under the reason: that changes of theirs stay on this phone, and until when (`waitingChangesKeptText`, RULEBOOK §2
     * "Signed out by the app"). The first one said for a sign-out stands. Null (none, or no answer): nothing is added.
     */
    @Synchronized fun sayKept(text: String?) {
        if (kept != null) return
        kept = text
        show()
    }

    @Synchronized fun clear() {
        reason = null
        kept = null
        show()
    }

    private fun show() {
        text.value = listOfNotNull(reason, kept).joinToString("\n\n").ifEmpty { null }
    }
}
