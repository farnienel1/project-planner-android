package us.projectplanner.android.ui.settings

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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

    /** The rules are asked before the change is sent: a second tap in that moment sends no second change. */
    @Test fun aSecondTapOnSaveSendsOneChange() = runTest {
        val state = MutableStateFlow(form)
        val sent = mutableListOf<PasswordForm>()
        repeat(2) {
            launch { state.saveOnce(policy = { delay(50); Answered(null) }) { sent += it } }
        }
        advanceUntilIdle()
        assertEquals(listOf(form), sent)
        assertTrue("until the change answers", state.value.saving)
    }

    @Test fun aRefusedPasswordCanBeSavedAgain() = runTest {
        val state = MutableStateFlow(form)
        val sent = mutableListOf<PasswordForm>()
        state.saveOnce(policy = { Answered("Password must be at least 8 characters.") }) { sent += it }
        assertEquals(PasswordProblem.Policy("Password must be at least 8 characters."), state.value.problem)
        assertFalse(state.value.saving)
        state.saveOnce(policy = { Answered(null) }) { sent += it }
        assertEquals(1, sent.size)
    }

    /** Left while the rules are asked: the emptied form is the next visit's, and says nothing about the last press. */
    @Test fun aFormLeftWhileTheRulesAreAskedSaysNothingAfterwards() = runTest {
        val state = MutableStateFlow(form)
        launch { state.saveOnce(policy = { delay(50); Answered("Password must be at least 8 characters.") }) { } }
        runCurrent()
        assertTrue(state.value.saving)
        state.value = PasswordForm()
        advanceUntilIdle()
        assertEquals(PasswordForm(), state.value)
    }
}
