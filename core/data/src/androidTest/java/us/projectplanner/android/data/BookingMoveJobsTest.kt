package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseJobs

/** The jobs Edit booking may move a booking to and what each pick stores, on the real rulebook. */
@RunWith(AndroidJUnit4::class)
class BookingMoveJobsTest {
    private val zone = "Europe/London"
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map(::json))
        else -> error("unsupported $v")
    }

    private val people = BookingMovePeople(
        users = listOf(
            StoredDocument("u-1", obj("firstName" to "Ollie", "surname" to "Op", "email" to "ollie@x.test", "organizationId" to "o1", "role" to "operative")),
            StoredDocument("u-2", obj("firstName" to "Mia", "surname" to "Manager", "email" to "mia@x.test", "organizationId" to "o1", "role" to "manager")),
        ),
        operatives = listOf(StoredDocument("op-1", obj("name" to "Ollie Op", "email" to "ollie@x.test"))),
    )

    private suspend fun state(role: String, uid: String) = DailyOverviewState.Ready(
        dayKey = "2026-12-09", day = obj(), settings = obj(), holidays = emptyList(), users = emptyList(), operatives = emptyList(),
        bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Missing, fromCache = false, failedSources = 0,
        jobs = engine.parseJobs(listOf(
            StoredDocument("p1", obj("jobNumber" to "J100", "siteName" to "High St", "siteAddress" to "1 High St", "managerIds" to listOf("u-2"))),
            StoredDocument("p2", obj("jobNumber" to "J200", "siteName" to "Low Rd")),
            StoredDocument("p3", obj("jobNumber" to "J300", "siteName" to "Old Rd", "isLive" to false)),
        ), "projects", zone)!! + engine.parseJobs(listOf(StoredDocument("s1", obj("jobNumber" to "S1", "siteName" to "Mill Ln", "managerIds" to listOf("u-2")))), "smallWorks", zone)!!,
        viewer = obj(
            "role" to obj("isSuperAdmin" to false, "isAdmin" to (role == "admin"), "isManager" to (role == "manager"), "isOperativeMode" to false),
            "toggles" to obj("showAllProjects" to true, "showAllSmallWorks" to true), "uid" to uid, "ids" to listOf(uid), "email" to "$uid@x.test",
        ),
    )

    private val moves = BookingMoveJobs(TestEngine.engine, "o1", zone, { Instant.parse("2026-12-09T09:00:00Z").toEpochMilli() }) { people }

    private val labour = EditableBooking(BookingCollection.LABOUR, "b-1", obj("operativeId" to "op-1", "projectId" to "p1", "date" to "2026-12-09", "timeSlot" to "FULL DAY"))
    private fun schedule(userId: String) = EditableBooking(
        BookingCollection.MANAGER_SCHEDULE, "m-1", obj("userId" to userId, "date" to "2026-12-09", "timeSlot" to "FULL_DAY", "locationType" to "office"),
    )

    @Test fun anAdminMovesALabourBookingToAnyJobInUse() = runTest {
        val choices = moves.choices(state("admin", "u-9"), labour)!!.value!!
        assertEquals(listOf("p1", "p2"), choices.projects.jobs.map { it.id }.sorted())
        assertEquals(listOf("s1"), choices.smallWorks.jobs.map { it.id })
        assertEquals("1 High St", choices.projects.jobs.first { it.id == "p1" }.address)
        val project = choices.move(choices.projects.jobs.first { it.id == "p2" })!!
        assertEquals(obj("projectId" to "p2", "jobCollection" to "projects"), project.fields)
        assertEquals("J200 Low Rd", project.place)
        assertEquals(obj("projectId" to "s1", "jobCollection" to "smallWorks"), choices.move(choices.smallWorks.jobs.single())!!.fields)
    }

    /** Seeing every job is not enough: a manager may put a booking on the jobs they manage only (`canWriteBooking`). */
    @Test fun aManagerIsOfferedTheJobsTheyManage() = runTest {
        val choices = moves.choices(state("manager", "u-2"), labour)!!.value!!
        assertEquals(listOf("p1"), choices.projects.jobs.map { it.id })
        assertEquals(listOf("s1"), choices.smallWorks.jobs.map { it.id })
    }

    @Test fun aManagersOwnBookingStoresThePlace() = runTest {
        val choices = moves.choices(state("admin", "u-9"), schedule("u-2"))!!.value!!
        assertEquals(
            obj("jobCollection" to "projects", "locationType" to "project", "customLocationName" to null, "locationId" to "p2"),
            choices.move(choices.projects.jobs.first { it.id == "p2" })!!.fields,
        )
        assertEquals(
            obj("jobCollection" to "smallWorks", "locationType" to "small_work", "customLocationName" to null, "locationId" to "s1"),
            choices.move(choices.smallWorks.jobs.single())!!.fields,
        )
    }

    /** An operative's booking on a job is a labour booking, so their schedule booking would change collection: not offered. */
    @Test fun aBookingThatWouldChangeCollectionIsNotMovedHere() = runTest {
        assertNull(moves.choices(state("admin", "u-9"), schedule("u-1"))!!.value)
    }

    @Test fun aFirmsBookingIsNotMoved() = runTest {
        assertNull(moves.choices(state("admin", "u-9"), EditableBooking(BookingCollection.SUBCONTRACTOR, "c-1", obj()))!!.value)
    }
}
