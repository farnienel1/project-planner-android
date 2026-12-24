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
 * `overviewDayWords`, `dailyOverviewStandardHoursLabel`, `leaveHalfDayLabel` (also behind `leaveHalfDayLabelEach`), `siteMapLeaveSummary`
 * and `addCalendarDayKeysEach`.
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

    @Test fun theDaysOwnWords() = runTest {
        val words = engine.overviewDayWords(listOf("Una Booked (missing 8h)", "Cher", "Una Booked (missing 8h)"))!!
        assertEquals("Half-day unbooked", words.halfDayUnbookedTitle)
        assertEquals(listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day"), words.legend)
        assertEquals(mapOf("Una Booked (missing 8h)" to "UB", "Cher" to "CH"), words.initials)
    }

    /** The policy as `dailyOverviewSettings` gives it, on a Saturday with a set window: the label and hint change. */
    @Test fun standardHoursLabelOnASetWindowSaturday() = runTest {
        val settings = engine.dailyOverviewSettings(
            obj(
                "organizationId" to "o", "liveOrganizationId" to "o", "data" to obj(), "dayKey" to "2026-12-12",
                "timeZone" to "Europe/London", "now" to "2026-12-12T10:00:00Z",
            ),
        )!!
        val policy = settings["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: settings.getValue("payrollPolicy")
        val label = engine.dailyOverviewStandardHoursLabel(
            obj("policyOrState" to policy, "dayKey" to "2026-12-12", "timeZone" to "Europe/London", "loaded" to true),
        )
        assertEquals("Weekend window hrs", label?.text("label"))
        assertEquals("07:30–13:00 counts as a full day", label?.text("hint"))
        assertEquals("PM 11:45–16:00", engine.leaveHalfDayLabel("PM", settings.getValue("payrollPolicy")))
    }

    @Test fun leaveSlotsUnderTheDefaultHours() = runTest {
        assertEquals("AM 07:30–11:45", engine.leaveHalfDayLabel("am", JsonNull))
        assertEquals("Full day", engine.leaveHalfDayLabel("", JsonNull))
    }

    /** `leaveHalfDayLabelEach`: the single answers, in order, in one trip (node: "AM 07:30–11:45", "Full day", "PM 11:45–16:00"). */
    @Test fun manyLeaveSlotsAreLabelledInOneTripAsOneByOne() = runTest {
        val slots = listOf("am", "", "PM")
        assertEquals(listOf("AM 07:30–11:45", "Full day", "PM 11:45–16:00"), engine.leaveHalfDayLabelEach(slots, JsonNull))
        assertEquals(slots.map { engine.leaveHalfDayLabel(it, JsonNull) }, engine.leaveHalfDayLabelEach(slots, JsonNull))
    }

    /** `addCalendarDayKeysEach`: the single answers, in order, in one trip, across a year and a month end (node). */
    @Test fun manyDayStepsInOneTripAsOneByOne() = runTest {
        val steps = listOf("2026-12-31" to 1, "2026-03-01" to -1, "2026-12-09" to -1)
        assertEquals(listOf("2027-01-01", "2026-02-28", "2026-12-08"), engine.addCalendarDayKeysEach(steps))
        assertEquals(steps.map { (day, n) -> engine.addCalendarDayKeys(day, n) }, engine.addCalendarDayKeysEach(steps))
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
