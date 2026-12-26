package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SuperAdminQuestion
import us.projectplanner.android.rulebook.text

/**
 * Passing Super Admin on from Delete my account (parity A22): what the page may offer afterwards comes from the server's
 * documents, and nothing is said while they cannot be read. Canned answers; the real rulebook and web's security rules:
 * `SuperAdminTransferRulesEmulatorTest`.
 */
class AccountDeletionHandoverTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val ada = json("""{"id":"a1","email":"a@x.test","organizationId":"org1","displayName":"Ada Admin"}""")
    private val bea = json("""{"id":"b1","email":"b@x.test","organizationId":"org1","displayName":"Bea Boss"}""")
    private val visitor = json("""{"id":"v1","email":"v@x.test","organizationId":"org2","displayName":"Vic Visitor"}""")
    // The session's own copy still says Super Admin after it was passed on.
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", ada, ada)
    private val change = SuperAdminChange(listOf(SuperAdminSuccessor("b1", "Bea Boss", "b@x.test", SuperAdminQuestion("TITLE", "MESSAGE", "NO", "YES"))), "NOBODY", "SUBTITLE")

    private inner class Server(var creator: String? = "a1") : UserDeleteReads {
        var company: ServerRead<JsonObject?>? = null
        var users: ServerRead<List<StoredDocument>> = ServerRead.Found(listOf(ada, bea).map { StoredDocument(it.text("id")!!, JsonObject(it - "id")) })
        val asked = mutableListOf<String>()
        override suspend fun document(path: String): ServerRead<JsonObject?> {
            asked += path
            return company ?: ServerRead.Found(json("""{"creatorUserId":"$creator"}"""))
        }
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked += "$collectionPath $equals"
            return users
        }
    }

    private class Transfers(val answer: SuperAdminTransferResult, val landing: () -> Unit = {}) : SuperAdminTransferring {
        val passed = mutableListOf<Pair<String, List<String?>>>()
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun transfer(session: Session, storedRoster: List<JsonObject>, successorId: String): SuperAdminTransferResult {
            passed += successorId to storedRoster.map { it.text("id") }
            hold?.await()
            landing()
            return answer
        }
    }

    private object NoBackend : AccountDeletionBackend {
        override suspend fun checkPassword(password: String) = error("nothing is deleted here")
        override suspend fun idToken() = error("nothing is deleted here")
        override suspend fun post(token: String, body: String) = error("nothing is deleted here")
        override suspend fun loginIsGone() = error("nothing is deleted here")
    }

    private val pathAsked = mutableListOf<JsonArray>()
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "superAdminChangeQuestion" to { _ -> json("""{"title":"TITLE","message":"MESSAGE","cancel":"NO","confirm":"YES"}""") },
        "rosterPeople" to { a -> JsonObject(mapOf("people" to a[0], "aliasToCanonicalId" to JsonObject(emptyMap()))) },
        "ownCompanyIsAnother" to { a -> a[0].jsonObject.let { JsonPrimitive(it["organizationId"] != it["homeOrganizationId"]) } },
        "canChangeSuperAdmin" to { a -> JsonPrimitive(a[2].jsonObject["creatorUserId"] == a[0].jsonObject["id"]) },
        "superAdminSuccessors" to { a -> JsonArray(a[0].jsonArray.filter { it.jsonObject["id"] != a[1] && it.jsonObject["organizationId"] == a[2].jsonObject["organizationId"] }) },
        "SUPER_ADMIN_SUCCESSOR_EMPTY" to { _ -> JsonPrimitive("NOBODY") },
        "SUPER_ADMIN_CHANGE_SUBTITLE" to { _ -> JsonPrimitive("SUBTITLE") },
        "ACCOUNT_HANDOVER_REQUIRED_MESSAGE" to { _ -> JsonPrimitive("HAND OVER") },
        "accountDeletionPath" to { a ->
            pathAsked += a
            JsonPrimitive(if (a[2].jsonObject["creatorUserId"] == a[0].jsonObject["id"]) "handover_required" else "delete")
        },
    )

    private fun handover(transfers: Transfers, server: Server, rules: Map<String, (JsonArray) -> JsonElement> = this.rules): AccountDeletionHandover {
        val engine = CannedEngine(rules)
        return AccountDeletionHandover(engine, AccountDeleter(engine, NoBackend), transfers, server)
    }

    private suspend fun AccountDeletionHandover.toBea() = handOver(session, listOf(ada, bea, visitor), "b1")

    @Test fun afterTheHandoverTheServerIsAskedWhetherTheAccountMayGo() = runTest {
        val server = Server()
        val transfers = Transfers(SuperAdminTransferResult.Changed) { server.creator = "b1" }
        assertEquals(HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete), handover(transfers, server).toBea())
        assertEquals(listOf("b1" to listOf<String?>("a1", "b1", "v1")), transfers.passed)
        assertEquals(listOf("organizations/org1", "users [(organizationId, org1)]"), server.asked)
        val (viewer, roster, company) = pathAsked.single()
        assertEquals("a1", viewer.jsonObject.text("id"))
        // Somebody at home in another company is not in the server's list; they still count as somebody left behind.
        assertEquals(listOf("a1", "b1", "v1"), roster.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(json("""{"id":"org1","creatorUserId":"b1"}"""), company)
    }

    /** It was refused, or somebody may no longer take over: the choices as they are now, and no Delete. */
    @Test fun aHandoverThatDidNotHappenLeavesTheChoice() = runTest {
        for (result in listOf(SuperAdminTransferResult.Failed("refused"), SuperAdminTransferResult.NoLongerASuccessor, SuperAdminTransferResult.Unconfirmed)) {
            assertEquals(HandoverAnswer(result, DeletionStart.Handover("HAND OVER", change)), handover(Transfers(result), Server()).toBea())
        }
    }

    /** The answer was lost, but the server says it landed. */
    @Test fun anUnconfirmedHandoverThatLandedIsFound() = runTest {
        assertEquals(DeletionStart.Delete, handover(Transfers(SuperAdminTransferResult.Unconfirmed), Server(creator = "b1")).toBea().start)
    }

    /** Whatever the transfer said: without the server's documents, or a rule's answer about them, nothing is known. */
    @Test fun nothingIsSaidWhenTheServerCannotBeAsked() = runTest {
        val down = ServerRead.Failed("unavailable", "offline")
        val servers = mapOf(
            "the company" to Server("b1").apply { company = down },
            "a company that is not there" to Server("b1").apply { company = ServerRead.Found(null) },
            "the people" to Server("b1").apply { users = down },
            "a list without the person" to Server("b1").apply { users = ServerRead.Found(emptyList()) },
        )
        for ((what, server) in servers) {
            assertEquals(what, HandoverAnswer(SuperAdminTransferResult.Changed, null), handover(Transfers(SuperAdminTransferResult.Changed), server).toBea())
            assertNull(what, handover(Transfers(SuperAdminTransferResult.Changed), server).check(session, emptyList()))
        }
        for (rule in listOf("parseUserDocument", "accountDeletionPath")) {
            assertNull(rule, handover(Transfers(SuperAdminTransferResult.Changed), Server("b1"), rules - rule).toBea().start)
        }
    }

    @Test fun whenNothingWasSentNothingIsLookedUp() = runTest {
        for (result in listOf(SuperAdminTransferResult.Offline, SuperAdminTransferResult.RulesUnavailable)) {
            val server = Server()
            assertEquals(HandoverAnswer(result, null), handover(Transfers(result), server).toBea())
            assertTrue(server.asked.isEmpty())
        }
    }

    /** Leaving the page while it is sent: it is still sent and looked up, never left half known. */
    @Test fun leavingDoesNotStopIt() = runTest {
        val server = Server()
        val transfers = Transfers(SuperAdminTransferResult.Changed) { server.creator = "b1" }.apply { hold = CompletableDeferred() }
        val page = launch { handover(transfers, server).toBea() }
        runCurrent()
        page.cancel()
        transfers.hold!!.complete(Unit)
        page.cancelAndJoin()
        assertEquals("looked up after it landed", listOf("organizations/org1", "users [(organizationId, org1)]"), server.asked)
    }
}
