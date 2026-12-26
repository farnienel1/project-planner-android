package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.cannedMemberDetails
import us.projectplanner.android.data.write.cannedTaxNumberChange
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.AccountsOnEmail
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.personAccessChange

/**
 * Edit user's and Change user type's writes (parity A56, A60) against canned rulebook answers. `user-edit-canned.json`
 * was produced by running the packed `canonical-business.js` 1.124.0 with node for exactly the calls these tests make:
 * the fake engine answers only a call whose arguments match exactly, so the tests also prove the input Android builds.
 * Four answers were read from web's TypeScript instead (known issues #717, #718): `permissionsWriteMap` of the stored
 * operative, `userProfileWriteFields` of the one toggle that changed, `SENSITIVE_PROFILE_FIELDS`, and
 * `editOfMissingDocumentIsRefused` for a refused private document.
 * Nothing here decides what is written: the tests check that the editor writes what the builders answer
 * (`userProfileWriteFields`, `memberLineManagerWriteFields`, `userActiveWrites`, `accountTypeChangeWrites`,
 * `sensitiveProfileChangeFields`), where they say, in the order web and iOS write them, and nothing when a rule refuses.
 * The real engine is tested on the emulator (`UserEditRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserEditorTest {
    private val canned: JsonArray = Json.parseToJsonElement(javaClass.getResource("/user-edit-canned.json")!!.readText()).jsonArray

    private class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args, false)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args, it.constant) }
        private fun answer(function: String, args: JsonArray, constant: Boolean): RuleAnswer {
            val hit = calls.firstOrNull {
                it["function"]!!.jsonPrimitive.content == function && (constant || it["args"] == args)
            }
            // RULEBOOK §11: every save then looks for the person's own roster row; these people have none, so nothing
            // is copied (the copy itself is `UserEditorTradeTest`'s).
            if (hit == null && function == "linkedRosterRowFor") return RuleAnswer.Value(JsonNull)
            // The numbers are read in the save's own transaction (1.190.0, point 43).
            if (hit == null && function == cannedTaxNumberChange.first) return RuleAnswer.Value(cannedTaxNumberChange.second(args))
            // RULEBOOK §11 (1.174.0, 1.191.0): every write asks whose account it is (`UserEditorHomeCompanyTest`).
            if (hit == null && function in setOf("homeCompanyEditRefusal", "isHomeOrganization", "ownCompanyIsAnother") + cannedMemberDetails.keys) return RuleAnswer.Value(cannedWriteRules.getValue(function)(args))
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function")
            }
            return hit["answer"]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer")
        }
    }

    /** The jobs `jobManagerRemovalWrites` reads, from the server. */
    private class Jobs(private val rows: Map<String, List<StoredDocument>>) : PlannedListener {
        val asked = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val collection = queries.single().collection
            asked += collection
            return flowOf(PlannedRows(rows[collection].orEmpty(), fromCache = false, failedSources = 0))
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    /** No email claims, and no stored row is ever read (no row of theirs). */
    private object NoClaims : LinkedRowReads {
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims = LinkedRowClaims.Read(emptyMap())
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = StoredRowRead.Gone
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","email":"a@x.test","firstName":"Ada","surname":"Admin","organizationId":"org1","role":"admin","permissions":{"adminAccess":true,"manager":true}}""")
    private val lineManager = json("""{"id":"m1","email":"m1@x.test","firstName":"Mia","surname":"Manager","organizationId":"org1","role":"manager","permissions":{"manager":true},"hasNoLineManager":true}""")
    private val otherManager = json("""{"id":"m2","email":"m2@x.test","firstName":"Max","surname":"Manager","organizationId":"org1","role":"manager","permissions":{"manager":true},"hasNoLineManager":true}""")
    private val operative = json("""{"id":"o1","email":"o1@x.test","firstName":"Olly","surname":"Operative","organizationId":"org1","role":"operative","permissions":{"operativeMode":true,"materials":true,"siteAudit":false},"assignedManagerUserIds":["m1"],"assignedManagerUserId":"m1","isActive":true,"annualLeaveEnabled":true}""")
    private val storedRoster = listOf(admin, lineManager, otherManager, operative)

    private fun session(level: String = "admin") = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = level, user = admin, userDocument = admin,
    )

    private class Setup(val engine: Canned, val sink: FakeSink, val jobs: Jobs, val editor: UserEditor, val online: MutableStateFlow<Boolean>)

    /** [tellScope]: where the admins' notice is sent from (the app's scope); [told] gets each person and number of jobs. */
    private fun setup(
        jobs: Map<String, List<StoredDocument>> = emptyMap(),
        tellScope: CoroutineScope? = null,
        told: MutableList<Pair<JsonObject, Int>> = mutableListOf(),
        reads: UserDeleteReads? = null,
    ): Setup {
        val engine = Canned(canned.map { it.jsonObject })
        val sink = FakeSink()
        val listener = Jobs(jobs)
        val online = MutableStateFlow(true)
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val editor = UserEditor(
            engine, writer, listener, online, readWaitMillis = 1_000, rowCopier = LinkedRowCopier(engine, writer, NoClaims),
            lateScope = tellScope ?: CoroutineScope(Dispatchers.Default),
            removed = tellScope?.let { ManagerRemovedTelling { _, person, jobCount -> told += person to jobCount } },
            reads = reads,
        )
        return Setup(engine, sink, listener, editor, online)
    }

    private suspend fun parsed(engine: RulebookEngine, stored: JsonObject): JsonObject =
        engine.parseUserDocument(stored["id"]!!.jsonPrimitive.content, JsonObject(stored - "id"), null, "Europe/London")!!

    private suspend fun loaded(
        engine: RulebookEngine,
        stored: JsonObject,
        canChangeLineManager: Boolean = true,
        roster: List<JsonObject> = storedRoster,
        level: String = "operative",
        sensitive: SensitiveFields = SensitiveFields.HeldByAdmin("Held by admin"),
        adminMembershipWrite: Boolean = true,
    ): EditUserState.Ready {
        val person = parsed(engine, stored)
        val parsedRoster = roster.map { parsed(engine, it) }
        val summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false)
        return EditUserState.Ready(
            summary = summary, stored = stored, person = person, roster = parsedRoster, storedRoster = roster,
            members = json("""{"a1":"admin","m1":"manager","m2":"manager","o1":"operative"}"""),
            level = level, isSelf = false, viewerIsAdmin = adminMembershipWrite, ghost = false, superAdmin = false, canEdit = true,
            // `editUserAccess(...).sections`: an admin's (the membership written with Active), or an Operatives manager's.
            sections = EditUserSections(canChangeLineManager, true, adminMembershipWrite, true, adminMembershipWrite, true, adminMembershipWrite),
            canChangeLineManager = canChangeLineManager, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null,
            allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = sensitive, active = true,
            lineManagerLockedMessage = "LOCKED", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "Pending sync", offline = false,
            linkedRow = LinkedRowInputs(person, parsedRoster, rows = emptyList(), privatePay = true),
        )
    }

    private fun FakeSink.updates(): List<SinkOp.UpdateDoc> = batches.flatten().filterIsInstance<SinkOp.UpdateDoc>()

    @Test
    fun profileChangesAreOneUpdateOfTheBuildersFieldsWithMetadata() = runTest {
        val s = setup()
        val edit = UserEdit(
            loaded(s.engine, operative),
            lineManagers = LineManagerPick(listOf("m2"), none = false),
            toggles = mapOf("materials" to true, "siteAudit" to true),
            annualLeaveEnabled = false,
        )
        assertEquals(UserEditSave.Saved(), s.editor.save(session(), edit))
        assertEquals(s.engine.missed.toString(), emptyList<String>(), s.engine.missed)
        assertEquals(1, s.sink.batches.size)
        val update = s.sink.updates().single()
        assertEquals("users/o1", update.path)
        // `memberLineManagerWriteFields`' three keys in the home organisation, the allowance switch and the toggle.
        assertEquals(listOf("m2"), update.fields["assignedManagerUserIds"])
        assertEquals("m2", update.fields["assignedManagerUserId"])
        assertEquals(false, update.fields["hasNoLineManager"])
        assertEquals(false, update.fields["annualLeaveEnabled"])
        // Only the toggle that changed, in both places it is stored (iOS `patchChangedUserPermissions`).
        assertEquals(true, update.fields["permissions.siteAudit"])
        assertEquals(true, update.fields["siteAudit"])
        assertFalse("Materials was on already", update.fields.keys.any { "materials" in it })
        assertFalse("never the whole map", "permissions" in update.fields)
        assertFalse("unchanged fields are not re-saved", update.fields.containsKey("email"))
        // `writeMetadataFields(uid, 'android')` and the server time.
        assertEquals("android", update.fields["updatedFrom"])
        assertEquals("SERVER_TIME", update.fields["updatedAt"])
    }

    @Test
    fun aLineManagerChangeTheViewerMayNotMakeIsRefusedWithNothingWritten() = runTest {
        val s = setup()
        val edit = UserEdit(loaded(s.engine, operative, canChangeLineManager = false), lineManagers = LineManagerPick(listOf("m2"), none = false))
        assertEquals(UserEditSave.Refused("LOCKED"), s.editor.save(session(), edit))
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun clearingEveryLineManagerIsRefusedWithTheRulebooksMessage() = runTest {
        val s = setup()
        val edit = UserEdit(loaded(s.engine, operative), lineManagers = LineManagerPick(emptyList(), none = false))
        val out = s.editor.save(session(), edit)
        assertTrue("$out", out is UserEditSave.Refused && out.message.isNotBlank())
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun deactivatingSomeonesLineManagerIsRefusedNamingTheirReports() = runTest {
        val s = setup()
        val edit = UserEdit(loaded(s.engine, lineManager, level = "manager"), active = false)
        val out = s.editor.save(session(), edit)
        assertTrue("$out", out is UserEditSave.Refused && out.message.contains("Olly Operative"))
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun deactivatingWritesTheUsersDocumentThenTheMembershipThenTheJobs() = runTest {
        val project = StoredDocument("p1", json("""{"managerIds":["o1","m1"],"managerId":"o1"}"""))
        val s = setup(jobs = mapOf("projects" to listOf(project)))
        val edit = UserEdit(loaded(s.engine, operative), active = false)
        assertEquals(UserEditSave.Saved(), s.editor.save(session(), edit))
        assertEquals(s.engine.missed.toString(), emptyList<String>(), s.engine.missed)
        val paths = s.sink.written.map { it.first }
        assertEquals("users/o1", paths.first())
        assertEquals(false, s.sink.written.first().second["isActive"])
        assertTrue("$paths", "users/o1/orgMemberships/org1" in paths)
        assertTrue("$paths", paths.any { it.endsWith("projects/p1") })
        assertEquals(listOf("projects", "smallWorks", "managers"), s.jobs.asked)
    }

    /** Known issue #150 (4): web `removeFromManagedJobs` and iOS tell the admins once the jobs are written, and only then. */
    @Test
    fun theAdminsAreToldOnceThePersonIsOffTheirJobs() = runTest {
        val project = StoredDocument("p1", json("""{"managerIds":["o1","m1"],"managerId":"o1"}"""))
        val told = mutableListOf<Pair<JsonObject, Int>>()
        val s = setup(jobs = mapOf("projects" to listOf(project)), tellScope = this, told = told)
        assertEquals(UserEditSave.Saved(), s.editor.save(session(), UserEdit(loaded(s.engine, operative), active = false)))
        advanceUntilIdle()
        assertEquals(listOf(operative to 1), told)

        // Nobody to tell about when no job named them.
        val none = mutableListOf<Pair<JsonObject, Int>>()
        val without = setup(tellScope = this, told = none)
        assertEquals(UserEditSave.Saved(), without.editor.save(session(), UserEdit(loaded(without.engine, operative), active = false)))
        advanceUntilIdle()
        assertEquals(emptyList<Pair<JsonObject, Int>>(), none)
    }

    /** Jobs the server did not confirm are not "off their jobs" yet: nobody is told. */
    @Test
    fun jobsThatWereNotWrittenTellNobody() = runTest {
        val project = StoredDocument("p1", json("""{"managerIds":["o1","m1"],"managerId":"o1"}"""))
        val told = mutableListOf<Pair<JsonObject, Int>>()
        val s = setup(jobs = mapOf("projects" to listOf(project)), tellScope = this, told = told)
        s.sink.onUpdate = { path -> if (path.endsWith("projects/p1")) s.sink.answerAtOnce = Result.failure(Refusal("permission-denied")) }
        assertTrue(s.editor.save(session(), UserEdit(loaded(s.engine, operative), active = false)) is UserEditSave.Failed)
        advanceUntilIdle()
        assertEquals(emptyList<Pair<JsonObject, Int>>(), told)
    }

    /** A delete pressed again: they come off the jobs that named them then, and one that names them only now is left. */
    @Test
    fun somebodyDeletedComesOffTheGivenJobsAlone() = runTest {
        var jobsRead = true
        val listener = object : PlannedListener by Jobs(emptyMap()) {
            private val all = Jobs(mapOf("projects" to listOf("p1", "p2").map { StoredDocument(it, json("""{"managerIds":["o1"]}""")) }))
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                if (jobsRead) all.listen(organizationId, queries, dateFromMs) else flowOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1))
        }
        val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
            "changeRemovesJobManager" to { _ -> JsonPrimitive(true) },
            "jobManagerRemovalWrites" to { a ->
                JsonArray(a[0].jsonObject.getValue("jobs").jsonArray.map { job ->
                    json("""{"path":"organizations/org1/projects/${job.jsonObject["id"]!!.jsonPrimitive.content}","set":{},"remove":["managerIds"]}""")
                })
            },
            "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
            "writeMetadataFields" to { _ -> json("""{"updatedBy":"a1","updatedFrom":"android"}""") },
        ))
        val sink = FakeSink()
        val editor = UserEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), listener, MutableStateFlow(true), readWaitMillis = 1_000)
        val page = loaded(Canned(canned.map { it.jsonObject }), operative)
        val gone = personAccessChange("delete")
        val nobody = AccountsOnEmail(emptyList(), null)
        assertEquals(setOf("organizations/org1/projects/p1", "organizations/org1/projects/p2"), editor.naming(session(), page, gone, nobody))
        assertTrue("only looked at", sink.batches.isEmpty())
        assertEquals(UserEditSave.Saved(), editor.remove(session(), page, gone, nobody, only = setOf("organizations/org1/projects/p1")))
        assertEquals(listOf(listOf("organizations/org1/projects/p1")), sink.batches.map { batch -> batch.map { it.path } })
        assertEquals(UserEditSave.NothingToSave, editor.remove(session(), page, gone, nobody, only = emptySet()))
        jobsRead = false
        assertEquals("not read is not none", null, editor.naming(session(), page, gone, nobody))
    }

    @Test
    fun aManagerWithOperativesWritesOnlyTheUsersDocumentsOnDeactivate() = runTest {
        val s = setup()
        val edit = UserEdit(loaded(s.engine, operative, adminMembershipWrite = false), active = false)
        assertEquals(UserEditSave.Saved(), s.editor.save(session(level = "manager"), edit))
        assertFalse(s.sink.written.any { it.first.contains("orgMemberships") })
    }

    @Test
    fun changeTypeIsOneBatchOfTheUsersDocumentTheMembersMapAndTheMembership() = runTest {
        val s = setup()
        val out = s.editor.changeType(session(), loaded(s.engine, operative), "manager", mapOf("operatives" to true))
        assertEquals(UserEditSave.Saved(), out)
        assertEquals(s.engine.missed.toString(), emptyList<String>(), s.engine.missed)
        val batch = s.sink.batches.single()
        val profile = batch.filterIsInstance<SinkOp.UpdateDoc>().first { it.path == "users/o1" }
        assertEquals("manager", profile.fields["role"])
        assertEquals(true, profile.fields["permissions.operatives"])
        assertEquals("android", profile.fields["updatedFrom"])
        val members = batch.filterIsInstance<SinkOp.UpdateDoc>().first { it.path == "organizations/org1" }
        assertEquals("manager", members.fields["members.o1"])
        assertFalse("the members map carries no write metadata", members.fields.containsKey("updatedFrom"))
        val membership = batch.filterIsInstance<SinkOp.SetDoc>().single()
        assertEquals("users/o1/orgMemberships/org1", membership.path)
        assertTrue("a merge, never a replace", membership.merge)
        assertEquals("manager", membership.fields["role"])
        assertEquals("org1", membership.fields["organizationId"])
        assertEquals("SERVER_TIME", membership.fields["updatedAt"])
    }

    @Test
    fun offlineNothingIsWritten() = runTest {
        val s = setup()
        s.online.value = false
        val edit = UserEdit(loaded(s.engine, operative), annualLeaveEnabled = false)
        assertEquals(UserEditSave.Offline, s.editor.save(session(), edit))
        assertEquals(UserEditSave.Offline, s.editor.changeType(session(), edit.loaded, "manager", emptyMap()))
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun taxIdsAreWrittenWholeWithoutMetadata() = runTest {
        val s = setup()
        val shown = SensitiveFields.Shown(vat = "", utr = "", vatMasked = "", utrMasked = "", maxLength = 20)
        val edit = UserEdit(loaded(s.engine, operative, sensitive = shown), sensitive = "GB123" to "999")
        assertEquals(UserEditSave.Saved(), s.editor.save(session(), edit))
        val (path, written) = s.sink.committed.single().single()
        val fields = written!!
        assertEquals("users/o1/private/taxIds", path)
        assertTrue(s.sink.committedMerges.isEmpty())
        assertEquals("GB123", fields["vatNumber"])
        assertEquals("999", fields["utrNumber"])
        assertEquals("a1", fields["updatedByUserId"])
        assertFalse(fields.containsKey("updatedFrom"))
        // Known issue #718: then the copies an older app left on THAT person's users document go.
        assertEquals(listOf("users/o1"), s.sink.written.map { it.first })
        val old = s.sink.written.last().second
        assertEquals("DELETE", old["utrNumber"])
        assertEquals("DELETE", old["vatNumber"])
        assertEquals("a1", old["updatedBy"])
    }

    /** 1.190.0, point 43: the number that was not typed here stays as somebody else has it stored, or as an older app left it. */
    @Test
    fun onlyTheTypedNumberChanges() = runTest {
        val shown = SensitiveFields.Shown(vat = "GB1", utr = "", vatMasked = "", utrMasked = "", maxLength = 20)
        for (at in listOf("users/o1/private/taxIds", "users/o1")) {
            val s = setup()
            s.sink.docs[at] = json("""{"vatNumber":"GB-THEIRS","utrNumber":"111"}""")
            assertEquals(UserEditSave.Saved(), s.editor.save(session(), UserEdit(loaded(s.engine, operative, sensitive = shown), sensitive = null to "999")))
            val fields = s.sink.committed.single().single().second!!
            assertEquals(at, "GB-THEIRS" to "999", fields["vatNumber"] to fields["utrNumber"])
        }
    }

    @Test
    fun aRefusedVatSaveLeavesTheOldCopies() = runTest {
        val s = setup()
        s.sink.transactionErrors += Refusal("permission-denied")
        val shown = SensitiveFields.Shown(vat = "", utr = "", vatMasked = "", utrMasked = "", maxLength = 20)
        val out = s.editor.save(session(), UserEdit(loaded(s.engine, operative, sensitive = shown), sensitive = "GB123" to "999"))
        assertTrue("$out", out is UserEditSave.Failed)
        assertTrue(s.sink.committed.isEmpty() && s.sink.written.isEmpty())
    }

    @Test
    fun anotherCompanysPersonGetsThisCompanysLineManagerRecord() = runTest {
        // Whose entry is theirs is asked with the emails this company gave them (1.195.0).
        val s = setup(reads = AddressReads())
        val visitor = JsonObject(operative + ("organizationId" to JsonPrimitive("org2")))
        val roster = listOf(admin, lineManager, otherManager, visitor)
        val edit = UserEdit(loaded(s.engine, visitor, roster = roster), lineManagers = LineManagerPick(listOf("m2"), none = false))
        assertEquals(UserEditSave.Saved(), s.editor.save(session(), edit))
        assertEquals(s.engine.missed.toString(), emptyList<String>(), s.engine.missed)
        val set = s.sink.batches.single().filterIsInstance<SinkOp.SetDoc>().single()
        assertEquals("organizations/org1/memberLineManagers/o1", set.path)
        assertEquals(listOf("m2"), set.fields["assignedManagerUserIds"])
        assertEquals("SERVER_TIME", set.fields["updatedAt"])
        assertTrue("the person's own users document is not touched", s.sink.updates().none { it.path == "users/o1" })
    }

    @Test
    fun nothingChangedIsNothingToSave() = runTest {
        val s = setup()
        assertEquals(UserEditSave.NothingToSave, s.editor.save(session(), UserEdit(loaded(s.engine, operative))))
        assertTrue(s.sink.written.isEmpty())
    }

    // iOS `UserStore.membersKeyId`: the plan is built for the id the organisation's members map knows.
    @Test
    fun thePlanIsBuiltForTheIdTheMembersMapKnows() {
        val members = JsonObject(mapOf("o9" to JsonPrimitive("operative")))
        assertEquals("o9", UserEditor.membersKeyId("o1", listOf("o9"), members))
        assertEquals("o1", UserEditor.membersKeyId("o1", listOf("o9"), null))
        assertEquals("o1", UserEditor.membersKeyId("o1", listOf("o9"), JsonObject(mapOf(" O1" to JsonPrimitive("operative")))))
        assertEquals("o1", UserEditor.membersKeyId("o1", emptyList(), members))
    }
}
