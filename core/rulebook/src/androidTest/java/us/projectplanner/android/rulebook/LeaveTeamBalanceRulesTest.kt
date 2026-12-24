package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A whole Team's balances at once (LeaveTeamBalanceRules.kt), from the real packed rulebook: every answer must be the one
 * the single wrapper gives for that person, in the order asked.
 */
@RunWith(AndroidJUnit4::class)
class LeaveTeamBalanceRulesTest {
    private val engine get() = TestEngine.engine

    /** A year's allowance, one with no allowance (off), and one starting in April. */
    private val inputs = listOf(
        """{"annualLeaveEnabled":true,"daysPerYear":25,"startMonth":1,"endMonth":12,"onDayKey":"2026-12-08","timeZone":"Europe/London","employment":{"employmentType":"paye"}}""",
        """{"annualLeaveEnabled":false,"onDayKey":"2026-12-08","timeZone":"Europe/London","employment":{"employmentType":"paye"}}""",
        """{"annualLeaveEnabled":true,"daysPerYear":20.5,"startMonth":4,"endMonth":3,"onDayKey":"2026-12-08","timeZone":"Europe/London","employment":{"employmentType":"paye"}}""",
    ).map(::objOf)

    private val leave = objsOf("""[{"id":"h1","userId":"a","startDayKey":"2026-12-10","endDayKey":"2026-12-10","status":"approved","timeSlot":"FULL DAY"}]""")

    @Test fun theBalancesAreTheSinglePersonsInOrder() = runTest {
        val asked = inputs.map { JsonObject(it + mapOf("bookings" to JsonArray(leave), "nonWorkingDayKeys" to JsonArray(emptyList()))) }
        val each = asked.map { answered(engine.annualLeaveBalance(it)) }
        assertEquals(each, engine.annualLeaveBalances(asked))
        assertEquals(3, each.distinct().size)
        assertEquals(emptyList<JsonObject>(), engine.annualLeaveBalances(emptyList()))
    }

    /** P676: `allowance` is what `remaining` is out of, this leave year's adjustments in it; 0 with no allowance. */
    @Test fun theAllowanceHasTheYearsAdjustments() = runTest {
        val added = mapOf(
            "bookings" to JsonArray(emptyList()), "nonWorkingDayKeys" to JsonArray(emptyList()),
            "adjustments" to JsonArray(objsOf("""[{"days":2,"yearKey":"2026-01-01"},{"days":5,"yearKey":"2025-01-01"}]""")),
        )
        suspend fun figures(input: JsonObject) = answered(engine.annualLeaveBalance(input)).let { b -> listOf("allowanceBeforeAdjustments", "adjustmentDays", "allowance").map { b[it]!!.jsonPrimitive.double } }
        assertEquals(listOf(25.0, 2.0, 27.0), figures(JsonObject(inputs[0] + added)))
        assertEquals("nothing adjusted", listOf(25.0, 0.0, 25.0), figures(JsonObject(inputs[0] + added + ("adjustments" to JsonArray(emptyList())))))
        assertEquals("no allowance", 0.0, figures(JsonObject(inputs[1] + added)).last(), 0.0)
    }

    @Test fun theBankHolidayYearsAreTheSinglePersons() = runTest {
        assertEquals(inputs.map { answered(engine.annualLeaveBankHolidayRange(it)) }, engine.annualLeaveBankHolidayRanges(inputs))
    }

    @Test fun theEmploymentsAreTheSinglePersons() = runTest {
        val asked = listOf(
            """{"person":{"employmentType":"paye"},"payProfile":null,"privatePay":true,"payProfileRead":true}""",
            """{"person":{},"payProfile":null,"privatePay":true,"payProfileRead":false}""",
        ).map(::objOf)
        assertEquals(asked.map { answered(engine.annualLeaveEmploymentInput(it)).value ?: JsonNull }, engine.annualLeaveEmploymentInputs(asked))
    }

    @Test fun whoMaySeeEachPersonsAdjustments() = runTest {
        val lead = objOf("""{"id":"lead","permissions":{"manager":true},"role":"manager"}""")
        val mine = objOf("""{"id":"a","lineManagerUserId":"lead","role":"operative"}""")
        val other = objOf("""{"id":"b","lineManagerUserId":"someone","role":"operative"}""")
        val roster = listOf(lead, mine, other)
        val each = listOf(mine, other).map { answered(engine.canViewAnnualLeaveAdjustments(lead, it, roster)) }
        assertEquals(each, engine.canViewAnnualLeaveAdjustmentsEach(lead, listOf(mine, other), roster))
    }

    @Test fun whosePayRecordIsRead() = runTest {
        val people = listOf("""{"id":"a","formerUserIds":["a-invite"]}""", """{"id":"b"}""").map(::objOf)
        val each = people.map { answered(engine.personPayProfileIds(it)) }
        assertEquals(each, engine.personPayProfileIdsEach(people))
        assertEquals(listOf("a", "a-invite"), each[0])
    }

    @Test fun theOperativesRowOfEachAccount() = runTest {
        val operatives = objsOf("""[{"id":"OP-9","email":"SAM@x.test"},{"id":"u7","email":""}]""")
        val accounts = listOf("""{"id":"u1","email":"sam@x.test"}""", """{"id":"U7","email":null}""", """{"id":"u8","email":"kim@x.test"}""").map(::objOf)
        assertEquals(listOf("OP-9", "u7", null), engine.leaveOperativeRowIdsForAccounts(accounts, operatives))
    }

    @Test fun theDaysInFigures() = runTest {
        val days = listOf(25.0, 2.5, -2.0, 0.0)
        assertEquals(days.map { answered(engine.leaveAllowanceDaysText(it)) }, engine.leaveAllowanceDaysTexts(days))
    }
}
