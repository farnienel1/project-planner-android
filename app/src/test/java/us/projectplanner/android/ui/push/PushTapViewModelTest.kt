package us.projectplanner.android.ui.push

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.PushTapResolver.Outcome
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionRepository.SwitchCheck

/** A tapped notice of another of the person's companies, whose company does not open or takes a while to answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class PushTapViewModelTest {
    private val session = Session("u1", null, "org1", "Test Org", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val tap = mapOf("type" to "booked_onto_job", "organizationId" to "org2")
    private val inbox = PushTapInbox()

    private fun model(request: suspend (String, String) -> SwitchCheck) = PushTapViewModel(inbox, { _, _ -> Outcome.OtherCompany("org2") }, request)

    /** Fails without the fix: the person was left on the page they were on, with nothing said (iOS "Couldn't switch organisation"). */
    @Test fun aCompanyThatDoesNotOpenSaysWhyOnce() = runTest(UnconfinedTestDispatcher()) {
        for (check in listOf(SwitchCheck.Refused("This company is locked."), SwitchCheck.Unreadable, SwitchCheck.NotAMember)) {
            val model = model { _, _ -> check }
            inbox.offer(tap)
            val routes = mutableListOf<PushRoute>()
            val following = launch { model.routes(session).toList(routes) }
            assertEquals(check, model.notOpened.value)
            assertEquals("$check opened a page", emptyList<PushRoute>(), routes)
            assertNull("$check kept the tap", inbox.taps.value ?: inbox.takeAfterSwitch("u1"))
            model.dismissNotOpened()
            assertNull(model.notOpened.value)
            following.cancelAndJoin()
        }
    }

    /**
     * Known issue 1190 (4) and (5): the person's companies could not all be read, or the rulebook has no answer, so nobody can tell
     * whether the notice's company is theirs. Fails without the fix: only Home, or nothing at all, without a word.
     */
    @Test fun aCompanyNobodyCanTellAboutIsSaid() = runTest(UnconfinedTestDispatcher()) {
        for ((why, opens) in listOf(SwitchCheck.Unreadable to listOf(PushRoute(null)), SwitchCheck.RulesUnavailable to emptyList())) {
            val model = PushTapViewModel(inbox, { _, _ -> Outcome.CompanyNotKnown(why) }, { _, _ -> error("no company to ask") })
            inbox.offer(tap)
            val routes = mutableListOf<PushRoute>()
            val following = launch { model.routes(session).toList(routes) }
            assertEquals(why, model.notOpened.value)
            assertEquals("$why", opens, routes)
            assertNull("$why kept the tap", inbox.taps.value)
            following.cancelAndJoin()
        }
    }

    /** Fails without the fix: the phone turned while the other company was asked, and the tap was gone. */
    @Test fun aTurnWhileTheOtherCompanyIsAskedKeepsTheTap() = runTest(UnconfinedTestDispatcher()) {
        val answer = CompletableDeferred<SwitchCheck>()
        var asked = 0
        val model = model { _, _ -> asked++; answer.await() }
        inbox.offer(tap)
        launch { model.routes(session).collect {} }.cancelAndJoin()
        val afterTheTurn = launch { model.routes(session).collect {} }
        assertEquals("asked again after the turn", 2, asked)
        answer.complete(SwitchCheck.Allowed("org2"))
        assertNull(model.notOpened.value)
        assertNull("still waiting in the company that closes", inbox.taps.value)
        assertEquals("for the company that opens", tap, inbox.takeAfterSwitch("u1"))
        afterTheTurn.cancelAndJoin()
    }

    /** Fails without the fix: the company had opened, the phone turned while the rulebook was asked for the page, and the notice opened nothing. */
    @Test fun aTurnInTheCompanyThatOpenedKeepsTheTap() = runTest(UnconfinedTestDispatcher()) {
        val answer = CompletableDeferred<Outcome>()
        val model = PushTapViewModel(inbox, { _, _ -> answer.await() }, { _, _ -> error("no company to ask") })
        inbox.routeAfterSwitch("u1", tap)
        launch { model.routes(session).collect {} }.cancelAndJoin()
        val routes = mutableListOf<PushRoute>()
        val afterTheTurn = launch { model.routes(session).toList(routes) }
        answer.complete(Outcome.Route(null))
        assertEquals("opened after the turn", listOf(PushRoute(null)), routes)
        assertNull("once", inbox.takeAfterSwitch("u1"))
        afterTheTurn.cancelAndJoin()
    }

    /** Known issue #1190 (3): the app is covered from the tap until the other company has answered, whatever the answer, and never after. */
    @Test fun theAppIsCoveredWhileTheOtherCompanyIsAsked() = runTest(UnconfinedTestDispatcher()) {
        for (check in listOf(SwitchCheck.Allowed("org2"), SwitchCheck.Unreadable)) {
            val answer = CompletableDeferred<SwitchCheck>()
            val model = model { _, _ -> answer.await() }
            assertEquals(false, model.opening.value)
            inbox.offer(tap)
            launch { model.routes(session).collect {} }.also { assertEquals(true, model.opening.value) }.cancelAndJoin()
            assertEquals("the phone is turned", false, model.opening.value)
            val following = launch { model.routes(session).collect {} }
            assertEquals("asked again", true, model.opening.value)
            answer.complete(check)
            assertEquals("$check", false, model.opening.value)
            following.cancelAndJoin()
            inbox.dropAfterSwitch()
        }
    }
}
