package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.leaveDecisionNoteText
import us.projectplanner.android.rulebook.leaveReportFirstDayKey

/**
 * Rulebook 1.133.0 wrappers with a stand-in engine: what each passes in, and that no answer stays null (nothing is
 * guessed). The real pack runs in core/rulebook `HolidayDecisionNoteRulesTest` and `LeaveReportRulesTest` (emulator).
 * iOS twins: `CanonicalBusinessEngine.leaveDecisionNoteText(_:)`, `leaveReportFirstDayKey(employmentStartDayKey:
 * recordStartDayKeys:todayDayKey:)` (`Rulebook+OwnLeave.swift`).
 */
class LeaveNoteAndReportFirstDayTest {
    private val asked = mutableListOf<JsonArray>()

    private val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
        "leaveDecisionNoteText" to { a ->
            asked += a
            val note = (a[0] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            JsonPrimitive(if (note.isEmpty()) "" else "Manager note: $note")
        },
        "leaveReportFirstDayKey" to { a ->
            asked += a
            JsonPrimitive("2024-05-10")
        },
    ))

    @Test fun theNoteGoesInAsTextOrNull() = runTest {
        assertEquals("Manager note: Crew covered", engine.leaveDecisionNoteText("Crew covered"))
        assertEquals("", engine.leaveDecisionNoteText(null))
        assertEquals(JsonNull, asked.last()[0])
    }

    @Test fun theFirstDayGetsTheStartDateTheRecordsFirstDaysAndToday() = runTest {
        assertEquals("2024-05-10", engine.leaveReportFirstDayKey("2025-01-06", listOf("2026-12-07", "2024-05-10"), "2026-12-21"))
        val expected = Json.parseToJsonElement(
            """{"employmentStartDayKey":"2025-01-06","records":[{"startDayKey":"2026-12-07"},{"startDayKey":"2024-05-10"}],"todayDayKey":"2026-12-21"}""",
        ).jsonObject
        assertEquals(expected, asked.single()[0])
        engine.leaveReportFirstDayKey(null, emptyList(), "2026-12-21")
        assertEquals(JsonNull, asked.last()[0].jsonObject["employmentStartDayKey"])
    }

    @Test fun noAnswerIsNull() = runTest {
        val silent = CannedEngine(emptyMap())
        assertNull(silent.leaveDecisionNoteText("Crew covered"))
        assertNull(silent.leaveReportFirstDayKey(null, emptyList(), "2026-12-21"))
    }
}
