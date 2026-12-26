package us.projectplanner.android.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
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
import kotlinx.serialization.json.Json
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
import us.projectplanner.android.rulebook.Answered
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
        val bytes = mutableListOf<List<Byte>>()
        val deletes = mutableListOf<String>()
        var failing: String? = null
        var hangs = false
        /** While set, a put does not stop even when it is cancelled. */
        var stuck: CompletableDeferred<Unit>? = null
        /** A weak signal: some more of a photo goes up this many times, 50 seconds apart. */
        var slowly = 0
        override suspend fun put(path: String, file: File, contentType: String, onSent: (Long) -> Unit) {
            repeat(slowly) { delay(50_000); onSent(it + 1L) }
            put(path, file, contentType)
        }
        override suspend fun put(path: String, file: File, contentType: String) {
            puts += path
            bytes += file.readBytes().toList()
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

    /** The zones an audit's day was asked for. */
    private val dayZones = mutableListOf<JsonElement>()

    private fun answers(): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
        "canOpenSiteAudit" to { _ -> mayAdd },
        "offlineAvailability" to { a -> text(if (a[0].jsonPrimitive.content == "site_audit.submit") "allowedOffline" else "onlineOnly") },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonNull },
        "photoPrepareRefusal" to { _ -> JsonNull },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { a -> text(if ((a[0] as JsonArray).firstOrNull()?.jsonPrimitive?.content == "71") "image/heic" else "image/jpeg") },
        "SITE_AUDIT_PHOTO_SPEC" to { _ -> obj("maxLongEdge" to JsonPrimitive(1920), "quality" to JsonPrimitive(0.85)) },
        "siteAuditPhotoStampText" to { a -> text("stamp ${a[0].jsonPrimitive.content} ${a[1].jsonPrimitive.content}") },
        "uploadAllowed" to { a ->
            val kind = a[0].jsonObject["kind"]!!.jsonPrimitive.content
            if (kind == "personal_site_audit") obj("allowed" to JsonPrimitive(true), "contentType" to text("image/jpeg"))
            else if (kind == "site_audit_photo" && a[0].jsonObject["sizeBytes"]!!.jsonPrimitive.long > cap) obj("allowed" to JsonPrimitive(false), "reason" to text("size"), "message" to text("This file is too large."))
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
        "PERSONAL_SITE_AUDITS_COLLECTION" to { _ -> text("personalSiteAudits") },
        "personalSiteAuditWriteFields" to { a ->
            val i = a[0].jsonObject
            if (builds) obj("ownerUserId" to i["ownerUserId"]!!, "jobName" to i["draft"]!!.jsonObject["jobName"]!!, "items" to i["draft"]!!.jsonObject["items"]!!) else JsonNull
        },
        "siteAuditFieldLimitError" to { a ->
            a[0].jsonObject.entries.firstOrNull { (_, v) -> v.jsonPrimitive.content.length > 20 }?.let { text("${it.key} is too long.") } ?: JsonNull
        },
        "organizationDayStartMs" to { a -> dayZones += a[1]; if (a[0].jsonPrimitive.content == "2026-12-24") JsonPrimitive(1_798_070_400_000) else JsonNull },
        "parseSiteAuditDocument" to { a -> a[1] },
        "siteAuditWriteFields" to { a ->
            built += a
            val before = a[0] as? JsonObject
            if (builds) obj("set" to JsonObject(a[1].jsonObject.filter { (key, value) -> before == null || before[key] != value }), "remove" to JsonArray(emptyList())) else JsonNull
        },
        "taskViewerRole" to { _ -> obj("isAdmin" to JsonPrimitive(false)) },
        "fileDeletePermission" to { a -> obj("allowed" to JsonPrimitive(mayDelete(a.toString()))) },
        // What a manager may do; from anybody else a new audit is visible.
        "siteAuditVisibilityToSave" to { a ->
            val i = a[0].jsonObject
            if (i["user"]!!.jsonObject["role"] == text("manager")) i["chosen"]!! else i["stored"]!!.takeIf { it != JsonNull } ?: JsonPrimitive(true)
        },
        "canEditSiteAudit" to { a -> JsonPrimitive(mayEdit && a[0].jsonObject["createdByUserId"] == text("u1")) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> text("Connect to the internet to change this") },
        "EDIT_OF_MISSING_DOCUMENT_MESSAGE" to { _ -> text("This was deleted on another device.") },
        "siteAuditEditError" to { a ->
            val (opened, next) = listOf("opened", "next").map { a[0].jsonObject[it]!!.jsonObject["items"]!!.jsonArray }
            when {
                next.isEmpty() && opened.isNotEmpty() -> text(noPhotos)
                next.any { it.jsonObject["title"] == text("") } -> text("Each photo needs a title before the audit can be saved.")
                else -> JsonNull
            }
        },
        // As the contract samples "with the photos: …" (web `siteAuditEdit.samples.ts`), for the title and the photo of an item.
        "siteAuditEditFields" to { a ->
            val i = a[0].jsonObject.also { changesAsked += it }
            fun rows(key: String) = i[key]!!.jsonArray.associate { it.jsonObject["id"]!! to it.jsonObject }
            fun words(row: JsonObject) = row.filterKeys { it in setOf("title", "location", "comments", "assignee", "annotations") }
            fun photo(row: JsonObject) = JsonObject(row.filterKeys { it == "imageURL" || it == "imageCapturedAt" })
            val (before, now) = rows("itemsOpened") to rows("itemsNow")
            // What each item brings: an added one all of it, another one its new title and its new photo.
            val changes = now.mapValues { (id, row) ->
                val was = before[id] ?: return@mapValues JsonObject(words(row) + photo(row) + mapOf("id" to id, "createdAt" to row["createdAt"]!!))
                JsonObject(
                    buildMap<String, JsonElement> {
                        if (was["title"] != row["title"]) put("title", row["title"]!!)
                        if (was["imageURL"] != row["imageURL"]) putAll(photo(row))
                    },
                )
            }
            val stored = i["stored"]!!.jsonObject["items"]!!.jsonArray.mapIndexed { index, row -> (row.jsonObject["id"] ?: text("row-$index")) to row.jsonObject }
            val kept = stored.filter { (id, _) -> id in now || id !in before }.map { (id, row) -> JsonObject(row + changes[id].orEmpty()) }
            val added = now.keys.filter { it !in before && stored.none { (id, _) -> id == it } }.map { changes.getValue(it) }
            val dropped = now.keys.filter { id -> id in before && changes.getValue(id).isNotEmpty() && stored.none { it.first == id } }
            val title = i["next"]!!.jsonObject["customTitle"]!!
            val day = i["next"]!!.jsonObject["dateKey"]!!
            val fields = buildMap<String, JsonElement> {
                if (title != i["opened"]!!.jsonObject["customTitle"]) put("customTitle", title)
                if (before.keys.any { it !in now } || changes.values.any { it.isNotEmpty() }) put("items", JsonArray(kept + added))
            }
            val emptied = (fields["items"] as? JsonArray)?.isEmpty() == true && stored.isNotEmpty()
            JsonObject(
                obj("fields" to JsonObject(fields), "dateKey" to if (day == i["opened"]!!.jsonObject["dateKey"]) JsonNull else day, "droppedItemIds" to JsonArray(dropped)) +
                    if (emptied) mapOf("error" to text(noPhotos)) else emptyMap(),
            )
        },
        "siteAuditDroppedItemsText" to { a -> if (a[0].jsonArray.isEmpty()) JsonNull else text(tookOff) },
    ) - unanswered

    private var mayEdit = true

    /** What `siteAuditEditFields` was asked. */
    private val changesAsked = mutableListOf<JsonObject>()
    private val noPhotos = "Add at least one photo."
    private val tookOff = "Somebody else took off an item you changed, so your change to it was not saved. The rest was saved."

    /** The functions the rulebook gives no answer for. */
    private var unanswered = emptySet<String>()

    private inner class Rig(test: TestScope, online: Boolean = true, var signedIn: String? = "u1", photoStallMs: Long = UPLOAD_STALL_MS, retry: suspend (Int) -> Long? = { null }) {
        private val dispatcher = UnconfinedTestDispatcher(test.testScheduler)
        val engine = CannedEngine(answers())
        val sink = FakeSink()
        val objects = FakeStore()
        val online = MutableStateFlow(online)
        val drafts = SiteAuditDraftStore({ folder }, dispatcher)
        /** Whether the phone can draw a photo again, and the dates it was asked to put on them. */
        var drawable = true
        val stamps = mutableListOf<String>()
        /** Only opening an audit may be shown the phone's copy; deleting a photo waits for the server's word. */
        var opens = false
        /** What the server says of the audit's document; null: the read fails. */
        var read: DocumentRead = DocumentRead.Missing
        /** What is read of a company that is not open; the companies asked about. */
        var access: suspend (SiteAuditDraftOwner) -> CompanyAccess = { CompanyAccess.Closed }
        val asked = mutableListOf<String>()
        /** Storage's link for a path; null: there is none (nothing stored, or no connection). */
        var link: (String) -> String? = { "https://files.test/$it" }
        val sender = SiteAuditSender(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
            object : DocumentReader {
                override suspend fun serverThenCache(path: String): DocumentRead = if (opens) read else error("only the server's word counts")
                override suspend fun serverOnly(path: String): DocumentRead = read
            },
            StorageUploader(engine, objects, dispatcher), { link(it) ?: throw IllegalStateException("no such object") }, OfflineGate(engine), this.online,
            drafts, CoroutineScope(test.backgroundScope.coroutineContext + dispatcher), { signedIn }, nowMs = { 5_000L }, photoStallMs = photoStallMs, retryDelayMs = retry,
            redraw = { file, _, stamp -> stamps += stamp; drawable.also { if (it) file.writeBytes(byteArrayOf(-1, -40, 7)) } }, photoUnreadable = { number, title -> "#$number $title: This photo could not be read." },
            companyAccess = { asked += it.organizationId; access(it) },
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

    /** Known issue #693: a photo kept before photos were redrawn is a HEIC with the place it was taken. It never goes up like that. */
    @Test fun aPhotoKeptAsItWasPickedIsDrawnAgainBeforeItIsSent() = runTest {
        val r = Rig(this)
        val old = File.createTempFile("photo", ".heic").apply { deleteOnExit(); writeText("GPS 51.5") }
        val name = r.drafts.addPhoto(owner, "A1", "I1", old)!!
        val new = r.item("I2", 0, "Door")
        val kept = new.copy(id = "I1", photo = name, fileName = "wall.heic", declaredType = "image/heic", place = 1, title = "Window")
        r.drawable = false
        r.sender.submit(session, r.draft(new, kept))
        assertEquals("which photo is said", SiteAuditSendState.NotSent("#2 Window: This photo could not be read."), r.state())
        assertEquals(listOf("u1_5000.jpg"), r.objects.puts.map { it.substringAfterLast('/') })
        assertEquals("the photo is still on the phone", "GPS 51.5", r.drafts.photo(owner, "A1", name).readText())
        r.drawable = true
        r.sender.retry(session, "A1")
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals("only the old one is drawn", List(2) { "stamp 1798100000000 Europe/London" }, r.stamps)
        assertEquals(listOf("u1_5000.jpg", "u1_5001.jpg"), r.objects.puts.map { it.substringAfterLast('/') })
        assertEquals(listOf<Byte>(-1, -40, 7), r.objects.bytes.last())
        assertEquals("nothing of it stays on the phone", 0, folder.walkTopDown().count { it.isFile })

        unanswered = setOf("SITE_AUDIT_PHOTO_SPEC")
        val silent = Rig(this)
        val old2 = silent.drafts.addPhoto(owner, "A1", "I1", File.createTempFile("photo", ".heic").apply { deleteOnExit(); writeText("GPS 51.5") })!!
        silent.sender.submit(session, silent.draft(kept.copy(photo = old2)))
        assertEquals(SiteAuditSendState.NotSent(rulesUnavailable = true), silent.state())
        assertEquals(emptyList<String>(), silent.objects.puts)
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

    private fun photoFile() = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }

    /** A personal audit as [PersonalSiteAuditEditor] hands it over. */
    private val personal = SiteAuditDraft(
        "A1", "General", "2026-12-24", "Pat Paye", SiteAuditDraftJob("", PERSONAL_AUDIT, "J-1", "Shop"), "",
        listOf(SiteAuditDraftItem("I1", "", "camera.jpg", takenAtMs = 7_000, place = 0, title = "Door"), SiteAuditDraftItem("I2", "", "camera.jpg", takenAtMs = 8_000, place = 1, title = "Window")),
        nextPlace = 2, updatedAtMs = 4_000, createdAtMs = 4_000, submittedAtMs = 4_000,
    )

    /** 1.190.0, point 64 (`site_audit.submit`): a personal audit waits with its photos and goes to its owner's own place. */
    @Test fun aPersonalAuditWaitsForASignalAndIsWrittenOnceAsItsOwn() = runTest {
        // Whoever may not add job audits may still keep their own.
        mayAdd = JsonPrimitive(false)
        val r = Rig(this, online = false)
        val picked = personal.items.associate { it.id to photoFile() }
        assertTrue(r.sender.keepPersonal(session, personal, picked))
        assertEquals(SiteAuditSendState.Waiting, r.state())
        assertEquals("counted at sign-out", 1, r.sender.waiting.value)
        assertTrue("the form's own photos stay with the form", picked.values.all { it.exists() })
        assertEquals(SiteAuditForReport.Gone, r.sender.forReport(session, "A1", ::photoFile))
        r.online.value = true
        assertEquals(SiteAuditSendState.Saved, r.state())
        val names = listOf("organizations/org1/siteAudits/personal/A1/u1_4000.jpg", "organizations/org1/siteAudits/personal/A1/u1_4001.jpg")
        assertEquals(names, r.objects.puts)
        val (path, fields) = r.sink.committed.single().single()
        assertEquals("organizations/org1/personalSiteAudits/A1", path)
        assertEquals("the moment it was made", "TIMESTAMP(4000)", fields!!["createdAt"])
        assertEquals(listOf("u1", "Shop", "u1", "android"), listOf("ownerUserId", "jobName", "updatedBy", "updatedFrom").map { fields[it] })
        assertEquals(names, (fields["items"] as List<*>).map { (it as Map<*, *>)["imagePath"] })
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
    }

    /** Its answer was lost, or it is discarded: never written twice, and its photos go only if it was never saved. */
    @Test fun aPersonalAuditIsNeverWrittenTwiceAndDiscardTakesItsPhotos() = runTest {
        val r = Rig(this)
        r.sink.docs["organizations/org1/personalSiteAudits/A1"] = obj("ownerUserId" to text("u1"))
        r.sender.keepPersonal(session, personal, personal.items.associate { it.id to photoFile() })
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertTrue(r.sink.committed.flatten().isEmpty())
        builds = false
        r.sink.docs.clear()
        r.sender.keepPersonal(session, personal.copy(id = "A2"), personal.items.associate { it.id to photoFile() })
        assertEquals(SiteAuditSendState.NotSent(), r.state("A2"))
        assertEquals(listOf("A2"), r.kept().map { it.id })
        r.sender.discard(session, "A2")
        assertEquals(listOf("organizations/org1/siteAudits/personal/A2/u1_4000.jpg", "organizations/org1/siteAudits/personal/A2/u1_4001.jpg"), r.objects.deletes)
        // A photo that could not be copied: none of it is kept, and the form still has it all.
        assertEquals(false, r.sender.keepPersonal(session, personal.copy(id = "A3"), mapOf("I1" to photoFile(), "I2" to File("/nowhere/at/all.jpg"))))
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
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
     * Only what Sync now can send is "waiting". One left in another organisation that is closed to them now is still a draft the
     * sign-out deletes, and is said there.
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
        assertEquals("it stays for them all the same when the app signs them out", 1, r.sender.waitingFor("u1"))
        r.sender.sendAll()
        assertEquals("Sync now never sends it from here", 1, r.objects.puts.size)
        r.sender.sendWaiting(session)
        assertEquals("back there it is tried again", 2, r.objects.puts.size)
        assertEquals(1 to 0, r.sender.waiting.value to r.sender.draftCount())
    }

    /** The person's other company, open instead of [session]'s. */
    private val elsewhere = session.copy(organizationId = "org2", organizationName = "Bolt", timeZone = "America/New_York")

    /** Known issue #1391: submitted without a signal in one company, sent from the other, with everything of its own company. */
    @Test fun anAuditOfAnotherCompanyIsCountedAndSentWithItsOwn() = runTest {
        val r = Rig(this, online = false)
        r.access = { CompanyAccess.Opens(session) }
        r.sender.submit(session, r.twoPhotos())
        // The app is closed and opened again in the other company.
        val next = Rig(this, online = false)
        next.access = { CompanyAccess.Opens(session) }
        next.sender.sendWaiting(elsewhere)
        assertEquals("counted without a signal", 1 to 0, next.sender.waiting.value to next.sender.draftCount())
        assertEquals("no access is read without one", emptyList<String>(), next.asked)
        next.online.value = true
        assertEquals(SiteAuditSendState.Saved, next.state())
        assertEquals(listOf("org1"), next.asked)
        assertEquals(listOf("organizations/org1/siteAudits/project/A1/u1_5000.jpg", "organizations/org1/siteAudits/project/A1/u1_5001.jpg"), next.objects.puts)
        val (path, fields) = next.sink.committed.single().single()
        assertEquals(document, path)
        assertEquals("org1", fields!!["organizationId"])
        assertEquals("its day is its own company's", listOf(text("Europe/London")), dayZones)
        assertEquals(0 to 0, next.sender.waiting.value to next.sender.draftCount())
        // Its own company opens afterwards: it is not sent again.
        next.sender.sendWaiting(session)
        next.sender.sendAll()
        assertEquals(1, next.sink.committed.size)
        assertEquals("nothing of it stays on the phone", 0, folder.walkTopDown().count { it.isFile })
    }

    /** Taken off that company meanwhile, or nothing heard, or another company's answer: nothing is sent and it is still here. */
    @Test fun anAuditIsNeverSentWithoutItsOwnCompanysAccess() = runTest {
        val minute = 60_000L
        for ((access, counted) in listOf(CompanyAccess.Closed to 0, CompanyAccess.NotKnown to 1, CompanyAccess.Opens(elsewhere) to 0)) {
            folder.listFiles().orEmpty().forEach { it.deleteRecursively() }
            val r = Rig(this, online = false, retry = { minute })
            r.access = { access }
            r.sender.submit(session, r.twoPhotos())
            r.sender.sendWaiting(elsewhere)
            r.online.value = true
            assertEquals(listOf("org1"), r.asked)
            assertTrue("$access", r.objects.puts.isEmpty() && r.sink.committed.isEmpty())
            assertEquals("A1", r.kept().single().id)
            assertEquals("$access", counted to 1 - counted, r.sender.waiting.value to r.sender.draftCount())
            // Not heard: asked again on the timer. Closed: only at the next opening or connection.
            advanceTimeBy(minute + 1)
            assertEquals(1 + counted, r.asked.size)
            r.access = { CompanyAccess.Opens(session) }
            r.sender.sendWaiting(elsewhere)
            assertEquals("sent once it opens for them again", SiteAuditSendState.Saved, r.state())
        }
    }

    /** What decides is who they are in the audit's company now: whether they may add one, and whether they may hide it. */
    @Test fun anotherCompanysAuditIsAskedAboutWithTheirRightsThere() = runTest {
        for ((there, expected) in listOf(manager to false, session to true)) {
            val r = Rig(this, online = false)
            r.sender.submit(manager, r.twoPhotos().copy(visibleToOperatives = false))
            r.sender.sendWaiting(elsewhere)
            r.access = { CompanyAccess.Opens(there) }
            r.online.value = true
            assertEquals(expected, r.visible())
        }
        val r = Rig(this, online = false)
        r.sender.submit(session, r.twoPhotos())
        r.sender.sendWaiting(elsewhere)
        r.access = { mayAdd = JsonPrimitive(false); CompanyAccess.Opens(session) }
        r.online.value = true
        assertEquals(SiteAuditSendState.NotSent(), r.state())
        assertTrue(r.objects.puts.isEmpty())
        assertEquals(1, r.kept().size)
    }

    @Test fun nobodyElsesAccessSendsAnAuditOfAnotherCompany() = runTest {
        val r = Rig(this, online = false)
        r.sender.submit(session, r.twoPhotos())
        r.sender.sendWaiting(elsewhere)
        // Somebody else signed in while it was read.
        r.access = { r.signedIn = "u2"; CompanyAccess.Opens(session) }
        r.online.value = true
        assertTrue(r.objects.puts.isEmpty() && r.sink.committed.isEmpty())
        assertEquals(1, r.kept().size)
        r.sender.sendWaiting(elsewhere)
        assertEquals("nothing is asked for somebody who is not signed in", listOf("org1"), r.asked)
    }

    /** Opened in its own company while it is being sent from the other: the one send goes on. */
    @Test fun anAuditBeingSentFromAnotherCompanyIsNotStartedAgainInItsOwn() = runTest {
        val r = Rig(this, online = false)
        val stuck = CompletableDeferred<Unit>()
        r.sender.submit(session, r.twoPhotos())
        r.sender.sendWaiting(elsewhere)
        r.access = { CompanyAccess.Opens(session) }
        r.objects.stuck = stuck
        r.online.value = true
        r.sender.sendWaiting(session)
        r.sender.retry(session, "A1")
        assertEquals(1, r.objects.puts.size)
        stuck.complete(Unit)
        assertEquals(SiteAuditSendState.Saved, r.state())
        assertEquals(2, r.objects.puts.size)
        assertEquals(1, r.sink.committed.size)
    }

    @Test fun aChosenSignOutTakesThePhotosOfAnotherCompanysUnsavedAuditToo() = runTest {
        val r = Rig(this, online = false)
        r.sender.submit(session, r.twoPhotos())
        r.sender.sendWaiting(elsewhere)
        r.access = { CompanyAccess.Opens(session) }
        r.sink.transactionErrors += Refusal("permission-denied")
        r.online.value = true
        assertTrue("got ${r.state()}", r.state() is SiteAuditSendState.NotSent)
        r.sender.clearOnSignOut()
        assertEquals(r.objects.puts, r.objects.deletes)
        assertTrue(r.kept().isEmpty())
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
        assertEquals("said when the app signs them out: only what they submitted", listOf(1, 0, 0), listOf("u1", "u2", "").map { r.sender.waitingFor(it) })
    }

    /** Storage refuses a second photo at a name: when that very photo is there, the first answer was only lost. */
    @Test fun aPhotoThatIsAlreadyThereCountsAsSent() = runTest {
        val r = Rig(this)
        r.objects.failing = "5000.jpg"
        r.sender.submit(session, r.twoPhotos())
        assertEquals(SiteAuditSendState.Saved, r.state())
    }

    /** Known issue #1549: over four minutes for each photo, but never a minute with nothing sent. The iPhone has no limit in all. */
    @Test fun aSlowPhotoThatKeepsMovingIsNotCutOff() = runTest {
        val r = Rig(this)
        r.objects.slowly = 5
        // Storage has a link only for what has landed.
        r.link = { path -> "https://files.test/$path".takeIf { path in r.objects.puts } }
        r.sender.submit(session, r.twoPhotos())
        advanceTimeBy(2 * 250_000L + 1)
        assertEquals(SiteAuditSendState.Saved, r.state())
    }

    @Test fun aPhotoThatNeverFinishesStopsTheTryAndKeepsTheAudit() = runTest {
        val r = Rig(this, photoStallMs = 1_000)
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

    // MARK: Hidden from operatives (P701)

    private val managerUser = obj("id" to text("u1"), "role" to text("manager"))
    private val manager = session.copy(user = managerUser, userDocument = managerUser)
    private fun Rig.visible() = sink.committed.single().single().second!!["visibleToOperatives"]

    @Test fun aManagersChoiceIsStoredAndAnybodyElsesAuditIsVisible() = runTest {
        for ((person, expected) in listOf(manager to false, session to true)) {
            val r = Rig(this)
            assertEquals(SiteAuditSubmit.Kept, r.sender.submit(person, r.twoPhotos().copy(visibleToOperatives = false)))
            assertEquals(expected, r.visible())
        }
        unanswered = setOf("siteAuditVisibilityToSave")
        val r = Rig(this)
        assertEquals(SiteAuditSubmit.RulesUnavailable, r.sender.submit(manager, r.twoPhotos()))
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
    }

    /** A waiting audit is asked about again with their own company open; with another one open it goes as it was chosen. */
    @Test fun aWaitingAuditIsAskedAboutAgainOnlyWithItsOwnCompanyOpen() = runTest {
        for ((open, expected) in listOf(session to true, session.copy(organizationId = "org2") to false)) {
            val r = Rig(this, online = false)
            r.sender.submit(manager, r.twoPhotos().copy(visibleToOperatives = false))
            assertEquals(false, r.kept().single().visibleToOperatives)
            r.sender.sendWaiting(open)
            r.online.value = true
            r.sender.retry(manager, "A1")
            assertEquals(expected, r.visible())
        }
    }

    // MARK: Changing a saved audit (P702)

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val savedRow = json("""{"id":"I1","title":"Door","imageURL":"https://files.test/old1","imageCapturedAt":{"seconds":5,"nanoseconds":7000000},"legacy":7}""")
    private val savedRow2 = json("""{"id":"I2","title":"Window","imageURL":"https://files.test/old2"}""")
    private fun saved(vararg rows: JsonObject) = JsonObject(json("""{"organizationId":"org1","projectId":"p1","type":"Snags","customTitle":"Plant room","authorName":"Pat Paye","createdByUserId":"u1","date":{"seconds":1797724800,"nanoseconds":0}}""") + ("items" to JsonArray(rows.toList())))
    private fun savedItem(id: String, title: String, place: Int, link: String) = SiteAuditDraftItem(id, "", "", takenAtMs = 0, place = place, title = title, imageUrl = link)
    private val openedAudit = SiteAuditDraft(
        "A1", "Snags", "2026-12-20", "Pat Paye", SiteAuditDraftJob("p1", "projects", "J-1", "High Street"), "Plant room",
        listOf(savedItem("I1", "Door", 0, "https://files.test/old1"), savedItem("I2", "Window", 1, "https://files.test/old2")), nextPlace = 2,
    )
    private val form = openedAudit.copy(id = "FORM")

    private suspend fun Rig.photographed(id: String, title: String, place: Int): SiteAuditDraftItem {
        val file = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }
        return SiteAuditDraftItem(id, drafts.addPhoto(owner, "FORM", "$id-new", file)!!, "camera.jpg", takenAtMs = 9_000, place = place, title = title)
    }

    private fun changing(test: TestScope, vararg rows: JsonObject = arrayOf(savedRow, savedRow2), online: Boolean = true) =
        Rig(test, online).apply { saved(*rows).let { sink.docs[document] = it; read = DocumentRead.Found(mapOf("items" to rows.map { row -> mapOf("imageURL" to row["imageURL"]!!.jsonPrimitive.content) }), fromCache = false) } }

    private val newLink = { place: Int -> "https://files.test/organizations/org1/siteAudits/project/A1/u1_${5_000 + place}.jpg" }
    private fun Rig.writtenItems() = (sink.committedUpdates.single().second["items"] as List<*>).map { it as Map<*, *> }

    @Test fun nothingChangedWritesNothing() = runTest {
        val r = changing(this)
        assertEquals(SiteAuditSubmit.Saved, r.sender.change(session, openedAudit, form))
        assertTrue(r.sink.committedUpdates.isEmpty() && r.sink.committed.flatten().isEmpty())
        assertTrue(r.objects.puts.isEmpty())
    }

    /** Only what changed is written, over the stored rows: what this app does not know, and each time to the nanosecond, stay. */
    @Test fun aChangeWritesOnlyWhatIsDifferent() = runTest {
        val r = changing(this)
        val next = form.copy(customTitle = "Roof", date = "2026-12-24", items = listOf(form.items[0].copy(title = "Fire door"), r.photographed("I2", "Window", 1), r.photographed("I3", "Stairs", 2)), nextPlace = 3)
        // What the server has once it is saved: every photo sent is in it.
        r.read = DocumentRead.Found(mapOf("items" to listOf(mapOf("imageURL" to newLink(1)), mapOf("imageURL" to newLink(2)))), fromCache = false)
        assertEquals(SiteAuditSubmit.Saved, r.sender.change(session, openedAudit, next))
        val (path, fields) = r.sink.committedUpdates.single()
        assertEquals(document, path)
        assertEquals(mapOf("customTitle" to "Roof", "date" to "TIMESTAMP(1798070400000)", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), fields - "items")
        val (first, second, third) = r.writtenItems()
        assertEquals(mapOf("id" to "I1", "title" to "Fire door", "imageURL" to "https://files.test/old1", "imageCapturedAt" to "TIMESTAMP(5007)", "legacy" to 7L), first)
        assertEquals(mapOf("id" to "I2", "title" to "Window", "imageURL" to newLink(1), "imageCapturedAt" to "TIMESTAMP(9000)"), second)
        assertEquals(listOf("I3", "Stairs", newLink(2)), listOf("id", "title", "imageURL").map { third[it] })
        assertTrue(r.objects.deletes.isEmpty())
        assertEquals("nothing of the form stays on the phone", 0, folder.walkTopDown().count { it.isFile })
    }

    /** Somebody else's added photo and words stay, what they deleted does not come back, and what this person deletes goes. */
    @Test fun aColleaguesChangeStays() = runTest {
        val colleagues = json("""{"id":"IX","title":"Theirs","imageURL":"https://files.test/theirs"}""")
        val renamed = JsonObject(savedRow2 + ("title" to text("Their words")))
        val r = changing(this, renamed, colleagues)
        assertEquals(SiteAuditSubmit.Saved, r.sender.change(session, openedAudit, form.copy(items = listOf(form.items[0], form.items[1]))))
        assertTrue("I1 was deleted by them and is not written again", r.sink.committedUpdates.isEmpty())
        assertEquals(SiteAuditSubmit.Saved, r.sender.change(session, openedAudit, form.copy(items = listOf(form.items[0]))))
        assertEquals(listOf("IX"), r.writtenItems().map { it["id"] })
    }

    /** P836: what somebody else took off meanwhile stays off, the person who changed it is told, and its new photo is not left behind in Storage. */
    @Test fun aChangeToAnItemSomebodyElseTookOffIsTold() = runTest {
        val r = changing(this, savedRow)
        assertEquals(SiteAuditSubmit.SavedExcept(tookOff), r.sender.change(session, openedAudit, form.copy(items = listOf(form.items[0], r.photographed("I2", "Window", 1)))))
        // The whole list is given; what is stored already is not written again.
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(r.objects.puts, r.objects.deletes)
        assertEquals(1, r.objects.deletes.size)
        assertEquals("nothing of the form stays on the phone", 0, folder.walkTopDown().count { it.isFile })
        // The rest of the same change is saved.
        val words = changing(this, savedRow)
        val next = form.copy(items = listOf(form.items[0].copy(title = "Fire door"), form.items[1].copy(title = "Skylight")))
        assertEquals(SiteAuditSubmit.SavedExcept(tookOff), words.sender.change(session, openedAudit, next))
        assertEquals(listOf("I1" to "Fire door"), words.writtenItems().map { it["id"] to it["title"] })
    }

    /**
     * 1.190.0: a saved audit keeps at least one photo. The form cannot take off its last one, and two people who each take off
     * a different one of the last two are told instead of leaving an audit with none; nothing is written.
     */
    @Test fun anAuditIsNeverLeftWithoutAPhoto() = runTest {
        val r = changing(this)
        val emptied = form.copy(items = emptyList())
        assertEquals(Answered<String>(noPhotos), r.sender.problem(emptied, openedAudit))
        assertEquals(SiteAuditSubmit.Refused(noPhotos), r.sender.change(session, openedAudit, emptied))
        assertTrue("refused before anything is read", changesAsked.isEmpty())
        // A colleague took off I2 meanwhile, and this person I1.
        val both = changing(this, savedRow)
        assertEquals(SiteAuditSubmit.Refused(noPhotos), both.sender.change(session, openedAudit, form.copy(items = form.items.drop(1))))
        assertTrue(both.sink.committedUpdates.isEmpty() && r.sink.committedUpdates.isEmpty())
    }

    /** The rule is given every item as the form opened and as it stands: a photo's time only for one taken in this form. */
    @Test fun theRuleIsGivenTheItemsAsOpenedAndAsTheyStand() = runTest {
        val r = changing(this)
        r.sender.change(session, openedAudit, form.copy(items = listOf(form.items[0], r.photographed("I2", "Window", 1))))
        val asked = changesAsked.single()
        fun photos(key: String) = asked[key]!!.jsonArray.map { it.jsonObject }.map { row -> listOf("imageURL", "imageCapturedAt", "createdAt").map { row[it].toString().trim('"') } }
        assertEquals(listOf(listOf("https://files.test/old1", "null", "null"), listOf("https://files.test/old2", "null", "null")), photos("itemsOpened"))
        val taken = """{"seconds":9,"nanoseconds":0}"""
        assertEquals(listOf(listOf("https://files.test/old1", "null", "null"), listOf(newLink(1), taken, taken)), photos("itemsNow"))
        assertEquals("the audit as it is stored now", saved(savedRow, savedRow2)["items"], asked["stored"]!!.jsonObject["items"])
    }

    @Test fun aRowStoredWithoutAnIdKeepsItsPlace() = runTest {
        val bare = json("""{"title":"Old","imageURL":"https://files.test/old1"}""")
        val opened = openedAudit.copy(items = listOf(savedItem("row-0", "Old", 0, "https://files.test/old1"), openedAudit.items[1]))
        val r = changing(this, bare, savedRow2)
        assertEquals(SiteAuditSubmit.Saved, r.sender.change(session, opened, opened.copy(id = "FORM", items = opened.items.take(1))))
        assertEquals(listOf(mapOf("title" to "Old", "imageURL" to "https://files.test/old1")), r.writtenItems())
    }

    @Test fun whatIsRefusedIsNotWrittenAndItsPhotosGo() = runTest {
        val untitled = changing(this)
        assertEquals(SiteAuditSubmit.Refused("Each photo needs a title before the audit can be saved."), untitled.sender.change(session, openedAudit, form.copy(items = listOf(untitled.photographed("I3", "", 2)))))
        assertTrue(untitled.objects.puts.isEmpty())

        val gone = changing(this).apply { sink.docs.clear(); read = DocumentRead.Missing }
        assertEquals(SiteAuditSubmit.Refused("This was deleted on another device."), gone.sender.change(session, openedAudit, form.copy(items = form.items + gone.photographed("I3", "Stairs", 2))))
        mayEdit = false
        val notTheirs = changing(this)
        assertEquals(SiteAuditSubmit.NotAllowed, notTheirs.sender.change(session, openedAudit, form.copy(items = form.items + notTheirs.photographed("I3", "Stairs", 2))))
        mayEdit = true
        val refused = changing(this).apply { sink.transactionErrors += Refusal("permission-denied") }
        val result = refused.sender.change(session, openedAudit, form.copy(items = form.items + refused.photographed("I3", "Stairs", 2)))
        assertTrue("got $result", result is SiteAuditSubmit.NotSaved)
        for (r in listOf(gone, notTheirs, refused)) {
            assertTrue(r.sink.committedUpdates.isEmpty() && r.sink.committed.flatten().isEmpty())
            assertEquals(listOf("u1_5002.jpg"), r.objects.deletes.map { it.substringAfterLast('/') })
        }
        // The server did not say what is saved: nothing is deleted.
        val unsure = changing(this).apply { sink.transactionErrors += Refusal("unavailable"); read = DocumentRead.Failed(IllegalStateException("offline")) }
        unsure.sender.change(session, openedAudit, form.copy(items = form.items + unsure.photographed("I3", "Stairs", 2)))
        assertTrue(unsure.objects.deletes.isEmpty())
    }

    /** `offlineAvailability`: "onlineOnly". It is not kept to go later. */
    @Test fun withoutASignalNothingIsChanged() = runTest {
        val r = changing(this, online = false)
        assertEquals(SiteAuditSubmit.Refused("Connect to the internet to change this"), r.sender.change(session, openedAudit, form.copy(customTitle = "Roof")))
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(emptyList<SiteAuditDraft>(), r.kept())
    }

    @Test fun withoutAnAnswerNothingIsWritten() = runTest {
        for (function in listOf("offlineAvailability", "siteAuditEditError", "canEditSiteAudit", "siteAuditEditFields", "siteAuditDroppedItemsText", "siteAuditWriteFields", "organizationDayStartMs", "writeMetadataFields")) {
            unanswered = setOf(function)
            val r = changing(this)
            assertEquals(function, SiteAuditSubmit.RulesUnavailable, r.sender.change(session, openedAudit, form.copy(customTitle = "Roof", date = "2026-12-24", items = form.items.take(1))))
            assertTrue(function, r.sink.committedUpdates.isEmpty())
        }
    }

    /** The first answer was lost and the change is there already: nothing is added twice. */
    @Test fun aLostReplyAddsAPhotoOnce() = runTest {
        val r = changing(this)
        r.sink.lostReplies += null
        r.sink.beforeTransaction = { run -> if (run == 2) r.sink.docs[document] = saved(savedRow, savedRow2, json("""{"id":"I3","title":"Stairs","imageURL":"${newLink(2)}","imageCapturedAt":{"seconds":9,"nanoseconds":0}}""")) }
        r.read = DocumentRead.Found(mapOf("items" to listOf(mapOf("imageURL" to newLink(2)))), fromCache = false)
        assertEquals(SiteAuditSubmit.Saved, r.sender.change(session, openedAudit, form.copy(items = form.items + r.photographed("I3", "Stairs", 2))))
        assertEquals(2, r.sink.transactionRuns)
        // The rulebook answers the whole list each time: every write holds the photo once.
        for (write in r.sink.committedUpdates) assertEquals(listOf("I1", "I2", "I3"), (write.second["items"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertTrue(r.objects.deletes.isEmpty())
    }

    /** What the form opens with is read by the real rulebook in `SiteAuditRulesEmulatorTest`. */
    @Test fun anAuditThatCannotBeChangedIsNotOpened() = runTest {
        val r = Rig(this).apply { opens = true }
        r.read = DocumentRead.Missing
        assertEquals(SiteAuditOpened.Gone, r.sender.openSaved(session, "A1", "projects"))
        r.read = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals(SiteAuditOpened.NotRead, r.sender.openSaved(session, "A1", "projects"))
        r.read = DocumentRead.Found(mapOf("createdByUserId" to "u2"), fromCache = true)
        assertEquals(SiteAuditOpened.NotAllowed, r.sender.openSaved(session, "A1", "projects"))
        unanswered = setOf("canEditSiteAudit")
        val none = Rig(this).apply { read = r.read; opens = true }
        assertEquals(SiteAuditOpened.RulesUnavailable, none.sender.openSaved(session, "A1", "projects"))
    }
}
