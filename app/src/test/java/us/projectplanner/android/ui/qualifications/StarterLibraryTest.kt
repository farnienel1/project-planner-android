package us.projectplanner.android.ui.qualifications

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.QualificationLibrary
import us.projectplanner.android.data.QualificationRecord
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.ui.components.PageState

/** Filling the company's ready-made qualifications from an open page (parity A59, P751): who does, when, and what shows meanwhile. */
@OptIn(ExperimentalCoroutinesApi::class)
class StarterLibraryTest {
    private var fills = 0

    @Test fun whoeverKeepsTheLibraryFillsItOnceEachTimeThePageOpens() = runTest(StandardTestDispatcher()) {
        val done = CompletableDeferred<Unit>()
        val starter = StarterLibrary(this) { fills++; done.await() }
        assertTrue("nobody has said yet who this is", starter.filling.value)
        starter.opened()
        starter.answered(true)
        starter.opened()
        runCurrent()
        assertEquals("one at a time", 1, fills)
        assertTrue(starter.filling.value)
        done.complete(Unit)
        runCurrent()
        assertFalse(starter.filling.value)
        starter.opened()
        runCurrent()
        assertEquals("the next opening", 2, fills)
    }

    @Test fun nobodyElseEverDoes() = runTest(StandardTestDispatcher()) {
        for (allowed in listOf(false, null)) {
            val starter = StarterLibrary(this) { fills++ }
            starter.opened()
            starter.answered(allowed)
            starter.opened()
            runCurrent()
            assertFalse("$allowed", starter.filling.value)
        }
        assertEquals(0, fills)
    }

    /** A Try again after no answer: the rulebook's yes fills it then. */
    @Test fun aLateYesFillsIt() = runTest(StandardTestDispatcher()) {
        val starter = StarterLibrary(this) { fills++ }
        starter.opened()
        starter.answered(null)
        starter.answered(true)
        runCurrent()
        assertEquals(1, fills)
        assertFalse(starter.filling.value)
    }

    /** Closed while it still waits for the server: nothing goes on behind the page, and the next opening starts it anew. */
    @Test fun aClosedPageFillsNothing() = runTest(StandardTestDispatcher()) {
        val server = CompletableDeferred<Unit>()
        val starter = StarterLibrary(this) { server.await(); fills++ }
        starter.opened()
        starter.answered(true)
        runCurrent()
        starter.closed()
        server.complete(Unit)
        runCurrent()
        assertEquals(0, fills)
        starter.opened()
        runCurrent()
        assertEquals(1, fills)
        assertFalse(starter.filling.value)
    }

    /** The rulebook's yes that comes once the page has closed is for the next opening. */
    @Test fun aYesBehindAClosedPageFillsNothing() = runTest(StandardTestDispatcher()) {
        val starter = StarterLibrary(this) { fills++ }
        starter.opened()
        starter.closed()
        starter.answered(true)
        runCurrent()
        assertEquals(0, fills)
        starter.opened()
        runCurrent()
        assertEquals(1, fills)
        assertFalse(starter.filling.value)
    }

    /** On a poor connection the empty page shows after ten seconds, and the fill goes on. */
    @Test fun aSlowFillIsLoadingForTenSecondsAtMost() = runTest(StandardTestDispatcher()) {
        val server = CompletableDeferred<Unit>()
        val starter = StarterLibrary(this) { server.await(); fills++ }
        starter.opened()
        starter.answered(true)
        advanceTimeBy(STARTER_LOADING_MS)
        assertTrue(starter.filling.value)
        runCurrent()
        assertFalse(starter.filling.value)
        starter.opened()
        server.complete(Unit)
        runCurrent()
        assertEquals("the same fill, not stopped and not a second one", 1, fills)
        assertFalse(starter.filling.value)
    }

    @Test fun anEmptyLibraryIsStillLoadingWhileItIsFilled() {
        val empty = QualificationLibrary(0, emptyList(), "All", emptyList())
        assertEquals(PageState.Loading, libraryPage(ReadState.Ready(empty), "", filling = true))
        assertTrue("filled, or not to be filled", libraryPage(ReadState.Ready(empty), "", filling = false) is PageState.Ready)
        // The phone's own copy says nothing about the server's, and entries that are there show at once.
        assertTrue(libraryPage(ReadState.Ready(empty, fromCache = true), "", filling = true) is PageState.Ready)
        assertTrue(libraryPage(ReadState.Ready(empty, failedSources = 1), "", filling = true) is PageState.Ready)
        val some = QualificationLibrary(1, emptyList(), "All", listOf(QualificationRecord("Q1", JsonObject(emptyMap()))))
        assertTrue(libraryPage(ReadState.Ready(some), "", filling = true) is PageState.Ready)
    }
}
