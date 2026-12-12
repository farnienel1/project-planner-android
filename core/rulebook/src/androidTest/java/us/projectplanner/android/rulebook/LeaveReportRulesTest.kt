package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Annual leave report wrappers (LeaveReportRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class LeaveReportRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun employmentComesFromThePayProfileOnlyWhenItWasRead() = runTest {
        val person = objOf("""{"employmentType":"paye"}""")
        assertEquals(NullableAnswer.Value(null), engine.annualLeaveEmploymentInput(person, null, privatePay = true, payProfileRead = false))
        assertEquals(
            NullableAnswer.Value(objOf("""{"employmentType":"cis","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":"2026-06-01T00:00:00.000Z"}""")),
            engine.annualLeaveEmploymentInput(
                person,
                objOf("""{"employmentType":"cis","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":"2026-06-01T00:00:00.000Z"}"""),
                privatePay = true,
                payProfileRead = true,
            ),
        )
        assertEquals(
            NullableAnswer.Value(objOf("""{"employmentType":"paye","employmentTypeTransitionFrom":null,"employmentTypeEffectiveAt":null}""")),
            engine.annualLeaveEmploymentInput(person, null, privatePay = false, payProfileRead = false),
        )
    }

    @Test fun theReportYearIsThePersonsWithAllowanceElseTheOrganisations() = runTest {
        val base = """"startMonth":4,"endMonth":3,"orgStartMonth":1,"orgEndMonth":12,"onDayKey":"2026-12-12","timeZone":"Europe/London","employment":null"""
        assertEquals(objOf("""{"startMonth":4,"endMonth":3}"""), engine.annualLeaveReportYearMonths(objOf("""{"annualLeaveEnabled":true,$base}""")))
        assertEquals(objOf("""{"startMonth":1,"endMonth":12}"""), engine.annualLeaveReportYearMonths(objOf("""{"annualLeaveEnabled":false,$base}""")))
    }

    @Test fun theYearsRunNewestFirstBackToTheFirstDay() = runTest {
        assertEquals(
            objsOf(
                """[{"startDayKey":"2026-04-01","endDayKey":"2027-03-31","yearKey":"2026-04-01"},
                   {"startDayKey":"2025-04-01","endDayKey":"2026-03-31","yearKey":"2025-04-01"},
                   {"startDayKey":"2024-04-01","endDayKey":"2025-03-31","yearKey":"2024-04-01"}]""",
            ),
            engine.leaveReportYears("2024-05-10", "2026-12-12", JsonPrimitive(4)),
        )
        assertEquals(
            objsOf("""[{"startDayKey":"2026-01-01","endDayKey":"2026-12-31","yearKey":"2026-01-01"}]"""),
            engine.leaveReportYears(null, "2026-12-12", JsonPrimitive(1)),
        )
    }

    @Test fun rowsAreTheApprovedLeaveOfThePersonsIdsWithoutNonWorkingDays() = runTest {
        val records = objsOf(
            """[{"id":"h1","userId":"u1","status":"approved","startDayKey":"2026-12-07","endDayKey":"2026-12-11","timeSlot":"full"},
               {"id":"h2","userId":"u1","status":"pending","startDayKey":"2026-11-02","endDayKey":"2026-11-02"},
               {"id":"h3","operativeId":"op1","status":"approved","startDayKey":"2026-03-02","endDayKey":"2026-03-02","timeSlot":"am"},
               {"id":"h4","userId":"u2","status":"approved","startDayKey":"2026-03-02"}]""",
        )
        assertEquals(
            objOf(
                """{"startDayKey":"2026-01-01","endDayKey":"2026-12-31","yearKey":"2026-01-01",
                    "rows":[{"id":"h1","startDayKey":"2026-12-07","endDayKey":"2026-12-11","timeSlot":"FULL DAY","status":"approved","days":4},
                            {"id":"h3","startDayKey":"2026-03-02","endDayKey":"2026-03-02","timeSlot":"AM","status":"approved","days":0.5}],
                    "totalDays":4.5}""",
            ),
            engine.leaveReportRows(records, listOf("u1", "op1"), "2026-12-12", JsonPrimitive(1), "Europe/London", listOf("2026-12-08")),
        )
    }

    @Test fun dedupeKeysAreTheEmailElseTheId() = runTest {
        assertEquals(
            listOf("sam@example.test", "id:u1"),
            engine.personDedupeKeys(objsOf("""[{"id":"U1","email":" Sam@Example.test "},{"id":"U1","email":""}]""")),
        )
    }

    @Test fun leaveHistoryIsForTheSubjectAdminsAndTheirLineManager() = runTest {
        val roster = objsOf(
            """[{"id":"boss","email":"boss@example.test"},{"id":"sam","email":"sam@example.test","assignedManagerUserId":"boss"},
               {"id":"lee","email":"lee@example.test"}]""",
        )
        val subject = roster[1]
        fun viewer(id: String, manager: Boolean = false, admin: Boolean = false) = objOf(
            """{"id":"$id","email":"$id@example.test","role":{"isAdmin":$admin,"isSuperAdmin":false,"isManager":$manager,"isOperativeMode":false}}""",
        )
        assertEquals(true, engine.canViewAnnualLeaveAdjustments(viewer("sam"), subject, roster))
        assertEquals(true, engine.canViewAnnualLeaveAdjustments(viewer("boss", manager = true), subject, roster))
        assertEquals(false, engine.canViewAnnualLeaveAdjustments(viewer("lee", manager = true), subject, roster))
        assertEquals(true, engine.canViewAnnualLeaveAdjustments(viewer("lee", admin = true), subject, roster))
    }
}
