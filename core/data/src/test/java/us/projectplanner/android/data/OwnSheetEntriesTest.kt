package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/** What the person may change on their own sheet ([OwnSheetEntriesBuilder]) from canned rulebook answers. */
class OwnSheetEntriesTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val request = OwnEntriesRequest("timesheet_u1_1", "u1", listOf("u1"), "2026-11-16", "2026-11-30", selfSigned = false, shown = null)
    private val form = OwnEntryFormData(json("""{"id":"u1"}"""), emptyList(), emptyList(), "2026-11-20")

    private val sheet = json(
        """{"priceWorkEntries":[{"id":"P1","title":"Skirting","details":"Plot 4","jobNumber":"J-1","agreedManagerName":"Pat","startDate":"2026-11-18T00:00:00.000Z",
              "endDate":"2026-11-19T00:00:00.000Z","amount":120.5,"evidence":[]}],
            "expenseEntries":[{"id":"E1","title":"Parking","details":"","jobNumber":"","date":"2026-11-17T00:00:00.000Z","amount":12,"receiptName":"old.pdf","evidence":[{"path":"a.jpg"}]}],
            "lateExtras":[
              {"id":"L1","kind":"priceWork","title":"Boxing","jobNumber":"","startDate":"2026-11-20T00:00:00.000Z","endDate":null,"amount":90,"evidence":[],"managerDecision":"pending","managerRevisedAmount":null,"lateState":"pending","lateReason":"stale-review"},
              {"id":"L2","kind":"expense","title":"Fuel","jobNumber":"J-2","date":"2026-11-20T00:00:00.000Z","amount":30,"evidence":[{"path":"b.jpg"}],"managerDecision":"edited","managerRevisedAmount":25,"lateState":"approved","lateReason":null},
              {"id":"L1","kind":"priceWork","title":"Boxing again","jobNumber":"J-9","startDate":"2026-11-21T00:00:00.000Z","endDate":null,"amount":5,"evidence":[],"managerDecision":"pending","managerRevisedAmount":null,"lateState":"ignored","lateReason":"id-taken"}]}""",
    )

    private fun allowed(yes: Boolean, message: String? = null) = JsonObject(mapOf("allowed" to JsonPrimitive(yes), "message" to (message?.let(::JsonPrimitive) ?: JsonNull)))

    private fun answers(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> {
        fun number(e: JsonElement?) = (e as? JsonPrimitive)?.doubleOrNull
        val stand = mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetOwnerCanAddExtras" to { _ -> allowed(true) },
            "timesheetOwnerCanAddLateExtras" to { _ -> allowed(false) },
            "canEditTimesheetEntry" to { _ -> allowed(true) },
            "timesheetEntryChangeWarning" to { _ -> JsonNull },
            "timesheetEntryStartDayKey" to { a -> a[0].jsonObject.getValue("dayKeys").jsonArray.last() },
            "dayKeyInOrganizationZone" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10)) },
            "timesheetEntryEffectiveAmount" to { a -> if ((a[0] as JsonPrimitive).content == "edited") a[1] else a[2] },
            "timesheetLineAmountShown" to { a ->
                val line = a[0].jsonObject
                val changed = number(line["amount"]) != number(line["paidAmount"])
                JsonObject(mapOf("amount" to line["paidAmount"]!!, "was" to (if (changed) line["amount"]!! else JsonNull)))
            },
            "timesheetLateExtraLabel" to { a -> JsonPrimitive("label of ${a[0].jsonObject["state"]}/${a[0].jsonObject["reason"]}".replace("\"", "")) },
            "timesheetLateExtraSignedAmount" to { _ -> JsonPrimitive(80) },
            "priceWorkJobNumberText" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.ifBlank { "(none)" }) },
            "claimEvidenceCountText" to { a -> JsonPrimitive("${(a[0] as JsonPrimitive).content} files") },
            "TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE" to { _ -> JsonPrimitive("late?") },
            "TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE" to { _ -> JsonPrimitive("delete?") },
            "TIMESHEET_ENTRY_EDIT_LABEL" to { _ -> JsonPrimitive("Edit") },
            "TIMESHEET_ENTRY_DELETE_LABEL" to { _ -> JsonPrimitive("Delete") },
            "CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE" to { _ -> JsonPrimitive("Only a receipt name") },
        )
        return stand + changes.toMap().mapValues { (_, answer) -> { _: JsonArray -> answer } }
    }

    private suspend fun build(rules: Map<String, (JsonArray) -> JsonElement> = answers()) =
        OwnSheetEntriesBuilder(CannedEngine(rules), "Europe/London").build(request, sheet, form, listOf("2026-11-16", "2026-11-17")) { "£$it" }

    @Test fun theFormOpensWithTheEntryAsStored() = runTest {
        val starts = build()!!.starts
        assertEquals(
            OwnEntryInput("Skirting", "Plot 4", "J-1", "120.5", "2026-11-18", "2026-11-19", "Pat", storedAmount = 120.5),
            starts.getValue(OwnEntryRef("priceWork", "P1")).input,
        )
        assertEquals(
            OwnEntryStart(OwnEntryInput("Parking", "", "", "12", "2026-11-17", receiptName = "old.pdf", storedAmount = 12.0), listOf(json("""{"path":"a.jpg"}"""))),
            starts.getValue(OwnEntryRef("expense", "E1")),
        )
        assertEquals("two late extras with one id: the first", "Boxing", starts.getValue(OwnEntryRef("priceWork", "L1", late = true)).input.title)
    }

    /** Failed before: a new line was dated today, a day that pays nothing on an earlier sheet or for somebody who is PAYE by now. */
    @Test fun aNewLineStartsOnADayThatCountsOnTheSheet() = runTest {
        val asked = mutableListOf<JsonObject>()
        val rules = answers() + ("timesheetEntryStartDayKey" to { a: JsonArray -> asked += a[0].jsonObject; JsonPrimitive("2026-11-17") })
        assertEquals("2026-11-17", build(rules)!!.form.startDay)
        assertEquals(listOf(json("""{"todayKey":"2026-11-20","dayKeys":["2026-11-16","2026-11-17"]}""")), asked)
    }

    @Test fun aLateExtraShowsWhatTheRulesSayOfIt() = runTest {
        val (first, second, third) = build()!!.late
        // Changed since it was approved: its own amount, and beside the label what the signed copy still pays.
        assertEquals(listOf("Boxing", "(none)", "0 files", "label of pending/stale-review · £80.0", "£90.0", null, true),
            listOf(first.title, first.jobNumber, first.evidenceCount, first.label, first.amount, first.amountWas, first.actionable))
        assertEquals(listOf("J-2", "label of approved/null", "£25.0", "£30.0", "edited"), listOf(second.jobNumber, second.label, second.amount, second.amountWas, second.decision))
        assertEquals("Edit and Delete would change the first one", false, third.actionable)
    }

    @Test fun whatMayBeDoneAndTheWordsAreTheRules() = runTest {
        val open = build()!!
        assertEquals(listOf(true, false, true), listOf(open.mayAdd, open.mayAddLate, open.mayEdit))
        assertEquals(listOf(null, null, false), listOf(open.lockedMessage, open.changeWarning, open.request.warned))
        val signed = build(answers("timesheetEntryChangeWarning" to JsonPrimitive("Sign again")))!!
        assertEquals("the save need not say it again", listOf("Sign again", true), listOf(signed.changeWarning, signed.request.warned))
        val exported = build(answers("timesheetOwnerCanAddExtras" to allowed(false, "Signed"), "timesheetOwnerCanAddLateExtras" to allowed(false, "Exported"), "canEditTimesheetEntry" to allowed(false, "Signed")))!!
        assertEquals("Exported", exported.lockedMessage)
        val late = build(answers("timesheetOwnerCanAddExtras" to allowed(false, "Signed"), "timesheetOwnerCanAddLateExtras" to allowed(true)))!!
        assertEquals(listOf(null, true), listOf(late.lockedMessage, late.mayAddLate))
    }

    @Test fun aRuleWithoutAnAnswerGivesNoPart() = runTest {
        for (rule in answers().keys) assertNull(rule, build(answers() - rule))
    }
}
