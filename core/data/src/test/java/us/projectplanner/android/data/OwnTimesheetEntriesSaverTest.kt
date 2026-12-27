package us.projectplanner.android.data

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.text

/**
 * Adding, changing and deleting price work, expenses and late extras on your own timesheet (A65,
 * [OwnTimesheetEntriesSaver]) with canned rulebook answers: each rule answers with a marked stand-in, so each test sees
 * what was passed on and that what came back is what is saved. The real answers are tested on the emulator
 * (`TimesheetOwnerEntriesRulesTest`, `OwnTimesheetEntriesRulesEmulatorTest`).
 */
class OwnTimesheetEntriesSaverTest {
    private val docId = "timesheet_u1_1794787200"
    private val path = "organizations/org1/settings/$docId"
    private val now = 1796120130125L
    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", json("""{"id":"u1"}"""), JsonObject(emptyMap()))
    private val request = OwnEntriesRequest(docId, "u1", listOf("u1", "u1-old"), "2026-11-16", "2026-11-30", selfSigned = false, shown = null)
    private val priceWork = OwnEntryRef("priceWork", "P1")
    private val expense = OwnEntryRef("expense", "E1")
    private val late = OwnEntryRef("expense", "L1", late = true)
    private val input = OwnEntryInput("Skirting", "Plot 4", "J-1", "120.50", "2026-11-18", endDateKey = "2026-11-19", agreedManagerName = "Pat")

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val asked = mutableMapOf<String, JsonArray>()
    private val calls = mutableListOf<String>()
    private var uploads = 0

    private fun answers(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> {
        val yes = json("""{"allowed":true,"message":null}""")
        val stand = mapOf<String, (JsonArray) -> JsonElement>(
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "EDIT_OF_MISSING_DOCUMENT_MESSAGE" to { _ -> JsonPrimitive("This was deleted on another device.") },
            "TIMESHEET_SIGNATURE_REMOVED_MESSAGE" to { _ -> JsonPrimitive("Your signature was removed.") },
            "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
            "detectUploadContentType" to { _ -> JsonPrimitive("image/jpeg") },
            "uploadAllowed" to { _ -> json("""{"allowed":true,"contentType":"image/jpeg"}""") },
            "uploadFileExtension" to { _ -> JsonPrimitive("jpg") },
            "payeClaimEvidencePath" to { _ -> JsonPrimitive("organizations/org1/payeClaims/u1/u1_${++uploads}.jpg") },
            "payeClaimEvidenceWriteFields" to { a -> a[0] },
            "payeClaimEvidenceToDelete" to { a -> JsonArray(a[0].jsonArray.map { it.jsonObject["path"]!! }) },
            "timesheetEntryDraft" to { a -> JsonObject(mapOf(
                "entry" to JsonObject(mapOf("id" to a[0].jsonObject["id"]!!, "from" to JsonPrimitive("the draft rule"), "evidence" to a[0].jsonObject["evidence"]!!)),
                "error" to JsonNull, "errors" to noErrors,
            )) },
            "timesheetDocumentSubjectId" to { _ -> JsonPrimitive("u1") },
            "timesheetLoadedSheet" to { a -> JsonObject(mapOf("exportedAtStored" to JsonPrimitive(false)) + a[0].jsonObject) },
            "timesheetOwnerCanAddExtras" to { _ -> yes },
            "timesheetOwnerCanAddLateExtras" to { _ -> yes },
            "canEditTimesheetEntry" to { _ -> yes },
            "timesheetOwnerEntriesNext" to { a ->
                JsonObject(mapOf("sheet" to JsonObject(a[0].jsonObject["sheet"]!!.jsonObject + ("decidedBy" to JsonPrimitive("the entries rule"))), "signatureRemoved" to JsonPrimitive(false)))
            },
            "timesheetSavePlan" to { a -> plan(a[0].jsonObject) },
            "timesheetEntryEvidenceToDelete" to { a ->
                fun paths(name: String) = listOf("priceWorkEntries", "expenseEntries")
                    .flatMap { (a[0].jsonObject[name]!!.jsonObject[it] as? JsonArray).orEmpty() }
                    .flatMap { (it.jsonObject["evidence"] as? JsonArray).orEmpty() }
                JsonArray((paths("before") - paths("after").toSet()).map { it.jsonObject["path"]!! })
            },
        ) + changes.toMap().mapValues { (_, answer) -> { _: JsonArray -> answer } }
        return cannedWriteRules + stand.mapValues { (name, answer) -> { a: JsonArray -> asked[name] = a; calls += name; answer(a) } }
    }

    private val noErrors = json("""{"jobNumber":null,"amount":null,"date":null,"endDate":null,"evidence":null}""")

    /** As the plan rule: every changed field of `next`, nothing when nothing changed. */
    private fun plan(input: JsonObject): JsonObject {
        val stored = input["stored"] as? JsonObject
        val next = input["next"]!!.jsonObject
        val changed = JsonObject(next.filter { (k, v) -> k != "exportedAtStored" && stored?.get(k) != v })
        val action = if (stored == null) "create" else if (changed.isEmpty()) "none" else "update"
        return JsonObject(mapOf(
            "action" to JsonPrimitive(action), "update" to changed, "deleteKeys" to JsonArray(emptyList()), "timestampFields" to JsonArray(emptyList()),
            "serverTimestampFields" to JsonArray(listOf(JsonPrimitive("updatedAt"))), "withWriteMetadata" to JsonPrimitive(true), "refusal" to JsonNull,
            "signatureRemoved" to (input["next"]!!.jsonObject["gone"] ?: JsonPrimitive(false)), "entryReviews" to JsonNull,
        ))
    }

    private class Store : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var failPut = false
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun put(path: String, file: File, contentType: String) {
            if (failPut) throw IllegalStateException("Storage refused")
            puts += path
            hold?.await()
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    /** The server saves the first commit, its answer is lost, and the transaction runs again, as Firestore does. */
    private class LostReply(private val sink: FakeSink) : WriteSink by sink {
        val later = ArrayDeque<Throwable?>()
        /** Runs between the two (another device). */
        var between: () -> Unit = {}
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = sink.runTransaction(body) { first ->
            if (first != null) onComplete(first) else {
                between()
                later.removeFirstOrNull()?.let(sink.transactionErrors::addLast)
                sink.runTransaction(body, onComplete)
            }
        }
    }

    private class Rig(val saver: OwnTimesheetEntriesSaver, val sink: FakeSink, val store: Store, val notSaved: TimesheetNotSaved, val told: List<ChangedTimesheetEntries>) {
        fun nothingWritten() {
            assertTrue(sink.committed.all { it.isEmpty() })
            assertTrue(sink.committedUpdates.isEmpty())
        }
    }

    private fun rig(
        rules: Map<String, (JsonArray) -> JsonElement> = answers(), stored: JsonObject? = null, online: Boolean = true, through: (FakeSink) -> WriteSink = { it },
    ): Rig {
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val store = Store()
        val writer = FirestoreWriter(engine, through(sink), PendingWrites(), waitMillis = 1_000)
        val uploader = StorageUploader(engine, store, Dispatchers.Unconfined)
        val notSaved = TimesheetNotSaved(engine)
        val told = mutableListOf<ChangedTimesheetEntries>()
        val saver = OwnTimesheetEntriesSaver(
            engine, writer, uploader, OfflineGate(engine), MutableStateFlow(online), CoroutineScope(Dispatchers.Unconfined), nowMs = { now },
            notSaved = notSaved, declined = { _, change -> told += change },
        )
        return Rig(saver, sink, store, notSaved, told)
    }

    private fun photo() = PendingClaimEvidence(
        UploadSource(File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }, "camera.jpg", null, photo = false), "Photo 1", "photo",
    )

    /** `timesheetLoadedSheet` of [stored], as [answers] gives it. */
    private fun loaded(stored: JsonObject) = JsonObject(mapOf("exportedAtStored" to JsonPrimitive(false)) + stored)

    /** A form opened on what is stored now, unless a test says another. */
    private fun Rig.opened() = request.copy(shown = sink.docs[path]?.let(::loaded))

    private suspend fun Rig.add(entry: OwnEntryRef = priceWork, pending: List<PendingClaimEvidence> = emptyList(), request: OwnEntriesRequest = opened()) =
        saver.save(session, request, entry, isNew = true, input, emptyList(), pending)

    private suspend fun Rig.edit(entry: OwnEntryRef, kept: List<JsonObject> = emptyList(), request: OwnEntriesRequest = opened()) =
        saver.save(session, request, entry, isNew = false, input, kept, emptyList())

    private suspend fun Rig.delete(entry: OwnEntryRef, request: OwnEntriesRequest = opened()) = saver.delete(session, request, entry)

    /** `timesheetSavePlan`'s answer that writes [fields]. */
    private fun writes(fields: String) = JsonObject(plan(json("""{"stored":{},"next":{}}""")) + mapOf("action" to JsonPrimitive("update"), "update" to json(fields)))

    private fun planInput() = asked.getValue("timesheetSavePlan")[0].jsonObject
    private fun next() = planInput()["next"]!!.jsonObject

    @Test fun anAddedEntryIsTheDraftRulesAndTheSheetTheEntriesRulesOnASheetNotStoredYet() = runTest {
        val r = rig()
        assertEquals(OwnEntryOutcome.Saved(), r.add(pending = listOf(photo())))
        val draft = asked.getValue("timesheetEntryDraft")[0].jsonObject
        assertEquals(
            json("""{"kind":"priceWork","id":"P1","title":"Skirting","details":"Plot 4","jobNumber":"J-1","amount":"120.50","dateKey":"2026-11-18","includeEndDate":true,
                "endDateKey":"2026-11-19","agreedManagerName":"Pat","receiptName":null,"lateExtra":false,"timeZone":"Europe/London",
                "evidence":[{"path":"organizations/org1/payeClaims/u1/u1_1.jpg","name":"Photo 1","kind":"photo","contentType":"image/jpeg"}]}"""),
            draft,
        )
        val entries = asked.getValue("timesheetOwnerEntriesNext")[0].jsonObject
        assertEquals(JsonPrimitive(false), entries["selfSigned"])
        assertEquals(json("""{"exportedAtStored":false}"""), entries["before"])
        val plan = planInput()
        assertEquals(listOf<JsonElement?>(JsonNull, JsonNull), listOf(plan["stored"], plan["loaded"]))
        assertEquals("the rule's own sheet", JsonPrimitive("the entries rule"), next()["decidedBy"])
        assertEquals("the draft rule", next()["priceWorkEntries"]!!.jsonArray.single().jsonObject.text("from"))
        assertEquals(
            json("""{"writerUserId":"u1","writerIsReviewer":false,"subjectHasLineManager":true,"organizationId":"org1","userId":"u1","documentId":"$docId",
                "ownerUserIds":["u1","u1-old"],"timeZone":"Europe/London","period":{"startDayKey":"2026-11-16","endDayKey":"2026-11-30"},"nowMs":$now,"makingChanges":false}"""),
            JsonObject(plan - setOf("stored", "loaded", "next")),
        )
        val (written, fields) = r.sink.committed.single().single()
        assertEquals(path, written)
        assertEquals("the entries rule", fields!!["decidedBy"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals(listOf("u1", "android"), listOf(fields["updatedBy"], fields["updatedFrom"]))
        assertTrue(r.store.deletes.isEmpty())
    }

    /** Rulebook 1.190.0 (points 14 and 15): after a saved change the notice's rule gets the sheet before and after it; a change that was not saved, and a note, get none. */
    @Test fun aSavedChangeIsHandedToTheDeclinedEntrysNotice() = runTest {
        val stored = json("""{"revision":0,"expenseEntries":[{"id":"E1","amount":40,"managerDecision":"declined"}]}""")
        val r = rig(stored = stored)
        assertEquals(OwnEntryOutcome.Saved(), r.add(request = r.opened().copy(currency = "GBP")))
        val change = r.told.single()
        assertEquals(listOf("u1", "2026-11-16", "GBP"), listOf(change.personId, change.startDayKey, change.currency))
        assertEquals(loaded(stored), change.before)
        assertEquals("the entries rule's sheet, as it was saved", next(), change.after)
        val refused = rig(answers("timesheetSavePlan" to JsonObject(writes("{}") + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("This timesheet changed.")))), stored)
        refused.add()
        assertTrue(refused.told.isEmpty())
    }

    /** Rulebook 1.190.0 (point 41): what somebody else's change left out is held for the page and given to the next save. */
    @Test fun whatASaveCouldNotKeepIsGivenToTheNextSaveAndCanBeClosed() = runTest {
        val left = Json.parseToJsonElement("""[{"kind":"expense","title":"Parking","what":"line"}]""")
        val plans = mutableListOf<JsonObject>()
        val r = rig(answers("timesheetNotSavedMessage" to JsonPrimitive("Not saved.")) + mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetSavePlan" to { a -> plans += a[0].jsonObject; JsonObject(writes("""{"a":1}""") + ("notSaved" to left)) },
        ), json("""{"revision":0}"""))
        r.add()
        assertEquals(null, plans.single()["notSavedShown"])
        assertEquals("Not saved.", r.notSaved.notice(session, docId).first()?.message)
        assertTrue("so it is not told as saved", r.notSaved.lastSaveLost(session, docId))
        assertEquals("another sheet has nothing to say", null, r.notSaved.notice(session, "timesheet_u1_1").first())
        plans.clear()
        r.add()
        assertEquals("then without it, for what this save itself loses", listOf(left, null), plans.map { it["notSavedShown"] })
        r.notSaved.close(session, docId)
        assertEquals(null, r.notSaved.notice(session, docId).first())
        plans.clear()
        r.add()
        assertEquals("closed, so it is not said again by itself", null, plans.single()["notSavedShown"])
    }

    /** What the sheet becomes, a declined entry's new state included, is `timesheetOwnerEntriesNext`'s: its answer is what is saved. */
    @Test fun whatTheEntriesRuleReturnsIsWhatIsSaved() = runTest {
        val answer = json("""{"exportedAtStored":false,"priceWorkEntries":[{"id":"P1","anything":"the rule says"}],"managerNote":"kept"}""")
        val stored = json("""{"managerNote":"kept","priceWorkEntries":[{"id":"P1","amount":90,"managerDecision":"declined"}]}""")
        val r = rig(answers("timesheetOwnerEntriesNext" to JsonObject(mapOf("sheet" to answer, "signatureRemoved" to JsonPrimitive(false)))), stored)
        assertEquals(OwnEntryOutcome.Saved(), r.edit(priceWork))
        assertEquals("the rule is given the sheet as it stood, decision and all", JsonObject(mapOf("exportedAtStored" to JsonPrimitive(false)) + stored), asked.getValue("timesheetOwnerEntriesNext")[0].jsonObject["before"])
        assertEquals(answer, next())
        val (_, fields) = r.sink.committedUpdates.single()
        assertEquals(setOf("priceWorkEntries", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
    }

    @Test fun anEditReplacesTheEntryAndKeepsTheOthers() = runTest {
        val r = rig(stored = json("""{"expenseEntries":[{"id":"E0"},{"id":"E1","amount":5},{"id":"E2"}],"priceWorkEntries":[{"id":"P9"}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), r.edit(expense))
        val rows = next()["expenseEntries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("E0", "E1", "E2"), rows.map { it.text("id") })
        assertEquals("the draft rule", rows[1].text("from"))
        assertEquals(json("""{"rows":[{"id":"P9"}]}""")["rows"], next()["priceWorkEntries"])
        assertTrue("an edit asks whether entries may be changed", "canEditTimesheetEntry" in calls && "timesheetOwnerCanAddExtras" !in calls)
    }

    /**
     * RULEBOOK §8 1.171.0: another device added E0 and changed E1 after this form opened. The change is made on the form's
     * sheet and the plan is given all three; what it answers is what is written. Failed before: the change was made on, and
     * compared with, the sheet as just read, so the rule could not tell that E1 had changed on both.
     */
    @Test fun theFormsSheetIsWhatIsCompared() = runTest {
        val before = json("""{"expenseEntries":[{"id":"E1","amount":5}]}""")
        val since = json("""{"managerNote":"Late","expenseEntries":[{"id":"E0"},{"id":"E1","amount":5,"details":"NCP"}]}""")
        val r = rig(answers("timesheetSavePlan" to writes("""{"expenseEntries":[{"id":"E0"},{"id":"E1","amount":120.5,"details":"NCP"}]}""")), stored = before)
        r.sink.beforeTransaction = { r.sink.docs[path] = since }
        assertEquals(OwnEntryOutcome.Saved(), r.edit(expense))
        assertEquals(listOf(since, loaded(before)), listOf(planInput()["stored"], planInput()["loaded"]))
        assertEquals(listOf("E1"), next()["expenseEntries"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertTrue("the rule puts back what the form never had", "managerNote" !in next())
        assertEquals("the entries rule compares with the form's sheet", loaded(before), asked.getValue("timesheetOwnerEntriesNext")[0].jsonObject["before"])
        assertEquals("what may be done is asked of the sheet as it is now", loaded(since), asked.getValue("canEditTimesheetEntry")[0])
        val (_, fields) = r.sink.committedUpdates.single()
        assertEquals(setOf("expenseEntries", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals(listOf(mapOf("id" to "E0"), mapOf("id" to "E1", "amount" to 120.5, "details" to "NCP")), fields["expenseEntries"])
    }

    /** Nothing was stored when the form opened, and another device made the sheet since: said as null, never as the sheet of now. */
    @Test fun nothingStoredWhenItOpenedIsSentAsNull() = runTest {
        val since = json("""{"priceWorkEntries":[{"id":"P9"}]}""")
        val r = rig(answers("timesheetSavePlan" to writes("""{"priceWorkEntries":[{"id":"P9"},{"id":"P1"}]}""")), stored = since)
        assertEquals(OwnEntryOutcome.Saved(), r.add(request = request))
        assertEquals(listOf(since, JsonNull), listOf(planInput()["stored"], planInput()["loaded"]))
        assertEquals("made on the empty sheet", listOf("P1"), next()["priceWorkEntries"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(loaded(JsonObject(emptyMap())), asked.getValue("timesheetOwnerEntriesNext")[0].jsonObject["before"])
        assertEquals(listOf(mapOf("id" to "P9"), mapOf("id" to "P1")), r.sink.committedUpdates.single().second["priceWorkEntries"])
    }

    /** RULEBOOK §8 1.171.0: an entry deleted on another device and changed here is saved again. Failed before: refused, and the typing lost. */
    @Test fun anEntryDeletedElsewhereAndChangedHereIsSaved() = runTest {
        val r = rig(stored = json("""{"priceWorkEntries":[{"id":"P1","amount":90}]}"""))
        r.sink.beforeTransaction = { r.sink.docs[path] = json("""{"priceWorkEntries":[]}""") }
        assertEquals(OwnEntryOutcome.Saved(), r.edit(priceWork))
        assertEquals(listOf("P1"), next()["priceWorkEntries"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(1, r.sink.committedUpdates.size)
    }

    /** RULEBOOK §1 `EDIT_OF_MISSING_DOCUMENT_MESSAGE`: a sheet the form showed that is gone is never made again, a new entry on it neither. */
    @Test fun aSheetThatHasGoneIsNotMadeAgain() = runTest {
        val open = request.copy(shown = loaded(json("""{"priceWorkEntries":[{"id":"P1"}]}""")))
        for (save in listOf<suspend Rig.() -> OwnEntryOutcome>({ edit(priceWork, request = open) }, { add(late, listOf(photo()), open) }, { add(expense, request = open) })) {
            val r = rig()
            assertEquals(OwnEntryOutcome.Refused("This was deleted on another device."), r.save())
            r.nothingWritten()
            assertEquals(r.store.puts, r.store.deletes)
        }
        assertEquals("an entry of it is gone as asked", OwnEntryOutcome.Saved(), rig().delete(priceWork, open))
    }

    /** An entry the form never had cannot be deleted from it: never said to be done while it is still there. */
    @Test fun anEntryThePageDidNotShowIsNotDeleted() = runTest {
        val r = rig(stored = json("""{"expenseEntries":[{"id":"E1"}]}"""))
        assertEquals(OwnEntryOutcome.Refused(null), r.delete(expense, request.copy(shown = loaded(json("""{"expenseEntries":[]}""")))))
        r.nothingWritten()
    }

    @Test fun aDeleteTakesTheEntryOutAndThenItsEvidence() = runTest {
        val r = rig(stored = json("""{"expenseEntries":[{"id":"E1","evidence":[{"path":"a.jpg"}]},{"id":"E2","evidence":[{"path":"b.jpg"}]}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), r.delete(expense))
        assertEquals(listOf("E2"), next()["expenseEntries"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(listOf("a.jpg"), r.store.deletes)
        // Gone already: done, nothing written.
        val again = rig(stored = json("""{"expenseEntries":[]}"""))
        assertEquals(OwnEntryOutcome.Saved(), again.delete(expense))
        again.nothingWritten()
    }

    /** Known rule facts: late extras have their own list and permission, and the hidden ones are the plan's to find. */
    @Test fun aLateExtraGoesInItsOwnListThroughTheSameRules() = runTest {
        val stored = json("""{"managerSignedAt":"x","expenseEntries":[{"id":"E1"}],"lateExtras":[{"id":"L0","kind":"priceWork"}],"lateExtrasUnread":[{"id":"L9"}],"lateExtrasLayout":[1]}""")
        val r = rig(stored = stored)
        assertEquals(OwnEntryOutcome.Saved(), r.add(late, listOf(photo())))
        assertEquals(JsonPrimitive(true), asked.getValue("timesheetEntryDraft")[0].jsonObject["lateExtra"])
        assertTrue("timesheetOwnerCanAddLateExtras" in calls && "timesheetOwnerCanAddExtras" !in calls)
        assertTrue("timesheetOwnerEntriesNext" in calls)
        assertEquals(listOf("L0", "L1"), next()["lateExtras"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(stored["expenseEntries"], next()["expenseEntries"])
        assertTrue(next().keys.none { it == "lateExtrasUnread" || it == "lateExtrasLayout" })
        assertEquals("the plan sees them on the loaded sheet", stored["lateExtrasUnread"], planInput()["loaded"]!!.jsonObject["lateExtrasUnread"])
    }

    /** The line manager signed (or the sheet was exported) after the page opened: the rulebook's words, nothing written, the upload gone. */
    @Test fun aChangeNoLongerAllowedIsRefusedInTheRulebooksWords() = runTest {
        val no = json("""{"allowed":false,"message":"Your line manager has signed."}""")
        val added = rig(answers("timesheetOwnerCanAddExtras" to no), stored = JsonObject(emptyMap()))
        assertEquals(OwnEntryOutcome.Refused("Your line manager has signed."), added.add(pending = listOf(photo())))
        added.nothingWritten()
        assertEquals(added.store.puts, added.store.deletes)
        val edited = rig(answers("canEditTimesheetEntry" to no), stored = json("""{"priceWorkEntries":[{"id":"P1"}]}"""))
        assertEquals(OwnEntryOutcome.Refused("Your line manager has signed."), edited.edit(priceWork))
        assertEquals(OwnEntryOutcome.Refused("Your line manager has signed."), edited.delete(priceWork))
        val plan = json("""{"action":"refused","refusal":"Add the job number for this price work."}""")
        val refused = rig(answers("timesheetSavePlan" to plan))
        assertEquals(OwnEntryOutcome.Refused("Add the job number for this price work."), refused.add())
        listOf(edited, refused).forEach { it.nothingWritten() }
    }

    @Test fun aFormTheRuleRefusesUploadsNothingLasting() = runTest {
        val r = rig(answers("timesheetEntryDraft" to JsonObject(mapOf("entry" to JsonNull, "error" to JsonPrimitive("Choose a date."), "errors" to noErrors))))
        assertEquals(OwnEntryOutcome.Refused("Choose a date."), r.add(pending = listOf(photo())))
        assertEquals(0, r.sink.transactionRuns)
        assertEquals(r.store.puts, r.store.deletes)
    }

    @Test fun offlineOrSomeoneElsesSheetNothingIsSent() = runTest {
        val r = rig(online = false)
        assertEquals(OwnEntryOutcome.Offline("Connect to the internet to change this"), r.add(pending = listOf(photo())))
        assertEquals(OwnEntryOutcome.Offline("Connect to the internet to change this"), r.saver.delete(session, request, expense))
        assertEquals("the gate is asked about the timesheet save", JsonPrimitive("timesheets.save"), asked.getValue("offlineAvailability")[0])
        val other = rig()
        assertEquals(OwnEntryOutcome.Refused(null), other.add(request = request.copy(personId = "u2")))
        for (it in listOf(r, other)) {
            assertEquals(0, it.sink.transactionRuns)
            assertTrue(it.store.puts.isEmpty())
        }
    }

    /** A signature on another device meanwhile goes with the change: the person is told, unless the page had already asked. */
    @Test fun aSignatureThatWentIsToldOnce() = runTest {
        val sheet = json("""{"operativeSignedAt":"x"}""")
        val gone = JsonObject(mapOf("sheet" to json("""{"gone":true,"priceWorkEntries":[]}"""), "signatureRemoved" to JsonPrimitive(true)))
        assertEquals(OwnEntryOutcome.Saved("Your signature was removed."), rig(answers("timesheetOwnerEntriesNext" to gone), sheet).add())
        assertEquals(OwnEntryOutcome.Saved(), rig(answers("timesheetOwnerEntriesNext" to gone), sheet).let { it.add(request = it.opened().copy(warned = true)) })
    }

    /** The server saved the change but its answer was lost, and Firestore ran the transaction again on the changed sheet. */
    @Test fun aChangeWhoseReplyWasLostIsMadeOnce() = runTest {
        val stored = json("""{"expenseEntries":[{"id":"E1","evidence":[{"path":"a.jpg"}]}]}""")
        val added = rig(stored = stored, through = { sink -> LostReply(sink).apply { between = { sink.docs[path] = json("""{"priceWorkEntries":[{"id":"P1"}]}""") } } })
        assertEquals(OwnEntryOutcome.Saved(), added.add(pending = listOf(photo())))
        assertEquals(2 to 1, added.sink.transactionRuns to added.sink.committedUpdates.size)
        assertTrue("its photo stays", added.store.deletes.isEmpty())
        val deleted = rig(stored = stored, through = { sink -> LostReply(sink).apply { between = { sink.docs[path] = json("""{"expenseEntries":[]}""") } } })
        assertEquals(OwnEntryOutcome.Saved(), deleted.delete(expense))
        assertEquals(1, deleted.sink.committedUpdates.size)
        assertEquals("the evidence of the entry this press removed", listOf("a.jpg"), deleted.store.deletes)
    }

    /**
     * An edit that took a photo off was saved, its answer was lost, and something else had changed too when it ran again, so it
     * wrote again. Failed before: the photo stayed in Storage, for the second run found the sheet without it.
     */
    @Test fun aPhotoTakenOffGoesWhenTheEditRanTwice() = runTest {
        val stored = json("""{"expenseEntries":[{"id":"E1","evidence":[{"path":"a.jpg"},{"path":"b.jpg"}]}]}""")
        val r = rig(stored = stored, through = { sink -> LostReply(sink).apply { between = {
            sink.docs[path] = json("""{"expenseEntries":[{"id":"E1","evidence":[{"path":"b.jpg"}]}],"priceWorkEntries":[{"id":"P9"}]}""")
        } } })
        assertEquals(OwnEntryOutcome.Saved(), r.edit(expense, kept = listOf(json("""{"path":"b.jpg"}"""))))
        assertEquals("it wrote in both runs", 2, r.sink.committedUpdates.size)
        assertEquals(listOf("a.jpg"), r.store.deletes)
    }

    /** The rule is given every entry of the sheet, so a file that another entry still names is not deleted. */
    @Test fun aFileAnotherEntryStillNamesStays() = runTest {
        val evidence = """"evidence":[{"path":"a.jpg"}]"""
        val inPriceWork = rig(stored = json("""{"expenseEntries":[{"id":"E1",$evidence}],"priceWorkEntries":[{"id":"P9",$evidence}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), inPriceWork.delete(expense))
        assertTrue(inPriceWork.store.deletes.isEmpty())
        val inLateExtras = rig(stored = json("""{"expenseEntries":[{"id":"E1",$evidence}],"lateExtras":[{"id":"L9",$evidence}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), inLateExtras.delete(expense))
        assertTrue(inLateExtras.store.deletes.isEmpty())
        // Another device put it on a second entry after the page was drawn.
        val since = rig(answers("timesheetSavePlan" to writes("""{"expenseEntries":[]}""")), stored = json("""{"expenseEntries":[{"id":"E1",$evidence}]}"""))
        since.sink.beforeTransaction = { since.sink.docs[path] = json("""{"expenseEntries":[{"id":"E1",$evidence}],"priceWorkEntries":[{"id":"P9",$evidence}]}""") }
        assertEquals(OwnEntryOutcome.Saved(), since.delete(expense))
        assertTrue(since.store.deletes.isEmpty())
    }

    /** Sent and never answered: it may be saved, so its photo stays and the words say so. */
    @Test fun aChangeSentWithoutAnAnswerIsUnconfirmed() = runTest {
        val r = rig(stored = JsonObject(emptyMap()), through = { sink -> LostReply(sink).apply { between = { sink.docs[path] = JsonObject(emptyMap()) }; later.addLast(Refusal("unavailable")) } })
        assertEquals(OwnEntryOutcome.Unconfirmed, r.add(pending = listOf(photo())))
        assertTrue(r.store.deletes.isEmpty())
        // Refused outright: nothing is saved, and what was uploaded goes.
        val refused = rig()
        refused.sink.transactionErrors.addLast(Refusal("permission-denied"))
        assertEquals(OwnEntryOutcome.Failed("This could not be saved. The server refused it."), refused.add(pending = listOf(photo())))
        assertEquals(refused.store.puts, refused.store.deletes)
        val kept = rig()
        kept.sink.transactionErrors.addLast(Refusal("permission-denied"))
        assertEquals(OwnEntryOutcome.Failed("Could not delete it. The server refused it."), kept.saver.delete(session, request, expense))
    }

    /** Known issue #1549: a photo that stands still is given up after a minute, and the sheet can be changed again. */
    @Test fun aPhotoThatStandsStillIsGivenUp() = runTest {
        val r = rig()
        r.store.hold = CompletableDeferred()
        assertTrue(withTimeoutOrNull(10 * 60_000L) { r.add(pending = listOf(photo())) } is OwnEntryOutcome.Failed)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        r.nothingWritten()
        assertEquals(1, r.store.puts.size)
        assertEquals(r.store.puts, r.store.deletes)
        r.store.hold = null
        assertEquals(OwnEntryOutcome.Saved(), r.add())
    }

    @Test fun oneChangeAtATimeAndACancelledUploadLeavesNothing() = runTest {
        val r = rig()
        r.store.hold = CompletableDeferred()
        val first = async { r.add(pending = listOf(photo())) }
        runCurrent()
        assertEquals(OwnEntryOutcome.AlreadySaving, r.saver.delete(session, request, expense))
        first.cancelAndJoin()
        r.nothingWritten()
        assertEquals(r.store.puts, r.store.deletes)
        // And the next change can go ahead.
        r.store.hold = null
        assertEquals(OwnEntryOutcome.Saved(), r.add())
        // A photo Storage refused: nothing is written.
        val failing = rig().apply { store.failPut = true }
        assertTrue(failing.add(pending = listOf(photo())) is OwnEntryOutcome.Failed)
        failing.nothingWritten()
    }

    private fun noteAnswers(vararg changes: Pair<String, JsonElement>) = answers(
        "TIMESHEET_EXPORTED_EXTRAS_MESSAGE" to JsonPrimitive("Exported."), "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE" to JsonPrimitive("Being changed."),
        "timesheetRevisionDraftState" to json("""{"personMaySign":true}"""), "timesheetSignaturesFrozen" to JsonPrimitive(false), *changes,
    )
    private suspend fun Rig.note(text: String, vararg known: String) = saver.saveNote(session, request, text, known.toSet())

    /** The note alone is written, through the same rules; a signed sheet keeps its signature as the entries rule leaves it. */
    @Test fun theNoteToTheLineManagerIsSavedOnItsOwn() = runTest {
        val r = rig(noteAnswers(), json("""{"managerNote":"Old","operativeSignedAt":"x","priceWorkEntries":[{"id":"P1"}]}"""))
        assertEquals(OwnNoteOutcome.Saved, r.note("Late on Monday", "Old"))
        assertEquals("the entries rule decides what else changes", JsonPrimitive("Late on Monday"), asked.getValue("timesheetOwnerEntriesNext")[0].jsonObject["sheet"]!!.jsonObject["managerNote"])
        assertEquals(setOf("managerNote", "decidedBy", "updatedAt", "updatedBy", "updatedFrom"), r.sink.committedUpdates.single().second.keys)
        // Nothing stored for the pay run yet: the note makes the sheet.
        val first = rig(noteAnswers())
        assertEquals(OwnNoteOutcome.Saved, first.note("Late on Monday", ""))
        assertEquals("Late on Monday", first.sink.committed.single().single().second!!["managerNote"])
        // Already as asked: nothing to write.
        val same = rig(noteAnswers(), json("""{"managerNote":"Late on Monday"}"""))
        assertEquals(OwnNoteOutcome.Saved, same.note("Late on Monday", "Old"))
        same.nothingWritten()
    }

    /** Saved as it is typed: the page may not show the save before yet, so the note is compared with what is stored, never with the page. */
    @Test fun aNoteIsComparedWithTheSheetAsItIsNow() = runTest {
        val r = rig(noteAnswers(), json("""{"managerNote":"Late on"}"""))
        val page = request.copy(shown = loaded(json("""{"managerNote":""}""")))
        assertEquals("typed back to what the page still shows", OwnNoteOutcome.Saved, r.saver.saveNote(session, page, "", setOf("", "Late on")))
        assertEquals("Late on", planInput()["loaded"]!!.jsonObject.text("managerNote"))
        assertEquals("", r.sink.committedUpdates.single().second["managerNote"])
    }

    @Test fun aNoteAnotherDeviceWroteIsNeverWrittenOver() = runTest {
        val r = rig(noteAnswers(), json("""{"managerNote":"Theirs"}"""))
        assertEquals(OwnNoteOutcome.ChangedElsewhere("Theirs"), r.note("Mine", "Old"))
        r.nothingWritten()
        assertEquals("known now: theirs may go", OwnNoteOutcome.Saved, r.note("Mine", "Old", "Theirs"))
    }

    /** Fails without the fix: an export time that an invoice left is no export for the security rules, and the note was refused here. */
    @Test fun aSheetWithAnExportTimeLeftByAnInvoiceTakesANote() = runTest {
        val r = rig(noteAnswers(), json("""{"exportedAt":"left by the invoice","exportedAtStored":true}"""))
        assertEquals(OwnNoteOutcome.Saved, r.note("Mine", ""))
        assertEquals(JsonPrimitive(true), asked.getValue("timesheetSignaturesFrozen")[0].jsonObject["exportedAtStored"])
        assertEquals("Mine", r.sink.committedUpdates.single().second["managerNote"])
    }

    /** What the security rules take no note on is said in the rulebook's words, and an entry's save does not hold a note's. */
    @Test fun aNoteIsNotSentWhereItCannotBeSaved() = runTest {
        val exported = rig(noteAnswers("timesheetSignaturesFrozen" to JsonPrimitive(true)), json("""{"exportedAtStored":true}"""))
        assertEquals(OwnNoteOutcome.NotSaved(OwnEntryOutcome.Refused("Exported.")), exported.note("Mine", ""))
        val draft = rig(noteAnswers("timesheetRevisionDraftState" to json("""{"personMaySign":false}""")), json("{}"))
        assertEquals(OwnNoteOutcome.NotSaved(OwnEntryOutcome.Refused("Being changed.")), draft.note("Mine", ""))
        val offline = rig(noteAnswers(), online = false)
        assertEquals(OwnNoteOutcome.NotSaved(OwnEntryOutcome.Offline("Connect to the internet to change this")), offline.note("Mine", ""))
        for (rule in listOf("TIMESHEET_EXPORTED_EXTRAS_MESSAGE", "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE", "timesheetLoadedSheet", "timesheetSignaturesFrozen", "timesheetRevisionDraftState", "timesheetOwnerEntriesNext", "timesheetSavePlan")) {
            val r = rig(noteAnswers() - rule, json("{}"))
            assertEquals(rule, OwnNoteOutcome.NotSaved(OwnEntryOutcome.RulesUnavailable), r.note("Mine", ""))
            r.nothingWritten()
        }
        for (it in listOf(exported, draft, offline)) it.nothingWritten()
        val busy = rig(noteAnswers(), json("{}"))
        busy.store.hold = CompletableDeferred()
        val entry = async { busy.add(pending = listOf(photo())) }
        runCurrent()
        assertEquals("an entry's photo still uploads", OwnNoteOutcome.Saved, busy.note("Mine", ""))
        busy.store.hold!!.complete(Unit)
        assertEquals(OwnEntryOutcome.Saved(), entry.await())
    }

    @Test fun aRuleWithoutAnAnswerWritesNothing() = runTest {
        for (rule in listOf(
            "offlineAvailability", "timesheetEntryDraft", "timesheetDocumentSubjectId", "EDIT_OF_MISSING_DOCUMENT_MESSAGE", "timesheetLoadedSheet",
            "timesheetOwnerCanAddExtras", "timesheetOwnerEntriesNext", "timesheetSavePlan",
        )) {
            val r = rig(answers() - rule, stored = JsonObject(emptyMap()))
            assertEquals(rule, OwnEntryOutcome.RulesUnavailable, r.add(pending = listOf(photo())))
            r.nothingWritten()
            assertEquals(rule, r.store.puts, r.store.deletes)
        }
    }
}
