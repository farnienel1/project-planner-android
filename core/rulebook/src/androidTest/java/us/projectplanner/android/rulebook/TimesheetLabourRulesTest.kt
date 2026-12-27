package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The own timesheet's labour wrappers (TimesheetLabourRules.kt, rulebook 1.136.0 / 1.139.0) against the real packed
 * rulebook. Each expected value is what node answered for the same input against `canonical-business.js` 1.139.0; the
 * `timesheetPayrollLines` and `signedTimesheetChangeForPeriod` cases are the `ruleCalls` of CrossPlatformContract.json.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetLabourRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun contract(function: String, name: String): Pair<JsonObject, kotlinx.serialization.json.JsonElement> {
        val call = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .first { it["function"]?.jsonPrimitive?.content == function && it["name"]?.jsonPrimitive?.content?.startsWith(name) == true }
        return call.getValue("input").jsonObject to call.getValue("expected")
    }

    @Test fun theLinesAreTheContractsLines() = runTest {
        val (input, expected) = contract("timesheetPayrollLines", "labour, a row id")
        assertEquals(expected, engine.timesheetPayrollLines(input))
    }

    @Test fun theChangeStateIsTheContracts() = runTest {
        for (name in listOf("signed, nothing changed", "a booking moved", "bookings not loaded")) {
            val (input, expected) = contract("signedTimesheetChangeForPeriod", name)
            assertEquals(name, expected, engine.signedTimesheetChangeForPeriod(input))
        }
        // An unsigned sheet has no change answer at all.
        val (input, _) = contract("signedTimesheetChangeForPeriod", "signed, nothing changed")
        assertEquals(JsonNull, engine.signedTimesheetChangeForPeriod(JsonObject(input + ("sheet" to JsonObject(emptyMap())))))
    }

    /** Every contract sample of the days somebody was booked while they were a manager (1.183.0), through the wrapper. */
    @Test fun theManagerDaysOnAnOwnSheetAreTheContracts() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it["function"]?.jsonPrimitive?.content == "ownTimesheetManagerBookings" }
        assertEquals("samples in the contract", 7, samples.size)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.ownTimesheetManagerBookings(
                personId = input.getValue("personId").jsonPrimitive.content,
                sheet = input["sheet"] as? JsonObject,
                change = input["change"] as? JsonObject,
                otherSheets = (input["otherSheets"] as? JsonArray)?.map { it.jsonObject },
                managerSiteBookings = input.getValue("managerSiteBookings").jsonArray.map { it.jsonObject },
            )
            assertEquals(sample.getValue("name").jsonPrimitive.content, sample["expected"], answer?.let(::JsonArray))
        }
    }

    @Test fun linesShowBookingByBookingDayByDay() = runTest {
        val lines = objsOf(
            """[{"id":"a-ot","bookingId":"op-A","bookingCollection":"bookings","dayKey":"2026-11-03","isOvertimeLine":true,"paidHours":3,"amount":50,"details":"16:00–19:00","bookingStartTime":"07:30","bookingEndTime":"19:00"},
               {"id":"a","bookingId":"op-A","bookingCollection":"bookings","dayKey":"2026-11-03","isOvertimeLine":false,"paidHours":8,"amount":200,"details":"07:30–16:00","bookingStartTime":"07:30","bookingEndTime":"19:00"},
               {"id":"b","bookingId":"op-B","bookingCollection":"bookings","dayKey":"2026-11-02","isOvertimeLine":false,"paidHours":8,"amount":200,"details":"FULL DAY"}]""",
        )
        assertEquals(listOf(2, 1, 0), engine.timesheetLineDisplayOrder(lines))
        assertEquals(emptyList<Int>(), engine.timesheetLineDisplayOrder(emptyList()))
    }

    @Test fun anEmptyStandardPartIsKeptBackOnlyWhenAsked() = runTest {
        val lines = objsOf(
            """[{"id":"z","bookingId":"op-Z","bookingCollection":"bookings","dayKey":"2026-11-07","isOvertimeLine":false,"paidHours":0,"amount":0,"details":"07:30–16:00"},
               {"id":"z-ot","bookingId":"op-Z","bookingCollection":"bookings","dayKey":"2026-11-07","isOvertimeLine":true,"paidHours":3,"amount":50,"details":"16:00–19:00"}]""",
        )
        assertEquals(listOf(1), engine.timesheetLineDisplayOrder(lines))
        assertEquals(listOf(0, 1), engine.timesheetLineDisplayOrder(lines, hideEmptyStandardParts = false))
        assertEquals(listOf(true), engine.timesheetLineIsEmptyStandardParts(listOf(0), lines))
        // Without its (declined) overtime line it is not an empty part: `timesheetLineShownDeclined`.
        assertEquals(listOf(false), engine.timesheetLineIsEmptyStandardParts(listOf(0), lines.take(1)))
    }

    @Test fun aNamedSlotReadsAsItsWindow() = runTest {
        val (input, _) = contract("timesheetPayrollLines", "labour, a row id")
        val policy = input.getValue("policyState").jsonObject
        assertEquals(
            objsOf("""[{"title":"J-1 · Station Rd","times":"Full day 07:30–16:00"},{"title":"Working from home","times":"07:30–16:00"}]"""),
            engine.timesheetLineDisplays(
                objsOf(
                    """[{"jobNumber":"J-1","projectName":"Station Rd","details":"FULL DAY","dayKey":"2026-11-02"},
                       {"jobNumber":"—","projectName":"Working from home","details":"07:30–16:00","dayKey":"2026-11-04"}]""",
                ),
                policy,
            ),
        )
    }

    @Test fun theReadinessWords() = runTest {
        assertEquals(objOf("""{"ready":true,"failed":false,"message":null}"""), engine.timesheetSnapshotReady(true, false, true, true))
        assertEquals(objOf("""{"ready":false,"failed":false,"message":"Loading bookings…"}"""), engine.timesheetSnapshotReady(false, false, true, true))
        assertEquals(
            objOf("""{"ready":false,"failed":true,"message":"Could not load the bookings for this timesheet, so it cannot be signed yet. Check your connection and try again."}"""),
            engine.timesheetSnapshotReady(false, true, true, true),
        )
        assertEquals(objOf("""{"ready":false,"failed":false,"message":"Loading pay settings and rate history…"}"""), engine.timesheetSnapshotReady(true, false, true, false))
    }

    @Test fun overtimeWording() = runTest {
        assertEquals(
            listOf("3h × 2 = 6h · 6h × £33.75/h = £202.50 (£270.00/day ÷ 8h)", null),
            engine.liveDayRateOvertimeTexts(
                objsOf(
                    """[{"paidHours":3,"multiplier":2,"dayRate":270,"dayRateHours":8,"amount":202.5},
                       {"paidHours":3,"multiplier":2,"dayRate":270,"dayRateHours":8,"amount":999}]""",
                ),
                "GBP",
            ),
        )
        assertEquals(
            listOf(objOf("""{"clockHours":6.5,"multiplier":2,"breakHours":0.5}"""), null),
            engine.parseMultipliedHoursTexts(listOf("6.5h × 2 − 0.5h break = 12.5h", "16:00–19:00")),
        )
        assertEquals("6.5h × 2 − 0.5h break = 12.5h", engine.multipliedHoursText(objOf("""{"clockHours":6.5,"multiplier":2,"breakHours":0.5}""")))
        assertEquals("Overlaps another booking — check with your manager", engine.overlappingBookingNote(false))
    }

    @Test fun lineReviewsAndFingerprints() = runTest {
        assertEquals(
            listOf(objOf("""{"decision":"edited","revisedAmount":150}"""), JsonNull),
            engine.payrollLineReviews(
                objOf("""{"A":{"decision":"edited","revisedAmount":150}}"""),
                objsOf("""[{"id":"a"},{"id":"zzz"}]"""),
            ),
        )
        // A review made against a booking that has changed since is stale.
        assertEquals(
            listOf(JsonNull),
            engine.payrollLineReviews(objOf("""{"a":{"decision":"declined","reviewedBookingFingerprint":"x"}}"""), objsOf("""[{"id":"a","bookingFingerprint":"y"}]""")),
        )
        assertEquals(objOf("""{"e-1":"fp"}"""), engine.timesheetEntryFingerprintMap(objsOf("""[{"id":"E-1","reviewFingerprint":"fp"},{"id":"x"}]""")))
    }

    @Test fun payInputs() = runTest {
        assertEquals(objOf("""{"kind":"all"}"""), engine.rateHistoryQueryPlan(objOf("""{"id":"U-1"}"""), objsOf("""[{"id":"U-1"}]"""), emptyList(), privatePay = false))
        assertEquals(
            objsOf("""[{"id":"h1","userId":"U-1","operativeId":null,"dayRate":270,"cleared":false,"payBasis":"day","effectiveAt":1793664000000,"createdAt":1793500000000,"effectiveDayKey":"2026-11-03"}]"""),
            engine.parsePayRateHistoryDocuments(
                listOf(
                    StoredDocument("h1", objOf("""{"userId":"U-1","dayRate":270,"payBasis":"day","effectiveAt":{"seconds":1793664000,"nanoseconds":0},"createdAt":{"seconds":1793500000}}""")),
                    StoredDocument("bad", JsonObject(emptyMap())),
                ),
                zone,
            ),
        )
        assertEquals(
            listOf("2026-11-01", "2026-11-02", "2026-11-03"),
            engine.timesheetDaysForPerson(
                objOf("""{"id":"U-1","email":"a@b.c","employmentType":"paye","employmentTypeTransitionFrom":"self_employed","employmentTypeEffectiveAt":1793750400000}"""),
                "2026-11-01", "2026-11-05", zone,
            ),
        )
        // 1.201.0: a new entry starts on a day that counts: today, else the last one before it, else the first.
        val counts = listOf("2026-11-01", "2026-11-02", "2026-11-03")
        assertEquals(
            listOf("2026-11-02", "2026-11-03", "2026-11-01", "2026-11-20"),
            listOf(
                engine.timesheetEntryStartDayKey("2026-11-02", counts), engine.timesheetEntryStartDayKey("2026-11-20", counts),
                engine.timesheetEntryStartDayKey("2026-10-30", counts), engine.timesheetEntryStartDayKey("2026-11-20", emptyList()),
            ),
        )
        val state = engine.parsePayrollTimePolicyState(JsonObject(emptyMap()), zone)
        assertEquals(JsonPrimitive("07:30"), state?.get("current")?.jsonObject?.get("standardDayStart"))
        assertNull(state?.get("prior")?.takeUnless { it == JsonNull })
    }

    @Test fun totalsAreTheRulebooks() = runTest {
        val (input, _) = contract("timesheetPayrollLines", "labour, a row id")
        val lines = engine.timesheetPayrollLines(input)!!["lines"] as JsonArray
        val totals = engine.timesheetTotals(JsonObject(mapOf(
            "sheet" to objOf("""{"expenseEntries":[{"id":"E-1","title":"Parking","amount":12,"managerDecision":"approved"}]}"""),
            "payrollLines" to lines,
            "extrasMode" to JsonPrimitive("raw"),
            "timeZone" to JsonPrimitive(zone),
        )))
        assertEquals(JsonPrimitive(997.5), totals?.get("labour"))
        assertEquals(JsonPrimitive(12), totals?.get("extras"))
        assertEquals(JsonPrimitive(1009.5), totals?.get("total"))
        assertEquals(JsonPrimitive("live"), totals?.get("source"))
    }
}
