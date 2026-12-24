package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.text
import java.time.Instant

/**
 * My Schedule's week as a calendar file ([weekCalendar], parity A27, P430). `week-calendar-canned.json` holds whole weeks
 * answered by the packed `canonical-business.js` with node: a night booking, both clock changes, a booking left out and an
 * empty week. The canned engine answers only for exactly the input the packed script was given, so a changed, missing or
 * extra field (a booking's notes) gives no answer and the test fails.
 */
class WeekCalendarTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/week-calendar-canned.json")!!.readText()).jsonObject
    private val organizationName = canned.getValue("organizationName").jsonPrimitive.content
    private val nowMs = Instant.parse(canned.getValue("stampIso").jsonPrimitive.content).toEpochMilli()

    private fun case(name: String) = canned.getValue("cases").jsonObject.getValue(name).jsonObject
    private fun JsonObject.week() = getValue("input").jsonObject.getValue("weekDayKey").jsonPrimitive.content

    /** The week as My Schedule holds it: whole stored rows, private notes included, under their days. */
    private fun week(case: JsonObject): MyScheduleState.Ready {
        val input = case.getValue("input").jsonObject
        fun rows(key: String) = input.getValue(key).jsonArray.map { it.jsonObject }.groupBy { it.text("dayKey")!! }.mapValues { (day, rows) ->
            rows.map { PricedBooking(JsonObject(it + ("notes" to JsonPrimitive(PRIVATE)) + ("operativeId" to JsonPrimitive("ollie"))), day, JsonObject(emptyMap()), "8h", null, null, null) }
        }
        val labour = rows("labour")
        val managerSchedule = rows("managerSchedule")
        return MyScheduleState.Ready(
            todayKey = case.week(), weekStartKey = case.week(), weekEndKey = case.week(),
            days = (labour.keys + managerSchedule.keys).sorted().map { ScheduleDay(it, false, null, managerSchedule[it].orEmpty(), labour[it].orEmpty()) },
            markers = emptyMap(), places = emptyMap(), fromCache = false, failedSources = 0,
            organization = JsonObject(mapOf("name" to JsonPrimitive(organizationName))),
            jobs = input.getValue("places").jsonArray.map { JsonObject(it.jsonObject + ("description" to JsonPrimitive(PRIVATE))) },
            policyState = input.getValue("policyState"),
            bookings = WeekBookings.Arrived,
        )
    }

    private fun answers(case: JsonObject, without: String? = null): Map<String, (JsonArray) -> JsonElement> {
        val file = JsonObject(mapOf(
            "events" to case.getValue("events").jsonObject.getValue("events"),
            "calendarName" to canned.getValue("calendarName"),
            "stampIso" to canned.getValue("stampIso"),
        ))
        fun only(wanted: JsonElement, answer: JsonElement): (JsonArray) -> JsonElement = { args ->
            assertEquals(JsonArray(listOf(wanted)), args)
            answer
        }
        return mapOf(
            "scheduleCalendarEvents" to only(case.getValue("input"), case.getValue("events")),
            "scheduleCalendarName" to only(JsonPrimitive(organizationName), canned.getValue("calendarName")),
            "scheduleCalendarIcs" to only(file, case.getValue("ics")),
            "scheduleCalendarFileName" to only(JsonPrimitive(case.week()), case.getValue("fileName")),
            COPY to { canned.getValue("copy") },
        ) - listOfNotNull(without)
    }

    private suspend fun export(name: String, without: String? = null): WeekCalendar? {
        val case = case(name)
        return weekCalendar(CannedEngine(answers(case, without)), week(case), "Another name", "Europe/London", nowMs)
    }

    private suspend fun file(name: String) = export(name) as WeekCalendar.File

    @Test fun aWeekIsTheRulebooksFile() = runTest {
        val file = file("week")
        assertEquals("my-schedule-2026-12-21.ics", file.name)
        assertEquals(case("week").getValue("ics").jsonPrimitive.content, file.text)
        assertEquals("", file.leftOutMessage)
        // One event for the site booking, the night one and the office one; no private notes.
        assertEquals(3, file.text.split("BEGIN:VEVENT").size - 1)
        assertFalse(PRIVATE in file.text)
    }

    @Test fun aNightBookingEndsTheNextMorning() = runTest {
        val text = file("week").text
        assertTrue("DTSTART:20261225T220000Z\r\nDTEND:20261226T060000Z" in text)
    }

    /** The night the clocks change: 22:00–06:00 is nine hours in October and seven in March, each at its own UTC time. */
    @Test fun aNightOverAClockChangeKeepsItsClockTimes() = runTest {
        assertTrue("DTSTART:20261024T210000Z\r\nDTEND:20261025T060000Z" in file("clocksBack").text)
        assertTrue("DTSTART:20260328T220000Z\r\nDTEND:20260329T050000Z" in file("clocksForward").text)
    }

    @Test fun aBookingLeftOutIsNamedBesideTheFile() = runTest {
        val file = file("leftOut")
        assertEquals("1 booking was left out because its day or times cannot be used: Tue 22 Dec, C1 One, High St.", file.leftOutMessage)
        assertEquals(1, file.text.split("BEGIN:VEVENT").size - 1)
    }

    @Test fun anEmptyWeekMakesNoFile() = runTest {
        assertEquals(WeekCalendar.Empty("No bookings this week to add."), export("empty"))
        assertEquals(
            WeekCalendar.Empty("No bookings this week to add. 1 booking was left out because its day or times cannot be used: Tue 22 Dec, C1 One, High St."),
            export("onlyLeftOut"),
        )
    }

    @Test fun withoutAnyOneAnswerThereIsNoFile() = runTest {
        for (missing in listOf("scheduleCalendarEvents", "scheduleCalendarName", "scheduleCalendarIcs", "scheduleCalendarFileName")) {
            assertNull(missing, export("week", without = missing))
        }
        assertNull(export("empty", without = COPY))
    }

    /** The organisation document's name; the sign-in's name until that has loaded. */
    @Test fun withoutTheOrganisationDocumentTheSessionsNameIsUsed() = runTest {
        val case = case("week")
        val answers = answers(case)
        val file = weekCalendar(CannedEngine(answers), week(case).copy(organization = null), organizationName, "Europe/London", nowMs)
        assertEquals(case.getValue("ics").jsonPrimitive.content, (file as WeekCalendar.File).text)
    }

    /** Not even asked: with bookings still on their way there is nothing to say yet, and no rulebook answer to trust. */
    @Test fun aWeekWhoseBookingsHaveNotArrivedIsNeverAsked() = runTest {
        for (bookings in listOf(WeekBookings.Loading, WeekBookings.RulesUnavailable)) {
            for (name in listOf("week", "empty")) {
                val engine = CannedEngine(answers(case(name)))
                assertNull(weekCalendar(engine, week(case(name)).copy(bookings = bookings), organizationName, "Europe/London", nowMs))
                assertEquals(emptyList<String>(), engine.calls)
            }
        }
    }

    /** What this phone has may not be the whole week: the file says so, and an empty week is never "No bookings". */
    @Test fun aWeekThatMayMissBookingsSaysSo() = runTest {
        suspend fun made(name: String) = weekCalendar(CannedEngine(answers(case(name))), week(case(name)).copy(bookings = WeekBookings.MayBeMissing), organizationName, "Europe/London", nowMs)
        assertEquals(true, (made("week") as WeekCalendar.File).mayBeMissing)
        assertEquals(WeekCalendar.NoneYet(""), made("empty"))
    }

    private companion object {
        const val PRIVATE = "Key under the mat"
        const val COPY = "SCHEDULE_CALENDAR_COPY"
    }
}
