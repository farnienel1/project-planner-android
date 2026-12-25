package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** [keptWhileReadAgain], held as a page holds it: the reads stop 5 seconds after the page is left and start again with it. */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteStateKeptTest {
    private fun ready(value: String): SiteState<String> = SiteState.Ready(value, offline = false)

    @Test fun aPageComeBackToKeepsWhatItShowedUntilItIsReadAgain() = runTest {
        var reads = 0
        val page = flow<SiteState<String>> {
            reads++
            emit(SiteState.Loading)
            delay(300)
            emit(ready("read $reads"))
        }.shareIn(backgroundScope, SharingStarted.WhileSubscribed(5_000), 1)
        val state = page.keptWhileReadAgain().stateIn(backgroundScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

        val first = mutableListOf<SiteState<String>>()
        val open = backgroundScope.launch { state.collect { first += it } }
        advanceTimeBy(1_000)
        assertEquals("nothing to keep yet", listOf(SiteState.Loading, ready("read 1")), first)

        // A phone call: the page is not on the screen for a minute.
        open.cancel()
        advanceTimeBy(60_000)
        val again = mutableListOf<SiteState<String>>()
        backgroundScope.launch { state.collect { again += it } }
        advanceTimeBy(1_000)
        assertEquals("it was read again", 2, reads)
        assertEquals("never back to the spinner", listOf(ready("read 1"), ready("read 2")), again)
    }

    @Test fun noAnswerFromTheRulesIsStillSaid() = runTest {
        val said = listOf(ready("one"), SiteState.RulesUnavailable, SiteState.Loading, ready("two"))
        assertEquals(said, said.asFlow().keptWhileReadAgain().toList())
    }
}
