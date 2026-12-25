package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Book labour's wrappers (BookLabourRules.kt) against the real packed rulebook. Expected values follow web
 * `lib/canonical` (staffAccess.ts `canBookOtherLocationsFor`, worksLists.ts `bookableJobs`, leaveCoverage.ts
 * `leaveCoverBookingWindow`, jobLocation.ts `projectLocalityText`, scheduleOptions.ts `selfBookingPlaceSearch`).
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

    // MARK: - The search on "Book yourself in"'s first page (RULEBOOK §10, 1.178.0, P774; web `selfBookingPlaceSearch`)

    private fun place(title: String, id: String = title) = obj("id" to id, "title" to title)

    private fun job(id: String, jobNumber: String, siteName: String, client: String) =
        obj("id" to id, "jobNumber" to jobNumber, "siteName" to siteName, "client" to obj("name" to client))

    private val high = job("p1", "J-1", "High Street", "Northgate")
    private val mill = job("p2", "J-2", "Mill Lane", "Northgate")
    private val upper = job("p3", "J-3", "Upper High Street", "Harbour")
    private val refit = job("s1", "SW-7", "Café refit", "Harbour")
    private val fitOut = job("s2", "SW-8", "Office fit-out", "Northgate")

    /** Web's page (`androidWaitingScreens.samples.ts` `BOOK_YOURSELF_PAGE`) with [query] typed. */
    private suspend fun typed(query: String, own: Boolean = true) = engine.selfBookingPlaceSearch(
        locations = listOf(place("Office"), place("Site survey"), place("High Street depot"), place("Café store")),
        ownProjects = if (own) listOf(high, mill) else emptyList(),
        ownSmallWorks = if (own) listOf(refit) else emptyList(),
        projects = listOf(high, mill, upper),
        smallWorks = listOf(refit, fitOut),
        query = query,
    )!!

    private fun ids(rows: List<JsonObject>) = rows.map { it.text("id") }

    private suspend fun found(query: String): List<Any?> = typed(query).let {
        listOf(ids(it.locations), ids(it.ownProjects), ids(it.ownSmallWorks), it.projectsCountText, it.smallWorksCountText, it.ownJobsMessage)
    }

    @Test fun bookYourselfsSearchLooksAtTheTitlesOnly() = runTest {
        val message = "No projects or small works assigned to you."
        val none = emptyList<String>()
        // Nothing typed, or spaces only: every row.
        for (nothing in listOf("", "   ")) {
            assertEquals(listOf(listOf("Office", "Site survey", "High Street depot", "Café store"), listOf("p1", "p2"), listOf("s1"), "3 active", "2 active", null), found(nothing))
        }
        // Capitals and spaces round it; a company's own place, and a job that is in both lists.
        assertEquals(listOf(listOf("High Street depot"), listOf("p1"), none, "2 active", "0 active", null), found("  HIGH Street "))
        assertEquals(listOf("p1", "p3"), ids(typed("high str").projects))
        assertEquals(listOf(none, listOf("p1"), none, "1 active", "0 active", null), found("j-1 high"))
        assertEquals(listOf(listOf("Café store"), none, listOf("s1"), "0 active", "1 active", null), found("café"))
        // Jobs of their own, and none matches: the same words as with none at all.
        assertEquals(listOf(listOf("Office"), none, none, "0 active", "1 active", message), found("office"))
        // Words in another order, no accent, a client: nothing.
        for (nowhere in listOf("street high", "cafe", "northgate", "nothing like it")) {
            assertEquals(nowhere, listOf(none, none, none, "0 active", "0 active", message), found(nowhere))
        }
    }

    @Test fun bookYourselfsSearchSaysWhenNoJobIsTheirs() = runTest {
        val none = typed("", own = false)
        assertEquals(engine.selfBookingNoOwnJobsMessage(), none.ownJobsMessage)
        assertEquals("No projects or small works assigned to you.", none.ownJobsMessage)
        assertEquals("3 active" to "2 active", none.projectsCountText to none.smallWorksCountText)
        assertEquals("Search office, project, small works...", engine.selfBookingSearchPlaceholder())
    }

    /** Every case the website wrote for the phones. */
    @Test fun bookYourselfsSearchMatchesEveryContractCase() = runTest {
        val calls = (TestEngine.json("CrossPlatformContract.json") as JsonObject)["ruleCalls"] as JsonArray
        val cases = calls.map { it as JsonObject }.filter { it.text("function") == "selfBookingPlaceSearch" }
        assertTrue("only ${cases.size} cases", cases.size >= 16)
        for (case in cases) {
            val name = case.text("name")
            val input = case["input"] as JsonObject
            val expected = case["expected"] as JsonObject
            fun rows(from: JsonObject, list: String) = (from[list] as JsonArray).map { it as JsonObject }
            val got = engine.selfBookingPlaceSearch(
                rows(input, "locations"), rows(input, "ownProjects"), rows(input, "ownSmallWorks"), rows(input, "projects"), rows(input, "smallWorks"),
                // The app sends "" where nothing is typed.
                input.text("query").orEmpty(),
            )
            assertEquals(
                name,
                SelfBookingPlaceSearch(
                    rows(expected, "locations"), rows(expected, "ownProjects"), rows(expected, "ownSmallWorks"), expected.text("ownJobsMessage"),
                    rows(expected, "projects"), rows(expected, "smallWorks"), expected.text("projectsCountText")!!, expected.text("smallWorksCountText")!!,
                ),
                got,
            )
        }
    }
}
