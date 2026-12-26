package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of the person's own price work, expenses and late extras (TimesheetOwnerEntriesRules.kt) answer from the real
 * packed rulebook (§8): every CrossPlatformContract.json entry of these functions reads back as the contract's answer, and the
 * functions the contract has no entry for answer as their web source says. iOS twins: `timesheetOwnerCanAddExtras`,
 * `timesheetOwnerCanAddLateExtras`, `canEditTimesheetEntry`, `timesheetEntryEvidenceToDelete`, `timesheetLateExtraLabel`,
 * `timesheetLateExtraSignedAmount` and `agreedManagerSuggestions` on `CanonicalBusinessEngine`; the others have none yet.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetOwnerEntriesRulesTest {
    private val engine get() = TestEngine.engine

    private fun entries(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    /** A contract entry's arguments: its `args` list, else its one `input`. */
    private fun JsonObject.args(): JsonArray = this["args"] as? JsonArray ?: JsonArray(listOf(getValue("input")))

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

    private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    private suspend fun every(function: String, atLeast: Int, wrapper: suspend (JsonArray) -> JsonElement?) {
        val found = entries(function)
        assertTrue("$function entries: ${found.size}", found.size >= atLeast)
        for (e in found) {
            val name = "$function: ${e.getValue("name").jsonPrimitive.content}"
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(wrapper(e.args())))
        }
    }

    private fun JsonElement.selfSigned() = jsonObject.getValue("selfSigned").jsonPrimitive.booleanOrNull!!

    @Test fun theFormAndTheChangeGiveTheContractsAnswers() = runTest {
        every("timesheetEntryDraft", 8) { a ->
            engine.timesheetEntryDraft(a[0].jsonObject)?.let { d ->
                obj(
                    "entry" to (d.entry ?: JsonNull),
                    "error" to text(d.error),
                    "errors" to obj(
                        "jobNumber" to text(d.jobNumberError), "amount" to text(d.amountError), "date" to text(d.dateError),
                        "endDate" to text(d.endDateError), "evidence" to text(d.evidenceError),
                    ),
                )
            }
        }
        every("timesheetEntryChangeWarning", 5) { a -> engine.timesheetEntryChangeWarning(a[0].jsonObject, a[1].selfSigned())?.let { text(it.value) } }
        every("timesheetOwnerEntriesNext", 6) { a ->
            val input = a[0].jsonObject
            engine.timesheetOwnerEntriesNext(input.getValue("before").jsonObject, input.getValue("sheet").jsonObject, input.selfSigned())
                ?.let { obj("sheet" to it.sheet, "signatureRemoved" to JsonPrimitive(it.signatureRemoved)) }
        }
    }

    @Test fun theLineManagersChangesGiveTheContractsAnswers() = runTest {
        val lines = entries("timesheetLineAmountShown")
        assertTrue(lines.size >= 5)
        for (apply in listOf(true, false)) {
            val asked = lines.filter { it.args()[0].jsonObject.getValue("decisionsApply").jsonPrimitive.booleanOrNull == apply }
            val answers = engine.timesheetLineAmountsShown(
                asked.map { e ->
                    val i = e.args()[0].jsonObject
                    TimesheetLineAmount(i.getValue("amount").jsonPrimitive.double, i.getValue("paidAmount").jsonPrimitive.double, i["decision"].text())
                },
                apply,
            )!!
            asked.forEachIndexed { i, e ->
                val expected = e.getValue("expected").jsonObject
                assertEquals(expected.getValue("amount").jsonPrimitive.double, answers[i].amount, 0.0)
                assertEquals((expected["was"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.double, answers[i].was)
            }
        }
        every("timesheetTotalsShown", 3) { a ->
            val input = a[0].jsonObject
            engine.timesheetTotalsShown(JsonObject(input - "managerHasSigned"), input.getValue("managerHasSigned").jsonPrimitive.booleanOrNull!!)?.let {
                obj(
                    "totals" to it.totals, "extrasLabel" to text(it.extrasLabel), "extras" to number(it.extras),
                    "extrasShown" to JsonPrimitive(it.extrasShown),
                    "extrasWas" to (it.extrasWas?.let(::number) ?: JsonNull), "note" to text(it.note),
                )
            }
        }
        // 1.190.0 (point 8): a reviewer's totals count the decisions on a sheet nobody has signed too; the lines are as they were.
        every("timesheetDecisionsApply", 12) { a ->
            val reviewer = ((a.getOrNull(1) as? JsonObject)?.get("viewerIsReviewer") as? JsonPrimitive)?.booleanOrNull == true
            engine.timesheetDecisionsApply(a[0] as? JsonObject ?: JsonObject(emptyMap()), viewerIsReviewer = reviewer)?.let { obj("onLines" to JsonPrimitive(it.onLines), "inTotals" to JsonPrimitive(it.inTotals)) }
        }
        every("timesheetEntryListTitles", 2) { a ->
            engine.timesheetEntryListTitles(a[0].jsonPrimitive.booleanOrNull!!)?.let { obj("priceWork" to text(it.priceWork), "expenses" to text(it.expenses)) }
        }
    }

    /** A number as the pack writes it (100, not 100.0). */
    private fun number(value: Double): JsonPrimitive = if (value == Math.rint(value)) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

    @Test fun whoMayChangeWhatFollowsTheSignatures() = runTest {
        val open = obj("managerSignedAt" to JsonNull)
        val signedOff = obj("managerSignedAt" to JsonPrimitive("2026-12-08T09:00:00.000Z"), "exportedAtStored" to JsonPrimitive(false))
        val exported = JsonObject(signedOff + ("exportedAtStored" to JsonPrimitive(true)))
        assertEquals(TimesheetEntryPermission(true, null), engine.timesheetOwnerCanAddExtras(open, false))
        assertEquals(TimesheetEntryPermission(true, null), engine.canEditTimesheetEntry(open, viewerIsOwner = true, selfSigned = false))
        assertEquals(TimesheetEntryPermission(false, null), engine.canEditTimesheetEntry(open, viewerIsOwner = false, selfSigned = false))
        // Their line manager signed: nothing is added to the signed entries, a late extra is.
        val closed = engine.timesheetOwnerCanAddExtras(signedOff, false)!!
        assertEquals(false, closed.allowed)
        assertEquals(engine.constantText("TIMESHEET_SIGNED_OFF_EXTRAS_MESSAGE"), closed.message)
        assertEquals(false, engine.canEditTimesheetEntry(signedOff, viewerIsOwner = true, selfSigned = false)!!.allowed)
        assertEquals(TimesheetEntryPermission(true, null), engine.timesheetOwnerCanAddLateExtras(signedOff, false))
        assertEquals(TimesheetEntryPermission(false, null), engine.timesheetOwnerCanAddLateExtras(open, false))
        // Exported: not even a late extra, and the rule says why. Self-signed: the ordinary entries stay open.
        assertEquals(TimesheetEntryPermission(false, engine.constantText("TIMESHEET_EXPORTED_EXTRAS_MESSAGE")), engine.timesheetOwnerCanAddLateExtras(exported, false))
        assertEquals(TimesheetEntryPermission(true, null), engine.timesheetOwnerCanAddExtras(signedOff, true))
        assertEquals(TimesheetEntryPermission(false, null), engine.timesheetOwnerCanAddLateExtras(signedOff, true))
    }

    /**
     * 1.197.0 (point 53): a sheet its person signs alone closes once it is exported, read from the stored fields. The time an
     * invoice left within a minute of `invoiceGeneratedAt` is no export.
     */
    @Test fun anExportedSelfSignedSheetIsClosed() = runTest {
        val signed = obj("managerSignedAt" to JsonPrimitive("2026-12-14T09:00:00.000Z"), "operativeSignedAt" to JsonPrimitive("2026-12-14T09:00:00.000Z"))
        val export = "exportedAt" to JsonPrimitive("2026-12-15T09:00:30.000Z")
        val closed = TimesheetEntryPermission(false, engine.constantText("TIMESHEET_EXPORTED_EXTRAS_MESSAGE"))
        val open = TimesheetEntryPermission(true, null)
        for ((stored, expected) in listOf(
            signed to open,
            JsonObject(signed + export) to closed,
            JsonObject(signed + export + ("invoiceGeneratedAt" to JsonPrimitive("2026-12-15T09:00:00.000Z"))) to open,
        )) {
            val sheet = engine.timesheetLoadedSheet(stored, "u1_2026-12-07", "Europe/London", listOf("u1"), nowMs = 1_797_411_600_000)!!
            assertEquals("add, $stored", expected, engine.timesheetOwnerCanAddExtras(sheet, true))
            assertEquals("edit, $stored", expected, engine.canEditTimesheetEntry(sheet, viewerIsOwner = true, selfSigned = true))
        }
    }

    @Test fun aLateExtrasWordsAndSignedAmount() = runTest {
        assertEquals(engine.constantText("TIMESHEET_LATE_EXTRA_WAITING_LABEL"), engine.timesheetLateExtraLabel("pending", "no-review")?.value)
        assertEquals(engine.constantText("TIMESHEET_LATE_EXTRA_CHANGED_WAITING_LABEL"), engine.timesheetLateExtraLabel("pending", "stale-review")?.value)
        assertEquals(engine.constantText("TIMESHEET_LATE_EXTRA_APPROVED_LABEL"), engine.timesheetLateExtraLabel("approved", null)?.value)
        val none = engine.timesheetLateExtraLabel("another", null)
        assertNotNull(none)
        assertNull(none!!.value)
        val copy = obj("weeklyReportOverride" to obj(
            "priceWork" to JsonArray(emptyList()),
            "expenses" to JsonArray(listOf(obj("id" to JsonPrimitive("E-1"), "amount" to JsonPrimitive(12.5), "lateExtra" to JsonPrimitive(true)))),
        ))
        assertEquals(12.5, engine.timesheetLateExtraSignedAmount(copy, "e-1")?.value)
        assertEquals(Answered(null), engine.timesheetLateExtraSignedAmount(copy, "E-2"))
    }

    @Test fun theSuggestionsAndTheFilesToDelete() = runTest {
        val jobs = entries("jobNumberSuggestions")
        assertTrue(jobs.isNotEmpty())
        for (e in jobs) {
            val a = e.args()
            assertEquals(
                e.getValue("name").jsonPrimitive.content,
                e.getValue("expected").jsonArray.map { it.jsonObject.getValue("jobNumber").jsonPrimitive.content },
                engine.jobNumberSuggestions(a[0].jsonArray.map { it.jsonObject }, a[1].text().orEmpty()),
            )
        }
        fun person(id: String, first: String, surname: String) = obj(
            "id" to JsonPrimitive(id), "firstName" to JsonPrimitive(first), "surname" to JsonPrimitive(surname),
            "organizationId" to JsonPrimitive("org1"), "manager" to JsonPrimitive(true), "isActive" to JsonPrimitive(true),
        )
        val roster = listOf(person("u1", "Pat", "Self"), person("m1", "Pat", "Boss"), person("m2", "Lee", "Other"))
        // The person themself is never offered, and nothing is offered before they type.
        assertEquals(listOf("Pat Boss"), engine.agreedManagerSuggestions("pa", roster[0], roster, "org1"))
        assertEquals(emptyList<String>(), engine.agreedManagerSuggestions("", roster[0], roster, "org1"))

        val now = 1_796_810_400_000L
        fun file(ms: Long) = obj("path" to JsonPrimitive("organizations/org1/payeClaims/u1/u1_$ms.jpg"), "name" to JsonPrimitive("Photo"), "kind" to JsonPrimitive("photo"))
        fun sheet(vararg files: JsonObject) = obj("priceWorkEntries" to JsonArray(emptyList()), "expenseEntries" to JsonArray(listOf(obj("evidence" to JsonArray(files.toList())))))
        val fresh = file(now - 5_000)
        val kept = file(now - 86_400_000L)
        // Only the file added a moment ago goes; the older one is kept for recovery, and nothing goes while it is still used.
        assertEquals(listOf(fresh["path"].text()), engine.timesheetEntryEvidenceToDelete(sheet(fresh, kept), sheet(), "org1", "u1", now))
        assertEquals(emptyList<String>(), engine.timesheetEntryEvidenceToDelete(sheet(fresh), sheet(fresh), "org1", "u1", now))
    }

    /** "Line manager adjustments" (1.178.0, P759): the decision that counts, not always the stored one. */
    @Test fun theLineManagersAdjustmentsAreTheDecisionsThatCount() = runTest {
        every("timesheetEntryAdjustmentRows", 2) { a ->
            val input = a[0].jsonObject
            engine.timesheetEntryAdjustmentRows(input, input["currency"].text()!!)
                ?.let { rows -> JsonArray(rows.map { obj("title" to JsonPrimitive(it.title), "decision" to JsonPrimitive(it.decision), "detail" to text(it.detail)) }) }
        }
        every("timesheetAdjustmentsSummary", 2) { a -> engine.timesheetAdjustmentsSummary(a[0].text())?.let(::JsonPrimitive) }
        assertEquals("a signature without a name", engine.timesheetAdjustmentsSummary(""), engine.timesheetAdjustmentsSummary(null))
        assertEquals("Line manager adjustments", engine.constantText("TIMESHEET_ADJUSTMENTS_HEADING"))

        fun fuel(revised: Int) = obj(
            "id" to JsonPrimitive("e1"), "title" to JsonPrimitive("Fuel"), "amount" to JsonPrimitive(20), "date" to JsonPrimitive("2026-12-02T12:00:00.000Z"),
            "managerDecision" to JsonPrimitive("edited"), "managerRevisedAmount" to JsonPrimitive(revised),
        )
        fun stored(revised: Int) = obj(
            "userId" to JsonPrimitive("ollie"), "expenseEntries" to JsonArray(listOf(fuel(revised))),
            "managerSignedAt" to JsonPrimitive("2026-12-08T09:00:00.000Z"), "managerSignedByName" to JsonPrimitive("Mia Manager"),
            "payrollLineReviews" to obj("b1" to obj("decision" to JsonPrimitive("declined"))),
        )
        // As the page reads it: `timesheetLoadedSheet`, whose entries are `parseTimesheetEntries`' own.
        suspend fun read(sheet: JsonObject) = engine.timesheetLoadedSheet(sheet, "timesheet_ollie_1796000000", "Europe/London", listOf("ollie"), 1_796_810_400_000L)!!
        val sheet = read(stored(15))
        assertEquals(listOf(TimesheetEntryAdjustment("Expense: Fuel", "edited", "£20.00 → £15.00")), engine.timesheetEntryAdjustmentRows(sheet, "GBP"))
        assertEquals("whose signature it is, and the day they declined", "Mia Manager" to "declined", sheet["managerSignedByName"].text() to sheet.getValue("payrollLineReviews").jsonObject.getValue("b1").jsonObject["decision"].text())
        // On a sheet with reviews, and none of this entry, what the entry itself says counts only where it lowers the pay.
        suspend fun reviewed(revised: Int) = engine.timesheetEntryAdjustmentRows(read(JsonObject(stored(revised) + ("extraEntryReviews" to obj()))), "GBP")
        assertEquals("lowered: it counts", listOf(TimesheetEntryAdjustment("Expense: Fuel", "edited", "£20.00 → £15.00")), reviewed(15))
        assertEquals("raised: it does not", emptyList<TimesheetEntryAdjustment>(), reviewed(25))
        assertEquals("raised on a sheet from before reviews: it counts", listOf(TimesheetEntryAdjustment("Expense: Fuel", "edited", "£20.00 → £25.00")), engine.timesheetEntryAdjustmentRows(read(stored(25)), "GBP"))
    }

    @Test fun theConstantsTheCardsAndTheFormShow() = runTest {
        for (name in listOf(
            "TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE", "TIMESHEET_ENTRY_EDIT_LABEL", "TIMESHEET_ENTRY_DELETE_LABEL", "TIMESHEET_ENTRY_SAVE_CHANGES_LABEL",
            "TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE", "TIMESHEET_ENTRY_EDIT_PRICE_WORK_TITLE", "TIMESHEET_ENTRY_EDIT_EXPENSE_TITLE",
            "TIMESHEET_SIGNATURE_REMOVED_MESSAGE", "EXPENSE_AMOUNT_LABEL", "PRICE_WORK_AMOUNT_LABEL",
        )) assertTrue(name, !engine.constantText(name).isNullOrBlank())
    }
}
