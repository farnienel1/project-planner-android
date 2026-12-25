package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** [askUntilAnswered]: what a page asks for when it opens (may I, the saved Warnings sort) is asked until the rulebook answers. */
@OptIn(ExperimentalCoroutinesApi::class)
class AskUntilAnsweredTest {
    @Test fun anAnswerIsGivenAsItIs() = runTest {
        var misses = 0
        assertEquals("newest", askUntilAnswered({ misses++ }) { "newest" })
        // No is an answer too.
        assertEquals(false, askUntilAnswered({ misses++ }) { false })
        assertEquals(0, misses)
    }

    @Test fun withNoAnswerItAsksAgainByItselfAfterALongerWaitEachTime() = runTest {
        val answers = ArrayDeque(listOf(null, null, null, "oldest"))
        var misses = 0
        assertEquals("oldest", askUntilAnswered({ misses++ }) { answers.removeFirst() })
        assertEquals("each miss is told, so the page can say so", 3, misses)
        assertEquals("1 s, 2 s, 4 s", 7_000L, currentTime)
    }

    @Test fun tryAgainAsksAtOnce() = runTest {
        val tryAgain = MutableSharedFlow<Unit>()
        val answers = ArrayDeque(listOf(null, "oldest"))
        var misses = 0
        val answer = async { askUntilAnswered({ misses++ }, tryAgain) { answers.removeFirst() } }
        runCurrent()
        assertEquals(1, misses)
        tryAgain.emit(Unit)
        assertEquals("oldest", answer.await())
        assertEquals(0L, currentTime)
    }
}
