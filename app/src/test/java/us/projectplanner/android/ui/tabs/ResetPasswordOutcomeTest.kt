package us.projectplanner.android.ui.tabs

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.AuthResult

/** More's "Reset password": what the person is told came of it. */
class ResetPasswordOutcomeTest {
    private var offlineAsked = 0

    private suspend fun told(result: AuthResult) = ResetPasswordOutcome.of(result, "sam@example.test") { offlineAsked++; "You are offline." }

    @Test fun whatCameOfItIsSaid() = runTest {
        assertEquals(ResetPasswordOutcome.Sent("sam@example.test"), told(AuthResult.Done))
        assertEquals(ResetPasswordOutcome.NotSent("Too many requests."), told(AuthResult.Failed("Too many requests.")))
        assertEquals("nothing is asked of the rulebook until it is needed", 0, offlineAsked)
        assertEquals(ResetPasswordOutcome.NotSent("You are offline."), told(AuthResult.Offline))
    }

    /** No answer in time: the email may be on its way, so it is not called unsent. */
    @Test fun anEmailTheWebsiteDidNotConfirmIsNotCalledUnsent() = runTest {
        assertEquals(ResetPasswordOutcome.Unconfirmed("It may be on its way."), told(AuthResult.Failed("It may be on its way.", unconfirmed = true)))
    }
}
