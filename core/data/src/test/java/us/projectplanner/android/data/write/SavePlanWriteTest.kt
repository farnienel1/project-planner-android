package us.projectplanner.android.data.write

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [SavePlanWrite]: a `timesheetSavePlan` answer turned into the write layer's update, its instants as Timestamps. */
class SavePlanWriteTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun from(plan: JsonObject) = SavePlanWrite.from(plan, { ms -> "MS($ms)" }) { s, n -> "STORED($s,$n)" }

    @Test fun epochMillisAndStoredInstantsBecomeTimestampsAtTheirPaths() {
        val plan = json(
            """{"update":{"expenseEntries":[{"id":"e1","date":1794873600000},{"id":"e2","date":{"seconds":1794873600,"nanoseconds":5}}],
                "operativeSignedAt":1796058000000,"extraEntryReviews.e1":{"decision":"approved","reviewedAtMs":1796119200000}},
                "deleteKeys":["approvedAt"],"timestampFields":["expenseEntries.0.date","expenseEntries.1.date","operativeSignedAt"],
                "serverTimestampFields":["updatedAt"]}""",
        )
        val write = from(plan)!!
        assertEquals(listOf("approvedAt"), write.write.remove)
        assertEquals(listOf("updatedAt"), write.serverTimeFields)
        val converted = FirestoreValues.convert(write.write.set, write.tokens) as Map<*, *>
        val rows = converted["expenseEntries"] as List<*>
        assertEquals("MS(1794873600000)", (rows[0] as Map<*, *>)["date"])
        assertEquals("STORED(1794873600,5)", (rows[1] as Map<*, *>)["date"])
        assertEquals("MS(1796058000000)", converted["operativeSignedAt"])
        // A number that is not on a timestamp path stays a number, and a dotted key stays whole.
        assertEquals(1796119200000L, (converted["extraEntryReviews.e1"] as Map<*, *>)["reviewedAtMs"])
    }

    @Test fun aPathInsideADottedKeyIsFoundUnderThatKey() {
        val plan = json(
            """{"update":{"reviewerBookingEdits.k1":{"at":1796119200000}},"deleteKeys":[],"timestampFields":["reviewerBookingEdits.k1.at"],"serverTimestampFields":[]}""",
        )
        val write = from(plan)!!
        val converted = FirestoreValues.convert(write.write.set, write.tokens) as Map<*, *>
        assertEquals("MS(1796119200000)", (converted["reviewerBookingEdits.k1"] as Map<*, *>)["at"])
    }

    @Test fun aPathThatLeadsNowhereOrToTextIsNoWrite() {
        val base = """"deleteKeys":[],"serverTimestampFields":[]"""
        assertNull(from(json("""{"update":{"a":[{"d":1}]},"timestampFields":["a.4.d"],$base}""")))
        assertNull(from(json("""{"update":{"a":{"d":"soon"}},"timestampFields":["a.d"],$base}""")))
        assertNull(from(json("""{"update":{"a":1},"timestampFields":["b"],$base}""")))
        assertNull(from(json("""{"update":{"a":1},"timestampFields":"a",$base}""")))
        assertEquals(JsonPrimitive(1), from(json("""{"update":{"a":1},"timestampFields":[],$base}"""))!!.write.set["a"])
    }
}
