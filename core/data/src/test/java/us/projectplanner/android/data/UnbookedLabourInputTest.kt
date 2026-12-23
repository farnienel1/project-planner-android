package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [UnbookedLabourInput.records]: the records passed to `unbookedLabourInputFromRecords` as they are, with each booking's
 * stored instant also under `date` (the rule's name for it). Nothing is decided here; the rule builds the people,
 * keeps the bookings that take the day and reads the working day (emulator: `UnbookedLabourInputRulesTest`).
 */
class UnbookedLabourInputTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val labour = json("""{"id":"b1","operativeId":"o1","status":"Cancelled","timeSlot":"FULL DAY","dateMs":1797206400000}""")
    private val manager = json("""{"id":"m1","userId":"u2","timeSlot":"AM","dateMs":1797292800000}""")
    private val user = json("""{"id":"u1","email":"u1@example.test","permissions":{"operativeMode":true}}""")
    private val operative = json("""{"id":"o1","firstName":"Cara","email":"cara@example.test"}""")
    private val holiday = json("""{"id":"h1","userId":"u1","startDayKey":"2026-12-15","endDayKey":"2026-12-15","approved":false}""")
    private val detection = json("""{"includeWeekendsForUnbookedLabour":true,"excludedUserIdsFromUnbookedWarnings":["u9"],"weekendCoverage":null}""")
    private val policy = json("""{"standardDayStart":"07:30","standardDayEnd":"16:00"}""")
    private val scope = json("""{"kind":"all"}""")

    private fun built(scope: JsonObject? = this.scope) = UnbookedLabourInput.records(
        timeZone = "Europe/London",
        startDayKey = "2026-12-14",
        endDayKey = "2026-12-18",
        bookings = listOf(labour),
        managerSiteBookings = listOf(manager),
        operatives = listOf(operative),
        users = listOf(user),
        userIdAliases = json("""{"u-old":"u1"}"""),
        holidays = listOf(holiday),
        warningDetection = detection,
        payrollPolicy = policy,
        payrollPolicyState = JsonNull,
        scope = scope,
        bankHolidayDayKeys = listOf("2026-12-25"),
    )

    @Test fun everyRecordIsPassedAsItIsWithItsInstantAsDate() {
        val input = built()
        // A cancelled booking and unapproved leave are passed too: which count is the rule's.
        assertEquals(JsonArray(listOf(JsonObject(labour + ("date" to JsonPrimitive(1797206400000))))), input["bookings"])
        assertEquals(JsonArray(listOf(JsonObject(manager + ("date" to JsonPrimitive(1797292800000))))), input["managerSiteBookings"])
        assertEquals(JsonArray(listOf(user)), input["users"])
        assertEquals(JsonArray(listOf(operative)), input["operatives"])
        assertEquals(JsonArray(listOf(holiday)), input["holidays"])
        assertEquals(detection, input["warningDetection"])
        assertEquals(policy, input["payrollPolicy"])
        assertEquals(JsonNull, input["payrollPolicyState"])
        assertEquals(scope, input["scope"])
        assertEquals(json("""{"u-old":"u1"}"""), input["userIdAliases"])
        assertEquals(JsonArray(listOf(JsonPrimitive("2026-12-25"))), input["bankHolidayDayKeys"])
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
        assertEquals(JsonPrimitive("2026-12-14"), input["startDayKey"])
        assertEquals(JsonPrimitive("2026-12-18"), input["endDayKey"])
    }

    @Test fun onlyTheFieldsTheRuleReadsAreSent() {
        assertEquals(
            setOf(
                "timeZone", "startDayKey", "endDayKey", "bookings", "managerSiteBookings", "operatives", "users",
                "userIdAliases", "holidays", "warningDetection", "payrollPolicy", "payrollPolicyState", "scope",
                "bankHolidayDayKeys",
            ),
            built().keys,
        )
    }

    @Test fun noScopeIsNullAndARowWithoutAnInstantGetsANullDate() {
        assertEquals(JsonNull, built(scope = null)["scope"])
        assertEquals(JsonNull, UnbookedLabourInput.withDate(json("""{"id":"b2"}"""))["date"])
    }
}
