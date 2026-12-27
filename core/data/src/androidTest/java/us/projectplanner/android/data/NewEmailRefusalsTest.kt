package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuthException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Why Firebase did not send the link to a new sign-in address, as Change password and Sign in say it, with the real rulebook. */
@RunWith(AndroidJUnit4::class)
class NewEmailRefusalsTest {
    private suspend fun said(error: Exception) = AuthRepository.newEmailMessage(TestEngine.engine, error)

    @Test fun firebasesRefusalsInTheAppsWords() = runTest {
        assertEquals(
            "still signed in: it says what to do", "For your security, sign out and sign in again, then change your email.",
            said(FirebaseAuthException("ERROR_REQUIRES_RECENT_LOGIN", "This operation is sensitive.")),
        )
        assertEquals(AuthRepository.SESSION_EXPIRED, said(FirebaseAuthException("ERROR_USER_TOKEN_EXPIRED", "The token has expired.")))
        for ((code, sentence) in listOf(
            "ERROR_EMAIL_ALREADY_IN_USE" to "The email address is already in use by another account.", "ERROR_INVALID_EMAIL" to "The email address is badly formatted.",
        )) {
            assertEquals("never Firebase's words", AuthRepository.NEW_EMAIL_FAILED, said(FirebaseAuthException(code, sentence)))
        }
        assertEquals("Couldn't change your sign-in email. This login is switched off.", said(FirebaseAuthException("ERROR_USER_DISABLED", "The user account has been disabled by an administrator.")))
        assertEquals(AuthRepository.NEW_EMAIL_FAILED, said(Exception()))
    }
}
