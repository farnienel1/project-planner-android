package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "Note to manager" while it is typed ([OwnTimesheetNotes]): one save per pause, nothing lost, nothing of another device written over unasked. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnTimesheetNotesTest {
    private val none = JsonObject(emptyMap())
    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", none, none)
    private val request = OwnEntriesRequest("sheet1", "u1", listOf("u1"), "2026-11-16", "2026-11-30", selfSigned = false, shown = null)
    private val key = OwnTimesheetNotes.key(session, request)
    private fun note(stored: String, open: Boolean = true) = OwnNote(request, stored, open)

    private class Drafts : NoteDrafts {
        val kept = mutableMapOf<String, NoteDraft>()
        override fun put(key: String, draft: NoteDraft) { kept[key] = draft }
        override fun get(key: String) = kept[key]
        override fun remove(key: String) { kept.remove(key) }
        override fun clear() = kept.clear()
    }

    /** Stores what it is sent, unless [answer] says otherwise. */
    private class Saver : NoteSaver {
        override val online = MutableStateFlow(true)
        val sent = mutableListOf<Pair<String, Set<String>>>()
        var hold: CompletableDeferred<Unit>? = null
        var answer: (String) -> OwnNoteOutcome = { OwnNoteOutcome.Saved }
        override suspend fun saveNote(session: Session, request: OwnEntriesRequest, text: String, known: Set<String>): OwnNoteOutcome {
            sent += text to known
            hold?.await()
            return answer(text)
        }
    }

    private val drafts = Drafts()
    private val saver = Saver()
    private fun TestScope.notes() = OwnTimesheetNotes(saver, drafts, backgroundScope, pauseMs = 1_500).also { runCurrent() }
    private fun OwnTimesheetNotes.ui() = shown.value[key]
    private fun TestScope.pause() { advanceTimeBy(1_501); runCurrent() }

    @Test fun oneSaveFollowsAPauseInTyping() = runTest {
        val notes = notes()
        notes.opened(session, note("old"))
        for (text in listOf("L", "La", "Late")) {
            notes.typed(session, request, seen = "old", text = text)
            advanceTimeBy(500)
        }
        assertEquals("nothing while typing, but it is kept on this phone", emptyList<Any>() to NoteDraft("Late", setOf("old")), saver.sent to drafts.kept[key])
        assertEquals(NoteUi("Late"), notes.ui())
        pause()
        assertEquals(listOf("Late" to setOf("old")), saver.sent)
        assertEquals(NoteUi("Late", saved = true), notes.ui())
        assertTrue(drafts.kept.isEmpty())
        // The page still has the copy from before, then the new one: its own copy is shown again.
        notes.opened(session, note("old"))
        assertEquals(NoteUi("Late", saved = true), notes.ui())
        notes.opened(session, note("Late"))
        assertNull(notes.ui())
    }

    @Test fun whatIsTypedDuringASaveIsSavedNext() = runTest {
        val notes = notes()
        saver.hold = CompletableDeferred()
        notes.typed(session, request, "old", "One")
        pause()
        notes.typed(session, request, "old", "One two")
        saver.hold!!.complete(Unit)
        saver.hold = null
        runCurrent()
        assertEquals("not said to be saved", NoteUi("One two"), notes.ui())
        pause()
        assertEquals("their own first text is known", "One two" to setOf("old", "One"), saver.sent.last())
        assertEquals(true, notes.ui()?.saved)
    }

    @Test fun offlineItWaitsForTheConnection() = runTest {
        val notes = notes()
        saver.online.value = false
        saver.answer = { OwnNoteOutcome.NotSaved(OwnEntryOutcome.Offline("Connect")) }
        notes.typed(session, request, "old", "Late")
        pause()
        assertEquals(NoteUi("Late", problem = OwnEntryOutcome.Offline("Connect")), notes.ui())
        assertEquals("Late", drafts.kept[key]?.text)
        saver.answer = { OwnNoteOutcome.Saved }
        saver.online.value = true
        runCurrent()
        assertEquals(true, notes.ui()?.saved)
        assertTrue(drafts.kept.isEmpty())
    }

    /** A weak network: the phone counts as online all along, so only "Try again" (or typing, or opening the sheet) sends it. */
    @Test fun aSaveThatDidNotGetThroughWhileOnlineIsSentByTryAgain() = runTest {
        val notes = notes()
        saver.answer = { OwnNoteOutcome.NotSaved(OwnEntryOutcome.Offline("Connect")) }
        notes.typed(session, request, "old", "Late")
        pause()
        assertEquals(NoteUi("Late", problem = OwnEntryOutcome.Offline("Connect")), notes.ui())
        saver.answer = { OwnNoteOutcome.Saved }
        pause()
        assertEquals("nothing sends it by itself", 1, saver.sent.size)
        notes.retry(session, request)
        runCurrent()
        assertEquals(2 to true, saver.sent.size to notes.ui()?.saved)
    }

    /** The app was closed before it was saved: opening the sheet shows it and sends it. */
    @Test fun aNoteKeptFromAnEarlierRunIsSentWhenTheSheetOpens() = runTest {
        drafts.kept[key] = NoteDraft("Late", setOf("old"))
        val notes = notes()
        notes.opened(session, note("old", open = false))
        runCurrent()
        assertEquals("shown, not sent, on a sheet that takes no note", emptyList<Any>() to NoteUi("Late"), saver.sent to notes.ui())
        notes.opened(session, note("old"))
        runCurrent()
        assertEquals(listOf("Late" to setOf("old")), saver.sent)
    }

    @Test fun anotherDevicesNoteIsAskedAbout() = runTest {
        val notes = notes()
        saver.answer = { OwnNoteOutcome.ChangedElsewhere("Theirs") }
        notes.typed(session, request, "old", "Mine")
        pause()
        assertEquals(NoteUi("Mine", other = "Theirs"), notes.ui())
        // Typing on does not answer the question, and nothing is sent until it is.
        notes.typed(session, request, "Theirs", "Mine!")
        pause()
        assertEquals(1 to NoteUi("Mine!", other = "Theirs"), saver.sent.size to notes.ui())
        saver.answer = { OwnNoteOutcome.Saved }
        notes.keepMine(session, request)
        runCurrent()
        assertEquals("Mine!" to setOf("old", "Theirs"), saver.sent.last())
        assertEquals(true, notes.ui()?.saved)
    }

    @Test fun theOtherNoteCanBeKeptInstead() = runTest {
        val notes = notes()
        saver.answer = { OwnNoteOutcome.ChangedElsewhere("Theirs") }
        notes.typed(session, request, "old", "Mine")
        pause()
        notes.dropMine(session, request)
        pause()
        assertNull(notes.ui())
        assertEquals(1 to true, saver.sent.size to drafts.kept.isEmpty())
    }

    @Test fun aFailedSaveIsKeptAndTriedAgain() = runTest {
        val notes = notes()
        saver.answer = { OwnNoteOutcome.NotSaved(OwnEntryOutcome.Unconfirmed) }
        notes.typed(session, request, "old", "Mine")
        pause()
        assertEquals(NoteUi("Mine", problem = OwnEntryOutcome.Unconfirmed), notes.ui())
        saver.answer = { OwnNoteOutcome.Saved }
        notes.retry(session, request)
        assertEquals("saving again", NoteUi("Mine"), notes.ui())
        runCurrent()
        assertEquals("it may have arrived: not another device's note then", "Mine" to setOf("old", "Mine"), saver.sent.last())
        assertEquals(true, notes.ui()?.saved)
    }

    /** Signed out, or another account: nothing one person typed is sent or shown for the next. */
    @Test fun aSignOutTakesItAway() = runTest {
        val notes = notes()
        notes.typed(session, request, "old", "Mine")
        var cleared = 0
        OwnTimesheetNotes.clearWithTheAccount(flowOf(null, "u1", "u1", null, "u2")) { cleared += 1; notes.clear() }
        assertEquals("not at app start, before the sign-in is read", 1, cleared)
        pause()
        assertEquals(Triple(emptyList<Any>(), null, true), Triple(saver.sent, notes.ui(), drafts.kept.isEmpty()))
        OwnTimesheetNotes.clearWithTheAccount(flowOf("u1", "u2")) { cleared += 1 }
        assertEquals("one account in place of another", 2, cleared)
    }
}
