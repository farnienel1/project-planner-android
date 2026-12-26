package us.projectplanner.android.ui.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
