package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseClients
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/**
 * Every client and job type change ([ClientEditor], [JobTypesEditor], parity A45) against **web's real security rules** on
 * the Firebase emulator (web's `firestore.rules` read in place, never copied), with the app's own writer and the real
 * rulebook: `clients/{id}`, `settings/jobTypes` and the "New Client Created" notices.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.ClientsJobTypesRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class ClientsJobTypesRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("clients")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    /** What the page passes: the signed-in person's stored document, as `canOpenClients` takes them. */
    private fun user(who: WriterRulesRig.Person) = JsonObject(who.document + ("id" to JsonPrimitive(who.uid)))

    private fun clients(who: WriterRulesRig.Person, notices: ClientCreatedNotices = ClientCreatedNotices.None) =
        ClientEditor(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true), notices)

    private fun jobTypes(who: WriterRulesRig.Person) = JobTypesEditor(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true))

    /** The rulebook's words for a refused permission: what the app shows for its own refusal and the server's `permission-denied`. */
    private suspend fun noPermission(): String = engine.textConstant("OFFLINE_SYNC_RESULT_DETAIL_PERMISSION")!!

    /** The client as another phone would read it now, or null once deleted. */
    private suspend fun client(id: String): JsonObject? = rig().stored(admin.db, "organizations/${rig().org}/clients/$id")

    private suspend fun names(): List<String> =
        (rig().stored(admin.db, "organizations/${rig().org}/settings/jobTypes")?.get("jobTypes") as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }

    private suspend fun add(who: WriterRulesRig.Person, name: String): String {
        val editor = clients(who)
        val id = editor.newClientId()
        assertEquals(who.key, ClientSave.Saved(id), editor.create(rig().session(who), user(who), id, ClientInput(name, "office@acme.test", "020", "1 High St")))
        return id
    }

    @Test fun anAdminAndAManagerAddAndEditAClient() = runBlocking<Unit> {
        rig()
        for (who in listOf(admin, manager)) {
            val id = add(who, "Acme ${who.key}")
            val made = client(id)!!
            assertEquals(who.key, listOf("Acme ${who.key}", rig().org, who.uid, "android"), listOf("name", "organizationId", "updatedBy", "updatedFrom").map { made.text(it) })
            assertNotNull("${who.key}: both times are stored", made["createdAt"].takeIf { "updatedAt" in made })

            val opened = engine.parseClients(listOf(StoredDocument(id, made)))!!.single()
            assertEquals(who.key, ClientSave.Saved(id), clients(who).edit(rig().session(who), user(who), opened, ClientInput("Acme Group", "office@acme.test", "", "1 High St")))
            val edited = client(id)!!
            assertEquals(who.key, listOf("Acme Group", "", "office@acme.test"), listOf("name", "phone", "email").map { (edited[it] as JsonPrimitive).content })
            assertEquals("${who.key}: made when it was made", made["createdAt"], edited["createdAt"])
        }
    }

    @Test fun anAdminDeletesAClientAndAManagerDoesNot() = runBlocking<Unit> {
        rig()
        val id = add(manager, "Bolt Retail")
        assertEquals(ClientSave.Failed(noPermission()), clients(manager).delete(rig().session(manager), user(manager), id))
        assertNotNull(client(id))
        // The server says so too, whatever the app thinks: the same delete with an admin's answer from the rulebook.
        assertEquals(ClientSave.Failed(noPermission()), clients(manager).delete(rig().session(manager), user(admin), id))
        assertNotNull(client(id))

        assertEquals(ClientSave.Saved(id), clients(admin).delete(rig().session(admin), user(admin), id))
        assertNull(client(id))
        val gone = clients(admin).edit(rig().session(admin), user(admin), JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive("Bolt Retail"))), ClientInput("Bolt"))
        assertEquals("an edit never brings a deleted client back", ClientSave.Failed(engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE")!!), gone)
        assertNull(client(id))
    }

    @Test fun anOperativeIsStoppedByTheRulebook() = runBlocking<Unit> {
        rig()
        val editor = clients(operative)
        val id = editor.newClientId()
        assertEquals(ClientSave.Failed(noPermission()), editor.create(rig().session(operative), user(operative), id, ClientInput("Mine")))
        assertNull(client(id))
    }

    /** The app's own notifier: every admin but the person who added the client, in a row the rules accept and they can read. */
    @Test fun theAdminsHearOfANewClient() = runBlocking<Unit> {
        rig()
        suspend fun told(who: WriterRulesRig.Person, name: String): List<JsonObject> {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val rosters = NoticeRosterSource { rig().roster() }
            val rows = BookingLeaveNotices(engine, rig().writer(who.db), FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
            val editor = clients(who, ClientCreatedNotifier(engine, rosters, rows, scope))
            val id = editor.newClientId()
            assertEquals(ClientSave.Saved(id), editor.create(rig().session(who), user(who), id, ClientInput(name)))
            scope.coroutineContext.job.children.toList().joinAll()
            return admin.db.collection("organizations/${rig().org}/notifications").whereEqualTo("type", "client_created").get().await().documents
                .map { FirestoreJson.document(it.data) }.filter { it.text("relatedId") == id }
        }
        val notice = told(manager, "Castle Homes").single()
        assertEquals(listOf(admin.uid, manager.uid, rig().org), listOf("userId", "actorUserId", "organizationId").map { notice.text(it) })
        assertTrue("got ${notice.text("message")}", "Castle Homes" in notice.text("message").orEmpty())
        assertEquals("never the person who added it", emptyList<JsonObject>(), told(admin, "Dover Homes"))
    }

    /** One document for the company, made by the first name saved; an admin and a manager may change it, an operative not. */
    @Test fun jobTypesAreAddedAndRemoved() = runBlocking<Unit> {
        rig()
        assertEquals(JobTypeSave.Saved, jobTypes(manager).add(rig().session(manager), "Roofing", names()))
        assertEquals(listOf("Roofing"), names())
        assertEquals(JobTypeSave.Saved, jobTypes(admin).add(rig().session(admin), "Heritage", names()))
        assertEquals(setOf("Roofing", "Heritage"), names().toSet())
        assertEquals("there already, in other letters", JobTypeSave.NothingToSave, jobTypes(admin).add(rig().session(admin), "roofing", names()))
        assertEquals("a name shown", JobTypeSave.Failed("This job type already exists"), jobTypes(admin).add(rig().session(admin), "Roofing", names()))
        // The server's own refusal: the app asks no rule first.
        assertEquals(JobTypeSave.Failed(noPermission()), jobTypes(operative).add(rig().session(operative), "Mine", names()))
        assertEquals(setOf("Roofing", "Heritage"), names().toSet())
        assertEquals(JobTypeSave.Saved, jobTypes(admin).remove(rig().session(admin), "Roofing", jobs = Live.Rows(emptyList(), fromCache = false, failedSources = 0)))
        assertEquals(listOf("Heritage"), names())
        assertEquals(rig().org, rig().stored(admin.db, "organizations/${rig().org}/settings/jobTypes")?.text("organizationId"))
    }
}
