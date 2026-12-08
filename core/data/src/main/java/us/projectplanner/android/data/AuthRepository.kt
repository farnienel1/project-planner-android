package us.projectplanner.android.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException

/** Who is signed in, as far as the screens need to know. */
data class SignedInUser(val uid: String, val email: String?, val emailVerified: Boolean)

sealed interface AuthResult {
    data object Done : AuthResult

    /** No internet. The screen shows the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data object Offline : AuthResult

    data class Failed(val message: String) : AuthResult
}

/**
 * Firebase Authentication, shaped like iOS `FirebaseBackend.signIn` / `sendPasswordResetEmailFromLogin` and
 * `SignInAuthError`. No business rule lives here.
 */
class AuthRepository(private val auth: FirebaseAuth) {
    /** The signed-in person, or null. Emits on every sign-in and sign-out. */
    val user: Flow<SignedInUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.toSignedIn()) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }.distinctUntilChanged()

    /** iOS trims both the email and the password before signing in, then reloads the user. */
    suspend fun signIn(email: String, password: String): AuthResult = guard(SIGN_IN_FAILED) {
        auth.signInWithEmailAndPassword(email.trim(), password.trim()).await()
        try {
            auth.currentUser?.reload()?.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // As iOS (`try? reload()`): a failed reload doesn't undo the sign-in.
        }
        if (auth.currentUser == null) AuthResult.Failed(SIGN_IN_FAILED) else AuthResult.Done
    }

    suspend fun sendPasswordReset(email: String): AuthResult = guard(RESET_FAILED) {
        auth.sendPasswordResetEmail(email.trim()).await()
        AuthResult.Done
    }

    fun signOut() = auth.signOut()

    private suspend fun guard(fallback: String, block: suspend () -> AuthResult): AuthResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: FirebaseNetworkException) {
        AuthResult.Offline
    } catch (e: Exception) {
        AuthResult.Failed(presentedMessage(e, fallback))
    }

    companion object {
        /** iOS `SignInAuthError.accountDoesNotExist`. */
        const val ACCOUNT_DOES_NOT_EXIST = "This account does not exist."

        /** iOS `AuthenticationView` when Firebase gave no message. */
        const val SIGN_IN_FAILED = "Sign in failed. Please check your email/password and try again."

        /** Only when Firebase gives no sentence of its own (iOS shows Firebase's `localizedDescription`). */
        const val RESET_FAILED = "Couldn't send the reset link. Try again."

        /**
         * iOS `SignInAuthError.presentedMessage`: a missing account, and the "invalid credential" answer Firebase gives
         * for a missing account or a wrong password when email-enumeration protection is on, both read "This account
         * does not exist."; anything else keeps Firebase's own sentence.
         */
        fun presentedMessage(error: Exception, fallback: String): String {
            val code = (error as? FirebaseAuthException)?.errorCode
            // Sign-in only: iOS `SignInAuthError` isn't used for password reset.
            if (fallback == SIGN_IN_FAILED && (error is FirebaseAuthInvalidUserException && code == "ERROR_USER_NOT_FOUND" ||
                    code == "ERROR_INVALID_CREDENTIAL")) {
                return ACCOUNT_DOES_NOT_EXIST
            }
            return error.localizedMessage?.trim()?.ifEmpty { null } ?: fallback
        }
    }
}

private fun FirebaseUser.toSignedIn() = SignedInUser(uid, email, isEmailVerified)
