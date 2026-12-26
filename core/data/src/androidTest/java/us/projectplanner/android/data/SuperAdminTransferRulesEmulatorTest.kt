package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.superAdminTransferWrites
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

    /**
     * 1.197.0 (P950), the rules alone: from the documents as stored to who is offered and what is written, whichever order the
     * database gives. The expected answers are node's of the same people. Nobody whose account was read and names no company is
     * offered; one who could not be read (Ray) still is.
     */
    @Test fun somebodyWhoseAccountNamesNoCompanyIsNeverOffered() = runBlocking {
        val engine = TestEngine.engine
        fun account(id: String, email: String, company: String?, role: String = "admin") = StoredDocument(id, JsonObject(
            rigObj("email" to email, "firstName" to id, "isActive" to true, "passwordSet" to true, "role" to role, "permissions" to rigObj(if (role == "admin") "adminAccess" to true else "operativeMode" to true)) +
                listOfNotNull(company?.let { "organizationId" to JsonPrimitive(it) }),
        ))
        val ada = account("a1", "a@x.test", "org1")
        val everybody = listOf(
            // Bea's second account, which names no company, stands before her own.
            account("b0", "B@x.test", null), account("r1", "r@x.test", null), account("v1", "v@x.test", "org2"), account("n2", "n2@x.test", "  "), account("n1", "n@x.test", null),
            account("t1", "t@x.test", null, "operative"), account("m1", "m@x.test", "org1", "operative"), account("b1", "b@x.test", "org1"), ada,
        )
        val none = engine.accountsNamingNoCompany(everybody.filter { it.id != "r1" })!!
        assertEquals(setOf("b0", "n2", "n1", "t1"), none)
        val marked = everybody.map { StoredDocument(it.id, namingNoCompany(it.data, none = it.id in none)) }
        val me = JsonObject(ada.data + ("id" to JsonPrimitive("a1")))
        for (people in listOf(marked, marked.reversed())) {
            val rows = engine.parseAccounts(people, "Europe/London")!!
            assertEquals("the reader leaves the field out", none, rows.filter(::namesNoCompany).map { it.text("id") }.toSet())
            val list = engine.peopleListFirst(rows)!!
            assertEquals("each once", everybody.map { it.id }.sorted(), list.map { it.text("id")!! }.sorted())
            assertEquals("of Bea's two the people list has the second one, so her own comes last", "b1", list.last().text("id"))
            val change = superAdminOffer(engine, me, me, "a1", rows, "org1", withMembers = true)!!.change!!
            assertEquals(listOf("b1", "r1") to listOf("m1"), change.successors.map { it.id } to change.promotable.map { it.id })
        }
        val stored = marked.filter { it.id in setOf("a1", "b1", "n1", "b0") }
            .map { JsonObject(it.data + mapOf("id" to JsonPrimitive(it.id), "homeOrganizationId" to (it.data["organizationId"] ?: JsonNull))) }
        suspend fun paths(to: String, roster: List<JsonObject>) = engine.superAdminTransferWrites("org1", "a1", to, "a1", roster)!!.value?.map { it.path }
        assertEquals("refused, so nothing is written", null, paths("n1", stored))
        fun moved(to: String) = listOf("organizations/org1", "users/$to", "users/$to/orgMemberships/org1", "users/a1", "users/a1/orgMemberships/org1")
        assertEquals(moved("b1"), paths("b1", stored))
        assertEquals("as before while it is not known", moved("n1"), paths("n1", stored.map { namingNoCompany(it, none = false) }))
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
