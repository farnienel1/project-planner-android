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
}
