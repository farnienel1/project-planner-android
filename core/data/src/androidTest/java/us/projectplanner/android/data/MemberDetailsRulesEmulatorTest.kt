package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.profilePhotoWriteFields
import us.projectplanner.android.rulebook.text

/**
 * What a company keeps of somebody whose own company is another one (RULEBOOK §11, 1.195.0), against **web's real security
 * rules**, through the app's own classes and the real rulebook: `organizations/{orgId}/memberDetails/{uid}` and their
 * membership of the company are written, and `users/{uid}` never is (web `memberDetailsWrites`, `orgMembershipWriteFields`).
 *
 * Skipped (not failed) when the emulators are not running; see [OwnAccountRulesEmulatorTest] for how to run it.
 */
@RunWith(AndroidJUnit4::class)
class MemberDetailsRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        /** At home in the other company, and an operative here. */
        private lateinit var visitor: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("details")
                val other = "org-details-other-${r.run}"
                r.organisation()
                r.organisation(other, "Another company")
                r.securitySwitchesOn()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager", extra = rigObj("operatives" to true))
                visitor = r.person(
                    "vic", "operative", organizationId = other, extra = rigObj("mobileNumber" to "THERE", "tradeTypePreset" to "Plumber"),
                    membershipHere = rigObj("organizationId" to r.org, "role" to "operative", "status" to "active", "permissions" to mapOf("operativeMode" to true)),
                )
                r.seed("organizations", r.org, rigObj("name" to r.orgName, "country" to "GB", "members" to rigObj(admin.uid to "admin", manager.uid to "manager", visitor.uid to "operative")))
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val recordPath get() = "organizations/${rig().org}/memberDetails/${visitor.uid}"
    private val membershipPath get() = "users/${visitor.uid}/orgMemberships/${rig().org}"
    private suspend fun record(): JsonObject? = rig().stored(admin.db, recordPath)

    /** Their account as the other company has it: nothing here ever changes it. */
    private suspend fun accountIsAsItWas() {
        val account = visitor.db.document("users/${visitor.uid}").get().await().data.orEmpty()
        assertEquals(listOf("THERE", "Plumber", null), listOf(account["mobileNumber"], account["tradeTypePreset"], account["updatedBy"]))
    }

    /** The visitor's session in this company, their account saying whose they are. */
    private suspend fun here(): Session = rig().session(visitor).copy(organizationId = rig().org)

    private suspend fun page(): EditUserState.Ready {
        val stored = JsonObject(visitor.document + ("id" to JsonPrimitive(visitor.uid)))
        // Their line manager here, as the page reads it off this company's record of them: a save without one is refused (§9).
        val withManager = JsonObject(visitor.document + rigObj("assignedManagerUserIds" to listOf(manager.uid), "assignedManagerUserId" to manager.uid))
        val person = engine.parseUserDocument(visitor.uid, withManager, null, WriterRulesRig.ZONE)!!
        val roster = rig().roster() + person
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = stored, person = person, roster = roster, storedRoster = listOf(stored), members = rigObj(admin.uid to "admin", visitor.uid to "operative"),
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(true, true, true, true, true, true, true, trade = true),
            canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = listOf(manager.uid), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("", "", "", on = true), sensitive = SensitiveFields.HeldByAdmin(""),
            active = true, lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "", onlineOnlyMessage = "", pendingSyncLabel = "",
            offline = false, entitlement = LeaveEntitlement.of(person),
        )
    }

    private fun editor(who: WriterRulesRig.Person) =
        UserEditor(engine, rig().writer(who.db), FirestorePlannedListener(who.db), MutableStateFlow(true), reads = FirestoreUserDeleteReads(engine, who.db))

    @Test fun anAdminsSaveGoesOnTheRecordAndTheMembership() = runBlocking<Unit> {
        val r = rig()
        r.remove("organizations/${r.org}/memberDetails", visitor.uid)
        val edit = UserEdit(
            page(), toggles = mapOf("materials" to true), trade = TradePick("Electrician", ""), annualLeaveEnabled = false,
            leave = LeaveEntitlementChange(daysText = "28", startDay = Answered("2026-06-01")), mobile = "07700 900222",
        )
        // This page has no entry of theirs on the Operatives list to copy it to, and says so ([PeopleOvertimeRulesEmulatorTest] has one).
        assertEquals(UserEditSave.SavedRowNotUpdated(null), editor(admin).save(r.session(admin), edit))
        val kept = record()!!
        assertEquals(
            listOf("Electrician", "07700 900222", "2026-06-01", admin.uid, "android"),
            listOf("tradeTypePreset", "mobileNumber", "employmentStartDate", "updatedBy", "updatedFrom").map { kept.text(it) },
        )
        assertEquals(JsonPrimitive(false), kept["annualLeaveEnabled"])
        assertEquals("28", kept["annualLeaveDaysPerYear"].toString().removeSuffix(".0"))
        val membership = r.stored(admin.db, membershipPath)!!
        assertEquals("true", (membership["permissions"] as JsonObject)["materials"].toString())
        accountIsAsItWas()
    }

    /** A manager with the Operatives permission is no admin of the company: the same writes are the rules' to refuse. */
    @Test fun aManagerMayNotWriteTheRecord() = runBlocking<Unit> {
        val r = rig()
        val before = record()
        val split = memberDetailsSplit(
            engine, r.writer(manager.db), r.org, homeOrganizationOf(visitor.document), visitor.uid, rigObj("tradeTypePreset" to "Roofer"), emptyList(), emptyList(),
            writerUserId = manager.uid, writerIsAdmin = true,
        )!!
        val result = r.writer(manager.db).batch(split.ops(visitor.uid), manager.uid, SyncWriteTrigger.USER_ACTION)
        assertEquals("permission-denied", (result as WriteResult.Failed).code)
        assertEquals(before, record())
    }

    @Test fun aPhotosLinkGoesOnTheRecord() = runBlocking<Unit> {
        val r = rig()
        val fields = engine.profilePhotoWriteFields("https://example.test/photo.jpg")!!
        for ((who, isAdmin) in listOf(admin to true, visitor to false)) {
            val split = memberDetailsSplit(
                engine, r.writer(who.db), r.org, homeOrganizationOf(visitor.document), visitor.uid, fields.set, fields.remove, fields.serverTimeFields, who.uid, isAdmin,
            )!!
            assertTrue("nothing of it is their account's", split.account.isEmpty)
            assertEquals(WriteResult.Saved, r.writer(who.db).batch(split.ops(visitor.uid), who.uid, SyncWriteTrigger.USER_ACTION))
            assertEquals("https://example.test/photo.jpg" to who.uid, record()!!.let { it.text("profilePhotoURL") to it.text("updatedBy") })
        }
        accountIsAsItWas()
    }

    /** Their own number in this company, with a signal and typed without one. */
    @Test fun theirOwnMobileGoesOnTheRecord() = runBlocking<Unit> {
        val r = rig()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO)
        val writer = r.writer(visitor.db)
        val online = MutableStateFlow(true)
        val own = OwnAccountWriter(engine, writer, store, online)
        assertEquals(OwnSave.Saved, own.saveMobileNumber(here(), visitor.document, "0711", shownMobile = record()?.text("mobileNumber").orEmpty()))
        assertEquals("0711" to visitor.uid, record()!!.let { it.text("mobileNumber") to it.text("updatedBy") })
        online.value = false
        assertEquals(OwnSave.Queued, own.saveMobileNumber(here(), visitor.document, "", shownMobile = "0711"))
        assertEquals(1, OutboxReplayer(store, writer, engine, this).replay(visitor.uid).synced)
        assertNull(record()!!.text("mobileNumber"))
        accountIsAsItWas()
    }
}
