package us.projectplanner.android.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** Who is signed in, as far as the screens need to know. */
data class SignedInUser(val uid: String, val email: String?, val emailVerified: Boolean)

sealed interface AuthResult {
    data object Done : AuthResult

    /** No internet. The screen shows the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data object Offline : AuthResult

    /** [unconfirmed]: an email that may have gone all the same, so [message] is said by itself, never after "was not sent". */
    data class Failed(val message: String, val unconfirmed: Boolean = false) : AuthResult
}

/** What Change password came to (parity A21). */
sealed interface PasswordChangeResult {
    data object Changed : PasswordChangeResult

    /** No internet. The page shows the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data object Offline : PasswordChangeResult

    /**
     * The session is no longer valid (iOS `isSessionExpiredOrInvalidCredential`: invalid or expired token, or a recent
     * sign-in needed): the page signs the person out, who is told [message] (iOS `sessionExpiredMessage`).
     */
    data class SessionExpired(val message: String) : PasswordChangeResult

    /** Firebase refused it (for example a wrong current password); [message] is Firebase's sentence. */
    data class Failed(val message: String) : PasswordChangeResult
}

/**
 * Firebase Authentication, shaped like iOS `FirebaseBackend.signIn` / `sendPasswordResetEmailFromLogin` and
 * `SignInAuthError`. No business rule lives here.
 */
class AuthRepository(
    private val auth: FirebaseAuth,
    /**
     * Runs before every sign-out with the uid still signed in: removes this phone's push token from that account
     * (`PushTokenRegistrar.removeBeforeSignOut`, bounded by `WRITE_TIMINGS.signOutCleanupSeconds`; it never throws).
     */
    private val signOutCleanup: suspend (uid: String) -> Unit = {},
) : SignInEmailAccount {
    /** The uid signed in right now, or null. For checks made outside any page (known issue #128's late clean-up). */
    val currentUid: String? get() = auth.currentUser?.uid

    /** The signed-in person, or null. Emits on every sign-in and sign-out. */
    val user: Flow<SignedInUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.toSignedIn()) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }.distinctUntilChanged()

    /**
     * The password goes as it was typed, as web sends it (`completeEmailSignIn`): Change password and Delete my account do not
     * trim it either, so a trimmed one can never be a password that starts or ends with a space. The user is then reloaded, as iOS.
     */
    suspend fun signIn(email: String, password: String): AuthResult = guard(SIGN_IN_FAILED) {
        auth.signInWithEmailAndPassword(email.trim(), password).await()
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

    /**
     * Change password (parity A21), as iOS `FirebaseBackend.changePassword`: reauthenticate with the email and the
     * current password, then Firebase Auth `updatePassword`. Online only (`account.password`): the page asks first.
     * The new password's length is the rulebook's (`passwordPolicyError`), checked by the page before this is called;
     * anything else is whatever Firebase Auth enforces, and its sentence is shown. An expired session is said, and the page
     * signs out.
     */
    suspend fun changePassword(currentPassword: String, newPassword: String): PasswordChangeResult {
        val user = auth.currentUser ?: return PasswordChangeResult.Failed(NOT_SIGNED_IN)
        val email = user.email ?: return PasswordChangeResult.Failed(NOT_SIGNED_IN)
        return try {
            user.reauthenticate(EmailAuthProvider.getCredential(email, currentPassword)).await()
            user.updatePassword(newPassword).await()
            PasswordChangeResult.Changed
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseNetworkException) {
            PasswordChangeResult.Offline
        } catch (e: Exception) {
            if (isSessionExpired(e)) {
                PasswordChangeResult.SessionExpired(SESSION_EXPIRED)
            } else {
                PasswordChangeResult.Failed(e.localizedMessage?.trim()?.ifEmpty { null } ?: CHANGE_PASSWORD_FAILED)
            }
        }
    }

    /**
     * Another sign-in address (parity A56), as iOS `sendVerifyBeforeUpdateEmail`: Firebase emails a link to [email], and the
     * address changes when it is opened. Its refusals are said as Change password and Sign in say them ([newEmailMessage]).
     */
    override suspend fun askNewEmail(uid: String, email: String): AuthResult {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: return AuthResult.Failed(NOT_SIGNED_IN)
        return try {
            user.verifyBeforeUpdateEmail(email).await()
            AuthResult.Done
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseNetworkException) {
            AuthResult.Offline
        } catch (e: Exception) {
            AuthResult.Failed(newEmailMessage(e))
        }
    }

    override suspend fun refreshed(uid: String): SignedInUser? {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: return null
        user.reload().await()
        user.getIdToken(true).await()
        return auth.currentUser?.takeIf { it.uid == uid }?.toSignedIn()
    }

    /**
     * The one sign-out path (RULEBOOK §13 "Every iOS sign-out goes through one path", iOS PR #166
     * `FirebaseBackend.signOutRemovingPushToken`): the Settings button, Sign out anyway, a deleted account and an expired
     * session all come here. This phone's push token is removed from the signed-in account first ([signOutCleanup],
     * a bounded wait), then Firebase Auth signs out. Neither step is cut short when the caller goes away, so a page
     * closing mid-wait never leaves the person signed in. A sign-out Firebase starts itself does not pass here; the
     * server's single-owner rule (`pushTokenSingleOwner`) covers it, as on iOS.
     */
    suspend fun signOut() = withContext(NonCancellable) {
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }?.let { uid -> signOutCleanup(uid) }
        auth.signOut()
    }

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
        /**
         * iOS `isSessionExpiredOrInvalidCredential` (FIRAuthErrorDomain 17017 invalid user token, 17021 user token
         * expired, 17014 requires recent login), by the Android SDK's codes for the same answers.
         */
        fun isSessionExpired(error: Exception): Boolean {
            if (error is FirebaseAuthRecentLoginRequiredException) return true
            val code = (error as? FirebaseAuthException)?.errorCode ?: return false
            return code in SESSION_EXPIRED_CODES
        }

        private val SESSION_EXPIRED_CODES = setOf("ERROR_INVALID_USER_TOKEN", "ERROR_USER_TOKEN_EXPIRED", "ERROR_REQUIRES_RECENT_LOGIN")

        /** iOS `FirebaseBackend.sessionExpiredMessage`. */
        const val SESSION_EXPIRED = "Your session has expired. Please sign in again with your current email and password."

        /** iOS `changePassword` with no signed-in user ("No user signed in"). */
        const val NOT_SIGNED_IN = "No user signed in"

        /** Only when Firebase gives no sentence of its own (iOS shows Firebase's `localizedDescription`). */
        const val CHANGE_PASSWORD_FAILED = "Couldn't change your password. Try again."

        /** Only when Firebase gives no sentence of its own (iOS shows Firebase's `localizedDescription`). */
        const val NEW_EMAIL_FAILED = "Couldn't change your sign-in email. Try again."

        /** The website's words (`CHANGE_EMAIL_RECENT_LOGIN_MESSAGE`): Firebase takes a new address only soon after a sign-in, and the person is still signed in. */
        const val NEW_EMAIL_SIGN_IN_AGAIN = "For your security, sign out and sign in again, then change your email."

        /**
         * Why Firebase did not send the link to a new address: the sign-in is too old ([SESSION_EXPIRED], as Change password
         * says it), else Firebase's own sentence (the address is another account's, or is none).
         */
        fun newEmailMessage(error: Exception): String = when {
            error is FirebaseAuthRecentLoginRequiredException || (error as? FirebaseAuthException)?.errorCode == "ERROR_REQUIRES_RECENT_LOGIN" -> NEW_EMAIL_SIGN_IN_AGAIN
            isSessionExpired(error) -> SESSION_EXPIRED
            else -> presentedMessage(error, NEW_EMAIL_FAILED)
        }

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
