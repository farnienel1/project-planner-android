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
import kotlinx.serialization.json.jsonArray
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
import us.projectplanner.android.rulebook.TimesheetDecisionsApply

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
    json("""{"labour":$labour,"priceWork":0,"expenses":$extras,"extras":$extras,"submittedExtras":$submittedExtras,"total":$total,"source":"$source"}""")

private const val SHEET = "timesheet_u-1_1793491200"
private const val EXTRAS = "Extras (price work & expenses)"
private const val NOTE = "Includes line manager adjustments"

/** `timesheetTotalsShown`'s answer around [totals], for a sheet whose entries the line manager changed or did not. */
private fun totalsShown(
    totals: JsonObject, managerSigned: Boolean,
    listed: Boolean = totals["extras"] != JsonPrimitive(0.0) || totals["submittedExtras"] != JsonPrimitive(0.0),
): JsonElement {
    val changed = managerSigned && totals["extras"] != totals["submittedExtras"]
    return JsonObject(mapOf(
        "totals" to totals,
        "extrasLabel" to JsonPrimitive(if (managerSigned) "Approved extras" else EXTRAS),
        "extras" to totals.getValue("extras"),
        "extrasShown" to JsonPrimitive(listed),
        "extrasWas" to if (changed) totals.getValue("submittedExtras") else JsonNull,
        "note" to if (changed) JsonPrimitive(NOTE) else JsonNull,
    ))
}

/** `timesheetLineAmountShown`'s answers for the lines these tests hold: undecided, or declined by a line manager who signed. */
private fun amountShown(input: JsonObject): JsonElement {
    val declined = input["decision"] == JsonPrimitive("declined") && input["decisionsApply"] == JsonPrimitive(true)
    return JsonObject(if (declined) mapOf("amount" to JsonPrimitive(0), "was" to input.getValue("amount")) else mapOf("amount" to input.getValue("amount"), "was" to JsonNull))
}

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
    // The packed rule's answer for the one change the tests make (reopened, waiting for the person).
    "signedTimesheetActions" to { a ->
        val again = (a[0] as? JsonObject)?.get("waitingFor") == JsonPrimitive("person")
        json("""{"personMaySignAgain":$again,"lineManagerMayCounterSign":${!again},"mayExport":${!again},"mayGenerateInvoice":${!again},"rebuildSnapshot":$again}""")
    },
    "payrollLineReview" to { a -> review(a[1].jsonPrimitive.content) },
    // The packed rule's answer for the one review the tests make (declined, no revised amount, £255): 0.
    "timesheetEntryEffectiveAmount" to { a -> if (a[0].jsonPrimitive.content == "declined" && a[2].jsonPrimitive.doubleOrNull == 255.0) JsonPrimitive(0) else null },
    // None of the canned lines is a 0h standard part.
    "timesheetLineIsEmptyStandardPart" to { _ -> JsonPrimitive(false) },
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
    // The canned lines are whole hours.
    "formatOverviewHours" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.removeSuffix(".0")) },
    "timesheetDaysForPerson" to { _ -> JsonArray(listOf(JsonPrimitive("2026-11-02"))) },
    "timesheetEntryFingerprintMap" to { _ -> JsonObject(emptyMap()) },
    "timesheetTotalsShown" to { a -> totalsShown(owner(a[0].jsonObject).jsonObject, a[0].jsonObject["managerHasSigned"] == JsonPrimitive(true)) },
    "timesheetLineAmountShown" to { a -> amountShown(a[0].jsonObject) },
    // Asked of a sheet with a signed copy: not exported, and its copy has its labour.
    "parseTimesheetStatusFields" to { _ -> json("""{"exportedAtMs":null,"managerSignedAtMs":1795251600000}""") },
    "timesheetSignedLiveLines" to { a -> JsonArray((a[0] as JsonArray).map { JsonObject(mapOf("live" to it.jsonObject.getValue("id"))) }) },
    "timesheetSnapshotNeedsRebuild" to { _ -> JsonPrimitive(false) },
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
    /** What `timesheetDecisionsApply` answers for a sheet not exported yet, and for one exported that no line manager signed. */
    private val applied = TimesheetDecisionsApply(onLines = true, inTotals = true)
    private val asExported = TimesheetDecisionsApply(onLines = false, inTotals = false)

    private suspend fun build(
        engine: LabourCanned,
        sheet: JsonObject = unsigned,
        managerSigned: Boolean = false,
        operativeSigned: Boolean = false,
        decisions: TimesheetDecisionsApply = applied,
        inputs: OwnLabourInputs = us.projectplanner.android.data.inputs,
        lastKnown: Boolean = false,
    ) = OwnTimesheetLabour(engine, "Europe/London").build(
        inputs, sheet, "2026-11-01", "2026-11-15", "GBP",
        managerSigned = managerSigned, operativeSigned = operativeSigned, selfSigned = false, decisions = decisions, documentId = SHEET, lastKnown = lastKnown,
    )

    @Test fun whileThePayInputsLoadTheCardSaysSoAndNothingIsPriced() = runTest {
        val engine = LabourCanned(answers(ready = """{"ready":false,"failed":false,"message":"Loading pay settings and rate history…"}"""))
        assertEquals(SheetLabour.Waiting("Loading pay settings and rate history…", failed = false), build(engine))
        assertTrue(engine.argsOf("timesheetPayrollLines").isEmpty())
    }

    /** RULEBOOK §8 (1.189.0): what this company pays somebody of another company could not be read, which is not "loading". */
    @Test fun payThatCouldNotBeReadIsSaidInTheRulebooksWords() = runTest {
        val loading = answers(ready = """{"ready":false,"failed":false,"message":"Loading pay settings and rate history…"}""")
        val words = "This person's pay here could not be read. Check your connection and try again."
        val unread = inputs.copy(payProfileLoaded = false, payFailed = PayInputFailed.NOT_READ, otherCompanyPerson = true)
        assertEquals(SheetLabour.Waiting(words, failed = false, payFailed = PayInputFailed.NOT_READ), build(LabourCanned(loading + ("PAY_NOT_READ_MESSAGE" to { _ -> JsonPrimitive(words) })), inputs = unread))
        assertNull("no words without the rulebook", build(LabourCanned(loading), inputs = unread))
    }

    @Test fun aFailedReadSaysItFailed() = runTest {
        val engine = LabourCanned(answers(ready = """{"ready":false,"failed":true,"message":"Bookings could not be loaded."}"""))
        assertEquals(SheetLabour.Waiting("Bookings could not be loaded.", failed = true), build(engine))
    }

    /** Known issue #401. Fails without the fix: with no signal the card stayed on "Loading bookings…", its lines on the phone all along. */
    @Test fun withNoSignalTheLastBookingsThePhoneHasAreShownAndHeld() = runTest {
        val waiting = SheetLabour.Waiting("Loading bookings…", failed = false)
        val notReady = answers(ready = """{"ready":false,"failed":false,"message":"Loading bookings…"}""")
        val kept = inputs.copy(bookingsLoaded = false, bookingsFromServer = false)
        val engine = LabourCanned(notReady)
        val signed = json("""{"operativeSignedAt":1}""").jsonObject
        val shown = build(engine, signed, operativeSigned = true, inputs = kept, lastKnown = true) as SheetLabour.Ready
        assertEquals("the lines and totals of a sheet whose bookings arrived", (build(LabourCanned(answers()), signed, operativeSigned = true) as SheetLabour.Ready).copy(held = waiting), shown)
        val change = engine.argsOf("signedTimesheetChangeForPeriod").single()[0].jsonObject
        assertEquals("the change check is told neither came", listOf(false, false), listOf("liveLoaded", "payLoaded").map { change[it] == JsonPrimitive(true) })

        assertEquals("while they may still come", waiting, build(LabourCanned(notReady), inputs = kept))
        assertEquals("their pay is not on the phone", waiting, build(LabourCanned(notReady), inputs = kept.copy(payProfileLoaded = false), lastKnown = true))
        val noLines = answers(ready = """{"ready":false,"failed":false,"message":"Loading bookings…"}""", lines = """{"lines":[],"calculationFailed":false}""")
        assertEquals("never 'no bookings' from a phone that cannot know", waiting, build(LabourCanned(noLines), inputs = kept, lastKnown = true))
    }

    /** The signed copy without its labour is the server's to compare with: never saved again from the phone's bookings. */
    @Test fun aSignedCopyIsNeverBuiltAgainFromThePhonesBookings() = runTest {
        val rules = answers(ready = """{"ready":false,"failed":false,"message":"Loading bookings…"}""") +
            ("timesheetSnapshotMoneyRowsCurrent" to { a: JsonArray -> a[1] }) + ("timesheetSnapshotNeedsRebuild" to { _: JsonArray -> JsonPrimitive(true) })
        val sheet = json("""{"managerSignedAt":{"seconds":1795251600},"weeklyReportOverride":{"approvedAt":{"seconds":1795251600},"lines":[],"priceWork":[],"expenses":[]}}""").jsonObject
        val shown = build(LabourCanned(rules), sheet, managerSigned = true, operativeSigned = true, inputs = inputs.copy(bookingsLoaded = false), lastKnown = true) as SheetLabour.Ready
        assertFalse(shown.copyBeingRebuilt)
    }

    @Test fun linesTheRulesCannotWorkOutAreNeverShownAsZero() = runTest {
        val engine = LabourCanned(answers(lines = """{"lines":[],"calculationFailed":true}"""))
        assertEquals(SheetLabour.Failed("The timesheet lines could not be worked out."), build(engine))
    }

    @Test fun noEngineAnswerIsRulesUnavailable() = runTest {
        assertNull(build(LabourCanned(answers() - "timesheetTotalsShown")))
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
        assertEquals(SheetLabourTotals("£997.50", null, "£997.50", extrasLabel = EXTRAS, priceWork = "£0.00", expenses = "£0.00"), ready.totals)
        // Nobody signed: no change check; the totals are the decided ones already (`timesheetDecisionsApply`, P764).
        assertTrue(engine.argsOf("signedTimesheetChangeForPeriod").isEmpty())
        val asked = engine.argsOf("timesheetTotalsShown").single()[0].jsonObject
        assertEquals("decided", asked["extrasMode"]?.jsonPrimitive?.content)
        assertEquals(JsonPrimitive(false), asked["managerHasSigned"])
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
        assertTrue(ready.reopened)
        assertEquals(SheetNotice("change", CHANGED), ready.notices.first())
        val asked = engine.argsOf("signedTimesheetChangeForPeriod").single()[0].jsonObject
        assertEquals(sheet, asked["sheet"])
        assertEquals(JsonPrimitive(true), asked["liveLoaded"])
        // iOS `draftForFigures`: the stale signed copy is not what the figures read.
        assertFalse(engine.argsOf("timesheetTotalsShown").first()[0].jsonObject["sheet"]!!.jsonObject.containsKey("weeklyReportOverride"))
    }

    /**
     * An approved late extra somebody deleted since stays in the signed copy until the line manager's next save. The person's
     * total leaves it out at once (web and iOS `draftWithCurrentLateRows`), as the reviewer's does. Fails without the fix: £65.00.
     */
    @Test fun aLateExtraDeletedSinceItWasSignedLeavesTheTotal() = runTest {
        // What the rule keeps of these rows: a late extra's only while the sheet still has it.
        val answers = answers(owner = { input ->
            val copy = input["sheet"]!!.jsonObject.getValue("weeklyReportOverride").jsonObject
            val counted = (copy["expenses"] as JsonArray).sumOf { it.jsonObject["amount"]!!.jsonPrimitive.doubleOrNull!! }
            totals(997.5, counted, counted, 997.5 + counted, "override")
        }) + mapOf(
            "timesheetSnapshotMoneyRowsCurrent" to { a ->
                val held = (a[0].jsonObject["lateExtras"] as? JsonArray).orEmpty().map { it.jsonObject["id"] }
                JsonArray((a[1] as JsonArray).filter { it.jsonObject["lateExtra"] != JsonPrimitive(true) || it.jsonObject["id"] in held })
            },
        )
        fun signed(lateExtras: String) = json(
            """{"managerSignedAt":1,"lateExtras":$lateExtras,"weeklyReportOverride":{"lines":[{"id":"l1"}],"priceWork":[],
                "expenses":[{"id":"E1","amount":40},{"id":"L1","amount":25,"lateExtra":true}]}}""",
        ).jsonObject
        suspend fun shown(engine: LabourCanned, sheet: JsonObject) = (build(engine, sheet, managerSigned = true, operativeSigned = true) as SheetLabour.Ready).totals
        val engine = LabourCanned(answers)
        val deleted = shown(engine, signed("[]"))
        assertEquals(listOf("£40.00", "£1037.50"), listOf(deleted.expenses, deleted.total))
        val asked = engine.argsOf("timesheetSnapshotMoneyRowsCurrent")
        assertEquals("price work and expenses", 2, asked.size)
        assertEquals(signed("[]"), asked.first()[0])
        // Whether it is exported is left to the rule, from the sheet's own `exportedAt`.
        assertEquals(json("""{"exportedAtStored":null,"sheetDocId":"$SHEET"}"""), asked.first()[2])
        val still = shown(LabourCanned(answers), signed("""[{"id":"L1","amount":25}]"""))
        assertEquals(listOf("£65.00", "£1062.50"), listOf(still.expenses, still.total))
        assertNull("no answer is no total", build(LabourCanned(answers - "timesheetSnapshotMoneyRowsCurrent"), signed("[]"), managerSigned = true, operativeSigned = true))
    }

    /**
     * Known issue #885 (RULEBOOK §8 1.43.0): signed before the bookings loaded, so the signed copy has no labour lines. The
     * figures are the live bookings', as on web (`draftForFiguresWithRebuild`). Fails without the fix: labour £0.00, total £40.00.
     */
    @Test fun aSignedCopyWithoutItsLabourIsPricedFromTheBookings() = runTest {
        val rules = answers(owner = { input -> if ("weeklyReportOverride" in input["sheet"]!!.jsonObject) totals(0.0, 40.0, 40.0, 40.0, "override") else totals(997.5, 40.0, 40.0, 1037.5) }) +
            ("timesheetSnapshotMoneyRowsCurrent" to { a: JsonArray -> a[1] }) + ("timesheetSnapshotNeedsRebuild" to { _: JsonArray -> JsonPrimitive(true) })
        // An `exportedAt` an older invoice left behind: whether the sheet is exported is the reader's answer, not the field's.
        val sheet = json("""{"managerSignedAt":{"seconds":1795251600},"exportedAt":"2026-11-30","weeklyReportOverride":{"approvedAt":{"seconds":1795251600},"lines":[],"priceWork":[],"expenses":[{"id":"E1","amount":40}]}}""").jsonObject
        suspend fun shown(rules: Map<String, (JsonArray) -> JsonElement?>, engine: LabourCanned = LabourCanned(rules)) = build(engine, sheet, managerSigned = true, operativeSigned = true)

        val engine = LabourCanned(rules)
        val ready = shown(rules, engine) as SheetLabour.Ready
        assertEquals(listOf("£997.50", "£40.00", "£1037.50"), ready.totals.run { listOf(labour, expenses, total) })
        assertTrue(ready.copyBeingRebuilt)
        assertFalse("nothing is waiting to be signed", ready.mustSignAgain || ready.reopened)
        val (asked, live) = engine.argsOf("timesheetSnapshotNeedsRebuild").single()
        assertEquals(json("""{"weeklyReportOverride":${sheet["weeklyReportOverride"]},"exportedAt":null,"managerSignedAt":1795251600000}"""), asked)
        assertEquals("every line of the pay run, as the rulebook reads them", json("""[{"live":"op-B-1-normal"},{"live":"op-B-2-normal"},{"live":"op-B-2-ot"},{"live":"mgr-M-1-normal"}]"""), live)

        val held = shown(rules + ("timesheetSnapshotNeedsRebuild" to { _: JsonArray -> JsonPrimitive(false) })) as SheetLabour.Ready
        assertEquals("the rule keeps the copy: its figures", listOf("£0.00", "£40.00"), listOf(held.totals.labour, held.totals.total))
        assertFalse(held.copyBeingRebuilt)
        for (rule in listOf("timesheetSnapshotNeedsRebuild", "timesheetSignedLiveLines", "parseTimesheetStatusFields")) assertNull("no answer is no total: $rule", shown(rules - rule))
    }

    /**
     * Private pay on: the users row holds no pay type, which the days rule reads as self-employed every day. The pay profile
     * has them PAYE until 8 Nov, so an expense dated on a PAYE day is not on their timesheet, as on web.
     */
    @Test fun anExpenseOnAPayeDayIsLeftOutByThePrivatePayType() = runTest {
        val run = (1..15).map { "2026-11-%02d".format(it) }
        val profile = json("""{"subjectId":"U-1","fields":{"employmentType":"self_employed","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":{"seconds":1794096000,"nanoseconds":0}}}""").jsonObject
        val engine = LabourCanned(answers(owner = { input ->
            val days = (input["timesheetDays"] as JsonArray).map { it.jsonPrimitive.content }
            val counted = (input["sheet"]!!.jsonObject["expenseEntries"] as JsonArray).map { it.jsonObject }
                .filter { it["date"]!!.jsonPrimitive.content.take(10) in days }.sumOf { it["amount"]!!.jsonPrimitive.doubleOrNull!! }
            totals(997.5, counted, counted, 997.5 + counted)
        }) + mapOf(
            "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + a[1].jsonObject["fields"]!!.jsonObject) },
            "timesheetDaysForPerson" to { a ->
                val from = if (a[0].jsonObject["employmentTypeTransitionFrom"] == JsonPrimitive("paye")) "2026-11-08" else run.first()
                JsonArray(run.filter { it >= from }.map(::JsonPrimitive))
            },
        ))
        val sheet = json("""{"expenseEntries":[{"id":"e1","amount":40,"date":"2026-11-03T12:00:00Z"},{"id":"e2","amount":25,"date":"2026-11-10T12:00:00Z"}]}""").jsonObject
        suspend fun expenses(payProfile: JsonObject?): String = (OwnTimesheetLabour(engine, "Europe/London").build(
            inputs.copy(person = json("""{"id":"U-1","email":"sam@x.com"}""").jsonObject, payProfile = payProfile), sheet, "2026-11-01", "2026-11-15", "GBP",
            managerSigned = false, operativeSigned = false, selfSigned = false, decisions = applied, documentId = SHEET,
        ) as SheetLabour.Ready).totals.expenses
        assertEquals("£25.00", expenses(profile))
        // Private pay off, or no profile stored: the users row as it is, and nothing is laid over it.
        engine.calls.clear()
        assertEquals("£65.00", expenses(null))
        assertTrue(engine.argsOf("overlayPayProfile").isEmpty())
    }

    @Test fun beforeTheBookingsCameFromTheServerTheChangeCheckIsToldSo() = runTest {
        val engine = LabourCanned(answers())
        OwnTimesheetLabour(engine, "Europe/London").build(
            inputs.copy(bookingsFromServer = false), json("""{"operativeSignedAt":1}""").jsonObject, "2026-11-01", "2026-11-15", "GBP",
            managerSigned = false, operativeSigned = true, selfSigned = false, decisions = applied, documentId = SHEET,
        )
        assertEquals(JsonPrimitive(false), engine.argsOf("signedTimesheetChangeForPeriod").single()[0].jsonObject["liveLoaded"])
    }

    @Test fun onceTheLineManagerSignedTheTotalsAreTheDecidedOnes() = runTest {
        val engine = LabourCanned(answers(
            review = { id -> if (id == "op-B-1-normal") json("""{"decision":"declined","revisedAmount":null}""") else JsonNull },
            owner = { totals(742.5, 12.0, 20.0, 754.5, "override") },
        ))
        val sheet = json("""{"managerSignedAt":1,"payrollLineReviews":{"op-B-1-normal":{"decision":"declined"}}}""").jsonObject
        val ready = build(engine, sheet = sheet, managerSigned = true, operativeSigned = true) as SheetLabour.Ready
        assertEquals(SheetLabourTotals("£742.50", "£12.00", "£754.50", extrasLabel = "Approved extras", priceWork = "£0.00", expenses = "£12.00", extrasWas = "£20.00", note = NOTE), ready.totals)
        assertEquals("decided", engine.argsOf("timesheetTotalsShown").single()[0].jsonObject["extrasMode"]?.jsonPrimitive?.content)
        // The display order gets each line at the rulebook's effective amount: the declined line at £0.
        val ordered = engine.argsOf("timesheetLineDisplayOrder").single()[0] as JsonArray
        assertEquals(0.0, ordered[0].jsonObject["amount"]?.jsonPrimitive?.doubleOrNull)
        assertEquals(JsonPrimitive(270), ordered[1].jsonObject["amount"])
        // `timesheetLineAmountShown` (known issue #403): the declined line shows £0 with its old amount struck through.
        assertEquals(listOf("£0.00", "£255.00", "declined", true), ready.lines.first().let { listOf(it.amount, it.amountWas, it.decision, it.removed) })
        assertEquals(listOf("£270.00", null, "", false), ready.lines[1].let { listOf(it.amount, it.amountWas, it.decision, it.removed) })
        assertEquals(
            json("""{"amount":255.0,"paidAmount":0.0,"decision":"declined","decisionsApply":true}"""),
            engine.argsOf("timesheetLineAmountShown").first()[0],
        )
    }

    /** RULEBOOK 1.188.0 (point 146): whether the extras are listed is the rulebook's `extrasShown`, never the two figures. */
    @Test fun theRulebookSaysWhetherTheExtrasAreListed() = runTest {
        suspend fun extras(extras: Double, submitted: Double, listed: Boolean) = (build(LabourCanned(
            answers() + ("timesheetTotalsShown" to { _ -> totalsShown(totals(997.5, extras, submitted, 997.5).jsonObject, managerSigned = true, listed = listed) }),
        )) as SheetLabour.Ready).totals.extras
        assertEquals("every one declined", "£0.00", extras(0.0, 20.0, listed = true))
        assertEquals("the figures decide nothing", null, extras(12.0, 20.0, listed = false))
        assertNull("no answer: no card", build(LabourCanned(answers() + ("timesheetTotalsShown" to { _ -> JsonObject(totalsShown(totals(997.5, 0.0, 0.0, 997.5).jsonObject, false).jsonObject - "extrasShown") }))))
    }

    /** No answer for one line's amount: the whole card says the rules did not load, never the unreviewed figure. */
    @Test fun aLineAmountTheRulesDidNotAnswerIsNeverShown() = runTest {
        assertNull(build(LabourCanned(answers() - "timesheetLineAmountShown")))
    }

    /** An edited line: what the line manager made it, with the old amount beside it, and the line itself not struck through. */
    @Test fun anEditedLineShowsBothAmounts() = runTest {
        val engine = LabourCanned(answers(
            review = { id -> if (id == "op-B-1-normal") json("""{"decision":"edited","revisedAmount":200}""") else JsonNull },
        ) + mapOf(
            "timesheetEntryEffectiveAmount" to { _ -> JsonPrimitive(200) },
            "timesheetLineAmountShown" to { a -> if (a[0].jsonObject["decision"] == JsonPrimitive("edited")) json("""{"amount":200,"was":255}""") else amountShown(a[0].jsonObject) },
        ))
        val sheet = json("""{"managerSignedAt":1,"payrollLineReviews":{"op-B-1-normal":{"decision":"edited","revisedAmount":200}}}""").jsonObject
        val ready = build(engine, sheet = sheet, managerSigned = true, operativeSigned = true) as SheetLabour.Ready
        assertEquals(listOf("£200.00", "£255.00", "edited", false), ready.lines.first().let { listOf(it.amount, it.amountWas, it.decision, it.removed) })
    }

    private fun declining(): LabourCanned = LabourCanned(answers(review = { id -> if (id == "op-B-1-normal") json("""{"decision":"declined","revisedAmount":null}""") else JsonNull }))
    private val declinedLine = """"payrollLineReviews":{"op-B-1-normal":{"decision":"declined"}}"""

    /** 1.167.0 (P601), 1.171.0 (P764): the person signs the figures the decisions give, so they see them before anyone signs. */
    @Test fun aLineDeclinedBeforeAnyoneSignsShowsNothingPaid() = runTest {
        val engine = declining()
        val ready = build(engine, sheet = json("{$declinedLine}").jsonObject) as SheetLabour.Ready
        assertEquals(listOf("£0.00", "£255.00", "declined", true), ready.lines.first().let { listOf(it.amount, it.amountWas, it.decision, it.removed) })
        assertEquals("the words stay those of an unsigned sheet", EXTRAS, ready.totals.extrasLabel)
    }

    /** Exported with no line manager's signature: what it was exported with, at the amounts entered (RULEBOOK §8). */
    @Test fun anExportedSheetNoLineManagerSignedStaysAsItWas() = runTest {
        val engine = declining()
        val ready = build(engine, sheet = json("""{"exportedAt":1,$declinedLine}""").jsonObject, decisions = asExported) as SheetLabour.Ready
        assertEquals(listOf("£255.00", null, "", false), ready.lines.first().let { listOf(it.amount, it.amountWas, it.decision, it.removed) })
        assertEquals("raw", engine.argsOf("timesheetTotalsShown").single()[0].jsonObject["extrasMode"]?.jsonPrimitive?.content)
    }

    /**
     * RULEBOOK §8 (1.55.0): "A revision is priced in `decided` mode for everyone (its copied entries carry their
     * decisions)", as iOS and web do. This sheet was priced raw before (known issue #406).
     */
    @Test fun aRevisionIsPricedDecidedBeforeAnyoneSignsIt() = runTest {
        val engine = LabourCanned(answers())
        OwnTimesheetLabour(engine, "Europe/London").build(
            inputs, json("""{"revision":1,"revisionOf":"timesheet_u-1_1"}""").jsonObject, "2026-11-01", "2026-11-15", "GBP",
            managerSigned = false, operativeSigned = false, selfSigned = false, decisions = TimesheetDecisionsApply(onLines = false, inTotals = true), documentId = SHEET,
        )
        assertEquals(listOf("decided"), engine.argsOf("timesheetTotalsShown").map { it[0].jsonObject["extrasMode"]?.jsonPrimitive?.content })
    }

    /** Owner choice 6 (`timesheetLineShownDeclined`): a £0 standard part beside its declined overtime line stays, struck through. */
    @Test fun anEmptyStandardPartBesideADeclinedOvertimeLineStaysStruckThrough() = runTest {
        val lines = """{"lines":[{"id":"a-std","dayKey":"2026-11-07","jobNumber":"J-1","projectName":"Station Rd","details":"07:30–16:00","paidHours":0,"payrollBasis":"dayRate","dayRate":270,"amount":0,"isOvertimeLine":false,"hasRate":true,"isOverlapping":false},{"id":"a-ot","dayKey":"2026-11-07","jobNumber":"J-1","projectName":"Station Rd (Overtime)","details":"16:00–19:00","paidHours":3,"payrollBasis":"dayRate","dayRate":540,"amount":202.5,"isOvertimeLine":true,"hasRate":true,"isOverlapping":false},{"id":"b-std","dayKey":"2026-11-08","jobNumber":"J-1","projectName":"Station Rd","details":"07:30–16:00","paidHours":0,"payrollBasis":"dayRate","dayRate":270,"amount":0,"isOvertimeLine":false,"hasRate":true,"isOverlapping":false},{"id":"b-ot","dayKey":"2026-11-08","jobNumber":"J-1","projectName":"Station Rd (Overtime)","details":"16:00–19:00","paidHours":3,"payrollBasis":"dayRate","dayRate":540,"amount":202.5,"isOvertimeLine":true,"hasRate":true,"isOverlapping":false}],"calculationFailed":false}"""
        val base = answers(
            lines = lines,
            review = { id -> if (id == "a-ot") json("""{"decision":"declined","revisedAmount":null}""") else JsonNull },
        )
        val engine = LabourCanned(base + mapOf(
            "timesheetEntryEffectiveAmount" to { a -> if (a[0].jsonPrimitive.content == "declined" && a[2].jsonPrimitive.doubleOrNull == 202.5) JsonPrimitive(0) else null },
            "timesheetLineDisplay" to { _ -> json("""{"title":"J-1 · Station Rd","times":"07:30–16:00"}""") },
            // The packed rule's answers: both standard parts are empty among every line; once the declined overtime line
            // is left out, a-std is no longer one (its booking has no other overtime line), b-std still is.
            "timesheetLineIsEmptyStandardPart" to { a ->
                val others = (a[1] as JsonArray).map { it.jsonObject["id"]?.jsonPrimitive?.content }
                when (a[0].jsonObject["id"]?.jsonPrimitive?.content) {
                    "a-std" -> JsonPrimitive("a-ot" in others)
                    else -> JsonPrimitive(true)
                }
            },
        ))
        val sheet = json("""{"managerSignedAt":1,"payrollLineReviews":{"a-ot":{"decision":"declined"}}}""").jsonObject
        val ready = build(engine, sheet = sheet, managerSigned = true, operativeSigned = true) as SheetLabour.Ready
        assertEquals(listOf("a-std" to true, "a-ot" to true, "b-ot" to false), ready.lines.map { it.id to it.removed })
        // The order is asked with every line kept, so the rule's own hiding never drops the declined booking's part.
        assertEquals(JsonPrimitive(false), engine.argsOf("timesheetLineDisplayOrder").single()[1].jsonObject["hideEmptyStandardParts"])
    }

    /** The person's own sheet is found under any of their ids in any letter case, as the rulebook matches ids. */
    @Test fun theOwnSheetIsFoundUnderAnIdInAnotherLetterCase() {
        assertTrue(ownsSheet(listOf("UID-Sam", "old-sam"), "uid-sam"))
        assertTrue(ownsSheet(listOf("UID-Sam", "old-sam"), " OLD-SAM "))
        assertFalse(ownsSheet(listOf("UID-Sam"), "uid-pat"))
        assertFalse(ownsSheet(listOf("UID-Sam"), ""))
    }

    /** A line's hours are written by the rulebook (`formatOverviewHours`; its own answers, node): 1.005 is "1h", not "1.01h". */
    @Test fun aLinesHoursAreWrittenByTheRulebook() = runTest {
        for ((hours, text) in listOf(5.25 to "5.25", 22.125 to "22.13", 22.135 to "22.14", 1.005 to "1")) {
            val worked = json(LINES).jsonObject.let { all ->
                JsonObject(all + ("lines" to JsonArray(all.getValue("lines").jsonArray.map { JsonObject(it.jsonObject + ("paidHours" to JsonPrimitive(hours))) })))
            }
            val rules = answers(lines = "$worked") + ("formatOverviewHours" to { a: JsonArray -> JsonPrimitive(if (a[0] == JsonPrimitive(hours)) text else "not the line's hours: $a") })
            assertEquals("${text}h", (build(LabourCanned(rules)) as SheetLabour.Ready).lines.first().hours)
            assertNull("no answer is never a guess", build(LabourCanned(rules - "formatOverviewHours")))
        }
    }
    // MARK: Days booked while they were a manager (RULEBOOK §8, 1.183.0)

    private val moved = inputs.copy(
        managerSiteBookings = listOf("""{"id":"M-1","userId":"U-1","dateMs":1793750400000}""", """{"id":"M-2","userId":"U-1","dateMs":1793836800000}""").map { json(it).jsonObject },
        ownManagerDays = OwnManagerDays("U-1", otherSheets = listOf(json("""{"exportedAt":1}""").jsonObject), answered = true),
    )

    private fun ids(rows: JsonElement?) = (rows as JsonArray).map { it.jsonObject.getValue("id").jsonPrimitive.content }

    /** The canned labour lines, and one line of £270 for each manager site booking given; the rulebook puts M-1 on the sheet and leaves M-2 out. */
    private fun movedRules(change: JsonElement = JsonNull): Map<String, (JsonArray) -> JsonElement?> {
        val all = json(LINES).jsonObject
        val (days, labour) = all.getValue("lines").jsonArray.map { it.jsonObject }.partition { it.getValue("id").jsonPrimitive.content.startsWith("mgr-") }
        return answers(change = change, owner = { input ->
            val pay = (input["payrollLines"] as JsonArray).sumOf { it.jsonObject.getValue("amount").jsonPrimitive.doubleOrNull!! }
            totals(pay, 0.0, 0.0, pay)
        }) + mapOf<String, (JsonArray) -> JsonElement?>(
            "timesheetPayrollLines" to { a ->
                JsonObject(all + ("lines" to JsonArray(labour + ids(a[0].jsonObject["managerSiteBookings"]).map { JsonObject(days.single() + ("id" to JsonPrimitive("mgr-$it-normal"))) })))
            },
            "ownTimesheetManagerBookings" to { a -> JsonArray((a[0].jsonObject["managerSiteBookings"] as JsonArray).filter { it.jsonObject["id"] == JsonPrimitive("M-1") }) },
        )
    }

    /** The lines and the total are of the days the rulebook puts on the sheet; whether anything changed is asked of every booking. */
    @Test fun whichManagerDaysAreOnTheSheetIsTheRulebooks() = runTest {
        val change = json("""{"changed":true,"exported":false,"reopened":true,"waitingFor":"person","bookingsChanged":true,"message":null}""")
        val engine = LabourCanned(movedRules(change))
        val sheet = json("""{"operativeSignedAt":1}""").jsonObject
        val ready = build(engine, sheet, operativeSigned = true, inputs = moved) as SheetLabour.Ready
        val labour = listOf("op-B-1-normal", "op-B-2-normal", "op-B-2-ot")
        assertEquals(labour + "mgr-M-1-normal", ready.lines.map { it.id })
        assertEquals("£997.50", ready.totals.total)
        assertEquals("what is signed is made from these", labour + "mgr-M-1-normal", ids(JsonArray(ready.payrollLines)))
        assertTrue(ready.mustSignAgain)

        val asked = engine.argsOf("ownTimesheetManagerBookings").single()[0].jsonObject
        assertEquals(listOf(JsonPrimitive("U-1"), sheet, change, json("""[{"exportedAt":1}]""")), listOf("personId", "sheet", "change", "otherSheets").map(asked::get))
        assertEquals(listOf("M-1", "M-2"), ids(asked["managerSiteBookings"]))
        assertEquals("the change is of every booking", listOf("M-1", "M-2"), ids(engine.argsOf("signedTimesheetChangeForPeriod").single()[0].jsonObject["managerSiteBookings"]))
        assertEquals("and so is the card that lists it", labour + "mgr-M-1-normal" + "mgr-M-2-normal", ids(JsonArray(ready.linesOfEveryBooking)))
    }

    /** Nobody signed, and the other sheets could not be read: the rule is told both. Without its answer there is no page. */
    @Test fun theRuleIsToldWhatIsNotThereAndNeverStoodInFor() = runTest {
        val engine = LabourCanned(movedRules())
        val unread = moved.copy(ownManagerDays = OwnManagerDays("U-1", otherSheets = null, answered = true))
        assertTrue(build(engine, inputs = unread) is SheetLabour.Ready)
        val asked = engine.argsOf("ownTimesheetManagerBookings").single()[0].jsonObject
        assertEquals(listOf<JsonElement?>(JsonNull, JsonNull), listOf("change", "otherSheets").map(asked::get))
        assertNull(build(LabourCanned(movedRules() - "ownTimesheetManagerBookings"), inputs = unread))
    }

    /** A manager's own sheet, a reviewer's page, the export: every booking, worked out once, and the rule is never asked. */
    @Test fun everywhereElseEveryBookingCounts() = runTest {
        val engine = LabourCanned(movedRules())
        val ready = build(engine, inputs = moved.copy(ownManagerDays = null)) as SheetLabour.Ready
        assertEquals(listOf("op-B-1-normal", "op-B-2-normal", "op-B-2-ot", "mgr-M-1-normal", "mgr-M-2-normal"), ready.lines.map { it.id })
        assertEquals("£1267.50", ready.totals.total)
        assertEquals(1, engine.argsOf("timesheetPayrollLines").size)
        assertTrue(engine.argsOf("ownTimesheetManagerBookings").isEmpty())
    }
}
