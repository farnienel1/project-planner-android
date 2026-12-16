package us.projectplanner.android.data.write

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** [StoredRows]: a stored Timestamp read as `{seconds, nanoseconds}` is written back as a Timestamp, nothing else changes. */
class StoredRowsTest {
    @Test
    fun storedTimestampsBecomeTokensAndEverythingElseStays() {
        val rows = Json.parseToJsonElement(
            """[{"title":"Parking","amount":12.5,"date":{"seconds":1764936000,"nanoseconds":500000000},
                 "evidence":[{"path":"a.jpg","uploadedAt":{"seconds":1,"nanoseconds":0}}],
                 "notATime":{"seconds":1,"nanoseconds":0,"extra":true},"text":{"seconds":"1","nanoseconds":0}}]""",
        )
        val (value, tokens) = StoredRows.tokenized(rows) { seconds, nanos -> "TS($seconds,$nanos)" }
        val converted = FirestoreValues.convert(value, tokens)
        assertEquals(
            listOf(
                mapOf(
                    "title" to "Parking",
                    "amount" to 12.5,
                    "date" to "TS(1764936000,500000000)",
                    "evidence" to listOf(mapOf("path" to "a.jpg", "uploadedAt" to "TS(1,0)")),
                    "notATime" to mapOf("seconds" to 1L, "nanoseconds" to 0L, "extra" to true),
                    "text" to mapOf("seconds" to "1", "nanoseconds" to 0L),
                ),
            ),
            converted,
        )
        assertEquals(2, tokens.size)
    }
}
