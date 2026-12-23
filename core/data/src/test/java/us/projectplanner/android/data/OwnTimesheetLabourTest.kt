package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/*
 * The person's own labour lines (parity A65, rulebook 1.136.0 P232) with a stand-in engine. The canned lines, displays
 * and overtime text are what the packed canonical-business.js (1.139.0) answers, checked with node, for the
 * `timesheetPayrollLines` sample "labour, a row id, own rate, rate change, working from home" of CrossPlatformContract.json;
 * the real engine answers every wrapper on the emulator (core/rulebook TimesheetLabourRulesTest).
 */

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

private const val LINES = """{"lines":[{"id":"op-B-1-normal","dayKey":"2026-11-02","jobNumber":"J-1","projectName":"Station Rd","details":"FULL DAY","paidHours":8,"payrollBasis":"dayRate","dayRate":255,"hourlyRate":null,"standardDayHours":8,"amount":255,"isPayeDay":false,"isOvertimeLine":false,"hasRate":true,"isOverlapping":false},{"id":"op-B-2-normal","dayKey":"2026-11-03","jobNumber":"J-1","projectName":"Station Rd","details":"07:30–16:00","paidHours":8,"payrollBasis":"dayRate","dayRate":270,"hourlyRate":null,"standardDayHours":8,"amount":270,"isPayeDay":false,"isOvertimeLine":false,"hasRate":true,"isOverlapping":false},{"id":"op-B-2-ot","dayKey":"2026-11-03","jobNumber":"J-1","projectName":"Station Rd (Overtime)","details":"16:00–19:00","paidHours":3,"payrollBasis":"dayRate","dayRate":540,"hourlyRate":null,"standardDayHours":8,"otMultiplier":2,"otBaseRate":270,"amount":202.5,"isPayeDay":false,"isOvertimeLine":true,"hasRate":true,"isOverlapping":false},{"id":"mgr-M-1-normal","dayKey":"2026-11-04","jobNumber":"—","projectName":"Working from home","details":"FULL DAY","paidHours":8,"payrollBasis":"dayRate","dayRate":270,"hourlyRate":null,"standardDayHours":8,"amount":270,"isPayeDay":false,"isOvertimeLine":false,"hasRate":true,"isOverlapping":true}],"shiftCount":3,"totalHours":30,"overtimeHours":3,"baseAmount":795,"overtimeAmount":202.5,"calculationFailed":false}"""

private val DISPLAYS = mapOf(
    "op-B-1" to """{"title":"J-1 · Station Rd","times":"Full day 07:30–16:00"}""",
    "07:30–16:00" to """{"title":"J-1 · Station Rd","times":"07:30–16:00"}""",
    "16:00–19:00" to """{"title":"J-1 · Station Rd (Overtime)","times":"16:00–19:00"}""",
    "Working from home" to """{"title":"Working from home","times":"Full day 07:30–16:00"}""",
)

private const val OT_TEXT = "3h × 2 = 6h · 6h × £33.75/h = £202.50 (£270.00/day ÷ 8h)"
private const val CHANGED = "One or more bookings have changed since you signed your timesheet. Please review and sign again, or speak to your line manager if something isn't correct."

/** Answers by function name; a name it does not know gets no answer. Records each call's arguments. */
private class LabourCanned(val answers: Map<String, (JsonArray) -> JsonElement?>) : RulebookEngine {
    val calls = mutableListOf<Pair<String, JsonArray>>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = one(function, args)
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { one(it.function, it.args) }
    private fun one(function: String, args: JsonArray): RuleAnswer {
        calls += function to args
        return answers[function]?.invoke(args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned")
    }
    fun argsOf(function: String) = calls.filter { it.first == function }.map { it.second }
}

private fun money(args: JsonArray) = JsonPrimitive("£%.2f".format(java.util.Locale.UK, args[0].jsonPrimitive.doubleOrNull ?: 0.0))

private fun totals(labour: Double, extras: Double, submittedExtras: Double, total: Double, source: String = "live") =
    json("""{"labour":$labour,"extras":$extras,"submittedExtras":$submittedExtras,"total":$total,"source":"$source"}""")

private fun answers(
    ready: String = """{"ready":true,"failed":false,"message":null}""",
    lines: String = LINES,
    change: JsonElement = JsonNull,
    review: (String) -> JsonElement = { JsonNull },
    owner: (JsonObject) -> JsonElement = { totals(997.5, 0.0, 0.0, 997.5) },
): Map<String, (JsonArray) -> JsonElement?> = mapOf(
    "timesheetSnapshotReady" to { _ -> json(ready) },
    "parsePayrollTimePolicyState" to { _ -> json("""{"current":{"standardPaidHours":8},"prior":null,"effectiveFrom":null,"scheduled":null}""") },
    "timesheetPayrollLines" to { _ -> json(lines) },
    "signedTimesheetChangeForPeriod" to { _ -> change },
    "payrollLineReview" to { a -> review(a[1].jsonPrimitive.content) },
    "timesheetEntryEffectiveAmount" to { a ->
        when (a[0].jsonPrimitive.content) {
            "declined" -> JsonPrimitive(0.0)
            "edited" -> a[1]
            else -> a[2]
        }
    },
    // The canned lines are already in the rulebook's order.
    "timesheetLineDisplayOrder" to { a -> a[0] },
    "timesheetLineDisplay" to { a ->
        val line = a[0].jsonObject
        val details = line["details"]?.jsonPrimitive?.content.orEmpty()
        val key = when {
            line["projectName"]?.jsonPrimitive?.content == "Working from home" -> "Working from home"
            details == "FULL DAY" -> "op-B-1"
            else -> details
        }
        json(DISPLAYS.getValue(key))
    },
    "parseMultipliedHoursText" to { _ -> JsonNull },
    "liveDayRateOvertimeText" to { _ -> json("""{"text":"$OT_TEXT"}""") },
    "multipliedHoursText" to { _ -> JsonPrimitive("3h × 2 = 6h") },
    "timesheetDaysForPerson" to { _ -> JsonArray(listOf(JsonPrimitive("2026-11-02"))) },
    "timesheetEntryFingerprintMap" to { _ -> JsonObject(emptyMap()) },
    "timesheetTotals" to { a -> owner(a[0].jsonObject) },
    "formatMoney" to ::money,
    "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("The timesheet lines could not be worked out.") },
    "SIGNED_TIMESHEET_CHANGED_MESSAGE" to { _ -> JsonPrimitive(CHANGED) },
    "overlappingBookingNote" to { _ -> JsonPrimitive("Overlaps another booking — check with your manager") },
)

private val inputs = OwnLabourInputs(
    person = json("""{"id":"U-1","email":"sam@x.com","employmentType":"self_employed","payBasis":"day","dayRate":255,"employmentTypeEffectiveAtMs":1793577600000}""").jsonObject,
    payProfile = null,
    aliasUserIds = null,
    roster = emptyList(),
    bookings = listOf(json("""{"id":"B-1","operativeId":"u-1","projectId":"job-1","dateMs":1793577600000,"timeSlot":"FULL DAY","createdAtMs":1793350800000}""").jsonObject),
    managerSiteBookings = emptyList(),
    operatives = emptyList(),
    jobs = listOf(json("""{"id":"job-1","jobNumber":"J-1","siteName":"Station Rd","clientName":"x"}""").jsonObject),
    payRateHistory = emptyList(),
    organization = JsonObject(emptyMap()),
    bookingsLoaded = true,
    bookingsFailed = false,
    bookingsFromServer = true,
    payProfileLoaded = true,
    rateHistoryLoaded = true,
)

private val unsigned = JsonObject(emptyMap())

class OwnTimesheetLabourTest {
    private suspend fun build(
        engine: LabourCanned,
        sheet: JsonObject = unsigned,
        managerSigned: Boolean = false,
        operativeSigned: Boolean = false,
        revision: Int = 0,
    ) = OwnTimesheetLabour(engine, "Europe/London").build(
        inputs, sheet, "2026-11-01", "2026-11-15", "GBP",
        managerSigned = managerSigned, operativeSigned = operativeSigned, selfSigned = false, revision = revision,
    )

    @Test fun whileThePayInputsLoadTheCardSaysSoAndNothingIsPriced() = runTest {
        val engine = LabourCanned(answers(ready = """{"ready":false,"failed":false,"message":"Loading pay settings and rate history…"}"""))
        assertEquals(SheetLabour.Waiting("Loading pay settings and rate history…", failed = false), build(engine))
        assertTrue(engine.argsOf("timesheetPayrollLines").isEmpty())
    }

    @Test fun aFailedReadSaysItFailed() = runTest {
        val engine = LabourCanned(answers(ready = """{"ready":false,"failed":true,"message":"Bookings could not be loaded."}"""))
        assertEquals(SheetLabour.Waiting("Bookings could not be loaded.", failed = true), build(engine))
    }

    @Test fun linesTheRulesCannotWorkOutAreNeverShownAsZero() = runTest {
        val engine = LabourCanned(answers(lines = """{"lines":[],"calculationFailed":true}"""))
        assertEquals(SheetLabour.Failed("The timesheet lines could not be worked out."), build(engine))
    }

    @Test fun noEngineAnswerIsRulesUnavailable() = runTest {
        assertNull(build(LabourCanned(answers() - "timesheetTotals")))
        assertNull(build(LabourCanned(answers() - "timesheetSnapshotReady")))
    }

    @Test fun anUnsignedSheetShowsEachLineAsTheRulebookWordsIt() = runTest {
        val engine = LabourCanned(answers())
        val ready = build(engine) as SheetLabour.Ready
        assertEquals(listOf("op-B-1-normal", "op-B-2-normal", "op-B-2-ot", "mgr-M-1-normal"), ready.lines.map { it.id })
        val first = ready.lines[0]
        assertEquals("J-1 · Station Rd", first.title)
        assertEquals("Full day 07:30–16:00", first.times)
        assertEquals("8h", first.hours)
        assertEquals(SheetLineRate.PerDay("£255.00"), first.rate)
        assertEquals("£255.00", first.amount)
        assertNull(first.overtimeText)
        assertFalse(first.removed)
        // A day-rate overtime line reads in hours (`liveDayRateOvertimeText`).
        assertEquals(OT_TEXT, ready.lines[2].overtimeText)
        assertTrue(ready.lines[3].overlapping)
        assertEquals(listOf(SheetNotice("overlap", "Overlaps another booking — check with your manager")), ready.notices)
        assertEquals(SheetLabourTotals("£997.50", null, null, "£997.50", managerSigned = false, includesAdjustments = false), ready.totals)
        // Nobody signed: no change check; the owner's totals are the raw ones.
        assertTrue(engine.argsOf("signedTimesheetChangeForPeriod").isEmpty())
        assertEquals("raw", engine.argsOf("timesheetTotals").first()[0].jsonObject["extrasMode"]?.jsonPrimitive?.content)
    }

    @Test fun theRuleGetsTheReadersRowsWithTheirInstantsNamedAsItReadsThem() = runTest {
        val engine = LabourCanned(answers())
        build(engine)
        val input = engine.argsOf("timesheetPayrollLines").single()[0].jsonObject
        val booking = (input["bookings"] as JsonArray)[0].jsonObject
        assertEquals(JsonPrimitive(1793577600000), booking["date"])
        assertEquals(JsonPrimitive(1793350800000), booking["createdAt"])
        assertEquals(JsonPrimitive(1793577600000), input["person"]!!.jsonObject["employmentTypeEffectiveAt"])
        assertEquals(json("""{"id":"job-1","jobNumber":"J-1","siteName":"Station Rd"}"""), (input["jobs"] as JsonArray)[0])
        assertEquals(json("""{"startDayKey":"2026-11-01","endDayKey":"2026-11-15"}"""), input["period"])
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
        assertFalse(input.containsKey("aliasUserIds"))
    }

    @Test fun bookingsChangedSinceSigningAskThePersonToSignAgainAndPriceTheSheetLive() = runTest {
        val change = json("""{"changed":true,"reopened":true,"waitingFor":"person","bookingsChanged":true,"message":"$CHANGED"}""")
        val engine = LabourCanned(answers(change = change))
        val sheet = json("""{"operativeSignedAt":{"seconds":1795251600},"weeklyReportOverride":{"lines":[]}}""").jsonObject
        val ready = build(engine, sheet = sheet, operativeSigned = true) as SheetLabour.Ready
        assertTrue(ready.mustSignAgain)
        assertEquals(SheetNotice("change", CHANGED), ready.notices.first())
        val asked = engine.argsOf("signedTimesheetChangeForPeriod").single()[0].jsonObject
        assertEquals(sheet, asked["sheet"])
        assertEquals(JsonPrimitive(true), asked["liveLoaded"])
        // iOS `draftForFigures`: the stale signed copy is not what the figures read.
        assertFalse(engine.argsOf("timesheetTotals").first()[0].jsonObject["sheet"]!!.jsonObject.containsKey("weeklyReportOverride"))
    }

    @Test fun beforeTheBookingsCameFromTheServerTheChangeCheckIsToldSo() = runTest {
        val engine = LabourCanned(answers())
        OwnTimesheetLabour(engine, "Europe/London").build(
            inputs.copy(bookingsFromServer = false), json("""{"operativeSignedAt":1}""").jsonObject, "2026-11-01", "2026-11-15", "GBP",
            managerSigned = false, operativeSigned = true, selfSigned = false, revision = 0,
        )
        assertEquals(JsonPrimitive(false), engine.argsOf("signedTimesheetChangeForPeriod").single()[0].jsonObject["liveLoaded"])
    }

    @Test fun onceTheLineManagerSignedTheirLabourDecisionsShow() = runTest {
        val engine = LabourCanned(answers(
            review = { id -> if (id == "op-B-1-normal") json("""{"decision":"declined","revisedAmount":null}""") else JsonNull },
            owner = { totals(742.5, 12.0, 20.0, 754.5, "override") },
        ))
        val sheet = json("""{"managerSignedAt":1,"payrollLineReviews":{"op-B-1-normal":{"decision":"declined"}}}""").jsonObject
        val ready = build(engine, sheet = sheet, managerSigned = true, operativeSigned = true) as SheetLabour.Ready
        val declined = ready.lines.first()
        assertTrue(declined.removed)
        assertEquals("declined", declined.decision)
        assertEquals("£0.00", declined.adjustedAmount)
        assertEquals("£255.00", declined.amount)
        assertNull(ready.lines[1].adjustedAmount)
        assertEquals("£12.00", ready.totals.extras)
        assertEquals("£20.00", ready.totals.submittedExtras)
        assertTrue(ready.totals.managerSigned)
        // The as-entered figures are asked with no labour reviews; both totals came back the same canned answer here.
        val submitted = engine.argsOf("timesheetTotals")[1][0].jsonObject
        assertEquals(JsonObject(emptyMap()), submitted["sheet"]!!.jsonObject["payrollLineReviews"])
        assertEquals("decided", engine.argsOf("timesheetTotals")[0][0].jsonObject["extrasMode"]?.jsonPrimitive?.content)
    }

    @Test fun hoursReadWithoutTrailingZeros() {
        assertEquals("8h", OwnTimesheetLabour.hoursText(8.0))
        assertEquals("5.25h", OwnTimesheetLabour.hoursText(5.25))
        assertEquals("7.5h", OwnTimesheetLabour.hoursText(7.5))
    }
}
