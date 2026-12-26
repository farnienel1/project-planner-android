package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
 * where a write that touched `documents` would need `subDocsWrite`, and `settings/tradeTypeInventory`'s for the people
 * who may save a firm, an admin and a manager. Skipped (not failed) when the emulators are not
 * running; how to run it: `MaterialLineRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorFirmEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("subcontractorfirm")
                r.organisation()
                // The company's security switches as production has them, for this organisation only.
                r.seed("platformConfig", "app", rigObj(
                    "enforcedReadsOrganizationIds" to listOf(r.org), "privatePayOrganizationIds" to listOf(r.org),
                    "operativeOwnLeaveOrganizationIds" to listOf(r.org),
                ))
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                rig = r
            }
        }

        @AfterClass @JvmStatic
        fun switchesOff() {
            rig?.seed("platformConfig", "app", rigObj())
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
        // Still from the firm as first opened: a website saved by one stays when another then changes the address.
        assertEquals(SubcontractorFirmSave.Saved, editor.save(session, opened, input.copy(website = "bolt.test")))
        assertEquals(SubcontractorFirmSave.Saved, editor.save(session, opened, input.copy(address = "9 New Road")))
        val both = rig.stored(admin.db, path)!!
        assertEquals("bolt.test" to "9 New Road", both.text("website") to both.text("address"))
        assertEquals(contacts, both["contacts"]!!.jsonArray.map { it.jsonObject })
    }

    /** The first trades of a company make the document; a manager's new one joins them, and one it has is not repeated. */
    @Test fun aNewTradeJoinsTheCompanysTradeTypes() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val path = "organizations/${rig.org}/settings/tradeTypeInventory"
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        suspend fun add(who: WriterRulesRig.Person, session: Session, trade: String) {
            val editor = SubcontractorFirmEditor(TestEngine.engine, rig.writer(who.db), FirestoreDocumentReader(who.db), MutableStateFlow(true), scope = scope)
            assertEquals(SubcontractorFirmSave.Saved, editor.save(session, null, SubcontractorFirmInput("Firm of $trade", trade)))
            scope.coroutineContext.job.children.toList().joinAll()
        }
        suspend fun trades() = rig.stored(admin.db, path)!!["trades"]!!.jsonArray.map { it.jsonPrimitive.content }
        add(admin, rig.session(admin), "Thatching")
        assertTrue("Thatching" in trades())
        val mayManage = rigObj("role" to "manager", "permissions" to mapOf("manager" to true, "subContractors" to true))
        add(manager, rig.session(manager).copy(userDocument = mayManage), "Glazing")
        add(manager, rig.session(manager).copy(userDocument = mayManage), "THATCHING")
        assertEquals(listOf("Glazing", "Thatching"), trades().filter { it.lowercase() in setOf("glazing", "thatching") }.sorted())
        assertEquals(manager.uid, rig.stored(admin.db, path)!!.text("updatedBy"))
        // The manager reads the admin's trade back, to be suggested.
        val editor = SubcontractorFirmEditor(TestEngine.engine, rig.writer(manager.db), FirestoreDocumentReader(manager.db), MutableStateFlow(true))
        assertTrue("Thatching" in editor.companyTrades(rig.session(manager))!!)
    }
}
