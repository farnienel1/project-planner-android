package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `parseHolidayDecisionNote` against the real packed script (parity A61, known issue #96): the manager's note on a leave
 * decision, trimmed, or none when it is missing or blank. iOS: `CanonicalBusinessEngine.parseHolidayDecisionNote`, read
 * by `HolidayRowView` ("Manager note: …", the label from `leaveDecisionNoteText`, 1.133.0 P159).
 */
@RunWith(AndroidJUnit4::class)
class HolidayDecisionNoteRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun aNoteIsTrimmed() = runTest {
        assertEquals(Answered("Enjoy the break"), engine.parseHolidayDecisionNote(JsonPrimitive("  Enjoy the break \n")))
    }

    @Test fun noNoteGivesNone() = runTest {
        assertEquals(Answered<String>(null), engine.parseHolidayDecisionNote(null))
        assertEquals(Answered<String>(null), engine.parseHolidayDecisionNote(JsonNull))
        assertEquals(Answered<String>(null), engine.parseHolidayDecisionNote(JsonPrimitive("   ")))
        // Only text is a note.
        assertEquals(Answered<String>(null), engine.parseHolidayDecisionNote(JsonPrimitive(42)))
    }

    /** 1.133.0 (P159): every app shows the note as `leaveDecisionNoteText` words it (iOS `leaveDecisionNoteText(_:)`). */
    @Test fun theNoteIsShownInTheRulebooksWords() = runTest {
        assertEquals("Manager note", engine.leaveDecisionNoteLabel())
        assertEquals("Manager note: Crew covered", engine.leaveDecisionNoteText("  Crew covered "))
        assertEquals("", engine.leaveDecisionNoteText("   "))
        assertEquals("", engine.leaveDecisionNoteText(null))
    }
}
