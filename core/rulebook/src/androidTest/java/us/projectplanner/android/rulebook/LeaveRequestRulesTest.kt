package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Book time off's wrappers (LeaveRequestRules.kt, RULEBOOK §9 1.123.0 P56) answer from the real packed rulebook. The
 * contract's `leaveRequestCheck` ruleCalls must give the contract's answers; the other cases are the answers node printed
 * from the same packed script (14 Dec).
 */
@RunWith(AndroidJUnit4::class)
class LeaveRequestRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private suspend fun ann() = engine.parseUserDocument(
        "uid-ann",
        obj("""{"firstName":"Ann","surname":"Lee","role":"manager","isActive":true,"organizationId":"o1","permissions":{"annualLeaveSelfBook":true}}"""),
        null, zone,
    )!!

    private suspend fun operative() = engine.parseUserDocument(
        "uid-op", obj("""{"role":"operative","isActive":true,"organizationId":"o1"}"""), null, zone,
    )!!

    @Test fun theContractsChecksGiveItsAnswers() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == "leaveRequestCheck" }
        assertTrue("ruleCalls for leaveRequestCheck", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            // Through the wrapper when every pick names its slot; the rulebook's own reading of a missing slot otherwise.
            val picks = input.getValue("picks").jsonArray.map { it.jsonObject }
            val answer = if (picks.all { it["timeSlot"] is JsonPrimitive }) {
                engine.leaveRequestCheck(
                    picks.map { LeavePick(it.getValue("dayKey").jsonPrimitive.content, it.getValue("timeSlot").jsonPrimitive.content) },
                    input.getValue("records").jsonArray.map { it.jsonObject },
                    input.getValue("balance").jsonObject,
                )
            } else {
                readLeaveRequestCheck(engine.call("leaveRequestCheck", JsonArray(listOf(input))).valueOrNull())
            }
            val expected = readLeaveRequestCheck(c.getValue("expected"))
            assertEquals(c["name"].toString(), expected, answer)
        }
    }

    @Test fun aDayAlreadyPendingIsRefused() = runTest {
        val records = listOf(obj("""{"id":"H1","startDayKey":"2026-12-21","endDayKey":"2026-12-21","timeSlot":"FULL DAY","status":"pending"}"""))
        val check = engine.leaveRequestCheck(listOf(LeavePick("2026-12-21", HolidayTimeSlot.AM)), records, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))))
        assertEquals(LeaveRequestCheck(engine.leaveRequestDayTakenMessage(), null), check)
        assertEquals("One or more selected days already have an annual leave booking or request.", engine.leaveRequestDayTakenMessage())
    }

    @Test fun tooFewDaysLeftWarnsAndStillSends() = runTest {
        val records = listOf(obj("""{"id":"H1","startDayKey":"2026-12-21","endDayKey":"2026-12-21","timeSlot":"FULL DAY","status":"pending"}"""))
        val balance = obj("""{"timeZone":"$zone","annualLeaveEnabled":true,"daysPerYear":1}""")
        val check = engine.leaveRequestCheck(listOf(LeavePick("2026-12-22", HolidayTimeSlot.FULL_DAY), LeavePick("2026-12-23", HolidayTimeSlot.FULL_DAY)), records, balance)
        assertNull(check!!.refusal)
        assertEquals(
            "In Jan 2026 – Dec 2026 you have 0 days of annual leave left (after booked and pending), but this selection needs 2 days. You can still send it, and your line manager can allow it.",
            check.warning,
        )
    }

    @Test fun thePicksMakeOneRangePerRunOfDays() = runTest {
        assertEquals(
            listOf(HolidayRequestRange("2026-12-14", "2026-12-15", HolidayTimeSlot.FULL_DAY), HolidayRequestRange("2026-12-17", "2026-12-17", HolidayTimeSlot.AM)),
            engine.holidayRequestRanges(
                listOf(LeavePick("2026-12-15", HolidayTimeSlot.FULL_DAY), LeavePick("2026-12-14", HolidayTimeSlot.FULL_DAY), LeavePick("2026-12-17", HolidayTimeSlot.AM)),
                zone,
            ),
        )
    }

    @Test fun whoBooksStraightOntoTheirAllowance() = runTest {
        val ann = ann()
        val op = operative()
        assertEquals(true, engine.canSelfBookAnnualLeave(ann, listOf(ann)))
        assertEquals("Submit", engine.leaveSubmitLabel(ann, listOf(ann)))
        assertEquals(false, engine.canSelfBookAnnualLeave(op, listOf(op)))
        assertEquals("Submit request", engine.leaveSubmitLabel(op, listOf(op)))
        assertEquals(
            "Set a line manager — this person's timesheets and annual leave need approval.",
            engine.lineManagerRequiredError(op, listOf(op))!!.value,
        )
    }

    @Test fun theFiguresAndWords() = runTest {
        assertEquals("2.5", engine.leaveAllowanceDaysText(2.5))
        assertEquals("Jan 2026 – Dec 2026", engine.leaveYearLabel("2026-01-01", "2026-12-31"))
        val am = obj("""{"startDayKey":"2026-12-22","endDayKey":"2026-12-22","timeSlot":"AM"}""")
        val full = obj("""{"startDayKey":"2026-12-23","endDayKey":"2026-12-23","timeSlot":"FULL DAY"}""")
        assertEquals(listOf(0.5, 1.0), engine.leaveDaysOfRecords(listOf(am, full), zone, emptyList()))
    }

    @Test fun aQueuedRequestReadsBackToItsOwnDays() = runTest {
        val create = engine.holidayRequestCreateDocument(obj(
            """{"id":"ABC","organizationId":"o1","userId":"uid-ann","startDayKey":"2026-12-17","endDayKey":"2026-12-17","timeSlot":"AM","status":"pending","timeZone":"$zone"}""",
        )) as CreateDocumentAnswer.Ok
        val record = engine.parseHolidays(listOf(StoredDocument("ABC", create.document.set)), zone)!!.single()
        assertEquals("2026-12-17", record.text("startDayKey"))
        assertEquals(listOf("2026-12-17"), engine.leaveRecordDayKeys(record, zone, emptyList()))
    }

    @Test fun aLeaveRequestMayBeQueuedButNotItsCancelOrSlotChange() = runTest {
        // P57: own leave cancel and slot change are online only; a new request may be queued.
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("annual_leave.request"))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("annual_leave.cancel_request"))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("annual_leave.change_slot"))
    }

    // MARK: - 1.125.0 (P199)

    @Test fun thePicksSummaryGivesTheContractsAnswers() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == "leavePicksSummary" }
        assertTrue("ruleCalls for leavePicksSummary", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val picks = input.getValue("picks").jsonArray.map {
                LeavePick(it.jsonObject.getValue("dayKey").jsonPrimitive.content, it.jsonObject.getValue("timeSlot").jsonPrimitive.content)
            }
            val remaining = (input["remaining"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
            val e = c.getValue("expected").jsonObject
            val expected = LeavePicksSummary(
                totalText = e.getValue("totalText").jsonPrimitive.content,
                oneDay = e.getValue("unit").jsonPrimitive.content == "day",
                remainingAfterText = (e["remainingAfterText"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                over = e.getValue("over").jsonPrimitive.content == "true",
            )
            assertEquals(c["name"].toString(), expected, engine.leavePicksSummary(picks, remaining))
        }
        // Node, same pack: one full day is "day".
        assertEquals(LeavePicksSummary("1", oneDay = true, remainingAfterText = null, over = false), engine.leavePicksSummary(listOf(LeavePick("2026-12-14", "FULL DAY")), null))
    }
    // MARK: - 1.201.0, the figure after the picks by the leave year the days are in

    @Test fun theFigureAfterThePicksGivesTheContractsAnswers() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == "leavePicksAfter" }
        assertTrue("ruleCalls for leavePicksAfter", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.leavePicksAfter(
                input.getValue("picks").jsonArray.map { LeavePick(it.jsonObject.getValue("dayKey").jsonPrimitive.content, it.jsonObject.getValue("timeSlot").jsonPrimitive.content) },
                input.getValue("records").jsonArray.map { it.jsonObject },
                input.getValue("balance").jsonObject,
                input.getValue("todayKey").jsonPrimitive.content,
            )
            assertEquals(c["name"].toString(), readLeavePicksAfter(c.getValue("expected")), answer)
        }
        // Node, same pack: one day of next year is named and taken from that year, this year's days left stay out of it.
        assertEquals(
            LeavePicksAfter(hasAllowance = true, text = "24 in Jan 2027 – Dec 2027", over = false),
            engine.leavePicksAfter(listOf(LeavePick("2027-02-01", "FULL DAY")), emptyList(), obj("""{"timeZone":"$zone","annualLeaveEnabled":true,"daysPerYear":25}"""), "2026-12-27"),
        )
    }

    /** An answer of another shape is no answer: never a figure without its red, nor the other way round. */
    @Test fun aHalfAnswerIsNoAnswer() {
        assertNull(readLeavePicksAfter(obj("""{"hasAllowance":true,"text":"3"}""")))
        assertNull(readLeavePicksAfter(obj("""{"hasAllowance":true,"over":false}""")))
        assertEquals(LeavePicksAfter(false, null, false), readLeavePicksAfter(obj("""{"hasAllowance":false,"text":null,"over":false}""")))
    }
}
