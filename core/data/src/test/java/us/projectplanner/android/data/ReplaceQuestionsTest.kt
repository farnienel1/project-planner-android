package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.ReplaceSignedQuestion

/** The question before a Replace of a booking on a signed timesheet waits for its answer, over whichever page is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReplaceQuestionsTest {
    private val question = ReplaceSignedQuestion("Replace the booking anyway?", "OK", "Cancel", "Not replaced — nothing was saved.")

    @Test fun theSaveWaitsForTheButtonPressed() = runTest(UnconfinedTestDispatcher()) {
        for (replace in listOf(true, false)) {
            val questions = ReplaceQuestions()
            val answer = async { questions.ask(question) }
            assertFalse(answer.isCompleted)
            val shown = questions.open.value!!
            assertEquals(question, shown.question)
            questions.answer(shown, replace)
            // A second tap before it has gone changes nothing.
            questions.answer(shown, !replace)
            assertEquals(replace, answer.await())
            assertNull(questions.open.value)
        }
    }

    @Test fun theSessionsEndIsNotAYes() = runTest(UnconfinedTestDispatcher()) {
        val questions = ReplaceQuestions()
        questions.giveUp()
        val answer = async { questions.ask(question) }
        questions.giveUp()
        assertFalse(answer.await())
        assertNull(questions.open.value)
        val next = async { questions.ask(question) }
        questions.answer(questions.open.value!!, true)
        assertTrue(next.await())
    }
}
