package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * My Profile's "Your figures" wrappers (MyProfileRules.kt, RULEBOOK 1.35.0 §12) answer from the real packed rulebook.
 * iOS twins: `CanonicalBusinessEngine.myProfileSummary`, `myProfileBankHolidayRange`, `formatOverviewHours` (also behind
 * `formatOverviewHoursEach`; iOS has no batch form).
 */
@RunWith(AndroidJUnit4::class)
class MyProfileRulesTest {
    private val engine get() = TestEngine.engine

    /** Wednesday 9 Dec 2026, 09:00 in London. */
    private val wednesday = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()

    /**
     * Ann (u1, operative op1 on her email) with two line managers, two leave records and an adjustment, four tasks of
     * hers and one of Bob's, a labour booking this week and one next week, and a morning manager booking: the shape iOS
     * `MyProfileSummaryInput.build` passes.
     */
    private fun sample(nowMs: Long = wednesday, timeZone: String = "Europe/London"): JsonObject {
        val base = Json.parseToJsonElement(SAMPLE).jsonObject
        return JsonObject(base + mapOf("nowMs" to JsonPrimitive(nowMs), "timeZone" to JsonPrimitive(timeZone)))
    }

    private fun JsonObject.withUser(vararg fields: Pair<String, Any>): JsonObject {
        val user = getValue("user").jsonObject + fields.associate { (k, v) ->
            k to when (v) {
                is Boolean -> JsonPrimitive(v)
                is List<*> -> JsonArray(v.map { JsonPrimitive(it as String) })
                else -> error("unsupported $v")
            }
        }
        return JsonObject(this + ("user" to JsonObject(user)))
    }

    @Test fun theFiveFiguresComeFromTheRulebook() = runTest {
        val summary = engine.myProfileSummary(sample())!!
        assertEquals("2026-12-09", summary.dayKey)
        // 25 days + 1 adjustment − 2 taken − 1 awaiting approval (Q4: "after").
        assertEquals(true, summary.leave.hasAllowance)
        assertEquals(23.0, summary.leave.remaining!!, 0.0)
        assertEquals(2.0, summary.leave.taken, 0.0)
        assertEquals(1.0, summary.leave.pending, 0.0)
        assertEquals(2.0, summary.leave.usedThisYear, 0.0)
        assertEquals("2026-01-01", summary.leave.startDayKey)
        assertEquals("2026-12-31", summary.leave.endDayKey)
        // Monday–Sunday: the full day on Tuesday (8h) and the morning on Thursday (4h); next Monday's booking and Bob's don't count.
        assertEquals("2026-12-07", summary.weekStartDayKey)
        assertEquals("2026-12-13", summary.weekEndDayKey)
        assertEquals(12.0, summary.hoursThisWeek, 0.0)
        // Ann's open tasks, the undated one included; one overdue, one due this week.
        assertEquals(3, summary.openTasks)
        assertEquals(1, summary.overdueTasks)
        assertEquals(1, summary.tasksDueThisWeek)
        // Her own operatives row only: CSCS expired, IPAF expiring soon (Bob's CSCS is not hers).
        assertEquals(1, summary.qualificationsExpired)
        assertEquals(1, summary.qualificationsExpiringSoon)
        assertEquals(2, summary.qualificationsTotal)
        // Every line manager by name (owner Q5); the label is the rulebook's own.
        assertEquals("Mark Jones +1 more", summary.lineManagerLabel)
        assertEquals(
            listOf(MyProfileSummary.LineManager("m1", "Mark Jones", true), MyProfileSummary.LineManager("m2", "Zoe Hart", true)),
            summary.lineManagers,
        )
    }

    @Test fun noLineManagerAndNoAllowanceAreTheRulebooksWords() = runTest {
        val summary = engine.myProfileSummary(
            sample().withUser("hasNoLineManager" to true, "assignedManagerUserIds" to emptyList<String>(), "annualLeaveEnabled" to false),
        )!!
        assertEquals("No line manager", summary.lineManagerLabel)
        assertEquals(emptyList<MyProfileSummary.LineManager>(), summary.lineManagers)
        assertEquals(false, summary.leave.hasAllowance)
        assertNull("no allowance: nothing left to count", summary.leave.remaining)
        assertEquals(2.0, summary.leave.usedThisYear, 0.0)
    }

    @Test fun theWeekIsTheOrganisationsWeek() = runTest {
        // 23:30 on Sunday 13 Dec in London is already Monday 14 Dec in Auckland: a new week there.
        val summary = engine.myProfileSummary(sample(Instant.parse("2026-12-13T23:30:00Z").toEpochMilli(), "Pacific/Auckland"))!!
        assertEquals("2026-12-14", summary.dayKey)
        assertEquals("2026-12-14", summary.weekStartDayKey)
        assertEquals("2026-12-20", summary.weekEndDayKey)
        assertEquals(8.0, summary.hoursThisWeek, 0.0)
        assertEquals(2, summary.overdueTasks)
        assertEquals(0, summary.tasksDueThisWeek)
    }

    @Test fun theBankHolidayRangeCoversLastLeaveYearToo() = runTest {
        val input = sample()
        val range = engine.myProfileBankHolidayRange(JsonObject(mapOf(
            "nowMs" to input.getValue("nowMs"),
            "timeZone" to input.getValue("timeZone"),
            "user" to input.getValue("user"),
            "leaveDefaults" to input.getValue("leaveDefaults"),
        )))
        assertEquals(MyProfileBankHolidayRange("2025-01-01", "2026-12-31", listOf(2025, 2026)), range)
    }

    @Test fun hoursAreWrittenAsDailyOverviewWritesThem() = runTest {
        assertEquals("16.5", engine.formatOverviewHours(16.5))
        assertEquals("8", engine.formatOverviewHours(8.0))
        assertEquals("7.33", engine.formatOverviewHours(7.333333))
        assertEquals("0", engine.formatOverviewHours(0.0))
        // Half a hundredth goes up; 1.005 is just under one, so it does not.
        assertEquals(listOf("22.13", "22.14", "1"), listOf(22.125, 22.135, 1.005).map { engine.formatOverviewHours(it) })
    }

    /** `formatOverviewHoursEach`: the same texts in one trip, in the order asked (node: "16.5", "8", "7.33", "0", "1.88"). */
    @Test fun manyHoursAreWrittenInOneTripAsOneByOne() = runTest {
        val hours = listOf(16.5, 8.0, 7.333333, 0.0, 1.875)
        assertEquals(listOf("16.5", "8", "7.33", "0", "1.88"), engine.formatOverviewHoursEach(hours))
        assertEquals(hours.map { engine.formatOverviewHours(it) }, engine.formatOverviewHoursEach(hours))
        assertEquals(emptyList<String>(), engine.formatOverviewHoursEach(emptyList()))
    }

    @Test fun anAnswerMissingAFigureIsNoAnswer() {
        assertNull(parseMyProfileSummary(JsonObject(mapOf("dayKey" to JsonPrimitive("2026-12-09")))))
    }

    private companion object {
        val SAMPLE = """
            {"viewer":{"id":"u1","email":"ann@test.example"},
             "user":{"id":"u1","email":"ann@test.example","formerUserIds":[],"sameEmailUserIds":[],"annualLeaveEnabled":true,
               "annualLeaveDaysPerYear":25,"annualLeaveYearStartMonth":1,"annualLeaveYearEndMonth":12,"annualLeaveCarriesOver":false,
               "assignedManagerUserIds":["m1","m2"],"hasNoLineManager":false,"isActive":true,"employmentType":"paye"},
             "roster":[{"id":"u1","email":"ann@test.example","firstName":"Ann","surname":"Smith","isActive":true,"passwordSet":true},
               {"id":"m1","email":"mark@test.example","firstName":"Mark","surname":"Jones","isActive":true,"passwordSet":true},
               {"id":"m2","email":"zoe@test.example","firstName":"Zoe","surname":"Hart","isActive":true,"passwordSet":true}],
             "operatives":[{"id":"op1","email":"ann@test.example","isActive":true,"name":"Ann Smith","expiries":[
                 {"qualificationId":"q1","name":"CSCS","expiryIso":"2026-11-01T00:00:00.000Z"},
                 {"qualificationId":"q2","name":"IPAF","expiryIso":"2026-12-20T00:00:00.000Z"},
                 {"qualificationId":"q3","name":"SMSTS","expiryIso":"2028-12-20T00:00:00.000Z"}]},
               {"id":"op2","email":"bob@test.example","isActive":true,"name":"Bob","expiries":[
                 {"qualificationId":"q1","name":"CSCS","expiryIso":"2026-11-01T00:00:00.000Z"}]}],
             "managers":[{"id":"m1","email":"mark@test.example"}],
             "leaveDefaults":{"daysPerYear":25,"startMonth":1,"endMonth":12,"carriesOver":false,"maxCarryOverDays":null},
             "holidays":[{"id":"h1","userId":"u1","startDayKey":"2026-12-01","endDayKey":"2026-12-02","timeSlot":"FULL DAY","status":"approved"},
               {"id":"h2","userId":"u1","startDayKey":"2026-12-21","endDayKey":"2026-12-21","timeSlot":"FULL DAY","status":"pending"},
               {"id":"h3","userId":"zz","startDayKey":"2026-12-03","endDayKey":"2026-12-03","timeSlot":"FULL DAY","status":"approved"}],
             "nonWorkingDayKeys":["2026-12-25","2026-12-28"],
             "leaveAdjustments":[{"days":1,"yearKey":"2026-01-01"}],
             "leaveEmployment":{"employmentType":"paye"},
             "tasks":[{"status":"todo","dueDate":1796083200000,"assignedOperativeIds":["op1"]},
               {"status":"todo","dueDate":1797000000000,"assignedOperativeIds":["op1"]},
               {"status":"completed","dueDate":null,"assignedOperativeIds":["op1"]},
               {"status":"todo","dueDate":null,"assignedOperativeIds":["op1"]},
               {"status":"todo","dueDate":null,"assignedOperativeIds":["op2"]}],
             "bookings":[{"operativeId":"op1","dayKey":"2026-12-08","status":"confirmed","timeSlot":"FULL DAY","workStartTime":null,"workEndTime":null,"isBreakRemoved":false},
               {"operativeId":"op1","dayKey":"2026-12-14","status":"confirmed","timeSlot":"FULL DAY","workStartTime":null,"workEndTime":null,"isBreakRemoved":false},
               {"operativeId":"op2","dayKey":"2026-12-08","status":"confirmed","timeSlot":"FULL DAY","workStartTime":null,"workEndTime":null,"isBreakRemoved":false}],
             "managerSiteBookings":[{"userId":"u1","dayKey":"2026-12-10","timeSlot":"AM","workStartTime":null,"workEndTime":null,"isBreakRemoved":false}],
             "policyState":{}}
        """.trimIndent()
    }
}
