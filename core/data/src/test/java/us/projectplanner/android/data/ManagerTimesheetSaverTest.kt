package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.TimesheetAmountEditLists

/**
 * A line manager's saves on somebody's timesheet (A67, [ManagerTimesheetSaver]) with canned rulebook answers. The save plan
 * for a signature has the contract's own keys (`timesheetSavePlan` "reviewer counter-signs", CrossPlatformContract.json); the
 * other rules answer with marked stand-ins, so each test sees what was passed on. The real answers are tested on the emulator
 * (`TimesheetCounterSignRulesTest`, `ManagerTimesheetRulesEmulatorTest`).
 */
class ManagerTimesheetSaverTest {
    private val docId = "timesheet_u1_1794787200"
    private val path = "organizations/org1/settings/$docId"
    private val now = 1796120130125L
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text).jsonArray

    private val person = json("""{"id":"u1","firstName":"Sam","surname":"Jones"}""")
    private val pat = json("""{"id":"m1","firstName":"Pat","surname":"Lee"}""")
    private val session = Session("m1", null, "org1", "Acme", "Europe/London", "manager", pat, JsonObject(emptyMap()))
    private val lines = list("""[{"id":"op-b9-normal","amount":255}]""")
    private val policy = json("""{"current":{"standardPaidHours":8}}""")
    private val personSignedAt = "2026-12-01T09:00:00.000Z"

    private val inputs = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"u1"}""")),
        bookings = listOf(json("""{"id":"b9","dateMs":1794960000000}""")), managerSiteBookings = emptyList(), operatives = emptyList(),
        jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false,
        bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )

    private val signature = json(
        """{"managerSignedAt":$now,"managerSignedByName":"Pat Lee","managerSignedByUserId":"m1","managerSignatureImageBase64":"bmV3","approvedAt":$now,"approvedByName":"Pat Lee"}""",
    )
    private val copy = json("""{"approvedAtMs":$now,"lines":[{"id":"op-b9-normal","amount":255}]}""")
    private fun plan(update: String, timestamps: String = "[]", action: String = "update", refusal: String = "null") = json(
        """{"action":"$action","update":$update,"deleteKeys":[],"timestampFields":$timestamps,"serverTimestampFields":["updatedAt"],
            "withWriteMetadata":true,"refusal":$refusal,"signatureRemoved":false,"entryReviews":null}""",
    )
    private val signPlan = plan("$signature", """["managerSignedAt","approvedAt"]""")
    private val reviewPlan = plan("""{"extraEntryReviews.e1":{"decision":"approved","revisedAmount":null,"reviewedByUserId":"m1"}}""")

    /** What is stored: Sam signed, one expense, one late extra. */
    private val sheet = json(
        """{"operativeSignedAt":"$personSignedAt","expenseEntries":[{"id":"e1","amount":12.5,"managerDecision":"pending","managerRevisedAmount":null}],
            "priceWorkEntries":[{"id":"p1","amount":300,"managerDecision":"pending","managerRevisedAmount":null}],
            "lateExtras":[{"id":"l1","amount":9,"managerDecision":"pending","managerRevisedAmount":null,"lateState":"pending"},
                {"id":"l2","amount":9,"managerDecision":"pending","managerRevisedAmount":null,"lateState":"ignored"}]}""",
    )
    private val signedOff = JsonObject(sheet + mapOf("managerSignedAt" to json("""{"seconds":1796000000,"nanoseconds":0}"""), "weeklyReportOverride" to json("""{"lines":[{"id":"old"}]}""")))

    private val asked = mutableMapOf<String, MutableList<JsonArray>>()
    private fun has(row: JsonElement, name: String) = JsonPrimitive((row.jsonObject[name] ?: JsonNull) != JsonNull)

    private fun answers(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> {
        val stand = mapOf<String, (JsonArray) -> JsonElement>(
            *otherCompanyAnswers,
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "TIMESHEET_PAY_INPUTS_LOADING_MESSAGE" to { _ -> JsonPrimitive("Loading pay settings…") },
            "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("The lines could not be worked out.") },
            "timesheetSnapshotReady" to { _ -> json("""{"ready":true,"failed":false,"message":null}""") },
            "parsePayrollTimePolicyState" to { _ -> policy },
            "timesheetPayrollLines" to { _ -> JsonObject(mapOf("lines" to lines, "calculationFailed" to JsonPrimitive(false))) },
            "personSignatureName" to { a -> JsonPrimitive(if (a[0].jsonObject["id"] == JsonPrimitive("m1")) "Pat Lee" else "Sam Jones") },
            "timesheetDocumentSubjectId" to { _ -> JsonPrimitive("u1") },
            // The stored fields, marked; an app only ever compares and passes it on.
            "timesheetLoadedSheet" to { a -> loaded(a[0].jsonObject) },
            "signedTimesheetChangeForPeriod" to { _ -> JsonNull },
            "signedTimesheetActions" to { a -> actions(a[0]) },
            "parseTimesheetStatusFields" to { a -> a[0] },
            "isTimesheetExported" to { a -> has(a[0], "exportedAt") },
            "isTimesheetManagerSigned" to { a -> has(a[0], "managerSignedAt") },
            "isTimesheetFullySigned" to { a -> JsonPrimitive(has(a[0], "operativeSignedAt") == JsonPrimitive(true) && has(a[0], "managerSignedAt") == JsonPrimitive(true)) },
            "isTimesheetAwaitingSignOff" to { a -> JsonPrimitive(has(a[0], "operativeSignedAt") == JsonPrimitive(true) && has(a[0], "managerSignedAt") == JsonPrimitive(false)) },
            "timesheetLineReviewActionsAllowed" to { a -> JsonPrimitive(has(a[0], "exportedAt") == JsonPrimitive(false)) },
            "timesheetTotals" to { _ -> json("""{"pendingEntries":0}""") },
            "timesheetLateExtrasSummary" to { _ -> json("""{"pending":0}""") },
            "timesheetSignOffWriteFields" to { _ -> JsonObject(mapOf("set" to signature)) },
            "timesheetLineManagerSigned" to { a -> has(a[0], "managerSignedAt") },
            "timesheetLabourLineReviewActions" to { _ -> json("""{"approve":true,"removeBooking":true,"editBooking":true}""") },
            // As the rule: from the line manager's signature until the export, unless the person must sign again first.
            "timesheetLateExtrasDecidable" to { a ->
                val o = a[1].jsonObject
                JsonPrimitive(o["viewerIsReviewer"] == JsonPrimitive(true) && "managerSignedAt" in a[0].jsonObject && "exportedAt" !in a[0].jsonObject && o["waitingFor"] != JsonPrimitive("person"))
            },
            "timesheetLateExtraReviewable" to { a -> JsonPrimitive(a[0].jsonObject["state"] != JsonPrimitive("ignored")) },
            cannedReviewAmountTyped,
            "timesheetReviewAmountEdit" to { a -> json("""{"sheet":{"marked":"${a[0].jsonObject.keys.size}"},"refusal":null,"message":null}""") },
            "timesheetSnapshotStep" to { a ->
                val sign = a[0].jsonObject["action"] == JsonPrimitive("counterSign")
                json("""{"collectLines":$sign,"rebuildSnapshot":false,"refreshSignedMoney":$sign}""")
            },
            "timesheetSignedSnapshot" to { a ->
                if (a[0].jsonObject["lines"]!!.jsonArray.isEmpty()) JsonNull else JsonObject(mapOf("unchanged" to JsonPrimitive(false), "signedCopy" to copy))
            },
            "timesheetSheetChangedByReviewer" to { _ -> JsonPrimitive(false) },
            // As the rule: a copy without labour lines, of a sheet that is not exported, while a booking counted when it was signed.
            "timesheetSignedLiveLines" to { a -> JsonArray(a[0].jsonArray.map { JsonObject(mapOf("live" to it.jsonObject.getValue("id"))) }) },
            "timesheetSnapshotNeedsRebuild" to { a ->
                val about = a[0].jsonObject
                JsonPrimitive(about["exportedAt"] == JsonNull && about["weeklyReportOverride"]!!.jsonObject["lines"]!!.jsonArray.isEmpty() && a[1].jsonArray.isNotEmpty())
            },
            "timesheetSavePlan" to { a -> if (a[0].jsonObject["next"]!!.jsonObject["managerSignatureImageBase64"] == JsonPrimitive("bmV3")) signPlan else reviewPlan },
        ) + mapOf(*changes).mapValues { (_, answer) -> { _: JsonArray -> answer } }
        return cannedWriteRules + cannedMakeChangesRules + stand.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } }
    }

    private fun loaded(data: JsonObject) = JsonObject(mapOf("exportedAtStored" to JsonPrimitive("exportedAt" in data), "revision" to JsonPrimitive(0)) + data)

    /** The rule's answers for the changes the tests make. */
    private fun actions(change: JsonElement): JsonObject {
        val row = change as? JsonObject
        val forPerson = row?.get("waitingFor") == JsonPrimitive("person")
        return json("""{"personMaySignAgain":$forPerson,"lineManagerMayCounterSign":${!forPerson},"mayExport":${row == null},"mayGenerateInvoice":${row == null},
            "rebuildSnapshot":${row?.get("reopened") == JsonPrimitive(true)}}""")
    }

    private class Told : TimesheetSignedNotices {
        val sheets = mutableListOf<SignedTimesheet>()
        override fun signed(session: Session, sheet: SignedTimesheet) { sheets += sheet }
    }

    private class Rig(val saver: ManagerTimesheetSaver, val sink: FakeSink, val told: Told, val notSaved: TimesheetNotSaved) {
        /** Nothing reached the database and nobody was told. */
        fun nothingHappened() {
            assertTrue(sink.committed.all { it.isEmpty() })
            assertTrue(sink.committedUpdates.isEmpty())
            assertTrue(told.sheets.isEmpty())
        }
    }

    private fun rig(
        rules: Map<String, (JsonArray) -> JsonElement> = answers(), stored: JsonObject? = sheet, online: Boolean = true, through: (FakeSink) -> WriteSink = { it },
    ): Rig {
        asked.clear()
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val told = Told()
        val writer = FirestoreWriter(engine, through(sink), PendingWrites(), waitMillis = 1_000)
        val notSaved = TimesheetNotSaved(engine)
        return Rig(
            ManagerTimesheetSaver(engine, writer, OfflineGate(engine), MutableStateFlow(online), CoroutineScope(Dispatchers.Unconfined), told, nowMs = { now }, notSaved = notSaved),
            sink, told, notSaved,
        )
    }

    private fun request(
        inputs: OwnLabourInputs = this.inputs, who: SheetReviewer = SheetReviewer(reviewer = true, subjectSelfSigned = false), shown: JsonObject = loaded(sheet),
    ) = ManagerSheetRequest(docId, "u1", listOf("u1", "u1-old"), "2026-11-16", "2026-11-30", inputs, who, shown)

    /** From a page that shows what is stored, unless [request] says another. */
    private suspend fun Rig.save(action: ManagerAction, request: ManagerSheetRequest = request(shown = loaded(sink.docs[path] ?: sheet))) = saver.save(session, request, action)

    private fun input(name: String) = asked.getValue(name).last()[0].jsonObject
    private val sign = ManagerAction.SignOff("bmV3")
    private val expenses = TimesheetAmountEditLists.EXPENSES
    private val late = TimesheetAmountEditLists.LATE_EXTRAS
    private val approve = ManagerAction.Decide(expenses, "e1", TimesheetEntryDecisions.APPROVED)
    private val told = SignedTimesheet(person, "2026-11-16", "2026-11-30", 0, now, "Pat Lee", changedByReviewer = false, payChanged = false)

    @Test fun aSignOffIsWrittenAsThePlanSaysAndThePersonIsTold() = runTest {
        val r = rig()
        assertEquals(ManagerSaveOutcome.Saved, r.save(sign))

        assertEquals(json("""{"role":"manager","signedAtMs":$now,"signedByName":"Pat Lee","signedByUserId":"m1","signatureImageBase64":"bmV3"}"""), input("timesheetSignOffWriteFields"))
        // The bookings are compared with the sheet as the server has it now.
        val compared = input("signedTimesheetChangeForPeriod")
        assertEquals(loaded(sheet), compared["sheet"])
        assertEquals(listOf(JsonPrimitive(true), JsonPrimitive(true), JsonPrimitive(false), JsonPrimitive(false)), listOf("liveLoaded", "payLoaded", "selfSigned", "exportedAtStored").map(compared::get))
        // The signed copy: every line of the pay run, over the sheet with the signature on it.
        assertEquals(JsonPrimitive("counterSign"), input("timesheetSnapshotStep")["action"])
        assertEquals(JsonPrimitive(false), input("timesheetSnapshotStep")["bookingsReopened"])
        val snapshot = input("timesheetSignedSnapshot")
        assertEquals("the rule's own lines, whole", lines, snapshot["lines"])
        assertEquals(json("""{"userId":"m1","name":"Pat Lee"}"""), snapshot["approver"])
        assertEquals(json("""{"id":"u1","name":"Sam Jones"}"""), snapshot["person"])
        assertEquals(listOf(JsonPrimitive(now), JsonPrimitive(false), policy, JsonPrimitive(true)), listOf("approvedAtMs", "selfSigned", "policyState", "refreshSignedMoney").map(snapshot::get))
        assertEquals(JsonPrimitive("Pat Lee"), snapshot["sheet"]!!.jsonObject["managerSignedByName"])

        val asPlan = input("timesheetSavePlan")
        assertEquals(sheet, asPlan["stored"])
        assertEquals("the person's signature the page showed", JsonPrimitive(personSignedAt), asPlan["loaded"]!!.jsonObject["operativeSignedAt"])
        assertEquals(copy, asPlan["next"]!!.jsonObject["weeklyReportOverride"])
        assertEquals(
            listOf(JsonPrimitive("m1"), JsonPrimitive(true), JsonPrimitive(true), JsonPrimitive("u1"), JsonPrimitive(docId), list("""["u1","u1-old"]"""), JsonPrimitive(now), JsonPrimitive(false)),
            listOf("writerUserId", "writerIsReviewer", "subjectHasLineManager", "userId", "documentId", "ownerUserIds", "nowMs", "makingChanges").map(asPlan::get),
        )
        assertEquals(json("""{"startDayKey":"2026-11-16","endDayKey":"2026-11-30"}"""), asPlan["period"])

        val (written, fields) = r.sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(signature.keys + setOf("updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals(listOf("TIMESTAMP($now)", "TIMESTAMP($now)", "bmV3", "m1", "SERVER_TIME", "m1", "android"),
            listOf("managerSignedAt", "approvedAt", "managerSignatureImageBase64", "managerSignedByUserId", "updatedAt", "updatedBy", "updatedFrom").map(fields::get))
        assertEquals(listOf(told), r.told.sheets)
    }

    /**
     * RULEBOOK §8 (1.189.0): Sam's own company is another one and he signed at £250, before this company had a rate for him. The
     * copy stored with the counter-signature has his signed amount, `timesheetLinesAsSigned` of the sheet as it is now, while
     * what changed is asked of today's lines. Failed before: the copy held today's.
     */
    @Test fun theStoredCopyOfSomebodyOfAnotherCompanyHasWhatTheySigned() = runTest {
        val signedAt = list("""[{"id":"op-b9-normal","amount":250}]""")
        val rules = answers("timesheetLinesAsSigned" to signedAt)
        assertEquals(ManagerSaveOutcome.Saved, rig(rules).save(sign, request(inputs = inputs.copy(otherCompanyPerson = true))))
        assertEquals(JsonPrimitive(true), input("timesheetPayrollLines")["otherCompanyPerson"])
        assertEquals(JsonPrimitive(true), input("signedTimesheetChangeForPeriod")["otherCompanyPerson"])
        for (call in asked.getValue("timesheetLinesAsSigned")) assertEquals("today's lines", lines, call[0].jsonObject["lines"])
        assertEquals(signedAt, input("timesheetSignedSnapshot")["lines"])

        assertEquals("somebody of this company: never asked", ManagerSaveOutcome.Saved, rig(rules).save(sign))
        assertFalse("timesheetLinesAsSigned" in asked)
        assertEquals(lines, input("timesheetSignedSnapshot")["lines"])

        val silent = rig(answers() - "timesheetLinesAsSigned")
        assertEquals("no rule, no signature", ManagerSaveOutcome.RulesUnavailable, silent.save(sign, request(inputs = inputs.copy(otherCompanyPerson = true))))
        silent.nothingHappened()
    }

    private val everyAction = listOf(
        sign, ManagerAction.ApproveLine("op-b9-normal"), approve, ManagerAction.Decide(TimesheetAmountEditLists.PRICE_WORK, "p1", TimesheetEntryDecisions.DECLINED), ManagerAction.Amount(expenses, "e1", "10"),
    )

    /** What another device stored since the page was drawn: Sam's new expense, another amount on the first one, a note. */
    private val changedSince = JsonObject(sheet + mapOf(
        "managerNote" to JsonPrimitive("Late on Monday"),
        "expenseEntries" to list("""[{"id":"e1","amount":99,"managerDecision":"pending","managerRevisedAmount":null},{"id":"e2","amount":40,"managerDecision":"pending","managerRevisedAmount":null}]"""),
    ))

    /**
     * RULEBOOK §8 1.171.0 (known issues #641 (5), #152 (9)): the change is made on the sheet as the page showed it, and the plan
     * is given that one beside the stored one. Failed before: every action but the signature was made on, and compared with,
     * the sheet as just read, so the rule could not tell what the reviewer had not seen.
     */
    @Test fun theSheetOnThePageIsWhatTheSaveIsComparedWith() = runTest {
        val page = loaded(sheet)
        for (action in everyAction) {
            val r = rig(stored = changedSince)
            assertEquals("$action", ManagerSaveOutcome.Saved, r.save(action, request(shown = page)))
            val asPlan = input("timesheetSavePlan")
            assertEquals("$action", changedSince, asPlan["stored"])
            assertEquals("$action", page, asPlan["loaded"])
            val next = asPlan["next"]!!.jsonObject
            if (action is ManagerAction.Amount) assertEquals("$action", page, input("timesheetReviewAmountEdit")["sheet"])
            else {
                assertFalse("$action: the plan puts back what the page never had", "managerNote" in next)
                assertEquals("$action", listOf(JsonPrimitive(12.5)), next["expenseEntries"]!!.jsonArray.map { it.jsonObject["amount"] })
            }
            assertEquals("$action: what may be done is asked of the sheet as it is now", loaded(changedSince), input("signedTimesheetChangeForPeriod")["sheet"])
        }
    }

    /** `timesheetSavePlan` refuses what would pay for something unseen: its words, nothing written, nobody told. */
    @Test fun aRefusalFromTheRulesIsShownAndNothingIsWritten() = runTest {
        val words = "This timesheet changed after you opened it, so nothing was saved."
        for (action in everyAction) {
            val r = rig(answers("timesheetSavePlan" to plan("{}", action = "refused", refusal = "\"$words\"")), stored = changedSince)
            assertEquals("$action", ManagerSaveOutcome.Changed(words), r.save(action, request()))
            r.nothingHappened()
        }
        // A refusal without its words is no answer.
        val silent = rig(answers("timesheetSavePlan" to plan("{}", action = "refused")))
        assertEquals(ManagerSaveOutcome.RulesUnavailable, silent.save(approve))
        silent.nothingHappened()
    }

    /** The decision was saved but its answer was lost, and Firestore ran the transaction again: the plan finds it there, and it is this press's own. */
    @Test fun aDecisionWhoseReplyWasLostIsSaved() = runTest {
        var runs = 0
        val r = rig(answers() + ("timesheetSavePlan" to { _: JsonArray -> if (++runs == 1) reviewPlan else plan("{}", action = "none") }), through = { s ->
            object : WriteSink by s {
                override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = s.runTransaction(body) { s.runTransaction(body, onComplete) }
            }
        })
        assertEquals("the page has this to show", ManagerSaveOutcome.Saved, r.save(approve))
        assertEquals("written once", 2 to 1, r.sink.transactionRuns to r.sink.committedUpdates.size)
    }

    @Test fun nothingIsSignedOffWhileSomethingWaitsForADecision() = runTest {
        for (waiting in listOf("timesheetTotals" to json("""{"pendingEntries":1}"""), "timesheetLateExtrasSummary" to json("""{"pending":2}"""))) {
            val r = rig(answers(waiting))
            assertEquals(waiting.first, ManagerSaveOutcome.DecisionsPending, r.save(sign))
            r.nothingHappened()
        }
        assertEquals("the stored sheet is what is asked about", sheet, asked.getValue("timesheetLateExtrasSummary").last()[0])
    }

    /** The person signed again after the page was drawn: the plan says so, in the rulebook's words. */
    @Test fun aSignOffBesideANewerSignatureIsRefused() = runTest {
        val newer = JsonObject(sheet + ("operativeSignedAt" to JsonPrimitive("2026-12-02T09:00:00.000Z")))
        val r = rig(answers("timesheetSavePlan" to plan("{}", action = "refused", refusal = "\"Sam signed again.\"")), stored = newer)
        assertEquals(ManagerSaveOutcome.Changed("Sam signed again."), r.save(sign, request()))
        val asPlan = input("timesheetSavePlan")
        assertEquals(newer, asPlan["stored"])
        assertEquals("both signatures are given to the rule", JsonPrimitive(personSignedAt), asPlan["loaded"]!!.jsonObject["operativeSignedAt"])
        r.nothingHappened()
    }

    @Test fun whatTheSheetNoLongerAllowsWritesNothing() = runTest {
        val unsigned = JsonObject(sheet - "operativeSignedAt")
        val exported = JsonObject(signedOff + ("exportedAt" to JsonPrimitive(1)))
        for (stored in listOf(unsigned, signedOff, exported)) for (action in listOf(sign, approve, ManagerAction.ApproveLine("op-b9-normal"), ManagerAction.Amount(expenses, "e1", "10"))) {
            val r = rig(stored = stored)
            assertEquals("$action", ManagerSaveOutcome.NotNow, r.save(action))
            r.nothingHappened()
        }
        // The bookings changed since the person signed: theirs to sign first.
        val change = json("""{"reopened":true,"waitingFor":"person","bookingsChanged":true}""")
        for (stored in listOf(sheet, signedOff)) {
            val r = rig(answers("signedTimesheetChangeForPeriod" to change), stored = stored)
            assertEquals(ManagerSaveOutcome.NotNow, r.save(sign))
            assertEquals(ManagerSaveOutcome.NotNow, r.save(ManagerAction.Decide(late, "l1", TimesheetEntryDecisions.APPROVED)))
            r.nothingHappened()
        }
        // Only late extras wait: there is no second signature.
        val lateOnly = rig(answers("signedTimesheetChangeForPeriod" to json("""{"reopened":true,"waitingFor":"lineManager","bookingsChanged":false,"signedEntriesChanged":false}""")), stored = signedOff)
        assertEquals(ManagerSaveOutcome.NotNow, lateOnly.save(sign))
        lateOnly.nothingHappened()
    }

    @Test fun aSheetReopenedByItsPayIsSignedAgainFromTheLiveBookings() = runTest {
        val change = json("""{"reopened":true,"waitingFor":"lineManager","bookingsChanged":true,"signedEntriesChanged":false,"payChangedBookingIds":["b9"]}""")
        val r = rig(answers("signedTimesheetChangeForPeriod" to change), stored = signedOff)
        assertEquals(ManagerSaveOutcome.Saved, r.save(sign))
        assertEquals(JsonPrimitive(true), input("timesheetSnapshotStep")["bookingsReopened"])
        assertEquals(listOf(told.copy(payChanged = true)), r.told.sheets)
        // The person is told the line manager changed it first, however it was changed.
        val changed = rig(answers("timesheetSheetChangedByReviewer" to JsonPrimitive(true)))
        changed.save(sign)
        assertEquals(listOf(told.copy(changedByReviewer = true)), changed.told.sheets)
        val entries = rig(answers("signedTimesheetChangeForPeriod" to json("""{"reopened":true,"waitingFor":"lineManager","bookingsChanged":false,"signedEntriesChanged":true}""")), stored = signedOff)
        entries.save(sign)
        assertEquals(listOf(told.copy(changedByReviewer = true)), entries.told.sheets)
    }

    /** Signed off before the bookings loaded: the signed copy has its money and no labour lines. */
    private val frozen = JsonObject(signedOff + ("weeklyReportOverride" to json("""{"lines":[],"priceWork":[],"expenses":[{"id":"e1","amount":12.5}]}""")))
    private val rebuiltPlan = plan("""{"weeklyReportOverride":$copy}""")
    private val rebuilding = answers("timesheetSnapshotStep" to json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":false}"""), "timesheetSavePlan" to rebuiltPlan)

    /** Known issue #885 (RULEBOOK §8 1.43.0; web `TimesheetPeriodPage`, iOS `OperativeTimesheetReviewView`, once per visit). */
    @Test fun aSignedCopyWithoutItsLabourIsBuiltAgainFromTheBookings() = runTest {
        val r = rig(rebuilding, stored = frozen)
        // The page is a little older than the sheet: nobody decides anything here, so the copy is of what is stored.
        assertEquals(ManagerSaveOutcome.Saved, r.save(ManagerAction.RebuildSignedCopy, request(shown = loaded(sheet))))
        val (about, live) = asked.getValue("timesheetSnapshotNeedsRebuild").single()
        assertEquals(frozen["weeklyReportOverride"], about.jsonObject["weeklyReportOverride"])
        assertEquals(list("""[{"live":"op-b9-normal"}]"""), live)
        assertEquals("no signature", JsonPrimitive("save"), input("timesheetSnapshotStep")["action"])
        val snapshot = input("timesheetSignedSnapshot")
        assertEquals("the rule's own lines, whole", lines, snapshot["lines"])
        assertEquals(loaded(frozen), snapshot["sheet"])
        val asPlan = input("timesheetSavePlan")
        assertEquals(listOf(frozen, loaded(frozen), JsonObject(loaded(frozen) + ("weeklyReportOverride" to copy))), listOf("stored", "loaded", "next").map(asPlan::get))
        assertEquals(setOf("weeklyReportOverride", "updatedAt", "updatedBy", "updatedFrom"), r.sink.committedUpdates.single().second.keys)
        assertTrue("nobody signed anything", r.told.sheets.isEmpty())
    }

    @Test fun aSignedCopyThatNeedsNothingIsLeftAlone() = runTest {
        val exported = JsonObject(frozen + mapOf("exportedAt" to JsonPrimitive(1), "exportedAtMs" to JsonPrimitive(1)))
        // Built by another device since the page was drawn; exported since; no signed copy at all.
        for (stored in listOf(signedOff, exported, sheet)) {
            val r = rig(rebuilding, stored = stored)
            assertEquals(ManagerSaveOutcome.AlreadySaved, r.save(ManagerAction.RebuildSignedCopy))
            assertFalse("timesheetSavePlan" in asked)
            r.nothingHappened()
        }
        val notTheirs = rig(rebuilding, stored = frozen)
        assertEquals(ManagerSaveOutcome.NotNow, notTheirs.save(ManagerAction.RebuildSignedCopy, request(who = SheetReviewer(reviewer = false, subjectSelfSigned = false))))
        notTheirs.nothingHappened()
        for (rule in listOf("timesheetSnapshotNeedsRebuild", "timesheetSignedLiveLines", "timesheetSnapshotStep", "timesheetSignedSnapshot", "timesheetSavePlan")) {
            val silent = rig(rebuilding - rule, stored = frozen)
            assertEquals(rule, ManagerSaveOutcome.RulesUnavailable, silent.save(ManagerAction.RebuildSignedCopy))
            silent.nothingHappened()
        }
    }

    /** The server saved the signature but its answer was lost, and Firestore ran the transaction again on the signed sheet. */
    @Test fun aSignOffWhoseReplyWasLostIsSavedAndToldOnce() = runTest {
        fun lost(time: String, drawing: String): Rig {
            val r = rig(through = { s ->
                object : WriteSink by s {
                    override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = s.runTransaction(body) { s.runTransaction(body, onComplete) }
                }
            })
            // As Firestore gives a stored Timestamp back.
            r.sink.beforeTransaction = { run ->
                if (run == 2) r.sink.docs[path] = JsonObject(sheet + mapOf("managerSignedAt" to json(time), "managerSignatureImageBase64" to JsonPrimitive(drawing)))
            }
            return r
        }
        val ours = lost("""{"seconds":1796120130,"nanoseconds":125000000}""", "bmV3")
        assertEquals(ManagerSaveOutcome.Saved, ours.save(sign))
        assertEquals(2, ours.sink.transactionRuns)
        assertEquals("written once", 1, ours.sink.committedUpdates.size)
        assertEquals(listOf(told), ours.told.sheets)
        // Somebody else's signature on the same sheet is not this press's own.
        for ((time, drawing) in listOf("""{"seconds":1796120130,"nanoseconds":125000000}""" to "b3RoZXI=", """{"seconds":1796120130,"nanoseconds":126000000}""" to "bmV3")) {
            val theirs = lost(time, drawing)
            assertEquals(ManagerSaveOutcome.NotNow, theirs.save(sign))
            assertTrue(theirs.told.sheets.isEmpty())
        }
    }

    @Test fun aLabourLineIsApprovedAsItIs() = runTest {
        val reviewed = JsonObject(sheet + ("payrollLineReviews" to json("""{"other":{"decision":"declined","revisedAmount":null}}""")))
        val r = rig(stored = reviewed)
        assertEquals(ManagerSaveOutcome.Saved, r.save(ManagerAction.ApproveLine("op-b9-normal")))
        assertEquals(lines[0], input("timesheetLabourLineReviewActions")["line"])
        val next = input("timesheetSavePlan")["next"]!!.jsonObject
        assertEquals(json("""{"other":{"decision":"declined","revisedAmount":null},"op-b9-normal":{"decision":"approved","revisedAmount":null}}"""), next["payrollLineReviews"])
        assertFalse("no signature with it", "managerSignedAt" in next)
        assertTrue("nobody is told of a decision", r.told.sheets.isEmpty())
        // A line that has gone, or one the rule offers no tick on (a PAYE day, leave).
        assertEquals(ManagerSaveOutcome.NotNow, rig().save(ManagerAction.ApproveLine("op-gone")))
        val none = rig(answers("timesheetLabourLineReviewActions" to json("""{"approve":false,"removeBooking":false,"editBooking":false}""")))
        assertEquals(ManagerSaveOutcome.NotNow, none.save(ManagerAction.ApproveLine("op-b9-normal")))
        none.nothingHappened()
    }

    @Test fun anEntryIsDecidedAndNothingElseIsChanged() = runTest {
        val r = rig()
        assertEquals(ManagerSaveOutcome.Saved, r.save(approve))
        val asPlan = input("timesheetSavePlan")
        assertEquals("the sheet as it is, and one decision", JsonObject(loaded(sheet) + ("expenseEntries" to
            list("""[{"id":"e1","amount":12.5,"managerDecision":"approved","managerRevisedAmount":null}]"""))), asPlan["next"])
        assertEquals(loaded(sheet), asPlan["loaded"])
        assertEquals(JsonPrimitive(true), asPlan["writerIsReviewer"])
        assertEquals("save", (input("timesheetSnapshotStep")["action"] as JsonPrimitive).content)
        assertEquals(setOf("extraEntryReviews.e1", "updatedAt", "updatedBy", "updatedFrom"), r.sink.committedUpdates.single().second.keys)
        assertEquals(ManagerSaveOutcome.Saved, rig().save(ManagerAction.Decide(TimesheetAmountEditLists.PRICE_WORK, "p1", TimesheetEntryDecisions.DECLINED)))
        assertEquals(JsonPrimitive("declined"), input("timesheetSavePlan")["next"]!!.jsonObject["priceWorkEntries"]!!.jsonArray[0].jsonObject["managerDecision"])
        // Deleted meanwhile.
        assertEquals(ManagerSaveOutcome.Gone("This was deleted on another device."), rig().save(ManagerAction.Decide(expenses, "e2", TimesheetEntryDecisions.APPROVED)))
        // Already decided that way: nothing to write, and the page has nothing new to wait for.
        val same = rig(answers("timesheetSavePlan" to plan("{}", action = "none")))
        assertEquals(ManagerSaveOutcome.AlreadySaved, same.save(approve))
        same.nothingHappened()
    }

    @Test fun anAmountGoesThroughTheRulesOwnEdit() = runTest {
        val r = rig()
        assertEquals(ManagerSaveOutcome.Saved, r.save(ManagerAction.Amount(expenses, "e1", "10")))
        val edit = input("timesheetReviewAmountEdit")
        assertEquals(loaded(sheet), edit["sheet"])
        assertEquals(JsonPrimitive(10.0), edit["newAmount"])
        assertEquals("what the rule gives back is saved", setOf("marked"), input("timesheetSavePlan")["next"]!!.jsonObject.keys)
        val refused = rig(answers("timesheetReviewAmountEdit" to json("""{"sheet":null,"refusal":"invalidAmount","message":"Enter an amount."}""")))
        assertEquals(ManagerSaveOutcome.Refused("Enter an amount."), refused.save(ManagerAction.Amount(expenses, "e1", "5")))
        refused.nothingHappened()
    }

    /** The box is read before the sheet is (1.190.0, point 6): "£1,250" is 1,250, an empty box or an unclear text is refused in the rule's words. */
    @Test fun aTypedAmountIsReadByTheRulebookBeforeTheSheetIs() = runTest {
        assertEquals(ManagerSaveOutcome.Saved, rig().save(ManagerAction.Amount(expenses, "e1", "£1,250")))
        assertEquals(JsonPrimitive(1250.0), input("timesheetReviewAmountEdit")["newAmount"])
        for ((rules, typed, outcome) in listOf(
            Triple(answers(), "1,25", ManagerSaveOutcome.Refused(TYPED_MONEY_UNCLEAR)),
            Triple(answers(), "", ManagerSaveOutcome.Refused(AMOUNT_NEEDED)),
            Triple(answers() - "timesheetReviewAmountTyped", "10", ManagerSaveOutcome.RulesUnavailable),
        )) {
            val r = rig(rules)
            assertEquals(outcome, r.save(ManagerAction.Amount(expenses, "e1", typed)))
            assertEquals(0, r.sink.transactionRuns)
            r.nothingHappened()
        }
    }

    /** Rulebook 1.190.0 (point 41): what the plan could not keep is held for the page, given to the next save, and gone with that one's answer. */
    @Test fun whatASaveCouldNotKeepIsGivenToTheNextSave() = runTest {
        val left = list("""[{"kind":"expense","title":"Parking","what":"decision"}]""")
        val plans = ArrayDeque(listOf(JsonObject(reviewPlan + ("notSaved" to left)), plan("{}", action = "none")))
        val r = rig(answers("timesheetNotSavedMessage" to JsonPrimitive("Not saved: your decision on “Parking”.")) + mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetSavePlan" to { a -> asked.getOrPut("timesheetSavePlan") { mutableListOf() } += a; plans.removeFirst() },
        ))
        assertEquals(ManagerSaveOutcome.Saved, r.save(approve))
        assertEquals("nothing was shown", null, input("timesheetSavePlan")["notSavedShown"])
        assertEquals("Not saved: your decision on “Parking”.", r.notSaved.notice(session, docId).first()?.message)
        assertTrue("so it is not told as saved", r.notSaved.lastSaveLost(session, docId))
        assertEquals(ManagerSaveOutcome.AlreadySaved, r.save(approve))
        assertEquals(left, input("timesheetSavePlan")["notSavedShown"])
        assertEquals(null, r.notSaved.notice(session, docId).first())
    }

    /** RULEBOOK §8 1.76.0, 1.90.0: ✕ and ⚙ on a signed-off entry once the reviewer pressed Make changes; ✓ and signing stay shut. */
    @Test fun makingChangesOpensASignedOffEntryForCrossAndCog() = runTest {
        val signOff = "2026-11-30T00:53:20.000Z"
        val read = "timesheetLoadedSheet" to { a: JsonArray -> JsonObject(loaded(a[0].jsonObject) + ("managerSignedAt" to JsonPrimitive(signOff))) }
        val rules = answers("timesheetMakeChangesAction" to JsonPrimitive("reopenReview")) + read
        val making = request(shown = loaded(signedOff)).copy(makingChangesOn = signOff)
        for (action in listOf(ManagerAction.Decide(expenses, "e1", TimesheetEntryDecisions.DECLINED), ManagerAction.Amount(expenses, "e1", "10"))) {
            val r = rig(rules, stored = signedOff)
            assertEquals(ManagerSaveOutcome.Saved, r.save(action, making))
            assertEquals("the rule records what it was, for Cancel changes", JsonPrimitive(true), input("timesheetSavePlan")["makingChanges"])
            assertTrue(r.told.sheets.isEmpty())
        }
        for (action in listOf(approve, sign, ManagerAction.ApproveLine("op-b9-normal"))) {
            val r = rig(rules, stored = signedOff)
            assertEquals("$action", ManagerSaveOutcome.NotNow, r.save(action, making))
            r.nothingHappened()
        }
        // Not pressed, pressed on an earlier sign-off, or the sheet no longer offers it (exported meanwhile).
        val earlier = request(shown = loaded(signedOff)).copy(makingChangesOn = "2026-11-29T00:53:20.000Z")
        for ((r, request) in listOf(rig(rules, stored = signedOff) to request(), rig(rules, stored = signedOff) to earlier, rig(answers() + read, stored = signedOff) to making)) {
            assertEquals(ManagerSaveOutcome.NotNow, r.save(ManagerAction.Decide(expenses, "e1", TimesheetEntryDecisions.DECLINED), request))
            r.nothingHappened()
        }
    }

    /** RULEBOOK §8 1.167.0: nobody counter-signs a self-signed sheet, so what its person changed after a decline is decided here. */
    @Test fun aDeclinedEntryItsOwnerChangedIsDecidedOnASelfSignedSheet() = runTest {
        val waiting = JsonObject(sheet + ("expenseEntries" to list("""[{"id":"e1","amount":12.5,"managerDecision":"pending","managerRevisedAmount":0}]""")))
        val own = request(who = SheetReviewer(reviewer = true, subjectSelfSigned = true), shown = loaded(waiting))
        assertEquals(ManagerSaveOutcome.Saved, rig(stored = waiting).save(approve, own))
        for (stored in listOf(sheet, JsonObject(waiting + ("exportedAt" to JsonPrimitive(1))))) {
            val r = rig(stored = stored)
            assertEquals(ManagerSaveOutcome.NotNow, r.save(approve, own))
            r.nothingHappened()
        }
    }

    /** RULEBOOK §8 1.54.0: a late extra is decided on the signed-off sheet by itself, and the signed copy follows it. */
    @Test fun aLateExtraIsDecidedOnTheSignedOffSheet() = runTest {
        val rebuilt = json("""{"lines":[{"id":"old"}],"expenses":[{"id":"l1"}]}""")
        val rules = answers("timesheetSignedSnapshot" to JsonObject(mapOf("unchanged" to JsonPrimitive(false), "signedCopy" to rebuilt)))
        for (action in listOf(ManagerAction.Decide(late, "l1", TimesheetEntryDecisions.APPROVED), ManagerAction.Amount(late, "l1", "5"))) {
            val r = rig(rules, stored = signedOff)
            assertEquals(ManagerSaveOutcome.Saved, r.save(action))
            assertEquals(rebuilt, input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
            assertEquals("no signature: no lines are collected", JsonArray(emptyList()), input("timesheetSignedSnapshot")["lines"])
            assertTrue(r.told.sheets.isEmpty())
        }
        assertEquals("an ignored one is not theirs to decide", ManagerSaveOutcome.NotNow, rig(rules, stored = signedOff).save(ManagerAction.Decide(late, "l2", TimesheetEntryDecisions.APPROVED)))
        assertEquals("before the sign-off there are none", ManagerSaveOutcome.NotNow, rig(rules).save(ManagerAction.Decide(late, "l1", TimesheetEntryDecisions.APPROVED)))
    }

    @Test fun theSignedCopyIsKeptOrClearedAsTheRuleSays() = runTest {
        val action = ManagerAction.Decide(late, "l1", TimesheetEntryDecisions.DECLINED)
        val kept = rig(answers("timesheetSignedSnapshot" to json("""{"unchanged":true,"signedCopy":{"lines":[]}}""")), stored = signedOff)
        assertEquals(ManagerSaveOutcome.Saved, kept.save(action))
        assertEquals(signedOff["weeklyReportOverride"], input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
        val cleared = rig(stored = signedOff)
        assertEquals(ManagerSaveOutcome.Saved, cleared.save(action))
        assertEquals(JsonNull, input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
        // A sign-off with no signed copy is never saved.
        val none = rig(answers("timesheetSignedSnapshot" to JsonNull))
        assertEquals(ManagerSaveOutcome.RulesUnavailable, none.save(sign))
        none.nothingHappened()
    }

    @Test fun nothingIsSavedUntilEveryInputHasLoaded() = runTest {
        val loading = rig(answers("timesheetSnapshotReady" to json("""{"ready":false,"failed":false,"message":"Loading bookings…"}""")))
        assertEquals(ManagerSaveOutcome.NotLoaded("Loading bookings…"), loading.save(approve, request(inputs.copy(bookingsFromServer = false))))
        assertEquals("the phone's copy is not the server's", JsonPrimitive(false), input("timesheetSnapshotReady")["bookingsLoaded"])
        val people = rig()
        assertEquals(ManagerSaveOutcome.NotLoaded("Loading pay settings…"), people.save(sign, request(inputs.copy(roster = emptyList()))))
        val failed = rig(answers("timesheetPayrollLines" to json("""{"lines":[],"calculationFailed":true}""")))
        assertEquals(ManagerSaveOutcome.Refused("The lines could not be worked out."), failed.save(sign))
        for (r in listOf(loading, people, failed)) assertEquals(0, r.sink.transactionRuns)
    }

    @Test fun onlyAReviewerSavesAndNeverOnASelfSignedPersonsSheet() = runTest {
        for (who in listOf(SheetReviewer(reviewer = false, subjectSelfSigned = false), SheetReviewer(reviewer = true, subjectSelfSigned = true))) {
            for (action in listOf(sign, approve, ManagerAction.ApproveLine("op-b9-normal"))) {
                val r = rig()
                assertEquals(ManagerSaveOutcome.NotNow, r.save(action, request(who = who)))
                r.nothingHappened()
            }
        }
        assertEquals("no drawing", ManagerSaveOutcome.NotNow, rig().save(ManagerAction.SignOff(" ")))
        assertEquals("somebody else's bookings", ManagerSaveOutcome.NotNow, rig().save(sign, request(inputs.copy(person = pat))))
        assertEquals(ManagerSaveOutcome.Gone("This was deleted on another device."), rig(stored = null).save(sign))
    }

    @Test fun anyRuleWithoutAnAnswerSavesNothing() = runTest {
        val needed = listOf(
            "offlineAvailability", "timesheetSnapshotReady", "parsePayrollTimePolicyState", "timesheetPayrollLines", "personSignatureName", "timesheetDocumentSubjectId",
            "timesheetLoadedSheet", "signedTimesheetChangeForPeriod", "signedTimesheetActions", "parseTimesheetStatusFields", "isTimesheetExported", "isTimesheetManagerSigned",
            "isTimesheetFullySigned", "timesheetLineReviewActionsAllowed", "timesheetTotals", "timesheetLateExtrasSummary", "timesheetSignOffWriteFields", "timesheetLineManagerSigned",
            "timesheetSnapshotStep", "timesheetSignedSnapshot", "timesheetSheetChangedByReviewer", "timesheetSavePlan",
        )
        for (rule in needed) {
            val r = rig(answers() - rule)
            assertEquals(rule, ManagerSaveOutcome.RulesUnavailable, r.save(sign))
            r.nothingHappened()
        }
        // An answer of the wrong shape is no answer; a plan that writes nothing, or makes a new sheet, is not a signature.
        for (rules in listOf("timesheetSignedSnapshot", "timesheetSnapshotStep", "timesheetSavePlan", "signedTimesheetActions").map { it to JsonPrimitive("?") } +
            listOf("none", "create").map { "timesheetSavePlan" to JsonObject(signPlan + ("action" to JsonPrimitive(it))) }) {
            val r = rig(answers(rules))
            assertEquals("$rules", ManagerSaveOutcome.RulesUnavailable, r.save(sign))
            r.nothingHappened()
        }
    }

    @Test fun onlineOnly() = runTest {
        val offline = ManagerSaveOutcome.Offline("Connect to the internet to change this")
        val r = rig(online = false)
        assertEquals(offline, r.save(sign))
        assertEquals(0, r.sink.transactionRuns)
        // The signal went before the sheet could be read: nothing was sent.
        val lost = rig(through = { sink ->
            object : WriteSink by sink {
                override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(Refusal("unavailable"))
            }
        })
        assertEquals(offline, lost.save(sign))
        val refused = rig()
        refused.sink.transactionErrors.addLast(Refusal("permission-denied"))
        assertEquals(ManagerSaveOutcome.Failed("Could not save the timesheet. The server refused it."), refused.save(sign))
        refused.nothingHappened()
        // Sent, and no answer: it may be saved, so nobody is told and the outcome never says it was not.
        val unanswered = rig()
        unanswered.sink.transactionErrors.addLast(Refusal("deadline-exceeded"))
        assertEquals(ManagerSaveOutcome.Unconfirmed, unanswered.save(sign))
        assertTrue(unanswered.told.sheets.isEmpty())
    }

    @Test fun leavingWhileItSavesLosesNeitherTheSaveNorTheNoticeAndASecondPressDoesNothing() = runTest {
        val r = rig()
        r.sink.holdTransactions = true
        val page = launch { r.save(sign) }
        runCurrent()
        assertEquals(ManagerSaveOutcome.Busy, r.save(sign))
        page.cancel()
        runCurrent()
        r.sink.heldTransaction!!.invoke()
        assertEquals(1, r.sink.committedUpdates.size)
        assertEquals(1, r.told.sheets.size)
        // Once it is done a new press is asked about again.
        r.sink.holdTransactions = false
        assertEquals(ManagerSaveOutcome.NotNow, r.save(ManagerAction.SignOff("b3RoZXI=")))
    }
}
