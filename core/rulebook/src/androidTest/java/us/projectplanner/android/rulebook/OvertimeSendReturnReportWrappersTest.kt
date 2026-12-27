package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of OvertimeRules.kt that the earlier tests do not call, part 2: Send for approval (ready, the request
 * lines, the request's write fields, the requests it withdraws), Return overtime (every write of the transaction) and
 * the overtime report (ready, the saved copy, out of date, the PDF's rows). Against the real packed rulebook; every
 * expected value is what node answered for the same input against `canonical-business.js`. Inputs are built as
 * `OvertimeActions` and `OvertimeChoices` build them; the bookings and lines are those of `OvertimeWhoChoicesWrappersTest`.
 * The write builders are checked against the exact map the rulebook returns; none adds write metadata or a server
 * time (the writer adds `writeMetadataFields(uid, 'android')`, `createdAt`, `decidedAt`, `reviewedAt`, `generatedAt`).
 */
@RunWith(AndroidJUnit4::class)
class OvertimeSendReturnReportWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val organization = objOf("{}")

    private fun booking(id: String, day: String, start: String, end: String, extra: String = "") = objOf(
        """{"id":"$id","collection":"bookings","personId":"sam","dayKey":"$day","timeSlot":"CUSTOM_HOURS","workStartTime":"$start",
            "workEndTime":"$end","isBreakRemoved":false,"otMultiplierOverride":null,"status":"Confirmed","jobId":"j1","jobNumber":"J-100",
            "jobName":"High St"$extra}""",
    )

    private fun JsonObject.with(vararg pairs: Pair<String, String?>) =
        JsonObject(this + pairs.associate { (k, v) -> k to (v?.let(::JsonPrimitive) ?: JsonNull) })

    private val b1 = booking("b1", "2026-12-08", "07:00", "18:00")
    private val b2 = booking("b2", "2026-12-09", "17:00", "19:00")
    private val b3 = booking("b3", "2026-12-10", "17:00", "19:00")
        .with("collection" to "managerSiteBookings", "status" to null, "jobId" to null, "jobNumber" to "", "jobName" to "")
    private val b4 = booking("b4", "2026-12-11", "08:00", "16:00")
    private val bookings = listOf(b1, b2, b3, b4)

    private fun line(id: String, collection: String, day: String, label: String, jobId: String?, title: String, end: String, clock: String, hours: String, text: String) =
        """{"bookingId":"$id","collection":"$collection","dayKey":"$day","dayLabel":"$label","jobId":${jobId?.let { "\"$it\"" } ?: "null"},
            "jobNumber":"${if (jobId == null) "" else "J-100"}","jobName":"${if (jobId == null) "" else "High St"}","title":"$title",
            "start":"${if (id == "b1") "07:00" else "17:00"}","end":"$end","timeSlot":"CUSTOM_HOURS",
            "fingerprint":"$day|CUSTOM HOURS|${if (id == "b1") "07:00" else "17:00"}|$end|||confirmed","state":"needsReview","stateLabel":"Needs review",
            "figures":{"clockHours":$clock,"multiplier":1.5,"breakHours":0,"overtimeHours":$hours,"text":"$text","dayWindow":"07:30–16:00",
              "organizationMultiplier":1.5,"customMultiplier":null},"requestId":null,"requestLine":null,"review":null,"decidedBy":null,
            "deciderName":null,"sentLine":null}"""

    /** `payeOvertimeLines` for b1–b4 (node): b4 has no overtime. */
    private val lines = objsOf(
        "[" + listOf(
            line("b1", "bookings", "2026-12-08", "Tue 8 Dec", "j1", "J-100 · High St", "18:00", "2.5", "3.75", "2.5h × 1.5 = 3.75h"),
            line("b2", "bookings", "2026-12-09", "Wed 9 Dec", "j1", "J-100 · High St", "19:00", "2", "3", "2h × 1.5 = 3h"),
            line("b3", "managerSiteBookings", "2026-12-10", "Thu 10 Dec", null, "Booking", "19:00", "2", "3", "2h × 1.5 = 3h"),
        ).joinToString(",") + "]",
    )

    /** ✓ b1, ✕ b2 (all after the day: removed), ⚙ b3 to 17:00–18:00 at ×2 then ✓. */
    private val choices = objOf(
        """{"b1":{"mark":"tick","edit":null},"b2":{"mark":"cross","edit":null},"b3":{"mark":"tick","edit":{"start":"17:00","end":"18:00","multiplier":2}}}""",
    )

    /** `overtimeSubmitLines(...).lines` for [choices] (node). */
    private val requestLines =
        """[{"bookingId":"b1","collection":"bookings","dayKey":"2026-12-08","jobId":"j1","fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed",
             "action":"keep","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":3.75,"overtimeHoursAfter":3.75},
           {"bookingId":"b2","collection":"bookings","dayKey":"2026-12-09","jobId":"j1","fingerprint":"2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed",
             "action":"strike","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":true,"overtimeHoursBefore":3,"overtimeHoursAfter":0},
           {"bookingId":"b3","collection":"managerSiteBookings","dayKey":"2026-12-10","jobId":null,"fingerprint":"2026-12-10|CUSTOM HOURS|17:00|19:00|||confirmed",
             "action":"edit","proposedStart":"17:00","proposedEnd":"18:00","proposedMultiplier":2,"cancel":false,"overtimeHoursBefore":3,"overtimeHoursAfter":2}]"""

    private fun submitInput(vararg changes: Pair<String, JsonElement>) = JsonObject(
        mapOf(
            "lines" to JsonArray(lines), "choices" to choices, "bookings" to JsonArray(bookings), "organization" to organization,
            "timeZone" to JsonPrimitive(zone), "personIds" to arrOf("""["sam"]"""),
        ) + changes,
    )

    // MARK: - Send for approval

    @Test fun sendIsReadyWhenEveryLineIsMarkedAndSomethingChanged() = runTest {
        assertEquals(objOf("""{"ready":true,"undecidedCount":0,"bookingIds":["b1","b2","b3"],"message":null}"""), engine.overtimeSubmitReady(lines, choices))
        assertEquals(
            objOf("""{"ready":false,"undecidedCount":2,"bookingIds":["b1"],"message":"Tick, cross or change every line before sending."}"""),
            engine.overtimeSubmitReady(lines, objOf("""{"b1":{"mark":"tick","edit":null}}""")),
        )
        assertEquals(
            objOf("""{"ready":false,"undecidedCount":0,"bookingIds":[],"message":"There is no overtime in this range."}"""),
            engine.overtimeSubmitReady(emptyList(), choices),
        )
        val waiting = JsonObject(
            lines[0] + mapOf(
                "state" to JsonPrimitive("waiting"),
                "requestLine" to objOf(
                    """{"bookingId":"b1","action":"keep","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false}""",
                ),
            ),
        )
        val returned = JsonObject(lines[1] + ("state" to JsonPrimitive("returnedApproved")))
        assertEquals(
            objOf("""{"ready":false,"undecidedCount":0,"bookingIds":[],"message":"Nothing to send — change a line first."}"""),
            engine.overtimeSubmitReady(listOf(waiting, returned), objOf("{}")),
        )
        // A returned line marked differently from how it came back is sent again.
        assertEquals(
            objOf("""{"ready":true,"undecidedCount":0,"bookingIds":["b2"],"message":null}"""),
            engine.overtimeSubmitReady(listOf(returned), objOf("""{"b2":{"mark":"cross","edit":null}}""")),
        )
    }

    @Test fun theRequestLinesAreBuiltFromTheChoices() = runTest {
        assertEquals(objOf("""{"lines":$requestLines,"refused":[]}"""), engine.overtimeSubmitLines(submitInput()))
        assertEquals(objOf("""{"lines":[],"refused":[]}"""), engine.overtimeSubmitLines(submitInput("choices" to objOf("{}"))))
        // A line whose booking was not read is refused; another person's bookings are all refused.
        val requestRows = arrOf(requestLines)
        assertEquals(
            objOf("""{"lines":[${requestRows[0]},${requestRows[2]}],"refused":["b2"]}"""),
            engine.overtimeSubmitLines(submitInput("bookings" to JsonArray(listOf(b1, b3)))),
        )
        assertEquals(
            objOf("""{"lines":[],"refused":["b1","b2","b3"]}"""),
            engine.overtimeSubmitLines(submitInput("personIds" to arrOf("""["kim"]"""))),
        )
    }

    @Test fun theRequestWriteFieldsAreTheRulebooksExactMap() = runTest {
        fun input(vararg changes: Pair<String, JsonElement>) = JsonObject(
            mapOf(
                "userId" to JsonPrimitive("sam"), "rangeStart" to JsonPrimitive("2026-11-29"), "rangeEnd" to JsonPrimitive("2026-12-28"),
                "lines" to arrOf(requestLines), "personIds" to arrOf("""["sam"]"""), "bookings" to JsonArray(bookings),
            ) + changes,
        )
        assertEquals(
            objOf("""{"userId":"sam","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","status":"pending","lines":$requestLines}"""),
            answered(engine.overtimeRequestWriteFields(input())).value,
        )
        // Only lines on bookings that are theirs are kept.
        val rows = arrOf(requestLines)
        assertEquals(
            objOf("""{"userId":"sam","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","status":"pending","lines":[${rows[0]},${rows[2]}]}"""),
            answered(engine.overtimeRequestWriteFields(input("bookings" to JsonArray(listOf(b1, b2.with("personId" to "kim"), b3))))).value,
        )
        // Nothing to send: none.
        assertEquals(null, answered(engine.overtimeRequestWriteFields(input("personIds" to arrOf("""["kim"]""")))).value)
        assertEquals(null, answered(engine.overtimeRequestWriteFields(input("rangeStart" to JsonPrimitive("2026-12-29")))).value)
        assertEquals(null, answered(engine.overtimeRequestWriteFields(input("userId" to JsonPrimitive(" ")))).value)
        assertEquals(null, answered(engine.overtimeRequestWriteFields(input("lines" to JsonArray(emptyList())))).value)
    }

    @Test fun aNewSendWithdrawsThePendingRequestsItCovers() = runTest {
        fun request(id: String, extra: String = "", lines: String = """[{"bookingId":"b1"},{"bookingId":"b2"}]""") = objOf(
            """{"id":"$id","userId":"sam","status":"pending","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","lines":$lines$extra}""",
        )
        val requests = listOf(
            request("r1"),
            // b9 is not sent again: r2 stays.
            request("r2", lines = """[{"bookingId":"b1"},{"bookingId":"b9"}]"""),
            // b9 was dropped by an earlier Return: r3's open line is sent again.
            request("r3", ""","droppedBookingIds":["b9"]""", """[{"bookingId":"b9"},{"bookingId":"B2"}]"""),
            request("r4").with("status" to "approved"),
            request("r5").with("userId" to "kim"),
            // Nothing open any more.
            request("r6", ""","appliedBookingIds":["b1"]""", """[{"bookingId":"b1"}]"""),
        )
        assertEquals(listOf("r1", "r3"), engine.overtimeRequestsSuperseded(requests, "SAM", listOf("b1", "b2", "b3")))
        assertEquals(emptyList<String>(), engine.overtimeRequestsSuperseded(requests, "sam", emptyList()))
    }

    // MARK: - Return overtime

    private fun extraLine(id: String, print: String) =
        """{"bookingId":"$id","collection":"bookings","dayKey":"2026-12-14","jobId":"j1","fingerprint":"$print","action":"keep","proposedStart":null,
            "proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":1.5,"overtimeHoursAfter":1.5}"""

    /** Sam's request: the three sent lines, plus b5 (deleted since), b6 (unreadable), b7 (not Sam's now), b8 (changed since). */
    private val request = objOf(
        """{"id":"r1","userId":"sam","status":"pending","rangeStart":"2026-11-29","rangeEnd":"2026-12-28",
            "lines":${requestLines.dropLast(1)},${extraLine("b5", "x")},${extraLine("b6", "x")},
              ${extraLine("b7", "2026-12-14|CUSTOM HOURS|07:00|17:00|||confirmed")},${extraLine("b8", "2026-12-14|CUSTOM HOURS|07:00|18:00|||confirmed")}]}""",
    )
    private val b8 = booking("b8", "2026-12-14", "07:00", "17:00")
    private val decisions = objOf(
        """{"b1":{"action":"approve"},"b2":{"action":"approve"},"B3":{"action":"edit","start":"17:00","end":"18:30","multiplier":2},
            "b7":{"action":"approve"},"b8":{"action":"approve"}}""",
    )

    private fun returnInput(vararg changes: Pair<String, JsonElement>) = JsonObject(
        mapOf(
            "request" to request, "decisions" to decisions,
            "bookings" to JsonObject(mapOf("b1" to b1, "b2" to b2, "b3" to b3, "b7" to b8.with("id" to "b7", "personId" to "kim"), "b8" to b8)),
            "organization" to organization, "timeZone" to JsonPrimitive(zone), "deciderId" to JsonPrimitive("boss"),
            "requesterIds" to arrOf("""["sam"]"""), "unreadableBookingIds" to arrOf("""["b6"]"""),
        ) + changes,
    )

    @Test fun returnWritesEveryChangeOfTheTransactionAsAndroid() = runTest {
        val review = { id: String, collection: String, decision: String, print: String ->
            """{"docId":"sam_$id","fields":{"userId":"sam","bookingId":"$id","collection":"$collection","decision":"$decision","fingerprint":"$print",
                "reviewedBy":"boss","requestId":"r1"}}"""
        }
        val plan = objOf(
            """{"ok":true,
                "bookingWrites":[{"collection":"managerSiteBookings","bookingId":"b3","set":{"workEndTime":"18:30","otMultiplierOverride":2,
                  "overtimeReturnRequestId":"r1"},"remove":[]}],
                "bookingDeletes":[{"collection":"bookings","bookingId":"b2","tombstone":{"bookingId":"b2","collection":"bookings","deletedBy":"boss",
                  "deletedFrom":"android","overtimeRequestId":"r1"}}],
                "reviewWrites":[${review("b1", "bookings", "approved", "2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed")},
                  ${review("b2", "bookings", "deleted", "2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed")},
                  ${review("b3", "managerSiteBookings", "changed", "2026-12-10|CUSTOM HOURS|17:00|18:30|2||confirmed")}],
                "appliedBookingIds":["b1","b2","b3"],"declinedBookingIds":[],"staleBookingIds":["b8"],"deletedBookingIds":["b2"],
                "droppedBookingIds":["b5","b6","b7"],"unreadableBookingIds":["b6"],"foreignBookingIds":["b7"],
                "lineOutcomes":{"b1":"applied","b2":"removed","b3":"applied","b5":"deleted","b6":"unreadable","b7":"foreign","b8":"stale"},
                "message":"Returned 3 lines. 1 changed since they sent it — they need to send it again. 1 deleted booking left out; 1 booking you can't read left out; 1 booking not theirs left out.",
                "requestFields":{"status":"approved","decisions":{"b1":{"action":"approve"},"b2":{"action":"approve"},
                  "b3":{"action":"edit","start":"17:00","end":"18:30","multiplier":2}},"decidedBy":"boss","appliedBookingIds":["b1","b2","b3"],
                  "droppedBookingIds":["b5","b6","b7"],"staleBookingIds":["b8"],"deletedBookingIds":["b2"]}}""",
        )
        // The wrapper adds `platform: 'android'` (the tombstone's `deletedFrom`), over any platform passed in.
        assertEquals(plan, engine.overtimeReturnWrites(returnInput()))
        assertEquals(plan, engine.overtimeReturnWrites(returnInput("platform" to JsonPrimitive("web"))))
    }

    @Test fun returnRefusesAnUndecidedOrFinishedRequest() = runTest {
        assertEquals(
            objOf(
                """{"ok":false,"reason":"undecided","bookingIds":["b2","b3","b8"],"lineOutcomes":{"b1":"applied","b5":"deleted","b6":"unreadable","b7":"foreign"},
                    "message":"Tick, cross or change every line before returning the request."}""",
            ),
            engine.overtimeReturnWrites(returnInput("decisions" to objOf("""{"b1":{"action":"approve"}}"""))),
        )
        assertEquals(
            objOf("""{"ok":false,"reason":"notPending","bookingIds":[],"lineOutcomes":{},"message":"This request is no longer waiting for approval."}"""),
            engine.overtimeReturnWrites(returnInput("request" to request.with("status" to "withdrawn"))),
        )
    }

    @Test fun aDeclineAndAnApprovedTrimAreWrittenAsTheRulebookSays() = runTest {
        val keep = arrOf(requestLines)[0]
        fun input(request: JsonObject, decision: String) = JsonObject(
            mapOf(
                "request" to request, "decisions" to objOf("""{"b1":{"action":"$decision"}}"""), "bookings" to JsonObject(mapOf("b1" to b1)),
                "organization" to organization, "timeZone" to JsonPrimitive(zone), "deciderId" to JsonPrimitive("boss"),
                "requesterIds" to arrOf("""["sam"]"""), "unreadableBookingIds" to JsonArray(emptyList()),
            ),
        )
        assertEquals(
            objOf(
                """{"ok":true,"bookingWrites":[],"bookingDeletes":[],
                    "reviewWrites":[{"docId":"sam_b1","fields":{"userId":"sam","bookingId":"b1","collection":"bookings","decision":"declined",
                      "fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed","reviewedBy":"boss","requestId":"r1"}}],
                    "appliedBookingIds":["b1"],"declinedBookingIds":["b1"],"staleBookingIds":[],"deletedBookingIds":[],"droppedBookingIds":[],
                    "unreadableBookingIds":[],"foreignBookingIds":[],"lineOutcomes":{"b1":"declined"},"message":"Returned 1 line.",
                    "requestFields":{"status":"approved","decisions":{"b1":{"action":"strike"}},"decidedBy":"boss","appliedBookingIds":["b1"],
                      "droppedBookingIds":[],"staleBookingIds":[],"deletedBookingIds":[]}}""",
            ),
            engine.overtimeReturnWrites(input(JsonObject(request + ("lines" to JsonArray(listOf(keep)))), "strike")),
        )
        // Sam's ✕ on b1 (trim to the day), approved: the booking is trimmed; earlier applied ids are kept.
        val trim = objOf(
            """{"bookingId":"b1","collection":"bookings","dayKey":"2026-12-08","jobId":"j1","fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed",
                "action":"strike","proposedStart":"07:30","proposedEnd":"16:00","proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":3.75,
                "overtimeHoursAfter":0}""",
        )
        val r2 = objOf("""{"id":"r2","userId":"sam","status":"pending","lines":[$trim],"appliedBookingIds":["b0"]}""")
        assertEquals(
            objOf(
                """{"ok":true,"bookingWrites":[{"collection":"bookings","bookingId":"b1","set":{"workStartTime":"07:30","workEndTime":"16:00",
                      "overtimeReturnRequestId":"r2"},"remove":[]}],"bookingDeletes":[],
                    "reviewWrites":[{"docId":"sam_b1","fields":{"userId":"sam","bookingId":"b1","collection":"bookings","decision":"trimmed",
                      "fingerprint":"2026-12-08|CUSTOM HOURS|07:30|16:00|||confirmed","reviewedBy":"boss","requestId":"r2"}}],
                    "appliedBookingIds":["b1"],"declinedBookingIds":[],"staleBookingIds":[],"deletedBookingIds":[],"droppedBookingIds":[],
                    "unreadableBookingIds":[],"foreignBookingIds":[],"lineOutcomes":{"b1":"applied"},"message":"Returned 1 line.",
                    "requestFields":{"status":"approved","decisions":{"b1":{"action":"approve"}},"decidedBy":"boss","appliedBookingIds":["b0","b1"],
                      "droppedBookingIds":[],"staleBookingIds":[],"deletedBookingIds":[]}}""",
            ),
            engine.overtimeReturnWrites(input(r2, "approve")),
        )
    }

    // MARK: - The report

    /** Every line back from the line manager: b1 approved, b2 declined by Lee Boss, b3 deleted, b9 cancelled. */
    private val done = listOf(
        lines[0].with("state" to "returnedApproved"),
        lines[1].with("state" to "returnedDeclined", "deciderName" to "Lee Boss"),
        JsonObject(lines[2].with("state" to "deleted") + ("figures" to JsonNull)),
        lines[2].with("bookingId" to "b9", "state" to "cancelled"),
    )

    private val reportLines =
        """[{"bookingId":"b1","dayKey":"2026-12-08","dayLabel":"Tue 8 Dec","jobNumber":"J-100","jobName":"High St","start":"07:00","end":"18:00",
             "clockHours":2.5,"multiplier":1.5,"breakHours":0,"overtimeHours":3.75,"text":"2.5h × 1.5 = 3.75h",
             "fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed","state":"returnedApproved","note":"","declined":false,"declinedByName":""},
           {"bookingId":"b2","dayKey":"2026-12-09","dayLabel":"Wed 9 Dec","jobNumber":"J-100","jobName":"High St","start":"17:00","end":"19:00",
             "clockHours":0,"multiplier":1.5,"breakHours":0,"overtimeHours":0,"text":"Declined by Lee Boss · 0h",
             "fingerprint":"2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed","state":"returnedDeclined","note":"Declined by Lee Boss","declined":true,
             "declinedByName":"Lee Boss"},
           {"bookingId":"b3","dayKey":"2026-12-10","dayLabel":"Thu 10 Dec","jobNumber":"","jobName":"","start":"17:00","end":"19:00","clockHours":0,
             "multiplier":1,"breakHours":0,"overtimeHours":0,"text":"Booking removed — not worked · 0h",
             "fingerprint":"2026-12-10|CUSTOM HOURS|17:00|19:00|||confirmed","state":"deleted","note":"Booking removed — not worked","declined":false,
             "declinedByName":""}]"""

    private fun snapshotInput(userId: String, companyName: String, lines: List<JsonObject>) = JsonObject(
        mapOf(
            "userId" to JsonPrimitive(userId), "userName" to JsonPrimitive("Sam Lee"), "companyName" to JsonPrimitive(companyName),
            "rangeStart" to JsonPrimitive("2026-11-29"), "rangeEnd" to JsonPrimitive("2026-12-28"), "lines" to JsonArray(lines),
            "generatedBy" to JsonPrimitive("sam"),
        ),
    )

    private val snapshot = objOf(
        """{"userId":"sam","userName":"Sam Lee","companyName":"Acme Ltd","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","kind":"overtime",
            "lines":$reportLines,"totals":{"overtimeHours":3.75,"clockHours":2.5,"lineCount":3},"generatedBy":"sam"}""",
    )

    @Test fun theSavedCopyIsTheRulebooksExactMap() = runTest {
        // Cancelled lines are left out; declined and deleted lines count 0h.
        assertEquals(snapshot, engine.overtimeReportSnapshot(snapshotInput("sam", "Acme Ltd", done)))
        val confirmed = lines.map { it.with("state" to "confirmed") }
        assertEquals(
            objOf(
                """{"userId":"sam","userName":"Sam Lee","companyName":"","rangeStart":"2026-11-29","rangeEnd":"2026-12-28","kind":"overtime",
                    "lines":[{"bookingId":"b1","dayKey":"2026-12-08","dayLabel":"Tue 8 Dec","jobNumber":"J-100","jobName":"High St","start":"07:00",
                      "end":"18:00","clockHours":2.5,"multiplier":1.5,"breakHours":0,"overtimeHours":3.75,"text":"2.5h × 1.5 = 3.75h",
                      "fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed","state":"confirmed","note":"","declined":false,"declinedByName":""},
                    {"bookingId":"b2","dayKey":"2026-12-09","dayLabel":"Wed 9 Dec","jobNumber":"J-100","jobName":"High St","start":"17:00","end":"19:00",
                      "clockHours":2,"multiplier":1.5,"breakHours":0,"overtimeHours":3,"text":"2h × 1.5 = 3h",
                      "fingerprint":"2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed","state":"confirmed","note":"","declined":false,"declinedByName":""},
                    {"bookingId":"b3","dayKey":"2026-12-10","dayLabel":"Thu 10 Dec","jobNumber":"","jobName":"","start":"17:00","end":"19:00",
                      "clockHours":2,"multiplier":1.5,"breakHours":0,"overtimeHours":3,"text":"2h × 1.5 = 3h",
                      "fingerprint":"2026-12-10|CUSTOM HOURS|17:00|19:00|||confirmed","state":"confirmed","note":"","declined":false,"declinedByName":""}],
                    "totals":{"overtimeHours":9.75,"clockHours":6.5,"lineCount":3},"generatedBy":"sam"}""",
            ),
            engine.overtimeReportSnapshot(snapshotInput(" sam ", "", confirmed)),
        )
    }

    /** The saved copy read back by the one reader, as the Overtime page reads it: rep1 generated 11 Dec 09:30 UTC, rep2 marked out of date. */
    private suspend fun savedReports(): List<JsonObject> = answered(
        engine.parseOvertimeReports(
            listOf(
                StoredDocument("rep1", JsonObject(snapshot + ("generatedAt" to objOf("""{"seconds":1796981400,"nanoseconds":0}""")))),
                StoredDocument("rep2", JsonObject(snapshot + ("outOfDate" to JsonPrimitive(true)))),
            ),
        ),
    )

    @Test fun generateIsReadyOnceEveryLineIsBackAndNoCurrentReportIsSaved() = runTest {
        val none = emptyList<JsonObject>()
        assertEquals(objOf("""{"ready":true,"message":null}"""), engine.overtimeGenerateReady(done, true, objOf("{}"), none, OvertimeReadState.Read))
        assertEquals(
            objOf("""{"ready":false,"message":"Every line must be returned by your line manager first."}"""),
            engine.overtimeGenerateReady(lines, true, objOf("{}"), none, OvertimeReadState.Read),
        )
        assertEquals(
            objOf("""{"ready":false,"message":"Tick, cross or change every line first."}"""),
            engine.overtimeGenerateReady(lines, false, objOf("{}"), none, OvertimeReadState.Read),
        )
        assertEquals(
            objOf("""{"ready":false,"message":"Send your changes for approval first."}"""),
            engine.overtimeGenerateReady(done, true, objOf("""{"b1":{"mark":"cross","edit":null}}"""), none, OvertimeReadState.Read),
        )
        assertEquals(objOf("""{"ready":false,"message":"There is no overtime in this range."}"""), engine.overtimeGenerateReady(none, false, objOf("{}"), none, OvertimeReadState.Read))
        assertEquals(
            objOf("""{"ready":true,"message":null}"""),
            engine.overtimeGenerateReady(lines.map { it.with("state" to "confirmed") }, false, objOf("{}"), none, OvertimeReadState.Read),
        )
        val (current, outOfDate) = savedReports()
        assertEquals(
            objOf("""{"ready":false,"message":"A report for this range is already saved. It is marked out of date if a line changes."}"""),
            engine.overtimeGenerateReady(done, true, objOf("{}"), listOf(current), OvertimeReadState.Read),
        )
        assertEquals(objOf("""{"ready":true,"message":null}"""), engine.overtimeGenerateReady(done, true, objOf("{}"), listOf(outOfDate), OvertimeReadState.Read))
    }

    /** 1.198.0: whether the range has its report already is the server's to say; until then grey, with the reason, and Try again once it was not read. */
    @Test fun generateWaitsForTheListOfSavedReports() = runTest {
        val none = emptyList<JsonObject>()
        suspend fun ready(state: OvertimeReadState, of: List<JsonObject> = done, reports: List<JsonObject> = none) = engine.overtimeGenerateReady(of, true, objOf("{}"), reports, state)
        assertEquals(objOf("""{"ready":false,"message":"Checking for saved reports…"}"""), ready(OvertimeReadState.Reading))
        assertEquals(objOf("""{"ready":false,"message":"Saved reports could not be loaded, so a new one cannot be made yet.","retry":true}"""), ready(OvertimeReadState.Failed))
        for (state in OvertimeReadState.entries) {
            assertEquals(objOf("""{"ready":false,"message":"Every line must be returned by your line manager first."}"""), ready(state, of = lines))
            assertEquals("already saved, wherever that was read", "A report for this range is already saved. It is marked out of date if a line changes.", ready(state, reports = savedReports().take(1))?.text("message"))
        }
    }

    @Test fun aSavedReportIsOutOfDateWhenMarkedOrALineChanged() = runTest {
        val reports = savedReports()
        assertEquals(listOf(false, true), engine.overtimeReportsOutOfDate(reports, done))
        val changed = done.mapIndexed { i, l -> if (i == 0) l.with("fingerprint" to "2026-12-08|CUSTOM HOURS|07:00|19:00|||confirmed") else l }
        assertEquals(listOf(true, true), engine.overtimeReportsOutOfDate(reports, changed))
        // A live line not yet back.
        assertEquals(listOf(true, true), engine.overtimeReportsOutOfDate(reports, lines))
        assertEquals(emptyList<Boolean>(), engine.overtimeReportsOutOfDate(emptyList(), done))
    }

    @Test fun theReportPdfRowsAreTheRulebooks() = runTest {
        val (rep1, rep2) = savedReports()
        val now = 1_797_076_800_000L // 2026-12-12T12:00:00Z
        val body =
            """"title":"Overtime report · Sam Lee","subtitle":"Sun 29 Nov – Mon 28 Dec",
               "rows":["Tue 8 Dec · J-100 High St · 07:00–18:00 · 2.5h × 1.5 = 3.75h","Wed 9 Dec · J-100 High St · 17:00–19:00 · 0h · Declined by Lee Boss",
                 "Thu 10 Dec · 17:00–19:00 · Booking removed — not worked · 0h"],
               "total":"Total overtime: 3.75h","documentTitle":"Overtime report","companyName":"Acme Ltd","personName":"Sam Lee",
               "period":"Sun 29 Nov – Mon 28 Dec","""
        val table =
            """"columns":["Day","Job","Start–Finish","Overtime"],
               "table":[{"bookingId":"b1","day":"Tue 8 Dec","job":"J-100 High St","time":"07:00–18:00","overtime":"2.5h × 1.5 = 3.75h","note":"","declined":false},
                 {"bookingId":"b2","day":"Wed 9 Dec","job":"J-100 High St","time":"17:00–19:00","overtime":"0h","note":"Declined by Lee Boss","declined":true},
                 {"bookingId":"b3","day":"Thu 10 Dec","job":"","time":"17:00–19:00","overtime":"Booking removed — not worked · 0h","note":"","declined":false}],
               "totalLabel":"Total overtime","totalValue":"3.75h","emptyMessage":"There is no overtime in this range.",
               "footer":"Acme Ltd · Overtime report · Sam Lee","""
        assertEquals(
            objOf(
                """{$body"generatedAt":"11 Dec 2026, 09:30","generatedBy":"Sam Lee","generated":"11 Dec 2026, 09:30 by Sam Lee",
                    $table"outOfDate":false,"outOfDateNote":""}""",
            ),
            engine.overtimeReportRows(rep1, zone, "Sam Lee", now),
        )
        // The time is the organisation zone's.
        assertEquals(
            objOf(
                """{$body"generatedAt":"11 Dec 2026, 04:30","generatedBy":"Sam Lee","generated":"11 Dec 2026, 04:30 by Sam Lee",
                    $table"outOfDate":false,"outOfDateNote":""}""",
            ),
            engine.overtimeReportRows(rep1, "America/New_York", null, now),
        )
        // No server time yet: generated now; marked out of date.
        assertEquals(
            objOf(
                """{$body"generatedAt":"12 Dec 2026, 12:00","generatedBy":"Sam Lee","generated":"12 Dec 2026, 12:00 by Sam Lee",
                    $table"outOfDate":true,
                    "outOfDateNote":"Out of date: a booking changed after this report was generated. Generate a replacement report."}""",
            ),
            engine.overtimeReportRows(rep2, zone, null, now),
        )
    }
}
