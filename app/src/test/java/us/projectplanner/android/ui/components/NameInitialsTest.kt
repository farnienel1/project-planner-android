package us.projectplanner.android.ui.components

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The names a page draws together are one trip to the rulebook, and are kept (known issue #167). */
@OptIn(ExperimentalCoroutinesApi::class)
class NameInitialsTest {
    private val trips = mutableListOf<List<String>>()

    @Test fun thePagesNamesAreOneTripAndAreKept() = runTest {
        val initials = NameInitials { names -> trips += names; names.associateWith { it.take(2).uppercase() } }
        for (name in listOf("Cher", "Pat Paye", "Cher")) launch { initials.load(name) }
        runCurrent()
        assertEquals(listOf(listOf("Cher", "Pat Paye")), trips)
        assertEquals("CH", initials["Cher"])
        initials.load("Cher")
        assertEquals(1, trips.size)
    }

    @Test fun aRowScrolledAwayDoesNotLoseTheOthersAnswers() = runTest {
        val answer = CompletableDeferred<Unit>()
        val initials = NameInitials { names -> answer.await(); names.associateWith { "XX" } }
        val first = launch { initials.load("Cher") }
        launch { initials.load("Pat Paye") }
        runCurrent()
        first.cancel()
        answer.complete(Unit)
        runCurrent()
        assertEquals("XX", initials["Pat Paye"])
    }

    @Test fun withNoAnswerNothingIsMadeUpAndTheNextPageAsksAgain() = runTest {
        var rules: Map<String, String>? = null
        val initials = NameInitials { names -> trips += names; rules }
        initials.load("Cher")
        assertNull(initials["Cher"])
        rules = mapOf("Cher" to "CH")
        initials.load("Cher")
        assertEquals("CH", initials["Cher"])
        assertEquals(2, trips.size)
    }
}
