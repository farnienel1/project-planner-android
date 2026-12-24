package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.text

/**
 * A job's material lines ([MaterialLineEditor], parity A48) against **web's real security rules** on the Firebase
 * emulator (web's `firestore.rules` read in place, never copied), with the app's own writer and the real rulebook: an
 * operative changes and deletes the lines they added, an older one of theirs after claiming it (`addedByUserId` alone),
 * never anyone else's; and a typed material joins the catalogue (`orgAdminEither`) for an admin only.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.MaterialLineRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class MaterialLineRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("materiallines")
                r.organisation()
                // The company's security switches as production has them, for this organisation only.
                r.seed("platformConfig", "app", rigObj(
                    "enforcedReadsOrganizationIds" to listOf(r.org), "privatePayOrganizationIds" to listOf(r.org),
                    "operativeOwnLeaveOrganizationIds" to listOf(r.org),
                ))
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                rig = r
            }
        }

        @AfterClass @JvmStatic
        fun switchesOff() {
            rig?.seed("platformConfig", "app", rigObj())
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val glue = MaterialLineInput(name = "Glue", dayKey = "2026-12-21", quantity = "3", orderUnit = "Reel", category = "Fixings")
    private fun path(id: String) = "organizations/${rig().org}/materials/$id"
    private fun item(id: String) = "organizations/${rig().org}/materialCatalogue/$id"

    /** [work] with [who]'s editor; what follows a save has been written (or refused) by the time this returns. */
    private suspend fun <T> editor(who: WriterRulesRig.Person, id: String, work: suspend (MaterialLineEditor, Session) -> T): T {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val editor = MaterialLineEditor(
            TestEngine.engine, rig().writer(who.db), FirestoreDocumentReader(who.db), MutableStateFlow(true), newId = { id }, scope = scope,
        )
        return work(editor, rig().session(who)).also { scope.coroutineContext.job.children.toList().joinAll() }
    }

    /** A stored line of web's shape, put there past the rules, with [by] saying who added it. */
    private fun seedLine(id: String, vararg by: Pair<String, Any?>) = rig().seed(
        "organizations/${rig().org}/materials", id,
        rigObj("id" to id, "projectId" to "job1", "material" to "Glue", "name" to "Glue", "quantity" to 3, "orderUnit" to "Reel", "dayKey" to "2026-12-21", "status" to "draft", *by),
    )

    private suspend fun edit(who: WriterRulesRig.Person, id: String) =
        editor(who, "unused") { e, session -> e.update(session, "job1", id, glue.copy(notes = "Level 3"), glue, null to null) }

    @Test fun anOperativeAddsChangesAndDeletesTheirOwnLine() = runBlocking<Unit> {
        val id = "own-${rig().run}"
        assertEquals(MaterialLineSave.Saved, editor(operative, id) { e, session -> e.add(session, "job1", glue, catalogue = emptyList()) })
        assertEquals(operative.uid, rig().stored(admin.db, path(id))!!.text("addedByUserId"))
        assertNull("an operative's typed material does not join the catalogue", rig().stored(admin.db, item(id)))
        assertEquals(MaterialLineSave.Saved, edit(operative, id))
        assertEquals("Level 3", rig().stored(admin.db, path(id))!!.text("notes"))
        assertEquals(MaterialLineSave.Saved, editor(operative, "unused") { e, session -> e.delete(session, id) })
        assertNull(rig().stored(admin.db, path(id)))
    }

    @Test fun anOlderLineOfTheirsIsClaimedThenChanged() = runBlocking<Unit> {
        val id = "older-${rig().run}"
        seedLine(id, "addedBy" to operative.email)
        assertEquals(MaterialLineSave.Saved, edit(operative, id))
        val stored = rig().stored(admin.db, path(id))!!
        assertEquals(operative.uid, stored.text("addedByUserId"))
        assertEquals("Level 3", stored.text("notes"))
    }

    @Test fun someoneElsesLineStaysAsItIs() = runBlocking<Unit> {
        val id = "theirs-${rig().run}"
        seedLine(id, "addedBy" to manager.email, "addedByUserId" to manager.uid)
        assertEquals(MaterialLineSave.NotAllowed, edit(operative, id))
        assertEquals(MaterialLineSave.NotAllowed, editor(operative, "unused") { e, session -> e.delete(session, id) })
        val unasked = rig().writer(operative.db).transaction(operative.uid, SyncWriteTrigger.USER_ACTION) { delete(path(id)) }
        assertTrue("the security rules refuse the delete too: $unasked", unasked is TransactionResult.Failed)
        assertEquals(manager.uid, rig().stored(admin.db, path(id))!!.text("addedByUserId"))
        assertNull(rig().stored(admin.db, path(id))!!.text("notes"))
    }

    @Test fun anAdminsTypedMaterialJoinsTheCatalogueAndAManagersDoesNot() = runBlocking<Unit> {
        val mine = "typed-admin-${rig().run}"
        assertEquals(MaterialLineSave.Saved, editor(admin, mine) { e, session -> e.add(session, "job1", glue, catalogue = emptyList()) })
        val item = rig().stored(admin.db, item(mine))!!
        assertEquals("Glue", item.text("name"))
        assertEquals("Reel", item.text("orderUnit"))
        assertEquals(admin.uid, item.text("createdByUserId"))
        assertEquals("android", item.text("updatedFrom"))

        val theirs = "typed-manager-${rig().run}"
        assertEquals(MaterialLineSave.Saved, editor(manager, theirs) { e, session -> e.add(session, "job1", glue, catalogue = emptyList()) })
        assertNull(rig().stored(admin.db, item(theirs)))
    }
}
