package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.AppAccessResult
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UnsentInvite

/** Invitations that failed once Edit user had been left: each told once, to who sent it, in the organisation it was sent in. */
@OptIn(ExperimentalCoroutinesApi::class)
class LateInvitationsTest {
    private val ada = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val gus = UnsentInvite("org1", "gus@x.test", "i1", "a1")
    private val giving = AccountActionsControllerTest.Giving(AppAccessResult.Offline)
    private val late = LateInvitations()

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private suspend fun shown() = late.first(ada).first()
    private fun alert() = LateInvitationsViewModel(late, giving, MutableStateFlow(true), AccountActionsControllerTest.Words)

    @Test
    fun eachIsToldOnceInTurn() = runTest {
        assertNull(shown())
        late.failed(ada, "Gus Ghost", "500", gus)
        late.failed(ada, "Gia Ghost", "501", null)
        val first = shown()!!
        assertEquals(Triple("Gus Ghost", "500", gus), Triple(first.person, first.message, first.unsent))
        late.told(first.id)
        val second = shown()!!
        assertEquals(Triple("Gia Ghost", "501", null), Triple(second.person, second.message, second.unsent))
        late.told(second.id)
        assertNull(shown())
    }

    /** Two people of one name refused in the same words are two failures: OK closes the one shown, and pressed twice, only that one. */
    @Test
    fun twoInTheSameWordsAreEachTold() = runTest {
        repeat(2) { late.failed(ada, "Gus Ghost", "500", null) }
        val first = shown()!!
        repeat(2) { late.told(first.id) }
        val second = shown()!!
        assertEquals("500", second.message)
        late.told(second.id)
        assertNull(shown())
    }

    @Test
    fun nobodyElseAndNoOtherOrganisationIsTold() = runTest {
        late.failed(ada, "Gus Ghost", "500", null)
        assertNull(late.first(ada.copy(uid = "b1")).first())
        assertNull(late.first(ada.copy(organizationId = "org2")).first())
        assertEquals("Gus Ghost", shown()?.person)
    }

    /** "Send the email again": one tap sends one email; a second failure stays on the alert, and once it went the page's words say so. */
    @Test
    fun theEmailIsSentAgainFromTheAlert() = runTest {
        late.failed(ada, "Gus Ghost", "email not sent: 500", gus)
        val id = shown()!!.id
        val viewModel = alert()
        giving.resendProblem = "501"
        giving.holdResend = CompletableDeferred()
        repeat(2) { viewModel.sendAgain(id) }
        assertEquals(true to listOf(gus), shown()?.sending to giving.resent.toList())
        giving.holdResend!!.complete(Unit)
        assertEquals(LateInvitations.Failed(id, "a1", "org1", "Gus Ghost", "email not sent: 501", gus), shown())
        giving.resendProblem = null
        viewModel.sendAgain(id)
        assertEquals("nothing left to send", LateInvitations.Failed(id, "a1", "org1", "Gus Ghost", "invited gus@x.test", null), shown())
        viewModel.sendAgain(id)
        assertEquals(2, giving.resent.size)
        late.told(id)
        assertNull(shown())
    }

    /** OK while the email is on its way again closes the alert; it comes back, after the one shown since, only if that failed. */
    @Test
    fun closedWhileTheEmailIsOnItsWayOnlyAFailureIsToldAgain() = runTest {
        for (problem in listOf(null, "501")) {
            late.failed(ada, "Gus Ghost", "email not sent: 500", gus)
            late.failed(ada, "Gia Ghost", "EMAIL IN USE", null)
            val id = shown()!!.id
            giving.resendProblem = problem
            giving.holdResend = CompletableDeferred()
            alert().sendAgain(id)
            late.told(id)
            val gia = shown()!!
            assertEquals("Gia Ghost", gia.person)
            giving.holdResend!!.complete(Unit)
            assertEquals("the one shown stays", gia, shown())
            late.told(gia.id)
            assertEquals(problem?.let { "email not sent: 501" }, shown()?.message)
            late.told(id)
            assertNull(shown())
        }
    }
}
