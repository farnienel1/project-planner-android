package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** What Warnings says while its scan has not finished (1.196.0, Android P465), against the real packed script. */
@RunWith(AndroidJUnit4::class)
class WarningsWaitRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theWordsAndTheTimesAreTheIPhones() = runTest {
        assertEquals(
            WarningsLoadingCopy("Loading warnings…", "Scanning for warnings…", "Warnings appear once bookings, people, annual leave and settings have loaded."),
            engine.warningsLoadingCopy(),
        )
        assertEquals(10, engine.warningsWeakSignalSeconds())
        assertEquals(1, engine.warningsWaitRecheckSeconds())
    }

    private suspend fun note(online: Boolean = true, done: Boolean = false, waiting: Boolean = true, waited: Long = 10, refreshing: Boolean = false, savedAt: String? = null) =
        engine.warningsWaitNote(online, done, waiting, waited, refreshing, savedAt, "Europe/London")

    @Test fun theNoteComesWithTheWait() = runTest {
        val none = WarningsWaitNote("none", "")
        assertEquals(WarningsWaitNote("updating", ""), note(waited = 9))
        assertEquals(WarningsWaitNote("weakSignal", "Weak signal — still loading. Warnings appear when the connection catches up."), note())
        assertEquals("the scan itself is slow", WarningsWaitNote("updating", ""), note(waiting = false, waited = 40))
        assertEquals("offline has its own label", none, note(online = false))
        assertEquals(none, note(done = true))
        // As the page asks for a list from the phone's copy, whose moment is not known: no time is said.
        assertEquals(WarningsWaitNote("weakSignal", "Weak signal — showing saved warnings."), note(savedAt = "not known"))
        assertEquals(WarningsWaitNote("updating", "Updating warnings…"), note(savedAt = "not known", refreshing = true))
        val dated = note(savedAt = "2026-12-24T14:05:00.000Z")!!
        assertEquals("weakSignal", dated.kind)
        assertEquals("Weak signal — showing saved warnings. ${engine.offlineLastUpdatedLabel("2026-12-24T14:05:00.000Z", "Europe/London")}", dated.text)
    }
}
