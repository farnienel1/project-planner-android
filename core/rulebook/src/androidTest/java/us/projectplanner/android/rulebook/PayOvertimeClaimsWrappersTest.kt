package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The PAYE overtime and claims wrappers of PayRules.kt that `PayRulesTest` does not call, against the real packed
 * rulebook. Every expected value is what node answered for the same input against `canonical-business.js`. Inputs are
 * shaped as `PayData` and `OvertimeBookingInputs` build them (claims come through `parsePayeClaims` first).
 */
@RunWith(AndroidJUnit4::class)
class PayOvertimeClaimsWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    /** Boss manages Sam (PAYE); Sam has an older account on the same email; Kim reports to nobody; Ad is an admin. */
    private val roster = objsOf(
        """[{"id":"boss","email":"boss@x.test","role":"manager"},
           {"id":"sam","email":"sam@x.test","role":"operative","assignedManagerUserIds":["boss"],"employmentType":"paye"},
           {"id":"sam-old","email":"sam@x.test","role":"operative"},{"id":"kim","email":"kim@x.test","role":"operative"},
           {"id":"ad","email":"ad@x.test","role":"admin"}]""",
    )
    private val boss get() = roster[0]
    private val sam get() = roster[1]
    private val kim get() = roster[3]
    private val admin get() = roster[4]

    @Test fun theOvertimeHubIsForPayeStaffAndTheirManagers() = runTest {
        assertEquals(objOf("""{"showButton":true,"mine":false,"users":true}"""), engine.overtimeHubAccess(boss, roster))
        assertEquals(objOf("""{"showButton":true,"mine":true,"users":false}"""), engine.overtimeHubAccess(sam, roster))
        assertEquals(objOf("""{"showButton":false,"mine":false,"users":false}"""), engine.overtimeHubAccess(kim, roster))
        assertEquals(
            objOf("""{"showButton":false,"mine":false,"users":false}"""),
            engine.overtimeHubAccess(JsonObject(admin + ("isActive" to JsonPrimitive(false))), roster),
        )
        assertEquals(listOf("sam"), engine.overtimeUserSubjects(boss, roster))
        assertEquals(listOf("boss", "sam", "sam-old", "kim"), engine.overtimeUserSubjects(admin, roster))
        assertEquals(emptyList<String>(), engine.overtimeUserSubjects(kim, roster))
    }

    @Test fun pastPayrunsRunBackToTheFirstPayday() = runTest {
        val organization = objOf("""{"invoicing":{"payePaydayHistory":[{"day":28,"effectiveFrom":"2026-10-01"}]}}""")
        assertEquals(
            objsOf(
                """[{"start":"2026-10-29","end":"2026-11-28","payDate":"2026-11-28","payday":28},
                   {"start":"2026-10-01","end":"2026-10-28","payDate":"2026-10-28","payday":28}]""",
            ),
            engine.payePastPayruns(organization, "2026-12-12"),
        )
        assertEquals(emptyList<JsonObject>(), engine.payePastPayruns(objOf("""{"invoicing":{}}"""), "2026-12-12"))
    }

    /** Custom date range (G71): the two days in order, trimmed; anything but two day keys is refused (not "no answer"). */
    @Test fun aCustomRangePutsTheDaysInOrder() = runTest {
        assertEquals(Answered("2026-11-03" to "2026-12-01"), engine.payeCustomRange("2026-12-01", "2026-11-03"))
        assertEquals(Answered("2026-01-05" to "2026-01-31"), engine.payeCustomRange(" 2026-01-05 ", "2026-01-31"))
        assertEquals(Answered("2026-12-01" to "2026-12-01"), engine.payeCustomRange("2026-12-01", "2026-12-01"))
        assertEquals(Answered<Pair<String, String>>(null), engine.payeCustomRange("2026-12-01", "soon"))
        assertEquals(Answered<Pair<String, String>>(null), engine.payeCustomRange("", ""))
    }

    @Test fun aPersonsBookingIdsIncludeSameEmailAccountsAndOperatives() = runTest {
        val operatives = objsOf("""[{"id":"op7","email":"SAM@x.test"},{"id":"op8","email":"kim@x.test"}]""")
        assertEquals(listOf("sam", "sam-old", "op7"), engine.overtimePersonIds(sam, roster, operatives))
        assertEquals(emptyList<String>(), engine.overtimePersonIds(objOf("{}"), roster, emptyList()))
    }

    @Test fun overtimeLinesAreThePersonsBookingsPastTheWorkingDay() = runTest {
        fun booking(id: String, day: String, start: String, end: String, status: String = "Confirmed") =
            """{"id":"$id","collection":"bookings","personId":"sam","dayKey":"$day","timeSlot":"CUSTOM_HOURS","workStartTime":"$start",
                "workEndTime":"$end","isBreakRemoved":false,"otMultiplierOverride":null,"status":"$status","jobId":"j1",
                "jobNumber":"J-100","jobName":"High St"}"""
        // b2 stays inside the day, b3 is cancelled, b4 is after the range: only b1 has overtime.
        val input = objOf(
            """{"personIds":["sam"],"bookings":[${booking("b1", "2026-12-08", "07:00", "18:00")},${booking("b2", "2026-12-09", "08:00", "16:00")},
                 ${booking("b3", "2026-12-10", "07:00", "19:00", "Cancelled")},${booking("b4", "2026-12-30", "07:00", "18:00")}],
                "organization":{},"timeZone":"$zone","range":{"start":"2026-11-29","end":"2026-12-28"},"reviews":[],"requests":[],
                "names":{"sam":"Sam"},"jobs":[{"id":"j1","jobNumber":"J-100","siteName":"High St"}]}""",
        )
        val lines = answered(engine.payeOvertimeLines(input))
        assertEquals(
            objsOf(
                """[{"bookingId":"b1","collection":"bookings","dayKey":"2026-12-08","dayLabel":"Tue 8 Dec","jobId":"j1","jobNumber":"J-100",
                     "jobName":"High St","title":"J-100 · High St","start":"07:00","end":"18:00","timeSlot":"CUSTOM_HOURS",
                     "fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed","state":"needsReview","stateLabel":"Needs review",
                     "figures":{"clockHours":2.5,"multiplier":1.5,"breakHours":0,"overtimeHours":3.75,"text":"2.5h × 1.5 = 3.75h",
                       "dayWindow":"07:30–16:00","organizationMultiplier":1.5,"customMultiplier":null,"parts":[
                         {"start":"07:00","end":"07:30","clockHours":0.5,"breakHours":0,"overtimeHours":0.75,"text":"0.5h × 1.5 = 0.75h"},
                         {"start":"16:00","end":"18:00","clockHours":2,"breakHours":0,"overtimeHours":3,"text":"2h × 1.5 = 3h"}]},
                     "requestId":null,"requestLine":null,"review":null,"decidedBy":null,"deciderName":null,"sentLine":null}]""",
            ),
            lines,
        )
        assertEquals(3.75, answered(engine.overtimeLinesTotal(lines)), 0.0)
        assertEquals(emptyList<JsonObject>(), engine.payeOvertimeLines(JsonObject(input + ("personIds" to JsonArray(listOf(JsonPrimitive("kim")))))))
    }

    @Test fun overtimeRequestsAndReviewsAreReadByTheRulebook() = runTest {
        val requests = engine.parseOvertimeRequests(
            listOf(
                StoredDocument(
                    "r1",
                    objOf(
                        """{"userId":"sam","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","status":"APPROVED",
                            "lines":[{"bookingId":"b1","collection":"bookings","fingerprint":"f1"}],
                            "decisions":{"b1":{"action":"approve"},"b2":"approve"},"decidedBy":"boss",
                            "createdAt":{"seconds":1796515200,"nanoseconds":0},"appliedBookingIds":["b1",3]}""",
                    ),
                ),
                StoredDocument("r2", objOf("{}")),
            ),
        )
        assertEquals(
            objsOf(
                """[{"id":"r1","userId":"sam","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","status":"approved",
                     "lines":[{"bookingId":"b1","collection":"bookings","dayKey":"","jobId":null,"fingerprint":"f1","action":"keep",
                       "proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":0,
                       "overtimeHoursAfter":0}],
                     "decisions":{"b1":{"action":"approve"}},"decidedBy":"boss","createdAtMs":1796515200000,"decidedAtMs":null,
                     "appliedBookingIds":["b1","3"],"droppedBookingIds":[],"staleBookingIds":[],"deletedBookingIds":[]},
                    {"id":"r2","userId":"","rangeStart":"","rangeEnd":"","status":"pending","lines":[],"decisions":{},"decidedBy":null,
                     "createdAtMs":null,"decidedAtMs":null,"appliedBookingIds":[],"droppedBookingIds":[],"staleBookingIds":[],
                     "deletedBookingIds":[]}]""",
            ),
            requests,
        )
        assertEquals(
            objsOf(
                """[{"id":"v1","userId":"sam","bookingId":"b1","collection":"managerSiteBookings","decision":"declined","fingerprint":"f1",
                     "reviewedBy":"boss","reviewedAtMs":1796601600000,"requestId":"r1"},
                    {"id":"v2","userId":"","bookingId":"","collection":"bookings","decision":"approved","fingerprint":"",
                     "reviewedBy":null,"reviewedAtMs":null,"requestId":null}]""",
            ),
            engine.parseOvertimeReviews(
                listOf(
                    StoredDocument(
                        "v1",
                        objOf(
                            """{"userId":"sam","bookingId":"b1","collection":"managerSiteBookings","decision":"declined","fingerprint":"f1",
                                "reviewedBy":"boss","reviewedAt":{"seconds":1796601600,"nanoseconds":0},"requestId":"r1"}""",
                        ),
                    ),
                    StoredDocument("v2", objOf("{}")),
                ),
            ),
        )
    }

    /**
     * Known issue #117 (fixed): `parseOvertimeReports` (OvertimeRules.kt) is the one reader of `parseOvertimeReportDocument`
     * (`parseSavedOvertimeReports` was its twin). It reads a full report and fills an empty one with the rulebook's
     * defaults. iOS: `CanonicalBusinessEngine.parseOvertimeReportDocument(docId:data:)`.
     */
    @Test fun theOvertimeReportReaderReadsEachDocument() = runTest {
        val documents = listOf(
            StoredDocument(
                "rep1",
                objOf(
                    """{"userId":"sam","userName":"Sam","rangeStart":"2026-11-29","rangeEnd":"2026-12-28",
                        "lines":[{"bookingId":"b1","dayKey":"2026-12-08","start":"07:00","end":"18:00","clockHours":2.5,"multiplier":1.5,"overtimeHours":3.75}]}""",
                ),
            ),
            StoredDocument("rep2", objOf("{}")),
        )
        val expected = objsOf(
            """[{"id":"rep1","userId":"sam","userName":"Sam","companyName":"","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","kind":"overtime",
                 "lines":[{"bookingId":"b1","dayKey":"2026-12-08","dayLabel":"Tue 8 Dec","jobNumber":"","jobName":"","start":"07:00","end":"18:00",
                   "clockHours":2.5,"multiplier":1.5,"breakHours":0,"overtimeHours":3.75,"text":"","fingerprint":"","state":"","note":"",
                   "declined":false,"declinedByName":""}],
                 "totals":{"overtimeHours":3.75,"clockHours":2.5,"lineCount":1},"generatedBy":"","generatedAtMs":null,"outOfDate":false,
                 "outOfDateAtMs":null},
                {"id":"rep2","userId":"","userName":"","companyName":"","rangeStart":"","rangeEnd":"","kind":"overtime","lines":[],
                 "totals":{"overtimeHours":0,"clockHours":0,"lineCount":0},"generatedBy":"","generatedAtMs":null,"outOfDate":false,
                 "outOfDateAtMs":null}]""",
        )
        assertEquals(expected, engine.parseOvertimeReports(documents))
    }

    @Test fun claimsAreSeenByThePersonTheirManagerAndAdmins() = runTest {
        assertEquals(true, engine.canViewPayeClaims(boss, sam, roster))
        assertEquals(false, engine.canViewPayeClaims(kim, sam, roster))
        assertEquals(true, engine.canViewPayeClaims(sam, sam, roster))
        assertEquals(true, engine.canViewPayeClaims(admin, kim, roster))
        assertEquals(false, engine.canViewPayeClaims(JsonObject(boss + ("isActive" to JsonPrimitive(false))), sam, roster))
    }

    @Test fun claimsInTheRangeAreListedWithTheirReviewState() = runTest {
        val expenses = answered(
            engine.parsePayeClaims(
                "expense",
                listOf(
                    StoredDocument("e1", objOf("""{"userId":"sam","title":"Parking","amount":12.5,"currency":"GBP","jobNumber":"J-100","date":"2026-12-08"}""")),
                    StoredDocument("e2", objOf("""{"userId":"sam","title":"Fuel","amount":"40","date":"2026-12-30"}""")),
                    StoredDocument("e3", objOf("""{"userId":"sam","title":"Ferry","amount":7,"date":"2026-12-08","currency":"EUR"}""")),
                ),
                zone,
                "org1",
            ),
        )
        val priceWork = answered(
            engine.parsePayeClaims(
                "priceWork",
                listOf(
                    StoredDocument(
                        "p1",
                        objOf("""{"userId":"sam","title":"Skirting","amount":80,"startDate":"2026-12-02","endDate":"2026-12-04","jobNumber":"J-1","approvedByName":"Lee Boss"}"""),
                    ),
                    StoredDocument("p2", objOf("""{"userId":"sam","title":"","amount":20,"startDate":"2026-11-20"}""")),
                ),
                zone,
                "org1",
            ),
        )
        val items = expenses + priceWork
        // e2 is after the range and p2 before it; the rest are in day order, then by title.
        val inRange = answered(engine.payeClaimsInRange(items, "2026-11-29", "2026-12-28"))
        assertEquals(listOf("p1", "e3", "e1"), inRange.map { (it["id"] as JsonPrimitive).content })
        assertEquals(emptyList<JsonObject>(), engine.payeClaimsInRange(items, "x", "2026-12-28"))
        // 1.201.0: price work counts once, in the payrun its last day is in, and the line under the earlier one names it.
        assertEquals(listOf("p2"), answered(engine.payeClaimsInRange(priceWork, "2026-11-20", "2026-12-03")).map { (it["id"] as JsonPrimitive).content })
        assertEquals(
            Answered("“Skirting” ends on Fri 4 Dec, after these dates. It counts in the payrun that day is in."),
            engine.payeClaimsLaterText(items, "2026-11-20", "2026-12-03"),
        )
        assertEquals(Answered<String>(null), engine.payeClaimsLaterText(items, "2026-11-29", "2026-12-28"))

        assertEquals(
            objsOf(
                """[{"title":"Skirting","figure":"£80.00","subtitle":"Wed 2 Dec – Fri 4 Dec · J-1 · Approved by Lee Boss"},
                   {"title":"Ferry","figure":"€7.00","subtitle":"Tue 8 Dec"},{"title":"Parking","figure":"£12.50","subtitle":"Tue 8 Dec · J-100"}]""",
            ),
            engine.payeClaimListRows(inRange, "GBP"),
        )
        // Known issue #118 (fixed): the currency is a `String`, as iOS `payeClaimListRow(_:currency: String)`. An item
        // stored with no currency is shown in the organisation's, here euros.
        assertEquals(
            objsOf("""[{"title":"Untitled","figure":"€20.00","subtitle":"Fri 20 Nov · —"}]"""),
            engine.payeClaimListRows(listOf(priceWork[1]), "EUR"),
        )

        val reviews = answered(
            engine.parsePayeClaimReviews(
                listOf(
                    StoredDocument(
                        "rv1",
                        objOf(
                            """{"userId":"sam","itemId":"E1","kind":"expense","decision":"approved","fingerprint":"expense|Parking|J-100|2026-12-08|12.50|GBP|0",
                                "reviewedBy":"boss","reviewedAt":{"seconds":1796601600,"nanoseconds":0},"personUserId":"sam"}""",
                        ),
                    ),
                    StoredDocument("rv2", objOf("{}")),
                ),
            ),
        )
        val approved = """{"id":"rv1","userId":"sam","itemId":"E1","kind":"expense","decision":"approved",
            "fingerprint":"expense|Parking|J-100|2026-12-08|12.50|GBP|0","reviewedBy":"boss","reviewedAtMs":1796601600000,"personUserId":"sam"}"""
        assertEquals(
            objsOf(
                """[$approved,{"id":"rv2","userId":"","itemId":"","kind":"priceWork","decision":"rejected","fingerprint":"",
                   "reviewedBy":null,"reviewedAtMs":null,"personUserId":null}]""",
            ),
            reviews,
        )
        assertEquals(
            objsOf(
                """[{"state":"needsReview","label":"Needs review","review":null},{"state":"needsReview","label":"Needs review","review":null},
                   {"state":"approved","label":"Approved","review":$approved}]""",
            ),
            engine.payeClaimReviewLabels(inRange, reviews.take(1)),
        )
    }
}
