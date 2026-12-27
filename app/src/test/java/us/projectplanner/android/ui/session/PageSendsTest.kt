package us.projectplanner.android.ui.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.Session
import kotlinx.serialization.json.JsonObject

/** [PageSends]: a file going up belongs to the person signed in, whichever of their companies is open, and to nobody after them. */
@OptIn(ExperimentalCoroutinesApi::class)
class PageSendsTest {
    private val uid = MutableStateFlow<String?>("u1")
    private val done = mutableListOf<String>()

    private fun TestScope.sends() = PageSends(uid, "u1", UnconfinedTestDispatcher(testScheduler))

    private fun PageSends.send(name: String) = CompletableDeferred<Unit>().also { answer ->
        launch {
            answer.await()
            done += name
        }
    }

    @Test fun anUploadGoesOnWhileItsPersonIsSignedIn() = runTest {
        val sends = sends()
        val answer = sends.send("one")
        uid.value = "u1"
        answer.complete(Unit)
        assertEquals(listOf("one"), done)
    }

    @Test fun signingOutStopsItAndTheNextPersonsGoesOn() = runTest {
        val sends = sends()
        val before = sends.send("theirs")
        uid.value = null
        before.complete(Unit)
        assertTrue("nothing of somebody signed out is sent", done.isEmpty())
        uid.value = "u2"
        sends.send("the next person's").complete(Unit)
        assertEquals(listOf("the next person's"), done)
        val swapped = sends.send("u2's")
        uid.value = "u3"
        swapped.complete(Unit)
        assertEquals(1, done.size)
    }

    private fun session(uid: String, org: String) = Session(uid, null, org, "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    /** One kind of form of one person in one company waits for its own only. */
    @Test fun eachPersonCompanyAndKindHasItsOwnTurn() = runTest {
        val sends = sends()
        val turn = sends.turn(session("u1", "a"), "claim/expense")
        assertSame(turn, sends.turn(session("u1", "a"), "claim/expense"))
        for (other in listOf(sends.turn(session("u1", "b"), "claim/expense"), sends.turn(session("u2", "a"), "claim/expense"), sends.turn(session("u1", "a"), "claim/priceWork"))) assertNotSame(turn, other)
    }

    /** Only what a page that has gone left behind is waited for, until every part of it is over. */
    @Test fun aFormWaitsForWhatAPageThatHasGoneLeftBehind() = runTest(UnconfinedTestDispatcher()) {
        for (how in listOf("saved", "not saved", "signed out")) {
            uid.value = "u1"
            val turn = sends().turn(session("u1", "a"), "claim/expense")
            val before = CoroutineScope(coroutineContext + Job())
            val now = CoroutineScope(coroutineContext + Job())
            val upload = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Unit>()
            val going = turn.begin(before, "i1")
            going.runs(turn.launch { upload.await(); going.runs(turn.launch { answer.await(); going.saved = how == "saved" }) })
            assertNull("its own form shows it", turn.left(before))
            assertNull("the page is still there", turn.left(now))
            assertEquals("whoever sent it", listOf(going), turn.underWay.value)
            before.cancel()
            assertSame(going, turn.left(now))
            val ended = async { going.ended() }
            upload.complete(Unit)
            assertTrue("the server has not answered", ended.isActive)
            if (how == "signed out") uid.value = null else answer.complete(Unit)
            assertEquals(how, how == "saved", ended.await())
            assertNull(turn.left(now))
            assertTrue(turn.underWay.value.isEmpty())
            now.cancel()
        }
    }
}
