package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.variationCostLineFields
import us.projectplanner.android.rulebook.variationLabourLineFields
import us.projectplanner.android.rulebook.variationMaterialLineFields
import java.util.UUID

/**
 * Adding, editing and changing the status of a variation (parity A52) against **web's real security rules** on the
 * Firebase emulator (web's `firestore.rules` read in place, never copied): `variations/{id}`, its copy
 * `settings/variationItem_{id}` and the job's log `settings/variations_{jobId}`. Every save goes through the app's own
 * [VariationEditor] and [us.projectplanner.android.data.write.FirestoreWriter] with the real rulebook, with every kind of
 * line, as an admin and as a manager who does not manage the job.
 *
 * The reads count as much as the writes: `variations/{id}` is read by its own `parentId`, so the rules refuse a read of one
 * that is not there yet, inside a transaction too, and the whole save with it.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.VariationRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class VariationRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("variations")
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

    /** One person on one new job, as the app holds them. */
    private inner class Site(val who: WriterRulesRig.Person, val session: Session) {
        val job = VariationJob("job-" + UUID.randomUUID().toString().take(8), "projects", "J-1 · Station Road")
        val told = mutableListOf<JsonObject>()
        val editor = VariationEditor(
            engine, rig().writer(who.db), FirestoreDocumentReader(who.db), OfflineGate(engine), MutableStateFlow(true),
            { _, _, row -> told += row },
        )

        suspend fun add(id: String, form: VariationFormInput, existing: List<JsonObject> = emptyList()) =
            editor.add(session, id, job, form, existing, "VO-", 3)

        /** The variation as `variationSaveRow` reads it: what Edit opens on. */
        suspend fun opened(id: String) = (editor.open(session, id) as VariationOpened.Ready).row

        suspend fun variation(id: String) = stored("variations/$id")
        suspend fun copy(id: String) = stored("settings/variationItem_$id")
        suspend fun log() = stored("settings/variations_${job.id}")?.rows("items").orEmpty()

        /** Read as the admin, who may read them all. */
        private suspend fun stored(path: String) = rig().stored(admin.db, "organizations/${rig().org}/$path")
    }

    private fun JsonObject.rows(name: String) = (this[name] as? JsonArray).orEmpty().map { it as JsonObject }

    private suspend fun site(who: WriterRulesRig.Person) = Site(who, rig().session(who))

    private fun newId() = UUID.randomUUID().toString().uppercase()

    /** Every field of the form, its lines made by the rulebook's builders as the screen makes them. */
    private suspend fun form(voNumber: String = "VO-001") = VariationFormInput(
        voNumber = voNumber, heading = "Extra lighting", description = "Asked for by the client.",
        labour = listOf(engine.variationLabourLineFields("L1", "Electrician", 2, 4.0)!!),
        materials = listOf(engine.variationMaterialLineFields("M1", "Cable", "2.5", "m")!!),
        customLines = listOf(engine.variationCostLineFields(VariationCostInput(id = "C1", name = "Skip", description = "Eight yard", quantity = "1", cost = "250"), false)!!),
        subcontractorLines = listOf(engine.variationCostLineFields(VariationCostInput(id = "S1", name = "Acme", subcontractorId = "f1", quoteNumber = "Q-9", quantity = "2", cost = "99.50"), true)!!),
    )

    private fun eachWriter(work: suspend (Site) -> Unit) = runBlocking {
        rig()
        for (who in listOf(admin, manager)) work(site(who))
    }

    @Test fun addIsAcceptedWithItsCopyAndTheJobsLog() = eachWriter { site ->
        val by = site.who.key
        val first = newId()
        assertEquals(by, VariationSave.Saved(first), site.add(first, form()))
        val variation = site.variation(first)!!
        assertEquals(by, listOf("VO-001", "Extra lighting", "open", site.job.id), listOf("voNumber", "heading", "status", "parentId").map { variation.text(it) })
        assertEquals(by, listOf(1, 1, 1, 1), listOf("labour", "materials", "customLines", "subcontractorLines").map { variation.rows(it).size })
        assertEquals("the name the person goes by", site.session.user.text("displayName"), variation.text("createdByName"))
        assertEquals(by, listOf(site.who.uid, "android"), listOf("updatedBy", "updatedFrom").map { variation.text(it) })
        val copy = site.copy(first)!!
        assertEquals(by, "variationItem", copy.text("recordType"))
        assertEquals("$by: the copy holds the whole variation", variation - "updatedAt", copy.filterKeys { it in variation } - "updatedAt")
        assertEquals(by, listOf(first), site.log().map { it.text("id") })

        // The job's log is there now: the second one is an update of it.
        val second = newId()
        assertEquals(by, VariationSave.Saved(second), site.add(second, form("VO-002"), listOf(site.opened(first))))
        assertEquals(by, setOf(first, second), site.log().map { it.text("id") }.toSet())
        assertEquals(by, listOf(first, second), site.told.map { it.text("id") })
    }

    @Test fun addAgainWithTheSameIdIsTheSameVariation() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        val saved = site.variation(id)
        // The reply was lost: the same Save again writes nothing.
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        assertEquals(by, saved, site.variation(id))
        // And with a heading typed since, only that goes in.
        assertEquals(by, VariationSave.Saved(id), site.add(id, form().copy(heading = "Extra lighting, hall")))
        val now = site.variation(id)!!
        assertEquals(by, "Extra lighting, hall", now.text("heading"))
        assertEquals(by, listOf("VO-001", saved!!.text("createdByUid")), listOf("voNumber", "createdByUid").map { now.text(it) })
        assertEquals(by, "Extra lighting, hall", site.copy(id)!!.text("heading"))
        assertEquals(by, listOf(id to "Extra lighting, hall"), site.log().map { it.text("id") to it.text("heading") })
    }

    @Test fun anEditIsAcceptedOnAllThree() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        val changed = form().copy(heading = "Extra double socket", description = "By the door.", materials = emptyList())
        assertEquals(by, VariationSave.Saved(id), site.editor.edit(site.session, site.opened(id), changed))
        for (document in listOf(site.variation(id)!!, site.copy(id)!!, site.log().single())) {
            assertEquals(by, listOf("Extra double socket", "By the door."), listOf("heading", "description").map { document.text(it) })
            assertTrue(by, document.rows("materials").isEmpty())
            assertEquals("$by: the rest as it was", listOf(1, 1, 1), listOf("labour", "customLines", "subcontractorLines").map { document.rows(it).size })
        }
    }

    @Test fun everyStatusIsAcceptedOnAllThree() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        for ((index, status) in listOf("submitted", "closed", "open").withIndex()) {
            assertEquals("$by $status", VariationSave.Saved(id), site.editor.setStatus(site.session, id, status))
            for (document in listOf(site.variation(id)!!, site.copy(id)!!, site.log().single())) {
                assertEquals("$by $status", status, document.text("status"))
                assertEquals("$by $status", status != "open", document.flag("voNumberLocked"))
                assertEquals("$by $status", index + 2, document.rows("statusHistory").size)
            }
        }
    }

    @Test fun anOperativeIsRefusedAndNothingIsWritten() = runBlocking {
        rig()
        val site = site(operative)
        val id = newId()
        val result = site.add(id, form())
        assertTrue("$result", result is VariationSave.Failed)
        // One transaction, all or none. (The rules refuse even the admin a read of a variation that is not there.)
        assertNull(site.copy(id))
        assertTrue(site.log().isEmpty())
        assertTrue(site.told.isEmpty())
    }
}
