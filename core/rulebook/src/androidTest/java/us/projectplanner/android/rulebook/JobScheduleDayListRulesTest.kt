package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The job page's day list (`jobScheduleDayList`), leaving a group (`bookingLeaveGroupWriteFields`) and the PAYE note
 * (`bookingPersonIsPayeOnDay`, `BOOKING_PERSON_PAYE_NOTE`) answer from the real packed rulebook (1.149.0, P157, P73).
 * Every CrossPlatformContract.json `ruleCalls` entry of the three goes through its wrapper.
 */
@RunWith(AndroidJUnit4::class)
class JobScheduleDayListRulesTest {
    private val engine get() = TestEngine.engine

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.str(name: String) = getValue(name).jsonPrimitive.content
    private fun JsonObject.strOrNull(name: String) = getValue(name).takeUnless { it is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.flag(name: String) = getValue(name).jsonPrimitive.boolean

    private fun expectedDay(day: JsonObject) = JobScheduleDay(
        day.str("dayKey"), day.str("title"), day.flag("isToday"), day.str("countText"), day.strOrNull("overtimeText"),
        day.getValue("rows").jsonArray.map { it.jsonObject }.map { row ->
            JobScheduleDayRow(
                row.str("collection"), row.str("bookingId"), row.str("timesText"), row.strOrNull("hoursText"), row.flag("hasOvertime"),
                row.getValue("group").takeUnless { it is JsonNull }?.jsonObject?.let { JobScheduleDayGroup(it.str("id"), it.str("headerText")) },
                row.flag("startsGroup"),
            )
        },
    )

    @Test fun everyContractDayListReadsThroughTheWrapper() = runTest {
        val entries = contract("jobScheduleDayList")
        assertTrue("entries: ${entries.size}", entries.size >= 5)
        for (e in entries) {
            assertEquals(e["name"].toString(), e.getValue("expected").jsonArray.map { expectedDay(it.jsonObject) }, engine.jobScheduleDayList(e.getValue("input").jsonObject))
        }
        // A group shows its header on its first row only.
        val rows = engine.jobScheduleDayList(entries.first().getValue("input").jsonObject)!!.single().rows
        assertEquals(1, rows.count { it.startsGroup })
        assertTrue(rows.count { it.group != null } >= 2)
    }

    /** My Schedule says it of an empty day too. */
    @Test fun aDayWithNoBookingsHasItsWords() = runTest {
        assertEquals("No bookings", engine.noBookingsText())
    }

    @Test fun everyContractLeaveGroupReadsThroughTheWrapper() = runTest {
        val entries = contract("bookingLeaveGroupWriteFields")
        assertTrue("entries: ${entries.size}", entries.size >= 2)
        for (e in entries) assertEquals(e["name"].toString(), e.getValue("expected"), engine.bookingLeaveGroupWriteFields(e.getValue("input").jsonObject))
        // The app passes the stored document, which has no `id` of its own.
        val write = engine.bookingLeaveGroupWriteFields(JsonObject(mapOf("bookingGroupId" to JsonPrimitive("G-1"))))!!
        assertEquals(listOf("bookingGroupId"), write.getValue("remove").jsonArray.map { it.jsonPrimitive.content })
        assertTrue(write.getValue("set").jsonObject.isEmpty())
    }

    private suspend fun ask(input: JsonObject) = engine.bookingPersonIsPayeOnDay(
        operativeId = input.getValue("booking").jsonObject.str("operativeId"),
        operatives = input.getValue("operatives").jsonArray.map { it.jsonObject },
        users = input.getValue("users").jsonArray.map { it.jsonObject },
        dayKey = input.str("dayKey"),
        timeZone = input.str("timeZone"),
        userIdAliases = null,
    )

    @Test fun everyContractPayeAnswerReadsThroughTheWrapper() = runTest {
        val entries = contract("bookingPersonIsPayeOnDay")
        assertTrue("entries: ${entries.size}", entries.size >= 5)
        for (e in entries) {
            val expected = e.getValue("expected")
            assertEquals(e["name"].toString(), Answered(if (expected is JsonNull) null else expected.jsonPrimitive.boolean), ask(e.getValue("input").jsonObject))
        }
        assertEquals("This user is PAYE and is not paid hourly.", engine.textConstant("BOOKING_PERSON_PAYE_NOTE"))
    }

    @Test fun anInputTheRuleCannotReadIsNoList() = runTest {
        val input = contract("jobScheduleDayList").first().getValue("input").jsonObject
        assertNull(engine.jobScheduleDayList(JsonObject(input + ("dayKeys" to JsonPrimitive("2026-11-17")))))
    }
}
