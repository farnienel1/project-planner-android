package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** `deadlineMovedNote` gets the reader's `originalDueMs` and `dueMs` as read, then the organisation's zone (iOS order). */
class DeadlineMovedNoteArgsTest {
    @Test fun theReadersInstantsGoAsRead() {
        val item = JsonObject(mapOf("originalDueMs" to JsonPrimitive(1_764_244_800_000.0), "dueMs" to JsonPrimitive(1_764_331_200_000.0)))
        assertEquals(
            JsonArray(listOf(JsonPrimitive(1_764_244_800_000.0), JsonPrimitive(1_764_331_200_000.0), JsonPrimitive("Europe/London"))),
            deadlineMovedNoteArgs(item, "Europe/London"),
        )
    }

    @Test fun aMissingDueIsSentAsNullForTheRulebookToAnswer() {
        assertEquals(JsonArray(listOf(JsonNull, JsonNull, JsonPrimitive("Australia/Sydney"))), deadlineMovedNoteArgs(JsonObject(emptyMap()), "Australia/Sydney"))
    }
}
