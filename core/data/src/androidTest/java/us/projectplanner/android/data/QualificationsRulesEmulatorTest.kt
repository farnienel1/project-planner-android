package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.io.File
import java.util.UUID

/**
 * Every write of [QualificationsEditor] (parity A59) against **web's real security rules** on the Firebase emulator
 * (`firestore.rules` read in place, never copied), with the app's own writer and the real rulebook: a person's own row,
 * a manager's save of someone else's, and the company's library. Storage is a stand-in. Skipped (not failed) when the
 * emulators are not running; how to run it: [DeadlineRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class QualificationsRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person
        private lateinit var other: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("quals")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                other = r.person("oscar", "operative")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private object Store : ObjectStore {
        override suspend fun put(path: String, file: File, contentType: String) = Unit
        override suspend fun delete(path: String) = Unit
    }

    private fun editor(who: WriterRulesRig.Person): QualificationsEditor {
        val engine = TestEngine.engine
        return QualificationsEditor(
            engine, rig().writer(who.db), FirestoreDocumentReader(who.db), StorageUploader(engine, Store),
            { path -> "https://files.example.test/$path" }, OfflineGate(engine), MutableStateFlow(true),
        )
    }

    private val at = mapOf("__seconds" to 1_780_000_000L)

    /** Ollie's row with CSCS (a date and a certificate) on it. */
    private fun row(): String = UUID.randomUUID().toString().uppercase().also { id ->
        rig().seed("organizations/${rig().org}/operatives", id, rigObj(
            "firstName" to "Ollie", "lastName" to "Tester", "email" to operative.email, "isActive" to true,
            "qualifications" to listOf(mapOf("id" to "Q1", "name" to "CSCS", "hasEndDate" to false, "createdAt" to at, "updatedAt" to at)),
            "qualificationExpiryDates" to mapOf("Q1" to at), "qualificationCertificateURLs" to mapOf("Q1" to "https://files.example.test/old.pdf"),
        ))
    }

    private suspend fun read(id: String): JsonObject = rig().stored(admin.db, "organizations/${rig().org}/operatives/$id")!!
    private fun JsonObject.names() = (this["qualifications"] as JsonArray).map { (it as JsonObject).text("name") }
    private fun JsonObject.map(field: String) = this[field] as JsonObject

    private val firstAid = StoredDocument("Q2", rigObj("name" to "First aid", "hasEndDate" to false, "createdAt" to mapOf("seconds" to 1_780_000_000L, "nanoseconds" to 0)))

    @Test fun aPersonAndTheirManagersChangeTheRow() = runBlocking {
        rig()
        for (who in listOf(operative, manager, admin)) {
            val id = row()
            val session = rig().session(who)
            val changes = QualificationChanges(added = listOf(firstAid), expiry = mapOf("Q1" to null, "Q2" to "2027-07-01"), removedCertificates = setOf("Q1"))
            assertEquals(who.key, QualificationOutcome.Saved, editor(who).save(session, id, changes))
            val saved = read(id)
            assertEquals(who.key, listOf("CSCS", "First aid"), saved.names())
            // The start of 1 July in London, in summer time.
            assertEquals(who.key, "1814396400", saved.map("qualificationExpiryDates").map("Q2")["seconds"]!!.jsonPrimitive.content)
            assertEquals(who.key, setOf("Q2"), saved.map("qualificationExpiryDates").keys)
            assertTrue(who.key, saved.map("qualificationCertificateURLs").isEmpty())
            assertEquals(who.key, listOf(who.uid, "android"), listOf(saved.text("updatedBy"), saved.text("updatedFrom")))
            assertEquals(who.key, "Ollie", saved.text("firstName"))

            assertEquals(who.key, QualificationOutcome.Saved, editor(who).save(session, id, QualificationChanges(removed = setOf("Q2"))))
            assertEquals(who.key, listOf("CSCS"), read(id).names())
            assertTrue(who.key, read(id).map("qualificationExpiryDates").isEmpty())
        }
    }

    @Test fun aCertificateIsLinkedOnThePersonsRow() = runBlocking {
        rig()
        val id = row()
        val file = File.createTempFile("cert", ".pdf").apply { deleteOnExit(); writeBytes("%PDF-1.4 a certificate".toByteArray()) }
        val outcome = editor(operative).uploadCertificate(rig().session(operative), id, "Q1", UploadSource(file, "Card.pdf", "application/pdf", photo = false))
        assertEquals(QualificationOutcome.Saved, outcome)
        val url = read(id).map("qualificationCertificateURLs").text("Q1").orEmpty()
        assertTrue(url, url.startsWith("https://files.example.test/organizations/${rig().org}/operatives/$id/qualifications/Q1/certificates/${operative.uid}_"))
        assertEquals("the date is untouched", setOf("Q1"), read(id).map("qualificationExpiryDates").keys)
    }

    @Test fun anotherOperativesRowIsRefused() = runBlocking {
        rig()
        val id = row()
        assertTrue(editor(other).save(rig().session(other), id, QualificationChanges(removed = setOf("Q1"))) is QualificationOutcome.Failed)
        assertEquals(listOf("CSCS"), read(id).names())
    }

    @Test fun adminsAndManagersDeleteALibraryEntryAndNobodyElseDoes() = runBlocking {
        rig()
        for (who in listOf(admin, manager, operative)) {
            val id = UUID.randomUUID().toString().uppercase()
            val path = "organizations/${rig().org}/qualifications/$id"
            rig().seed("organizations/${rig().org}/qualifications", id, rigObj("name" to "Asbestos", "hasEndDate" to false, "createdAt" to at, "updatedAt" to at))
            val outcome = editor(who).deleteLibraryEntry(rig().session(who), id)
            if (who === operative) {
                assertTrue(who.key, outcome is QualificationOutcome.Failed)
                assertNotNull(rig().stored(admin.db, path))
            } else {
                assertEquals(who.key, QualificationOutcome.Saved, outcome)
                assertNull(rig().stored(admin.db, path))
            }
        }
    }

    @Test fun adminsAndManagersAddAndRenameALibraryEntryAndNobodyElseDoes() = runBlocking {
        rig()
        for (who in listOf(admin, manager, operative)) {
            val session = rig().session(who)
            val folder = "organizations/${rig().org}/qualifications"
            val id = UUID.randomUUID().toString().uppercase()
            rig().seed(folder, id, rigObj("name" to "Asbestos", "code" to "AS", "hasEndDate" to false, "createdAt" to at, "updatedAt" to at))
            val library = listOf(QualificationRecord(id, rigObj("name" to "Asbestos")))
            val outcomes = listOf(editor(who).saveLibraryEntry(session, id, "Asbestos awareness", library), editor(who).saveLibraryEntry(session, null, "Ladders ${who.key}", library))
            val stored = rig().stored(admin.db, "$folder/$id")!!
            assertEquals(who.key, "AS", stored.text("code"))
            if (who === operative) {
                assertTrue(who.key, outcomes.all { it is QualificationOutcome.Failed })
                assertEquals("Asbestos", stored.text("name"))
            } else {
                assertEquals(who.key, listOf(QualificationOutcome.Saved, QualificationOutcome.Saved), outcomes)
                assertEquals(who.key, "Asbestos awareness", stored.text("name"))
            }
        }
    }
}
