package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Schedule and warning wrappers (ScheduleRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class ScheduleRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun staffWarningsAndTheWeeklyReportGates() = runTest {
        assertEquals(true, engine.canViewStaffWarnings(objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")))
        assertEquals(false, engine.canViewStaffWarnings(objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":false}""")))
        assertEquals(true, engine.canOpenWeeklyReport(objOf("""{"role":"admin","weeklyReports":true}""")))
        assertEquals(false, engine.canOpenWeeklyReport(objOf("""{"role":"admin","weeklyReports":true,"isActive":false}""")))
        assertEquals(false, engine.canOpenWeeklyReport(objOf("""{"role":"manager","weeklyReports":true}""")))
        assertEquals(listOf("m1", "a1"), engine.clashManagerIds(objsOf("""[{"id":"m1","role":"manager"},{"id":"o1","role":"operative"},{"id":"a1","role":"admin"}]""")))
    }

    @Test fun weeksClocksAndDatesAreTheRulebooks() = runTest {
        assertEquals(
            objOf(
                """{"startDayKey":"2026-12-07","endDayKey":"2026-12-13","dayKeys":["2026-12-07","2026-12-08","2026-12-09","2026-12-10",
                    "2026-12-11","2026-12-12","2026-12-13"]}""",
            ),
            engine.organizationWeek("2026-12-12", "Europe/London"),
        )
        assertEquals("07:30", engine.formatClockMinutes(450))
        assertEquals("24:00", engine.formatClockMinutes(2000))
        assertEquals("7–13 Dec", engine.weeklyReportDatesText("2026-12-07", "2026-12-13"))
        assertEquals("30 Nov – 6 Dec", engine.weeklyReportDatesText("2026-11-30", "2026-12-06"))
        assertEquals("28 Dec 2026 – 3 Jan 2027", engine.weeklyReportDatesText("2026-12-28", "2027-01-03"))
        assertEquals(listOf("2026-07-01", "2026-12-12"), engine.dayKeysInOrganizationZone(listOf("2026-06-30T23:30:00.000Z", "2026-12-12T05:30:00.000Z"), "Europe/London"))
    }

    @Test fun idsStatusesAndJobsOfBookings() = runTest {
        assertEquals("abc", engine.normalizeDocumentId("  AbC "))
        assertEquals(listOf("abc", "x/y"), engine.normalizeDocumentIds(listOf("  AbC ", "x/y")))
        assertEquals(true, engine.bookingOccupiesDay(JsonPrimitive(" Tentative")))
        assertEquals(false, engine.bookingOccupiesDay(JsonPrimitive("Cancelled")))
        assertEquals(false, engine.bookingOccupiesDay(JsonNull))
        assertEquals(Maybe(null), engine.bookingJobId(objOf("""{"collection":"managerSiteBookings","locationType":"office","locationId":"x"}""")))
        assertEquals(Maybe("j9"), engine.bookingJobId(objOf("""{"collection":"managerSiteBookings","locationType":"project","locationId":" j9 "}""")))
        assertEquals(Maybe("j1"), engine.bookingJobId(objOf("""{"projectId":"j1"}""")))
        // A whole week's at once: each as the single call answers it, in the order asked.
        assertEquals(
            listOf(Maybe(null), Maybe("j9"), Maybe("j1")),
            engine.bookingJobIds(listOf(
                objOf("""{"collection":"managerSiteBookings","locationType":"office","locationId":"x"}"""),
                objOf("""{"collection":"managerSiteBookings","locationType":"project","locationId":" j9 "}"""),
                objOf("""{"projectId":"j1"}"""),
            )),
        )
        assertEquals(listOf(true, false, false, true), engine.bookingsOccupyDay(listOf(JsonPrimitive(" Tentative"), JsonPrimitive("Cancelled"), null, JsonPrimitive(" Tentative"))))
    }

    @Test fun warningKeysSortingAndNoticesAreTheRulebooks() = runTest {
        val records = objsOf(
            """[{"id":"k2","status":"approved"},{"id":"r1","resolutionKey":"K1","status":"Dismissed"},{"id":"k3","status":"open"},
               {"id":"K2","status":"dismissed"}]""",
        )
        assertEquals(listOf("K1", "k2"), engine.resolvedWarningKeys(records))
        assertEquals(listOf("k2"), engine.approvedWarningKeys(records))
        val rows = objsOf("""[{"id":"a","dayKey":"2026-12-10"},{"id":"b","dayKey":"2026-12-08"},{"id":"c","dayKey":"2026-12-10"}]""")
        assertEquals(listOf(rows[0], rows[2], rows[1]), engine.sortWarningsByDate(rows, "newest"))
        assertEquals(listOf(rows[1], rows[0], rows[2]), engine.sortWarningsByDate(rows, "oldest"))
        assertEquals(
            Maybe("No number of days is saved for this company, so warnings scan 7 days (today and the next 6). Choose a number and save to change it."),
            engine.warningLookaheadFallbackNotice("lookaheadDaysMissing"),
        )
        assertEquals(Maybe(null), engine.warningLookaheadFallbackNotice("ok"))
        assertEquals("Half-day unbooked", engine.constantText("LEAVE_COVER_WARNING_TITLE"))
        assertEquals(listOf("approved", "dismissed"), engine.constantStrings("WARNING_RESOLUTION_STATUSES"))
    }

    /**
     * `payrollHoursResultEach` / `payrollMultipliedHoursEach` (the Edit booking sheet's one trip for every rate) answer
     * what the single wrappers answer, in order, and keep the rulebook's "no overtime" (JSON null) apart from no answer.
     * Wednesday 2026-12-09 on the default working hours; node: 08:00–17:00 pays 9 (×1.5) or 9.5 (×2 override), 09:00–15:00
     * pays 5.5 with nothing at a multiplier.
     */
    @Test fun payrollFiguresForManyBookingsAreTheSingleAnswersInOneTrip() = runTest {
        val policy = objOf(EDIT_POLICY)
        fun booking(start: String, end: String, rate: Double?) = objOf(
            """{"timeSlot":"CUSTOM_HOURS","workStartTime":"$start","workEndTime":"$end","isBreakRemoved":false,
                "otMultiplierOverride":${rate ?: "null"}}""",
        )
        val bookings = listOf(booking("08:00", "17:00", null), booking("08:00", "17:00", 2.0), booking("09:00", "15:00", null))
        val each = answered(engine.payrollHoursResultEach(bookings, "2026-12-09", policy, "Europe/London"))
        val single = bookings.map { answered(engine.payrollHoursResult(it, "2026-12-09", policy, "Europe/London")) }
        assertEquals(single, each)
        assertEquals(listOf(9.0, 9.5, 5.5), each.map { (it["totalPaidHours"] as JsonPrimitive).content.toDouble() })

        val multiplied = answered(engine.payrollMultipliedHoursEach(each))
        assertEquals(each.map { answered(engine.payrollMultipliedHours(it)) }, multiplied)
        assertEquals(listOf("1h × 1.5 = 1.5h", "1h × 2 = 2h"), multiplied.take(2).map { (it.value!!["text"] as JsonPrimitive).content })
        assertEquals(Maybe(null), multiplied[2])
    }

    private companion object {
        /** The default working hours, as `booking-editor-canned.json` holds them. */
        const val EDIT_POLICY = """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,
            "breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,
            "saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00",
                "countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},
            "sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00",
                "countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}"""
    }
}
