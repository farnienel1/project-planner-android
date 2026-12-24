package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.text

/**
 * A wholesaler made and changed ([WholesalerEditor], parity A51) against **web's real security rules** on the Firebase
 * emulator, with the app's own writer and the real rulebook: an edit is one transaction, so the rules must allow its read
 * of `wholesalers/{id}` as well as its update, and two people's changes both stay (RULEBOOK §1 "Two people edit one
 * document"). Skipped (not failed) when the emulators are not running; how to run it: `MaterialLineRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class WholesalerEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("wholesaler")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                rig = r
            }
        }
    }

    private fun editor(who: WriterRulesRig.Person, id: String) =
        WholesalerEditor(TestEngine.engine, rig!!.writer(who.db), FirestoreDocumentReader(who.db), MutableStateFlow(true), newId = { id })

    @Test fun twoPeoplesChangesToOneFirmBothStay() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val id = "wholesaler-${rig.run}"
        val path = WholesalerEditor.path(rig.session(admin), id)
        val al = WholesalerContactInput("al", "Al", "al@bolt.test", isPrimary = true)
        val asOpened = WholesalerInput("Bolt Trade", "Fixings", "1 High Street", "", listOf(al))
        val opened = WholesalerOpened(id, asOpened)
        assertEquals(WholesalerSave.Saved, editor(admin, id).save(rig.session(admin), null, asOpened))

        // Both opened the firm now. The manager changes the address and Al's email, and adds Cy as the primary contact.
        val theirs = asOpened.copy(
            address = "5 Side Street",
            contacts = listOf(al.copy(email = "new@bolt.test", isPrimary = false), WholesalerContactInput("cy", "Cy", "cy@bolt.test", isPrimary = true)),
        )
        assertEquals(WholesalerSave.Saved, editor(manager, id).save(rig.session(manager), opened, theirs))
        // The admin, still on the firm as it was opened, changes the trade and Al's mobile.
        val mine = asOpened.copy(trade = "Electrical", contacts = listOf(al.copy(phone = "07700 900009")))
        assertEquals(WholesalerSave.Saved, editor(admin, id).save(rig.session(admin), opened, mine))

        val stored = rig.stored(admin.db, path)!!
        assertEquals("5 Side Street" to "Electrical", stored.text("address") to stored.text("trade"))
        assertEquals("cy", stored.text("primaryContactId"))
        val (first, second) = stored["contacts"]!!.jsonArray.map { it.jsonObject }
        assertEquals("new@bolt.test" to "07700 900009", first.text("email") to first.text("phone"))
        assertEquals("Cy", second.text("name"))
        for (contact in listOf(first, second)) assertNotNull("a Firestore Timestamp", contact["createdAt"]!!.jsonObject["seconds"])
        assertEquals("android", stored.text("updatedFrom"))
        assertEquals(admin.uid, stored.text("updatedBy"))
    }

    @Test fun aFirmDeletedMeanwhileIsNotMadeAgain() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val id = "wholesaler-gone-${rig.run}"
        val input = WholesalerInput("Gone Trade", contacts = listOf(WholesalerContactInput("al", "Al", "al@gone.test", isPrimary = true)))
        val session = rig.session(admin)
        assertEquals(WholesalerSave.Saved, editor(admin, id).save(session, null, input))
        assertEquals(WholesalerSave.Saved, editor(admin, id).delete(session, id))
        assertEquals(
            WholesalerSave.Failed("This was deleted on another device."),
            editor(admin, id).save(session, WholesalerOpened(id, input), input.copy(trade = "Fixings")),
        )
        assertNull(rig.stored(admin.db, WholesalerEditor.path(session, id)))
    }
}
