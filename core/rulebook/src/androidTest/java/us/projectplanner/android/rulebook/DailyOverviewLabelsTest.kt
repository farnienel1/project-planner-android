package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Daily Overview screen's label wrappers answer as the rulebook does in Node (web `lib/canonical`):
 * `dailyOverviewStandardHoursLabel`, `leaveHalfDayLabel` and `siteMapLeaveSummary`.
 */
@RunWith(AndroidJUnit4::class)
class DailyOverviewLabelsTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is List<*> -> JsonArray(v.map { it as kotlinx.serialization.json.JsonElement })
            else -> v as kotlinx.serialization.json.JsonElement
        }
    })

    @Test fun standardHoursLabelOnAWeekday() = runTest {
        val label = engine.dailyOverviewStandardHoursLabel(
            obj("policyOrState" to null, "dayKey" to "2026-12-08", "timeZone" to "Europe/London", "loaded" to true),
        )
        assertEquals("Standard hrs", label?.text("label"))
    }

    @Test fun leaveSlotsUnderTheDefaultHours() = runTest {
        assertEquals("AM 07:30–11:45", engine.leaveHalfDayLabel("am", JsonNull))
        assertEquals("Full day", engine.leaveHalfDayLabel("", JsonNull))
    }

    @Test fun leavePeopleAreNamedFromTheRoster() = runTest {
        val record = obj(
            "id" to "h1", "userId" to "u1", "startDayKey" to "2026-12-08", "endDayKey" to "2026-12-08",
            "status" to "approved", "timeSlot" to "full",
        )
        val people = engine.siteMapLeavePeople(
            obj(
                "records" to listOf(record), "dayKey" to "2026-12-08", "timeZone" to "Europe/London",
                "nonWorkingDayKeys" to emptyList<Any>(), "roster" to listOf(obj("id" to "u1", "email" to "", "name" to "Ann")),
                "operatives" to emptyList<Any>(),
            ),
        )
        assertEquals(1, people?.size)
        assertEquals("Ann", people?.first()?.text("name"))
        assertEquals(listOf("h1"), (people?.first()?.get("recordIds") as JsonArray).map { (it as JsonPrimitive).content })
    }
}
