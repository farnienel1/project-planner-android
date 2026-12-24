package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SubcontractorContactForm
import us.projectplanner.android.rulebook.parseSubcontractors
import us.projectplanner.android.rulebook.text

/**
 * A sub contractor firm made and changed ([SubcontractorFirmEditor], parity A46) against **web's real security rules**
 * on the Firebase emulator, with the app's own writer and the real rulebook: `subcontractors/{id}`'s create and update,
 * where a write that touched `documents` would need `subDocsWrite`. Skipped (not failed) when the emulators are not
 * running; how to run it: `MaterialLineRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorFirmEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("subcontractorfirm")
                r.organisation()
                admin = r.person("ada", "admin")
                rig = r
            }
        }
    }

    @Test fun anAdminAddsAFirmAndItsOperativesKeepingWhatIsStored() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val engine: RulebookEngine = TestEngine.engine
        val firmId = "firm-${rig.run}"
        val path = "organizations/${rig.org}/subcontractors/$firmId"
        var next = firmId
        val editor = SubcontractorFirmEditor(engine, rig.writer(admin.db), FirestoreDocumentReader(admin.db), MutableStateFlow(true), newId = { next })
        val session = rig.session(admin)
        assertEquals(SubcontractorFirmSave.Saved, editor.save(session, null, SubcontractorFirmInput("Bolt Ltd", "Electrical", "", "1 High Street")))
        val opened = engine.parseSubcontractors(listOf(StoredDocument(firmId, rig.stored(admin.db, path)!!)))!!.single()

        next = "dee"
        val dee = SubcontractorContactForm("dee", "Dee", "Dale", "", "", "Installer", "Roofer")
        val input = SubcontractorFirmInput("Bolt Ltd", "Electrical", "", "1 High Street")
        assertEquals(SubcontractorFirmSave.Saved, editor.save(session, opened, input.copy(contacts = editor.contactsWith(emptyList(), dee)!!)))
        // The same firm opened before Dee was added: Eve joins, Dee stays.
        val eve = dee.copy(id = "eve", firstName = "Eve")
        assertEquals(SubcontractorFirmSave.Saved, editor.save(session, opened, input.copy(contacts = editor.contactsWith(emptyList(), eve)!!)))
        val stored = rig.stored(admin.db, path)!!
        val contacts = stored["contacts"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Dee Dale", "Eve Dale"), contacts.map { it.text("name") })
        assertNotNull("a Firestore Timestamp", contacts.first()["createdAt"]!!.jsonObject["seconds"])
        assertEquals("android", stored.text("updatedFrom"))
    }
}
