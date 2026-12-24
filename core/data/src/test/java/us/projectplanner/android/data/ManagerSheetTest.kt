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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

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
            "timesheetTotalsShown" to { _ -> json("""{"totals":{"labour":446.25,"priceWork":100,"expenses":40,"extras":140,"submittedExtras":140,"total":586.25},"extrasLabel":"Extras","extras":140,"extrasWas":null,"note":null}""") },
            "timesheetSnapshotMoneyRowsCurrent" to { _ -> JsonArray(emptyList()) },
            "formatMoney" to { a -> JsonPrimitive("£%.2f".format(java.util.Locale.UK, a[0].jsonPrimitive.doubleOrNull ?: 0.0)) },
            "formatTimesheetHours" to { _ -> JsonPrimitive("14") },
            "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("The timesheet lines could not be worked out.") },
            "SIGNED_TIMESHEET_CHANGED_MESSAGE" to { _ -> JsonPrimitive("Changed since you signed.") },
            "TIMESHEET_LATE_EXTRAS_REVIEWER_MESSAGE" to { _ -> JsonPrimitive("Added after you signed it off.") },
            "overlappingBookingNote" to { _ -> JsonPrimitive("Two bookings overlap. Both are paid.") },
            "dayKeyInOrganizationZone" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) },
            "timesheetLateExtraReviewable" to { a -> flag(a[0].jsonObject["state"] != JsonPrimitive("ignored") && a[1].jsonObject["exported"] != JsonPrimitive(true)) },
            "timesheetLateExtraLabel" to { _ -> JsonPrimitive("Waiting for the line manager") },
            "claimEvidenceCountText" to { _ -> JsonPrimitive("1 piece of evidence") },
        ) + cannedMakeChangesRules + changes.associate { (name, answer) -> name to { _: JsonArray -> answer } }
        return base.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } }
    }

    private suspend fun build(
        stored: JsonObject, rules: Map<String, (JsonArray) -> JsonElement> = answers(), inputs: OwnLabourInputs = this.inputs,
        who: SheetReviewer = SheetReviewer(reviewer = true, subjectSelfSigned = false), late: String? = null, isRevision: Boolean = false,
    ): ManagerSheet? {
        val loaded = JsonObject(stored + mapOf("exportedAtStored" to (stored["exported"] ?: flag(false))) + listOfNotNull(late?.let { "lateExtras" to Json.parseToJsonElement(it) }))
        val request = ManagerSheetRequest("timesheet_u1_1", "u1", listOf("u1"), "2026-11-16", "2026-11-30", inputs, who, "2026-12-01T09:00:00.000Z")
        return ManagerSheetBuilder(CannedEngine(rules), "Europe/London", "GBP").build(request, stored, stored, loaded, pat, isRevision)
    }

    private val signed = json("""{"person":true}""")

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
        // RULEBOOK §8 1.167.0: the line manager's decisions count before anyone signs too, as in the copy a signature makes.
        assertEquals(JsonPrimitive("decided"), asked.getValue("timesheetTotals").last()[0].jsonObject["extrasMode"])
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

        assertFalse("nothing is open before the press", sheet.making || sheet.request.makingChanges)
        assertEquals(sheet, sheet.making(null))
        assertEquals("another sign-off since ends it", sheet, sheet.making("2026-12-01T10:00:00.000Z"))
        val making = sheet.making("2026-12-02T10:00:00.000Z")
        assertTrue(making.making && making.request.makingChanges)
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
        val sheet = build(JsonObject(emptyMap()), answers("timesheetRevisionReviewerMayEditBookings" to flag(true)), isRevision = true)!!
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
}
