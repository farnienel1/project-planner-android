package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery

/**
 * Edit user sends only the permission toggles that changed (known issue #717), as iOS `patchChangedUserPermissions`.
 * `firestore.rules` lets a manager with Operatives change a fixed list of an operative's keys: one more, such as a
 * toggle an older operative's document never stored, refuses the whole save. The canned answers follow web's
 * `effectivePermissions` and `documentWriteFields` for an operative; the real rules and rulebook are asked in
 * `UserEditorRulesEmulatorTest`.
 */
class UserEditorTogglesTest {
    private class NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private object NoClaims : LinkedRowReads {
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims = LinkedRowClaims.Read(emptyMap())
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = StoredRowRead.Gone
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val fields = listOf(
        "adminAccess", "manager", "operatives", "skills", "qualifications", "materials", "projects", "smallWorks", "operativeMode",
        "siteAudit", "subContractors", "wholesalersOrderHistory", "annualLeaveSelfBook", "timesheetSelfSign", "weeklyReports", "dailyOverview",
    )
    private val alwaysOn = setOf("projects", "smallWorks", "operativeMode")
    private val alwaysOff = setOf("adminAccess", "manager", "operatives", "skills", "qualifications", "timesheetSelfSign", "weeklyReports")

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "lineManagerRequiredError" to { _ -> JsonNull },
        "linkedRosterRowFor" to { _ -> JsonNull },
        // An operative's `effectivePermissions`: the stored flag (top level, else `permissions`), else its default.
        "permissionsWriteMap" to { a ->
            val person = a[0].jsonObject
            JsonObject(fields.associateWith { key ->
                val flag = (person[key] as? JsonPrimitive)?.booleanOrNull ?: ((person["permissions"] as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull
                JsonPrimitive(when (key) {
                    in alwaysOn -> true
                    in alwaysOff -> false
                    else -> flag ?: (key == "siteAudit" || key == "wholesalersOrderHistory" || key == "dailyOverview")
                })
            })
        },
        // `documentWriteFields`: each key whose value is not the stored one (a dotted key never is).
        "userProfileWriteFields" to { a ->
            val (before, next) = a.map { it.jsonObject }
            JsonObject(mapOf("set" to JsonObject(next.filter { (key, value) -> before[key] != value }), "remove" to JsonArray(emptyList())))
        },
    )

    /** `firestore.rules` `userUpdateAllowed`, the manager with Operatives: the toggles and the write metadata of its list. */
    private val managerMayWrite = setOf("materials", "siteAudit", "permissions", "updatedAt", "updatedBy", "updatedFrom")

    private val older = json("""{"id":"o1","email":"o1@x.test","firstName":"Olly","lastName":"Older","organizationId":"org1","role":"operative","operativeMode":true,"isActive":true,"assignedManagerUserIds":["m1"]}""")
    private val manager = json("""{"id":"m1","email":"m1@x.test","role":"manager","manager":true,"operatives":true}""")
    private val session = Session(
        uid = "m1", email = "m1@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "manager", user = manager, userDocument = manager,
    )

    private fun loaded(stored: JsonObject) = EditUserState.Ready(
        summary = PersonState.Ready(stored, "Operative", "", "active", "—", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = stored, person = stored, roster = listOf(stored), storedRoster = listOf(stored), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = false, ghost = false, superAdmin = false, canEdit = true,
        sections = EditUserSections(false, true, false, true, false, true, false),
        canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
        lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null,
        allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin("Held by admin"), active = true,
        lineManagerLockedMessage = "LOCKED", adminLockedMessage = "", nameRefusedMessage = "",
        onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "Pending sync", offline = false,
        linkedRow = LinkedRowInputs(stored, listOf(stored), rows = emptyList(), privatePay = true),
    )

    /** What reaches Firestore when [toggles] (every toggle the page shows, as it sends them) are saved over [stored]. */
    private suspend fun sent(stored: JsonObject, toggles: Map<String, Boolean>): Map<String, Any?>? {
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val editor = UserEditor(engine, writer, NoListener(), MutableStateFlow(true), rowCopier = LinkedRowCopier(engine, writer, NoClaims))
        assertEquals(UserEditSave.Saved(), editor.save(session, UserEdit(loaded(stored), toggles = toggles)))
        assertTrue(sink.written.all { it.first == "users/o1" })
        return sink.written.singleOrNull()?.second
    }

    @Test fun anOlderOperativesMaterialsIsTheOnlyToggleSent() = runTest {
        // Before the fix every toggle this document lacks was sent too ("projects", "dailyOverview", …), and refused.
        val sent = sent(older, mapOf("materials" to true, "siteAudit" to true))!!
        assertEquals(
            mapOf("materials" to true, "permissions.materials" to true, "updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            sent,
        )
        assertEquals(emptySet<String>(), sent.keys.map { it.substringBefore('.') }.toSet() - managerMayWrite)
    }

    @Test fun siteAuditOnTopOfAStoredMaterialsLeavesMaterialsAlone() = runTest {
        val stored = JsonObject(older + ("permissions" to json("""{"operativeMode":true,"materials":true}""")))
        val sent = sent(stored, mapOf("materials" to true, "siteAudit" to false))!!
        assertEquals(setOf("siteAudit", "permissions.siteAudit", "updatedBy", "updatedFrom", "updatedAt"), sent.keys)
    }

    @Test fun turningOneOffWritesOffInBothPlaces() = runTest {
        val stored = JsonObject(older + mapOf("materials" to JsonPrimitive(true), "permissions" to json("""{"materials":true}""")))
        val sent = sent(stored, mapOf("materials" to false, "siteAudit" to true))!!
        assertEquals(false, sent["materials"])
        assertEquals(false, sent["permissions.materials"])
        assertEquals(5, sent.size)
    }

    @Test fun nothingChangedSendsNothing() = runTest {
        assertEquals(null, sent(older, mapOf("materials" to false, "siteAudit" to true)))
    }
}
