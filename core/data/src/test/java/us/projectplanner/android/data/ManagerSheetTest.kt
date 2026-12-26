package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TimesheetDecisionsApply

/**
 * Review Timesheet's labour, totals and sign-off (parity A67, [ManagerSheetBuilder]) with canned rulebook answers. The real
 * engine answers every wrapper on the emulator (`TimesheetCounterSignRulesTest`), and the whole sign-off is saved there
 * (`ManagerTimesheetRulesEmulatorTest`).
 */
class ManagerSheetTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun flag(value: Boolean) = JsonPrimitive(value)

    private val lines = """{"lines":[
        {"id":"op-b1-normal","dayKey":"2026-11-17","jobNumber":"J-1","projectName":"Station Rd","details":"FULL DAY","paidHours":8,"payrollBasis":"dayRate","dayRate":255,"amount":255,"isPayeDay":false,"isOvertimeLine":false,"hasRate":true,"isOverlapping":true,"bookingId":"b1","bookingCollection":"bookings"},
        {"id":"op-b1-ot","dayKey":"2026-11-17","jobNumber":"J-1","projectName":"Station Rd (Overtime)","details":"16:00–19:00","paidHours":3,"payrollBasis":"dayRate","dayRate":510,"amount":191.25,"isPayeDay":false,"isOvertimeLine":true,"hasRate":true,"isOverlapping":false,"bookingId":"b1","bookingCollection":"bookings"}],
        "shiftCount":1,"calculationFailed":false}"""
    private val person = json("""{"id":"u1","firstName":"Sam","surname":"Jones"}""")
    private val pat = json("""{"id":"m1","firstName":"Pat","surname":"Lee"}""")
    private val inputs = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"u1"}""")), bookings = emptyList(),
        managerSiteBookings = emptyList(), operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()),
        bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val asked = mutableMapOf<String, MutableList<JsonArray>>()

    private fun late(id: String, state: String) = """{"id":"$id","kind":"expense","title":"Parking","details":"","jobNumber":"","date":"2026-11-20T10:00:00Z",
        "amount":12.5,"managerDecision":"${if (state == "approved") "approved" else "pending"}","managerRevisedAmount":null,"evidence":[{"path":"p"}],"lateState":"$state","lateReason":null}"""

    /** Signatures as the stored test sheet marks them: `person`, `manager`, `exported`. */
    private fun answers(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> {
        fun JsonArray.marked(name: String) = this[0].jsonObject[name] == JsonPrimitive(true)
        val base = mapOf<String, (JsonArray) -> JsonElement>(
            *otherCompanyAnswers,
            "personSignatureName" to { a -> JsonPrimitive("${a[0].jsonObject["firstName"]!!.jsonPrimitive.content} ${a[0].jsonObject["surname"]!!.jsonPrimitive.content}") },
            "parseTimesheetStatusFields" to { a -> a[0] },
            "isTimesheetExported" to { a -> flag(a.marked("exported")) },
            "isTimesheetManagerSigned" to { a -> flag(a.marked("manager")) },
            "isTimesheetFullySigned" to { a -> flag(a.marked("person") && a.marked("manager")) },
            "isTimesheetAwaitingSignOff" to { a -> flag(a.marked("person") && !a.marked("manager")) },
            "timesheetLineReviewActionsAllowed" to { a -> flag(!a.marked("exported")) },
            "timesheetLateExtrasSummary" to { a -> json("""{"pending":${(a[0].jsonObject["lateWaiting"] ?: JsonPrimitive(0)).jsonPrimitive.content}}""") },
            "timesheetSnapshotReady" to { a ->
                if (a[0].jsonObject["bookingsLoaded"]?.jsonPrimitive?.booleanOrNull == true) json("""{"ready":true,"failed":false,"message":null}""")
                else json("""{"ready":false,"failed":false,"message":"Loading bookings…"}""")
            },
            "parsePayrollTimePolicyState" to { _ -> json("""{"current":{"standardPaidHours":8}}""") },
            "timesheetPayrollLines" to { _ -> json(lines) },
            "signedTimesheetChangeForPeriod" to { _ -> JsonNull },
            "signedTimesheetActions" to { a ->
                val again = (a[0] as? JsonObject)?.get("waitingFor") == JsonPrimitive("person")
                json("""{"personMaySignAgain":$again,"lineManagerMayCounterSign":${!again},"mayExport":${!again},"mayGenerateInvoice":${!again},"rebuildSnapshot":${(a[0] as? JsonObject)?.get("reopened") == JsonPrimitive(true)}}""")
            },
            "payrollLineReview" to { a -> (a[0].jsonObject["payrollLineReviews"] as JsonObject)[a[1].jsonPrimitive.content] ?: JsonNull },
            "timesheetEntryEffectiveAmount" to { a ->
                when (a[0].jsonPrimitive.content) { "declined" -> JsonPrimitive(0); "edited" -> a[1]; else -> a[2] }
            },
            // The contract's own answers: a declined line at 0 with its amount struck, nothing while decisions do not apply.
            "timesheetLineAmountShown" to { a ->
                val i = a[0].jsonObject
                val paid = i["paidAmount"]!!.jsonPrimitive.doubleOrNull
                val own = i["amount"]!!.jsonPrimitive.doubleOrNull
                if (i["decisionsApply"] == JsonPrimitive(true) && paid != own) json("""{"amount":$paid,"was":$own}""") else json("""{"amount":$own,"was":null}""")
            },
            "timesheetLabourLineReviewActions" to { _ -> json("""{"approve":true,"removeBooking":true,"editBooking":true}""") },
            "timesheetLineIsEmptyStandardPart" to { _ -> flag(false) },
            "timesheetLineDisplayOrder" to { a -> a[0] },
            "timesheetLineDisplay" to { a -> json("""{"title":"J-1 · ${a[0].jsonObject["projectName"]!!.jsonPrimitive.content}","times":"07:30–16:00"}""") },
            // The overtime line's stored text read back; any other text has no multiplier.
            "parseMultipliedHoursText" to { a -> if (a[0] == JsonPrimitive("16:00–19:00")) json("""{"clockHours":3,"multiplier":2,"breakHours":0}""") else JsonNull },
            "liveDayRateOvertimeText" to { _ -> json("""{"text":"3h × 2 = 6h"}""") },
            "multipliedHoursText" to { _ -> JsonPrimitive("3h × 2 = 6h") },
            "timesheetDaysForPerson" to { _ -> JsonArray(listOf(JsonPrimitive("2026-11-17"))) },
            "timesheetEntryFingerprintMap" to { _ -> JsonObject(emptyMap()) },
            "timesheetTotals" to { a ->
                val waiting = (a[0].jsonObject["sheet"]!!.jsonObject["entriesWaiting"] ?: JsonPrimitive(0)).jsonPrimitive.content
                json("""{"hours":14,"standardLabour":255,"overtimeLabour":191.25,"labour":446.25,"priceWork":100,"expenses":40,"extras":140,"submittedExtras":140,"total":586.25,"pendingEntries":$waiting,"source":"live"}""")
            },
            // Asked by the lines' own reader, whose figures this page does not show.
            "timesheetTotalsShown" to { _ -> json("""{"totals":{"labour":446.25,"priceWork":100,"expenses":40,"extras":140,"submittedExtras":140,"total":586.25},"extrasLabel":"Extras","extras":140,"extrasShown":true,"extrasWas":null,"note":null}""") },
            "timesheetSnapshotMoneyRowsCurrent" to { _ -> JsonArray(emptyList()) },
            "timesheetSignedLiveLines" to { a -> JsonArray((a[0] as JsonArray).map { JsonObject(mapOf("live" to it.jsonObject.getValue("id"))) }) },
            "timesheetSnapshotNeedsRebuild" to { _ -> flag(false) },
            "formatMoney" to { a -> JsonPrimitive("£%.2f".format(java.util.Locale.UK, a[0].jsonPrimitive.doubleOrNull ?: 0.0)) },
            "formatTimesheetHours" to { _ -> JsonPrimitive("14") },
            "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("The timesheet lines could not be worked out.") },
            "SIGNED_TIMESHEET_CHANGED_MESSAGE" to { _ -> JsonPrimitive("Changed since you signed.") },
            "TIMESHEET_LATE_EXTRAS_REVIEWER_MESSAGE" to { _ -> JsonPrimitive("Added after you signed it off.") },
            "overlappingBookingNote" to { _ -> JsonPrimitive("Two bookings overlap. Both are paid.") },
            "dayKeyInOrganizationZone" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) },
            // As the rule: from the line manager's signature until the export, unless the person must sign again first.
            "timesheetLateExtrasDecidable" to { a ->
                val o = a[1].jsonObject
                flag(o["viewerIsReviewer"] == JsonPrimitive(true) && a.marked("manager") && !a.marked("exported") && o["waitingFor"] != JsonPrimitive("person"))
            },
            "timesheetLateExtraReviewable" to { a -> flag(a[0].jsonObject["state"] != JsonPrimitive("ignored") && a[1].jsonObject["exported"] != JsonPrimitive(true)) },
            "timesheetLateExtraLabel" to { _ -> JsonPrimitive("Waiting for the line manager") },
            "claimEvidenceCountText" to { _ -> JsonPrimitive("1 piece of evidence") },
            // The canned amounts are whole pence already.
            "roundPennies" to { a -> a[0] },
            // The hours as the rulebook writes them ("8"): these lines hold whole hours only.
            "formatOverviewHours" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.removeSuffix(".0")) },
        ) + cannedMakeChangesRules + changes.associate { (name, answer) -> name to { _: JsonArray -> answer } }
        return base.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } }
    }

    private suspend fun build(
        stored: JsonObject, rules: Map<String, (JsonArray) -> JsonElement> = answers(), inputs: OwnLabourInputs = this.inputs,
        who: SheetReviewer = SheetReviewer(reviewer = true, subjectSelfSigned = false), late: String? = null, decisions: TimesheetDecisionsApply = TimesheetDecisionsApply(onLines = true, inTotals = true),
        documentId: String = "timesheet_u1_1", context: SheetReviewContext? = null,
    ): ManagerSheet? {
        val loaded = JsonObject(stored + mapOf("exportedAtStored" to (stored["exported"] ?: flag(false))) + listOfNotNull(late?.let { "lateExtras" to Json.parseToJsonElement(it) }))
        val request = ManagerSheetRequest(documentId, "u1", listOf("u1"), "2026-11-16", "2026-11-30", inputs, who, shown = json("""{"operativeSignedAt":"2026-12-01T09:00:00.000Z"}"""))
        return ManagerSheetBuilder(CannedEngine(rules), "Europe/London", "GBP").build(request, stored, stored, loaded, pat, decisions, context)
    }

    private val signed = json("""{"person":true}""")

    /**
     * RULEBOOK §8 (1.189.0): on somebody whose own company is another one the page and its total are of what they signed, and what
     * changed is asked of today's lines. A day with no rate here says so, and the note before the signature never holds it back.
     */
    @Test fun aSheetOfSomebodyOfAnotherCompanyShowsWhatTheySignedAndSaysWhichDaysHaveNoRate() = runTest {
        val today = json(lines).getValue("lines") as JsonArray
        fun line(index: Int, amount: Int, more: Map<String, JsonElement> = emptyMap()) = JsonObject(today[index].jsonObject + ("amount" to JsonPrimitive(amount)) + more)
        val noRate = mapOf("hasRate" to flag(false), "rateMissing" to flag(true), "dayRate" to JsonPrimitive(0))
        val visitor = inputs.copy(otherCompanyPerson = true)
        val rules = answers("timesheetLinesAsSigned" to JsonArray(listOf(line(0, 250), line(1, 0, noRate))))
        val sheet = build(signed, rules, visitor)!!
        assertEquals(listOf("£250.00" to "", "£0.00" to "1.00 day · Rate not set"), sheet.lines.map { it.amount to it.calculation })
        assertEquals("Rate not set for 1 day, so the total does not include it.", sheet.rateNote)
        assertEquals(ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false), sheet.signOff)
        assertEquals("today's lines", today, asked.getValue("timesheetLinesAsSigned").first()[0].jsonObject["lines"])
        assertEquals("the total is of what was signed", listOf(JsonPrimitive(250), JsonPrimitive(0)),
            (asked.getValue("timesheetTotals").last()[0].jsonObject["payrollLines"] as JsonArray).map { it.jsonObject["amount"] })
        assertEquals(flag(true), asked.getValue("signedTimesheetChangeForPeriod").first()[0].jsonObject["otherCompanyPerson"])

        assertNull("every day has a rate", build(signed, inputs = visitor)!!.rateNote)
        assertNull("somebody of this company: never said", build(signed, rules)!!.rateNote)
        assertNull("no rule, no page", build(signed, answers() - "timesheetRateMissingNote", visitor))
    }

    /** Refused, failed and missing are kept apart (1.189.0): only a read that failed is said in `PAY_NOT_READ_MESSAGE`'s words. */
    @Test fun payOfSomebodyOfAnotherCompanyThatWasNotReadHoldsTheSignOffAndSaysWhy() = runTest {
        val waiting = answers("timesheetSnapshotReady" to json("""{"ready":false,"failed":false,"message":"Loading pay settings…"}"""))
        fun unread(why: PayInputFailed) = inputs.copy(otherCompanyPerson = true, payProfileLoaded = false, payFailed = why)
        for ((why, words) in listOf(PayInputFailed.PROFILE to "Loading pay settings…", PayInputFailed.NOT_READ to "This person's pay here could not be read. Check your connection and try again.")) {
            val sheet = build(signed, waiting, unread(why))!!
            assertEquals("$why", ManagerWait(words, failed = false), sheet.wait)
            assertNull("no figure of theirs", sheet.totals)
            assertNull(sheet.rateNote)
            assertEquals(ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false), sheet.signOff)
        }
    }

    @Test fun aSheetThePersonSignedShowsItsLinesTotalsAndTheSignOff() = runTest {
        val sheet = build(signed)!!
        assertTrue(sheet.canReview)
        assertNull(sheet.wait)
        val (day, overtime) = sheet.lines
        assertEquals(listOf("op-b1-normal", "2026-11-17", "J-1 · Station Rd", "07:30–16:00", "", "£255.00"), listOf(day.id, day.dayKey, day.title, day.times, day.calculation, day.amount))
        assertTrue(day.overlapping && day.canApprove && !day.removed)
        assertEquals("the overtime calculation, and no rate", "3h × 2 = 6h", overtime.calculation)
        assertEquals(ManagerTotals(1, "14", "£255.00", "£191.25", "£446.25", "£100.00", "£40.00", "£586.25", 0), sheet.totals)
        assertEquals(listOf(SheetNotice("overlap", "Two bookings overlap. Both are paid.")), sheet.notices)
        assertEquals(ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false), sheet.signOff)
        assertEquals("Pat Lee", sheet.signerName)
        // The total is the one the signature will produce: decided entries and the line manager's labour decisions.
        val totals = asked.getValue("timesheetTotals").last()[0].jsonObject
        assertEquals(JsonPrimitive("decided"), totals["extrasMode"])
        assertEquals(flag(true), totals["applyLabourReviews"])
        // What changed is asked over the bookings the server gave (the lines' own reader asks after this one).
        val change = asked.getValue("signedTimesheetChangeForPeriod").first()[0].jsonObject
        assertEquals(listOf(flag(true), flag(true), flag(false)), listOf("liveLoaded", "payLoaded", "exportedAtStored").map(change::get))
    }

    @Test fun aLineTheManagerDeclinedIsStruckThroughAtNothing() = runTest {
        val plain = answers("parseMultipliedHoursText" to JsonNull)
        assertEquals("nothing multiplied: no second line, as iOS", "", build(signed, plain)!!.lines[1].calculation)
        val sheet = build(JsonObject(signed + json("""{"payrollLineReviews":{"op-b1-ot":{"decision":"declined","revisedAmount":null}}}""")))!!
        val overtime = sheet.lines[1]
        assertEquals(listOf("declined", "£0.00", "£191.25"), listOf(overtime.decision, overtime.amount, overtime.amountWas))
        assertTrue(overtime.removed)
        assertFalse(sheet.lines[0].removed)
    }

    @Test fun untilThePersonSignsNothingMayBeDecidedOrSigned() = runTest {
        val sheet = build(JsonObject(emptyMap()))!!
        assertFalse(sheet.canReview)
        assertTrue(sheet.lines.none { it.canApprove })
        assertEquals(ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false), sheet.signOff)
        assertEquals("a decision counts as soon as it is made", JsonPrimitive("decided"), asked.getValue("timesheetTotals").last()[0].jsonObject["extrasMode"])
    }

    /** `timesheetDecisionsApply` (1.171.0, P764), as iOS `reviewTotals`: the same figures the person sees, whoever may review. */
    @Test fun theDecisionsShowOnASheetThatIsNotTheirsToReview() = runTest {
        val declined = """"payrollLineReviews":{"op-b1-ot":{"decision":"declined","revisedAmount":null}}"""
        fun mode() = asked.getValue("timesheetTotals").last()[0].jsonObject["extrasMode"]
        val unsigned = build(json("{$declined}"))!!
        assertFalse(unsigned.canReview)
        assertEquals(listOf("declined", "£0.00", "£191.25"), unsigned.lines[1].let { listOf(it.decision, it.amount, it.amountWas) })
        assertEquals(JsonPrimitive("decided"), mode())
        // Exported with no line manager's signature: as it was exported. A revision's total is the decided one all the same.
        val exported = json("""{"person":true,"exported":true,$declined}""")
        val asWas = build(exported, decisions = TimesheetDecisionsApply(onLines = false, inTotals = false))!!
        assertEquals("£191.25" to null, asWas.lines[1].let { it.amount to it.amountWas })
        assertEquals(JsonPrimitive("raw"), mode())
        build(exported, decisions = TimesheetDecisionsApply(onLines = false, inTotals = true))
        assertEquals(JsonPrimitive("decided"), mode())
    }

    /** Not known never counts as unchanged: until the server's bookings are in, nothing may be decided or signed. */
    @Test fun whileTheBookingsLoadNothingMayBeDecidedOrSigned() = runTest {
        for (waiting in listOf(inputs.copy(bookingsLoaded = false), inputs.copy(bookingsFromServer = false))) {
            asked.clear()
            val sheet = build(signed, inputs = waiting, late = "[${late("e9", "pending")}]")!!
            assertEquals(ManagerWait("Loading bookings…", failed = false), sheet.wait)
            assertFalse(sheet.canReview)
            assertNull(sheet.totals)
            assertEquals(ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false), sheet.signOff)
            assertFalse(sheet.lateExtras.single().reviewable)
            assertTrue("signedTimesheetChangeForPeriod" !in asked)
        }
        val failed = build(signed, answers("timesheetPayrollLines" to json("""{"lines":[],"calculationFailed":true}""")))!!
        assertEquals(ManagerWait("The timesheet lines could not be worked out.", failed = true), failed.wait)
        assertEquals(ManagerSignOff.Open(again = false, enabled = false, decisionsPending = false), failed.signOff)
    }

    @Test fun anEntryOrLateExtraStillWaitingHoldsTheSignOff() = runTest {
        for (waiting in listOf("entriesWaiting", "lateWaiting")) {
            assertEquals(waiting, ManagerSignOff.Open(again = false, enabled = true, decisionsPending = true), build(JsonObject(signed + (waiting to JsonPrimitive(1))))!!.signOff)
        }
    }

    @Test fun bookingsChangedSinceThePersonSignedWaitForThePerson() = runTest {
        val change = json("""{"reopened":true,"waitingFor":"person","bookingsChanged":true,"signedEntriesChanged":false,"reviewerMessage":"Sam must sign again."}""")
        val first = build(signed, answers("signedTimesheetChangeForPeriod" to change))!!
        assertFalse(first.canReview)
        assertTrue(first.waitingForPerson)
        assertFalse("nothing changed: it waits for the line manager", build(signed)!!.waitingForPerson)
        assertEquals(ManagerSignOff.None, first.signOff)
        assertEquals(SheetNotice("change", "Sam must sign again."), first.notices.first())
        // Signed off before, too: the late extras wait with the rest.
        val both = build(json("""{"person":true,"manager":true}"""), answers("signedTimesheetChangeForPeriod" to change), late = "[${late("e9", "pending")}]")!!
        assertFalse(both.canReview || both.lateExtras.single().reviewable)
        assertEquals(ManagerSignOff.None, both.signOff)
    }

    @Test fun aSheetWaitingForTheLineManagerAgainIsSignedAgainFromTheLiveBookings() = runTest {
        val change = json("""{"reopened":true,"waitingFor":"lineManager","bookingsChanged":true,"signedEntriesChanged":false,"payChangedBookingIds":["b1"],"reviewerMessage":"The pay changed."}""")
        val stored = json("""{"person":true,"manager":true,"weeklyReportOverride":{"lines":[{"id":"old"}],"priceWork":[],"expenses":[]}}""")
        val sheet = build(stored, answers("signedTimesheetChangeForPeriod" to change))!!
        assertTrue(sheet.canReview)
        assertEquals(ManagerSignOff.Open(again = true, enabled = true, decisionsPending = false), sheet.signOff)
        assertFalse("never the old signed copy", "weeklyReportOverride" in asked.getValue("timesheetTotals").last()[0].jsonObject["sheet"]!!.jsonObject)
    }

    /**
     * Known issue #885 (RULEBOOK §8 1.43.0): signed off before the bookings loaded, so the signed copy has no labour lines. The
     * Breakdown is priced from the live bookings and this visit saves the copy built again. Fails without the fix: the copy.
     */
    @Test fun aSignedCopyWithoutItsLabourIsPricedFromTheBookings() = runTest {
        val copy = """{"lines":[],"priceWork":[],"expenses":[{"id":"e1"}]}"""
        val stored = json("""{"person":true,"manager":true,"managerSignedAtMs":1796300000000,"exportedAt":"left","weeklyReportOverride":$copy}""")
        val sheet = build(stored, answers("timesheetSnapshotNeedsRebuild" to flag(true)))!!
        assertFalse("never the signed copy's £0", "weeklyReportOverride" in asked.getValue("timesheetTotals").last()[0].jsonObject["sheet"]!!.jsonObject)
        assertTrue(sheet.rebuildsSignedCopy)
        assertEquals("the signatures stand", ManagerSignOff.Done, sheet.signOff)
        val (about, live) = asked.getValue("timesheetSnapshotNeedsRebuild").single()
        assertEquals(json("""{"weeklyReportOverride":$copy,"exportedAt":null,"managerSignedAt":1796300000000}"""), about)
        assertEquals(Json.parseToJsonElement("""[{"live":"op-b1-normal"},{"live":"op-b1-ot"}]"""), live)

        assertFalse("not a reviewer's to save", build(stored, answers("timesheetSnapshotNeedsRebuild" to flag(true)), who = SheetReviewer(reviewer = false, subjectSelfSigned = false))!!.rebuildsSignedCopy)
        assertFalse("the copy has its labour", build(stored)!!.rebuildsSignedCopy)
        assertFalse("nothing is signed", build(signed, answers("timesheetSnapshotNeedsRebuild" to flag(true)))!!.rebuildsSignedCopy)
        for (rule in listOf("timesheetSnapshotNeedsRebuild", "timesheetSignedLiveLines")) assertNull("no answer is no total: $rule", build(stored, answers() - rule))
    }

    /** RULEBOOK §8 1.54.0: only late extras wait, so each is decided by itself and there is no second signature. */
    @Test fun lateExtrasAloneAreDecidedWithoutSigningAgain() = runTest {
        val change = json("""{"reopened":true,"waitingFor":"lineManager","bookingsChanged":false,"signedEntriesChanged":false,"lateExtrasWaiting":1,"reviewerMessage":"1 added."}""")
        val stored = json("""{"person":true,"manager":true,"lateWaiting":1,"weeklyReportOverride":{"lines":[{"id":"op-b1-normal"}],"priceWork":[],"expenses":[{"id":"e1"}]}}""")
        val sheet = build(stored, answers("signedTimesheetChangeForPeriod" to change), late = "[${late("e9", "pending")},${late("E9", "pending")},${late("e1", "ignored")}]")!!
        assertFalse(sheet.canReview)
        assertEquals(ManagerSignOff.None, sheet.signOff)
        assertEquals(1, sheet.totals!!.latePending)
        assertEquals("the first of an id only, never an ignored one", listOf(true, false, false), sheet.lateExtras.map { it.reviewable })
        assertEquals(listOf(null, "Waiting for the line manager", "Waiting for the line manager"), sheet.lateExtras.map { it.label })
        assertEquals("Added after you signed it off.", sheet.lateExtrasNote)
        val entry = sheet.lateExtras.first().entry
        assertEquals(listOf("e9", "Parking", "2026-11-20", "£12.50", "1 piece of evidence"), listOf(entry.id, entry.title, entry.dayKey, entry.amount, entry.evidenceCount))
        // The signed copy's money rows count as they stand now.
        assertEquals(2, asked.getValue("timesheetSnapshotMoneyRowsCurrent").size)
    }

    /** A late extra's ⚙ box opens in whole pence, rounded by the rulebook (`roundPennies`; its own answers, node), and never on a guess. */
    @Test fun aLateExtrasBoxOpensInTheRulebooksPennies() = runTest {
        val signedOff = json("""{"person":true,"manager":true}""")
        for ((amount, pennies) in listOf(22.125 to 22.13, 22.135 to 22.14, 1.005 to 1.0)) {
            val extra = "[${late("e9", "approved").replace("\"amount\":12.5", "\"amount\":$amount")}]"
            val rules = answers() + ("roundPennies" to { a: JsonArray -> JsonPrimitive(if (a[0] == JsonPrimitive(amount)) pennies else -1.0) })
            assertEquals(pennies, build(signedOff, rules, late = extra)!!.lateExtras.single().entry.editAmount)
            assertNull(build(signedOff, rules - "roundPennies", late = extra))
        }
    }

    @Test fun aSignedOffOrExportedSheetIsDone() = runTest {
        val done = build(json("""{"person":true,"manager":true}"""), late = "[${late("e9", "approved")}]")!!
        assertEquals(ManagerSignOff.Done, done.signOff)
        assertFalse(done.canReview)
        assertTrue("until it is exported", done.lateExtras.single().reviewable)
        val exported = build(json("""{"person":true,"manager":true,"exported":true}"""), late = "[${late("e9", "approved")}]")!!
        assertEquals(ManagerSignOff.Done, exported.signOff)
        assertFalse(exported.lateExtras.single().reviewable)
        assertNull(exported.lateExtrasNote)
    }

    @Test fun nobodyReviewsASelfSignedPersonsSheet() = runTest {
        val sheet = build(signed, who = SheetReviewer(reviewer = true, subjectSelfSigned = true))!!
        assertFalse(sheet.canReview)
        assertEquals(ManagerSignOff.None, sheet.signOff)
        assertFalse(build(signed, who = SheetReviewer(reviewer = false, subjectSelfSigned = false))!!.canReview)
    }

    /** RULEBOOK §8 1.76.0 A1: ⚙ and ✕, no ✓, once the reviewer pressed Make changes, for this sign-off only. */
    @Test fun aSignedOffSheetOffersMakeChangesAndTheButtonsWaitForThePress() = runTest {
        val offered = answers(
            "timesheetMakeChangesAction" to JsonPrimitive("reopenReview"),
            "timesheetCorrectionOption" to json("""{"action":"makeChanges","label":"Correct this timesheet","help":"Change or remove bookings.","hasButton":true}"""),
        )
        val stored = json("""{"person":true,"manager":true,"managerSignedAt":"2026-12-02T10:00:00.000Z"}""")
        val sheet = build(stored, offered)!!
        assertEquals(BookingChanges.AFTER_MAKE_CHANGES, sheet.changes)
        assertEquals(listOf(false, true, true), sheet.lines[0].run { listOf(canApprove, canRemoveBooking, canEditBooking) })
        assertEquals(
            ManagerCorrection("Correct this timesheet", "Change or remove bookings.", "makeChanges", "Making changes: use the cog or the cross.", "Stop making changes", "2026-12-02T10:00:00.000Z"),
            sheet.correction,
        )
        assertEquals(listOf(flag(true), flag(false), flag(false)), asked.getValue("timesheetMakeChangesAction").last()[1].jsonObject.run { listOf("viewerIsReviewer", "viewerIsSubject", "selfSigned").map(::get) })

        assertFalse("nothing is open before the press", sheet.making || sheet.request.makingChangesOn != null)
        assertEquals(sheet, sheet.making(null))
        assertEquals("another sign-off since ends it", sheet, sheet.making("2026-12-01T10:00:00.000Z"))
        val making = sheet.making("2026-12-02T10:00:00.000Z")
        assertTrue(making.making)
        assertEquals("2026-12-02T10:00:00.000Z", making.request.makingChangesOn)
        assertEquals(BookingChanges.OPEN, making.changes)

        // Exported: corrected in a revision, which this page does not make yet.
        val exported = build(json("""{"person":true,"manager":true,"exported":true}"""))!!
        assertEquals(BookingChanges.NONE, exported.changes)
        assertNull(exported.correction)
        assertTrue(exported.lines.none { it.canEditBooking || it.canRemoveBooking })
        // An old signed copy: only why.
        val old = build(stored, answers("timesheetMakeChangesHelp" to JsonPrimitive("Signed before 14 Nov.")))!!.correction!!
        assertEquals(listOf(null, "Signed before 14 Nov."), listOf(old.action, old.help))
        // Not a reviewer.
        assertNull(build(stored, offered + answers(), who = SheetReviewer(reviewer = false, subjectSelfSigned = false))!!.correction)
    }

    /** RULEBOOK §8 1.76.0 B1: the bookings of a revision nobody has signed yet may be changed at once. */
    @Test fun aRevisionNotSignedYetOpensItsBookings() = runTest {
        val sheet = build(JsonObject(emptyMap()), answers("timesheetRevisionReviewerMayEditBookings" to flag(true)))!!
        assertEquals(BookingChanges.OPEN, sheet.changes)
        assertTrue(sheet.lines.all { it.canEditBooking && it.canRemoveBooking && !it.canApprove })
        assertEquals(SheetNotice("revedit", "You can change this revision's bookings.", info = true), sheet.notices.first())
        assertNull(sheet.correction)
    }

    @Test fun changesMadeSinceTheSignOffMayBeCancelledExceptOnADraftRevision() = runTest {
        val offered = arrayOf(
            "timesheetReviewerCancelChangesOffered" to flag(true),
            "timesheetReviewerSessionRecords" to Json.parseToJsonElement("""[{"key":"bookings__b1","kind":"booking","value":{}},{"key":"review__extra__e1","kind":"review","value":{}}]"""),
            "timesheetReviewerCancelChangesConfirmMessage" to JsonPrimitive("Cancel the 2 changes you made?"),
        )
        val stored = json("""{"person":true,"manager":true}""")
        assertEquals(ManagerCancelChanges("Cancel changes", "Cancel the 2 changes you made?"), build(stored, answers(*offered))!!.cancelChanges)
        assertEquals(JsonPrimitive(2), asked.getValue("timesheetReviewerCancelChangesConfirmMessage").last()[0])
        val draft = json("""{"draft":true,"reviewerActs":true,"changes":{"bookingEdits":1},"canSend":true,"sendLabel":"Send","help":"Help","cancelLabel":"Cancel revision"}""")
        assertNull(build(stored, answers(*offered, "timesheetRevisionDraftState" to draft))!!.cancelChanges)
        assertNull(build(stored, answers(*offered), who = SheetReviewer(reviewer = false, subjectSelfSigned = false))!!.cancelChanges)
        assertNull(build(stored)!!.cancelChanges)
    }

    @Test fun aSelfSignedSheetOpensItsDeclinedEntriesUntilItIsExported() = runTest {
        val own = SheetReviewer(reviewer = true, subjectSelfSigned = true)
        assertTrue(build(signed, who = own)!!.declinedOpen)
        assertFalse(build(json("""{"person":true,"exported":true}"""), who = own)!!.declinedOpen)
        assertFalse(build(signed)!!.declinedOpen)
    }

    @Test fun aRuleWithoutAnAnswerIsRulesUnavailable() = runTest {
        for (rule in listOf("timesheetMakeChangesAction", "timesheetCorrectionOption", "timesheetRevisionReviewerMayEditBookings", "timesheetReviewerCancelChangesOffered", "personSignatureName", "timesheetTotals", "timesheetSnapshotReady", "signedTimesheetChangeForPeriod", "signedTimesheetActions", "timesheetLabourLineReviewActions", "timesheetLineAmountShown", "timesheetLateExtrasSummary", "isTimesheetManagerSigned")) {
            assertNull(rule, build(signed, answers() - rule))
        }
    }

    /** iOS `ClaimEvidenceLinks`: every file of an entry; an older expense that kept only a name says so. */
    @Test fun theFilesOfAnEntryAreThereToOpen() = runTest {
        val words = CannedEngine(mapOf("CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE" to { _: JsonArray -> JsonPrimitive("Older receipt, not stored") }))
        val file = json("""{"name":"Parking ticket","path":"p/1.jpg","kind":"photo"}""")
        assertEquals(listOf(file) to null, entryEvidence(words, json("""{"id":"e1","receiptName":"old.jpg","evidence":[$file]}""")))
        assertEquals(emptyList<JsonObject>() to "Older receipt, not stored", entryEvidence(words, json("""{"id":"e1","receiptName":"old.jpg","evidence":[]}""")))
        val none = CannedEngine(emptyMap())
        assertEquals("nothing to say, nothing asked", emptyList<JsonObject>() to null, entryEvidence(none, json("""{"id":"e1"}""")))
        assertNull(entryEvidence(none, json("""{"id":"e1","receiptName":"old.jpg"}""")))
    }

    // MARK: - Revisions, and the cards at the top

    private val exportedSheet = json("""{"person":true,"manager":true,"exported":true,"exportedAt":{"seconds":1796300000,"nanoseconds":0}}""")
    private val draftSheet = json("""{"revisionDraft":true,"reviewerBookingEdits":{"bookings__b1":{}}}""")

    /** The versions rules, as the contract answers them for [exportedSheet] and its REV 1. */
    private fun versionRules(vararg changes: Pair<String, JsonElement>) = answers(
        "canCreateTimesheetRevision" to json("""{"allowed":true,"reason":"ok","nextRevision":1,"documentId":"timesheet_u1_1_rev1","message":""}"""),
        "timesheetRevisionDue" to json("""{"due":false,"label":"","reviewerMessage":null}"""),
        "signedTimesheetChangeDetails" to json("""{"rows":[],"bookingRows":0,"firstDayLabel":null,"heading":"What changed","summary":"","collapsedCount":0,"showAllLabel":null}"""),
        "timesheetNextStep" to json("""{"whoseTurn":"nobody","viewerActs":false,"text":"Exported","tone":"done","generateInvoice":false}"""),
        "timesheetSignedLiveLines" to JsonArray(emptyList()),
        "timesheetBookingDocuments" to JsonArray(emptyList()),
        "bookingIdsForAccount" to JsonArray(listOf(JsonPrimitive("u1"))),
        "timesheetLateExtraFingerprintMap" to JsonObject(emptyMap()),
        "lineManagerSummary" to json("""{"ids":[{"id":"m1","name":"Pat Lee","resolved":true}],"label":"Pat Lee"}"""),
        "hasActiveLineManager" to flag(true),
        "timesheetRevisionIsDraft" to flag(false),
        "timesheetReviewerSessionRecords" to JsonArray(emptyList()),
        "TIMESHEET_EARLIER_VERSIONS_LABEL" to JsonPrimitive("Earlier versions"),
        "TIMESHEET_ORIGINAL_VERSION_LABEL" to JsonPrimitive("Original"),
        *changes,
    ) + mapOf<String, (JsonArray) -> JsonElement>(
        "timesheetVersionsForPeriod" to { a ->
            asked.getOrPut("timesheetVersionsForPeriod") { mutableListOf() } += a
            JsonArray(listOf(JsonArray((a[0] as JsonArray).sortedBy { it.jsonObject["documentId"]!!.jsonPrimitive.content }.mapIndexed { i, row ->
                JsonObject(row.jsonObject + mapOf("revision" to JsonPrimitive(i), "exported" to flag(row.jsonObject["data"]!!.jsonObject["exported"] == JsonPrimitive(true))))
            })))
        },
        "timesheetRevisionLabel" to { a -> JsonPrimitive("REV ${a[0].jsonPrimitive.content}") },
        "timesheetEarlierVersions" to { a -> JsonArray((a[0] as JsonArray).dropLast(1).reversed()) },
        "documentInstantMs" to { _ -> JsonPrimitive(1796300000000) },
        "timesheetLoadedSheet" to { a -> a[0] },
    )

    private val reviewerInput = json("""{"writerUserId":"m1"}""")
    private fun context(vararg versions: Pair<String, JsonObject>, read: Boolean = true, label: String = "") = SheetReviewContext(
        versions = if (read) versions.map { (id, data) -> StoredDocument(id, data) } else null, reviewer = reviewerInput, roster = listOf(person, pat), viewerIsAdmin = false,
        revisionLabel = label, nowMs = 0,
    )

    /** RULEBOOK §8 1.77.0, 1.90.0: an exported sheet is corrected in its next revision, named on the button's line. */
    @Test fun anExportedSheetOffersItsNextRevision() = runTest {
        val option = json("""{"action":"createRevision","label":"Correct this timesheet","help":"This creates REV 1 as a draft.","hasButton":true}""")
        val due = json("""{"due":true,"label":"REV 1","reviewerMessage":"The person signs an update."}""")
        val change = json("""{"changed":true,"exported":true,"reopened":false,"reviewerMessage":"Correct it on the next timesheet."}""")
        val rules = versionRules("timesheetCorrectionOption" to option, "timesheetRevisionDue" to due, "signedTimesheetChangeForPeriod" to change)
        val sheet = build(exportedSheet, rules, context = context("timesheet_u1_1" to exportedSheet))!!
        assertEquals(listOf("createRevision", "This creates REV 1 as a draft."), sheet.correction!!.run { listOf(action, help) })
        val asks = asked.getValue("timesheetCorrectionOption").last()[0].jsonObject
        assertEquals(listOf(flag(true), JsonPrimitive("REV 1"), flag(true)), listOf("revisionAllowed", "nextRevisionLabel", "revisionDraft").map(asks::get))
        assertEquals(reviewerInput, asked.getValue("canCreateTimesheetRevision").single()[0].jsonObject["reviewer"])
        assertEquals("the due revision's words, not the older note", SheetNotice("change", "The person signs an update."), sheet.notices.first())
        assertNull(sheet.draft)

        // Not this reviewer's to create, or one is open: no button.
        val refused = json("""{"allowed":false,"reason":"revision-open","nextRevision":null,"documentId":"","message":"One is open."}""")
        val none = build(exportedSheet, versionRules("canCreateTimesheetRevision" to refused), context = context("timesheet_u1_1" to exportedSheet))!!
        assertNull(none.correction)
        assertEquals(flag(false), asked.getValue("timesheetCorrectionOption").last()[0].jsonObject["revisionAllowed"])
    }

    /** An older version opened by its id: the pay run goes on in the one after it. */
    @Test fun aVersionWithALaterOneIsNotRevisedAgain() = runTest {
        val change = json("""{"changed":true,"exported":true,"reopened":false,"reviewerMessage":"Correct it on the next timesheet."}""")
        val both = context("timesheet_u1_1" to exportedSheet, "timesheet_u1_1_rev1" to exportedSheet)
        val sheet = build(exportedSheet, versionRules("signedTimesheetChangeForPeriod" to change), context = both)!!
        assertTrue("not asked", "canCreateTimesheetRevision" !in asked)
        assertEquals("the change is not the latest version's", JsonNull, asked.getValue("timesheetRevisionDue").single()[0].jsonObject["change"])
        assertEquals(listOf("overlap"), sheet.notices.map { it.id })
        assertTrue("only versions before it", sheet.cards!!.earlier.isEmpty())
    }

    @Test fun nothingAboutRevisionsShowsUntilTheVersionsAreRead() = runTest {
        val change = json("""{"changed":true,"exported":true,"reopened":false,"reviewerMessage":"Correct it on the next timesheet."}""")
        val sheet = build(exportedSheet, versionRules("signedTimesheetChangeForPeriod" to change), context = context(read = false))!!
        assertTrue("canCreateTimesheetRevision" !in asked && "timesheetVersionsForPeriod" !in asked)
        assertEquals(listOf(null, null), listOf(sheet.draft, sheet.cards))
        assertEquals("whether a revision is due is not known", listOf("overlap"), sheet.notices.map { it.id })
    }

    /** RULEBOOK §8 1.90.0: Send waits for something that differs from the exported version, bookings changed in the schedule included. */
    @Test fun aDraftRevisionIsSentOrCancelledByItsReviewer() = runTest {
        val state = json(
            """{"draft":true,"reviewerActs":true,"changes":{"bookingEdits":2},"canSend":true,"canCancel":true,"sendLabel":"Save changes and send timesheet to Sam",
                "help":"Sends REV 1 to Sam.","cancelLabel":"Cancel revision"}""",
        )
        val records = json("""{"rows":[{"key":"bookings__b1","kind":"booking","value":{"deleted":true}},{"key":"bookings__b2","kind":"booking","value":{"deleted":false}},{"key":"review__e1","kind":"review","value":{}}]}""")["rows"]!!
        val rules = versionRules(
            "timesheetRevisionIsDraft" to flag(true), "timesheetRevisionDraftState" to state, "timesheetReviewerSessionRecords" to records,
            "timesheetRevisionCancelConfirmMessage" to JsonPrimitive("Cancel REV 1?"), "signedTimesheetChangeForPeriod" to json("""{"changed":true,"bookingsChanged":true}"""),
        )
        val sheet = build(draftSheet, rules, documentId = "timesheet_u1_1_rev1", context = context("timesheet_u1_1" to exportedSheet, "timesheet_u1_1_rev1" to draftSheet, label = "REV 1"))!!
        val draft = sheet.draft!!
        assertEquals(listOf("timesheet_u1_1", "Cancel REV 1?", "Save changes and send timesheet to Sam"), listOf(draft.previousId, draft.question, draft.draft.sendLabel))
        assertTrue(draft.draft.canSend)
        val asks = asked.getValue("timesheetRevisionDraftState").last()[0].jsonObject
        assertEquals(listOf(draftSheet, exportedSheet, JsonPrimitive("Sam Jones"), JsonPrimitive("REV 1"), flag(true)), listOf("sheet", "previous", "personName", "revisionLabel", "liveDiffersFromPrevious").map(asks::get))
        assertEquals("the exported version against the bookings, no pay compared", listOf(exportedSheet, flag(false)), asked.getValue("signedTimesheetChangeForPeriod").last()[0].jsonObject.run { listOf(JsonObject((get("sheet") as JsonObject)), get("payLoaded")) })
        assertEquals(JsonArray(listOf(JsonPrimitive("REV 1"), JsonPrimitive(2), JsonPrimitive(1))), asked.getValue("timesheetRevisionCancelConfirmMessage").single())
        assertEquals(listOf(EarlierVersion("timesheet_u1_1", "Original", 1796300000000.0)), sheet.cards!!.earlier)

        // Somebody who does not review it has neither button.
        val other = build(draftSheet, rules, documentId = "timesheet_u1_1_rev1", who = SheetReviewer(reviewer = false, subjectSelfSigned = false), context = context("timesheet_u1_1" to exportedSheet))!!
        assertNull(other.draft)
    }

    @Test fun theStatusCardSaysWhoseTurnItIsAndWhatChanged() = runTest {
        val change = json("""{"reopened":true,"waitingFor":"lineManager","bookingsChanged":true,"signedEntriesChanged":false,"reviewerMessage":"Changed."}""")
        val row = """{"dayLabel":"Tue 17 Nov","title":"J-1","beforeText":"8h","afterText":"6h","chipLabel":"Changed","tone":"amber","accessibilityLabel":"x"}"""
        val details = json("""{"rows":[$row],"bookingRows":1,"firstDayLabel":"Tue 17 Nov","heading":"What changed","summary":"1 booking changed","collapsedCount":0,"showAllLabel":null}""")
        val step = json("""{"whoseTurn":"lineManager","viewerActs":true,"text":"Your turn: check the changes","tone":"action","generateInvoice":false}""")
        val stored = json("""{"person":true,"manager":true}""")
        val rules = versionRules("signedTimesheetChangeForPeriod" to change, "signedTimesheetChangeDetails" to details, "timesheetNextStep" to step)
        val cards = build(stored, rules, context = context("timesheet_u1_1" to stored))!!.cards!!
        assertEquals(OwnSheetStatus("Your turn: check the changes", "action"), cards.status)
        assertEquals("What changed" to listOf("J-1"), cards.changes!!.let { it.heading to it.rows.map { row -> row.title } })
        assertTrue(cards.earlier.isEmpty())
        assertEquals("in the reviewer's words", flag(true), asked.getValue("signedTimesheetChangeDetails").last()[0].jsonObject["viewerIsReviewer"])
        val asks = asked.getValue("timesheetNextStep").last()[0].jsonObject
        assertEquals(
            listOf("reviewer", "Sam Jones", "Pat Lee", "Tue 17 Nov").map(::JsonPrimitive) + JsonPrimitive(1) + flag(true),
            listOf("viewerRole", "personName", "lineManagerName", "changedDayLabel", "changedBookingCount", "hasLineManager").map(asks::get),
        )
        // While it waits for the person, what changed is on their page.
        val theirs = json("""{"reopened":true,"waitingFor":"person","bookingsChanged":true}""")
        val waiting = build(stored, versionRules("signedTimesheetChangeForPeriod" to theirs, "signedTimesheetChangeDetails" to details, "timesheetNextStep" to step), context = context("timesheet_u1_1" to stored))!!
        assertNull(waiting.cards!!.changes)
    }

    @Test fun noAnswerAboutTheVersionsIsNoPage() = runTest {
        val here = context("timesheet_u1_1" to exportedSheet)
        assertNotNull(build(exportedSheet, versionRules(), context = here))
        val needed = listOf(
            "timesheetVersionsForPeriod", "canCreateTimesheetRevision", "timesheetRevisionDue", "timesheetRevisionLabel", "timesheetRevisionIsDraft", "signedTimesheetChangeDetails", "timesheetNextStep",
            "timesheetBookingDocuments", "timesheetSignedLiveLines", "bookingIdsForAccount", "lineManagerSummary", "hasActiveLineManager", "timesheetEarlierVersions",
        )
        for (rule in needed) assertNull(rule, build(exportedSheet, versionRules() - rule, context = here))
    }
}
