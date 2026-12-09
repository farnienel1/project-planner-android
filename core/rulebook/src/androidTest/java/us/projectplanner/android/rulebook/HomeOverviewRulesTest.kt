package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** Home's overview wrappers (HomeOverviewRules.kt, RULEBOOK §6, §11, §21, §23) answer from the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class HomeOverviewRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private val wednesdayMorning = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()

    @Test fun theDateLineIsTheOrganisationsDay() = runTest {
        assertEquals("Wednesday 9 Dec", engine.homeHeaderDayLabel(wednesdayMorning, "Europe/London"))
        // 23:30 in London on the 9th is already the 10th in Auckland: the organisation's zone decides, never the phone's.
        val lateEvening = Instant.parse("2026-12-09T23:30:00Z").toEpochMilli()
        assertEquals("Thursday 10 Dec", engine.homeHeaderDayLabel(lateEvening, "Pacific/Auckland"))
    }

    private fun job(id: String, collection: String, start: String, end: String) =
        obj("id" to id, "collection" to collection, "isLive" to true, "startDayKey" to start, "endDayKey" to end)

    private val jobs = listOf(
        job("p1", "projects", "2026-12-01", "2026-12-31"),
        job("s1", "smallWorks", "2026-12-20", "2026-12-31"),
        job("p2", "projects", "2026-11-01", "2026-11-30"),
        job("s2", "smallWorks", "2026-12-09", "2026-12-09"),
    )

    private fun viewer(role: JsonObject) = obj(
        "role" to role,
        "toggles" to obj("projects" to true, "smallWorks" to true),
        "uid" to "u1",
        "ids" to listOf("u1"),
        "email" to null,
    )

    private val admin = viewer(obj("isSuperAdmin" to false, "isAdmin" to true, "isManager" to false, "isOperativeMode" to false))
    private val operative = viewer(obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to false, "isOperativeMode" to true))
    private val context = obj(
        "managers" to emptyList<Any>(), "operatives" to emptyList<Any>(), "bookings" to emptyList<Any>(),
        "managerSiteBookings" to emptyList<Any>(), "tasks" to emptyList<Any>(), "deadlineJobIds" to emptyList<Any>(),
    )

    @Test fun activeProjectsAreTheListsActiveJobsTogether() = runTest {
        val now = Instant.ofEpochMilli(wednesdayMorning).toString()
        // A project and a small work active today; one upcoming, one finished.
        assertEquals(2, engine.activeJobsCount(jobs, admin, context, now, "Europe/London"))
        // The same jobs the Projects and Small works lists count under Active.
        val visible = engine.visibleJobs(jobs, admin, context)!!
        val listActive = engine.worksTabCounts(visible, now, "Europe/London")!!["active"]!!.jsonPrimitive.intOrNull
        assertEquals(listActive, engine.activeJobsCount(jobs, admin, context, now, "Europe/London"))
        // An operative with no bookings sees none of them.
        assertEquals(0, engine.activeJobsCount(jobs, operative, context, now, "Europe/London"))
        assertEquals(0, engine.activeJobsCount(emptyList(), admin, context, now, "Europe/London"))
    }

    @Test fun upNextListsMyBookingsFromTodayGroupedByDay() = runTest {
        val input = obj(
            "nowMs" to wednesdayMorning,
            "timeZone" to "Europe/London",
            "viewer" to obj("id" to "u1", "email" to null, "formerUserIds" to emptyList<Any>(), "sameEmailUserIds" to emptyList<Any>()),
            "roster" to listOf(obj("id" to "u1")),
            "operatives" to emptyList<Any>(),
            "bookings" to emptyList<Any>(),
            "managerSiteBookings" to listOf(
                obj("id" to "m-tomorrow", "personId" to "u1", "dayKey" to "2026-12-10", "timeSlot" to "FULL DAY"),
                obj("id" to "m-today", "personId" to "u1", "dayKey" to "2026-12-09", "timeSlot" to "FULL DAY"),
                obj("id" to "m-yesterday", "personId" to "u1", "dayKey" to "2026-12-08", "timeSlot" to "FULL DAY"),
                obj("id" to "m-later", "personId" to "u1", "dayKey" to "2026-12-14", "timeSlot" to "FULL DAY"),
                obj("id" to "m-someone", "personId" to "u2", "dayKey" to "2026-12-10", "timeSlot" to "FULL DAY"),
            ),
            "policy" to obj("standardDayStart" to "07:30", "standardDayEnd" to "16:00", "breakWindowStart" to "12:00", "breakWindowEnd" to "12:30"),
            "limit" to 48,
            "minDistinctDays" to 2,
        )
        val days = engine.homeUpNextRows(input)!!
        // Today and tomorrow only (the first two days), never yesterday or someone else's booking.
        assertEquals(listOf("2026-12-09", "2026-12-10"), days.map { it.dayKey })
        assertEquals(listOf("m-today"), days[0].rows.map { it.id })
        assertEquals(listOf("m-tomorrow"), days[1].rows.map { it.id })
        assertEquals("manager", days[0].rows.single().kind)
        assertEquals("07:30", days[0].rows.single().startText)
    }

    @Test fun adminsOutsideOperativeModeGetTheSiteMapCard() = runTest {
        assertEquals(true, engine.isAdminOutsideOperativeMode(obj("role" to "admin")))
        assertEquals(true, engine.isAdminOutsideOperativeMode(obj("adminAccess" to true, "role" to "manager")))
        assertEquals(false, engine.isAdminOutsideOperativeMode(obj("role" to "manager")))
        assertEquals(false, engine.isAdminOutsideOperativeMode(obj("role" to "operative", "operativeMode" to true)))
    }

    @Test fun theBookersNameIsTheRostersName() = runTest {
        assertEquals("Ana Diaz", engine.rosterPersonName(obj("firstName" to " Ana ", "surname" to "Diaz")))
        assertEquals("Bo", engine.rosterPersonName(obj("name" to "Bo")))
        assertEquals("", engine.rosterPersonName(obj()))
    }
}
