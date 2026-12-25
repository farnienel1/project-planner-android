package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuthException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Why Firebase did not send the link to a new sign-in address, as Change password and Sign in say it (its exceptions need a phone). */
@RunWith(AndroidJUnit4::class)
class NewEmailRefusalsTest {
    @Test fun firebasesRefusalsInTheAppsWords() {
        assertEquals(
            "still signed in: it says what to do", "For your security, sign out and sign in again, then change your email.",
            AuthRepository.newEmailMessage(FirebaseAuthException("ERROR_REQUIRES_RECENT_LOGIN", "This operation is sensitive.")),
        )
        assertEquals(AuthRepository.SESSION_EXPIRED, AuthRepository.newEmailMessage(FirebaseAuthException("ERROR_USER_TOKEN_EXPIRED", "The token has expired.")))
        for (sentence in listOf("The email address is already in use by another account.", "The email address is badly formatted.")) {
            assertEquals(sentence, AuthRepository.newEmailMessage(FirebaseAuthException("ERROR_OTHER", sentence)))
        }
        assertEquals(AuthRepository.NEW_EMAIL_FAILED, AuthRepository.newEmailMessage(Exception()))
    }
}
