package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Change Super Admin's write (parity A56) with canned answers: what is read, asked and sent, and that nothing is written
 * when a rule refuses, does not answer, or a read fails. The real rules are tested on the emulator (`UserEditRulesTest`).
 */
class SuperAdminTransferTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val ada = json("""{"id":"a1","email":"a@x.test","organizationId":"org1","displayName":"Ada Admin"}""")
    private val bea = json("""{"id":"b1","email":"b@x.test","organizationId":"org1","displayName":"Bea Boss"}""")
    private val visitor = json("""{"id":"v1","email":"v@x.test","organizationId":"org2","displayName":"Vic Visitor"}""")
    private val left = json("""{"id":"l1","email":"l@x.test","organizationId":"org1","displayName":"Lee Left"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", ada, ada)

    private class Reads(val organization: ServerRead<JsonObject?>, val users: ServerRead<List<StoredDocument>>) : UserDeleteReads {
        val asked = mutableListOf<String>()
        override suspend fun document(path: String): ServerRead<JsonObject?> { asked += path; return organization }
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked += "$collectionPath $equals"
            return users
        }
    }

    private fun stored(person: JsonObject) = StoredDocument((person["id"] as JsonPrimitive).content, JsonObject(person - "id"))
    private val organization = ServerRead.Found(json("""{"creatorUserId":"a1"}"""))
    private val everyone = ServerRead.Found(listOf(stored(ada), stored(bea)))

    private val writes = Json.parseToJsonElement(
        """[{"path":"organizations/org1","kind":"organization","fields":{"creatorUserId":"b1","members.b1":"admin"}},
            {"path":"users/b1","kind":"userProfile","fields":{"isSuperAdmin":true,"permissions.adminAccess":true}},
            {"path":"users/b1/orgMemberships/org1","kind":"membership","fields":{"role":"admin","isSuperAdmin":true,"permissions.adminAccess":true}}]""",
    )

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "rosterPeople" to { a -> JsonObject(mapOf("people" to a[0], "aliasToCanonicalId" to JsonObject(emptyMap()))) },
        "canChangeSuperAdmin" to { a -> JsonPrimitive(a[2].jsonObject["creatorUserId"] == a[0].jsonObject["id"]) },
        "superAdminSuccessors" to { a -> JsonArray(a[0].jsonArray.filter { it.jsonObject["id"] != a[1] }) },
        "SUPER_ADMIN_SUCCESSOR_EMPTY" to { _ -> JsonPrimitive("NOBODY") },
        "superAdminTransferWrites" to { _ -> writes },
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { _ -> json("""{"updatedBy":"a1","updatedFrom":"android"}""") },
        "editOfMissingDocumentIsRefused" to { _ -> JsonPrimitive(false) },
    )

    private inner class Setup(
        rules: Map<String, (JsonArray) -> JsonElement> = this@SuperAdminTransferTest.rules,
        val reads: Reads = Reads(organization, everyone),
        online: Boolean = true,
    ) {
        val inputs = mutableListOf<JsonObject>()
        val engine = CannedEngine(rules.mapValues { (name, answer) -> if (name == "superAdminTransferWrites") { a: JsonArray -> inputs += a[0].jsonObject; answer(a) } else answer })
        val sink = FakeSink()
        private val transfer = SuperAdminTransfer(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reads, MutableStateFlow(online))
        suspend fun to(id: String) = transfer.transfer(session, ready(), id)
        val nothingWritten get() = sink.batches.isEmpty() && sink.written.isEmpty()
    }

    @Test fun superAdminIsPassedOnInOneBatch() = runTest {
        val s = Setup()
        assertEquals(SuperAdminTransferResult.Changed, s.to("b1"))
        assertEquals(listOf("organizations/org1", "users [(organizationId, org1)]"), s.reads.asked)
        val asked = s.inputs.single()
        assertEquals(JsonPrimitive("a1"), asked["fromUserId"])
        assertEquals(JsonPrimitive("b1"), asked["toUserId"])
        assertEquals(JsonPrimitive("a1"), asked["previousCreatorUserId"])
        // The visitor is the page's own copy; somebody deleted since the page was read is not asked about.
        assertEquals(listOf("a1", "b1", "v1"), asked["roster"]!!.jsonArray.map { (it.jsonObject["id"] as JsonPrimitive).content })
        val ops = s.sink.batches.single()
        assertEquals(listOf("organizations/org1", "users/b1", "users/b1/orgMemberships/org1"), ops.map { it.path })
        val company = (ops[0] as SinkOp.UpdateDoc).fields
        assertEquals(mapOf("creatorUserId" to "b1", "members.b1" to "admin", "updatedAt" to "SERVER_TIME"), company)
        val person = (ops[1] as SinkOp.UpdateDoc).fields
        assertEquals(true, person["permissions.adminAccess"])
        assertEquals("android", person["updatedFrom"])
        val membership = ops[2] as SinkOp.SetDoc
        assertTrue("others' keys stay", membership.merge)
        assertEquals(
            mapOf("role" to "admin", "isSuperAdmin" to true, "organizationId" to "org1", "permissions" to mapOf("adminAccess" to true), "updatedAt" to "SERVER_TIME"),
            membership.fields,
        )
    }

    @Test fun nothingIsWrittenWhenItMayNotBePassedOn() = runTest {
        val somebodyElses = Setup(reads = Reads(ServerRead.Found(json("""{"creatorUserId":"b1"}""")), everyone))
        assertEquals(SuperAdminTransferResult.NoLongerSuperAdmin, somebodyElses.to("b1"))
        val gone = Setup(reads = Reads(organization, ServerRead.Found(listOf(stored(ada)))))
        assertEquals(SuperAdminTransferResult.NoLongerASuccessor, gone.to("b1"))
        val offline = Setup(online = false)
        assertEquals(SuperAdminTransferResult.Offline, offline.to("b1"))
        val unread = listOf(
            Setup(reads = Reads(ServerRead.Failed("unavailable", "offline"), everyone)),
            Setup(reads = Reads(organization, ServerRead.Failed("unavailable", "offline"))),
        )
        unread.forEach { assertEquals(SuperAdminTransferResult.Failed("offline"), it.to("b1")) }
        assertTrue((unread + somebodyElses + gone + offline).all { it.nothingWritten })
        assertEquals("offline asks nothing", emptyList<String>(), offline.reads.asked)
    }

    @Test fun withoutTheRulesNothingIsWritten() = runTest {
        for (missing in listOf("canChangeSuperAdmin", "superAdminSuccessors", "SUPER_ADMIN_SUCCESSOR_EMPTY", "rosterPeople", "superAdminTransferWrites")) {
            val s = Setup(rules - missing)
            assertEquals(missing, SuperAdminTransferResult.RulesUnavailable, s.to("b1"))
            assertTrue(missing, s.nothingWritten)
        }
        val refused = Setup(rules + ("superAdminTransferWrites" to { _ -> JsonNull }))
        assertEquals(SuperAdminTransferResult.RulesUnavailable, refused.to("b1"))
    }

    @Test fun theServersRefusalIsSaid() = runTest {
        val s = Setup()
        s.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val result = s.to("b1")
        assertTrue(result.toString(), result is SuperAdminTransferResult.Failed)
        assertFalse(result == SuperAdminTransferResult.Changed)
    }

    @Test fun offeredOnlyWhereTheRuleSays() = runTest {
        val engine = CannedEngine(rules)
        assertEquals(
            SuperAdminChange(listOf(SuperAdminSuccessor("b1", "Bea Boss", "b@x.test")), "NOBODY"),
            superAdminOffer(engine, ada, ada, "a1", listOf(ada, bea))!!.change,
        )
        assertEquals(null, superAdminOffer(engine, ada, ada, "b1", listOf(ada, bea))!!.change)
        assertEquals("no answer", null, superAdminOffer(CannedEngine(rules - "canChangeSuperAdmin"), ada, ada, "a1", listOf(ada, bea)))
    }

    private fun ready() = EditUserState.Ready(
        summary = PersonState.Ready(ada, "Admin", "", "active", "—", "", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = ada, person = ada, roster = listOf(ada, bea, left), storedRoster = listOf(ada, bea, left, visitor), members = null, level = "admin", isSelf = true,
        viewerIsAdmin = true, ghost = false, superAdmin = true, canEdit = true, sections = EditUserSections(true, true, true, true, true, true, true),
        canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(), selectedLineManagerIds = emptyList(), hasNoLineManager = false,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin("Held"), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "", onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "", offline = false,
        creatorUserId = "a1", canDelete = false,
    )
}
