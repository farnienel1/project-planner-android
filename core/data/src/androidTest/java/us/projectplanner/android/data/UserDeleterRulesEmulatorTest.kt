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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.AccountsOnEmail
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.text

/**
 * Delete user ([UserDeleter], parity A55 and A56) against **web's real security rules** on the Firebase emulator, with the
 * real rulebook, the app's own server reads and writer, and the notice to the admins ([OperativeDeletedNotifier]). The
 * company's security switches are on. Known issues #380 and #381: a row linked to the person with no email goes with them, one
 * linked to them on somebody else's email stays, and every other admin is told. The jobs a person managed are [UserEditor]'s.
 *
 * Skipped (not failed) when the emulators are not running; how to run it: [DeadlineRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class UserDeleterRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var ada: WriterRulesRig.Person
        private lateinit var bea: WriterRulesRig.Person
        /** A manager with the Operatives permission. */
        private lateinit var mia: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("userdelete")
                r.organisation()
                r.securitySwitchesOn()
                ada = r.person("ada", "admin")
                bea = r.person("bea", "admin")
                mia = r.person("mia", "manager", extra = rigObj("operatives" to true))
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

    private object NoJobs : ManagedJobsRemoval {
        override suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail, only: Set<String>?): UserEditSave = UserEditSave.NothingToSave
        override suspend fun naming(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail) = emptySet<String>()
    }

    /** The company's `members`: the three above, and the operative [id]. */
    private fun members(id: String) = rigObj(ada.uid to "admin", bea.uid to "admin", mia.uid to "manager", id to "operative")

    /**
     * An operative of the company with what their account holds, and four rows named after [key]: on their email, linked to
     * them with no email, linked to them on Kim's email, and one in the managers list. Their document with its `id`.
     */
    private fun operative(key: String): JsonObject {
        val r = rig()
        val company = "organizations/${r.org}"
        val id = "$key-${r.run}"
        val email = "$id@example.test"
        val document = rigObj(
            "firstName" to "Olly", "lastName" to "Older", "email" to email, "role" to "operative", "operativeMode" to true,
            "permissions" to mapOf("operativeMode" to true), "organizationId" to r.org, "isActive" to true, "passwordSet" to true,
        )
        r.seed("users", id, document)
        r.seed("users/$id/private", "taxIds", rigObj("utrNumber" to "1", "vatNumber" to ""))
        r.seed("users/$id/orgMemberships", r.org, rigObj("organizationId" to r.org, "role" to "operative"))
        r.seed("$company/userEmails", email, rigObj("userId" to id))
        r.seed("organizations", r.org, rigObj("name" to r.orgName, "country" to "GB", "members" to members(id)))
        r.seed("$company/operatives", "$key-email", rigObj("email" to email, "firstName" to "Olly"))
        r.seed("$company/operatives", "$key-linked", rigObj("linkedUserId" to id, "firstName" to "Olly"))
        r.seed("$company/operatives", "$key-kim", rigObj("linkedUserId" to id, "email" to "kim-${r.run}@example.test", "firstName" to "Kim"))
        r.seed("$company/managers", "$key-manager", rigObj("userId" to id, "firstName" to "Olly"))
        return JsonObject(document + ("id" to JsonPrimitive(id)))
    }

    /** Edit user opened on [stored], as far as a delete reads it. */
    private suspend fun opened(stored: JsonObject, colleagues: List<JsonObject> = emptyList()): EditUserState.Ready {
        val id = stored.text("id")!!
        val person = engine.parseUserDocument(id, JsonObject(stored - "id"), null, WriterRulesRig.ZONE)!!
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = stored, person = person, roster = rig().roster() + person, storedRoster = listOf(stored) + colleagues, members = members(id),
            level = "operative", isSelf = false, viewerIsAdmin = false, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(false, true, false, true, false, true, false),
            canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = emptyList(), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("", "", "", on = true), sensitive = SensitiveFields.HeldByAdmin(""),
            active = true, lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "", onlineOnlyMessage = "", pendingSyncLabel = "",
            offline = false,
        )
    }

    /** [who] deletes [person] with the app's own parts; the notices have been sent (or refused) by the time this returns. */
    private suspend fun delete(who: WriterRulesRig.Person, person: JsonObject, colleagues: List<JsonObject> = emptyList()): UserDeleteResult {
        val writer = rig().writer(who.db)
        val reader = FirestoreDocumentReader(who.db)
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val rosters = SessionNoticeRosters(engine, ReplaySessionContext(), { who.uid }, reader, FirestoreOrganizationUsersQuery(who.db))
        val notices = BookingLeaveNotices(engine, writer, reader, rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val deleter = UserDeleter(
            engine, writer, FirestoreUserDeleteReads(engine, who.db), NoJobs, MutableStateFlow(true),
            deletedNotices = OperativeDeletedNotifier(engine, rosters, notices, scope),
        )
        val result = deleter.delete(rig().session(who), opened(person, colleagues))
        scope.coroutineContext.job.children.toList().joinAll()
        return result
    }

    /** The rows of [key] left in the company's [list], as Bea reads them. */
    private suspend fun rows(list: String, key: String): List<String> =
        bea.db.collection("organizations/${rig().org}/$list").get().await().documents.map { it.id }.filter { it.startsWith("$key-") }.sorted()

    /** The accounts of the company, as Bea reads them. */
    private suspend fun accounts(): List<String> =
        bea.db.collection("users").whereEqualTo("organizationId", rig().org).get().await().documents.map { it.id }

    /** Whose the company's email claim on [person]'s email is, as Bea reads it; null when there is none. */
    private suspend fun claim(person: JsonObject): String? =
        rig().stored(bea.db, "organizations/${rig().org}/userEmails/${person.text("email")}")?.text("userId")

    /** What [who]'s inbox says about [id], as their own phone reads it. */
    private suspend fun inbox(who: WriterRulesRig.Person, id: String): List<List<String?>> =
        who.db.collection("organizations/${rig().org}/notifications").whereEqualTo("userId", who.uid).get().await().documents
            .map { FirestoreJson.document(it.data) }.filter { it.text("relatedId") == id }
            .map { row -> listOf("type", "title", "message", "actorUserId", "organizationId").map { row.text(it) } }

    private fun told(by: WriterRulesRig.Person) = listOf(listOf("operative_deleted", "Operative deleted", "Olly Older was deleted.", by.uid, rig().org))

    @Test fun anAdminDeletesAnOperativeWithTheRowsThatAreTheirs() = runBlocking<Unit> {
        val olly = operative("olly")
        val id = olly.text("id")!!
        assertTrue("there before", id in accounts())
        assertEquals("and their email is theirs", id, claim(olly))
        // What the company kept of them while their own company was another one goes too (1.195.0).
        rig().seed("organizations/${rig().org}/memberDetails", id, rigObj("mobileNumber" to "0712"))

        val result = delete(ada, olly)
        assertTrue("$result", result is UserDeleteResult.Deleted)

        assertFalse("the account is gone", id in accounts())
        assertNull("and its email is free again", claim(olly))
        assertNull(rig().stored(bea.db, "organizations/${rig().org}/memberDetails/$id"))
        assertEquals("the row on Kim's email stays", listOf("olly-kim"), rows("operatives", "olly"))
        assertEquals(emptyList<String>(), rows("managers", "olly"))
        val members = rig().stored(bea.db, "organizations/${rig().org}")!!["members"] as JsonObject
        assertEquals("off the company's list, and nobody else", setOf(ada.uid, bea.uid, mia.uid), members.keys)

        assertEquals("the other admin is told, once", told(by = ada), inbox(bea, id))
        assertTrue("not the one who did it", inbox(ada, id).isEmpty())
        assertTrue("nor a manager", inbox(mia, id).isEmpty())
    }

    /**
     * 1.182.0, 1.186.0 (P812): two people on one address. The company's claim on it is Kim's, and stays hers when Olly is
     * deleted, with her row and the booking under it; what is Olly's goes. A row that names neither of them ("Olly", no
     * surname) is whose the claim is.
     */
    @Test fun aSharedEmailStaysWithTheOneItNames() = runBlocking<Unit> {
        val olly = operative("shared")
        val id = olly.text("id")!!
        val kim = JsonObject(olly - "id" + ("firstName" to JsonPrimitive("Kim")))
        rig().seed("users", "kim-$id", kim)
        val company = "organizations/${rig().org}"
        val email = olly.text("email")!!
        rig().seed("$company/userEmails", email, rigObj("userId" to "kim-$id"))
        rig().seed("$company/operatives", "shared-hers", rigObj("email" to email, "linkedUserId" to "kim-$id", "firstName" to "Kim", "lastName" to "Older"))
        rig().seed("$company/operatives", "shared-his", rigObj("email" to email, "firstName" to "Olly", "lastName" to "Older"))
        val soon = mapOf("__seconds" to System.currentTimeMillis() / 1000 + 3 * 24 * 3_600)
        for (row in listOf("shared-hers", "shared-his")) rig().seed("$company/bookings", row, rigObj("operativeId" to row, "date" to soon))

        val result = delete(ada, olly, colleagues = listOf(JsonObject(kim + ("id" to JsonPrimitive("kim-$id")))))
        assertTrue("$result", result is UserDeleteResult.Deleted)
        assertFalse("the account is gone", id in accounts())
        assertTrue("hers is not", "kim-$id" in accounts())
        assertEquals("kim-$id", claim(olly))
        assertEquals("her row stays, his go", listOf("shared-email", "shared-hers", "shared-kim"), rows("operatives", "shared"))
        assertEquals("so does the booking under it", listOf("shared-hers"), rows("bookings", "shared"))
    }

    /** RULEBOOK §11, 1.31.0: the account step is several single writes, and `managers` rows are for admins alone. */
    @Test fun anOperativesManagerDoesTheSameAndLeavesTheManagersList() = runBlocking<Unit> {
        val otto = operative("otto")
        val id = otto.text("id")!!
        assertEquals("their email is theirs", id, claim(otto))

        val result = delete(mia, otto)
        assertTrue("$result", result is UserDeleteResult.Deleted)

        assertFalse("the account is gone", id in accounts())
        assertNull("and its email is free again", claim(otto))
        assertEquals("the row on Kim's email stays", listOf("otto-kim"), rows("operatives", "otto"))
        assertEquals(listOf("otto-manager"), rows("managers", "otto"))
        val members = rig().stored(bea.db, "organizations/${rig().org}")!!["members"] as JsonObject
        assertEquals(setOf(ada.uid, bea.uid, mia.uid), members.keys)

        for (admin in listOf(ada, bea)) assertEquals("every admin is told, once", told(by = mia), inbox(admin, id))
        assertTrue("not the one who did it", inbox(mia, id).isEmpty())
    }
}
