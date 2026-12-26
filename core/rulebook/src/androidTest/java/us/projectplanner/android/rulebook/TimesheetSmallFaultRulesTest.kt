package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The timesheet, export and Replace wrappers of 1.190.0 (TimesheetSmallFaultRules.kt, BookingReplaceQuestionRules.kt) answer from the
 * real packed rulebook: every CrossPlatformContract.json `ruleCalls` entry of theirs goes through its wrapper and reads back as the
 * contract's answer. iOS twins: none yet.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetSmallFaultRulesTest {
    private val engine get() = TestEngine.engine

    private fun entries(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.args(): JsonArray = this["args"] as? JsonArray ?: JsonArray(listOf(getValue("input")))

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private suspend fun every(function: String, atLeast: Int, wrapper: suspend (JsonArray) -> JsonElement?) {
        val found = entries(function)
        assertTrue("$function entries: ${found.size}", found.size >= atLeast)
        for (e in found) {
            val name = "$function: ${e.getValue("name").jsonPrimitive.content}"
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(wrapper(e.args())))
        }
    }

    private fun obj(vararg fields: Pair<String, JsonElement?>) = JsonObject(fields.associate { (k, v) -> k to (v ?: JsonNull) })

    /** A number as the pack writes it (0, not 0.0). */
    private fun number(value: Double?): JsonPrimitive = if (value != null && value == Math.rint(value)) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

    @Test fun theAmountBoxAndTheExportReadAsTheContract() = runTest {
        // Kotlin has no typed null: an empty box is the same.
        every("timesheetReviewAmountTyped", 6) { a -> engine.timesheetReviewAmountTyped(a[0].text().orEmpty())?.let { obj("amount" to number(it.amount), "error" to JsonPrimitive(it.error)) } }
        every("timesheetExportEmailRetry", 9) { a ->
            val i = a[0].jsonObject
            engine.timesheetExportEmailRetry(
                (i["status"] as? JsonPrimitive)?.intOrNull, i["retryAfter"].text(), i.getValue("sends").jsonPrimitive.intOrNull!!, i.getValue("nowMs").jsonPrimitive.longOrNull!!,
            )?.let { obj("askAgain" to JsonPrimitive(it.askAgain), "waitMs" to JsonPrimitive(it.waitMs)) }
        }
        every("timesheetExportTaxNumbersUnreadText", 2) { a -> engine.timesheetExportTaxNumbersUnreadText(a[0].jsonArray.map { it.jsonPrimitive.content })?.let(::JsonPrimitive) }
    }

    @Test fun theNoticesTheDaysAndTheListsReadAsTheContract() = runTest {
        every("timesheetDeclinedEntryNotices", 6) { a ->
            val i = a[0].jsonObject
            engine.timesheetDeclinedEntryNotices(
                i.getValue("subject").jsonObject, i.getValue("before").jsonObject, i.getValue("after").jsonObject, i["periodStartDayKey"].text()!!, i["timeZone"].text()!!,
                (i["revision"] as? JsonPrimitive)?.intOrNull, i["currency"].text(), i.getValue("roster").jsonArray.map { it.jsonObject },
            )?.let(::JsonArray)
        }
        every("timesheetDayAdjustmentRows", 1) { a ->
            val i = a[0].jsonObject
            engine.timesheetDayAdjustmentRows(i.getValue("sheet").jsonObject, i.getValue("lines").jsonArray, i["timeZone"].text()!!, i["currency"].text()!!)
                ?.let { rows -> JsonArray(rows.map { obj("title" to JsonPrimitive(it.title), "decision" to JsonPrimitive(it.decision), "detail" to JsonPrimitive(it.detail)) }) }
        }
        every("payRunListStartDayKey", 3) { a ->
            val i = a[0].jsonObject
            engine.payRunListStartDayKey(i["createdAt"], i.getValue("storedDayKeys").jsonArray.map { it.text() }, i["timeZone"].text()!!)?.let { JsonPrimitive(it.value) }
        }
        every("timesheetLateExtrasDecidable", 3) { a ->
            val viewer = a[1].jsonObject
            engine.timesheetLateExtrasDecidable(a[0].jsonObject, viewer.getValue("viewerIsReviewer").jsonPrimitive.booleanOrNull!!, viewer["waitingFor"].text())?.let(::JsonPrimitive)
        }
        every("timesheetNotSavedMessage", 2) { a -> engine.timesheetNotSavedMessage(a[0].jsonArray)?.let { JsonPrimitive(it.value) } }
    }

    /** The organisation's own `createdAt` as this phone holds it (a stored time), and one that was never written. */
    @Test fun aStoredCreationTimeStartsTheListOfPayRuns() = runTest {
        val stored = obj("seconds" to JsonPrimitive(1757671200), "nanoseconds" to JsonPrimitive(0))
        assertEquals("2025-09-12", engine.payRunListStartDayKey(stored, listOf("2024-01-01"), "Europe/London")!!.value)
        assertEquals("2025-11-01", engine.payRunListStartDayKey(null, listOf("2026-01-16", "2025-11-01"), "Europe/London")!!.value)
        assertEquals(null, engine.payRunListStartDayKey(null, emptyList(), "Europe/London")!!.value)
    }

    @Test fun anEmptySheetReadsAsTheContract() = runTest {
        every("timesheetIsEmpty", 6) { a -> engine.timesheetIsEmpty(a[0].jsonObject)?.let(::JsonPrimitive) }
    }

    @Test fun theQuestionBeforeAReplaceReadsAsTheContract() = runTest {
        every("bookingReplaceSignedTimesheetQuestion", 4) { a ->
            val i = a[0].jsonObject
            engine.bookingReplaceSignedTimesheetQuestion(i.getValue("dayKeys").jsonArray.map { it.jsonPrimitive.content }, i.getValue("sheets").jsonArray.map { it.jsonObject })?.let { answer ->
                answer.value?.let {
                    obj(
                        "message" to JsonPrimitive(it.message), "confirmLabel" to JsonPrimitive(it.confirmLabel),
                        "cancelLabel" to JsonPrimitive(it.cancelLabel), "nothingSavedMessage" to JsonPrimitive(it.nothingSavedMessage),
                    )
                } ?: JsonNull
            }
        }
    }

    /**
     * What 1.190.0 changed on purpose in `timesheetSavePlan` (points 18 and 41): an entry with no stored date gets none, a stored date on
     * no calendar is refused with nothing written, and what somebody else changed meanwhile is listed. Every entry of the contract.
     */
    @Test fun everySavePlanReadsAsTheContract() = runTest {
        every("timesheetSavePlan", 40) { a -> engine.timesheetSavePlan(a[0].jsonObject) }
        val dates = entries("timesheetSavePlan").single { it.getValue("name").jsonPrimitive.content == "a stored entry on no calendar: refused, nothing is written over it" }
        val plan = engine.timesheetSavePlan(dates.getValue("input").jsonObject)!!
        assertEquals("refused", plan["action"].text())
        assertEquals(JsonObject(emptyMap()), plan["update"])
    }
}
