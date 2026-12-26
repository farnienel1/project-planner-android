package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseTasks
import us.projectplanner.android.rulebook.text

/**
 * Files put on a deadline, a task and a variation (parity A42, A43, A52) against **web's real security rules** on the Firebase emulators
 * (`storage.rules` and `firestore.rules` read in place, never copied), with enforced reads, private pay and operatives' own
 * leave all switched on: the app's own [AttachmentUploader] at the
 * rulebook's paths, then the task saved by [TaskEditor] with the links. The deadline's own write is
 * `DeadlineRulesEmulatorTest`'s.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth,storage --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.AttachmentRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class AttachmentRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person
        private lateinit var outsider: WriterRulesRig.Person

        private val storageUp: Boolean by lazy { runCatching { Socket().use { it.connect(InetSocketAddress(WriterRulesRig.HOST, 9199), 500) } }.isSuccess }

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp || !storageUp) return
            runBlocking {
                val r = WriterRulesRig("attachments")
                r.organisation()
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                val elsewhere = "org-elsewhere-${r.run}"
                r.organisation(elsewhere, "Elsewhere Ltd")
                outsider = r.person("olga", "admin", elsewhere)
                // The company's security switches on, as they will be: an operative's writes and uploads are checked with them.
                r.seed("platformConfig", "app", rigObj(
                    "enforcedReadsOrganizationIds" to listOf(r.org), "privatePayOrganizationIds" to listOf(r.org), "operativeOwnLeaveOrganizationIds" to listOf(r.org),
                ))
                rig = r
            }
        }

        private val storages = mutableMapOf<String, FirebaseStorage>()
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val pdf = "%PDF-1.4\n%test".toByteArray()
    private val jpeg = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1)

    /** Storage signed in as [who]. */
    private fun storage(who: WriterRulesRig.Person): FirebaseStorage = storages.getOrPut(who.uid) {
        FirebaseStorage.getInstance(who.db.app, "gs://${WriterRulesRig.PROJECT}.appspot.com").apply { useEmulator(WriterRulesRig.HOST, 9199); maxUploadRetryTimeMillis = 20_000 }
    }

    private inner class Store(who: WriterRulesRig.Person) : ObjectStore {
        private val storage = storage(who)
        override suspend fun put(path: String, file: File, contentType: String) {
            storage.reference.child(path).putBytes(file.readBytes(), StorageMetadata.Builder().setContentType(contentType).build()).await()
        }
        override suspend fun delete(path: String) { storage.reference.child(path).delete().await() }
    }

    private fun source(bytes: ByteArray, name: String, type: String) =
        UploadSource(File.createTempFile("attach", ".bin").apply { deleteOnExit(); writeBytes(bytes) }, name, type, photo = false)

    private suspend fun exists(who: WriterRulesRig.Person, path: String): Boolean = try {
        storage(who).reference.child(path).metadata.await()
        true
    } catch (e: StorageException) {
        if (e.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND) false else throw e
    }

    private inner class Variations(val who: WriterRulesRig.Person, val session: Session) {
        val editor = VariationEditor(engine, rig().writer(who.db), FirestoreDocumentReader(who.db), FirestoreUserDeleteReads(engine, who.db), OfflineGate(engine), MutableStateFlow(true), { _, _, _ -> })
        val uploader = AttachmentUploader(engine, StorageUploader(engine, Store(who)), { storage(who).reference.child(it).downloadUrl.await().toString() }, CoroutineScope(Dispatchers.Default + SupervisorJob()), { who.uid })

        suspend fun upload(id: String) = uploader.upload(session, AttachmentPlace.Variation("JOB-1"), source(jpeg, "$id.jpg", "image/jpeg"))

        fun file(id: String, up: StoredUpload) = VariationEvidenceFile(id, "$id.jpg", "image/jpeg", 12, up.path, up.url, System.currentTimeMillis())
    }

    private suspend fun evidenceOf(path: String, list: String = "evidence") =
        (rig().stored(manager.db, "organizations/${rig().org}/$path")?.get(list) as? JsonArray).orEmpty().map { (it as JsonObject).text("id") ?: it.text("path") }

    /** Variation evidence (parity A52): up, on the variation and both its copies, and off again with the record of it. */
    @Test fun aManagerPutsEvidenceOnAVariationAndTakesItOff() = runBlocking {
        rig()
        val m = Variations(manager, rig().session(manager))
        val id = m.editor.newId()
        assertEquals(VariationSave.Saved(id), m.editor.add(m.session, id, VariationJob("JOB-1", "projects", "J-1 · Station Road"), VariationFormInput("VO-$id", "Lighting", ""), emptyList(), "VO-", 3))
        val (wall, roof) = listOf("wall", "roof").map { (m.upload(it) as AttachmentOutcome.Stored).file }
        assertEquals(VariationEvidenceLink(linked = setOf(wall.path, roof.path)), m.editor.linkEvidence(m.session, id, listOf(m.file("wall", wall), m.file("roof", roof))))
        assertEquals(listOf("wall", "roof"), evidenceOf("variations/$id"))
        assertEquals(listOf("wall", "roof"), evidenceOf("settings/variationItem_$id"))
        // Again, as after a lost reply: already on it, never twice.
        assertEquals(VariationEvidenceLink(linked = setOf(wall.path)), m.editor.linkEvidence(m.session, id, listOf(m.file("wall", wall))))
        assertEquals(VariationSave.Saved(id), m.editor.removeEvidence(m.session, id, "wall"))
        assertTrue("their own new file may be deleted", m.uploader.remove(m.session, wall.path, null))
        assertTrue(!exists(manager, wall.path) && exists(manager, roof.path))
        for (path in listOf("variations/$id", "settings/variationItem_$id")) {
            assertEquals(path, listOf("roof"), evidenceOf(path))
            assertEquals(path, listOf(wall.path), evidenceOf(path, "removedEvidence"))
        }
        assertEquals(VariationSave.Unchanged, m.editor.removeEvidence(m.session, id, "wall"))

        // An operative neither sends evidence nor changes a variation's list.
        val o = Variations(operative, rig().session(operative))
        assertTrue(o.upload("mine") is AttachmentOutcome.Failed)
        val refused = o.editor.linkEvidence(o.session, id, listOf(o.file("mine", StoredUpload("organizations/${rig().org}/healthSafety/JOB-1/variations/x.jpg", "https://x.test"))))
        assertTrue("$refused", refused.linked.isEmpty() && refused.notLinked.isEmpty() && refused.problem is VariationSave.Failed)
        assertTrue(o.editor.removeEvidence(o.session, id, "roof") is VariationSave.Failed)
        assertEquals(listOf("roof"), evidenceOf("variations/$id"))

        // Only in its copies (known issue #511): its own document is written whole, with the record of both removed files.
        rig().remove("organizations/${rig().org}/variations", id)
        assertEquals(VariationSave.Saved(id), m.editor.removeEvidence(m.session, id, "roof", "JOB-1"))
        for (path in listOf("variations/$id", "settings/variationItem_$id")) {
            assertEquals(path, emptyList<String>(), evidenceOf(path))
            assertEquals(path, listOf(wall.path, roof.path), evidenceOf(path, "removedEvidence"))
        }
    }

    /** Each file goes up at the rulebook's path, its link is given, and its uploader can take it back at once. */
    @Test fun aMembersFilesGoUpAndCanBeTakenBack() = runBlocking {
        rig()
        for (who in listOf(manager, operative)) {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val up = AttachmentUploader(engine, StorageUploader(engine, Store(who)), { storage(who).reference.child(it).downloadUrl.await().toString() }, scope, { who.uid })
            val session = rig().session(who)
            val task = UUID.randomUUID().toString().uppercase()
            for ((place, file) in listOf(
                AttachmentPlace.Deadline("JOB-1") to source(pdf, "plan.pdf", "application/pdf"),
                AttachmentPlace.Task(task, image = true) to source(jpeg, "photo.jpg", "image/jpeg"),
                AttachmentPlace.Task(task, image = false) to source(pdf, "spec.pdf", "application/pdf"),
            )) {
                val stored = (up.upload(session, place, file) as AttachmentOutcome.Stored).file
                assertTrue("${who.key} $place", stored.url.startsWith("http"))
                assertTrue("${who.key} $place", exists(who, stored.path))
                up.takeBack(session, listOf(stored))
                scope.coroutineContext.job.children.toList().joinAll()
                assertTrue("${who.key} $place is gone", !exists(who, stored.path))
            }
        }
    }

    @Test fun somebodyFromAnotherCompanyCannotPutAFileHere() = runBlocking {
        rig()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val up = AttachmentUploader(engine, StorageUploader(engine, Store(outsider)), { "never" }, scope, { outsider.uid })
        val session = rig().session(manager).copy(uid = outsider.uid)
        assertEquals(AttachmentOutcome.Failed(), up.upload(session, AttachmentPlace.Task("T-1", image = false), source(pdf, "spec.pdf", "application/pdf")))
        assertEquals(AttachmentOutcome.Failed(), up.upload(session, AttachmentPlace.Deadline("JOB-1"), source(pdf, "plan.pdf", "application/pdf")))
    }

    /** A manager's new task with its files and a site audit, then the operative on it adds proof of work and finishes it. */
    @Test fun aTaskIsSavedWithItsFilesAndItsProof() = runBlocking {
        rig()
        val id = UUID.randomUUID().toString().uppercase()
        fun editor(who: WriterRulesRig.Person) = TaskEditor(engine, rig().writer(who.db), MutableStateFlow(true), CoroutineScope(Dispatchers.Default + SupervisorJob()), { who.uid })
        val draft = TaskDraft(
            title = "Fix gate", locationId = "JOB-1", operativeIds = listOf(operative.uid), dueDayKey = "2027-01-08", items = listOf(TaskDraftItem("I1", "Isolate")), id = id,
            attachments = TaskAttachments(siteAudit = DeadlineAudit("SA-1", "Riser cupboard"), newImages = listOf("https://files.test/1.jpg"), newDocument = TaskDocument("https://files.test/spec.pdf", "spec.pdf")),
        )
        assertEquals(TaskSave.Saved, editor(manager).create(rig().session(manager), draft))
        suspend fun read(): JsonObject = rig().stored(manager.db, "organizations/${rig().org}/tasks/$id")!!
        suspend fun onScreen(): JsonObject = engine.parseTasks(listOf(StoredDocument(id, read())), WriterRulesRig.ZONE)!!.single()
        fun JsonObject.list(name: String) = (this[name] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
        assertEquals(listOf("https://files.test/1.jpg"), read().list("attachedImageURLs"))
        assertEquals(listOf("https://files.test/spec.pdf", "spec.pdf", "SA-1", "Riser cupboard"), listOf("attachedFileURL", "attachedFileName", "attachedSiteAuditId", "attachedSiteAuditTitle").map { read().text(it) })

        val onIt = rig().session(operative)
        assertEquals(TaskSave.Saved, editor(operative).saveProgress(onIt, onScreen(), emptyList(), "", isAssignee = true, proof = TaskProof(images = listOf("https://files.test/a.jpg"))))
        assertEquals(TaskSave.Saved, editor(operative).complete(onIt, onScreen(), listOf("I1"), "Done", isAssignee = true, proof = TaskProof(listOf("https://files.test/b.jpg"), listOf("https://files.test/cert.pdf"))))
        val last = read()
        assertEquals("the first photo stays", listOf("https://files.test/a.jpg", "https://files.test/b.jpg"), last.list("completionImages"))
        assertEquals(listOf("https://files.test/cert.pdf"), last.list("completionFiles"))
        assertEquals("Completed", last.text("status"))

        // An edit takes the photo off and leaves the document.
        val kept = draft.copy(id = null, status = "Completed", attachments = TaskAttachments(document = TaskDocument("https://files.test/spec.pdf", "spec.pdf"), siteAudit = null))
        assertEquals(TaskSave.Saved, editor(manager).update(rig().session(manager), onScreen(), kept))
        assertEquals(emptyList<String>(), read().list("attachedImageURLs"))
        assertEquals("spec.pdf" to null, read().let { it.text("attachedFileName") to it.text("attachedSiteAuditId") })
        assertEquals("Completed", read().text("status"))
    }
}
