package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The unbooked-labour and annual-leave row wrappers (WarningRowsRules.kt) answer from the real packed rulebook (1.122.2)
 * for inputs shaped as iOS sends them (`CanonicalUnbookedLabourInput`, `CanonicalLeaveCoverageInput`). The expected
 * values are what node answered for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class WarningRowsRulesTest {
    private val engine get() = TestEngine.engine
    private fun <T> answered(value: T?): T = value ?: throw AssertionError("no answer")
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** Ada (operative mode, nothing booked Monday, leave Tuesday), Bob (manager, AM only Monday), Cara (roster only, booked). */
    private val unbooked = json(
        """
        {"timeZone":"Europe/London","startDayKey":"2026-12-14","endDayKey":"2026-12-15","includeWeekends":false,"excludedUserIds":[],
         "standardPaidHours":8,"saturdayCountsAsHours":0,"sundayCountsAsHours":0,
         "standardDayStart":"07:30","standardDayEnd":"16:00","breakWindowStart":"12:00","breakWindowEnd":"12:30",
         "people":[
          {"id":"u1","email":"u1@example.test","name":"Ada Lovelace","isActive":true,"passwordSet":true,"isOperativeMode":true,"isManager":false,"isAdmin":false,"isSuperAdmin":false},
          {"id":"u2","email":"u2@example.test","name":"Bob Builder","isActive":true,"passwordSet":true,"isOperativeMode":false,"isManager":true,"isAdmin":false,"isSuperAdmin":false},
          {"id":"u3","email":"u3@example.test","name":"Pending Pat","isActive":true,"passwordSet":false,"isOperativeMode":true,"isManager":false,"isAdmin":false,"isSuperAdmin":false,"status":"pending"}],
         "operatives":[
          {"id":"o1","email":"cara@example.test","name":"Cara Roster","isActive":true,"isPlaceholder":false,"profileWeight":0},
          {"id":"o2","email":"","name":"Placeholder Row","isActive":true,"isPlaceholder":true,"profileWeight":0}],
         "bookings":[
          {"personId":"u2","dayKey":"2026-12-14","kind":"manager","timeSlot":"AM"},
          {"personId":"o1","dayKey":"2026-12-14","kind":"operative","timeSlot":"FULL DAY"},
          {"personId":"o1","dayKey":"2026-12-15","kind":"operative","timeSlot":"FULL DAY"},
          {"personId":"u2","dayKey":"2026-12-15","kind":"manager","timeSlot":"FULL DAY"}],
         "holidays":[{"userId":"u1","operativeId":"","startDayKey":"2026-12-15","endDayKey":"2026-12-15","approved":true}],
         "bankHolidayDayKeys":null}
        """,
    )

    private val ada = json(
        """{"id":"unbooked-2026-12-14-u1","operativeId":"u1","operativeName":"Ada Lovelace","userId":"u1","personKey":"u1","dayKey":"2026-12-14","missingHours":8,"message":"Ada Lovelace is missing 8h on Monday 14 December.","severity":"high"}""",
    )
    private val bob = json(
        """{"id":"unbooked-2026-12-14-u2","operativeId":"u2","operativeName":"Bob Builder","userId":"u2","personKey":"u2","dayKey":"2026-12-14","missingHours":3.5,"message":"Bob Builder is missing 3.5h on Monday 14 December.","severity":"high"}""",
    )

    @Test fun peopleShortOfTheirDayAreListedWithTheRulebooksWords() = runTest {
        // Leave covers Ada on Tuesday; a pending invitee and a placeholder roster row are never unbooked.
        assertEquals(listOf(ada, bob), answered(engine.unbookedLabourRows(unbooked)))
    }

    @Test fun anExcludedPersonIsLeftOut() = runTest {
        val input = JsonObject(unbooked + ("excludedUserIds" to JsonArray(listOf(JsonPrimitive("u1")))))
        assertEquals(listOf(bob), answered(engine.unbookedLabourRows(input)))
    }

    @Test fun nobodyIsUnbookedOnABankHoliday() = runTest {
        val input = JsonObject(unbooked + ("bankHolidayDayKeys" to JsonArray(listOf(JsonPrimitive("2026-12-14")))))
        assertEquals(emptyList<JsonObject>(), answered(engine.unbookedLabourRows(input)))
    }

    @Test fun aJobsScopeWithoutUnbookedLabourSeesNoRows() = runTest {
        val scope = json("""{"kind":"jobs","jobIds":[],"personIds":[],"personEmails":[],"unbookedLabour":false}""")
        assertEquals(emptyList<JsonObject>(), answered(engine.unbookedLabourRows(JsonObject(unbooked + ("scope" to scope)))))
    }

    /**
     * The bookings given to `unbookedLabourRows` are only those `bookingOccupiesDay` keeps (web
     * `unbookedLabourWarnings.ts`, iOS `isActiveStatus`): the rule's `LabourBooking` has no status, so a cancelled
     * booking passed in would hide the person.
     */
    @Test fun onlyBookingsThatOccupyTheDayCount() = runTest {
        assertEquals(true, answered(engine.bookingOccupiesDay(JsonPrimitive("confirmed"))))
        assertEquals(false, answered(engine.bookingOccupiesDay(JsonPrimitive("cancelled"))))
    }

    @Test fun theScanCoversTheWorkingWeekAndRunsToSundayWithWeekends() = runTest {
        val week = answered(engine.unbookedScanDays(json(
            """{"referenceIso":"2026-12-16T10:00:00.000Z","timeZone":"Europe/London","clashLookaheadMode":"endOfWorkingWeek","includeWeekendsForUnbookedLabour":false}""",
        )))
        assertEquals(
            json("""{"startDayKey":"2026-12-14","endDayKey":"2026-12-18","dayKeys":["2026-12-14","2026-12-15","2026-12-16","2026-12-17","2026-12-18"]}"""),
            week,
        )
        val weekends = answered(engine.unbookedScanDays(json(
            """{"referenceIso":"2026-12-16T10:00:00.000Z","timeZone":"Europe/London","clashLookaheadMode":"endOfWorkingWeek","includeWeekendsForUnbookedLabour":true,"bankHolidayDayKeys":["2026-12-18"]}""",
        )))
        assertEquals(
            json("""{"startDayKey":"2026-12-14","endDayKey":"2026-12-20","dayKeys":["2026-12-14","2026-12-15","2026-12-16","2026-12-17","2026-12-19","2026-12-20"]}"""),
            weekends,
        )
    }

    @Test fun aLeaveRecordBecomesTheScansHoliday() = runTest {
        val record = json(
            """{"id":"h1","userId":"u1","operativeId":null,"startDayKey":"2026-12-15","endDayKey":"2026-12-16","timeSlot":"FULL DAY","approved":true,"status":"approved","reason":"x"}""",
        )
        assertEquals(
            json("""{"id":"h1","userId":"u1","operativeId":null,"startDayKey":"2026-12-15","endDayKey":"2026-12-16","timeSlot":"FULL DAY","approved":true}"""),
            answered(engine.labourHolidayInput(record)),
        )
    }

    private val leave = json(
        """
        {"timeZone":"Europe/London","startDayKey":"2026-12-14","endDayKey":"2026-12-15",
         "day":{"standardDayStart":"07:30","standardDayEnd":"16:00","breakWindowStart":"12:00","breakWindowEnd":"12:30"},
         "includeWeekends":false,"excludedUserIds":[],
         "people":[{"personKey":"u1","name":"Ada Lovelace","userId":"u1","operativeIds":["o1"]}],
         "leave":[
          {"id":"h1","userId":"u1","operativeId":null,"startDayKey":"2026-12-14","endDayKey":"2026-12-14","timeSlot":"AM","approved":true},
          {"id":"h2","userId":"u1","operativeId":null,"startDayKey":"2026-12-15","endDayKey":"2026-12-15","timeSlot":"FULL DAY","approved":true},
          {"id":"h3","userId":"u1","operativeId":null,"startDayKey":"2026-12-15","endDayKey":"2026-12-15","timeSlot":"PM","approved":false}],
         "bookings":[{"id":"b1","personId":"o1","kind":"operative","dayKey":"2026-12-15","timeSlot":"FULL DAY","label":"J100 High Street"}],
         "bankHolidayDayKeys":null}
        """,
    )

    private val halfDay = json(
        """{"id":"leave-cover-2026-12-14-u1-h1","kind":"leave_cover","personKey":"u1","personName":"Ada Lovelace","userId":"u1","operativeId":"o1","dayKey":"2026-12-14","leaveId":"h1","leaveSlot":"AM","leaveLabel":"AM","leaveWindow":{"start":450,"end":705},"clashes":[],"workingWindow":{"start":705,"end":960},"missing":[{"start":705,"end":720},{"start":750,"end":960}],"missingHours":3.75,"bookedHours":0,"severity":"medium","title":"Half-day unbooked","message":"Ada Lovelace has AM annual leave on Monday 14 December but is not booked for the PM (11:45–16:00, 3.75 hours)."}""",
    )
    private val clash = json(
        """{"id":"leave-clash-2026-12-15-u1-h2","kind":"leave_clash","personKey":"u1","personName":"Ada Lovelace","userId":"u1","operativeId":"o1","dayKey":"2026-12-15","leaveId":"h2","leaveSlot":"FULL_DAY","leaveLabel":"Full day","leaveWindow":{"start":450,"end":960},"clashes":[{"bookingId":"b1","kind":"operative","label":"J100 High Street","start":450,"end":960,"overlapStart":450,"overlapEnd":960}],"workingWindow":null,"missing":[],"missingHours":0,"bookedHours":8.5,"severity":"high","title":"Booked during annual leave","message":"Ada Lovelace is booked J100 High Street 07:30–16:00 on Tuesday 15 December while on full-day annual leave."}""",
    )

    @Test fun approvedLeaveGivesHalfDayAndClashRows() = runTest {
        // The unapproved PM request gives no row.
        assertEquals(listOf(halfDay, clash), answered(engine.leaveCoverageRows(leave)))
    }

    @Test fun aHalfDayOnABankHolidayIsNotUnbooked() = runTest {
        val input = JsonObject(leave + ("bankHolidayDayKeys" to JsonArray(listOf(JsonPrimitive("2026-12-14")))))
        assertEquals(listOf(clash), answered(engine.leaveCoverageRows(input)))
    }

    @Test fun noLeaveNoRows() = runTest {
        assertEquals(emptyList<JsonObject>(), answered(engine.leaveCoverageRows(JsonObject(leave + ("leave" to JsonArray(emptyList()))))))
    }
}
