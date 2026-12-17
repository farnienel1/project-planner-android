package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Your own leave changes' answers read back as the 1.125.0 pack gives them (node run of canonical-business.js, 17 Dec). */
class LeaveOwnChangeReadersTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test fun aCancellationRequest() {
        assertEquals(
            LeaveChangeFields(
                set = JsonObject(mapOf("cancellationRequestedAt" to JsonPrimitive(1797811200000L), "cancellationRequestedByUserId" to JsonPrimitive("uid-ann"))),
                timestampFields = listOf("cancellationRequestedAt"),
                withWriteMetadata = true,
            ),
            readLeaveChangeFields(json("""{"set":{"cancellationRequestedAt":1797811200000,"cancellationRequestedByUserId":"uid-ann"},"timestampFields":["cancellationRequestedAt"],"withWriteMetadata":true}""")),
        )
    }

    @Test fun aSlotChangeNamesNoTimestamps() {
        assertEquals(
            LeaveChangeFields(JsonObject(mapOf("timeSlot" to JsonPrimitive("PM"))), emptyList(), withWriteMetadata = true),
            readLeaveChangeFields(json("""{"set":{"timeSlot":"PM"},"withWriteMetadata":true}""")),
        )
    }

    @Test fun nullIsNothingToWriteAndNoAnswerStaysNoAnswer() {
        assertEquals(Answered<LeaveChangeFields>(null), readOptionalLeaveChangeFields(JsonNull))
        assertNull(readOptionalLeaveChangeFields(null))
    }

    @Test fun anotherShapeIsNoAnswer() {
        assertNull(readLeaveChangeFields(json("""{"timeSlot":"PM"}""")))
        assertNull(readLeaveChangeFields(json("""{"set":{"timeSlot":"PM"}}""")))
        assertNull(readLeaveChangeFields(json("""{"set":{"timeSlot":"PM"},"withWriteMetadata":"yes"}""")))
        // A Timestamp field the answer does not set is not a write the app can make.
        assertNull(readLeaveChangeFields(json("""{"set":{"timeSlot":"PM"},"timestampFields":["cancellationRequestedAt"],"withWriteMetadata":true}""")))
        assertNull(readLeaveChangeFields(json("""{"set":{},"timestampFields":[1],"withWriteMetadata":true}""")))
        assertNull(readOptionalLeaveChangeFields(json("\"no\"")))
    }
}
