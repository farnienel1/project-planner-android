package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.OwnTimesheetCorrection
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TimesheetEntryAdjustment

/** The cards of the person's own sheet ([OwnSheetCardBuilder]), with stand-in rulebook answers; the real ones are `PayDataTest`'s. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnSheetCardsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"u1","firstName":"Sam","surname":"Jones"}""")
    private val inputs = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = null, roster = listOf(person), bookings = emptyList(), managerSiteBookings = emptyList(),
        operatives = emptyList(), jobs = listOf(json("""{"id":"p1","jobNumber":"J-1","siteName":"Station Rd"}""")), payRateHistory = emptyList(),
        organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val change = json("""{"reopened":true,"waitingFor":"person"}""")
    private val labour = SheetLabour.Ready(
        emptyList(), SheetLabourTotals("£0.00", null, "£0.00", "Extras (price work & expenses)", "£0.00", "£0.00"), emptyList(), mustSignAgain = true, change = change, payrollLines = listOf(json("""{"id":"l1"}""")),
    )
    private fun input(labour: SheetLabour.Ready = this.labour) =
        OwnCardsInput(json("""{"userId":"u1"}"""), "sheet1", "2026-11-16", "2026-11-30", "", false, listOf("u1"), inputs, labour, "GBP", 5L)

    private val leave = listOf(json("""{"id":"h1"}"""))
    private val reads = OwnCardsReads(listOf(StoredDocument("sheet0", json("{}")), StoredDocument("sheet1", json("{}"))), leave, listOf("2026-11-25"))

    private val oneChange = json(
        """{"heading":"Changed since you signed","summary":"1 booking changed","rows":[{"dayLabel":"Mon 16 Nov","title":"J-1 · Station Rd","beforeText":"8h",
            "afterText":"4h","chipLabel":"Changed","tone":"amber","accessibilityLabel":"x"}],"collapsedCount":3,"showAllLabel":null,"firstDayLabel":"Mon 16 Nov","bookingRows":1}""",
    )
    private val none = json("""{"heading":"","summary":"","rows":[],"collapsedCount":3,"showAllLabel":null,"firstDayLabel":null,"bookingRows":0}""")
    private val chain = """[{"documentId":"sheet0","revision":0,"exported":true,"data":{"exportedAt":"then"}},{"documentId":"sheet1","revision":1,"exported":false,"data":{}}]"""
    private val asked = mutableMapOf<String, JsonArray>()

    private fun answers(vararg changed: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "leaveRecordsForAccount" to JsonArray(leave),
        "timesheetLeaveLines" to Json.parseToJsonElement("""[{"id":"h1|2026-11-18","leaveId":"h1","dayKey":"2026-11-18","timeSlot":"PM","label":"Annual leave (PM)"}]"""),
        "parsePayrollTimePolicyState" to json("""{"current":{}}"""),
        "effectivePayrollTimePolicy" to json("""{"standardDayStart":"07:30"}"""),
        "leaveHalfDayWindows" to json("""{"day":{"start":450,"end":960},"am":{"start":450,"end":705},"pm":{"start":705,"end":960}}"""),
        "timesheetLoadedSheet" to json("""{"revision":1,"exportedAtStored":false,"priceWorkEntries":[],"expenseEntries":[]}"""),
        "timesheetBookingDocuments" to JsonArray(emptyList()),
        "timesheetReviewerChangesForPerson" to none,
        "timesheetEntryAdjustmentRows" to JsonArray(emptyList()),
        "timesheetVersionsForPeriod" to Json.parseToJsonElement("[$chain]"),
        "timesheetRevisionDue" to json("""{"due":false,"label":""}"""),
        "timesheetEntryFingerprintMap" to json("""{"e1":"f1"}"""),
        "timesheetLateExtraFingerprintMap" to json("""{"late:e2":"f2"}"""),
        "timesheetSignedLiveLines" to JsonArray(emptyList()),
        "bookingIdsForAccount" to Json.parseToJsonElement("""["u1","op1"]"""),
        "signedTimesheetChangeDetails" to oneChange,
        "lineManagerSummary" to json("""{"ids":[{"id":"m1","name":"Pat Lee","resolved":true}]}"""),
        "timesheetDaysForPerson" to Json.parseToJsonElement("""["2026-11-16"]"""),
        "personSignatureName" to JsonPrimitive("Sam Jones"),
        "hasActiveLineManager" to JsonPrimitive(true),
        "timesheetNextStep" to json("""{"whoseTurn":"person","text":"Your turn: sign again","tone":"action","generateInvoice":false}"""),
        "timesheetEarlierVersions" to Json.parseToJsonElement("""[{"documentId":"sheet0","revision":0,"exported":true,"data":{"exportedAt":"then"}}]"""),
        "documentInstantMs" to JsonPrimitive(1_000),
        "TIMESHEET_EARLIER_VERSIONS_LABEL" to JsonPrimitive("Earlier versions"),
        "canCreateTimesheetRevision" to json("""{"allowed":false,"reason":"revision-open","nextRevision":null,"documentId":"","message":"Open already"}"""),
        "timesheetOwnerCanAddLateExtras" to json("""{"allowed":false,"message":"No"}"""),
        "timesheetLatestVersion" to json("""{"documentId":"sheet1"}"""),
        "timesheetCorrectionOption" to json("""{"action":null,"label":"Correct this timesheet","help":null,"hasButton":false}"""),
        "TIMESHEET_ORIGINAL_VERSION_LABEL" to JsonPrimitive("Original"),
        *changed,
    ).mapValues { (name, answer) -> { args: JsonArray -> asked[name] = args; answer } } +
        ("formatClockMinutes" to { args: JsonArray -> JsonPrimitive("clock ${args[0]}") })

    private suspend fun build(rules: Map<String, (JsonArray) -> JsonElement> = answers(), input: OwnCardsInput = input(), reads: OwnCardsReads = this.reads) =
        OwnSheetCardBuilder(CannedEngine(rules), "Europe/London", json("""{"id":"u1"}"""), listOf(person), emptyList()).build(input, reads)

    @Test fun everyCardIsTheRulesAnswer() = runTest {
        val cards = build()!!
        assertEquals(OwnSheetStatus("Your turn: sign again", "action", generatePrompt = null), cards.status)
        assertEquals(listOf(SheetChangeRow("Mon 16 Nov", "J-1 · Station Rd", "8h", "4h", "Changed", "amber", "x")), cards.changes!!.rows)
        assertEquals("Earlier versions" to listOf(EarlierVersion("sheet0", "Original", 1_000.0)), cards.earlierTitle to cards.earlier)
        assertEquals(listOf(SheetLeaveLine("h1|2026-11-18", "2026-11-18", "Annual leave (PM) · clock 705–clock 960")), cards.leave)
        assertNull("the line manager changed nothing", cards.byManager)
        val step = asked.getValue("timesheetNextStep").single().jsonObject
        assertEquals(listOf("person", "Pat Lee", "Mon 16 Nov"), listOf("viewerRole", "lineManagerName", "changedDayLabel").map { (step[it] as JsonPrimitive).content })
        assertEquals(change, step["change"])
        val details = asked.getValue("signedTimesheetChangeDetails").single().jsonObject
        assertEquals(json("""{"e1":"f1","late:e2":"f2"}"""), details["entryOptions"]!!.jsonObject["entryFingerprints"])
        assertEquals("a bank holiday is given to the rule", JsonPrimitive("2026-11-25"), (asked.getValue("timesheetLeaveLines")[3] as JsonArray).single())
        assertEquals("the pay run's own versions", Json.parseToJsonElement(chain), asked.getValue("timesheetRevisionDue").single().jsonObject["chain"])
    }

    /** RULEBOOK §8, 1.183.0: a day from when they were a manager that is not on this sheet still counts for what changed. */
    @Test fun whatChangedIsWorkedOutFromEveryBooking() = runTest {
        val every = listOf(json("""{"id":"l1"}"""), json("""{"id":"mgr-1"}"""))
        build(input = input(labour.copy(linesOfEveryBooking = every)))
        assertEquals(JsonArray(every), asked.getValue("timesheetSignedLiveLines")[0])
    }

    @Test fun twoLineManagersOrAnUnknownOneAreNotNamed() = runTest {
        for (ids in listOf("""[{"id":"m1","name":"Pat","resolved":true},{"id":"m2","name":"Lee","resolved":true}]""", """[{"id":"m1","name":"Unknown person","resolved":false}]""")) {
            build(answers("lineManagerSummary" to json("""{"ids":$ids}""")))
            assertEquals(JsonNull, asked.getValue("timesheetNextStep").single().jsonObject["lineManagerName"])
        }
    }

    @Test fun whatChangedShowsOnlyWhileItWaitsForThePerson() = runTest {
        val signed = labour.copy(mustSignAgain = false)
        assertNull(build(input = input(signed))!!.changes)
        val due = build(answers("timesheetRevisionDue" to json("""{"due":true,"label":"REV 1"}""")), input(signed))!!
        assertEquals(1, due.changes!!.rows.size)
    }

    /** "Next: generate your timesheet" heads the card while the line asks for it; the words are the rulebook's. */
    @Test fun theCardAsksThemToGenerateTheirTimesheet() = runTest {
        val generate = "timesheetNextStep" to json("""{"text":"x","tone":"done","generateInvoice":true}""")
        val cards = build(answers(generate, "TIMESHEET_GENERATE_INVOICE_PROMPT" to JsonPrimitive("Next: generate your timesheet")))!!
        assertEquals(OwnSheetStatus("x", "done", "Next: generate your timesheet"), cards.status)
        assertNull("no words: no answer, which the page says", build(answers(generate)))
    }

    /** "Correct this timesheet": what the rule is given, and the exported version an update is made from. */
    @Test fun theCorrectionIsTheRulesFromWhatThePersonMayDo() = runTest {
        assertNull("nothing to offer", build()!!.correction)
        val sign = json("""{"action":"reviewAndSignAgain","label":"Correct this timesheet","help":"This creates REV 2","hasButton":true}""")
        val may = json("""{"allowed":true,"reason":"ok","nextRevision":2,"documentId":"sheet2","message":""}""")
        val cards = build(answers("timesheetCorrectionOption" to sign, "canCreateTimesheetRevision" to may, "timesheetRevisionDue" to json("""{"due":true,"label":"REV 1"}"""), "timesheetRevisionLabel" to JsonPrimitive("REV 2")))!!
        assertEquals(OwnSheetCorrection(OwnTimesheetCorrection("reviewAndSignAgain", "Correct this timesheet", "This creates REV 2", true), "sheet1"), cards.correction)
        val given = asked.getValue("timesheetCorrectionOption").single().jsonObject
        assertEquals(
            json("""{"viewerIsSubject":true,"viewerIsReviewer":false,"selfSigned":false,"change":{"reopened":true},"revisionAllowed":true,"nextRevisionLabel":"REV 2","revisionDue":true,
                "lateExtrasAllowed":false,"lineManagerName":"Pat Lee","hasLineManager":true}"""),
            JsonObject(given - "sheet"),
        )
        val check = asked.getValue("canCreateTimesheetRevision").single().jsonObject
        assertEquals(JsonPrimitive(true) to Json.parseToJsonElement(chain), check["writerIsSubject"] to check["chain"])

        val extras = build(answers("timesheetCorrectionOption" to json("""{"action":"addLateExtras","label":"Correct this timesheet","help":"Add","hasButton":true}""")))!!
        assertNull("late extras go on this sheet", extras.correction!!.exportedDocumentId)
    }

    /** A refused or failed read of the other versions leaves the turn unsaid; the leave and the line manager's changes stand. */
    @Test fun withoutTheVersionsNobodyIsToldWhoseTurnItIs() = runTest {
        val cards = build(answers("timesheetReviewerChangesForPerson" to oneChange), reads = reads.copy(versions = null))!!
        assertNull(cards.status)
        assertNull(cards.changes)
        assertEquals(1, cards.leave.size)
        assertEquals(1, cards.byManager!!.rows.size)
    }

    // MARK: - "Line manager adjustments"

    private val entries = """"priceWorkEntries":[{"id":"p1"}],"expenseEntries":[{"id":"e1"}],"managerSignedByName":"Pat Lee""""
    private fun adjusted(vararg changed: Pair<String, JsonElement>) = answers(
        "timesheetLoadedSheet" to json("""{"revision":1,"exportedAtStored":false,$entries}"""),
        "timesheetEntryAdjustmentRows" to Json.parseToJsonElement("""[{"title":"Expense: Parking","decision":"declined","detail":null},{"title":"Price work: Extra","decision":"edited","detail":"£80.00 → £60.00"}]"""),
        "parseTimesheetStatusFields" to json("""{"managerSignedAtMs":5}"""),
        "isTimesheetManagerSigned" to JsonPrimitive(true),
        "TIMESHEET_ADJUSTMENTS_HEADING" to JsonPrimitive("Line manager adjustments"),
        "timesheetAdjustmentsSummary" to JsonPrimitive("Pat Lee reviewed your timesheet."),
        *changed,
    )
    /** The sheet with a stored decision on the day "l1". */
    private val dayDecided = input().copy(data = json("""{"userId":"u1","payrollLineReviews":{"l1":{"decision":"declined","reviewedBookingFingerprint":"then"}}}"""))

    @Test fun theAdjustmentsAreTheRulebooks() = runTest {
        val card = OwnSheetAdjustments(
            "Line manager adjustments", "Pat Lee reviewed your timesheet.",
            listOf(TimesheetEntryAdjustment("Expense: Parking", "declined", null), TimesheetEntryAdjustment("Price work: Extra", "edited", "£80.00 → £60.00")),
        )
        assertEquals(card, build(adjusted())!!.adjustments)
        assertEquals(
            "the entries as the rulebook read them, never the stored rows",
            json("""{"expenseEntries":[{"id":"e1"}],"priceWorkEntries":[{"id":"p1"}],"currency":"GBP"}"""), asked.getValue("timesheetEntryAdjustmentRows").single(),
        )
        assertEquals("the name they signed with", JsonPrimitive("Pat Lee"), asked.getValue("timesheetAdjustmentsSummary").single())
        assertFalse("no decision on a day: nothing is asked about one", "timesheetDayAdjustmentRows" in asked)
        assertEquals("without the other versions too", card, build(adjusted(), reads = reads.copy(versions = null))!!.adjustments)
    }

    /** Rulebook 1.190.0 (point 20): the days they changed or removed follow the entries. Fails without the fix: a changed day hid the whole card. */
    @Test fun theDaysTheyChangedFollowTheEntries() = runTest {
        val days = "timesheetDayAdjustmentRows" to Json.parseToJsonElement("""[{"title":"Mon 16 Nov · J-1","decision":"edited","detail":"£255.00 → £200.00"}]""")
        val rows = build(adjusted(days), dayDecided)!!.adjustments!!.rows
        assertEquals(listOf("Expense: Parking", "Price work: Extra", "Mon 16 Nov · J-1"), rows.map { it.title })
        assertEquals(TimesheetEntryAdjustment("Mon 16 Nov · J-1", "edited", "£255.00 → £200.00"), rows.last())
        assertEquals(
            "the stored decisions against the lines as they are now",
            json("""{"sheet":{"payrollLineReviews":${dayDecided.data["payrollLineReviews"]}},"lines":${JsonArray(labour.payrollLines)},"timeZone":"Europe/London","currency":"GBP"}"""),
            asked.getValue("timesheetDayAdjustmentRows").single(),
        )
        // The day alone is a card too; a decision that no longer counts for its day is no row.
        val none = "timesheetEntryAdjustmentRows" to JsonArray(emptyList())
        assertEquals(listOf("Mon 16 Nov · J-1"), build(adjusted(none, days), dayDecided)!!.adjustments!!.rows.map { it.title })
        assertNull(build(adjusted(none, "timesheetDayAdjustmentRows" to JsonArray(emptyList())), dayDecided)!!.adjustments)
        assertNull("no answer: no cards, which the page says", build(adjusted(), dayDecided))
    }

    /** No card before the line manager signs or with nothing changed. */
    @Test fun nothingAdjustedIsNoCard() = runTest {
        assertNull(build()!!.adjustments)
        assertNull("not signed yet", build(adjusted("isTimesheetManagerSigned" to JsonPrimitive(false)))!!.adjustments)
        for (name in listOf("timesheetEntryAdjustmentRows", "parseTimesheetStatusFields", "isTimesheetManagerSigned", "TIMESHEET_ADJUSTMENTS_HEADING", "timesheetAdjustmentsSummary"))
            assertNull(name, build(adjusted() - name))
    }

    @Test fun aMissingAnswerIsNeverGuessed() = runTest {
        for (name in listOf("timesheetNextStep", "timesheetRevisionDue", "timesheetVersionsForPeriod", "timesheetLeaveLines", "hasActiveLineManager", "documentInstantMs", "canCreateTimesheetRevision",
            "timesheetOwnerCanAddLateExtras", "timesheetCorrectionOption")) {
            assertNull(name, build(answers() - name))
        }
    }

    private val page = SheetDetail(
        documentId = "sheet1", personName = "Sam Jones", startDayKey = "2026-11-16", endDayKey = "2026-11-30", revisionLabel = "",
        exists = true, bucket = "pending", operativeSigned = true, operativeSignedBy = "Sam Jones", operativeSignedDayKey = "2026-12-01",
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, timeZone = "Europe/London",
        labour = labour, cardsInput = input(),
    )

    /** Known issue #401: no leave shown must never mean "not loaded", so a failed or late read is said, until the server answers. */
    @Test fun leaveThatFailedOrIsLateIsSaidUntilTheServerAnswers() = runTest {
        val source = MutableStateFlow<Live?>(null)
        val session = Session("u1", "sam@example.test", "orgA", "Acme", "Europe/London", "operative", person, person)
        val versions = flowOf(PlannedRows(reads.versions!!, fromCache = false, failedSources = 0))
        var last: OwnSheetCards? = null
        backgroundScope.launch {
            OwnSheetCardReads(CannedEngine(answers()), source, versions, session, null, offlineWaitMs = 1_000)
                .with(flowOf(PayLoad.Ready(page, offline = false)), listOf("u1"), JsonObject(emptyMap()), listOf(person), emptyList())
                .collect { last = (it as PayLoad.Ready).value.cards }
        }
        advanceTimeBy(900)
        assertNull("the sheet does not wait, and nothing is said too soon", last)
        advanceTimeBy(200)
        assertEquals("late", true, last!!.leaveNotLoaded)
        source.value = Live.Rows(leave, fromCache = false, failedSources = 0)
        runCurrent()
        assertEquals(false to 1, last!!.leaveNotLoaded to last!!.leave.size)
        source.value = Live.Rows(leave, fromCache = true, failedSources = 0, serverAnswered = true)
        runCurrent()
        assertEquals("their own request still to be sent", false, last!!.leaveNotLoaded)
        source.value = Live.Rows(emptyList(), fromCache = true, failedSources = 1)
        runCurrent()
        assertEquals("failed", true, last!!.leaveNotLoaded)
    }

    // MARK: - The person's leave on their reviewer's page (known issue #152 (1))

    private val request = ManagerSheetRequest(
        "sheet1", "u1", listOf("u1", "u1-old"), "2026-11-16", "2026-11-30",
        inputs.copy(person = json("""{"id":"u1","email":"sam@example.test","formerUserIds":["u1-invite"]}""")), SheetReviewer(reviewer = true, subjectSelfSigned = false), shown = JsonObject(emptyMap()),
    )
    private val reviewed = page.copy(labour = null, cardsInput = null, manager = ManagerSheet(
        wait = null, lines = emptyList(), totals = null, notices = emptyList(), canReview = true, lateExtras = emptyList(), lateExtrasNote = null,
        signOff = ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false), signerName = "Pat", currency = "GBP", request = request, changes = BookingChanges.OPEN,
    ))

    /** The latest [ReviewLeave] beside [page] for [source], the reviewer reading [every]body's leave or only their own. */
    private fun TestScope.reviewLeave(
        source: MutableStateFlow<Live?>, every: Boolean? = true, rules: Map<String, (JsonArray) -> JsonElement> = answers(), page: SheetDetail = reviewed,
    ): () -> SheetDetail {
        var last = page
        backgroundScope.launch {
            ReviewSheetLeaveReads(CannedEngine(rules), source, flowOf(every), "Europe/London", null, offlineWaitMs = 1_000)
                .with(flowOf(PayLoad.Ready(page, offline = false)), JsonObject(emptyMap()), emptyList())
                .collect { last = (it as PayLoad.Ready).value }
        }
        runCurrent()
        return { last }
    }

    @Test fun aReviewerSeesThePersonsApprovedLeave() = runTest {
        val shown = reviewLeave(MutableStateFlow(Live.Rows(leave, fromCache = false, failedSources = 0)))
        assertEquals(ReviewLeave(listOf(SheetLeaveLine("h1|2026-11-18", "2026-11-18", "Annual leave (PM) · clock 705–clock 960"))), shown().reviewLeave)
        assertEquals("the reviewed person, never the reviewer", json("""{"id":"u1","email":"sam@example.test","formerIds":["u1-invite"],"aliasIds":["u1","u1-old"]}"""), asked.getValue("leaveRecordsForAccount")[1])
        assertEquals("the pay run", json("""{"startDayKey":"2026-11-16","endDayKey":"2026-11-30"}"""), asked.getValue("timesheetLeaveLines")[1])
        assertEquals("the page itself is untouched", reviewed, shown().copy(reviewLeave = null))
    }

    /** The page never waits for the leave, and leave that is not in is said, never shown as none. */
    @Test fun aReviewersPageSaysLeaveThatCouldNotBeRead() = runTest {
        val source = MutableStateFlow<Live?>(null)
        val shown = reviewLeave(source)
        assertEquals(reviewed, shown())
        advanceTimeBy(1_100)
        assertEquals("late", true, shown().reviewLeave!!.notLoaded)
        source.value = Live.Rows(leave, fromCache = false, failedSources = 0)
        runCurrent()
        assertEquals(false to 1, shown().reviewLeave!!.notLoaded to shown().reviewLeave!!.lines.size)
        source.value = Live.Rows(emptyList(), fromCache = true, failedSources = 1)
        runCurrent()
        assertEquals("failed", true, shown().reviewLeave!!.notLoaded)
        source.value = Live.RulesUnavailable
        runCurrent()
        assertEquals(ReviewLeave(rulesUnavailable = true), shown().reviewLeave)
    }

    /**
     * Somebody at the operative level with `operativeOwnLeave` on may read only their own leave. No connection brings the person's, so
     * nothing is said, as on the iPhone; a plan nobody has answered for is still a read that failed.
     */
    @Test fun aReviewerWhoMayReadOnlyTheirOwnLeaveIsToldNothing() = runTest {
        val none = answers("leaveRecordsForAccount" to JsonArray(emptyList()))
        for (source in listOf(Live.Rows(emptyList(), fromCache = false, failedSources = 0), null)) {
            val shown = reviewLeave(MutableStateFlow(source), every = false, rules = none)
            advanceTimeBy(1_100)
            assertEquals(ReviewLeave(), shown().reviewLeave)
        }
        val unknown = reviewLeave(MutableStateFlow(Live.Rows(emptyList(), fromCache = false, failedSources = 0)), every = null, rules = none)
        advanceTimeBy(1_100)
        assertEquals(ReviewLeave(notLoaded = true), unknown().reviewLeave)
    }

    @Test fun aReviewersLeaveIsNeverGuessed() = runTest {
        for (name in listOf("leaveRecordsForAccount", "timesheetLeaveLines", "parsePayrollTimePolicyState", "leaveHalfDayWindows")) {
            val shown = reviewLeave(MutableStateFlow(Live.Rows(leave, fromCache = false, failedSources = 0)), rules = answers() - name)
            assertEquals(name, ReviewLeave(rulesUnavailable = true), shown().reviewLeave)
        }
    }

    // MARK: Payment Runs and Payouts

    private suspend fun runs(invoicing: String, vararg more: Pair<String, JsonElement>) = CannedEngine(
        mapOf<String, (JsonArray) -> JsonElement>("capitalizeTimesheetWeekday" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.replaceFirstChar(Char::uppercase)) }) +
            more.associate { (name, value) -> name to { _: JsonArray -> value } },
    ).sheetPayRuns(json(invoicing))

    /** iOS `paymentSummary`, web `PaymentRunsBox`: every run, each with its own payment date when one is set for it. */
    @Test fun everyRunIsListedWithItsPayout() = runTest {
        val ranges = """"paymentRunMode":"date_ranges","paymentRunDateRanges":[{"startDay":"1","endDay":"15"},{"startDay":"16","endDay":"31"}]"""
        assertEquals(
            listOf(SheetPayRun("1" to "15", payoutDay = "20"), SheetPayRun("16" to "31")),
            runs("""{$ranges,"paymentDateMode":"specific_dates","paymentDates":["20",""]}"""),
        )
        assertEquals(
            listOf(SheetPayRun("1" to "15", payoutWeekday = "Friday"), SheetPayRun("16" to "31", payoutWeekday = "Friday")),
            runs("""{$ranges,"paymentDateMode":"recurring_date","recurringPaymentDay":"friday"}"""),
        )
    }

    /** A weekly run is `paymentRunScheduleRows`' sentence; without an answer nothing is guessed. */
    @Test fun aWeeklyRunIsTheRulebooksSentence() = runTest {
        val weekly = """{"paymentRunMode":"recurring_timeframe","paymentDateMode":"recurring_date","recurringPaymentDay":"friday"}"""
        val row = Json.parseToJsonElement("""[{"label":"Run","text":"In arrears: Monday to Sunday (of the previous week)"}]""")
        assertEquals(listOf(SheetPayRun(week = "In arrears: Monday to Sunday (of the previous week)", payoutWeekday = "Friday")), runs(weekly, "paymentRunScheduleRows" to row))
        assertNull(runs(weekly))
    }

    /** Known issue #792: a card with no answer is asked for again on a Try again; the sheet itself stays. */
    @Test fun tryAgainAsksForTheCardsAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        var answering = false
        val rules = answers()
        val engine = CannedEngine(rules + ("timesheetLeaveLines" to { a: JsonArray -> if (answering) rules.getValue("timesheetLeaveLines")(a) else JsonNull }))
        val session = Session("u1", "sam@example.test", "orgA", "Acme", "Europe/London", "operative", person, person)
        var last: OwnSheetCards? = null
        backgroundScope.launch {
            OwnSheetCardReads(
                engine, MutableStateFlow(Live.Rows(leave, fromCache = false, failedSources = 0)), flowOf(PlannedRows(reads.versions!!, fromCache = false, failedSources = 0)),
                session, null, offlineWaitMs = 1_000, asked = retries.asked,
            ).with(flowOf(PayLoad.Ready(page, offline = false)), listOf("u1"), JsonObject(emptyMap()), listOf(person), emptyList()).collect { last = (it as PayLoad.Ready).value.cards }
        }
        assertEquals(true, last!!.rulesUnavailable)
        answering = true
        retries.askAndWait()
        assertEquals(false to 1, last!!.rulesUnavailable to last!!.leave.size)
    }

    /** And the payment runs: only they are asked for again, on the tap and not before; the sheet is not read again. */
    @Test fun tryAgainAsksForThePaymentRunsAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        var answering = false
        var reads = 0
        var asks = 0
        val row = Json.parseToJsonElement("""[{"label":"Run","text":"Monday to Sunday"}]""")
        val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
            "capitalizeTimesheetWeekday" to { _ -> JsonPrimitive("Friday") },
            "paymentRunScheduleRows" to { _ -> asks++; if (answering) row else JsonNull },
        ))
        val invoicing = json("""{"paymentRunMode":"recurring_timeframe","paymentDateMode":"recurring_date","recurringPaymentDay":"friday"}""")
        val sheet = flow<PayLoad<SheetDetail>> {
            reads++
            emit(PayLoad.Ready(page.copy(payRuns = SheetPayRuns(engine.sheetPayRuns(invoicing), "Paid by noon")), offline = false))
        }
        var last: SheetPayRuns? = null
        backgroundScope.launch { engine.payRunsAgain(sheet, invoicing, retries.asked).collect { last = (it as PayLoad.Ready).value.payRuns } }
        assertEquals(SheetPayRuns(null, "Paid by noon"), last)
        assertEquals("the sheet waits for no second question", 1, asks)
        retries.askAndWait()
        assertEquals("still no answer: it stays askable", SheetPayRuns(null, "Paid by noon") to 2, last to asks)
        answering = true
        retries.askAndWait()
        assertEquals(SheetPayRuns(listOf(SheetPayRun(week = "Monday to Sunday", payoutWeekday = "Friday")), "Paid by noon"), last)
        assertEquals("the sheet is read once", 1, reads)
    }

    /** And the person's leave on their reviewer's page. */
    @Test fun tryAgainAsksForTheReviewedPersonsLeaveAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        var answering = false
        val rules = answers()
        val engine = CannedEngine(rules + ("timesheetLeaveLines" to { a: JsonArray -> if (answering) rules.getValue("timesheetLeaveLines")(a) else JsonNull }))
        var last: ReviewLeave? = null
        backgroundScope.launch {
            ReviewSheetLeaveReads(engine, MutableStateFlow(Live.Rows(leave, fromCache = false, failedSources = 0)), flowOf(true), "Europe/London", null, offlineWaitMs = 1_000, asked = retries.asked)
                .with(flowOf(PayLoad.Ready(reviewed, offline = false)), JsonObject(emptyMap()), emptyList()).collect { last = (it as PayLoad.Ready).value.reviewLeave }
        }
        assertEquals(true, last!!.rulesUnavailable)
        answering = true
        retries.askAndWait()
        assertEquals(false to 1, last!!.rulesUnavailable to last!!.lines.size)
    }
}
