package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.Answered

/**
 * "Changes to the 25th from 26 Nov." under the PAYE payday: both days in the rulebook's words. The answers are canned; the
 * real ones are checked on the emulator (`OrganisationSettingsRulesTest`, `AccountDataTest`).
 */
class PaydayPendingTest {
    private val change = Json.parseToJsonElement("""{"day":25,"effectiveFromDayKey":"2026-11-26"}""")
    private val answers = mapOf<String, (JsonArray) -> JsonElement>(
        "payePaydayPendingChange" to { a -> if (a[1] == JsonPrimitive("2026-11-25")) change else JsonNull },
        "monthDayOrdinal" to { a -> JsonPrimitive("${(a[0] as JsonPrimitive).content}th") },
        "formatPayePayrunDay" to { a -> JsonPrimitive("words of ${(a[0] as JsonPrimitive).content}") },
    )
    private val organization = JsonObject(emptyMap())

    @Test fun bothDaysAreInTheRulebooksWords() = runTest {
        assertEquals(Answered(PaydayPending("25th", "words of 2026-11-26")), CannedEngine(answers).paydayPending(organization, "2026-11-25"))
        assertEquals("none waits", Answered(null), CannedEngine(answers).paydayPending(organization, "2026-11-26"))
    }

    @Test fun withoutAnyOfTheAnswersThereIsNone() = runTest {
        for (missing in answers.keys) assertNull(missing, CannedEngine(answers - missing).paydayPending(organization, "2026-11-25"))
        val blank = CannedEngine(answers + ("monthDayOrdinal" to { _: JsonArray -> JsonPrimitive("") }))
        assertNull("a day the rulebook has no words for", blank.paydayPending(organization, "2026-11-25"))
    }
}
