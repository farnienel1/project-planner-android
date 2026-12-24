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

    fun say(message: String) {
        text.value = message
    }

    fun clear() {
        text.value = null
    }
}
