package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.text

/**
 * Change Super Admin (parity A56) against **web's real security rules** on the Firebase emulator, with the real rulebook
 * and the app's own writer: the Super Admin's one transaction is accepted, and another administrator's writes nothing. Skipped
 * (not failed) when the emulators are not running; how to run it: [DeadlineRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class SuperAdminTransferRulesEmulatorTest {
    @Test fun theSuperAdminPassesItOnAndNobodyElseCan() = runBlocking {
        assumeTrue(WriterRulesRig.SKIPPED, WriterRulesRig.emulatorsUp)
        val rig = WriterRulesRig("super")
        rig.organisation()
        val ada = rig.person("ada", "admin", extra = rigObj("isSuperAdmin" to true))
        val bea = rig.person("bea", "admin")
        val cal = rig.person("cal", "admin")
        rig.seed("organizations", rig.org, rigObj("name" to rig.orgName, "country" to "GB", "creatorUserId" to ada.uid))

        assertEquals(SuperAdminTransferResult.NoLongerSuperAdmin, transfer(rig, cal, bea))
        assertEquals(ada.uid, creator(rig, ada))

        assertEquals(SuperAdminTransferResult.Changed, transfer(rig, ada, bea))
        assertEquals(bea.uid, creator(rig, bea))
        val now = listOf(bea, ada).map { rig.stored(bea.db, "users/${it.uid}")!! }
        assertEquals(listOf(JsonPrimitive(true), JsonPrimitive(false)), now.map { it["isSuperAdmin"] })
        assertEquals(listOf("Bea", "Ada"), now.map { it.text("firstName") })
    }

    /** Delete my account (parity A22): the Super Admin is offered the other administrator, passes it on, and only then may go. */
    @Test fun theAccountMayGoOnceSuperAdminIsPassedOn() = runBlocking {
        assumeTrue(WriterRulesRig.SKIPPED, WriterRulesRig.emulatorsUp)
        val rig = WriterRulesRig("leaving")
        rig.organisation()
        val ada = rig.person("ada", "admin", extra = rigObj("isSuperAdmin" to true, "passwordSet" to true))
        val bea = rig.person("bea", "admin", extra = rigObj("passwordSet" to true))
        rig.seed("organizations", rig.org, rigObj("name" to rig.orgName, "country" to "GB", "creatorUserId" to ada.uid))

        val reads = FirestoreUserDeleteReads(TestEngine.engine, ada.db)
        val transfers = SuperAdminTransfer(TestEngine.engine, rig.writer(ada.db), reads, MutableStateFlow(true))
        val handover = AccountDeletionHandover(TestEngine.engine, AccountDeleter(TestEngine.engine, NoBackend), transfers, reads)
        val session = rig.session(ada)
        val before = handover.check(session, everyone(rig)) as DeletionStart.Handover
        assertEquals(listOf(bea.uid), before.change!!.successors.map { it.id })
        // The session still holds Ada as the Super Admin she was: only the server's documents count.
        assertEquals(HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete), handover.handOver(session, everyone(rig), bea.uid))
        assertEquals(bea.uid, creator(rig, bea))
    }

    private object NoBackend : AccountDeletionBackend {
        override suspend fun checkPassword(password: String) = error("nothing is deleted here")
        override suspend fun idToken() = error("nothing is deleted here")
        override suspend fun post(token: String, body: String) = error("nothing is deleted here")
        override suspend fun loginIsGone() = error("nothing is deleted here")
    }

    private fun everyone(rig: WriterRulesRig) = rig.people.map { JsonObject(it.document + ("id" to JsonPrimitive(it.uid))) }

    private suspend fun creator(rig: WriterRulesRig, who: WriterRulesRig.Person) = rig.stored(who.db, "organizations/${rig.org}")!!.text("creatorUserId")

    private suspend fun transfer(rig: WriterRulesRig, from: WriterRulesRig.Person, to: WriterRulesRig.Person): SuperAdminTransferResult {
        val session = rig.session(from)
        return SuperAdminTransfer(TestEngine.engine, rig.writer(from.db), FirestoreUserDeleteReads(TestEngine.engine, from.db), MutableStateFlow(true))
            .transfer(session, everyone(rig), to.uid)
    }
}
