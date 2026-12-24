package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The leave entitlement editor's rules (LeaveEntitlementRules.kt, parity A64) against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class LeaveEntitlementRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun pickingOneMonthGivesTheTwelveMonthYear() = runTest {
        assertEquals(LeaveYearMonths(4, 3), engine.leaveYearFrom(4))
        assertEquals(LeaveYearMonths(1, 12), engine.leaveYearFrom(1))
        assertEquals(LeaveYearMonths(4, 3), engine.leaveYearTo(3))
        assertEquals(LeaveYearMonths(1, 12), engine.leaveYearTo(12))
        for (month in 1..12) assertEquals(null, answered(engine.validateLeaveYearMonths(engine.leaveYearFrom(month)!!.start, engine.leaveYearFrom(month)!!.end)).value)
    }

    /** Edit user asks with 0 as the answer for "no figure", which no allowance can be. */
    @Test fun typedDaysAreReadByTheRulebook() = runTest {
        val read = mapOf("22,5" to 22.5, " 28 " to 28.0, "400" to 366.0, "" to 0.0, "abc" to 0.0, "0" to 0.0, "-3" to 0.0)
        for ((typed, days) in read) assertEquals(typed, days, engine.addUserLeaveDays(typed, 0.0)!!, 0.0)
    }

    /** The five fields a save may change go through the profile builder; a cleared start date is taken off. */
    @Test fun theProfileBuilderTakesTheFiguresAndClearsTheStartDate() = runTest {
        val stored = objOf("""{"annualLeaveDaysPerYear":25,"employmentStartDate":"2026-05-11"}""")
        val next = objOf("""{"annualLeaveDaysPerYear":22.5,"annualLeaveYearStartMonth":4,"annualLeaveYearEndMonth":3,"annualLeaveCarriesOver":true}""")
        val write = answered(engine.userProfileWriteFields(stored, kotlinx.serialization.json.JsonObject(next + ("employmentStartDate" to JsonNull))))
        assertEquals(next, write["set"])
        assertEquals("[\"employmentStartDate\"]", write["remove"].toString())
        val set = answered(engine.userProfileWriteFields(objOf("{}"), objOf("""{"employmentStartDate":"2026-06-01"}""")))
        assertEquals(JsonPrimitive("2026-06-01"), (set["set"] as kotlinx.serialization.json.JsonObject)["employmentStartDate"])
    }
}
