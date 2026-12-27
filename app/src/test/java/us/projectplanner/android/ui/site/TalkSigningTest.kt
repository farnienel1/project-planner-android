package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.data.ToolboxSignRequest

/** Submit on a toolbox talk's sign page (row 1765): the page closes once the signature is kept, not before. */
@OptIn(ExperimentalCoroutinesApi::class)
class TalkSigningTest {
    private val session = Session("me", null, "o1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val said = mutableListOf<ToolboxSignOutcome>()
    private val sent = mutableListOf<String>()
    private val waiting = mutableMapOf<String, CompletableDeferred<ToolboxSignOutcome>>()

    private fun TestScope.signing() = TalkSigning(backgroundScope, { _, request ->
        sent += request.issueId
        CompletableDeferred<ToolboxSignOutcome>().also { waiting[request.issueId] = it }.await()
    }) { said += it }

    private fun TalkSigning.submit(issue: String) = submit(session, ToolboxSignRequest("p1", false, issue, "S", "me", "ink"))
    private fun answer(issue: String, outcome: ToolboxSignOutcome) = waiting.getValue(issue).complete(outcome)

    @Test fun aRefusalKeepsThePageAndIsSaid() = runTest(UnconfinedTestDispatcher()) {
        val s = signing()
        val refusals = listOf(
            ToolboxSignOutcome.Offline("Connect to sign."), ToolboxSignOutcome.RulesUnavailable, ToolboxSignOutcome.Invalid,
            ToolboxSignOutcome.Failed("No access."), ToolboxSignOutcome.PageFull("Too much."),
        )
        for (refusal in refusals) {
            s.submit("I1")
            assertEquals(TalkSignSave("I1", saving = true), s.save.value)
            answer("I1", refusal)
            assertEquals("$refusal", TalkSignSave("I1"), s.save.value)
        }
        assertEquals(refusals, said)
    }

    @Test fun thePageClosesOnceTheSignatureIsKept() = runTest(UnconfinedTestDispatcher()) {
        val s = signing()
        for (kept in listOf(ToolboxSignOutcome.Saved, ToolboxSignOutcome.PendingSync("Signed offline"), ToolboxSignOutcome.AlreadySigning)) {
            s.submit("I1")
            answer("I1", kept)
            assertEquals("$kept", TalkSignSave("I1", closesPage = true), s.save.value)
            s.closed()
            assertEquals("opened again it stays open", TalkSignSave(), s.save.value)
        }
        assertEquals(emptyList<ToolboxSignOutcome>(), said)
    }

    @Test fun aSecondPressSendsNothingAndAnotherTalkIsNotClosed() = runTest(UnconfinedTestDispatcher()) {
        val s = signing()
        s.submit("I1")
        s.submit("I1")
        assertEquals(listOf("I1"), sent)
        // The person closed it while it was saving, and signs another.
        s.closed()
        s.submit("I2")
        answer("I1", ToolboxSignOutcome.Failed("No access."))
        assertEquals("still told", listOf<ToolboxSignOutcome>(ToolboxSignOutcome.Failed("No access.")), said)
        assertEquals(TalkSignSave("I2", saving = true), s.save.value)
        answer("I2", ToolboxSignOutcome.Saved)
        assertEquals(TalkSignSave("I2", closesPage = true), s.save.value)
    }
}
