package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The deadline "Moved N days from …" note (parity A43), against the real packed script: `deadlineMovedNote` (iOS
 * `CanonicalBusinessEngine.deadlineMovedNote(from:to:timeZone:)`, test twin `DeadlineDisplayRulebookTests`) and the
 * reader's `originalDueMs` / `dueMs` (`parseDeadlineDocument`) fed to it for each deadline.
 */
@RunWith(AndroidJUnit4::class)
class DeadlineMovedNoteRulesTest {
    private val engine get() = TestEngine.engine
    private val london = "Europe/London"

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun theIosExample() = runTest {
        assertEquals("Moved 1 day from 27 Nov", engine.deadlineMovedNote(ms("2026-11-27T12:00:00Z"), ms("2026-11-28T12:00:00Z"), london))
    }

    @Test fun earlierIsBroughtForward() = runTest {
        assertEquals("Brought forward 2 days from 27 Nov", engine.deadlineMovedNote(ms("2026-11-27T12:00:00Z"), ms("2026-11-25T12:00:00Z"), london))
    }

    @Test fun neverMovedOrTheSameDayIsEmpty() = runTest {
        assertEquals("", engine.deadlineMovedNote(null, ms("2026-11-28T12:00:00Z"), london))
        assertEquals("", engine.deadlineMovedNote(ms("2026-11-28T08:00:00Z"), ms("2026-11-28T17:00:00Z"), london))
    }

    @Test fun theDaysAreTheOrganisationsDays() = runTest {
        // 27 Nov 23:30 UTC is still 27 Nov in London but 28 Nov in Sydney, the same day as the new due there.
        val from = ms("2026-11-27T23:30:00Z")
        val to = ms("2026-11-28T12:00:00Z")
        assertEquals("Moved 1 day from 27 Nov", engine.deadlineMovedNote(from, to, london))
        assertEquals("", engine.deadlineMovedNote(from, to, "Australia/Sydney"))
    }

    @Test fun eachReadDeadlineGetsItsNoteInOrder() = runTest {
        val data = JsonObject(mapOf("items" to JsonArray(listOf(
            JsonObject(mapOf(
                "id" to JsonPrimitive("moved"), "title" to JsonPrimitive("1st fix"),
                "due" to JsonPrimitive("2026-12-04T12:00:00Z"), "originalDue" to JsonPrimitive("2026-12-01T12:00:00Z"),
            )),
            JsonObject(mapOf("id" to JsonPrimitive("never"), "title" to JsonPrimitive("Handover"), "due" to JsonPrimitive("2026-12-10T12:00:00Z"))),
        ))))
        val parsed = engine.parseDeadlineDocument("deadlines_projects_P1", data, "P1", london)
        val items = (parsed?.get("items") as JsonArray).map { it as JsonObject }
        assertEquals(listOf("moved", "never"), items.map { it.text("id") })
        assertEquals(listOf("Moved 3 days from 1 Dec", ""), engine.deadlineMovedNotes(items, london))
        assertEquals(emptyList<String>(), engine.deadlineMovedNotes(emptyList(), london))
    }
}
