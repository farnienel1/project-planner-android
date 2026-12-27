package us.projectplanner.android.ui.session

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SignedInUser

/** The count [SessionViewModel] gives each gate, and the app's pages it keeps or closes ([sessionScopeKey]). */
class SessionAccessTest {
    private fun session(level: String) = Session(
        uid = "u1", email = null, organizationId = "o1", organizationName = "Test", timeZone = "Europe/London",
        permissionLevel = level, user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private val manager = SessionGate.Open(session("manager"))
    private val operative = SessionGate.Open(session("operative"))
    private val deactivated = SessionGate.Deactivated("o1")

    @Test fun theGateASessionOpensWithKeepsTheCountAndEachChangeRaisesIt() = runTest {
        val access = AccessCount()
        assertEquals(listOf(manager to 0), access.count(flowOf(manager)).toList())
        assertEquals("opened again (Try again): the same pages", listOf(manager to 0), access.count(flowOf(manager)).toList())
        assertEquals(
            listOf(manager to 0, operative to 1, deactivated to 2),
            access.count(flowOf(manager, operative, deactivated)).toList(),
        )
        // Never back to an earlier count, whose pages were another access's.
        assertEquals(listOf(operative to 2), access.count(flowOf(operative)).toList())
    }

    /** A second press of Try again, while the first is opening the session, reads nothing again. */
    @Test fun tryAgainOpensTheSessionAgainOnlyFromAGatesPage() {
        fun at(gate: SessionGate) = SessionUi.SignedIn(SignedInUser("u1", null, emailVerified = false), gate).opensAgain()
        assertEquals(listOf(true, true), listOf(at(SessionGate.Unreadable()), at(SessionGate.LegalTerms(manager.session, isSuperAdmin = false))))
        assertEquals("on its way, open or signed out", listOf(false, false, false, false), listOf(SessionUi.Checking.opensAgain(), SessionUi.Switching.opensAgain(), at(manager), SessionUi.SignedOut.opensAgain()))
    }

    @Test fun otherAccessIsAnotherSetOfPages() {
        assertEquals("u1/o1", sessionScopeKey(manager.session, 0))
        assertNotEquals(sessionScopeKey(manager.session, 0), sessionScopeKey(operative.session, 1))
        assertNotEquals(sessionScopeKey(operative.session, 1), sessionScopeKey(manager.session, 2))
    }
}
