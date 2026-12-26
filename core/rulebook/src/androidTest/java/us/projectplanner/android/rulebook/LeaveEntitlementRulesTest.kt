package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    /** 1.188.0 (point 136): 0 is allowed for a person, blank or words are the company's days, below 0 and over 365 are refused, never cut. */
    @Test fun typedDaysAreReadByTheRulebook() = runTest {
        val read = mapOf("22,5" to 22.5, " 28 " to 28.0, "365" to 365.0, "" to 25.0, "abc" to 25.0, "0" to 0.0)
        for ((typed, days) in read) assertEquals(typed, LeaveDaysCheck.Days(days), engine.addUserLeaveDaysCheck(typed, 25.0))
        val refused = LeaveDaysCheck.Refused(engine.textConstant("LEAVE_DAYS_PER_YEAR_MESSAGE")!!)
        for (typed in listOf("400", "366", "-3")) assertEquals(typed, refused, engine.addUserLeaveDaysCheck(typed, 25.0))
    }

    @Test fun typedDaysAreTheContracts() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.text("function") == "addUserLeaveDaysCheck" }
        assertEquals(9, samples.size)
        for (sample in samples) {
            val (typed, company) = sample.getValue("args").jsonArray
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                "${sample["name"]}",
                expected.text("message")?.let { LeaveDaysCheck.Refused(it) } ?: LeaveDaysCheck.Days(expected.getValue("days").jsonPrimitive.double),
                engine.addUserLeaveDaysCheck(typed.jsonPrimitive.content, company.jsonObject.getValue("daysPerYear").jsonPrimitive.double),
            )
        }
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
