package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The signed-out email forms (SignInFormRules.kt) answer from the real packed rulebook: RULEBOOK §14 (P12). */
@RunWith(AndroidJUnit4::class)
class SignInFormRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun anEmptyFormGivesBothMessagesTheEmailsFirst() = runTest {
        assertEquals(listOf("Please enter your email address.", "Please enter your password."), engine.signInFormMessages("  ", " "))
    }

    @Test fun aFilledFormHasNothingToSay() = runTest {
        assertEquals(emptyList<String>(), engine.signInFormMessages(" sam@example.test ", "secret"))
        assertEquals(Answered<String>(null), engine.signInEmailMessage(" sam@example.test "))
    }

    @Test fun aBadEmailIsNamed() = runTest {
        for (bad in listOf("a", "a@b", "a b@c.d", "@c.d", "a@b@c.d", "a".repeat(250) + "@b.co")) {
            assertEquals(bad, Answered("Please add a valid email address."), engine.signInEmailMessage(bad))
        }
        assertEquals(Answered("Please enter your email address."), engine.signInEmailMessage(" "))
        assertEquals(listOf("Please add a valid email address."), engine.signInFormMessages("a@b", "secret"))
    }
}
