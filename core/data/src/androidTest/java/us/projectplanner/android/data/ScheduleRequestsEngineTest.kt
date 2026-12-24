package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Book people against the real rulebook: `schedulablePeople` says who is a manager and who is already on the job, and
 * `scheduleQuickAddTarget` where each person's booking is filed ([buildScheduleRequests]). `ScheduleRequestsTest` holds
 * the same target answers as canned ones.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleRequestsEngineTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val day = "2026-12-14"

    private fun doc(id: String, json: String) = StoredDocument(id, Json.parseToJsonElement(json).jsonObject)

    private fun user(id: String, first: String, role: String) = doc(
        id, """{"organizationId":"o1","email":"${first.lowercase()}@example.test","role":"$role","firstName":"$first","surname":"Test","passwordSet":true,"status":"active"}""",
    )

    private val users = PlannedRows(
        listOf(user("ann-uid", "Ann", "operative"), user("mia-uid", "Mia", "manager"), user("ada-uid", "Ada", "admin")),
        fromCache = false, failedSources = 0,
    )
    private val operatives = listOf(doc("OP-ANN", """{"email":"ann@example.test","firstName":"Ann","lastName":"Test","isActive":true}"""))

    private suspend fun people(schedule: List<StoredDocument> = emptyList()) =
        ScheduleBookingData.schedulablePeopleOf(engine, users, operatives, emptyList(), schedule, "job-1")!!.associateBy { it.name.substringBefore(' ') }

    @Test fun operativesAreLabourAndManagersAndAdminsAreManagerBookings() = runTest {
        for ((jobCollection, place) in listOf("projects" to "project", "smallWorks" to "small_work")) {
            val selection = ScheduleBookingSelection(listOf(day), people().values.toList(), ScheduleHoursChoice("FULL DAY"))
            val requests = buildScheduleRequests(engine, selection, "job-1", jobCollection, "Site", JsonObject(emptyMap()), zone) { _, days ->
                days.map { ScheduleDayHours(it, 8.0, "8h", "07:30", "16:00") }
            }!!.associateBy { it.personName!!.substringBefore(' ') }
            assertEquals(setOf("Ann", "Mia", "Ada"), requests.keys)
            val ann = requests.getValue("Ann")
            assertEquals(listOf(BookingCollection.LABOUR, "OP-ANN", null), listOf(ann.collection, ann.personId, ann.locationType))
            for ((name, uid) in listOf("Mia" to "mia-uid", "Ada" to "ada-uid")) {
                val request = requests.getValue(name)
                assertEquals(listOf(BookingCollection.MANAGER_SCHEDULE, uid, place), listOf(request.collection, request.personId, request.locationType))
                assertEquals("job-1", request.locationId)
            }
        }
    }

    @Test fun aManagersBookingOnTheJobPutsThemOnThisJob() = runTest {
        // As stored: which bookings are on the job is `schedulablePeople`'s own answer (1.168.0, P713).
        fun booking(place: String) = doc("M-1", """{"userId":"mia-uid",$place,"timeSlot":"FULL DAY"}""")
        assertEquals(false, people().getValue("Mia").onJob)
        assertEquals(true, people(listOf(booking(""""locationType":"project","locationId":"job-1""""))).getValue("Mia").onJob)
        assertEquals(false, people(listOf(booking(""""locationType":"project","locationId":"job-2""""))).getValue("Mia").onJob)
        assertEquals(false, people(listOf(booking(""""locationType":"office","locationId":null"""))).getValue("Mia").onJob)
        assertEquals(true, people(listOf(booking(""""locationType":"small_work","locationId":"job-1""""))).getValue("Mia").onJob)
        assertEquals(false, people(listOf(booking(""""locationType":"project","locationId":"job-1","status":"Cancelled""""))).getValue("Mia").onJob)
    }
}
