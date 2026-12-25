package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A person's own sign-in email on the packed rulebook (RULEBOOK §14, 1.13.0). The contract file has no sample of these three,
 * so the cases are web's own (`canonical.test.ts`, "1.13.0 §14") and iOS `Rulebook1130Tests.testSelfEmailChangeUsesTheRulebook`.
 */
@RunWith(AndroidJUnit4::class)
class OwnEmailRulesTest {
    private val engine = TestEngine.engine

    @Test fun whatSavingANewAddressDoes() = runTest {
        suspend fun typed(next: String) = engine.selfEmailChangeAction("a@x.com", next)
        assertEquals(SelfEmailChangeAction.UNCHANGED, typed(" A@X.com "))
        assertEquals("nothing typed", SelfEmailChangeAction.UNCHANGED, typed(" "))
        assertEquals(SelfEmailChangeAction.INVALID, typed("nope"))
        assertEquals(SelfEmailChangeAction.VERIFY_BEFORE_UPDATE, typed("b@x.com"))
    }

    @Test fun theWords() = runTest {
        assertEquals(
            "We sent a link to b@x.com. Open it to confirm, then sign in with b@x.com. Until then you sign in with your current email.",
            engine.selfEmailChangeSentMessage("B@x.com"),
        )
        assertEquals("Enter a valid email address.", engine.textConstant("SELF_EMAIL_INVALID_MESSAGE"))
    }

    @Test fun whatIsWrittenAfterTheNextSignIn() = runTest {
        suspend fun sync(token: String, verified: Boolean = true, organizationId: String? = "O") =
            answered(engine.signInEmailSyncWrites("U", organizationId, "a@x.com", token, verified))
        assertEquals("the same address", Answered<SignInEmailSync>(null), sync("A@x.com"))
        assertEquals("not confirmed", Answered<SignInEmailSync>(null), sync("b@x.com", verified = false))
        assertEquals(
            SignInEmailSync(objOf("""{"email":"b@x.com"}"""), "organizations/O/userEmails/b@x.com", objOf("""{"userId":"U"}"""), "organizations/O/userEmails/a@x.com"),
            sync("B@x.com").value,
        )
        assertEquals("no company", SignInEmailSync(objOf("""{"email":"b@x.com"}"""), null, null, null), sync("b@x.com", organizationId = null).value)
    }
}
