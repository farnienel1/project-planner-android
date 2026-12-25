package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.starterQualificationWrites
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
        /** A manager with the Operatives permission, who may change an operative's pay. */
        private lateinit var office: WriterRulesRig.Person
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
                office = r.person("olga", "manager", extra = rigObj("operatives" to true))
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
            engine, rig().writer(who.db, signedIn = who.uid), FirestoreDocumentReader(who.db), StorageUploader(engine, Store),
            { path -> "https://files.example.test/$path" }, OfflineGate(engine), MutableStateFlow(true),
        )
    }

    private val at = mapOf("__seconds" to 1_780_000_000L)
    private val payFields = listOf("payBasis", "dayRate", "hourlyRate")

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

    /**
     * Somebody with no row (P674): the first save makes it at their users id with what was added on it, whole. Pay is on it
     * only when an admin makes it, or a manager with Operatives for an operative (`canChangePersonPay`); any other manager
     * makes it without, for themselves too, and the rules take both (known issue 864). With private pay on, nobody's has pay.
     */
    @Test fun theFirstSaveMakesTheRowOfSomebodyWhoHasNone() = runBlocking {
        rig()
        val changes = QualificationChanges(added = listOf(firstAid), expiry = mapOf("Q2" to "2027-07-01"))
        suspend fun first(who: WriterRulesRig.Person, whose: WriterRulesRig.Person): QualificationOutcome {
            rig().remove("organizations/${rig().org}/operatives", whose.uid)
            return editor(who).save(rig().session(who), whose.uid, changes, newRowFor = rig().session(whose).user)
        }
        suspend fun none(whose: WriterRulesRig.Person) = assertNull(whose.key, rig().stored(admin.db, "organizations/${rig().org}/operatives/${whose.uid}"))
        fun made(who: WriterRulesRig.Person, whose: WriterRulesRig.Person, row: JsonObject) {
            val case = "${who.key} for ${whose.key}"
            assertEquals(case, listOf(whose.uid, whose.email, rig().org), listOf("id", "email", "organizationId").map { row.text(it) })
            assertEquals(case, listOf("First aid"), row.names())
            assertEquals(case, "1814396400", row.map("qualificationExpiryDates").map("Q2")["seconds"]!!.jsonPrimitive.content)
            assertTrue(case, row.map("qualificationCertificateURLs").isEmpty())
            for (moment in listOf("startDate", "createdAt", "updatedAt")) assertTrue("$case: $moment", row[moment] is JsonObject)
            assertEquals(case, listOf(who.uid, "android"), listOf(row.text("updatedBy"), row.text("updatedFrom")))
        }
        try {
            assertEquals(QualificationOutcome.Saved, first(admin, other))
            read(other.uid).let { made(admin, other, it); assertTrue("pay is on it", "dayRate" in it) }
            // It is an ordinary row now: the next save changes it, even from a page that still thinks there is none.
            val again = editor(admin).save(rig().session(admin), other.uid, QualificationChanges(removed = setOf("Q2")), newRowFor = rig().session(other).user)
            assertEquals(QualificationOutcome.Saved, again)
            assertEquals(emptyList<String?>(), read(other.uid).names())
            assertEquals(QualificationOutcome.Saved, first(office, other))
            read(other.uid).let { made(office, other, it); assertTrue("pay is on it", "dayRate" in it) }
            for ((who, whose) in listOf(manager to manager, manager to other, office to office, office to manager)) {
                assertEquals("${who.key} for ${whose.key}", QualificationOutcome.Saved, first(who, whose))
                read(whose.uid).let { made(who, whose, it); assertTrue("no pay on it", payFields.none(it::containsKey)) }
            }
            // Why it is left out: the same row with pay on it (the app believing them an admin) is refused.
            for ((who, whose) in listOf(manager to manager, manager to other, office to office)) {
                rig().remove("organizations/${rig().org}/operatives", whose.uid)
                val withPay = editor(who).save(rig().session(who).copy(permissionLevel = "admin"), whose.uid, changes, newRowFor = rig().session(whose).user)
                assertEquals("${who.key} for ${whose.key}", QualificationOutcome.Failed("You no longer have permission"), withPay)
                none(whose)
            }

            rig().securitySwitchesOn()
            for (whose in listOf(manager, other)) {
                assertEquals(whose.key, QualificationOutcome.Saved, first(manager, whose))
                read(whose.uid).let { made(manager, whose, it); assertTrue("no pay on it", payFields.none(it::containsKey)) }
            }
            // The page never offers it to an operative (`viewerMayCreate`), and the rules would refuse it.
            assertTrue(first(operative, operative) is QualificationOutcome.Failed)
            none(operative)
        } finally {
            rig().remove("platformConfig", "app")
            for (whose in listOf(manager, office, other)) rig().remove("organizations/${rig().org}/operatives", whose.uid)
        }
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

    /** The ready-made library (P751): only what is missing is made, and only for a manager or an admin. */
    @Test fun adminsAndManagersFillTheStarterLibraryAndNobodyElseDoes() = runBlocking {
        rig()
        val organisation = "organizations/${rig().org}"
        val folder = "$organisation/qualifications"
        val starter = TestEngine.engine.starterQualificationWrites(emptySet(), 1_000)!!
        val codes = starter.map { it.documentId }
        suspend fun fill(who: WriterRulesRig.Person, there: Set<String>) = editor(who).fillStarterLibrary(rig().session(who), flowOf(there))
        suspend fun entry(id: String) = rig().stored(admin.db, "$folder/$id")
        suspend fun missing() = codes.toSet() - admin.db.collection(folder).get().await().documents.map { it.id }.toSet()

        assertFalse(fill(operative, emptySet()))
        assertEquals(codes.toSet(), missing())

        // Renamed before, and not on the list the page had: it stays as it is.
        rig().seed(folder, codes[0], rigObj("name" to "Our own name", "hasEndDate" to false, "createdAt" to at, "updatedAt" to at))
        val company = rig().stored(admin.db, organisation)
        assertTrue(fill(admin, emptySet()))
        assertEquals(emptySet<String>(), missing())
        assertEquals("Our own name", entry(codes[0])!!.text("name"))
        val made = entry(codes[1])!!
        assertEquals(starter[1].set.text("name"), made.text("name"))
        for (moment in listOf("createdAt", "updatedAt")) assertTrue(moment, made[moment] is JsonObject)
        assertEquals("nothing is written on the company", company, rig().stored(admin.db, organisation))

        rig().remove(folder, codes[2])
        assertTrue(fill(manager, codes.toSet() - codes[2]))
        assertEquals("only the missing one", emptySet<String>(), missing())
        assertTrue(fill(manager, codes.toSet()))
        assertEquals("nothing a second time", made, entry(codes[1]))
    }

    /** Two phones fill an empty company together: Firestore runs the later transaction again, and it finds the entries. */
    @Test fun twoPhonesFillAnEmptyLibraryTogether() = runBlocking {
        // A company of its own: the other tests count what is in theirs.
        val company = "${rig().org}-two"
        rig().organisation(company, "Two phones")
        val people = listOf(rig().person("ann", "admin", company), rig().person("max", "manager", company))
        val phones = people.map { editor(it) to rig().session(it) }
        val fills = phones.map { (editor, session) -> async(Dispatchers.Default) { editor.fillStarterLibrary(session, flowOf(emptySet())) } }
        assertEquals("the admin's and the manager's", listOf(true, true), fills.awaitAll())
        val made = people.first().db.collection("organizations/$company/qualifications").get().await().documents.map { it.id }
        assertEquals(272, made.size)
        assertEquals(TestEngine.engine.starterQualificationWrites(emptySet(), 1_000)!!.map { it.documentId }.toSet(), made.toSet())
    }
}
