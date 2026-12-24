package us.projectplanner.android.data

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val request = OwnEntriesRequest(docId, "u1", listOf("u1", "u1-old"), "2026-11-16", "2026-11-30", selfSigned = false)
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

    private class Rig(val saver: OwnTimesheetEntriesSaver, val sink: FakeSink, val store: Store) {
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
        return Rig(OwnTimesheetEntriesSaver(engine, writer, uploader, OfflineGate(engine), MutableStateFlow(online), CoroutineScope(Dispatchers.Unconfined), nowMs = { now }), sink, store)
    }

    private fun photo() = PendingClaimEvidence(
        UploadSource(File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }, "camera.jpg", null, photo = false), "Photo 1", "photo",
    )

    private suspend fun Rig.add(entry: OwnEntryRef = priceWork, pending: List<PendingClaimEvidence> = emptyList(), request: OwnEntriesRequest = this@OwnTimesheetEntriesSaverTest.request) =
        saver.save(session, request, entry, isNew = true, input, emptyList(), pending)

    private suspend fun Rig.edit(entry: OwnEntryRef, kept: List<JsonObject> = emptyList()) = saver.save(session, request, entry, isNew = false, input, kept, emptyList())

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

    /** Changed by its id on the sheet as it now stands: what another device added meanwhile stays (P601 is not built). */
    @Test fun anEditReplacesTheEntryAndKeepsTheOthers() = runTest {
        val r = rig(stored = json("""{"expenseEntries":[{"id":"E1","amount":5}]}"""))
        r.sink.beforeTransaction = { r.sink.docs[path] = json("""{"expenseEntries":[{"id":"E0"},{"id":"E1","amount":5},{"id":"E2"}],"priceWorkEntries":[{"id":"P9"}]}""") }
        assertEquals(OwnEntryOutcome.Saved(), r.edit(expense))
        val rows = next()["expenseEntries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("E0", "E1", "E2"), rows.map { it.text("id") })
        assertEquals("the draft rule", rows[1].text("from"))
        assertEquals(json("""{"rows":[{"id":"P9"}]}""")["rows"], next()["priceWorkEntries"])
        assertTrue("an edit asks whether entries may be changed", "canEditTimesheetEntry" in calls && "timesheetOwnerCanAddExtras" !in calls)
    }

    @Test fun aDeleteTakesTheEntryOutAndThenItsEvidence() = runTest {
        val r = rig(stored = json("""{"expenseEntries":[{"id":"E1","evidence":[{"path":"a.jpg"}]},{"id":"E2","evidence":[{"path":"b.jpg"}]}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), r.saver.delete(session, request, expense))
        assertEquals(listOf("E2"), next()["expenseEntries"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(listOf("a.jpg"), r.store.deletes)
        // Gone already: done, nothing written.
        val again = rig(stored = json("""{"expenseEntries":[]}"""))
        assertEquals(OwnEntryOutcome.Saved(), again.saver.delete(session, request, expense))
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
        assertEquals(OwnEntryOutcome.Refused("Your line manager has signed."), edited.saver.delete(session, request, priceWork))
        val gone = rig(stored = JsonObject(emptyMap()))
        assertEquals(OwnEntryOutcome.Refused("This was deleted on another device."), gone.edit(priceWork))
        val plan = json("""{"action":"refused","refusal":"Add the job number for this price work."}""")
        val refused = rig(answers("timesheetSavePlan" to plan))
        assertEquals(OwnEntryOutcome.Refused("Add the job number for this price work."), refused.add())
        listOf(edited, gone, refused).forEach { it.nothingWritten() }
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
        assertEquals(OwnEntryOutcome.Saved(), rig(answers("timesheetOwnerEntriesNext" to gone), sheet).add(request = request.copy(warned = true)))
    }

    /** The server saved the change but its answer was lost, and Firestore ran the transaction again on the changed sheet. */
    @Test fun aChangeWhoseReplyWasLostIsMadeOnce() = runTest {
        val stored = json("""{"expenseEntries":[{"id":"E1","evidence":[{"path":"a.jpg"}]}]}""")
        val added = rig(stored = stored, through = { sink -> LostReply(sink).apply { between = { sink.docs[path] = json("""{"priceWorkEntries":[{"id":"P1"}]}""") } } })
        assertEquals(OwnEntryOutcome.Saved(), added.add(pending = listOf(photo())))
        assertEquals(2 to 1, added.sink.transactionRuns to added.sink.committedUpdates.size)
        assertTrue("its photo stays", added.store.deletes.isEmpty())
        val deleted = rig(stored = stored, through = { sink -> LostReply(sink).apply { between = { sink.docs[path] = json("""{"expenseEntries":[]}""") } } })
        assertEquals(OwnEntryOutcome.Saved(), deleted.saver.delete(session, request, expense))
        assertEquals(1, deleted.sink.committedUpdates.size)
        assertEquals("the evidence of the entry this press removed", listOf("a.jpg"), deleted.store.deletes)
    }

    /** The rule is given every entry of the sheet, so a file that another entry still names is not deleted. */
    @Test fun aFileAnotherEntryStillNamesStays() = runTest {
        val evidence = """"evidence":[{"path":"a.jpg"}]"""
        val inPriceWork = rig(stored = json("""{"expenseEntries":[{"id":"E1",$evidence}],"priceWorkEntries":[{"id":"P9",$evidence}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), inPriceWork.saver.delete(session, request, expense))
        assertTrue(inPriceWork.store.deletes.isEmpty())
        val inLateExtras = rig(stored = json("""{"expenseEntries":[{"id":"E1",$evidence}],"lateExtras":[{"id":"L9",$evidence}]}"""))
        assertEquals(OwnEntryOutcome.Saved(), inLateExtras.saver.delete(session, request, expense))
        assertTrue(inLateExtras.store.deletes.isEmpty())
    }

    /** Sent and never answered: it may be saved, so its photo stays and the words say so. */
    @Test fun aChangeSentWithoutAnAnswerIsUnconfirmed() = runTest {
        val r = rig(stored = JsonObject(emptyMap()), through = { sink -> LostReply(sink).apply { between = { sink.docs[path] = JsonObject(emptyMap()) }; later.addLast(Refusal("unavailable")) } })
        assertEquals(OwnEntryOutcome.Unconfirmed, r.add(pending = listOf(photo())))
        assertTrue(r.store.deletes.isEmpty())
        // Refused outright: nothing is saved, and what was uploaded goes.
        val refused = rig()
        refused.sink.transactionErrors.addLast(Refusal("permission-denied"))
        assertTrue(refused.add(pending = listOf(photo())) is OwnEntryOutcome.Failed)
        assertEquals(refused.store.puts, refused.store.deletes)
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
