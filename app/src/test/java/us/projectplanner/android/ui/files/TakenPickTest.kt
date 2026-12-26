package us.projectplanner.android.ui.files

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** One picked file on its way to a form ([takePicked]): what "Stop waiting" and a closed form stop, and what is said. */
@OptIn(ExperimentalCoroutinesApi::class)
class TakenPickTest {
    private val photo = PickedFacts("site.jpg", 4, "image/jpeg")
    private val happened = mutableListOf<String>()

    /** A phone that never answers, until it is let go. */
    private suspend fun silent(what: String): Nothing = try {
        awaitCancellation()
    } finally {
        happened += "$what let go"
    }

    private fun CoroutineScope.form() = ComingFiles(this) { happened += "coming $it" }

    private fun ComingFiles.pick(facts: suspend () -> PickedFacts?, before: Boolean = true, copy: suspend (String) -> File?) = bring { wanted ->
        takePicked(wanted, facts, before = { _, _, _ -> before }, copy, give = { happened += "given ${it.fileName} ${it.photo}" }, failed = { happened += "could not be read" })
    }

    private fun TestScope.happenedBy(ms: Long): List<String> {
        advanceTimeBy(ms)
        runCurrent()
        return happened.toList().also { happened.clear() }
    }

    /** Known issue #1131: a slow cloud photo is let go at once, or it would hold the line beside the next one for minutes. */
    @Test fun stopWaitingLetsASlowCopyGo() = runTest {
        val form = backgroundScope.form()
        form.pick({ photo }) { silent("copy") }
        assertEquals("it is waited for", listOf("coming 1"), happenedBy(60_000))
        form.stopWaiting()
        assertEquals("stopped, and nothing said", listOf("coming 0", "copy let go"), happenedBy(1_000))
    }

    @Test fun aPhoneSlowToSayWhatTheFileIsIsLetGoToo() = runTest {
        val form = backgroundScope.form()
        form.pick({ silent("facts") }) { error("nothing to copy") }
        happenedBy(1_000)
        form.formClosed()
        assertEquals(listOf("coming 0", "facts let go"), happenedBy(1_000))
    }

    @Test fun aWantedFileIsGivenAndOneThatCannotBeReadIsSaid() = runTest {
        val form = backgroundScope.form()
        form.pick({ photo }) { File(it) }
        assertEquals(listOf("coming 1", "given site.jpg true", "coming 0"), happenedBy(1_000))
        form.pick({ photo }) { null }
        assertEquals(listOf("coming 1", "could not be read", "coming 0"), happenedBy(1_000))
        form.pick({ photo }, before = false) { error("refused, never copied") }
        assertEquals(listOf("coming 1", "coming 0"), happenedBy(1_000))
    }
}
