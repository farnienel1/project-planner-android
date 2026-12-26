package us.projectplanner.android.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Timestamp
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * A new RAMS, H&S document and company talk, and one person taken off a scheduled talk, whole, against **web's real
 * security rules** on the Firebase emulators (as [ToolboxIssueRulesEmulatorTest] and [SubcontractorDocumentsEmulatorTest],
 * which say how to run them): `firestore.rules` `settings/healthSafety_…` and `storage.rules`
 * `organizations/{org}/healthSafety/{job}/{folder}/{file}`, through the app's own [HealthSafetyUploads] and
 * [ToolboxRecipientRemover] with the real rulebook. Skipped (not failed) when the emulators are not running.
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetyUploadRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var mia: WriterRulesRig.Person
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var olly: WriterRulesRig.Person
        private lateinit var outsider: WriterRulesRig.Person

        private val storageUp: Boolean
            get() = runCatching { Socket().use { it.connect(InetSocketAddress(WriterRulesRig.HOST, 9199), 500) } }.isSuccess

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp || !storageUp) return
            runBlocking {
                val r = WriterRulesRig("hsupload")
                r.organisation()
                r.organisation("${r.org}-other", "Another company")
                mia = r.person("mia", "manager")
                sam = r.person("sam", "operative")
                olly = r.person("olly", "operative")
                outsider = r.person("zoe", "admin", organizationId = "${r.org}-other")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private fun storage(who: WriterRulesRig.Person): FirebaseStorage {
        val storage = FirebaseStorage.getInstance(who.db.app, "gs://${WriterRulesRig.PROJECT}.appspot.com")
        // A second call for the same person: the emulator is already set.
        runCatching { storage.useEmulator(WriterRulesRig.HOST, 9199) }
        return storage
    }

    private fun uploads(who: WriterRulesRig.Person): HealthSafetyUploads {
        val storage = storage(who)
        val store = object : ObjectStore {
            override suspend fun put(path: String, file: File, contentType: String) {
                storage.reference.child(path).putFile(Uri.fromFile(file), StorageMetadata.Builder().setContentType(contentType).build()).await()
            }
            override suspend fun delete(path: String) {
                storage.reference.child(path).delete().await()
            }
        }
        return HealthSafetyUploads(
            engine, rig().writer(who.db), FirestoreDocumentReader(who.db), StorageUploader(engine, store),
            FileLinks { storage.reference.child(it).downloadUrl.await().toString() }, OfflineGate(engine), MutableStateFlow(true),
        )
    }

    private fun pdf(): UploadSource {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("hs-upload", ".pdf", folder).apply { writeBytes("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".toByteArray()) }
        return UploadSource(file, "Roof.pdf", "application/pdf", photo = false)
    }

    private suspend fun documentPath(jobId: String) = "organizations/${rig().org}/settings/${engine.healthSafetyDocumentIds(jobId, false)!!.first()}"

    @Suppress("UNCHECKED_CAST")
    private suspend fun rows(jobId: String, field: String): List<Map<String, Any?>> =
        mia.db.document(documentPath(jobId)).get().await().data.orEmpty()[field] as? List<Map<String, Any?>> ?: emptyList()

    private fun newJob() = "hsu-${UUID.randomUUID()}"

    @Test fun aLineManagerAddsEachKindOfDocument() = runBlocking<Unit> {
        rig()
        val jobId = newJob()
        val session = rig().session(mia)
        val rams = HsNewDocument.Rams("RAMS-1", "Roof RAMS", "General", "2027-01-04")
        // The first one makes the job's document, the others update it.
        assertEquals(HsUploadOutcome.Saved, uploads(mia).save(session, jobId, false, rams, pdf()))
        assertEquals(HsUploadOutcome.Saved, uploads(mia).save(session, jobId, false, HsNewDocument.Other("DOC-1", "COSHH", null, "trade", true), pdf()))
        assertEquals(HsUploadOutcome.Saved, uploads(mia).save(session, jobId, false, HsNewDocument.Talk("TALK-1", "Our rules", "General", null, "Why"), pdf()))
        assertEquals(HsUploadOutcome.Saved, uploads(mia).save(session, jobId, false, HsNewDocument.Rams("RAMS-2", "roof rams", "General", "2027-01-04"), null))

        val saved = rows(jobId, "ramsDocuments")
        assertEquals("newest first", listOf("RAMS-2", "RAMS-1"), saved.map { it["id"] })
        assertTrue(saved.all { it["uploadedAt"] is Timestamp && it["reviewDate"] is Timestamp })
        assertEquals("the title was used before", listOf(2, 1), saved.map { (it["version"] as Number).toInt() })
        assertEquals(listOf("Active", "Active"), saved.map { it["status"] })
        assertEquals("nobody is asked to sign", emptyList<Any>(), rows(jobId, "issues") + rows(jobId, "signatures"))
        assertTrue("the file opens at its link", (saved[1]["fileURL"] as String).startsWith("http"))
        assertEquals(listOf("DOC-1"), rows(jobId, "otherDocuments").map { it["id"] })
        assertEquals(listOf("TALK-1"), rows(jobId, "talks").map { it["id"] })
        val stored = mia.db.document(documentPath(jobId)).get().await().data!!
        assertEquals(listOf(mia.uid, "android"), listOf(stored["updatedBy"], stored["updatedFrom"]))

        // Save pressed again on the same form: nothing is added.
        assertEquals(HsUploadOutcome.AlreadySaved, uploads(mia).save(session, jobId, false, rams, pdf()))
        assertEquals(2, rows(jobId, "ramsDocuments").size)
    }

    @Test fun somebodyOfAnotherCompanyIsRefused() = runBlocking<Unit> {
        rig()
        val jobId = newJob()
        val session = rig().session(outsider).copy(organizationId = rig().org)
        val rams = HsNewDocument.Rams("RAMS-1", "Theirs", "General", "2027-01-04")
        assertEquals("the file", HsUploadOutcome.UploadFailed, uploads(outsider).save(session, jobId, false, rams, pdf()))
        val row = uploads(outsider).save(session, jobId, false, rams, null)
        assertTrue("the row: $row", row is HsUploadOutcome.Failed)
        assertEquals(emptyList<Any>(), rows(jobId, "ramsDocuments"))
    }

    @Test fun onePersonIsTakenOffAScheduledTalk() = runBlocking<Unit> {
        rig()
        val jobId = newJob()
        val path = documentPath(jobId)
        val time = mapOf("__seconds" to 1_797_900_000)
        fun signature(who: WriterRulesRig.Person) = mapOf("id" to "SIG-${who.uid}", "issueId" to "ISSUE-1", "userId" to who.uid, "status" to "pending")
        rig().seed(path.substringBeforeLast('/'), path.substringAfterLast('/'), rigObj(
            "issues" to listOf(mapOf(
                "id" to "ISSUE-1", "projectId" to jobId, "talkId" to "t-1", "issuedByUserId" to mia.uid, "issuedAt" to time, "publishAt" to time,
                "recipientUserIds" to listOf(sam.uid, olly.uid), "status" to "scheduled",
            )),
            "signatures" to listOf(signature(sam), signature(olly)),
        ))
        val outside = ToolboxRecipientRemover(engine, rig().writer(outsider.db), nowMs = { 1_797_800_000_000 })
            .remove(rig().session(outsider).copy(organizationId = rig().org), jobId, false, "ISSUE-1", sam.uid)
        assertTrue(outside.toString(), outside is IssueRemoveOutcome.Failed)

        val late = ToolboxRecipientRemover(engine, rig().writer(mia.db), nowMs = { 1_797_900_000_001 })
        assertEquals("the talk has gone out", IssueRemoveOutcome.Refused("This talk has been sent, so nobody can be taken off it."), late.remove(rig().session(mia), jobId, false, "ISSUE-1", sam.uid))

        val remover = ToolboxRecipientRemover(engine, rig().writer(mia.db), nowMs = { 1_797_800_000_000 })
        assertEquals(IssueRemoveOutcome.Saved, remover.remove(rig().session(mia), jobId, false, "ISSUE-1", sam.uid))
        val issue = rows(jobId, "issues").single()
        assertEquals(listOf(olly.uid) to "scheduled", issue["recipientUserIds"] to issue["status"])
        assertTrue("its time is still a time", issue["publishAt"] is Timestamp)
        assertEquals(listOf(olly.uid), rows(jobId, "signatures").map { it["userId"] })
        assertEquals(IssueRemoveOutcome.NothingToRemove, remover.remove(rig().session(mia), jobId, false, "ISSUE-1", sam.uid))
    }
}
