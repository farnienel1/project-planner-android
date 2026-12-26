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
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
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
        /** The company's users documents, by the email asked for. */
        val people = mutableMapOf<String, ServerRead<List<StoredDocument>>>()
        override suspend fun document(path: String): ServerRead<JsonObject?> = error("no document is read")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            if (collectionPath == "users") {
                assertEquals("organizationId" to "org1", equals.first())
                return people[equals.last().second] ?: ServerRead.Found(emptyList())
            }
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
    private val sink = FakeSink()

    private fun resender(rules: Map<String, (JsonArray) -> JsonElement>, reads: UserDeleteReads, online: Boolean = true, send: suspend (UnsentInvite) -> String?): SignUpEmailResender {
        val engine = CannedEngine(rules)
        return SignUpEmailResender(engine, reads, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), send, MutableStateFlow(online)) { "made" }
    }

    private suspend fun resend(
        reads: Reads = Reads(found), rules: Map<String, (JsonArray) -> JsonElement> = answers(), online: Boolean = true, problem: String? = null, viewer: Session = session,
    ) = resender(rules, reads, online) { sent += it; problem }.resendSignUpEmail(viewer, " Sam@x.test ") {}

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
        val resender = resender(answers(), everyRead) { sent += it; hold.await(); "500" }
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

    /** Nobody here waits on that email (removed meanwhile, or they have a password by now), so there is nobody to invite again. */
    @Test
    fun withNoOpenInvitationTheRulebooksWordsAreSaidAndNothingGoes() = runTest {
        assertEquals(SignUpEmailResult.NoInvitation("NO OPEN INVITATION"), resend(rules = answers(JsonNull)))
        val joined = Reads(found).apply { people["sam@x.test"] = ServerRead.Found(listOf(StoredDocument("s1", JsonObject(waiting.data + ("passwordSet" to JsonPrimitive(true)))))) }
        assertEquals(SignUpEmailResult.NoInvitation("NO OPEN INVITATION"), resend(joined, again))
        assertTrue(sent.isEmpty() && sink.written.isEmpty())
    }

    /** Somebody added here who has not set a password, as the server has them. */
    private val waiting = StoredDocument("s1", json("""{"email":"sam@x.test","organizationId":"org1","firstName":"Sam","surname":"Lee","mobileNumber":"07700900123","passwordSet":false,"operativeMode":true,"dayRate":150,"assignedManagerUserIds":["m1"],"timesheetsEnabled":true}"""))
    private val given = mutableListOf<JsonObject>()

    /** The answers with no open invitation, and those that make a new one; stand-ins, the real ones are asked in `AddUserRulesTest`. */
    private val again = answers(JsonNull) + mapOf<String, (JsonArray) -> JsonElement>(
        "parseUserDocument" to { args -> JsonObject(args[1].jsonObject + mapOf("id" to args[0], "permissions" to json("""{"operativeMode":true}"""), "employmentType" to JsonPrimitive("self_employed"))) },
        "userMissingLevel" to { args -> JsonPrimitive(args[0].jsonObject["operativeMode"] != JsonPrimitive(true)) },
        "permissionLevelOf" to { _ -> JsonPrimitive("operative") },
        "invitationCreateFields" to { args -> given += args[0].jsonObject; JsonObject(args[0].jsonObject + ("isUsed" to JsonPrimitive(false))) },
        "invitationIsOperativeOnly" to { args -> JsonPrimitive(args[0].jsonObject["role"] == JsonPrimitive("operative")) },
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "editOfMissingDocumentIsRefused" to { _ -> JsonPrimitive(false) },
    )

    private fun reads() = Reads(found).apply { people["sam@x.test"] = ServerRead.Found(listOf(waiting)) }

    /** As the iPhone: only with none open is a new one written, from the person here, and then its email goes. */
    @Test
    fun withNoOpenInvitationANewOneIsMadeForThePersonWaitingHere() = runTest {
        assertEquals(SignUpEmailResult.Sent, resend(reads(), again))
        val (path, fields) = sink.written.single()
        assertEquals("invitations/made", path)
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertEquals(false, fields["isUsed"])
        assertEquals(
            json("""{"email":"sam@x.test","organizationId":"org1","invitedBy":"a1","firstName":"Sam","surname":"Lee","mobileNumber":"07700900123","employmentType":"self_employed","permissions":{"operativeMode":true},"assignedManagerUserIds":["m1"],"timesheetsEnabled":true,"role":"operative","createdAt":null}"""),
            given.single(),
        )
        assertEquals("their pay is not on it", null, fields["dayRate"])
        assertEquals(listOf(UnsentInvite("org1", "sam@x.test", "made")), sent)
        // One that is open goes again, and nothing is written.
        assertEquals(SignUpEmailResult.Sent, resend(reads(), again + ("pickOpenInvitation" to { _ -> picked })))
        assertEquals(1, sink.written.size)
        assertEquals("newer", sent.last().invitationId)
    }

    /** Refused in Add user's words, or not saved: no email goes for an invitation that is not there. */
    @Test
    fun anInvitationThatIsNotMadeSendsNothing() = runTest {
        assertEquals(SignUpEmailResult.NotInvited(UserAdder.MISSING_LEVEL_MESSAGE), resend(reads(), again + ("userMissingLevel" to { _ -> JsonPrimitive(true) })))
        val manager = again + mapOf<String, (JsonArray) -> JsonElement>("permissionLevelOf" to { _ -> JsonPrimitive("manager") })
        assertEquals(SignUpEmailResult.NotInvited(UserAdder.OPERATIVES_ONLY_MESSAGE), resend(reads(), manager, viewer = session.copy(permissionLevel = "manager")))
        for (silent in listOf("parseUserDocument", "userMissingLevel", "permissionLevelOf", "invitationCreateFields", "invitationIsOperativeOnly")) {
            assertEquals(silent, SignUpEmailResult.RulesUnavailable, resend(reads(), again - silent))
        }
        val unread = Reads(found).apply { people["Sam@x.test"] = ServerRead.Failed("unavailable", "The server did not answer.") }
        assertEquals(SignUpEmailResult.NotSent("The server did not answer"), resend(unread, again))
        assertTrue(sink.written.isEmpty())
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val refused = resend(reads(), again)
        assertTrue("$refused", refused is SignUpEmailResult.NotSent)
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
