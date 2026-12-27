package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.data.write.cannedWriteRules
import java.io.File

/**
 * Create Personal Site Audit's plumbing (parity A53, wave 7 slice 1) against hand-canned rulebook answers: online only
 * (`offlineAvailability`), the shape and field-limit checks before any upload, each photo uploaded to the path
 * `siteAuditPhotoObjectPath` gives for its index and the audit's one created moment, the document written once as
 * `personalSiteAuditWriteFields` gave it with server `createdAt` and write metadata, and the uploads deleted (only where
 * `fileDeletePermission` allows) when the save is refused or fails. The real answers: `PersonalSiteAuditRulesTest`
 * (emulator); the real security rules: `PersonalSiteAuditEmulatorTest`.
 */
class PersonalSiteAuditEditorTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var failPut: Int? = null
        /** The 1-based put that never finishes (until cancelled). */
        var hangPut: Int? = null
        override suspend fun put(path: String, file: File, contentType: String) {
            if (failPut == puts.size + 1) throw storageRefused()
            puts += path
            if (hangPut == puts.size) awaitCancellation()
        }
        /** Runs after each delete (someone signing in between two photos). */
        var onDelete: (() -> Unit)? = null
        override suspend fun delete(path: String) {
            deletes += path
            onDelete?.invoke()
        }
    }

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to element(v) })
    private fun element(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map(::element))
        else -> error("bad value $v")
    }

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", obj("id" to "u1"), obj("role" to "operative"))
    private var shapeError: String? = null
    private var limitError: String? = null
    private var builds = true
    private var deletable = true
    /** Runs as `fileDeletePermission` is asked (someone signing in while the clean-up asks the rulebook). */
    private var onPermission: () -> Unit = {}
    private val validations = mutableListOf<JsonArray>()
    private val built = mutableListOf<JsonObject>()

    private fun answers(online: String = "onlineOnly"): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive(online) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "PERSONAL_SITE_AUDITS_COLLECTION" to { _ -> JsonPrimitive("personalSiteAudits") },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonNull },
        "photoPrepareRefusal" to { _ -> JsonNull },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonPrimitive("image/jpeg") },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["kind"]?.jsonPrimitive?.content != "personal_site_audit") obj("allowed" to false, "reason" to "kind", "message" to "wrong kind")
            else if (a[0].jsonObject["sizeBytes"]!!.jsonPrimitive.long > 4) obj("allowed" to false, "reason" to "too_large", "message" to "This file is too large.")
            else obj("allowed" to true, "contentType" to "image/jpeg")
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("jpg") },
        "siteAuditPhotoObjectPath" to { a ->
            val i = a[0].jsonObject
            val ms = i["createdAtMs"]!!.jsonPrimitive.long + i["index"]!!.jsonPrimitive.long
            JsonPrimitive("organizations/${i["organizationId"]!!.jsonPrimitive.content}/personalSiteAudits/${i["userId"]!!.jsonPrimitive.content}/${i["auditId"]!!.jsonPrimitive.content}/u1_$ms.${i["extension"]!!.jsonPrimitive.content}")
        },
        "personalSiteAuditValidationError" to { a -> validations += a; (if (a[1] is JsonNull) shapeError else null)?.let(::JsonPrimitive) ?: JsonNull },
        "siteAuditFieldLimitError" to { a -> if (a[0].jsonObject.containsKey("title")) limitError?.let(::JsonPrimitive) ?: JsonNull else JsonNull },
        "personalSiteAuditWriteFields" to { a ->
            built += a[0].jsonObject
            if (!builds) JsonNull
            else obj("ownerUserId" to a[0].jsonObject["ownerUserId"], "jobName" to "Shop", "type" to "General", "items" to a[0].jsonObject["draft"]!!.jsonObject["items"])
        },
        "taskViewerRole" to { _ -> obj("isAdmin" to false) },
        "fileDeletePermission" to { _ -> onPermission(); obj("allowed" to deletable) },
    )

    private class Rig(val editor: PersonalSiteAuditEditor, val sink: FakeSink, val store: FakeStore, val engine: CannedEngine)

    /** The editors' `afterwards` scopes this test made (not `backgroundScope`, which `runTest` ends itself). */
    private val scopes = java.util.concurrent.ConcurrentLinkedQueue<CoroutineScope>()

    private fun <T : CoroutineScope> cancelledAtEnd(scope: T): T = scope.also { scopes += it }

    /** Each editor's late clean-ups stop with the test, so none runs on into the next one. */
    @After fun cancelScopes() {
        scopes.forEach { it.cancel() }
    }

    private fun rig(
        online: Boolean = true,
        io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
        afterwards: CoroutineScope = cancelledAtEnd(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
        signedInUid: (() -> String?)? = null,
    ): Rig {
        val engine = CannedEngine(answers())
        val sink = FakeSink()
        val store = FakeStore()
        val editor = PersonalSiteAuditEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), StorageUploader(engine, store, io),
            OfflineGate(engine), MutableStateFlow(online), nowMs = { 1_000L }, newId = { "audit1" }, afterwards = afterwards,
            signedInUid = signedInUid,
        )
        return Rig(editor, sink, store, engine)
    }

    private fun photo(id: String, title: String = "Door"): PersonalAuditPhoto {
        val file = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }
        return PersonalAuditPhoto(id, UploadSource(file, "camera.jpg", null, photo = true), title, "Front", "Sticks", takenAtMs = 1_796_000_000_000L)
    }

    private val draft = PersonalAuditDraft("J-1", "Shop", "", "2026-12-11", "Pat Paye", listOf(photo("p1"), photo("p2", "Window")))

    /** The photo is redrawn before it is kept (iOS), so the cap is for the photo as it is sent, not as it was picked. */
    @Test
    fun aPhotoOverTheCapMayBePickedButNotSent() = runTest {
        val r = rig()
        val large = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32, 0)) }
        val source = UploadSource(large, "camera.jpg", null, photo = true)
        assertEquals(UploadCheckResult.Allowed("image/jpeg"), r.editor.checkPhoto(source))
        assertEquals(null, r.editor.checkPhotoBeforeCopy("camera.jpg", "image/jpeg", 5))
        assertEquals(PersonalAuditOutcome.Refused("This file is too large."), r.editor.save(session, draft.copy(photos = listOf(photo("p1").copy(source = source)))))
        assertTrue(r.store.puts.isEmpty())
    }

    @Test
    fun offlineNothingIsUploadedOrWritten() = runTest {
        val r = rig(online = false)
        assertEquals(PersonalAuditOutcome.Offline("Connect to the internet to change this"), r.editor.save(session, draft))
        assertTrue(r.store.puts.isEmpty())
        assertTrue(r.sink.written.isEmpty())
    }

    /** RULEBOOK §2 (1.190.0, point 64): a personal audit waits for a signal under the same name as a job's. */
    @Test
    fun withoutASignalItIsCheckedThenKeptWithItsPhotos() = runTest {
        val asked = mutableListOf<JsonElement>()
        val engine = CannedEngine(answers() + ("offlineAvailability" to { a: JsonArray -> asked += a[0]; JsonPrimitive("allowedOffline") }))
        val sink = FakeSink()
        val store = FakeStore()
        val kept = mutableListOf<Pair<SiteAuditDraft, Map<String, File>>>()
        var room = true
        val editor = PersonalSiteAuditEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), StorageUploader(engine, store, Dispatchers.IO), OfflineGate(engine), MutableStateFlow(false),
            nowMs = { 1_000L }, newId = { "audit1" }, afterwards = cancelledAtEnd(CoroutineScope(SupervisorJob() + Dispatchers.Default)), keep = { _, audit, photos -> if (room) kept += audit to photos; room },
        )
        assertEquals(PersonalAuditOutcome.Kept, editor.save(session, draft))
        assertEquals("site_audit.submit", asked.distinct().single().jsonPrimitive.content)
        val (audit, photos) = kept.single()
        assertEquals(draft.photos.associate { it.id to it.source.file }, photos)
        assertTrue(audit.personal && audit.submitted)
        assertEquals(listOf("audit1", "J-1", "Shop", "2026-12-11", "Pat Paye", 1_000L), audit.run { listOf(id, job!!.jobNumber, job!!.siteName, date, authorName, createdAtMs) })
        assertEquals(listOf(0 to "Door", 1 to "Window"), audit.items.map { it.place to it.title })
        assertEquals(listOf(1_796_000_000_000L), audit.items.map { it.takenAtMs }.distinct())
        room = false
        assertEquals(PersonalAuditOutcome.NotKept, editor.save(session, draft))
        limitError = "Title can be up to 120 characters (130 now)."
        assertTrue(editor.save(session, draft) is PersonalAuditOutcome.Refused)
        assertTrue(store.puts.isEmpty() && sink.written.isEmpty())
    }

    @Test
    fun theShapeIsCheckedBeforeAnyUpload() = runTest {
        shapeError = "Each photo needs a title before the audit can be saved."
        val r = rig()
        assertEquals(PersonalAuditOutcome.Refused("Each photo needs a title before the audit can be saved."), r.editor.save(session, draft))
        assertTrue(r.store.puts.isEmpty())
        // The shape check had no path context and items as { id, title } only, as iOS `submit`.
        val shape = validations.first()
        assertEquals(JsonNull, shape[1])
        assertEquals(listOf("id", "title"), shape[0].jsonObject["items"]!!.jsonArray.first().jsonObject.keys.toList())
        assertEquals("", shape[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun aPhotoFieldOverItsLimitIsRefusedBeforeAnyUpload() = runTest {
        limitError = "Title can be up to 120 characters (130 now)."
        val r = rig()
        assertEquals(PersonalAuditOutcome.Refused("Title can be up to 120 characters (130 now)."), r.editor.save(session, draft))
        assertTrue(r.store.puts.isEmpty())
    }

    @Test
    fun eachPhotoGoesToItsOwnPathThenTheBuildersDocumentIsWrittenWithServerCreatedAt() = runTest {
        val r = rig()
        val progress = mutableListOf<PersonalAuditProgress>()
        val outcome = r.editor.save(session, draft) { progress += it }
        assertEquals(PersonalAuditOutcome.Saved("audit1"), outcome)
        assertEquals(
            listOf("organizations/org1/personalSiteAudits/u1/audit1/u1_1000.jpg", "organizations/org1/personalSiteAudits/u1/audit1/u1_1001.jpg"),
            r.store.puts,
        )
        assertEquals(listOf(PersonalAuditProgress.Uploading(1, 2), PersonalAuditProgress.Uploading(2, 2), PersonalAuditProgress.Saving), progress)
        // The final check ran with the owner's context.
        assertEquals(obj("organizationId" to "org1", "ownerUserId" to "u1"), validations.last()[1])
        val input = built.single()
        assertEquals("u1", input["ownerUserId"]!!.jsonPrimitive.content)
        assertEquals("org1", input["organizationId"]!!.jsonPrimitive.content)
        val items = input["draft"]!!.jsonObject["items"]!!.jsonArray.map { it.jsonObject }
        assertEquals("organizations/org1/personalSiteAudits/u1/audit1/u1_1000.jpg", items[0]["imagePath"]!!.jsonPrimitive.content)
        assertEquals(1_796_000_000_000L, items[0]["takenAtMs"]!!.jsonPrimitive.long)
        val (path, fields, merge) = r.sink.sets.single()
        assertEquals("organizations/org1/personalSiteAudits/audit1", path)
        assertEquals(false, merge)
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("General", fields["type"])
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun noDocumentFromTheBuilderWritesNothingAndDeletesTheUploads() = runTest {
        builds = false
        val r = rig()
        assertEquals(PersonalAuditOutcome.NotSaveable, r.editor.save(session, draft))
        assertTrue(r.sink.written.isEmpty())
        assertEquals(r.store.puts, r.store.deletes)
    }

    @Test
    fun aServerRefusalDeletesTheUploadsTheRulebookAllows() = runTest {
        val r = rig()
        r.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertTrue(r.editor.save(session, draft) is PersonalAuditOutcome.Failed)
        assertEquals(r.store.puts, r.store.deletes)
        assertTrue("fileDeletePermission asked", "fileDeletePermission" in r.engine.calls)
    }

    /**
     * Known issue #128: no answer in 15 s is "waiting for the server" and the photos the held audit names are kept; a late
     * confirmation keeps them, a late refusal deletes them as a refusal in time does (`fileDeletePermission`).
     */
    @Test
    fun aServerThatDoesNotAnswerKeepsThePhotosUntilItsLateAnswer() = runTest {
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope)
        r.sink.answerAtOnce = null
        val waiting = r.editor.save(session, draft) as PersonalAuditOutcome.WaitingForServer
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        assertEquals(2, r.store.puts.size)
        assertTrue(r.store.deletes.isEmpty())
        r.sink.finish!!(null)
        assertEquals(PersonalAuditOutcome.Saved("audit1"), waiting.confirmation.outcome())
        runCurrent()
        assertTrue(r.store.deletes.isEmpty())

        val refused = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope)
        refused.sink.answerAtOnce = null
        val held = refused.editor.save(session, draft) as PersonalAuditOutcome.WaitingForServer
        assertTrue(refused.store.deletes.isEmpty())
        refused.sink.finish!!(Refusal("permission-denied"))
        assertTrue(held.confirmation.outcome() is PersonalAuditOutcome.Failed)
        runCurrent()
        assertEquals(refused.store.puts, refused.store.deletes)
    }

    /**
     * Known issue #128: the form closed (the save cancelled) after the audit was sent but before the server answered.
     * The photos are kept while Firestore holds it; the late refusal, followed app-wide, deletes them.
     */
    @Test
    fun aFormClosedBeforeTheServerAnswersStillDeletesThePhotosOnALateRefusal() = runTest {
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope)
        r.sink.answerAtOnce = null
        val save = async { r.editor.save(session, draft) }
        runCurrent()
        assertEquals(2, r.store.puts.size)
        assertEquals(1, r.sink.sets.size)
        save.cancel()
        runCurrent()
        assertTrue("cancelled within the 15 s", save.isCancelled)
        assertTrue("kept while Firestore holds the audit", r.store.deletes.isEmpty())
        r.sink.finish!!(Refusal("permission-denied"))
        runCurrent()
        assertEquals(r.store.puts, r.store.deletes)
    }

    /** Known issue #128: a late refusal that comes after someone else signed in deletes nothing (it would run as them). */
    @Test
    fun aLateRefusalAfterAnotherPersonSignedInDeletesNothing() = runTest {
        var signedIn: String? = "u1"
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope, signedInUid = { signedIn })
        r.sink.answerAtOnce = null
        val waiting = r.editor.save(session, draft) as PersonalAuditOutcome.WaitingForServer
        signedIn = "u2"
        r.sink.finish!!(Refusal("permission-denied"))
        assertTrue(waiting.confirmation.outcome() is PersonalAuditOutcome.Failed)
        runCurrent()
        // The clean-up ran (it asked the rulebook which photos may go), so "nothing deleted" is the check's doing.
        assertTrue("the clean-up ran", "fileDeletePermission" in r.engine.calls)
        assertTrue(r.store.deletes.isEmpty())
    }

    /**
     * Known issue #128 (#172 review L3): someone else signs in after the clean-up asked the rulebook
     * (`taskViewerRole`, `fileDeletePermission`) but before it deletes: nothing is deleted.
     *
     * A regression guard, not a fail-without-fix test: the code before #181 also checked the session once, after
     * these rulebook calls, so it already passed this. It keeps the check from moving before the rulebook calls.
     */
    @Test
    fun someoneSigningInWhileTheCleanUpAsksTheRulebookStopsTheDelete() = runTest {
        var signedIn: String? = "u1"
        onPermission = { signedIn = "u2" }
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope, signedInUid = { signedIn })
        r.sink.answerAtOnce = null
        val waiting = r.editor.save(session, draft) as PersonalAuditOutcome.WaitingForServer
        assertEquals("u1", signedIn)
        r.sink.finish!!(Refusal("permission-denied"))
        assertTrue(waiting.confirmation.outcome() is PersonalAuditOutcome.Failed)
        runCurrent()
        assertTrue("the clean-up asked the rulebook", "taskViewerRole" in r.engine.calls && "fileDeletePermission" in r.engine.calls)
        assertTrue(r.store.deletes.isEmpty())
    }

    /** Known issue #128 (#172 review L2): who is signed in is checked before each photo, not once for them all. */
    @Test
    fun someoneSigningInBetweenTwoPhotosKeepsTheSecond() = runTest {
        var signedIn: String? = "u1"
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope, signedInUid = { signedIn })
        r.store.onDelete = { signedIn = "u2" }
        r.sink.answerAtOnce = null
        val waiting = r.editor.save(session, draft) as PersonalAuditOutcome.WaitingForServer
        assertEquals(2, r.store.puts.size)
        r.sink.finish!!(Refusal("permission-denied"))
        assertTrue(waiting.confirmation.outcome() is PersonalAuditOutcome.Failed)
        runCurrent()
        assertEquals(listOf(r.store.puts.first()), r.store.deletes)
    }

    @Test
    fun anUploadThatFailsStopsAndKeepsWhatTheRulebookDoesNotLetItDelete() = runTest {
        deletable = false
        val r = rig()
        r.store.failPut = 2
        assertEquals(PersonalAuditOutcome.Failed("This audit could not be saved. The server refused it."), r.editor.save(session, draft))
        assertTrue(r.sink.written.isEmpty())
        assertTrue(r.store.deletes.isEmpty())
    }

    /** `onStarting` recorded the second photo's path before its bytes were sent, so the half-sent object is deleted too. */
    @Test
    fun anUploadThatFailsPartWayIsDeletedBecauseOnStartingRecordedIt() = runTest {
        deletable = true
        val r = rig()
        r.store.failPut = 2
        assertEquals(PersonalAuditOutcome.Failed("This audit could not be saved. The server refused it."), r.editor.save(session, draft))
        assertTrue(r.sink.written.isEmpty())
        assertEquals(listOf("organizations/org1/personalSiteAudits/u1/audit1/u1_1000.jpg"), r.store.puts)
        assertEquals(
            listOf("organizations/org1/personalSiteAudits/u1/audit1/u1_1000.jpg", "organizations/org1/personalSiteAudits/u1/audit1/u1_1001.jpg"),
            r.store.deletes,
        )
    }

    /** Known issue #1549: given up after a minute with nothing sent; the photos already up are deleted, not waited for. */
    @Test
    fun aPhotoThatStandsStillIsGivenUp() = runTest {
        deletable = true
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope)
        r.store.hangPut = 2
        val outcome = withTimeoutOrNull(10 * 60_000L) { r.editor.save(session, draft) }
        assertEquals(PersonalAuditOutcome.Failed("Window stopped uploading. Check your connection and retry."), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertTrue(r.sink.written.isEmpty())
        runCurrent()
        assertEquals(2, r.store.puts.size)
        assertEquals(r.store.puts, r.store.deletes)
    }

    /** Holds `writeMetadataFields` (a suspension point inside `FirestoreWriter.create`, before the sink has the write). */
    private class HeldEngine(private val inner: CannedEngine) : RulebookEngine by inner {
        val reached = CompletableDeferred<Unit>()
        private val never = CompletableDeferred<Unit>()
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == "writeMetadataFields") {
                reached.complete(Unit)
                never.await()
            }
            return inner.call(function, args, memo)
        }
    }

    /** Cancelled after "Saving" but before the sink got the write: nothing was sent, so the photos are discarded. */
    @Test
    fun aCancelBeforeTheSinkHasTheWriteDiscardsThePhotos() = runTest {
        val canned = CannedEngine(answers())
        val engine = HeldEngine(canned)
        val sink = FakeSink()
        val store = FakeStore()
        val editor = PersonalSiteAuditEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), StorageUploader(engine, store, Dispatchers.Unconfined),
            OfflineGate(engine), MutableStateFlow(true), nowMs = { 1_000L }, newId = { "audit1" },
            afterwards = cancelledAtEnd(afterwardsScope()),
        )
        val saving = backgroundScope.async(Dispatchers.Unconfined) { editor.save(session, draft) }
        engine.reached.await()
        saving.cancel()
        runCatching { saving.await() }
        assertTrue(sink.written.isEmpty())
        assertEquals(2, store.puts.size)
        assertEquals(store.puts, store.deletes)
    }

    /** Once the sink has the write, a cancel keeps the photos: the document that names them is on its way. */
    @Test
    fun aCancelAfterTheSinkHasTheWriteKeepsThePhotos() = runTest {
        // Everything runs in place up to the wait for the server's answer, which never comes.
        val r = rig(io = Dispatchers.Unconfined)
        r.sink.answerAtOnce = null
        val saving = backgroundScope.async(Dispatchers.Unconfined) { r.editor.save(session, draft) }
        saving.cancel()
        runCatching { saving.await() }
        assertEquals(1, r.sink.sets.size)
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun noRulebookAnswerIsRulesUnavailable() = runTest {
        val engine = CannedEngine(answers() - "personalSiteAuditValidationError")
        val editor = PersonalSiteAuditEditor(
            engine, FirestoreWriter(engine, FakeSink(), PendingWrites()), StorageUploader(engine, FakeStore()),
            OfflineGate(engine), MutableStateFlow(true), afterwards = cancelledAtEnd(afterwardsScope()),
        )
        assertEquals(PersonalAuditOutcome.RulesUnavailable, editor.save(session, draft))
    }

    /** Known issue #78: "11 Dec 2026, 14:05", as the iPhone and the website say it. Before the fix it was the day alone. */
    @Test
    fun takenTextsAreTheRulebooksWordsForTheMomentWithItsTime() = runTest {
        val asked = mutableListOf<Pair<Long, String>>()
        val engine = CannedEngine(
            mapOf("siteAuditPhotoStampText" to { a -> asked += a[0].jsonPrimitive.content.toLong() to a[1].jsonPrimitive.content; JsonPrimitive("11 Dec 2026, 14:05") }),
        )
        assertEquals(listOf("11 Dec 2026, 14:05", ""), personalAuditTakenTexts(engine, listOf(1_000L, null), "Europe/London"))
        // The moment goes in with the organisation's zone, never the phone's.
        assertEquals(listOf(1_000L to "Europe/London"), asked)
    }

    /** Known issue #117: a moment the rulebook has no words for is no answer (null, "Couldn't load the rules"), not a blank "Taken" text. */
    @Test
    fun aMomentWithoutWordsIsNoAnswerNotABlankTakenText() = runTest {
        for (answer in listOf(JsonNull, JsonPrimitive(""))) {
            assertNull(personalAuditTakenTexts(CannedEngine(mapOf("siteAuditPhotoStampText" to { _ -> answer })), listOf(1_000L, null), "Europe/London"))
        }
    }
}
