package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The export and PDF wrappers (TimesheetExportRules.kt) answer from the real packed rulebook (§8, since 1.142.0): every
 * CrossPlatformContract.json `ruleCalls` entry of these functions goes through its wrapper and reads back as the
 * contract's answer. iOS twins: none yet (the iPhone keeps its own export until it calls these).
 */
@RunWith(AndroidJUnit4::class)
class TimesheetExportRulesTest {
    private val engine get() = TestEngine.engine

    private fun entries(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.args(): JsonArray = this["args"]?.jsonArray ?: JsonArray(listOf(getValue("input")))

    private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun list(values: List<String>?): JsonElement? = values?.let { JsonArray(it.map(::JsonPrimitive)) }

    /** Runs every contract entry of [function] through [wrapper] and compares with the contract's answer. */
    private suspend fun every(function: String, atLeast: Int, wrapper: suspend (JsonArray) -> JsonElement?) {
        val found = entries(function)
        assertTrue("$function entries: ${found.size}", found.size >= atLeast)
        for (e in found) {
            val name = "$function: ${e.getValue("name").jsonPrimitive.content}"
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(wrapper(e.args())))
        }
    }

    @Test fun thePdfWrappersGiveTheContractsAnswers() = runTest {
        every("timesheetDocumentLines", 2) { a -> engine.timesheetDocumentLines(a[0].jsonObject) }
        every("timesheetDocumentTotal", 1) { a -> engine.timesheetDocumentTotal(a[0].jsonArray)?.let(::JsonPrimitive) }
        every("timesheetDocument", 2) { a -> engine.timesheetDocument(a[0].jsonObject) }
        every("timesheetSignatureNotes", 1) { a -> list(engine.timesheetSignatureNotes(a[0].jsonObject, a[1].text()!!)) }
        every("timesheetRateChangeNotes", 1) { a -> list(engine.timesheetRateChangeNotes(a[0].jsonObject)) }
        every("timesheetRevisionCopy", 1) { a -> engine.timesheetRevisionCopy(a[0].jsonObject) }
    }

    @Test fun theExportWrappersGiveTheContractsAnswers() = runTest {
        every("timesheetExportFileName", 1) { a -> engine.timesheetExportFileName(a[0].text()!!, a[1].text()!!)?.let(::JsonPrimitive) }
        every("timesheetGeneratedFileName", 1) { a ->
            engine.timesheetGeneratedFileName(a[0].text()!!, a[1].jsonPrimitive.content.toLong())?.let(::JsonPrimitive)
        }
        every("timesheetExportRunGroups", 1) { a -> engine.timesheetExportRunGroups(a[0].jsonArray) }
        every("timesheetExportEmailData", 4) { a -> engine.timesheetExportEmailData(a[0].jsonObject) }
        every("timesheetExportRecipientCheck", 3) { a ->
            val input = a[0].jsonObject
            engine.timesheetExportRecipientCheck(input["requested"]?.text(), input["callerEmail"]?.text())
        }
        every("timesheetExportStampDecision", 5) { a -> engine.timesheetExportStampDecision(a[0].jsonObject)?.let(::JsonPrimitive) }
        every("timesheetExportSkipReason", 1) { a -> engine.timesheetExportSkipReason(a[0], a.getOrNull(1) ?: JsonNull)?.let(::JsonPrimitive) }
        every("timesheetExportSkipLines", 1) { a -> list(engine.timesheetExportSkipLines(a[0].jsonArray)) }
        every("timesheetExportPayWait", 2) { a -> engine.timesheetExportPayWait(a[0].jsonArray.map { it.jsonPrimitive.content }) }
        every("timesheetExportSummaryMessage", 1) { a -> engine.timesheetExportSummaryMessage(a[0].jsonObject)?.let(::JsonPrimitive) }
    }

    /** Answers taken with node from the same pack. */
    @Test fun theBackupPathRebuiltNoteAndPayRefusalReadAsTheRuleWritesThem() = runTest {
        assertEquals(
            "organizations/org1/timesheetExports/m1_1791187620_Ada_Booked_timesheet.pdf",
            engine.timesheetExportStoragePath("org1", "Ada Booked timesheet.pdf", 1791187620, "m1"),
        )
        assertEquals(true, engine.timesheetExportIsRebuilt(JsonObject(emptyMap())))
        assertEquals(false, engine.timesheetExportIsRebuilt(JsonObject(mapOf("weeklyReportOverride" to JsonObject(emptyMap())))))
        assertEquals("Rebuilt on 5 Oct 2026 — may differ from the original export.", engine.timesheetExportRebuiltNote("5 Oct 2026"))
        assertEquals(JsonNull, engine.timesheetExportPayRefusal("ready", "Ada").valueOrNull())
        assertEquals(
            "Ada's pay details are still loading — try Download PDF again in a moment.",
            engine.timesheetExportPayRefusal("loading", "Ada").valueOrNull()?.text(),
        )
    }

    @Test fun theStampsFieldsReadAsTheContract() = runTest {
        every("timesheetExportWriteFields", 1) { a -> engine.timesheetExportWriteFields(a[0].jsonPrimitive.content.toLong()) }
    }

    /** The contract has no sample of these: the answers are read from the rule (`exportIncludesSensitiveFields`, RULEBOOK §8). */
    /** What tells this export's own stamp from another's. */
    @Test fun aStoredTimeKeepsItsMilliseconds() = runTest {
        val stored = JsonObject(mapOf("seconds" to JsonPrimitive(1796061600), "nanoseconds" to JsonPrimitive(123_000_000)))
        assertEquals(Answered(1796061600123L), engine.documentInstantMs(stored))
        assertEquals(Answered<Long>(null), engine.documentInstantMs(JsonNull))
    }

    @Test fun taxIdsNeedBothTheAskAndTheAccess() = runTest {
        assertEquals(true, engine.exportIncludesSensitiveFields(requested = true, canView = true))
        assertEquals(false, engine.exportIncludesSensitiveFields(requested = true, canView = false))
        assertEquals(false, engine.exportIncludesSensitiveFields(requested = false, canView = true))
        assertEquals("Include UTR and VAT number", engine.textConstant("SENSITIVE_EXPORT_OPTION_LABEL"))
    }

    @Test fun theOwnSheetNoteShowsOnlyForASignedSheetNotExportedYet() = runTest {
        assertEquals(
            "Your own timesheet is not in this export — nobody exports their own sheet. Your line manager or another admin exports it.",
            engine.timesheetExportOwnSheetNotice(ownSheetSigned = true, ownSheetExported = false).valueOrNull()?.text(),
        )
        assertEquals(JsonNull, engine.timesheetExportOwnSheetNotice(ownSheetSigned = true, ownSheetExported = true).valueOrNull())
        assertEquals(JsonNull, engine.timesheetExportOwnSheetNotice(ownSheetSigned = false, ownSheetExported = false).valueOrNull())
    }

    @Test fun aRunsVersionsAreFoundByTheirIds() = runTest {
        val base = "timesheet_luke_1794787200"
        assertEquals(base, engine.timesheetRevisionDocId(base, 0))
        assertEquals("${base}_rev1", engine.timesheetRevisionDocId(base, 1))
        assertEquals("", engine.timesheetRevisionDocId(base, 100))
        // A revision has no revisions of its own.
        assertEquals("", engine.timesheetRevisionDocId("${base}_rev1", 2))
        val none = JsonObject(emptyMap())
        val chains = engine.timesheetVersionsForPeriod(listOf("${base}_rev1" to none, base to none, "timesheet_ann_1794787200" to none))!!
        assertEquals(
            listOf(listOf(base, "${base}_rev1"), listOf("timesheet_ann_1794787200")),
            chains.map { chain -> chain.map { it.jsonObject.getValue("documentId").text() } },
        )
        assertEquals(emptyList<JsonArray>(), engine.timesheetVersionsForPeriod(emptyList()))
    }

    /** The words the app shows or prints as they are. */
    @Test fun everyConstantTheExportShowsIsThere() = runTest {
        for (name in listOf(
            "TIMESHEET_EXPORT_REBUILT_CONFIRM", "TIMESHEET_EXPORT_PAY_UNKNOWN_MESSAGE", "TIMESHEET_EXPORT_TOO_LARGE_REASON", "TIMESHEET_LINES_FAILED_MESSAGE",
            "TIMESHEET_DOCUMENT_PAYMENT_RUN_LABEL",
        )) assertTrue(name, engine.textConstant(name)?.isNotBlank() == true)
    }

    /** The rebuilt note's date is read from the page's own "Generated" cell (TimesheetExportPages): the first of the second row. */
    @Test fun thePagesSecondRowStartsWithWhenItWasMade() = runTest {
        for (e in entries("timesheetDocument")) {
            val cell = engine.timesheetDocument(e.args()[0].jsonObject)!!.getValue("metaRows").jsonArray[1].jsonArray[0].jsonObject
            assertEquals("Generated", cell.getValue("label").text())
        }
    }
}
