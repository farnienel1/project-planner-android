package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The amount-edit wrappers (TimesheetAmountEditRules.kt) answer from the real packed rulebook (1.145.0). Every
 * `timesheetEntryAmountEdit` and `timesheetReviewAmountEdit` entry of CrossPlatformContract.json's `ruleCalls` goes
 * through its wrapper and reads back as the contract's answer; the whole chain Review Timesheet's ⚙ makes
 * (`parseTimesheetEntries` → `timesheetReviewAmountEdit` → `timesheetSavePlan`) is checked on the contract's stored
 * reviewer sheet, with answers taken with node from the same pack. iOS twins: none yet (iOS mirror 1.133.0).
 */
@RunWith(AndroidJUnit4::class)
class TimesheetAmountEditRulesTest {
    private val engine get() = TestEngine.engine

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.number(name: String): Double = getValue(name).jsonPrimitive.doubleOrNull!!

    @Test fun everyContractEntryAmountEditReadsThroughTheWrapper() = runTest {
        val entries = contract("timesheetEntryAmountEdit")
        assertTrue("timesheetEntryAmountEdit entries: ${entries.size}", entries.size >= 13)
        for (e in entries) {
            val input = e.getValue("input").jsonObject
            val prior = (input["priorDecision"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val got = engine.timesheetEntryAmountEdit(prior, input.number("originalAmount"), input.number("revisedAmount"))
            val name = e.getValue("name").jsonPrimitive.content
            assertNotNull(name, got)
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(got))
        }
    }

    /**
     * Rulebook 1.145.0 (owner decision 23 Dec 2026): £40 declined, then £25 typed, pays the £25 typed. Typing the original
     * £40 again approves it at £40. (Before 1.145.0 the first case stayed "approved" and paid £40.)
     */
    @Test fun aDeclinedEntryRetypedPaysTheAmountTyped() = runTest {
        val got = engine.timesheetEntryAmountEdit("declined", 40.0, 25.0)!!
        assertEquals("edited", got.getValue("managerDecision").jsonPrimitive.content)
        assertEquals(25.0, got.number("managerRevisedAmount"), 0.0)
        assertEquals(25.0, engine.timesheetEntryEffectiveAmount("edited", 25.0, 40.0)!!, 0.0)
        val back = engine.timesheetEntryAmountEdit("declined", 40.0, 40.0)!!
        assertEquals("approved", back.getValue("managerDecision").jsonPrimitive.content)
        assertEquals(JsonNull, back["managerRevisedAmount"])
        assertEquals(40.0, engine.timesheetEntryEffectiveAmount("approved", null, 40.0)!!, 0.0)
    }

    /** Rulebook 1.190.0 (point 6): the amounts are compared to the penny, so a penny more is a change, and the same amount is not. */
    @Test fun aPennyMoreIsAChange() = runTest {
        val penny = engine.timesheetEntryAmountEdit(null, 40.0, 40.01)!!
        assertEquals("edited", penny.getValue("managerDecision").jsonPrimitive.content)
        assertEquals(40.01, penny.number("managerRevisedAmount"), 0.0)
        val same = engine.timesheetEntryAmountEdit(null, 40.0, 40.001)!!
        assertEquals("approved", same.getValue("managerDecision").jsonPrimitive.content)
        assertEquals(JsonNull, same["managerRevisedAmount"])
    }

    /** Known issue #810: also said when the entry left the sheet while its form was closed. */
    @Test fun anEntryThatLeftTheSheetHasItsWords() = runTest {
        assertEquals("This entry is no longer on the timesheet.", engine.timesheetEntryGoneMessage())
    }

    @Test fun everyContractReviewAmountEditReadsThroughTheWrapper() = runTest {
        val entries = contract("timesheetReviewAmountEdit")
        assertTrue("timesheetReviewAmountEdit entries: ${entries.size}", entries.size >= 12)
        for (e in entries) {
            val input = e.getValue("input").jsonObject
            val got = engine.timesheetReviewAmountEdit(
                sheet = input.getValue("sheet").jsonObject,
                list = input.getValue("list").jsonPrimitive.content,
                entryId = input.getValue("entryId").jsonPrimitive.content,
                newAmount = input.getValue("newAmount").jsonPrimitive,
                writerUserId = input.getValue("writerUserId").jsonPrimitive.content,
                writerIsReviewer = input.getValue("writerIsReviewer").jsonPrimitive.content.toBoolean(),
                reviewedAtMs = input.getValue("reviewedAtMs").jsonPrimitive.content.toLong(),
            )
            val name = e.getValue("name").jsonPrimitive.content
            assertNotNull(name, got)
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(got))
        }
    }

    /** Why Review Timesheet's ⚙ is on such a line too: the reader gives 0 for a price work or expense entry stored without an amount. */
    @Test fun anEntryStoredWithoutAnAmountReadsAsNought() = runTest {
        fun row(id: String) = JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive("No amount")))))
        val sheet = JsonObject(mapOf("expenseEntries" to row("e1"), "priceWorkEntries" to row("p1")))
        val parsed = engine.parseTimesheetEntries("timesheet_u1_1", sheet, "Europe/London", "org1")!!
        for (list in listOf("expenseEntries", "priceWorkEntries")) {
            assertEquals(list, 0.0, parsed.getValue(list).jsonArray.single().jsonObject.number("amount"), 0.0)
        }
    }

    /** Rulebook 1.181.0 (P778): the ⚙ box is read first (`timesheetReviewAmountTyped`, 1.190.0), so "£1,250" is 1,250; an empty box says why. */
    @Test fun aTypedAmountIsReadFirstAndAnEmptyBoxIsRefusedInTheRulesWords() = runTest {
        val sheet = contract("timesheetReviewAmountEdit").first().getValue("input").jsonObject.getValue("sheet").jsonObject
        suspend fun edit(amount: JsonPrimitive) =
            engine.timesheetReviewAmountEdit(sheet, TimesheetAmountEditLists.PRICE_WORK, "PW-1", amount, "UID-LM", true, 1796119200000)!!
        val typed = engine.timesheetReviewAmountTyped("£1,250")!!
        val got = edit(JsonPrimitive(typed.amount))
        assertEquals(JsonNull, got["refusal"])
        assertEquals("""{"managerDecision":"edited","managerRevisedAmount":1250}""", CanonicalJson.write(got["entry"]))
        assertEquals(TimesheetTypedAmount(null, "Enter an amount of 0 or more."), engine.timesheetReviewAmountTyped(""))
        val empty = edit(JsonPrimitive(""))
        assertEquals("badAmount", empty.getValue("refusal").jsonPrimitive.content)
        assertEquals("Enter an amount of 0 or more.", empty.getValue("message").jsonPrimitive.content)
    }

    /** The stored reviewer sheet of the contract's "reviewer's save with decisions", as Review Timesheet's ⚙ saves it. */
    private suspend fun chain(stored: JsonObject, amount: JsonPrimitive): Pair<JsonObject, JsonObject?> {
        val sample = contract("timesheetSavePlan").single { it.getValue("name").jsonPrimitive.content == "reviewer's save with decisions" }
            .getValue("input").jsonObject
        val docId = sample.getValue("documentId").jsonPrimitive.content
        val parsed = engine.parseTimesheetEntries(docId, stored, "Europe/London", "org1")!!
        val asRead = JsonObject(stored + mapOf("priceWorkEntries" to parsed.getValue("priceWorkEntries"), "expenseEntries" to parsed.getValue("expenseEntries")))
        val edit = engine.timesheetReviewAmountEdit(asRead, TimesheetAmountEditLists.PRICE_WORK, "pw-1", amount, "m1", true, 1796119200000)!!
        if (edit["refusal"] !is JsonNull) return edit to null
        val plan = engine.timesheetSavePlan(JsonObject(mapOf(
            "stored" to stored,
            "loaded" to asRead,
            "next" to edit.getValue("sheet"),
            "writerUserId" to JsonPrimitive("m1"),
            "writerIsReviewer" to JsonPrimitive(true),
            "subjectHasLineManager" to JsonPrimitive(true),
            "organizationId" to JsonPrimitive("org1"),
            "userId" to JsonPrimitive("u1"),
            "documentId" to JsonPrimitive(docId),
            "ownerUserIds" to JsonArray(listOf(JsonPrimitive("u1"))),
            "timeZone" to JsonPrimitive("Europe/London"),
            "period" to sample.getValue("period"),
            "nowMs" to JsonPrimitive(1796119200000),
            "makingChanges" to JsonPrimitive(false),
        )))
        return edit to plan
    }

    private fun storedSheet(): JsonObject = contract("timesheetSavePlan")
        .single { it.getValue("name").jsonPrimitive.content == "reviewer's save with decisions" }
        .getValue("input").jsonObject.getValue("stored").jsonObject

    private fun JsonObject.strings(name: String): List<String> = getValue(name).jsonArray.map { it.jsonPrimitive.content }

    @Test fun aNewAmountIsSavedAsTheEntriesAndTheirReviewsOnly() = runTest {
        val (edit, plan) = chain(storedSheet(), JsonPrimitive(250))
        assertEquals("""{"managerDecision":"edited","managerRevisedAmount":250}""", CanonicalJson.write(edit["entry"]))
        assertEquals("""{"reapplySignedCopy":false,"signOffAgain":false}""", CanonicalJson.write(edit["follows"]))
        plan!!
        assertEquals("update", plan.getValue("action").jsonPrimitive.content)
        val update = plan.getValue("update").jsonObject
        assertEquals(listOf("priceWorkEntries", "extraEntryReviews.pw-1", "extraEntryReviews.EXP-1"), update.keys.toList())
        val row = update.getValue("priceWorkEntries").jsonArray.single().jsonObject
        assertEquals("edited", row.getValue("managerDecision").jsonPrimitive.content)
        assertEquals(250.0, row.number("managerRevisedAmount"), 0.0)
        assertEquals(300.0, row.number("amount"), 0.0)
        assertEquals(1794960000000.0, row.number("startDate"), 0.0)
        assertEquals(listOf("priceWorkEntries.0.startDate", "priceWorkEntries.0.endDate"), plan.strings("timestampFields"))
        assertEquals(listOf("updatedAt"), plan.strings("serverTimestampFields"))
        assertEquals(emptyList<String>(), plan.strings("deleteKeys"))
        assertEquals("true", plan.getValue("withWriteMetadata").jsonPrimitive.content)
        val review = update.getValue("extraEntryReviews.pw-1").jsonObject
        assertEquals("edited", review.getValue("decision").jsonPrimitive.content)
        assertEquals(250.0, review.number("revisedAmount"), 0.0)
        assertEquals("m1", review.getValue("reviewedByUserId").jsonPrimitive.content)
    }

    /** Rulebook 1.145.0: a declined 300 retyped as 250 is saved as an edit to 250, on the entry and on its review. */
    @Test fun aDeclinedEntryRetypedIsSavedWithTheAmountTyped() = runTest {
        val stored = storedSheet()
        val declined = JsonObject(stored + ("priceWorkEntries" to JsonArray(stored.getValue("priceWorkEntries").jsonArray.map {
            JsonObject(it.jsonObject + ("managerDecision" to JsonPrimitive("declined")))
        })))
        val (edit, plan) = chain(declined, JsonPrimitive(250))
        assertEquals("""{"managerDecision":"edited","managerRevisedAmount":250}""", CanonicalJson.write(edit["entry"]))
        assertEquals("update", plan!!.getValue("action").jsonPrimitive.content)
        val update = plan.getValue("update").jsonObject
        val row = update.getValue("priceWorkEntries").jsonArray.single().jsonObject
        assertEquals("edited", row.getValue("managerDecision").jsonPrimitive.content)
        assertEquals(250.0, row.number("managerRevisedAmount"), 0.0)
        assertEquals(300.0, row.number("amount"), 0.0)
        val review = update.getValue("extraEntryReviews.pw-1").jsonObject
        assertEquals("edited", review.getValue("decision").jsonPrimitive.content)
        assertEquals(250.0, review.number("revisedAmount"), 0.0)
    }

    @Test fun theSameAmountWritesOnlyTheReviews() = runTest {
        val (_, plan) = chain(storedSheet(), JsonPrimitive(300))
        assertEquals(listOf("extraEntryReviews.pw-1", "extraEntryReviews.EXP-1"), plan!!.getValue("update").jsonObject.keys.toList())
        assertEquals(emptyList<String>(), plan.strings("timestampFields"))
    }

    @Test fun anExportedSheetIsRefusedBeforeAnyPlan() = runTest {
        val exported = JsonObject(storedSheet() + ("exportedAt" to JsonObject(mapOf("seconds" to JsonPrimitive(1796000000), "nanoseconds" to JsonPrimitive(0)))))
        val (edit, plan) = chain(exported, JsonPrimitive(250))
        assertEquals("exported", edit.getValue("refusal").jsonPrimitive.content)
        assertEquals(
            "This timesheet has been exported, so its amounts cannot be changed. Create a revision to correct it.",
            edit.getValue("message").jsonPrimitive.content,
        )
        assertEquals(null, plan)
    }
}
