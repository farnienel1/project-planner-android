package us.projectplanner.android.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Test

/** The same answers as iOS `AuthFormValidationTests`: email first, then password, joined by new lines on screen. */
class AuthFormValidationTest {
    @Test fun emptyFormGivesBothMessagesInOrder() {
        assertEquals(
            listOf("Please enter your email address.", "Please enter your password."),
            AuthFormValidation.loginMessages("  ", " "),
        )
    }

    @Test fun badEmails() {
        for (bad in listOf("a", "a@b", "a b@c.d", "@c.d", "a@b@c.d")) {
            assertEquals(bad, "Please add a valid email address.", AuthFormValidation.emailMessage(bad))
        }
        assertEquals("Please add a valid email address.", AuthFormValidation.emailMessage("a".repeat(250) + "@b.co"))
    }

    @Test fun goodFormHasNoMessages() {
        assertEquals(emptyList<String>(), AuthFormValidation.loginMessages("  someone@example.com ", "secret"))
    }
}
