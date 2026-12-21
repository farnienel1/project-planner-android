package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.LeaveCheckPerson
import us.projectplanner.android.rulebook.leaveCheckPersonForBooking

/**
 * The input `leaveCheckPersonForBooking` (rulebook 1.133.0, P76) gets from Android, and how its answer is read. iOS twin:
 * `BookingLeaveConflictInputs.leaveCheckInputs` / `CanonicalBusinessEngine.leaveCheckPersonForBooking`. The rule itself
 * runs on the emulator (core/rulebook `BookingLeaveRulesTest`).
 */
class LeaveCheckPersonInputTest {
    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test fun eachRowCarriesItsStoredLinkAndTheAccountsTheirIds() {
        val roster = listOf(obj("""{"id":"U","email":"U@X.test","emailKey":"u@x.test","formerUserIds":["old"],"sameEmailUserIds":[]}"""))
        val operatives = listOf(
            obj("""{"id":"R","email":"R@X.test","emailKey":"r@x.test","linkedUserId":" U "}"""),
            obj("""{"id":"S","email":"s@x.test","emailKey":"s@x.test","linkedUserId":null}"""),
        )
        assertEquals(
            obj(
                """{"accounts":[{"id":"U","email":"u@x.test","formerIds":["old"],"aliasIds":[]}],
                   "operatives":[{"id":"R","email":"r@x.test","linkedUserId":"U"},{"id":"S","email":"s@x.test"}]}""",
            ),
            leaveCheckPersonInput(roster, operatives),
        )
    }

    @Test fun theAnswerIsReadAsGivenAndNoAnswerIsNull() = runTest {
        val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
            "leaveCheckPersonForBooking" to { a ->
                assertEquals(JsonPrimitive("R"), a[0])
                obj("""{"id":"R","userId":"U","operativeIds":["R","U"],"email":"u@x.test"}""")
            },
        ))
        assertEquals(LeaveCheckPerson("R", "U", listOf("R", "U"), "u@x.test"), engine.leaveCheckPersonForBooking("R", obj("{}")))
        assertNull(CannedEngine(emptyMap()).leaveCheckPersonForBooking("R", obj("{}")))
        val noUser = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
            "leaveCheckPersonForBooking" to { _ -> obj("""{"id":"R","userId":null,"operativeIds":["R"],"email":null}""") },
        ))
        assertEquals(LeaveCheckPerson("R", null, listOf("R"), null), noUser.leaveCheckPersonForBooking("R", obj("{}")))
    }
}
