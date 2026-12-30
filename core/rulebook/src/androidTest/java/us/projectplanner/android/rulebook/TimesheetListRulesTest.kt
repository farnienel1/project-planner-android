package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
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
 * A timesheet's versions, status and changes cards, leave lines and payment runs (TimesheetListRules.kt), answered by the
 * real packed rulebook. CrossPlatformContract.json has no case for these functions, so each has its own, from RULEBOOK §8
 * and the rule's own words.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetListRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.word(name: String) = getValue(name).jsonPrimitive.content

    private val base = "timesheet_ollie_1794787200"
    private val signed = """"operativeSignedAt":"2026-11-30T09:00:00Z","operativeSignedByName":"Ollie Op","managerSignedAt":"2026-12-01T09:00:00Z""""
    private val exported = json("""{"userId":"ollie",$signed,"exportedAt":"2026-12-02T09:00:00Z"}""")
    private val copied = json("""{"userId":"ollie",$signed,"exportedAt":"2026-12-03T09:00:00Z","weeklyReportOverride":{"approvedAt":"2026-12-01T09:00:00Z","lines":[]}}""")

    private suspend fun chain(vararg documents: Pair<String, JsonObject>): JsonArray = engine.timesheetVersionsForPeriod(documents.toList())!!.single()

    @Test fun theEarlierVersionsAreEveryOneBeforeTheLatestNewestFirst() = runTest {
        val three = chain(base to exported, "${base}_rev1" to copied, "${base}_rev2" to json("{}"))
        val one = chain(base to exported)
        val earlier = engine.timesheetEarlierVersionsEach(listOf(three, one))!!
        assertEquals(listOf(listOf("${base}_rev1", base), emptyList()), earlier.map { rows -> rows.map { it.word("documentId") } })
        assertEquals(emptyList<List<JsonObject>>(), engine.timesheetEarlierVersionsEach(emptyList()))
    }

    @Test fun anExportWithoutASignedCopyHasNoTotal() = runTest {
        assertEquals(listOf(Answered(null), Answered(0.0)), engine.timesheetExportedTotals(listOf(exported, copied)))
    }

    @Test fun aRevisionsCopyNamesItAndWhatItChanged() = runTest {
        val versions = chain(base to exported, "${base}_rev1" to copied)
        val copies = engine.timesheetRevisionCopies(listOf(base, "${base}_rev1").map { id ->
            JsonObject(mapOf("documentId" to JsonPrimitive(id), "chain" to versions, "total" to JsonPrimitive(0), "currency" to JsonPrimitive("GBP")))
        })!!
        assertEquals(listOf("", "REV 1"), copies.map { it.word("label") })
        assertEquals(JsonNull, copies[0]["differenceText"])
        assertEquals("Difference not available (older export)", copies[1].word("differenceText"))
        assertTrue(copies.all { it.word("invoiceNumber").isNotBlank() })
        assertEquals("Original", engine.textConstant("TIMESHEET_ORIGINAL_VERSION_LABEL"))
        assertEquals("Earlier versions", engine.textConstant("TIMESHEET_EARLIER_VERSIONS_LABEL"))
        assertEquals("Total not available (older export)", engine.textConstant("TIMESHEET_REVISION_TOTAL_UNKNOWN"))
    }

    @Test fun storedTimesReadToTheMillisecondAndNoneIsNull() = runTest {
        assertEquals(
            listOf(Answered(1_764_579_600_000L), Answered(1_764_579_600_500L), Answered(null)),
            engine.documentInstantsMs(listOf(JsonPrimitive("2025-12-01T09:00:00Z"), JsonPrimitive(1_764_579_600_500L), null)),
        )
    }

    @Test fun aRevisionIsDueOnlyOnAnExportedSheetWhoseBookingsChanged() = runTest {
        val versions = chain(base to exported)
        val due = engine.timesheetRevisionDue(versions, json("""{"changed":true,"exported":true}"""))!!
        assertEquals(true, due.flag("due"))
        assertEquals("REV 1", due.word("label"))
        assertEquals("${base}_rev1", due.word("documentId"))
        assertTrue(due.word("message").isNotBlank())
        val not = engine.timesheetRevisionDue(versions, JsonNull)!!
        assertEquals(false, not.flag("due"))
        assertEquals(JsonNull, not["message"])
    }

    /** The current run, the ones before it, a window the organisation used before, and a sheet's own run; newest first, once each. */
    @Test fun thePaymentRunsAreTheOrganisationsAndThoseOfTheSheets() = runTest {
        val invoicing = engine.parseInvoicing(json("""{"paymentRunMode":"recurring_timeframe","recurringRunStartDay":"monday","recurringRunEndDay":"sunday"}"""))!!
        val runs = engine.selectableTimesheetPaymentRunPeriods(invoicing, listOf("2026-11-01" to "2026-11-09", "2026-11-30" to "2026-12-06"), "2026-12-08", zone)!!
            .map { it.word("startDayKey") to it.word("endDayKey") }
        assertEquals(listOf("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06"), runs.take(2))
        assertTrue("a sheet's own run stays selectable", ("2026-11-01" to "2026-11-09") in runs)
        assertEquals(runs.distinct(), runs)
        assertEquals(runs.sortedWith(compareByDescending<Pair<String, String>> { it.first }.thenByDescending { it.second }), runs)
    }

    /**
     * My Timesheets lists a run nobody opened (iOS `selectablePayPeriods(settings:)`): 120 back. A schedule the organisation used
     * before lists the runs of its own time (1.201.0): half months that ended before 5 October, the day it was changed. Then weeks,
     * and each day is on one run (1.204.0): of the week from 28 September only the days the half month before did not have.
     */
    @Test fun runsWithNoSheetAreGivenForThisScheduleAndTheOneBefore() = runTest {
        val weekly = """"paymentRunMode":"recurring_timeframe","recurringRunStartDay":"monday","recurringRunEndDay":"sunday""""
        suspend fun runs(more: String) = engine.selectableTimesheetPaymentRunPeriods(engine.parseInvoicing(json("{$weekly$more}"))!!, emptyList(), "2026-12-08", zone)!!
            .map { it.word("startDayKey") to it.word("endDayKey") }
        val alone = runs("")
        assertEquals(121, alone.size)
        assertEquals("2026-12-07" to "2026-12-13", alone.first())
        val before = runs(""","paymentRunHistory":[{"paymentRunMode":"date_ranges","paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"recordedAtDayKey":"2026-10-05"}]""")
        val weeks = before.takeWhile { it in alone }
        assertEquals("this schedule's weeks", alone.take(weeks.size), weeks)
        assertEquals("the first whole week", "2026-10-05" to "2026-10-11", weeks.last())
        assertEquals(
            "the week cut short, then the schedule before",
            listOf("2026-10-01" to "2026-10-04", "2026-09-16" to "2026-09-30", "2026-09-01" to "2026-09-15", "2026-08-16" to "2026-08-31"), before.drop(weeks.size).take(4),
        )
        assertTrue("no week of the time before this schedule", before.drop(weeks.size).none { it in alone })
        assertTrue("no day on two runs", before.zipWithNext().all { (later, earlier) -> earlier.second < later.first })
    }

    private suspend fun step(sheet: String, more: String = ""): JsonObject = engine.timesheetNextStep(
        json("""{"sheet":$sheet,"viewerRole":"person","selfSigned":false,"change":null,"revision":{"due":false,"label":null},"revisionLabel":null,"lineManagerName":"Mia Manager","hasInvoiceDays":true,"hasLineManager":true$more}"""),
    )!!

    @Test fun theNextStepSaysWhoseTurnItIs() = runTest {
        val sign = step("{}")
        assertEquals(listOf("Your turn: sign your timesheet", "action", "person"), listOf("text", "tone", "whoseTurn").map { sign.word(it) })
        assertEquals(true, sign.flag("viewerActs"))
        val waiting = step("""{"operativeSignedAt":"2026-11-30T09:00:00Z","operativeSignedByName":"Ollie Op"}""")
        assertEquals(listOf("Waiting for Mia Manager to sign off", "waiting"), listOf("text", "tone").map { waiting.word(it) })
        val off = step("{$signed}")
        assertEquals("Signed off — next: generate your timesheet", off.word("text"))
        assertEquals(true, off.flag("generateInvoice"))
        assertEquals("done", step("""{$signed,"exportedAt":"2026-12-02T09:00:00Z"}""").word("tone"))
        assertEquals(
            "Your turn: review and sign the update to your exported timesheet (REV 1)",
            step("""{$signed,"exportedAt":"2026-12-02T09:00:00Z"}""", ""","revision":{"due":true,"label":"REV 1"}""").word("text"),
        )
    }

    @Test fun aSheetWhoseSignedBookingIsGoneListsItsChange() = runTest {
        // The record of what was signed counts only for the signature it was stored with (`operativeSignedBookingsSignedAt`).
        val sheet = """{"operativeSignedAt":"2026-11-30T09:00:00Z","operativeSignedByName":"Ollie Op","operativeSignedBookingsSignedAt":"2026-11-30T09:00:00Z","operativeSignedBookings":[{"bookingId":"b1","collection":"bookings","dayKey":"2026-11-24","fingerprint":"f1"}]}"""
        val details = engine.signedTimesheetChangeDetails(json(
            """{"sheet":$sheet,"liveLines":[],"liveBookings":[],"personIds":["ollie"],"liveLoaded":true,"selfSigned":false,"jobs":[],"timeZone":"$zone","entryOptions":{"entryFingerprints":{},"exportedAtStored":false},"currency":"GBP","viewerIsReviewer":false}""",
        ))!!
        assertEquals("Changed since you signed", details.word("heading"))
        assertEquals(1, details.getValue("rows").jsonArray.size)
        // Before the bookings have loaded nothing is called a change.
        val waiting = engine.signedTimesheetChangeDetails(json(
            """{"sheet":$sheet,"liveLines":[],"liveBookings":null,"personIds":["ollie"],"liveLoaded":false,"selfSigned":false,"jobs":[],"timeZone":"$zone","currency":"GBP"}""",
        ))!!
        assertEquals(0, waiting.getValue("rows").jsonArray.size)
    }

    @Test fun theLineManagersNameComesFromTheRoster() = runTest {
        val roster = listOf(json("""{"id":"mia","firstName":"Mia","surname":"Manager","email":"mia@example.test"}"""))
        val known = engine.lineManagerSummary(json("""{"id":"ollie","assignedManagerUserIds":["mia"]}"""), roster)!!
        val row = known.getValue("ids").jsonArray.single().jsonObject
        assertEquals("Mia Manager", row.word("name"))
        assertEquals(true, row.flag("resolved"))
        assertEquals(0, engine.lineManagerSummary(json("""{"id":"ollie"}"""), roster)!!.getValue("ids").jsonArray.size)
    }

    @Test fun approvedLeaveInThePayRunIsOneLineADayWithoutBankHolidays() = runTest {
        val records = listOf(
            json("""{"id":"h1","startDayKey":"2026-12-03","endDayKey":"2026-12-07","timeSlot":"FULL DAY","status":"approved"}"""),
            json("""{"id":"h2","startDayKey":"2026-12-02","endDayKey":"2026-12-02","timeSlot":"AM","status":"approved"}"""),
            json("""{"id":"h3","startDayKey":"2026-12-01","endDayKey":"2026-12-01","timeSlot":"FULL DAY","status":"pending"}"""),
        )
        val lines = engine.timesheetLeaveLines(records, "2026-11-30", "2026-12-06", zone, listOf("2026-12-04"))!!
        assertEquals(listOf("2026-12-02" to "Annual leave (AM)", "2026-12-03" to "Annual leave (full day)"), lines.map { it.word("dayKey") to it.word("label") })
        assertNull("the clock times need the working day, which cannot be passed", lines[0]["timeRange"])
    }

    private suspend fun recent(invoicing: JsonObject) = engine.selectableTimesheetPaymentRunPeriods(invoicing, emptyList(), "2026-12-08", zone, lookback = 2)
        ?.map { it.word("startDayKey") to it.word("endDayKey") }

    @Test fun theRecentPayRunsAreThisOneAndTheOnesBefore() = runTest {
        val invoicing = engine.parseInvoicing(json("""{"paymentRunMode":"recurring_timeframe","recurringRunStartDay":"monday","recurringRunEndDay":"sunday"}"""))!!
        assertEquals(
            listOf("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-23" to "2026-11-29"),
            recent(invoicing),
        )
    }

    /** 1.200.0 (§4.5): a weekly run of fewer than seven days has its earlier runs too. */
    @Test fun aMondayToFridayRunHasTheOnesBeforeIt() = runTest {
        val invoicing = engine.parseInvoicing(json("""{"paymentRunMode":"recurring_timeframe","recurringRunStartDay":"monday","recurringRunEndDay":"friday"}"""))!!
        assertEquals(
            listOf("2026-12-07" to "2026-12-11", "2026-11-30" to "2026-12-04", "2026-11-23" to "2026-11-27"),
            recent(invoicing),
        )
    }

    @Test fun theListsLookAtTheRulebooksNumberOfPayRuns() = runTest {
        assertEquals(6, engine.timesheetChangeScanRuns())
    }

    @Test fun someoneWhoHasLeftIsNamedByTheirRecordElseByTheirId() = runTest {
        val people = engine.parseFormerPeople(listOf(StoredDocument("jane", json("""{"displayName":"Jane Smith","personIds":["jane","old-jane"]}"""))))!!
        assertEquals("Jane Smith", engine.formerPersonForId("OLD-JANE", people)!!.value!!.word("displayName"))
        assertEquals(Answered<JsonObject>(null), engine.formerPersonForId("nobody", people))
        assertEquals("Former: Jane Smith", engine.formerPersonLabel("Jane Smith"))
        assertEquals("6A9632BA", engine.bookingPersonIdHint("6a9632ba-1111"))
        assertEquals(listOf("Unknown person", "Former person", "deletedPeople"), listOf("UNKNOWN_BOOKING_PERSON_LABEL", "FORMER_PERSON_CHIP", "DELETED_PEOPLE_COLLECTION").map { engine.textConstant(it) })
    }

    @Test fun aLeaveLinesTimesAreTheWorkingDayInEffectThatDay() = runTest {
        val state = engine.parsePayrollTimePolicyState(json("{}"), zone)!!
        assertEquals(
            listOf("07:30–16:00", "07:30–11:45", "11:45–16:00"),
            engine.leaveSlotClockRanges(listOf("2026-12-01" to "FULL DAY", "2026-12-02" to "AM", "2026-12-02" to "PM"), state, zone),
        )
        assertEquals(emptyList<String>(), engine.leaveSlotClockRanges(emptyList(), state, zone))
    }

    @Test fun aLateExtrasFingerprintHasItsOwnKey() = runTest {
        val map = engine.timesheetLateExtraFingerprintMap(listOf(json("""{"id":"E1","kind":"expense","reviewFingerprint":"f1"}""")))!!
        assertEquals("f1", (map.values.single() as JsonPrimitive).content)
        assertTrue("${map.keys}", map.keys.single() != "e1")
        assertEquals(JsonObject(emptyMap()), engine.timesheetLateExtraFingerprintMap(emptyList()))
    }
}
