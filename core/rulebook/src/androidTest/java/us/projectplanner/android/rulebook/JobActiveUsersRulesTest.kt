package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A job's Active users (JobActiveUsersRules.kt, RULEBOOK §21, 1.144.0, P32) on the real packed rulebook: every
 * `ruleCalls` entry of CrossPlatformContract.json for the two functions goes through the typed wrappers and must give
 * the contract's answer. Also `bookingLoadStart`'s whole-history answer, which the page's download asks for.
 */
@RunWith(AndroidJUnit4::class)
class JobActiveUsersRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }

    private fun rows(from: JsonObject, key: String): List<JsonObject> = (from[key] as? JsonArray)?.map { it.jsonObject }.orEmpty()

    private fun JsonObject.word(key: String) = getValue(key).jsonPrimitive.content

    private fun user(row: JsonObject) = JobActiveUser(
        id = row.word("id"), kind = row.word("kind"), name = row.word("name"), subtitle = row.word("subtitle"), initials = row.word("initials"),
        bookingCount = row.getValue("bookingCount").jsonPrimitive.int, days = row.getValue("days").jsonPrimitive.int, hoursText = row.word("hoursText"),
        firstDayKey = row.word("firstDayKey"), lastDayKey = row.word("lastDayKey"),
        dayRows = rows(row, "dayRows").map { JobActiveUserDay(it.word("bookingId"), it.word("dayKey"), it.word("hoursText"), it.word("timeText")) },
    )

    @Test fun jobActiveUsersGivesTheContractsPeople() = runTest {
        val calls = ruleCalls("jobActiveUsers")
        assertTrue("ruleCalls for jobActiveUsers", calls.size >= 2)
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val roster = input.getValue("roster").jsonObject
            val answer = engine.jobActiveUsers(
                jobId = input.getValue("job").jsonObject.word("id"),
                bookings = rows(input, "bookings"),
                managerSiteBookings = rows(input, "managerSiteBookings"),
                subcontractorBookings = rows(input, "subcontractorBookings"),
                users = rows(roster, "users"),
                operatives = rows(roster, "operatives"),
                managers = rows(roster, "managers"),
                subcontractors = rows(roster, "subcontractors"),
                policyState = input.getValue("policyState"),
                timeZone = input.word("timeZone"),
                formerPeople = (roster["formerPeople"] as? JsonArray)?.map { it.jsonObject },
            )
            val expected = c.getValue("expected").jsonObject
            assertEquals(c.word("name"), JobActiveUsers(rows(expected, "people").map(::user)), answer)
        }
    }

    @Test fun canViewJobActiveUsersGivesTheContractsAnswer() = runTest {
        val calls = ruleCalls("canViewJobActiveUsers")
        assertTrue("ruleCalls for canViewJobActiveUsers", calls.size >= 5)
        for (c in calls) {
            val args = c.getValue("args").jsonArray
            assertEquals(
                c.word("name"), c.getValue("expected").jsonPrimitive.boolean,
                engine.canViewJobActiveUsers(
                    args[0].takeUnless { it is JsonNull }?.jsonObject, args[1].jsonObject, args[2].jsonArray.map { it.jsonObject },
                    (args.getOrNull(3) as? JsonArray)?.map { it.jsonObject }.orEmpty(),
                ),
            )
        }
    }

    /** RULEBOOK §1: a history screen asks for the full archive; `reload` stays false, so the caller compares the start. */
    @Test fun aHistoryScreenAsksForTheWholeArchive() = runTest {
        assertEquals(BookingLoadStart(null, false), engine.bookingLoadStart("2026-12-01", listOf("2026-12-08"), fullHistory = true))
        assertEquals(BookingLoadStart(null, false), engine.bookingLoadStart(null, listOf("2026-12-08"), fullHistory = true))
        assertEquals(BookingLoadStart("2026-12-01", false), engine.bookingLoadStart("2026-12-01", listOf("2026-12-08")))
    }
}
