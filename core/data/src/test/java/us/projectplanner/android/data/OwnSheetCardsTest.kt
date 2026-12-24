package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument

/** The cards of the person's own sheet ([OwnSheetCardBuilder]), with stand-in rulebook answers; the real ones are `PayDataTest`'s. */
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
        emptyList(), SheetLabourTotals("£0.00", null, "£0.00", false, "£0.00", "£0.00"), emptyList(), mustSignAgain = true, change = change, payrollLines = listOf(json("""{"id":"l1"}""")),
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
        "TIMESHEET_ORIGINAL_VERSION_LABEL" to JsonPrimitive("Original"),
        *changed,
    ).mapValues { (name, answer) -> { args: JsonArray -> asked[name] = args; answer } } +
        ("formatClockMinutes" to { args: JsonArray -> JsonPrimitive("clock ${args[0]}") })

    private suspend fun build(rules: Map<String, (JsonArray) -> JsonElement> = answers(), input: OwnCardsInput = input(), reads: OwnCardsReads = this.reads) =
        OwnSheetCardBuilder(CannedEngine(rules), "Europe/London", json("""{"id":"u1"}"""), listOf(person), emptyList()).build(input, reads)

    @Test fun everyCardIsTheRulesAnswer() = runTest {
        val cards = build()!!
        assertEquals(OwnSheetStatus("Your turn: sign again", "action", elsewhere = false), cards.status)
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
        assertEquals("signing an update to an exported sheet is not on Android", true, due.status!!.elsewhere)
        assertEquals(true, build(answers("timesheetNextStep" to json("""{"text":"x","tone":"action","generateInvoice":true}""")))!!.status!!.elsewhere)
    }

    /** A refused or failed read of the other versions leaves the turn unsaid; the leave and the line manager's changes stand. */
    @Test fun withoutTheVersionsNobodyIsToldWhoseTurnItIs() = runTest {
        val cards = build(answers("timesheetReviewerChangesForPerson" to oneChange), reads = reads.copy(versions = null))!!
        assertNull(cards.status)
        assertNull(cards.changes)
        assertEquals(1, cards.leave.size)
        assertEquals(1, cards.byManager!!.rows.size)
    }

    @Test fun aMissingAnswerIsNeverGuessed() = runTest {
        for (name in listOf("timesheetNextStep", "timesheetRevisionDue", "timesheetVersionsForPeriod", "timesheetLeaveLines", "hasActiveLineManager", "documentInstantMs")) {
            assertNull(name, build(answers() - name))
        }
    }
}
