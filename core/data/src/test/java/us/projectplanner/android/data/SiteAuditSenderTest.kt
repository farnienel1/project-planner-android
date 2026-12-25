package us.projectplanner.android.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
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
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Saving a new site audit on a job (parity A53, RULEBOOK §29 "Saving never loses an audit") against hand-canned rulebook
 * answers: it is on the phone before anything is sent, each photo goes to its own name and is never sent twice, the audit
 * is written once and never over one that is there, and whatever is not sent stays with Retry and Discard. The real
 * answers: `SiteAuditRulesTest`; the real security rules: `SiteAuditRulesEmulatorTest` (both emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteAuditSenderTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var failing: String? = null
        var hangs = false
        /** While set, a put does not stop even when it is cancelled. */
        var stuck: CompletableDeferred<Unit>? = null
        override suspend fun put(path: String, file: File, contentType: String) {
            puts += path
            stuck?.let { withContext(NonCancellable) { it.await() } }
            if (hangs) awaitCancellation()
            failing?.let { if (path.endsWith(it)) throw IllegalStateException("Storage refused") }
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private val folder = Files.createTempDirectory("site-audit-drafts").toFile()

    @After fun clear() { folder.deleteRecursively() }

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())
    private fun text(value: String?) = JsonPrimitive(value)

    private val user = obj("id" to text("u1"), "role" to text("operative"))
    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", user, user)
    private val owner = SiteAuditDraftOwner(session)

    private var mayAdd: JsonElement = JsonPrimitive(true)
    private var builds = true

    /** `uploadAllowed`'s cap on a photo, in bytes. */
    private var cap = Long.MAX_VALUE
    private var mayDelete: (String) -> Boolean = { true }
    private val built = mutableListOf<JsonArray>()

    private fun answers(): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
        "canOpenSiteAudit" to { _ -> mayAdd },
        "offlineAvailability" to { a -> text(if (a[0].jsonPrimitive.content == "site_audit.submit") "allowedOffline" else "onlineOnly") },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonNull },
        "photoPrepareRefusal" to { _ -> JsonNull },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> text("image/jpeg") },
        "uploadAllowed" to { a ->
            val kind = a[0].jsonObject["kind"]!!.jsonPrimitive.content
            if (kind == "site_audit_photo" && a[0].jsonObject["sizeBytes"]!!.jsonPrimitive.long > cap) obj("allowed" to JsonPrimitive(false), "reason" to text("size"), "message" to text("This file is too large."))
            else if (kind == "site_audit_photo") obj("allowed" to JsonPrimitive(true), "contentType" to text("image/jpeg"))
            else obj("allowed" to JsonPrimitive(false), "reason" to text("kind"), "message" to text("wrong kind $kind"))
        },
        "uploadFileExtension" to { _ -> text("jpg") },
        "siteAuditPhotoObjectPath" to { a ->
            val i = a[0].jsonObject
            fun v(key: String) = i[key]!!.jsonPrimitive.content
            text("organizations/${v("organizationId")}/siteAudits/${v("kind")}/${v("auditId")}/${v("userId")}_${i["createdAtMs"]!!.jsonPrimitive.long + i["index"]!!.jsonPrimitive.long}.${v("extension")}")
        },
        // As the rulebook: photos first, then their titles, then the day (its job name is only the placeholder).
        "personalSiteAuditValidationError" to { a ->
            val draft = a[0].jsonObject
            val items = draft["items"]!!.jsonArray
            when {
                draft["jobName"]!!.jsonPrimitive.content.isBlank() -> text("Enter a job name.")
                items.isEmpty() -> text("Add at least one photo.")
                items.any { it.jsonObject["title"]!!.jsonPrimitive.content.isBlank() } -> text("Each photo needs a title before the audit can be saved.")
                draft["date"]!!.jsonPrimitive.content.length != 10 -> text("Enter a valid audit date.")
                else -> JsonNull
            }
        },
        "siteAuditFieldLimitError" to { a ->
            a[0].jsonObject.entries.firstOrNull { (_, v) -> v.jsonPrimitive.content.length > 20 }?.let { text("${it.key} is too long.") } ?: JsonNull
        },
        "organizationDayStartMs" to { a -> if (a[0].jsonPrimitive.content == "2026-12-24") JsonPrimitive(1_798_070_400_000) else JsonNull },
        "parseSiteAuditDocument" to { a -> a[1] },
        "siteAuditWriteFields" to { a -> built += a; if (builds) obj("set" to a[1], "remove" to JsonArray(emptyList())) else JsonNull },
        "taskViewerRole" to { _ -> obj("isAdmin" to JsonPrimitive(false)) },
        "fileDeletePermission" to { a -> obj("allowed" to JsonPrimitive(mayDelete(a.toString()))) },
    )

    private inner class Rig(test: TestScope, online: Boolean = true, var signedIn: String? = "u1", photoLimitMs: Long = SiteAuditSender.PHOTO_LIMIT_MS, retry: suspend (Int) -> Long? = { null }) {
        private val dispatcher = UnconfinedTestDispatcher(test.testScheduler)
        val engine = CannedEngine(answers())
        val sink = FakeSink()
        val objects = FakeStore()
        val online = MutableStateFlow(online)
        val drafts = SiteAuditDraftStore({ folder }, dispatcher)
        /** What the server says of the audit's document; null: the read fails. */
        var read: DocumentRead = DocumentRead.Missing
        /** Storage's link for a path; null: there is none (nothing stored, or no connection). */
        var link: (String) -> String? = { "https://files.test/$it" }
        val sender = SiteAuditSender(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
            object : DocumentReader {
                override suspend fun serverThenCache(path: String): DocumentRead = error("only the server's word counts")
                override suspend fun serverOnly(path: String): DocumentRead = read
            },
            StorageUploader(engine, objects, dispatcher), { link(it) ?: throw IllegalStateException("no such object") }, OfflineGate(engine), this.online,
            drafts, CoroutineScope(test.backgroundScope.coroutineContext + dispatcher), { signedIn }, nowMs = { 5_000L }, photoLimitMs = photoLimitMs, retryDelayMs = retry,
        )

        fun state(id: String = "A1") = sender.states.value[id]
        suspend fun kept() = drafts.drafts(owner).first()
    }

    private suspend fun Rig.item(id: String, place: Int, title: String = "Door"): SiteAuditDraftItem {
        val file = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }
        val name = drafts.addPhoto(owner, "A1", id, file)!!
        return SiteAuditDraftItem(id, name, "camera.jpg", takenAtMs = 1_798_100_000_000 + place, place = place, title = title, comments = "Sticks", assignee = "Pat Paye", location = "Front", annotations = "Top hinge")
    }

    private suspend fun Rig.draft(vararg items: SiteAuditDraftItem) = SiteAuditDraft(
        "A1", "Snags", "2026-12-24", "Pat Paye", SiteAuditDraftJob("p1", "projects", "J-1", "High Street"), " Plant room ", items.toList(), nextPlace = items.size,
    )

    private suspend fun Rig.twoPhotos() = draft(item("I1", 0), item("I2", 1, "Window"))
    private val document = "organizations/org1/siteAudits/A1"

    @Test fun anAuditIsSentPhotoByPhotoThenWrittenOnce() = runTest {
        val r = Rig(this)
        assertEquals(SiteAuditSubmit.Kept, r.sender.submit(session, r.twoPhotos()))
        assertEquals(SiteAuditSendState.Saved, r.state())
        val names = listOf("organizations/org1/siteAudits/project/A1/u1_5000.jpg", "organizations/org1/siteAudits/project/A1/u1_5001.jpg")
        assertEquals(names, r.objects.puts)
        // Nothing before it to compare with: a new document.
        assertEquals(JsonNull, built.single()[0])
        val (path, fields) = r.sink.committed.single().single()
        assertEquals(document, path)
        fields!!
        assertEquals(
            mapOf(
                "id" to "A1", "organizationId" to "org1", "projectId" to "p1", "projectJobNumber" to "J-1", "projectName" to "High Street", "type" to "Snags",
                "customTitle" to "Plant room", "authorName" to "Pat Paye", "date" to "TIMESTAMP(1798070400000)", "createdAt" to "TIMESTAMP(5000)",
                "createdByUserId" to "u1", "visibleToOperatives" to true, "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            fields - "items",
        )
        assertEquals(
            mapOf(
                "id" to "I1", "title" to "Door", "location" to "Front", "assignee" to "Pat Paye", "comments" to "Sticks", "annotations" to "Top hinge",
                "imageURL" to "https://files.test/${names[0]}", "imageCapturedAt" to "TIMESTAMP(1798100000000)", "createdAt" to "TIMESTAMP(1798100000000)",
            ),
            (fields["items"] as List<*>).first(),
        )
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
        assertEquals("nothing of it stays on the phone", 0, folder.walkTopDown().count { it.isFile })
    }

    /** P131 (b): a photo is drawn smaller before it is kept, so the cap is for the photo as it is sent, not as it was picked. */
    @Test fun aPhotoOverTheCapMayBePickedButNotSent() = runTest {
        cap = 3
        val r = Rig(this)
        val large = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }
        assertEquals(UploadCheckResult.Allowed("image/jpeg"), r.sender.checkPhoto(UploadSource(large, "camera.jpg", null, photo = true)))
        assertNull(r.sender.checkPhotoBeforeCopy("camera.jpg", "image/jpeg", 4))
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.NotSent("This file is too large."), r.state())
        assertEquals(emptyList<String>(), r.objects.puts)
    }

    @Test fun whatTheRulebookRefusesIsNeitherKeptAsSubmittedNorSent() = runTest {
        val r = Rig(this)
        val good = r.twoPhotos()
        val cases = listOf(
            good.copy(items = emptyList()) to "Add at least one photo.",
            good.copy(items = good.items.map { if (it.id == "I2") it.copy(title = " ") else it }) to "Each photo needs a title before the audit can be saved.",
            good.copy(date = "") to "Enter a valid audit date.",
            good.copy(customTitle = "x".repeat(21)) to "customTitle is too long.",
            good.copy(items = good.items.map { it.copy(annotations = "x".repeat(21)) }) to "annotations is too long.",
        )
        for ((draft, words) in cases) assertEquals(SiteAuditSubmit.Refused(words), r.sender.submit(session, draft))
        assertEquals(SiteAuditSubmit.NotAllowed, r.sender.submit(session, good.copy(job = null)))
        mayAdd = JsonPrimitive(false)
        assertEquals(SiteAuditSubmit.NotAllowed, r.sender.submit(session, good))
        mayAdd = JsonNull
        assertEquals(SiteAuditSubmit.RulesUnavailable, r.sender.submit(session, good))
        assertTrue(r.objects.puts.isEmpty())
        assertTrue(r.sink.written.isEmpty() && r.sink.committed.isEmpty())
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
    }

    @Test fun offlineItIsKeptAndGoesByItselfWhenTheConnectionIsBack() = runTest {
        val r = Rig(this, online = false)
        assertEquals(SiteAuditSubmit.Kept, r.sender.submit(session, r.twoPhotos()))
        assertEquals(SiteAuditSendState.Waiting, r.state())
        assertTrue(r.objects.puts.isEmpty())
        assertEquals(5_000L, r.kept().single().submittedAtMs)
        r.online.value = true
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals(1, r.sink.committed.size)
    }

    /** The app was closed meanwhile: opening it again as that person sends what waits, and leaves a draft being written alone. */
    @Test fun whatWaitsIsSentWhenThatPersonOpensTheAppAgain() = runTest {
        val before = Rig(this, online = false)
        before.sender.submit(session, before.twoPhotos())
        before.drafts.save(owner, before.draft().copy(id = "A2"))
        val r = Rig(this)
        r.sender.sendWaiting(session)
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals(listOf("A2"), r.kept().map { it.id })
        assertNull(r.state("A2"))
    }

    @Test fun aPhotoThatFailsIsTheOnlyOneSentAgainAndUnderTheSameName() = runTest {
        val r = Rig(this)
        r.objects.failing = "5001.jpg"
        r.link = { path -> "https://files.test/$path".takeUnless { path.endsWith("5001.jpg") } }
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.NotSent("Storage refused"), r.state())
        assertTrue(r.sink.committed.isEmpty())
        assertEquals(listOf(true, false), r.kept().single().items.map { it.imageUrl != null })
        r.objects.failing = null
        r.link = { "https://files.test/$it" }
        r.sender.retry(session, "A1")
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals(listOf("5000.jpg", "5001.jpg", "5001.jpg"), r.objects.puts.map { it.substringAfter("u1_") })
    }

    /** iOS `OutboxRetryPolicy.shouldKeepRetrying` counts queued audits: a weak signal often never reports the connection going. */
    @Test fun anAuditThatFailedIsTriedAgainOnTheTimerWithGrowingWaits() = runTest {
        val minute = 60_000L
        val r = Rig(this, retry = { pass -> listOf(1, 2, 5).getOrElse(pass) { 10 } * minute })
        r.objects.failing = "5000.jpg"
        r.link = { null }
        r.sender.submit(session, r.draft(r.item("I1", 0)))
        assertEquals(1, r.sender.waiting.value)
        assertEquals(1, r.objects.puts.size)
        advanceTimeBy(minute + 1)
        assertEquals("after a minute", 2, r.objects.puts.size)
        advanceTimeBy(minute)
        assertEquals("then after two", 2, r.objects.puts.size)
        advanceTimeBy(minute)
        assertEquals(3, r.objects.puts.size)
        r.online.value = false
        advanceTimeBy(5 * minute)
        assertEquals("not offline", 3, r.objects.puts.size)
        r.objects.failing = null
        r.link = { "https://files.test/$it" }
        r.online.value = true
        assertEquals("saved once the connection is back", SiteAuditSendState.Saved, r.state())
        assertEquals(0, r.sender.waiting.value)
        advanceTimeBy(60 * minute)
        assertEquals("nothing waits: the timer has stopped", 4, r.objects.puts.size)
    }

    @Test fun retryNowTriesEveryWaitingAuditAndReturnsOnceTried() = runTest {
        val r = Rig(this)
        r.objects.failing = "5000.jpg"
        r.link = { null }
        r.sender.submit(session, r.draft(r.item("I1", 0)))
        r.sender.sendAll()
        assertEquals(2, r.objects.puts.size)
        assertEquals(1, r.sender.waiting.value)
    }

    /**
     * Only the open person's audits in the open organisation are "waiting": they are the ones Sync now can send. One left in
     * another organisation is still a draft the sign-out deletes, and is said there.
     */
    @Test fun afterAChangeOfOrganisationTheOthersAuditIsADraftNotAChangeWaiting() = runTest {
        val r = Rig(this)
        r.objects.failing = "5000.jpg"
        r.link = { null }
        r.sender.sendWaiting(session)
        r.sender.submit(session, r.draft(r.item("I1", 0)))
        assertEquals(1 to 0, r.sender.waiting.value to r.sender.draftCount())
        r.sender.sendWaiting(session.copy(organizationId = "org2"))
        assertEquals(0 to 1, r.sender.waiting.value to r.sender.draftCount())
        r.sender.sendAll()
        assertEquals("Sync now never sends it from here", 1, r.objects.puts.size)
        r.sender.sendWaiting(session)
        assertEquals("back there it is tried again", 2, r.objects.puts.size)
        assertEquals(1 to 0, r.sender.waiting.value to r.sender.draftCount())
    }

    /** A sign-out the app makes itself clears nothing here: the next person's count is their own. */
    @Test fun theNextPersonNeverInheritsTheCount() = runTest {
        val r = Rig(this)
        r.objects.failing = "5000.jpg"
        r.link = { null }
        r.sender.submit(session, r.draft(r.item("I1", 0)))
        assertEquals(1, r.sender.waiting.value)
        r.signedIn = "u2"
        r.drafts.save(SiteAuditDraftOwner("u2", "org1"), r.draft().copy(id = "B1"))
        assertEquals("before their pages open, too", 1, r.sender.draftCount())
        r.sender.sendWaiting(session.copy(uid = "u2"))
        assertEquals(0 to 1, r.sender.waiting.value to r.sender.draftCount())
        r.signedIn = "u1"
        r.sender.sendWaiting(session)
        assertEquals("the first person's audit is still kept for them", 1 to 0, r.sender.waiting.value to r.sender.draftCount())
    }

    /** Storage refuses a second photo at a name: when that very photo is there, the first answer was only lost. */
    @Test fun aPhotoThatIsAlreadyThereCountsAsSent() = runTest {
        val r = Rig(this)
        r.objects.failing = "5000.jpg"
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.Saved, r.state())
    }

    @Test fun aPhotoThatNeverFinishesStopsTheTryAndKeepsTheAudit() = runTest {
        val r = Rig(this, photoLimitMs = 1_000)
        r.objects.hangs = true
        r.link = { null }
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.Uploading(1, 2), r.state())
        advanceTimeBy(1_001)
        assertEquals(SiteAuditSendState.NotSent(), r.state())
        assertEquals(1, r.kept().size)
    }

    @Test fun anAuditAlreadySavedIsNeverWrittenAgain() = runTest {
        val r = Rig(this)
        r.sink.docs[document] = obj("customTitle" to text("Changed since"))
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals(text("Changed since"), r.sink.docs.getValue(document)["customTitle"])
        assertTrue(r.sink.committed.single().isEmpty())
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
    }

    @Test fun aLostReplyWritesItOnce() = runTest {
        val r = Rig(this)
        r.sink.lostReplies += null
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals(listOf(1, 0), r.sink.committed.map { it.size })
    }

    @Test fun aServerRefusalKeepsItUntilRetryOrDiscard() = runTest {
        val r = Rig(this)
        r.sink.transactionErrors += Refusal("permission-denied")
        r.sender.submit(session, r.twoPhotos())
        assertTrue("got ${r.state()}", r.state() is SiteAuditSendState.NotSent)
        assertEquals(1, r.kept().size)
        mayDelete = { "5000.jpg" in it }
        r.sender.discard(session, "A1")
        assertNull(r.state())
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
        assertEquals("only what the rulebook lets this person delete", listOf("5000.jpg"), r.objects.deletes.map { it.substringAfter("u1_") })
    }

    /** A saved audit's photos are never deleted, nor when the server did not say whether it was saved. */
    @Test fun discardLeavesThePhotosOfAnAuditThatMayBeSaved() = runTest {
        for (read in listOf(DocumentRead.Found(emptyMap(), fromCache = false), DocumentRead.Failed(IllegalStateException("offline")))) {
            val r = Rig(this)
            r.sink.transactionErrors += Refusal("unavailable")
            r.read = read
            r.sender.submit(session, r.twoPhotos())
            r.sender.discard(session, "A1")
            assertTrue(r.objects.deletes.isEmpty())
            assertEquals(emptyList<SiteAuditDraft>(), r.kept())
        }
    }

    @Test fun noFieldsFromTheRulebookWritesNothing() = runTest {
        builds = false
        val r = Rig(this)
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.NotSent(rulesUnavailable = true), r.state())
        assertTrue(r.sink.committed.isEmpty())
        assertEquals(1, r.kept().size)
    }

    @Test fun nothingIsSentAsSomebodyElse() = runTest {
        val r = Rig(this, signedIn = "u2")
        r.sender.submit(session, r.twoPhotos())
        assertTrue(r.objects.puts.isEmpty())
        assertTrue(r.sink.committed.isEmpty())
        assertEquals("kept for when they are back", 1, r.kept().size)
    }

    @Test fun aSendThatDoesNotStopNeverHoldsTheSignOut() = runTest {
        val r = Rig(this)
        val stuck = CompletableDeferred<Unit>()
        r.objects.stuck = stuck
        r.sender.submit(session, r.twoPhotos())
        val start = testScheduler.currentTime
        val signOut = launch { r.sender.clearOnSignOut() }
        advanceTimeBy(6_000)
        assertTrue("still waiting after ${testScheduler.currentTime - start} ms", signOut.isCompleted)
        assertEquals(0, r.sender.draftCount())
        r.signedIn = null
        stuck.complete(Unit)
        runCurrent()
        assertTrue(r.sink.committed.isEmpty())
        assertTrue(r.kept().isEmpty())
    }

    @Test fun aChosenSignOutStopsTheSendAndDeletesOnlyThatPersonsDrafts() = runTest {
        val r = Rig(this)
        r.objects.hangs = true
        r.sender.submit(session, r.twoPhotos())
        val other = SiteAuditDraftOwner("u2", "org1")
        r.drafts.save(other, r.draft().copy(id = "B1"))
        r.drafts.save(owner.copy(organizationId = "org2"), r.draft().copy(id = "A2"))
        assertEquals("the submitted one waits, the other is a draft", 1 to 1, r.sender.waiting.value to r.sender.draftCount())
        r.sender.clearOnSignOut()
        assertEquals(0, r.sender.draftCount())
        assertEquals(listOf("5000.jpg", "5001.jpg"), r.objects.deletes.map { it.substringAfter("u1_") })
        assertTrue(r.sink.committed.isEmpty())
        assertEquals(listOf("B1"), r.drafts.drafts(other).first().map { it.id })
        assertTrue(r.sender.states.value.isEmpty())
    }

    /** Known issue #696 (1): the PDF of an audit still waiting is what will be saved, with the photos of this phone. */
    @Test fun aWaitingAuditIsReadForItsPdfFromThePhone() = runTest {
        val r = Rig(this, online = false)
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.Waiting, r.state())
        val copies = Files.createTempDirectory("pdf-photos").toFile()
        var made = 0
        val ready = r.sender.forReport(session, "A1") { File(copies, "${made++}.photo") } as SiteAuditForReport.Ready
        assertEquals("p1", ready.job.id)
        val audit = ready.audit
        assertEquals(listOf("A1", "Snags", "J-1", "High Street", "Plant room", "Pat Paye"), listOf("id", "type", "projectJobNumber", "projectName", "customTitle", "authorName").map { audit[it]!!.jsonPrimitive.content })
        assertEquals("""{"seconds":1798070400,"nanoseconds":0}""", audit["date"].toString())
        assertEquals("""{"seconds":5,"nanoseconds":0}""", audit["createdAt"].toString())
        val items = audit["items"]!!.jsonArray.map { it.jsonObject }
        assertEquals("""{"seconds":1798100000,"nanoseconds":1000000}""", items[1]["imageCapturedAt"].toString())
        val photos = items.map { File(it["imageURL"]!!.jsonPrimitive.content) }
        assertEquals(copies.listFiles()!!.map { it.path }.toSet(), photos.map { it.path }.toSet())
        assertTrue(photos.all { it.length() == 4L })
        // Its own copies: deleting them after drawing leaves the waiting audit whole.
        photos.forEach { it.delete() }
        assertTrue(r.kept().single().items.all { r.drafts.photo(owner, "A1", it.photo).exists() })
        copies.deleteRecursively()
    }

    @Test fun anAuditThatLeftThePhoneHasNoPdfHereAndNothingIsLeftOver() = runTest {
        val r = Rig(this, online = false)
        val copies = Files.createTempDirectory("pdf-photos").toFile()
        var made = 0
        val ask: suspend () -> SiteAuditForReport = { r.sender.forReport(session, "A1") { File(copies, "${made++}.photo") } }
        assertEquals(SiteAuditForReport.Gone, ask())
        val draft = r.twoPhotos()
        r.sender.submit(session, draft)
        // One of its photos cannot be read: no half PDF, and the photo already copied goes.
        assertTrue(r.drafts.photo(owner, "A1", draft.items[1].photo).delete())
        assertEquals(SiteAuditForReport.Gone, ask())
        assertEquals(2, made)
        assertEquals(0, copies.listFiles()!!.size)
        copies.deleteRecursively()
    }
}
