package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
 * sheet); the real answers are tested on the emulator (`TimesheetAmountEditRulesTest`).
 */
class TimesheetEntryAmountEditorTest {
    private val docId = "timesheet_u1_1794787200"
    private val path = "organizations/org1/settings/$docId"
    private val session = Session("m1", "mia@example.test", "org1", "Acme", "Europe/London", "manager", JsonObject(mapOf("id" to JsonPrimitive("m1"))), JsonObject(emptyMap()))
    private val reviewer = SheetReviewer(reviewer = true, subjectSelfSigned = false)
    private val period = TimesheetEntryAmountEditor.Period("2026-11-16", "2026-11-30")

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The stored sheet as a transaction reads it (a Timestamp is `{seconds, nanoseconds}`). */
    private val sheet = json(
        """{"userId":"u1","operativeSignedAt":{"seconds":1796058000,"nanoseconds":0},"managerSignedAt":null,"exportedAt":null,
            "priceWorkEntries":[{"id":"pw-1","title":"Boxing in","details":"","jobNumber":"C646","agreedManagerName":"Pat Lee",
              "startDate":{"seconds":1794960000,"nanoseconds":0},"endDate":{"seconds":1795046400,"nanoseconds":0},"amount":300,"managerDecision":"pending","managerRevisedAmount":null}],
            "expenseEntries":[]}""",
    )

    private val parsedEntries = json(
        """{"expenseEntries":[],"priceWorkEntries":[{"id":"pw-1","title":"Boxing in","amount":300,"managerDecision":"approved","managerRevisedAmount":null,
            "reviewFingerprint":"fp-pw","startMs":1794960000000,"endMs":1795046400000}]}""",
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
        "parseTimesheetEntries" to { _ -> parsedEntries },
        "parseTimesheetLateExtras" to { _ -> JsonArray(emptyList()) },
        "timesheetReviewAmountEdit" to { a -> editInput = a[0].jsonObject; edit },
        "timesheetSavePlan" to { a -> planInput = a[0].jsonObject; plan },
    )

    private class Rig(val editor: TimesheetEntryAmountEditor, val sink: FakeSink)

    private fun rig(online: Boolean = true, stored: JsonObject? = sheet): Rig {
        val engine = CannedEngine(answers())
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return Rig(TimesheetEntryAmountEditor(engine, writer, OfflineGate(engine), MutableStateFlow(online), nowMs = { 1796119200000L }), sink)
    }

    private suspend fun Rig.save(text: String = "250.00", entryId: String = "pw-1") =
        editor.edit(session, docId, "u1", period, reviewer, TimesheetEntryKinds.PRICE_WORK, entryId, text)

    @Test
    fun aNewAmountGoesThroughTheRuleAndThePlanAndIsWrittenAsThePlanSays() = runTest {
        val r = rig()
        assertEquals(AmountEditOutcome.Saved, r.save())
        // The rule was asked with the sheet as read: the stored fields, with the reader's entries.
        val asked = editInput!!
        assertEquals(JsonPrimitive("priceWorkEntries"), asked["list"])
        assertEquals(JsonPrimitive("pw-1"), asked["entryId"])
        assertEquals(JsonPrimitive(250.0), asked["newAmount"])
        assertEquals(JsonPrimitive("m1"), asked["writerUserId"])
        assertEquals(JsonPrimitive(true), asked["writerIsReviewer"])
        assertEquals(JsonPrimitive(1796119200000L), asked["reviewedAtMs"])
        val asRead = asked["sheet"]!!.jsonObject
        assertEquals(parsedEntries["priceWorkEntries"], asRead["priceWorkEntries"])
        assertEquals(sheet["operativeSignedAt"], asRead["operativeSignedAt"])
        assertTrue("no late extras stored, none passed", "lateExtras" !in asRead)
        // The plan was asked with the stored sheet, the sheet as read and the rule's sheet.
        val planned = planInput!!
        assertEquals(sheet, planned["stored"])
        assertEquals(asRead, planned["loaded"])
        assertEquals(editAnswer["sheet"], planned["next"])
        assertEquals(json("""{"startDayKey":"2026-11-16","endDayKey":"2026-11-30"}"""), planned["period"])
        assertEquals(JsonPrimitive("u1"), planned["userId"])
        assertEquals(JsonPrimitive(docId), planned["documentId"])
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

    @Test
    fun textThatIsNotANumberGoesToTheRuleAsTextAndItsRefusalIsShown() = runTest {
        edit = json("""{"refusal":"badAmount","message":"Enter an amount of 0 or more.","entry":null,"sheet":{},"reviewWrite":{},"entryReviews":null,
            "follows":{"reapplySignedCopy":false,"signOffAgain":false}}""")
        val r = rig()
        assertEquals(AmountEditOutcome.Refused("Enter an amount of 0 or more."), r.save("£1,250"))
        assertEquals(JsonPrimitive("£1,250"), editInput!!["newAmount"])
        assertEquals(null, planInput)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun typedTextIsReadAsADecimalNumberOnly() {
        assertEquals(JsonPrimitive(12.5), typedAmount(" 12.50 "))
        assertEquals(JsonPrimitive(-3.0), typedAmount("-3"))
        assertEquals(JsonPrimitive(0.5), typedAmount(".5"))
        // A trailing point, as iOS `Double("12.")` takes it.
        assertEquals(JsonPrimitive(12.0), typedAmount("12."))
        assertEquals(JsonPrimitive("."), typedAmount("."))
        assertEquals(JsonPrimitive("12,50"), typedAmount("12,50"))
        assertEquals(JsonPrimitive(""), typedAmount("  "))
        assertEquals(JsonPrimitive("1e3"), typedAmount("1e3"))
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
        assertEquals(AmountEditOutcome.Saved, r.save())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aRefusedPlanIsShownInItsWords() = runTest {
        plan = JsonObject(planAnswer + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("Not saved.")))
        val r = rig()
        assertEquals(AmountEditOutcome.Refused("Not saved."), r.save())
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

    @Test
    fun aServerOutOfReachMidSaveGivesTheRulebooksOfflineWords() = runTest {
        val r = rig()
        r.sink.transactionErrors.addLast(Refusal("unavailable"))
        assertEquals(AmountEditOutcome.Offline("Connect to the internet to change this"), r.save())
    }

    @Test
    fun storedLateExtrasArePassedAsTheirReaderReadsThem() = runTest {
        val r = rig(stored = JsonObject(sheet + ("lateExtras" to Json.parseToJsonElement("""[{"id":"late-1","kind":"expense","amount":5}]"""))))
        assertEquals(AmountEditOutcome.Saved, r.save())
        assertEquals(JsonArray(emptyList()), editInput!!["sheet"]!!.jsonObject["lateExtras"])
    }
}
