package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Who a job's deadline can be given to (DeadlinePeopleRules.kt; 1.181.0, P631, P632), answered by the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class DeadlinePeopleRulesTest {
    private val engine get() = TestEngine.engine
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray

    private val calls by lazy {
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == "deadlinePeopleForJob" }
    }

    /** The contract's company: Ann has a task on the job, Cat a manager booking, Zed a booking; Kim's booking was cancelled; New has not joined. */
    private val company get() = calls.first { it.getValue("name").jsonPrimitive.content == "everybody active, those on the job first" }.getValue("args").jsonArray.single().jsonObject

    private suspend fun ask(input: JsonObject): List<DeadlinePersonRow> {
        fun rows(key: String) = input.getValue(key).jsonArray.map { it.jsonObject }
        return engine.deadlinePeopleForJob(
            input.getValue("jobId").jsonPrimitive.content, rows("users"),
            (input.getValue("claimedEmails") as? JsonArray)?.map { it.jsonPrimitive.content },
            rows("operatives"), rows("managers"), rows("bookings"), rows("managerSiteBookings"), rows("tasks"),
        )!!
    }

    private suspend fun live(vararg changed: Pair<String, String>): List<String> {
        val nobody = listOf("bookings", "managerSiteBookings", "tasks").associateWith { JsonArray(emptyList()) }
        return ask(JsonObject(company + nobody + changed.associate { (key, rows) -> key to list(rows) })).filter { it.isLive }.map { it.id }
    }

    @Test fun thePeopleAreTheContracts() = runTest {
        assertTrue("entries: ${calls.size}", calls.size >= 2)
        for (call in calls) {
            val expected = call.getValue("expected").jsonArray.map { it.jsonObject }.map {
                DeadlinePersonRow(it.text("id")!!, it.text("name")!!, it.text("subtitle")!!, it.getValue("isLive") == JsonPrimitive(true))
            }
            assertEquals(call.getValue("name").jsonPrimitive.content, expected, ask(call.getValue("args").jsonArray.single().jsonObject))
        }
    }

    /** Each way somebody is on the job, by itself; a cancelled booking and another job's are none. */
    @Test fun aBookingAManagerBookingOrATaskPutsSomebodyOnTheJob() = runTest {
        assertEquals("nobody on the job", emptyList<String>(), live())
        assertEquals(listOf("u-zed"), live("bookings" to """[{"operativeId":"op-zed","projectId":"JOB-1","status":"Tentative"}]"""))
        assertEquals("cancelled", emptyList<String>(), live("bookings" to """[{"operativeId":"op-zed","projectId":"job-1","status":"Cancelled"}]"""))
        assertEquals("another job's", emptyList<String>(), live("bookings" to """[{"operativeId":"op-zed","projectId":"job-2","status":"Confirmed"}]"""))
        assertEquals(listOf("u-cat"), live("managerSiteBookings" to """[{"userId":"u-cat","locationId":"job-1","locationType":"small_work"}]"""))
        assertEquals("a day in the office", emptyList<String>(), live("managerSiteBookings" to """[{"userId":"u-cat","locationId":"job-1","locationType":"office"}]"""))
        assertEquals(listOf("u-ann", "u-zed"), live("tasks" to """[{"projectId":"job-1","assignedManagerIds":["mg-ann"],"assignedOperativeIds":["op-zed"]}]"""))
    }

    /** Somebody who has not joined yet is offered, a leftover invite is not: only while it is known whose emails are claimed. Nobody inactive or deleted. */
    @Test fun whoHasNotJoinedIsOfferedAndWhoLeftIsNot() = runTest {
        val ids = ask(company).map { it.id }
        assertTrue("$ids", "u-new" in ids && listOf("u-left", "u-old", "u-gone").none { it in ids })
        val unread = ask(JsonObject(company + ("claimedEmails" to JsonNull))).map { it.id }
        assertTrue("the emails could not be read: $unread", "u-new" in unread && "u-left" in unread && listOf("u-old", "u-gone").none { it in unread })
    }
}
