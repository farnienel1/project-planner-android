package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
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

/**
 * `bookingCancelledNotices` (BookingCancelledNoticeRules.kt, RULEBOOK §13 1.138.0 / 1.138.1) answers from the real
 * packed rulebook: every `ruleCalls` entry of CrossPlatformContract.json goes through the typed wrapper and must give
 * the contract's rows, and the cases below are the answers node printed from the same packed script (1.140.0).
 */
@RunWith(AndroidJUnit4::class)
class BookingCancelledNoticeRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.textOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun objects(input: JsonObject, key: String): List<JsonObject> = (input[key] as? JsonArray)?.map { it.jsonObject }.orEmpty()

    private fun rowOf(expected: JsonObject) = BookingCancelledRow(
        recipientUserId = expected.getValue("recipientUserId").jsonPrimitive.content,
        id = expected.getValue("id").jsonPrimitive.content,
        type = expected.getValue("type").jsonPrimitive.content,
        title = expected.getValue("title").jsonPrimitive.content,
        message = expected.getValue("message").jsonPrimitive.content,
        dayKey = expected.textOrNull("dayKey"),
        relatedId = expected.textOrNull("relatedId"),
        catalogue = expected.textOrNull("catalogue"),
    )

    @Test fun theContractsRuleCallsGiveTheContractsRows() = runTest {
        val calls = ruleCalls("bookingCancelledNotices")
        assertTrue("ruleCalls for bookingCancelledNotices", calls.size >= 7)
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.bookingCancelledNotices(
                booking = input.getValue("booking").jsonObject,
                job = input["job"]?.takeUnless { it is JsonNull }?.jsonObject,
                actor = input["actor"]?.takeUnless { it is JsonNull }?.jsonObject,
                roster = objects(input, "roster"),
                operatives = objects(input, "operatives"),
                managers = objects(input, "managers"),
                todayDayKey = input.getValue("todayDayKey").jsonPrimitive.content,
                alreadyNotifiedUserIds = (input["alreadyNotifiedUserIds"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
            )
            assertEquals(c["name"].toString(), c.getValue("expected").jsonArray.map { rowOf(it.jsonObject) }, answer)
        }
    }

    // MARK: - Node, 23 Dec 2026, mirror 1.140.0

    private fun o(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (key, value) ->
        key to when (value) {
            null -> JsonNull
            is String -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            else -> error("unexpected $value")
        }
    })

    private fun person(id: String, first: String, last: String, level: String) = o(
        "id" to id, "firstName" to first, "surname" to last, "email" to "${first.lowercase()}@example.test",
        "permissionLevel" to level, "isActive" to true, "passwordSet" to true,
    )

    private val roster = listOf(
        person("u-pat", "Pat", "Lee", "admin"),
        person("u-sam", "Sam", "Smith", "operative"),
        person("u-mia", "Mia", "Jones", "manager"),
        person("u-kim", "Kim", "Ray", "manager"),
    )
    private val operatives = listOf(o("id" to "op-sam", "email" to "sam@example.test", "linkedUserId" to "u-sam", "firstName" to "Sam", "lastName" to "Smith", "isActive" to true))
    private val job = JsonObject(o("id" to "p1", "collection" to "projects", "jobNumber" to "C123", "siteName" to "Station Rd") + mapOf(
        "managerIds" to JsonArray(emptyList()),
        "managerUserIds" to JsonArray(listOf(JsonPrimitive("u-mia"))),
    ))
    private val labour = o(
        "id" to "b1", "collection" to "bookings", "personId" to "op-sam", "dayKey" to "2026-12-28",
        "status" to "Confirmed", "bookedBy" to "Kim Ray", "bookedByUserId" to "u-kim",
    )

    private suspend fun rows(
        booking: JsonObject = labour,
        job: JsonObject? = this.job,
        actor: String = "u-pat",
        roster: List<JsonObject> = this.roster,
        today: String = "2026-12-23",
        already: List<String> = emptyList(),
    ) = engine.bookingCancelledNotices(booking, job, o("id" to actor), roster, operatives, emptyList(), today, already)

    @Test fun theBookerAndTheJobsManagerAreTold() = runTest {
        val message = "Pat Lee has cancelled Sam Smith's booking for C123 Station Rd on 28 Dec 2026."
        assertEquals(
            listOf(
                BookingCancelledRow("u-kim", "2A920C01-0B1B-4508-8ECC-A94FCBC21C56", "booking_cancelled", "Booking cancelled", message, "2026-12-28", "p1", "projects"),
                BookingCancelledRow("u-mia", "4DC4CE0F-10E4-401E-B26B-13EF9DC316D7", "booking_cancelled", "Booking cancelled", message, "2026-12-28", "p1", "projects"),
            ),
            rows(),
        )
    }

    @Test fun theirOwnBookingSaysTheirBooking() = runTest {
        assertEquals(
            listOf("Sam Smith has cancelled their booking for C123 Station Rd on 28 Dec 2026."),
            rows(actor = "u-sam")?.map { it.message }?.distinct(),
        )
    }

    @Test fun anOfficeBookingGoesToItsBookerAndNamesThePlace() = runTest {
        val office = o(
            "id" to "m1", "collection" to "managerSiteBookings", "personId" to "u-mia", "dayKey" to "2026-12-28",
            "bookedByUserId" to "u-kim", "locationType" to "office",
        )
        assertEquals(
            listOf(BookingCancelledRow("u-kim", "16274B95-3374-48E9-A680-2F40960EE26A", "booking_cancelled", "Booking cancelled", "Pat Lee has cancelled Mia Jones's booking for Office on 28 Dec 2026.", "2026-12-28", null, null)),
            rows(booking = office, job = null),
        )
    }

    @Test fun nobodyForAPastDayNoRosterOrAStatusThatFreesTheDay() = runTest {
        assertEquals(emptyList<BookingCancelledRow>(), rows(today = "2026-12-29"))
        assertEquals(emptyList<BookingCancelledRow>(), rows(roster = emptyList()))
        assertEquals(emptyList<BookingCancelledRow>(), rows(booking = JsonObject(labour + ("status" to JsonPrimitive("Cancelled")))))
    }

    @Test fun someoneAlreadyToldIsLeftOut() = runTest {
        assertEquals(listOf("u-kim"), rows(already = listOf("u-mia"))?.map { it.recipientUserId })
    }
}
