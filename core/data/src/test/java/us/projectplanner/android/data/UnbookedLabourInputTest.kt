package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** [UnbookedLabourInput]: the `unbookedLabourRows` input in iOS's shape (`CanonicalUnbookedLabourInput`), nothing decided. */
class UnbookedLabourInputTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val detection = json(
        """{"detectClashes":true,"clashLookaheadMode":"endOfWorkingWeek","clashLookaheadDays":7,"includeWeekendsForUnbookedLabour":true,
            "excludedUserIdsFromUnbookedWarnings":["u9"],"weekendCoverage":{"saturday":{"enabled":true,"start":"08:00","end":"13:00"}}}""",
    )
    private val policy = json("""{"standardDayStart":"07:30","standardDayEnd":"16:00","breakWindowStart":"12:00","breakWindowEnd":"12:30","standardPaidHours":8}""")
    private val person = json("""{"id":"u1","email":"u1@example.test","name":"Ada Lovelace","isActive":true,"passwordSet":true,"isOperativeMode":true,"isManager":false,"isAdmin":false,"isSuperAdmin":false}""")
    private val roster = json("""{"id":"o1","email":"cara@example.test","name":"Cara Roster","isActive":true,"isPlaceholder":false,"profileWeight":2}""")
    private val holiday = json("""{"id":"h1","userId":"u1","operativeId":null,"startDayKey":"2026-12-15","endDayKey":"2026-12-15","timeSlot":"FULL DAY","approved":true}""")
    private val labour = json("""{"id":"b1","operativeId":"o1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"12:00","status":"confirmed","dateMs":1797206400000}""")
    private val manager = json("""{"id":"m1","userId":"u2","dayKey":"2026-12-14","timeSlot":"AM","locationType":"office"}""")
    private val scope = json("""{"kind":"jobs","jobIds":["j1"],"personIds":[],"personEmails":[],"unbookedLabour":true}""")

    private fun built(state: kotlinx.serialization.json.JsonElement = JsonNull, scope: JsonObject? = this.scope) = UnbookedLabourInput.build(
        timeZone = "Europe/London",
        startDayKey = "2026-12-14",
        endDayKey = "2026-12-20",
        detection = detection,
        policy = policy,
        policyState = state,
        standardPaidHours = 8.0,
        people = listOf(person),
        operatives = listOf(roster),
        labourBookings = listOf(labour),
        managerBookings = listOf(manager),
        holidays = listOf(holiday),
        scope = scope,
        bankHolidayDayKeys = listOf("2026-12-25"),
    )

    @Test fun everyFieldIosSendsIsThere() {
        assertEquals(
            setOf(
                "timeZone", "startDayKey", "endDayKey", "includeWeekends", "excludedUserIds", "standardPaidHours",
                "standardDayStart", "standardDayEnd", "breakWindowStart", "breakWindowEnd", "people", "operatives",
                "bookings", "holidays", "scope", "payrollPolicy", "weekendCoverage", "bankHolidayDayKeys",
            ),
            built().keys,
        )
    }

    @Test fun theZoneAndDaysAreAsGiven() {
        val input = built()
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
        assertEquals(JsonPrimitive("2026-12-14"), input["startDayKey"])
        assertEquals(JsonPrimitive("2026-12-20"), input["endDayKey"])
        assertEquals(JsonArray(listOf(JsonPrimitive("2026-12-25"))), input["bankHolidayDayKeys"])
    }

    @Test fun theWarningSettingsAreTheParsedOnes() {
        val input = built()
        assertEquals(JsonPrimitive(true), input["includeWeekends"])
        assertEquals(JsonArray(listOf(JsonPrimitive("u9"))), input["excludedUserIds"])
        assertEquals(detection["weekendCoverage"], input["weekendCoverage"])
    }

    @Test fun theWorkingDayIsThePolicysOwnClocks() {
        val input = built()
        assertEquals(JsonPrimitive(8.0), input["standardPaidHours"])
        assertEquals(JsonPrimitive("07:30"), input["standardDayStart"])
        assertEquals(JsonPrimitive("16:00"), input["standardDayEnd"])
        assertEquals(JsonPrimitive("12:00"), input["breakWindowStart"])
        assertEquals(JsonPrimitive("12:30"), input["breakWindowEnd"])
    }

    @Test fun theWorkingHoursStateIsPassedAsItIs() {
        assertEquals(JsonNull, built()["payrollPolicy"])
        val state = json("""{"current":{"standardDayStart":"08:00"},"history":[]}""")
        assertEquals(state, built(state)["payrollPolicy"])
    }

    @Test fun peopleRosterAndLeaveArePassedThroughUntouched() {
        val input = built()
        assertEquals(JsonArray(listOf(person)), input["people"])
        assertEquals(JsonArray(listOf(roster)), input["operatives"])
        assertEquals(JsonArray(listOf(holiday)), input["holidays"])
    }

    @Test fun bookingsAreTheRulesLabourBookings() {
        assertEquals(
            JsonArray(listOf(
                json("""{"personId":"o1","dayKey":"2026-12-14","kind":"operative","timeSlot":"CUSTOM_HOURS","workStart":"08:00","workEnd":"12:00"}"""),
                json("""{"personId":"u2","dayKey":"2026-12-14","kind":"manager","timeSlot":"AM","workStart":null,"workEnd":null}"""),
            )),
            built()["bookings"],
        )
    }

    @Test fun aBookingWithNoPersonIsLeftForTheRuleToSkip() {
        val row = UnbookedLabourInput.booking(json("""{"id":"b2","dayKey":"2026-12-14"}"""), "operativeId", "operative")
        assertEquals(JsonNull, row["personId"])
        assertEquals(JsonPrimitive("2026-12-14"), row["dayKey"])
    }

    @Test fun noScopeIsEverything() {
        assertEquals(scope, built()["scope"])
        assertEquals(JsonNull, built(scope = null)["scope"])
    }
}
