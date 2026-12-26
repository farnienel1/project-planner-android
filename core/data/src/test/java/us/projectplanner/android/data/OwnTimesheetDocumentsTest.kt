package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * "Generate Timesheet" on the person's own sheet ([OwnDocumentOffers], [OwnTimesheetDocuments]) with stand-in rulebook answers:
 * when it is offered, what the page and the evidence pages are made from, and what is said when it cannot be made.
 */
class OwnTimesheetDocumentsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray

    private val person = json("""{"id":"u1","firstName":"Sam"}""")
    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", person, JsonObject(emptyMap()))
    private val inputs = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = null, roster = listOf(person), bookings = emptyList(), managerSiteBookings = emptyList(),
        operatives = listOf(json("""{"id":"op1"}""")), jobs = emptyList(), payRateHistory = listOf(json("""{"id":"h1"}""")),
        organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val labour = SheetLabour.Ready(
        emptyList(), SheetLabourTotals("£0.00", null, "£0.00", "Extras", "£0.00", "£0.00"), emptyList(), mustSignAgain = false, payrollLines = listOf(json("""{"id":"l1"}""")), decidedInTotals = true,
    )
    private val stored = json("""{"userId":"u1","mark":"stored"}""")
    private fun cards(labour: SheetLabour.Ready = this.labour, id: String = "sheet1") =
        OwnCardsInput(stored, id, "2026-11-16", "2026-11-22", "", false, listOf("u1", "old"), inputs, labour, "GBP", 5L)

    private fun sheet(
        labour: SheetLabour? = this.labour, signed: Boolean = true, managerSigned: Boolean = true, counterSigned: Boolean = true, id: String = "sheet1",
    ) = SheetDetail(
        documentId = id, personName = "Sam Jones", startDayKey = "2026-11-16", endDayKey = "2026-11-22", revisionLabel = "",
        exists = true, bucket = "signedOff", operativeSigned = signed, operativeSignedBy = "Sam Jones", operativeSignedDayKey = null,
        managerSigned = managerSigned, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, timeZone = "Europe/London",
        labour = labour, signing = SheetSigning(counterSigned, SignOffer.Signed), cardsInput = (labour as? SheetLabour.Ready)?.let { cards(it, id) },
    )

    private val asked = mutableMapOf<String, JsonArray>()
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseTimesheetStatusFields" to { a -> a[0] },
        "isTimesheetFullySigned" to { _ -> JsonPrimitive(true) },
        "signedTimesheetActions" to { _ -> json("""{"personMaySignAgain":false,"lineManagerMayCounterSign":true,"mayExport":true,"mayGenerateInvoice":true,"rebuildSnapshot":false}""") },
        // Stands for the rule: pressed when it is signed off, loaded and not being built again, else what it was asked with stands in for its line.
        "timesheetGenerateButton" to { a ->
            val input = a[0].jsonObject
            fun on(key: String) = input[key] == JsonPrimitive(true)
            val why = when {
                !on("signedOff") -> if (input["change"] is JsonObject) "Bookings changed" else "Sign it first"
                on("beingRebuilt") -> "Being rebuilt"
                else -> (input["loadingText"] as? JsonPrimitive)?.contentOrNull
            }
            JsonObject(mapOf("enabled" to JsonPrimitive(why == null), "reason" to JsonPrimitive(why)))
        },
        "TIMESHEET_PAY_INPUTS_LOADING_MESSAGE" to { _ -> JsonPrimitive("Loading pay") },
        "parseTimesheetRevisionDocId" to { a ->
            val id = (a[0] as JsonPrimitive).content
            JsonObject(mapOf("documentId" to a[0], "baseDocumentId" to JsonPrimitive(id.substringBefore("_rev")), "revision" to JsonPrimitive(id.substringAfter("_rev", "0").toInt())))
        },
        "taskViewerRole" to { _ -> json("""{"role":"operative"}""") },
        "canViewSensitiveProfile" to { _ -> JsonPrimitive(true) },
        "SENSITIVE_EXPORT_OPTION_LABEL" to { _ -> JsonPrimitive("Include UTR and VAT numbers") },
        "exportIncludesSensitiveFields" to { a -> JsonPrimitive(a[0].jsonObject["requested"] == JsonPrimitive(true) && a[0].jsonObject["canView"] == JsonPrimitive(true)) },
        "sensitiveProfileDocPath" to { a -> JsonPrimitive("users/${(a[0] as JsonPrimitive).content}/private/tax") },
        "resolveSensitiveProfile" to { a -> JsonObject(mapOf("utrNumber" to ((a[0].jsonObject["privateDoc"] as? JsonObject)?.get("utr") ?: JsonPrimitive("")), "vatNumber" to JsonPrimitive("GB1"))) },
        "timesheetLoadedSheet" to { _ -> json("""{"mark":"loaded"}""") },
        "timesheetRateChangeNotes" to { _ -> list("""["Rate updated"]""") },
        "timesheetRevisionDocId" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content + ((a[1] as JsonPrimitive).content.takeIf { it != "0" }?.let { "_rev$it" } ?: "")) },
        "parsePayrollTimePolicyState" to { _ -> json("""{"current":{}}""") },
        "timesheetEntryFingerprintMap" to { _ -> JsonObject(emptyMap()) },
        "timesheetDaysForPerson" to { _ -> list("""["2026-11-16"]""") },
        "timesheetDocumentLines" to { _ -> list("""[{"kind":"labour","entryId":null,"amount":100},{"kind":"expense","entryId":"e1","amount":12}]""") },
        "timesheetDocumentTotal" to { _ -> JsonPrimitive(112) },
        "timesheetVersionsForPeriod" to { a -> JsonArray(listOf(a[0])) },
        "timesheetRevisionCopy" to { _ -> json("""{"invoiceNumber":null,"note":null}""") },
        "TIMESHEET_DOCUMENT_PAYMENT_RUN_LABEL" to { _ -> JsonPrimitive("Payment run") },
        "timesheetDocument" to { a -> JsonObject(a[0].jsonObject + ("title" to JsonPrimitive("Timesheet"))) },
        "parseTimesheetEntries" to { _ -> json("""{"expenseEntries":[],"priceWorkEntries":[]}""") },
        "timesheetEvidencePages" to { _ -> list("""[{"path":"a.jpg","drawAs":"image"}]""") },
        "timesheetGeneratedFileName" to { a -> JsonPrimitive("Timesheet-${(a[0] as JsonPrimitive).content}.pdf") },
    )

    private fun engine(vararg changed: Pair<String, (JsonArray) -> JsonElement>, without: String? = null) =
        CannedEngine((rules + changed - setOfNotNull(without)).mapValues { (name, answer) -> { args: JsonArray -> asked[name] = args; answer(args) } })

    private suspend fun offer(sheet: SheetDetail, engine: CannedEngine = engine()): OwnDocumentOffer? =
        (OwnDocumentOffers(engine, session).with(flowOf(PayLoad.Ready(sheet, offline = false))).first() as PayLoad.Ready).value.ownDocument

    // MARK: - When it is offered

    private val notSigned: Pair<String, (JsonArray) -> JsonElement> = "isTimesheetFullySigned" to { _ -> JsonPrimitive(false) }
    private val changed: Pair<String, (JsonArray) -> JsonElement> =
        "signedTimesheetActions" to { _ -> json("""{"personMaySignAgain":true,"lineManagerMayCounterSign":false,"mayExport":false,"mayGenerateInvoice":false,"rebuildSnapshot":false}""") }

    @Test fun aSignedOffSheetIsReadyWithTheFiguresOfThePage() = runTest {
        val ready = offer(sheet()) as OwnDocumentOffer.Ready
        assertEquals(cards(), ready.request.input)
        assertEquals("Include UTR and VAT numbers" to true, ready.taxIdsLabel to ready.counterSigned)
        assertEquals("their stored fields decide", stored, asked.getValue("isTimesheetFullySigned")[0])
        assertNull("no switch for a person who may not see them", (offer(sheet(), engine("canViewSensitiveProfile" to { _ -> JsonPrimitive(false) })) as OwnDocumentOffer.Ready).taxIdsLabel)
        assertEquals(false, (offer(sheet(managerSigned = false, counterSigned = false)) as OwnDocumentOffer.Ready).counterSigned)
    }

    /** The decisions count where they count in the page's own total ([SheetLabour.Ready.decidedInTotals]). */
    @Test fun theDecisionsCountAsInThePagesTotal() = runTest {
        assertEquals(true, (offer(sheet()) as OwnDocumentOffer.Ready).request.decided)
        assertEquals(false, (offer(sheet(labour.copy(decidedInTotals = false))) as OwnDocumentOffer.Ready).request.decided)
    }

    @Test fun untilItIsSignedOffTheButtonIsGrey() = runTest {
        assertEquals(OwnDocumentOffer.Locked("Sign it first"), offer(sheet(signed = false, managerSigned = false), engine(notSigned)))
        // Signed off, then its bookings changed: the rule holds it, and says so (P765).
        assertEquals(OwnDocumentOffer.Locked("Bookings changed"), offer(sheet(labour.copy(change = change), managerSigned = false, counterSigned = false), engine(changed)))
        assertEquals("its empty signed copy is being built again", OwnDocumentOffer.Locked("Being rebuilt"), offer(sheet(labour.copy(copyBeingRebuilt = true))))
    }

    private val change = json("""{"reopened":true,"bookingsChanged":true,"signedEntriesChanged":false,"waitingFor":"person"}""")

    /** The line under it (P765): from who has signed, who still must, and what changed since. */
    @Test fun theGreyButtonsLineIsTheRulebooks() = runTest {
        for (signed in listOf(false, true)) for (lineManagerSigns in listOf(false, true)) {
            assertEquals(OwnDocumentOffer.Locked("Sign it first"), offer(sheet(signed = signed, managerSigned = false, counterSigned = lineManagerSigns), engine(notSigned)))
            assertEquals(
                json("""{"signed":$signed,"lineManagerSigns":$lineManagerSigns,"signedOff":false,"loadingText":null,"beingRebuilt":false,"change":null}"""),
                asked.getValue("timesheetGenerateButton").single(),
            )
        }
        // Signed by both, then changed: not signed off any more, and the rule gets the whole change.
        assertEquals(OwnDocumentOffer.Locked("Bookings changed"), offer(sheet(labour.copy(change = change)), engine(changed)))
        assertEquals(
            json("""{"signed":true,"lineManagerSigns":true,"signedOff":false,"loadingText":null,"beingRebuilt":false,"change":$change}"""),
            asked.getValue("timesheetGenerateButton").single(),
        )
        assertEquals("no button without the rule's answer", OwnDocumentOffer.RulesUnavailable, offer(sheet(signed = false, managerSigned = false), engine(notSigned, without = "timesheetGenerateButton")))
        // A grey button always says why.
        val silent: Pair<String, (JsonArray) -> JsonElement> = "timesheetGenerateButton" to { _ -> json("""{"enabled":false,"reason":null}""") }
        assertEquals(OwnDocumentOffer.RulesUnavailable, offer(sheet(), engine(silent)))
    }

    /** "Not loaded" is not "unchanged": a signed-off sheet waits for its bookings with the rulebook's words. */
    @Test fun aSignedOffSheetWaitsForItsBookings() = runTest {
        assertEquals(OwnDocumentOffer.Checking("Loading bookings", failed = false), offer(sheet(SheetLabour.Waiting("Loading bookings", failed = false))))
        assertEquals(OwnDocumentOffer.Checking("Not worked out", failed = true), offer(sheet(SheetLabour.Failed("Not worked out"))))
        assertEquals("nothing says yet what it waits for", OwnDocumentOffer.Checking("Loading pay", failed = false), offer(sheet(labour = null)))
        // Not signed off: whose turn it is, at once; the bookings, once read, say whether anything changed since it was signed.
        assertEquals(OwnDocumentOffer.Locked("Sign it first"), offer(sheet(SheetLabour.Waiting("Loading bookings", failed = false), managerSigned = false)))
        // Figures from the phone's own copy, with no signal: shown, never made into a document.
        val held = labour.copy(held = SheetLabour.Waiting("Loading bookings", failed = false))
        assertEquals(OwnDocumentOffer.Checking("Loading bookings", failed = false), offer(sheet(held).copy(cardsInput = null)))
    }

    @Test fun withoutAnAnswerThePageStaysAndTheButtonSaysSo() = runTest {
        for (missing in listOf("parseTimesheetStatusFields", "isTimesheetFullySigned", "signedTimesheetActions", "timesheetGenerateButton", "taskViewerRole", "canViewSensitiveProfile", "SENSITIVE_EXPORT_OPTION_LABEL"))
            assertEquals(missing, OwnDocumentOffer.RulesUnavailable, offer(sheet(), engine(without = missing)))
        // A page they do not sign on has none, and a page still loading is passed on as it is.
        assertNull(offer(sheet().copy(signing = null)))
        val loading: PayLoad<SheetDetail> = PayLoad.RulesUnavailable
        assertSame(loading, OwnDocumentOffers(engine(), session).with(flowOf(loading)).first())
    }

    /** Try again asks for it again, on the tap and not before; the sheet is not read again, and once answered nothing is. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun tryAgainAsksForTheirDocumentAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        var answering = false
        var reads = 0
        val engine = engine("isTimesheetFullySigned" to { _ -> if (answering) JsonPrimitive(true) else JsonNull })
        fun asks() = engine.calls.count { it == "isTimesheetFullySigned" }
        val page = flow<PayLoad<SheetDetail>> {
            reads++
            emit(PayLoad.Ready(sheet(), offline = false))
        }
        var last: OwnDocumentOffer? = null
        backgroundScope.launch { OwnDocumentOffers(engine, session).with(page, retries.asked).collect { last = (it as PayLoad.Ready).value.ownDocument } }
        assertEquals(OwnDocumentOffer.RulesUnavailable to 1, last to asks())
        retries.askAndWait()
        assertEquals("still no answer: it stays askable", OwnDocumentOffer.RulesUnavailable to 2, last to asks())
        answering = true
        retries.askAndWait()
        assertEquals(cards(), (last as OwnDocumentOffer.Ready).request.input)
        retries.askAndWait()
        assertEquals("answered: not asked again, and the sheet is read once", 3 to 1, asks() to reads)
    }

    /** One tap brings the payment runs too, put together as `PayData` does: the other way round, the sheet with its document came without them. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun oneTryAgainBringsTheDocumentAndThePaymentRuns() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        var answering = false
        val engine = engine(
            "isTimesheetFullySigned" to { _ -> if (answering) JsonPrimitive(true) else JsonNull },
            "capitalizeTimesheetWeekday" to { _ -> JsonPrimitive("Friday") },
            "paymentRunScheduleRows" to { _ -> if (answering) list("""[{"label":"Run","text":"Monday to Sunday"}]""") else JsonNull },
        )
        val invoicing = json("""{"paymentRunMode":"recurring_timeframe","paymentDateMode":"recurring_date","recurringPaymentDay":"friday"}""")
        val page = flowOf<PayLoad<SheetDetail>>(PayLoad.Ready(sheet().copy(payRuns = SheetPayRuns(null, "Paid by noon")), offline = false))
        var last: SheetDetail? = null
        backgroundScope.launch {
            OwnDocumentOffers(engine, session).with(engine.payRunsAgain(page, invoicing, retries.asked), retries.asked).collect { last = (it as PayLoad.Ready).value }
        }
        assertEquals(OwnDocumentOffer.RulesUnavailable to null, last!!.ownDocument to last!!.payRuns!!.runs)
        answering = true
        retries.askAndWait()
        assertTrue("${last!!.ownDocument}", last!!.ownDocument is OwnDocumentOffer.Ready)
        assertEquals(listOf(SheetPayRun(week = "Monday to Sunday", payoutWeekday = "Friday")), last!!.payRuns!!.runs)
    }

    // MARK: - Making it

    private class Reader(private val docs: Map<String, DocumentRead>) : DocumentReader {
        val read = mutableListOf<String>()
        override suspend fun serverThenCache(path: String): DocumentRead {
            read += path
            return docs[path] ?: DocumentRead.Missing
        }
        override suspend fun serverOnly(path: String) = serverThenCache(path)
    }

    private class Drawn(val document: JsonObject, val evidence: List<JsonObject>, val footer: String)

    private var drawn: Drawn? = null
    private val pdf = OwnTimesheetPdfMaker { document, evidence, footer ->
        drawn = Drawn(document, evidence, footer)
        byteArrayOf(1, 2)
    }
    private fun documents(engine: CannedEngine, reader: Reader = Reader(emptyMap()), pdf: OwnTimesheetPdfMaker = this.pdf) = OwnTimesheetDocuments(engine, reader, pdf) { 1_791_187_620_000 }
    private fun request(id: String = "sheet1", decided: Boolean = true) = OwnDocumentRequest(cards(id = id), "Sam Jones", decided)

    @Test fun thePageIsMadeFromThePagesFiguresWithTheRateChangesAndTheEvidence() = runTest {
        val made = documents(engine()).make(session, request(), includeTaxIds = false) as OwnDocumentOutcome.Ready
        assertEquals("Timesheet-Sam Jones.pdf", made.fileName)
        val lines = asked.getValue("timesheetDocumentLines")[0].jsonObject
        assertEquals("the sheet and lines on the page", listOf(json("""{"mark":"loaded"}"""), list("""[{"id":"l1"}]"""), JsonPrimitive("decided")), listOf("sheet", "lines", "extrasMode").map { lines[it] })
        val document = drawn!!.document
        assertEquals("the pay run's rate changes, not the signatures", list("""["Rate updated"]"""), document["notes"])
        assertEquals("" to "", (document["utrNumber"] as JsonPrimitive).content to (document["vatNumber"] as JsonPrimitive).content)
        val rates = asked.getValue("timesheetRateChangeNotes")[0].jsonObject
        assertEquals(listOf(list("""[{"id":"h1"}]"""), person, list("""[{"id":"op1"}]"""), JsonPrimitive("2026-11-16"), JsonPrimitive("2026-11-22")), listOf("history", "person", "operatives", "startDayKey", "endDayKey").map { rates[it] })
        val evidence = asked.getValue("timesheetEvidencePages")[0].jsonObject
        assertEquals("the printed entries only", list("""[{"kind":"expense","id":"e1","amount":12}]"""), evidence["rows"])
        assertEquals("their older login's files too", list("""["u1","old"]"""), asked.getValue("parseTimesheetEntries")[2].jsonObject["ownerUserIds"])
        assertEquals(1, drawn!!.evidence.size)
        assertEquals("Acme · Timesheet · Sam Jones", drawn!!.footer)
        documents(engine()).make(session, request(decided = false), includeTaxIds = false)
        assertEquals(JsonPrimitive("raw"), asked.getValue("timesheetDocumentLines")[0].jsonObject["extrasMode"])
    }

    @Test fun aBlankUtrIsAskedAboutBeforeAnythingIsMade() = runTest {
        val path = "users/u1/private/tax"
        val engine = engine()
        assertEquals(OwnDocumentOutcome.BlankUtr, documents(engine).make(session, request(), includeTaxIds = true))
        assertTrue("nothing was made", "timesheetDocument" !in engine.calls)
        assertTrue(documents(engine).make(session, request(), includeTaxIds = true, acceptBlankUtr = true) is OwnDocumentOutcome.Ready)
        assertEquals("GB1", (drawn!!.document["vatNumber"] as JsonPrimitive).content)
        val reader = Reader(mapOf(path to DocumentRead.Found(mapOf("utr" to "123"), fromCache = false)))
        assertTrue(documents(engine(), reader).make(session, request(), includeTaxIds = true) is OwnDocumentOutcome.Ready)
        assertEquals("123", (drawn!!.document["utrNumber"] as JsonPrimitive).content)
        // The switch off: their numbers are not even read.
        val off = Reader(emptyMap())
        documents(engine(), off).make(session, request(), includeTaxIds = false)
        assertEquals(emptyList<String>(), off.read)
    }

    /** Failed before: numbers that could not be read were told as a blank UTR, which nobody knows. */
    @Test fun taxNumbersThatCouldNotBeReadAreNotCalledBlank() = runTest {
        val unread: Pair<String, (JsonArray) -> JsonElement> = "timesheetExportTaxNumbersUnreadText" to { a -> JsonPrimitive("Not read: ${(a[0].jsonArray.single() as JsonPrimitive).content}") }
        fun offline() = Reader(mapOf("users/u1/private/tax" to DocumentRead.Failed(IllegalStateException("offline"))))
        val engine = engine(unread)
        assertEquals(OwnDocumentOutcome.TaxNumbersUnread("Not read: Sam Jones"), documents(engine, offline()).make(session, request(), includeTaxIds = true))
        assertTrue("nothing was made", "timesheetDocument" !in engine.calls)
        assertTrue(documents(engine, offline()).make(session, request(), includeTaxIds = true, acceptBlankUtr = true) is OwnDocumentOutcome.Ready)
        assertEquals("without them", "" to "", listOf("utrNumber", "vatNumber").map { (drawn!!.document[it] as JsonPrimitive).content }.let { (utr, vat) -> utr to vat })
        assertEquals(OwnDocumentOutcome.RulesUnavailable, documents(engine(), offline()).make(session, request(), includeTaxIds = true))
    }

    @Test fun anUpdatesNumberNeedsTheVersionsBeforeIt() = runTest {
        assertEquals(OwnDocumentOutcome.Failed, documents(engine()).make(session, request("sheet1_rev1"), includeTaxIds = false))
        val reader = Reader(mapOf("organizations/org1/settings/sheet1" to DocumentRead.Found(mapOf("total" to 1), fromCache = false)))
        assertTrue(documents(engine(), reader).make(session, request("sheet1_rev1"), includeTaxIds = false) is OwnDocumentOutcome.Ready)
        assertEquals(2, asked.getValue("timesheetVersionsForPeriod")[0].jsonArray.size)
    }

    @Test fun whatCannotBeMadeIsSaid() = runTest {
        for (missing in listOf("taskViewerRole", "timesheetLoadedSheet", "timesheetRateChangeNotes", "timesheetDocumentLines", "timesheetDocument", "parseTimesheetEntries", "timesheetEvidencePages", "timesheetGeneratedFileName"))
            assertEquals(missing, OwnDocumentOutcome.RulesUnavailable, documents(engine(without = missing)).make(session, request(), includeTaxIds = false))
        assertEquals(OwnDocumentOutcome.Failed, documents(engine(), pdf = { _, _, _ -> null }).make(session, request(), includeTaxIds = false))
    }
}
