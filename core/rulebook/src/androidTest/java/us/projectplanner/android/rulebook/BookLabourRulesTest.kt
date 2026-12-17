package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Book labour's wrappers (BookLabourRules.kt) against the real packed rulebook. Expected values follow web
 * `lib/canonical` (staffAccess.ts `canBookOtherLocationsFor`, worksLists.ts `bookableJobs`, leaveCoverage.ts
 * `leaveCoverBookingWindow`, jobLocation.ts `projectLocalityText`).
 */
@RunWith(AndroidJUnit4::class)
class BookLabourRulesTest {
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

    private fun viewer(role: JsonObject) = obj(
        "role" to role,
        "toggles" to obj("projects" to true, "smallWorks" to true),
        "uid" to "u1",
        "ids" to listOf("u1"),
        "email" to null,
    )

    private val admin = viewer(obj("isSuperAdmin" to false, "isAdmin" to true, "isManager" to false, "isOperativeMode" to false))
    private val manager = viewer(obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to true, "isOperativeMode" to false))
    private val operative = viewer(obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to false, "isOperativeMode" to true))

    @Test fun otherPlacesAreForAdminsAnyoneAndManagersThemselves() = runTest {
        assertEquals(true, engine.canBookOtherLocationsFor(admin, listOf("u2", "u3")))
        assertEquals(true, engine.canBookOtherLocationsFor(manager, listOf("u1")))
        assertEquals(false, engine.canBookOtherLocationsFor(manager, listOf("u2")))
        assertEquals(false, engine.canBookOtherLocationsFor(operative, listOf("u1")))
        // Nobody to book: false.
        assertEquals(false, engine.canBookOtherLocationsFor(admin, emptyList()))
    }

    @Test fun bookableJobsDropsJobsThatAreNotLive() = runTest {
        val context = obj(
            "managers" to emptyList<Any>(), "operatives" to emptyList<Any>(), "bookings" to emptyList<Any>(),
            "managerSiteBookings" to emptyList<Any>(), "tasks" to emptyList<Any>(), "deadlineJobIds" to emptyList<Any>(),
            "bookingCollection" to "bookings",
        )
        val live = obj("id" to "j1", "collection" to "projects", "jobNumber" to "C1", "siteName" to "One", "isLive" to true)
        val closed = obj("id" to "j2", "collection" to "projects", "jobNumber" to "C2", "siteName" to "Two", "isLive" to false)
        assertEquals(listOf("j1"), engine.bookableJobs(listOf(live, closed), admin, context)?.map { it.text("id") })
    }

    @Test fun leaveCoverWindowIsTheFirstGap() = runTest {
        val row = obj("kind" to "leave_cover", "dayKey" to "2026-12-16", "missing" to listOf(obj("start" to 780, "end" to 1020)))
        val window = engine.leaveCoverBookingWindow(row, JsonNull)?.value
        assertEquals("13:00", window?.text("start"))
        assertEquals("17:00", window?.text("end"))
        // Nothing uncovered, or not a leave-cover row: an answer with no window.
        assertEquals(Answered<JsonObject>(null), engine.leaveCoverBookingWindow(obj("kind" to "leave_cover", "dayKey" to "2026-12-16", "missing" to emptyList<Any>()), JsonNull))
        assertEquals(Answered<JsonObject>(null), engine.leaveCoverBookingWindow(obj("kind" to "leave", "dayKey" to "2026-12-16", "missing" to emptyList<Any>()), JsonNull))
    }

    @Test fun localityIsTownAndPostcodeElseTheAddressElseASpace() = runTest {
        assertEquals("Leeds LS1 1AA", engine.projectLocalityText(obj("townCity" to "Leeds", "postcode" to "LS1 1AA")))
        assertEquals("1 High St", engine.projectLocalityText(obj("siteAddress" to "1 High St")))
        assertEquals(" ", engine.projectLocalityText(obj()))
    }
}
