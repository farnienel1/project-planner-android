package us.projectplanner.android.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.Answered

/** Change password's checks, in iOS `changePassword()` order; the length rule is the rulebook's answer passed in. */
class PasswordFormTest {
    private val form = PasswordForm(current = "old-one", new = "new-password", confirm = "new-password")

    @Test fun anAcceptedMatchingPasswordIsSent() {
        assertEquals(PasswordCheck.Send, form.check(Answered(null)))
    }

    @Test fun theRulebooksMessageComesFirst() {
        val short = form.copy(new = "short", confirm = "other")
        assertEquals(
            PasswordCheck.Problem(PasswordProblem.Policy("Password must be at least 8 characters.")),
            short.check(Answered("Password must be at least 8 characters.")),
        )
    }

    @Test fun thenTheConfirmationMustMatch() {
        assertEquals(PasswordCheck.Problem(PasswordProblem.Mismatch), form.copy(confirm = "different").check(Answered(null)))
    }

    @Test fun noRulebookAnswerNeverLetsThePasswordThrough() {
        assertEquals(PasswordCheck.Problem(PasswordProblem.RulesUnavailable), form.check(null))
    }

    @Test fun anEmptyCurrentPasswordSendsNothingAndSaysNothing() {
        assertEquals(PasswordCheck.Incomplete, form.copy(current = "").check(Answered(null)))
    }

    @Test fun dirtyWhenAnyFieldIsTyped() {
        assertFalse(PasswordForm().dirty)
        assertTrue(PasswordForm(confirm = "x").dirty)
        assertEquals(PasswordForm(changed = true), form.copy(changed = true).cleared())
    }
}
