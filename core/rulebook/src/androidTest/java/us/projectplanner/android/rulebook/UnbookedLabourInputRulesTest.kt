package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `unbookedLabourInputFromRecords` (WarningRowsRules.kt, rulebook 1.143.0) answers from the real packed rulebook, and
 * its answer feeds `unbookedLabourRows`. The contract has no `ruleCalls` case for it, so the expected values are what
 * node answered from the packed 1.143.0 script, and again from 1.148.0 with the same answers, for exactly this input
 * (23 Dec 2026; the script was called through `vm`, not opened).
 *
 * The records: Ada (operative mode) booked on Monday under her old same-email id (`userIdAliases`), on leave
 * Wednesday; Bob (manager) with a manager booking Monday, a cancelled labour booking Tuesday and one outside the
 * window; Tuesday a bank holiday. Booking `date`s are epoch ms and ISO-8601, as the rule accepts both.
 */
@RunWith(AndroidJUnit4::class)
class UnbookedLabourInputRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val records = json(
        """{"timeZone":"Europe/London","startDayKey":"2026-12-14","endDayKey":"2026-12-16","users":[{"id":"u-ada","email":"ada@x.test","firstName":"Ada","surname":"Booked","role":"operative","isActive":true,"passwordSet":true,"status":null,"isSuperAdmin":false,"formerUserIds":[],"permissions":{"operativeMode":true,"manager":false,"adminAccess":false}},{"id":"u-bob","email":"bob@x.test","firstName":"Bob","surname":"Free","role":"manager","isActive":true,"passwordSet":true,"status":null,"isSuperAdmin":false,"formerUserIds":[],"permissions":{"operativeMode":false,"manager":true,"adminAccess":false}}],"userIdAliases":{"u-ada-old":"u-ada"},"operatives":[{"id":"op1","firstName":"Ada","lastName":"Booked","email":"ada@x.test","isActive":true,"qualifications":[],"qualificationCertificateURLs":{},"qualificationExpiryDates":{}}],"bookings":[{"id":"b1","operativeId":"u-ada-old","date":1797206400000,"status":"Confirmed","timeSlot":"FULL DAY"},{"id":"b2","operativeId":"u-bob","date":1797292800000,"status":"Cancelled","timeSlot":"FULL DAY"},{"id":"b3","operativeId":"u-bob","date":1797638400000,"status":"Confirmed","timeSlot":"FULL DAY"}],"managerSiteBookings":[{"id":"m1","userId":"u-bob","date":"2026-12-14T00:00:00.000Z","timeSlot":"FULL DAY"}],"holidays":[{"id":"h1","userId":"u-ada","operativeId":null,"startDayKey":"2026-12-16","endDayKey":"2026-12-16","timeSlot":"FULL DAY","status":"approved","approved":true}],"warningDetection":{"includeWeekendsForUnbookedLabour":false,"excludedUserIdsFromUnbookedWarnings":[],"weekendCoverage":null},"payrollPolicy":{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5},"payrollPolicyState":null,"scope":null,"bankHolidayDayKeys":["2026-12-15"]}""",
    )

    @Test fun theRecordsBecomeTheRulesInput() = runTest {
        // The rule folds Ada's old id into her person, drops the cancelled booking and the one outside the window, keeps
        // only approved leave, and reads the working day from the payroll policy.
        val built = engine.unbookedLabourInputFromRecords(records)
        assertNotNull(built)
        assertEquals(
            CanonicalJson.write(json("""{"startDayKey":"2026-12-14","endDayKey":"2026-12-16","scope":null,"timeZone":"Europe/London","includeWeekends":false,"excludedUserIds":[],"bankHolidayDayKeys":["2026-12-15"],"standardPaidHours":8,"standardDayStart":"07:30","standardDayEnd":"16:00","breakWindowStart":"12:00","breakWindowEnd":"12:30","payrollPolicy":{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5},"weekendCoverage":null,"people":[{"id":"u-ada","email":"ada@x.test","name":"Ada Booked","isActive":true,"passwordSet":true,"status":null,"isOperativeMode":true,"isManager":false,"isAdmin":false,"isSuperAdmin":false,"formerIds":["u-ada-old"],"ghost":false},{"id":"u-bob","email":"bob@x.test","name":"Bob Free","isActive":true,"passwordSet":true,"status":null,"isOperativeMode":false,"isManager":true,"isAdmin":false,"isSuperAdmin":false,"formerIds":[],"ghost":false}],"operatives":[{"id":"op1","email":"ada@x.test","name":"Ada Booked","isActive":true,"isPlaceholder":false,"profileWeight":0}],"bookings":[{"personId":"u-ada-old","dayKey":"2026-12-14","kind":"operative","timeSlot":"FULL DAY"},{"personId":"u-bob","dayKey":"2026-12-14","kind":"manager","timeSlot":"FULL DAY"}],"holidays":[{"id":"h1","userId":"u-ada","operativeId":null,"startDayKey":"2026-12-16","endDayKey":"2026-12-16","timeSlot":"FULL DAY","approved":true}]}""")),
            CanonicalJson.write(built),
        )
    }

    @Test fun itsAnswerIsWhatUnbookedLabourRowsReads() = runTest {
        // Monday: both booked. Tuesday: a bank holiday. Wednesday: Ada on leave, Bob unbooked.
        val rows = engine.unbookedLabourRows(engine.unbookedLabourInputFromRecords(records)!!)
        assertEquals(CanonicalJson.write(Json.parseToJsonElement("""[{"id":"unbooked-2026-12-16-u-bob","operativeId":"u-bob","operativeName":"Bob Free","userId":"u-bob","personKey":"u-bob","dayKey":"2026-12-16","missingHours":8,"message":"Bob Free is missing 8h on Wednesday 16 December.","severity":"high"}]""")), CanonicalJson.write(rows?.let(::JsonArray)))
    }

    @Test fun withoutTheBankHolidayTuesdayIsUnbookedForBoth() = runTest {
        val noBankHoliday = JsonObject(records + ("bankHolidayDayKeys" to JsonArray(emptyList())))
        val rows = engine.unbookedLabourRows(engine.unbookedLabourInputFromRecords(noBankHoliday)!!)
        assertEquals(CanonicalJson.write(Json.parseToJsonElement("""[{"id":"unbooked-2026-12-15-u-ada","operativeId":"op1","operativeName":"Ada Booked","userId":"u-ada","personKey":"u-ada","dayKey":"2026-12-15","missingHours":8,"message":"Ada Booked is missing 8h on Tuesday 15 December.","severity":"high"},{"id":"unbooked-2026-12-15-u-bob","operativeId":"u-bob","operativeName":"Bob Free","userId":"u-bob","personKey":"u-bob","dayKey":"2026-12-15","missingHours":8,"message":"Bob Free is missing 8h on Tuesday 15 December.","severity":"high"},{"id":"unbooked-2026-12-16-u-bob","operativeId":"u-bob","operativeName":"Bob Free","userId":"u-bob","personKey":"u-bob","dayKey":"2026-12-16","missingHours":8,"message":"Bob Free is missing 8h on Wednesday 16 December.","severity":"high"}]""")), CanonicalJson.write(rows?.let(::JsonArray)))
    }

    @Test fun aJobScopedViewerWithoutUnbookedLabourGetsNoRows() = runTest {
        val scope = json("""{"kind":"jobs","jobIds":["j1"],"personIds":[],"personEmails":[],"unbookedLabour":false}""")
        val rows = engine.unbookedLabourRows(engine.unbookedLabourInputFromRecords(JsonObject(records + ("scope" to scope)))!!)
        assertEquals(emptyList<JsonObject>(), rows)
    }

    @Test fun anInputTheRuleCannotReadIsNoAnswer() = runTest {
        // Not an object: the bridge gives no answer, never an empty list.
        assertEquals(null, engine.unbookedLabourInputFromRecords(JsonObject(mapOf("bookings" to JsonPrimitive("x")))))
    }
}
