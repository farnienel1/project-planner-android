package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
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
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * "Resend sign-up email" (P694): which invitations are read, what the rulebook is given, and which one goes again. The answers
 * are the contract's own (`CrossPlatformContract.json`); the real engine is asked in `AddUserRulesTest` on the emulator.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignUpEmailTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","email":"a@x.test","role":"admin"}""")
    private val session = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "admin", user = admin, userDocument = admin,
    )

    private class Reads(val answers: List<ServerRead<List<StoredDocument>>>) : UserDeleteReads {
        val asked = mutableListOf<Pair<String, List<Pair<String, String>>>>()
        override suspend fun document(path: String): ServerRead<JsonObject?> = error("no document is read")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked += collectionPath to equals
            return answers[asked.size - 1]
        }
    }

    private val picked = json("""{"id":"newer","role":"manager","firstName":"Sam","createdAtMs":1797500000000}""")
    private val pickedFrom = mutableListOf<JsonArray>()
    private val lookedUp = mutableListOf<JsonArray>()

    private fun answers(pick: JsonElement = picked) = mapOf<String, (JsonArray) -> JsonElement>(
        "staffAccountRoleOf" to { _ -> json("""{"isSuperAdmin":false,"isAdmin":true,"isManager":true,"isOperativeMode":false}""") },
        "invitationListConstraints" to { args ->
            lookedUp += args
            Json.parseToJsonElement("""[[["organizationId","org1"],["email","Sam@x.test"]],[["organizationId","org1"],["email","sam@x.test"]]]""")
        },
        "invitationReadErrorIsSkippable" to { args -> JsonPrimitive(args[0] == JsonPrimitive("permission-denied")) },
        "documentInstantMs" to { args -> (args[0] as? JsonObject)?.let { JsonPrimitive((it["seconds"] as JsonPrimitive).content.toLong() * 1000) } ?: JsonNull },
        "pickOpenInvitation" to { args -> pickedFrom += args[0].jsonArray; pick },
        "RESEND_NO_OPEN_INVITATION_MESSAGE" to { _ -> JsonPrimitive("NO OPEN INVITATION") },
    )

    private fun row(id: String, seconds: Long?) =
        StoredDocument(id, json(if (seconds == null) """{"role":"operative"}""" else """{"role":"manager","createdAt":{"seconds":$seconds,"nanoseconds":0}}"""))

    private val found = listOf(ServerRead.Found(listOf(row("older", 1797000000), row("newer", 1797500000))), ServerRead.Found(listOf(row("newer", 1797500000), row("undated", null))))

    private val sent = mutableListOf<UnsentInvite>()

    private suspend fun resend(
        reads: Reads = Reads(found), rules: Map<String, (JsonArray) -> JsonElement> = answers(), online: Boolean = true, problem: String? = null, viewer: Session = session,
    ) = SignUpEmailResender(CannedEngine(rules), reads, { sent += it; problem }, MutableStateFlow(online)).resendSignUpEmail(viewer, " Sam@x.test ") {}

    /** Every spelling is asked for, each invitation is given to the rulebook once with its date in milliseconds, and its pick goes. */
    @Test
    fun theInvitationTheRulebookPicksGoesOutAgain() = runTest {
        val reads = Reads(found)
        assertEquals(SignUpEmailResult.Sent, resend(reads))
        assertEquals(
            listOf("Sam@x.test", "sam@x.test").map { "invitations" to listOf("organizationId" to "org1", "email" to it) },
            reads.asked,
        )
        assertEquals(json("""{"organizationId":"org1","email":"Sam@x.test","senderIds":["a1","a@x.test"],"actorManagesOperatives":false}"""), lookedUp.single().single())
        val rows = pickedFrom.single().map { it.jsonObject }
        assertEquals(listOf("older", "newer", "undated").map(::JsonPrimitive), rows.map { it["id"] })
        assertEquals(listOf(JsonPrimitive(1797000000000), JsonPrimitive(1797500000000), null), rows.map { it.getValue("data").jsonObject["createdAt"] })
        assertEquals(listOf(UnsentInvite("org1", "sam@x.test", "newer")), sent)
    }

    /** An Operatives manager may list only what they sent themselves, by their uid or their sign-in email; the rulebook is told. */
    @Test
    fun anOperativesManagersOwnInvitationsAreLookedUp() = runTest {
        val may = json("""{"id":"m1","email":"Mia@x.test","role":"manager"}""")
        val mia = session.copy(uid = "m1", email = "mia@x.test", permissionLevel = "manager", user = may, userDocument = may)
        val manager = mapOf<String, (JsonArray) -> JsonElement>(
            "staffAccountRoleOf" to { _ -> json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""") },
            "canManageOperatives" to { args -> JsonPrimitive(args[0] == may) },
        )
        assertEquals(SignUpEmailResult.Sent, resend(rules = answers() + manager, viewer = mia))
        assertEquals(
            json("""{"organizationId":"org1","email":"Sam@x.test","senderIds":["m1","mia@x.test","Mia@x.test"],"actorManagesOperatives":true}"""),
            lookedUp.single().single(),
        )
        sent.clear()
        assertEquals("not known whether they are one", SignUpEmailResult.RulesUnavailable, resend(rules = answers() + manager - "canManageOperatives", viewer = mia))
        assertTrue(sent.isEmpty())
    }

    /** Asked from Manage users and then from Edit user while the first is on its way: one email, and the last to ask tells it. */
    @Test
    fun oneAtATimeForEachAddressInACompany() = runTest {
        val hold = CompletableDeferred<Unit>()
        val passedOn = mutableListOf<String>()
        val everyRead = object : UserDeleteReads {
            override suspend fun document(path: String): ServerRead<JsonObject?> = error("no document is read")
            override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?) = found[0]
        }
        val resender = SignUpEmailResender(CannedEngine(answers()), everyRead, { sent += it; hold.await(); "500" }, MutableStateFlow(true))
        val first = async { resender.resendSignUpEmail(session, "Sam@x.test") { passedOn += "first" } }
        runCurrent()
        val second = async { resender.resendSignUpEmail(session, " sam@X.test") { passedOn += "second" } }
        val elsewhere = async { resender.resendSignUpEmail(session.copy(organizationId = "org2"), "Sam@x.test") { passedOn += "org2" } }
        val another = async { resender.resendSignUpEmail(session, "lee@x.test") { passedOn += "lee" } }
        runCurrent()
        assertEquals(listOf("org1 sam@x.test", "org2 sam@x.test", "org1 lee@x.test"), sent.map { "${it.organizationId} ${it.email}" })
        hold.complete(Unit)
        assertEquals(List(4) { SignUpEmailResult.NotSent("500") }, listOf(first, second, elsewhere, another).map { it.await() })
        assertEquals(listOf("first"), passedOn)
        resender.resendSignUpEmail(session, "Sam@x.test") {}
        assertEquals("once it has come, it can be sent again", 4, sent.size)
    }

    @Test
    fun withNoOpenInvitationTheRulebooksWordsAreSaidAndNothingGoes() = runTest {
        assertEquals(SignUpEmailResult.NoInvitation("NO OPEN INVITATION"), resend(rules = answers(JsonNull)))
        assertTrue(sent.isEmpty())
    }

    /** As the delete's reads: one query the security rules turn down is left out; any other failure stops, and is said. */
    @Test
    fun aRefusedReadIsSkippedAndAFailedOneIsSaid() = runTest {
        assertEquals(SignUpEmailResult.Sent, resend(Reads(listOf(ServerRead.Failed("permission-denied", "refused"), found[1]))))
        assertEquals(1, sent.size)
        assertEquals(SignUpEmailResult.NotSent("The server did not answer"), resend(Reads(listOf(found[0], ServerRead.Failed("unavailable", "The server did not answer.")))))
        assertEquals("nothing more goes", 1, sent.size)
    }

    @Test
    fun anEmailThatDidNotGoIsSaid() = runTest {
        assertEquals(SignUpEmailResult.NotSent("500"), resend(problem = "500"))
        assertEquals("it may have gone: never \"not sent\"", SignUpEmailResult.Unconfirmed, resend(problem = INVITE_EMAIL_UNCONFIRMED))
    }

    @Test
    fun offlineNothingIsReadOrSent() = runTest {
        val reads = Reads(found)
        assertEquals(SignUpEmailResult.Offline, resend(reads, online = false))
        assertTrue(reads.asked.isEmpty() && sent.isEmpty())
    }

    /** Without any one of the answers nothing goes. */
    @Test
    fun withoutARulebookAnswerNothingGoes() = runTest {
        for (function in listOf("staffAccountRoleOf", "invitationListConstraints", "documentInstantMs", "pickOpenInvitation")) {
            assertEquals(function, SignUpEmailResult.RulesUnavailable, resend(rules = answers() - function))
        }
        val refused = Reads(listOf(ServerRead.Failed("permission-denied", "refused"), found[1]))
        assertEquals(SignUpEmailResult.RulesUnavailable, resend(refused, answers() - "invitationReadErrorIsSkippable"))
        assertEquals(SignUpEmailResult.RulesUnavailable, resend(rules = answers(JsonNull) - "RESEND_NO_OPEN_INVITATION_MESSAGE"))
        assertTrue(sent.isEmpty())
    }
}
