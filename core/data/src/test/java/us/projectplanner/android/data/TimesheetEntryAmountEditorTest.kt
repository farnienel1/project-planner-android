package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * A reviewer's ⚙ (a new amount) on a timesheet entry (A67, [TimesheetEntryAmountEditor]) with canned rulebook answers
 * copied from node (the packed `canonical-business.js`, 1.140.0, on the contract's "reviewer's save with decisions"
 * sheet); the real answers are tested on the emulator (`TimesheetAmountEditRulesTest`, `ManagerTimesheetRulesEmulatorTest`).
 */
class TimesheetEntryAmountEditorTest {
    private val docId = "timesheet_u1_1794787200"
    private val path = "organizations/org1/settings/$docId"
    private val session = Session("m1", "mia@example.test", "org1", "Acme", "Europe/London", "manager", JsonObject(mapOf("id" to JsonPrimitive("m1"))), JsonObject(emptyMap()))
    private val reviewer = SheetReviewer(reviewer = true, subjectSelfSigned = false)

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The stored sheet as a transaction reads it (a Timestamp is `{seconds, nanoseconds}`). */
    private val sheet = json(
        """{"userId":"u1","operativeSignedAt":{"seconds":1796058000,"nanoseconds":0},"managerSignedAt":null,"exportedAt":null,
            "priceWorkEntries":[{"id":"pw-1","title":"Boxing in","details":"","jobNumber":"C646","agreedManagerName":"Pat Lee",
              "startDate":{"seconds":1794960000,"nanoseconds":0},"endDate":{"seconds":1795046400,"nanoseconds":0},"amount":300,"managerDecision":"pending","managerRevisedAmount":null}],
            "expenseEntries":[]}""",
    )

    /** The sheet as the page showed it (`timesheetLoadedSheet` of [sheet], the fields the editor reads). */
    private val shown = json(
        """{"operativeSignedAt":"2026-11-30T17:00:00.000Z","expenseEntries":[],"priceWorkEntries":[{"id":"pw-1","title":"Boxing in","amount":300,
            "managerDecision":"approved","managerRevisedAmount":null,"reviewFingerprint":"fp-pw","startDate":"2026-11-18T00:00:00.000Z","endDate":"2026-11-19T00:00:00.000Z"}]}""",
    )

    /** `timesheetReviewAmountEdit` as node answered for 250 on pw-1 (the fields the editor reads). */
    private val editAnswer = json(
        """{"refusal":null,"message":null,"entry":{"managerDecision":"edited","managerRevisedAmount":250},
            "sheet":{"userId":"u1","priceWorkEntries":[{"id":"pw-1","amount":300,"managerDecision":"edited","managerRevisedAmount":250,"reviewFingerprint":"fp-pw","startMs":1794960000000,"endMs":1795046400000}],"expenseEntries":[]},
            "reviewWrite":{},"entryReviews":{},"follows":{"reapplySignedCopy":false,"signOffAgain":false}}""",
    )

    /** `timesheetSavePlan` as node answered for that edit. */
    private val planAnswer = json(
        """{"action":"update","update":{"priceWorkEntries":[{"id":"pw-1","title":"Boxing in","details":"","jobNumber":"C646","agreedManagerName":"Pat Lee",
              "startDate":1794960000000,"endDate":1795046400000,"amount":300,"managerDecision":"edited","managerRevisedAmount":250}],
            "extraEntryReviews.pw-1":{"decision":"edited","revisedAmount":250,"reviewedAmount":300,"reviewedFingerprint":"fp-pw","reviewedByUserId":"m1","reviewedAtMs":1796119200000}},
            "deleteKeys":[],"timestampFields":["priceWorkEntries.0.startDate","priceWorkEntries.0.endDate"],"serverTimestampFields":["updatedAt"],
            "withWriteMetadata":true,"refusal":null,"entryReviews":{}}""",
    )

    private var edit: JsonObject = editAnswer
    private var plan: JsonElement = planAnswer
    private var editInput: JsonObject? = null
    private var planInput: JsonObject? = null

    private fun answers(): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "parseTimesheetStatusFields" to { _ -> json("""{"operativeSignedAtMs":1796058000000,"managerSignedAtMs":null,"exportedAtMs":null}""") },
        "isTimesheetExported" to { _ -> JsonPrimitive(false) },
        "timesheetLineReviewActionsAllowed" to { _ -> JsonPrimitive(true) },
        "isTimesheetManagerSigned" to { _ -> JsonPrimitive(false) },
        "isTimesheetFullySigned" to { _ -> JsonPrimitive(true) },
        "isTimesheetAwaitingSignOff" to { _ -> JsonPrimitive(true) },
        // The stored sheet as it is read now: its entries as stored.
        "timesheetLoadedSheet" to { a -> a[0].jsonObject },
        cannedReviewAmountTyped,
        "timesheetReviewAmountEdit" to { a -> editInput = a[0].jsonObject; edit },
        "timesheetSavePlan" to { a -> planInput = a[0].jsonObject; plan },
    )

    private class Rig(val editor: TimesheetEntryAmountEditor, val sink: FakeSink, val notSaved: TimesheetNotSaved)

    private fun rig(online: Boolean = true, stored: JsonObject? = sheet, rules: Map<String, (JsonArray) -> JsonElement> = answers()): Rig {
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val notSaved = TimesheetNotSaved(engine)
        return Rig(TimesheetEntryAmountEditor(engine, writer, OfflineGate(engine), MutableStateFlow(online), nowMs = { 1796119200000L }, notSaved = notSaved), sink, notSaved)
    }

    private val request = EntryReviewRequest(docId, "u1", listOf("u1", "u1-old"), "2026-11-16", "2026-11-30", reviewer, shown)

    private suspend fun Rig.save(text: String = "250.00", entryId: String = "pw-1") = editor.edit(session, request, TimesheetEntryKinds.PRICE_WORK, entryId, text)

    @Test
    fun aNewAmountGoesThroughTheRuleAndThePlanAndIsWrittenAsThePlanSays() = runTest {
        val r = rig()
        assertEquals(AmountEditOutcome.Saved, r.save())
        // The rule was asked with the sheet as the page showed it.
        val asked = editInput!!
        assertEquals(JsonPrimitive("priceWorkEntries"), asked["list"])
        assertEquals(JsonPrimitive("pw-1"), asked["entryId"])
        assertEquals(JsonPrimitive(250.0), asked["newAmount"])
        assertEquals(JsonPrimitive("m1"), asked["writerUserId"])
        assertEquals(JsonPrimitive(true), asked["writerIsReviewer"])
        assertEquals(JsonPrimitive(1796119200000L), asked["reviewedAtMs"])
        assertEquals(shown, asked["sheet"])
        // The plan was asked with the stored sheet, the page's and the rule's sheet.
        val planned = planInput!!
        assertEquals(sheet, planned["stored"])
        assertEquals(shown, planned["loaded"])
        assertEquals(editAnswer["sheet"], planned["next"])
        assertEquals(json("""{"startDayKey":"2026-11-16","endDayKey":"2026-11-30"}"""), planned["period"])
        assertEquals(JsonPrimitive("u1"), planned["userId"])
        assertEquals(JsonPrimitive(docId), planned["documentId"])
        assertEquals("every id Sam goes by", JsonArray(listOf(JsonPrimitive("u1"), JsonPrimitive("u1-old"))), planned["ownerUserIds"])
        assertEquals(JsonPrimitive(true), planned["subjectHasLineManager"])
        assertEquals(JsonPrimitive(false), planned["makingChanges"])
        assertEquals(JsonPrimitive("Europe/London"), planned["timeZone"])
        // Written: the plan's update, its instants as Timestamps, with the write metadata and server time.
        val (written, fields) = r.sink.committedUpdates.single()
        assertEquals(path, written)
        @Suppress("UNCHECKED_CAST")
        val row = (fields["priceWorkEntries"] as List<Map<String, Any?>>).single()
        assertEquals("TIMESTAMP(1794960000000)", row["startDate"])
        assertEquals("TIMESTAMP(1795046400000)", row["endDate"])
        assertEquals("edited", row["managerDecision"])
        assertEquals(250L, row["managerRevisedAmount"])
        @Suppress("UNCHECKED_CAST")
        val review = fields["extraEntryReviews.pw-1"] as Map<String, Any?>
        assertEquals("edited", review["decision"])
        assertEquals(1796119200000L, review["reviewedAtMs"])
        assertEquals("m1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
    }

    /** Rulebook 1.181.0 (P778, P497). Failed before: "£1,250" was refused, though it can only be 1,250. */
    @Test
    fun aSignAndAThousandsCommaAreRead() = runTest {
        assertEquals(AmountEditOutcome.Saved, rig().save("£1,250"))
        assertEquals(JsonPrimitive(1250.0), editInput!!["newAmount"])
        assertEquals("a reviewer may type 0", AmountEditOutcome.Saved, rig().save("0"))
        assertEquals(JsonPrimitive(0.0), editInput!!["newAmount"])
    }

    @Test
    fun aTextTheRuleCannotReadIsRefusedInItsWordsAndTheSheetIsNotEvenRead() = runTest {
        for (typed in listOf("1,25", "ten", "-3")) {
            val r = rig()
            assertEquals(typed, AmountEditOutcome.Refused(TYPED_MONEY_UNCLEAR), r.save(typed))
            assertEquals(null, editInput)
            assertEquals(0, r.sink.transactionRuns)
        }
    }

    /** Rulebook 1.190.0 (point 6): the box's own rule answers an empty one, and the sheet is not even read. */
    @Test
    fun anEmptyBoxIsRefusedInTheRulesWords() = runTest {
        val r = rig()
        assertEquals(AmountEditOutcome.Refused(AMOUNT_NEEDED), r.save(""))
        assertEquals(null, editInput)
        assertEquals(null, planInput)
        assertEquals(0, r.sink.transactionRuns)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun noReadingOfTheTypedTextSavesNothing() = runTest {
        val r = rig(rules = answers() - "timesheetReviewAmountTyped")
        assertEquals(AmountEditOutcome.RulesUnavailable, r.save())
        assertEquals(0, r.sink.transactionRuns)
    }

    /** Rulebook 1.190.0 (point 41): what a save could not keep is held for the page, given to the next save, and stands until that one's answer. */
    @Test
    fun whatASaveCouldNotKeepIsShownAndGivenToTheNextSave() = runTest {
        val list = Json.parseToJsonElement("""[{"kind":"priceWork","title":"Boxing in","what":"decision"}]""")
        plan = JsonObject(planAnswer + ("notSaved" to list))
        val r = rig(rules = answers() + mapOf<String, (JsonArray) -> JsonElement>("timesheetNotSavedMessage" to { a -> JsonPrimitive("Not saved: ${a[0].jsonArray.size}") }))
        assertEquals(AmountEditOutcome.Saved, r.save())
        assertEquals("nothing is shown yet, so nothing is given", null, planInput!!["notSavedShown"])
        assertEquals("Not saved: 1", r.notSaved.notice(session, docId).first()?.message)
        assertTrue("so it is not told as saved", r.notSaved.lastSaveLost(session, docId))
        // A refused save leaves it as it is; one with nothing left out ends it.
        plan = JsonObject(planAnswer + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("This timesheet changed after you opened it.")))
        // The stand-in keeps no lists of what it was given: the sheet is there again as it was.
        r.sink.docs[path] = sheet
        assertEquals(AmountEditOutcome.Changed("This timesheet changed after you opened it."), r.save())
        assertEquals(list, planInput!!["notSavedShown"])
        assertEquals("Not saved: 1", r.notSaved.notice(session, docId).first()?.message)
        plan = planAnswer
        assertEquals(AmountEditOutcome.Saved, r.save())
        assertEquals(null, r.notSaved.notice(session, docId).first())
    }

    @Test
    fun aRefusalOfTheRuleIsShownInItsWordsAndNothingIsWritten() = runTest {
        edit = json("""{"refusal":"notFound","message":"This entry is no longer on the timesheet.","entry":null,"sheet":{},"reviewWrite":{},"entryReviews":null,
            "follows":{"reapplySignedCopy":false,"signOffAgain":false}}""")
        val r = rig()
        assertEquals(AmountEditOutcome.Refused("This entry is no longer on the timesheet."), r.save(entryId = "pw-9"))
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aSignedCopyToRebuildStopsTheSaveUntilP491() = runTest {
        edit = JsonObject(editAnswer + ("follows" to json("""{"reapplySignedCopy":true,"signOffAgain":true}""")))
        val r = rig()
        assertEquals(AmountEditOutcome.SignedCopyNeeded, r.save())
        assertEquals(null, planInput)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aPlanThatWritesNothingSavesNothing() = runTest {
        plan = JsonObject(planAnswer + mapOf("action" to JsonPrimitive("none"), "update" to JsonObject(emptyMap()), "timestampFields" to JsonArray(emptyList())))
        val r = rig()
        assertEquals("the page has nothing new to wait for", AmountEditOutcome.AlreadySaved, r.save())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    /** RULEBOOK §8 1.171.0: Sam changed the amount after this page was drawn, and the plan is told both. */
    @Test
    fun anOlderPageIsRefusedInTheRulesWords() = runTest {
        plan = JsonObject(planAnswer + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("This timesheet changed after you opened it.")))
        val now = json(sheet.toString().replace("\"amount\":300", "\"amount\":450"))
        val r = rig(stored = now)
        assertEquals(AmountEditOutcome.Changed("This timesheet changed after you opened it."), r.save())
        assertEquals("stored now, and as the page showed it", now to shown, planInput!!["stored"] to planInput!!["loaded"])
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    /** Failed before: an amount on an entry its person had deleted was reported as saved. */
    @Test
    fun anEntryDeletedMeanwhileIsGone() = runTest {
        val r = rig(stored = JsonObject(sheet + ("priceWorkEntries" to JsonArray(emptyList()))))
        assertEquals(AmountEditOutcome.Gone("This was deleted on another device."), r.save())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aPlanWhoseInstantPathLeadsNowhereWritesNothing() = runTest {
        plan = JsonObject(planAnswer + ("timestampFields" to JsonArray(listOf(JsonPrimitive("priceWorkEntries.3.startDate")))))
        val r = rig()
        assertEquals(AmountEditOutcome.RulesUnavailable, r.save())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun noRulebookAnswerWritesNothing() = runTest {
        plan = JsonPrimitive("not a plan")
        val r = rig()
        assertEquals(AmountEditOutcome.RulesUnavailable, r.save())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun offlineNothingIsAskedOrWritten() = runTest {
        val r = rig(online = false)
        assertEquals(AmountEditOutcome.Offline("Connect to the internet to change this"), r.save())
        assertEquals(0, r.sink.transactionRuns)
        assertEquals(null, editInput)
    }

    @Test
    fun aMissingSheetIsGone() = runTest {
        val r = rig(stored = null)
        assertEquals(AmountEditOutcome.Gone("This was deleted on another device."), r.save())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aSheetWithASignedBookingsRecordIsHeldBackAsForTicks() = runTest {
        val r = rig(stored = JsonObject(sheet + ("operativeSignedBookings" to Json.parseToJsonElement("""[{"bookingId":"b1"}]"""))))
        assertEquals(AmountEditOutcome.NoLongerDecidable, r.save())
        assertEquals(null, editInput)
    }

    /** Never "The server refused it." alone: what was not saved comes first. */
    @Test
    fun aRefusedSaveSaysWhatWasNotSavedAndWhy() = runTest {
        for ((code, words) in listOf("permission-denied" to "Could not save the timesheet. The server refused it.", "aborted" to "Could not save the timesheet. Try again.")) {
            val r = rig()
            r.sink.transactionErrors.addLast(Refusal(code))
            assertEquals(AmountEditOutcome.Failed(words), r.save())
        }
    }

    @Test
    fun aServerOutOfReachMidSaveGivesTheRulebooksOfflineWords() = runTest {
        val r = rig()
        r.sink.transactionErrors.addLast(Refusal("unavailable"))
        assertEquals(AmountEditOutcome.Offline("Connect to the internet to change this"), r.save())
    }

    /** Everything on the page's sheet goes to the rules as its reader gave it, the late extras too. */
    @Test
    fun lateExtrasArePassedAsTheirReaderReadsThem() = runTest {
        val late = Json.parseToJsonElement("""[{"id":"late-1","kind":"expense","amount":5,"lateState":"pending"}]""")
        val r = rig(stored = JsonObject(sheet + ("lateExtras" to Json.parseToJsonElement("""[{"id":"late-1","kind":"expense","amount":5}]"""))))
        val withLate = request.copy(shown = JsonObject(shown + ("lateExtras" to late)))
        assertEquals(AmountEditOutcome.Saved, r.editor.edit(session, withLate, TimesheetEntryKinds.PRICE_WORK, "pw-1", "250.00"))
        assertEquals(late, editInput!!["sheet"]!!.jsonObject["lateExtras"])
        assertEquals(late, planInput!!["loaded"]!!.jsonObject["lateExtras"])
    }
}
