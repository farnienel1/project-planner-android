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
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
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

    private suspend fun creator(rig: WriterRulesRig, who: WriterRulesRig.Person) = rig.stored(who.db, "organizations/${rig.org}")!!.text("creatorUserId")

    private suspend fun transfer(rig: WriterRulesRig, from: WriterRulesRig.Person, to: WriterRulesRig.Person): SuperAdminTransferResult {
        val session = rig.session(from)
        return SuperAdminTransfer(TestEngine.engine, rig.writer(from.db), FirestoreUserDeleteReads(TestEngine.engine, from.db), MutableStateFlow(true))
            .transfer(session, page(session.userDocument, rig.people.map { JsonObject(it.document + ("id" to JsonPrimitive(it.uid))) }), to.uid)
    }

    /** The person's own Edit user page, as far as the transfer reads it. */
    private fun page(me: JsonObject, everyone: List<JsonObject>) = EditUserState.Ready(
        summary = PersonState.Ready(me, "Admin", "", "active", "—", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = me, person = me, roster = everyone, storedRoster = everyone, members = null, level = "admin", isSelf = true, viewerIsAdmin = true, ghost = false,
        superAdmin = true, canEdit = true, sections = EditUserSections(true, true, true, true, true, true, true), canChangeLineManager = false, canWriteName = true,
        permissionRows = emptyList(), candidates = emptyList(), selectedLineManagerIds = emptyList(), hasNoLineManager = false,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("", "", "", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "", onlineOnlyMessage = "", pendingSyncLabel = "", offline = false,
    )
}
