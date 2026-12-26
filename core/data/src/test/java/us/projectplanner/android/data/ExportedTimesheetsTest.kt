package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument

/** The Exported list of User timesheets (A66): which version a pay run shows, its versions, and the search, sort and run. */
class ExportedTimesheetsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun version(id: String, revision: Int, exported: Boolean, data: String = "{}") =
        json("""{"documentId":"$id","baseDocumentId":"sheet","revision":$revision,"exported":$exported,"signedOff":$exported,"data":$data}""")

    private val original = version("sheet", 0, true, """{"managerSignedAt":"2026-12-01","operativeSignedAt":"2026-11-30"}""")
    private val first = version("sheet_rev1", 1, true, """{"operativeSignedAt":"2026-12-05","weeklyReportOverride":{}}""")
    private val open = version("sheet_rev2", 2, false)

    private fun engine(vararg chains: JsonArray, copies: MutableList<JsonObject> = mutableListOf()) = CannedEngine(figureDateAnswers + mapOf(
        "timesheetVersionsForPeriod" to { _: JsonArray -> JsonArray(chains.toList()) },
        "timesheetEarlierVersions" to { a: JsonArray -> JsonArray(a[0].jsonArray.dropLast(1).reversed()) },
        "timesheetExportedTotal" to { a: JsonArray -> if ("weeklyReportOverride" in a[0].jsonObject) JsonPrimitive(1250) else JsonNull },
        "timesheetRevisionCopy" to { a: JsonArray ->
            copies += a[0].jsonObject
            val revised = a[0].jsonObject.getValue("documentId").jsonPrimitive.content != "sheet"
            json(if (revised) """{"label":"REV 1","invoiceNumber":"TS-1-REV1","differenceText":"Difference not available (older export)","note":""}""" else """{"label":"","invoiceNumber":"TS-1","differenceText":null,"note":""}""")
        },
        "documentInstantMs" to { a: JsonArray -> (a[0] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { JsonPrimitive(it.content.takeLast(2).toInt() * 1000) } ?: JsonNull },
        "formatMoney" to { a: JsonArray -> JsonPrimitive("${a[1].jsonPrimitive.content} ${a[0].jsonPrimitive.content}") },
        "TIMESHEET_ORIGINAL_VERSION_LABEL" to { _: JsonArray -> JsonPrimitive("Original") },
        "TIMESHEET_REVISION_TOTAL_UNKNOWN" to { _: JsonArray -> JsonPrimitive("Total not available (older export)") },
        "selectableTimesheetPaymentRunPeriods" to { a: JsonArray -> JsonArray(a[0].jsonObject.getValue("observedPeriods").jsonArray) },
        "payRunListStartDayKey" to { _: JsonArray -> JsonNull },
    ) as Map<String, (JsonArray) -> JsonElement>)

    private val documents = listOf(StoredDocument("sheet", json("{}")))

    /** The bug this fixed: a revision started after the export took the whole pay run off Exported. */
    @Test fun aPayRunStaysExportedWhileALaterRevisionIsOpen() = runTest {
        val chains = ExportedTimesheets(engine(JsonArray(listOf(original, first, open)), JsonArray(listOf(open)))).chains(documents)!!
        assertEquals("the pay run never exported is not listed", 1, chains.size)
        assertEquals("sheet_rev1", chains.single().shown["documentId"]!!.jsonPrimitive.content)
        assertEquals(2, chains.single().versions.size)
    }

    @Test fun theVersionsReadOldestFirstEachAtItsOwnSignedCopy() = runTest {
        val copies = mutableListOf<JsonObject>()
        val list = ExportedTimesheets(engine(JsonArray(listOf(original, first)), copies = copies))
        val versions = list.versions(list.chains(documents)!!, "GBP")!!.getValue("sheet_rev1")
        assertEquals(listOf("Original", "REV 1"), versions.map { it.label })
        assertEquals(listOf(false, true), versions.map { it.latest })
        assertEquals(listOf("TS-1", "TS-1-REV1"), versions.map { it.invoiceNumber })
        assertEquals("exported without a signed copy: the rulebook's words for it", "Total not available (older export)", versions[0].total)
        assertEquals("GBP 1250.0", versions[1].total)
        assertEquals(listOf(null, "Difference not available (older export)"), versions.map { it.difference })
        // The line manager's signature, else the person's.
        assertEquals(listOf(1000.0, 5000.0), versions.map { it.signedAtMs })
        assertEquals(listOf("sheet", "sheet_rev1"), versions.map { it.documentId })
        // The unknown total is passed on as unknown, never 0.
        assertEquals(JsonNull, copies[0]["total"])
        assertEquals(2, copies[1].getValue("chain").jsonArray.size)
    }

    /**
     * RULEBOOK §7, 1.190.0: one version with a stored date no calendar has, or a person whose pay is not known, and no version of
     * that pay run has a total or a difference (web `payKnown`). Failed before: the totals stood.
     */
    @Test fun aPayRunThatCannotBeReadHasNoTotals() = runTest {
        val odd = version("sheet", 0, true, """{"managerSignedAt":"2026-12-01","operativeSignedAt":"2026-11-30","weekStart":$ODD_DATE}""")
        suspend fun read(original: JsonObject, payUnread: Set<String> = emptySet()) =
            ExportedTimesheets(engine(JsonArray(listOf(original, first)))).let { it.versions(it.chains(documents)!!, "GBP", payUnread)!!.getValue("sheet_rev1") }
        val whole = read(original)
        val without = whole.map { it.copy(total = null, difference = null) }
        assertEquals("the first version's date", without, read(odd))
        assertEquals("the person's pay", without, read(original, payUnread = setOf("sheet_rev1")))
        assertEquals("somebody else's", whole, read(original, payUnread = setOf("sheet_9")))
        assertNull("no answer about the dates", ExportedTimesheets(CannedEngine(engine(JsonArray(listOf(original, first))).answers - "recordDatesOffCalendar")).let { it.versions(it.chains(documents)!!, "GBP") })
    }

    @Test fun aPayRunExportedOnceHasNoVersionsToOpen() = runTest {
        val list = ExportedTimesheets(engine(JsonArray(listOf(original))))
        assertTrue(list.versions(list.chains(documents)!!, "GBP")!!.isEmpty())
    }

    @Test fun noAnswerIsNoList() = runTest {
        assertNull(ExportedTimesheets(CannedEngine(emptyMap())).chains(documents))
    }

    private fun row(id: String, first: String, last: String, start: String, end: String, at: Double?) =
        SheetRow(id, id, id, "$first $last", start, end, "exported", "", exportedAtMs = at, firstName = first, surname = last, email = "$id@example.test")

    private val ada = row("u1", "Ada", "Young", "2026-11-16", "2026-11-30", 300.0)
    private val ben = row("u2", "ben", "Adams", "2026-11-01", "2026-11-15", 100.0)
    private val cat = row("u3", "Cat", "Moss", "2026-11-16", "2026-11-30", null)
    private val rows = listOf(ada, ben, cat)
    private fun shown(filter: ExportedFilter) = exportedRowsShown(rows, filter) { if (it.startDayKey == "2026-11-16") "16–30 Nov 2026" else "1–15 Nov 2026" }.map { it.key }

    @Test fun theFourSortsOrderTheList() {
        assertEquals("newest export first to begin with", listOf("u1", "u2", "u3"), shown(ExportedFilter()))
        assertEquals(listOf("u3", "u2", "u1"), shown(ExportedFilter(sort = ExportedSort.DateOldest)))
        assertEquals("letter case never splits the list", listOf("u1", "u2", "u3"), shown(ExportedFilter(sort = ExportedSort.FirstName)))
        assertEquals(listOf("u2", "u3", "u1"), shown(ExportedFilter(sort = ExportedSort.LastName)))
    }

    @Test fun theSearchMatchesANameAnEmailOrThePaymentRun() {
        assertEquals(listOf("u2"), shown(ExportedFilter(search = " BEN ad ")))
        assertEquals(listOf("u3"), shown(ExportedFilter(search = "u3@example")))
        assertEquals(listOf("u1", "u3"), shown(ExportedFilter(search = "16–30 nov")))
        assertTrue(shown(ExportedFilter(search = "nobody")).isEmpty())
    }

    /** The website finds a run by its month in full as well as by the short form the row shows. */
    @Test fun theSearchFindsThePaymentRunByItsMonthInFull() = runTest {
        val asked = mutableListOf<JsonArray>()
        val engine = CannedEngine(mapOf("paymentRunPeriodText" to { a: JsonArray -> asked += a; JsonPrimitive("${a[0].jsonPrimitive.content} to ${a[1].jsonPrimitive.content} November 2026") }))
        val named = ExportedTimesheets(engine).withPeriodTexts(rows)!!
        assertEquals("each run once", 2, asked.size)
        fun found(typed: String) = exportedRowsShown(named, ExportedFilter(search = typed)) { "16–30 Nov 2026" }.map { it.key }
        assertEquals(listOf("u1", "u2", "u3"), found("november"))
        assertEquals(listOf("u2"), found("2026-11-15 November"))
        assertNull("no answer", ExportedTimesheets(CannedEngine(emptyMap())).withPeriodTexts(rows))
    }

    @Test fun aPaymentRunNarrowsTheListToIt() {
        val run = RunChoice("2026-11-16", "2026-11-30").key
        assertEquals(listOf("u1", "u3"), shown(ExportedFilter(run = run)))
        assertEquals(listOf("u3"), shown(ExportedFilter(search = "moss", run = run)))
    }

    @Test fun theRunsOfferedIncludeThoseOfTheSheetsListed() = runTest {
        val runs = ExportedTimesheets(engine()).runs(json("{}"), null, rows, "2026-12-08", "Europe/London")!!
        assertEquals(listOf(RunChoice("2026-11-16", "2026-11-30"), RunChoice("2026-11-01", "2026-11-15")), runs)
    }

    /** Rulebook 1.190.0 (point 24): no run from before the organisation was made, but always one a sheet is stored for. */
    @Test fun aRunFromBeforeTheOrganisationWasMadeIsNotListed() = runTest {
        val asked = mutableListOf<JsonObject>()
        fun rules(from: JsonElement?) = CannedEngine(buildMap { from?.let { put("payRunListStartDayKey") { a: JsonArray -> asked += a[0].jsonObject; it } } })
        val runs = listOf("2026-11-16" to "2026-11-30", "2026-11-01" to "2026-11-15", "2026-10-16" to "2026-10-31", "2026-10-01" to "2026-10-15")
        val stored = listOf("2026-10-01" to "2026-10-15")
        suspend fun since(from: JsonElement?) = ExportedTimesheets.since(rules(from), runs, json("""{"createdAt":"then"}"""), stored, listOf("2026-10-01"), "Europe/London")
        assertEquals("the run it was made in stays", runs - ("2026-10-16" to "2026-10-31"), since(JsonPrimitive("2026-11-15")))
        assertEquals(json("""{"createdAt":"then","storedDayKeys":["2026-10-01"],"timeZone":"Europe/London"}"""), asked.single())
        assertEquals("no bound", runs, since(JsonNull))
        assertNull("no answer", since(null))
    }
}
