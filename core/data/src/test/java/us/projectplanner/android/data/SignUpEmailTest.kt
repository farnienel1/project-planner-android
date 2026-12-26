package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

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
        val documents = mutableMapOf<String, ServerRead<JsonObject?>>()
        var users: ServerRead<List<StoredDocument>> = ServerRead.Found(emptyList())
        override suspend fun document(path: String): ServerRead<JsonObject?> = documents[path] ?: error("$path is not read")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            if (collectionPath == "users") return users.also { assertEquals(listOf("organizationId" to "org1"), equals) }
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
        "inviteEmailOrgLookupConstraints" to { args -> json("""{"organizationId":${args[0]},"email":"sam@x.test"}""") },
        "resendInvitationPlan" to { args -> plannedFrom += args[0].jsonObject; json(plan) },
        "newInvitationMessage" to { args -> (args[0] as JsonPrimitive).content.let { if (it == "saved" || it == "otherSaved") JsonNull else JsonPrimitive("NEW INVITATION $it") } },
        "RESEND_INVITATION_REFUSALS" to { _ -> json("""{"joined":"JOINED"}""") },
        "newRecordSaveOutcome" to cannedWriteRules.getValue("newRecordSaveOutcome"),
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
    )

    /** What the contract's `resendInvitationPlan` cases answer. */
    private var plan = """{"action":"refuse","reason":"gone","message":"GONE"}"""
    private val create = """{"action":"create","fields":{"email":"sam@x.test","organizationId":"org1","role":"operative","firstName":"Sam","invitedBy":"a1","isUsed":false,"createdAt":1800000000000}}"""
    private val plannedFrom = mutableListOf<JsonObject>()
    private val sink = FakeSink()

    private fun row(id: String, seconds: Long?) =
        StoredDocument(id, json(if (seconds == null) """{"role":"operative"}""" else """{"role":"manager","createdAt":{"seconds":$seconds,"nanoseconds":0}}"""))

    private val found = listOf(ServerRead.Found(listOf(row("older", 1797000000), row("newer", 1797500000))), ServerRead.Found(listOf(row("newer", 1797500000), row("undated", null))))

    private val sent = mutableListOf<UnsentInvite>()

    private suspend fun resend(
        reads: Reads = Reads(found), rules: Map<String, (JsonArray) -> JsonElement> = answers(), online: Boolean = true, problem: String? = null, viewer: Session = session,
        records: NewRecordSaver? = null,
    ) = CannedEngine(rules).let { engine ->
        SignUpEmailResender(engine, reads, { sent += it; problem }, MutableStateFlow(online), records ?: records(engine)) { 1_800_000_000_000 }
            .resendSignUpEmail(viewer, sam) {}
    }

    private val sam = SignUpPerson("sam", " Sam@x.test ")

    private fun records(engine: CannedEngine) =
        NewRecordSaver(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), CoroutineScope(Dispatchers.Unconfined), newId = { "NEW" }, waitMillis = 1_000)

    /** None open; Sam still pending here, [members] the company's list. */
    private fun noneOpen(vararg members: String, used: Boolean = false) = Reads(
        listOf(ServerRead.Found(if (used) listOf(StoredDocument("used", json("""{"isUsed":true,"usedAt":{"seconds":1797600000,"nanoseconds":0}}"""))) else emptyList()), ServerRead.Found(emptyList())),
    ).apply {
        documents["users/sam"] = ServerRead.Found(json("""{"email":"sam@x.test","role":"operative","createdAt":{"seconds":1797500000,"nanoseconds":0}}"""))
        documents["organizations/org1"] = ServerRead.Found(JsonObject(mapOf("members" to JsonObject(members.associateWith { JsonPrimitive(true) }))))
        users = ServerRead.Found(listOf(StoredDocument("sam", json("""{"email":"Sam@x.test"}""")), StoredDocument("lee", json("""{"email":"lee@x.test"}"""))))
    }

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
        assertEquals(listOf(UnsentInvite("org1", "sam@x.test", "newer", "a1")), sent)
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
        val engine = CannedEngine(answers())
        val resender = SignUpEmailResender(engine, everyRead, { sent += it; hold.await(); "500" }, MutableStateFlow(true), records(engine))
        val first = async { resender.resendSignUpEmail(session, SignUpPerson("sam", "Sam@x.test")) { passedOn += "first" } }
        runCurrent()
        val second = async { resender.resendSignUpEmail(session, SignUpPerson("sam", " sam@X.test")) { passedOn += "second" } }
        val elsewhere = async { resender.resendSignUpEmail(session.copy(organizationId = "org2"), SignUpPerson("sam", "Sam@x.test")) { passedOn += "org2" } }
        val another = async { resender.resendSignUpEmail(session, SignUpPerson("lee", "lee@x.test")) { passedOn += "lee" } }
        runCurrent()
        assertEquals(listOf("org1 sam@x.test", "org2 sam@x.test", "org1 lee@x.test"), sent.map { "${it.organizationId} ${it.email}" })
        hold.complete(Unit)
        assertEquals(List(4) { SignUpEmailResult.NotSent("500") }, listOf(first, second, elsewhere, another).map { it.await() })
        assertEquals(listOf("first"), passedOn)
        resender.resendSignUpEmail(session, SignUpPerson("sam", "Sam@x.test")) {}
        assertEquals("once it has come, it can be sent again", 4, sent.size)
    }

    @Test
    fun withNoOpenInvitationTheRulebooksWordsAreSaidAndNothingGoes() = runTest {
        assertEquals(SignUpEmailResult.NoInvitation("GONE"), resend(noneOpen(), answers(JsonNull)))
        assertTrue(sent.isEmpty() && sink.written.isEmpty())
    }

    /** 1.190.0, point 63: none is open, so a new one is saved with the rulebook's fields and its email goes. */
    @Test
    fun withNoneOpenANewInvitationIsMadeAndGoes() = runTest {
        plan = create
        var asked = 0
        val rules = answers() + ("pickOpenInvitation" to { args: JsonArray -> if (asked++ == 0) JsonNull else JsonObject(mapOf("id" to args[0].jsonArray[0].jsonObject.getValue("id"), "role" to JsonPrimitive("operative"), "firstName" to JsonPrimitive("Sam"))) })
        assertEquals(SignUpEmailResult.Sent, resend(noneOpen("sam", "lee"), rules))
        assertEquals("invitations/NEW", sink.written.single().first)
        assertEquals("the server's time, and no metadata", "SERVER_TIME" to false, sink.written.single().second.let { it["createdAt"] to ("updatedFrom" in it) })
        assertEquals("operative", sink.written.single().second["role"])
        assertEquals(listOf(UnsentInvite("org1", "sam@x.test", "NEW", "a1")), sent)
        val ask = plannedFrom.single()
        assertEquals(json("""{"id":"sam","data":{"email":"sam@x.test","role":"operative","createdAt":1797500000000}}"""), ask["person"])
        assertEquals(listOf("sam"), ask.getValue("accounts").jsonArray.map { it.jsonObject.text("id") })
        assertEquals(listOf(JsonPrimitive(true), JsonPrimitive(true), JsonPrimitive("a1"), JsonPrimitive("org1")), listOf("seesAll", "everythingRead", "invitedBy", "organizationId").map { ask[it] })
    }

    /** Somebody who joined with an account of another company is read by the company's list, and one nobody may read is said. */
    @Test
    fun theRulebookIsToldWhoIsHereAndWhatCouldNotBeRead() = runTest {
        val reads = noneOpen("sam", "lee", "elsewhere", "hidden", used = true)
        reads.documents["users/elsewhere"] = ServerRead.Found(json("""{"email":" SAM@x.test ","organizationId":"org2"}"""))
        reads.documents["users/hidden"] = ServerRead.Failed("permission-denied", "refused")
        resend(reads, answers(JsonNull))
        val ask = plannedFrom.single()
        assertEquals(listOf("sam", "elsewhere"), ask.getValue("accounts").jsonArray.map { it.jsonObject.text("id") })
        assertEquals(JsonPrimitive(false), ask["everythingRead"])
        assertEquals(JsonPrimitive(1797600000000), ask.getValue("invitations").jsonArray.single().jsonObject.getValue("data").jsonObject["usedAt"])
        // Their pending document is gone: the rules refuse it.
        reads.asked.clear()
        reads.documents["users/sam"] = ServerRead.Failed("permission-denied", "refused")
        resend(reads, answers(JsonNull))
        assertEquals(JsonNull, plannedFrom.last()["person"])
        // Any other failure stops, and is said.
        reads.asked.clear()
        reads.documents["organizations/org1"] = ServerRead.Failed("unavailable", "The server did not answer.")
        assertEquals(SignUpEmailResult.NotSent("The server did not answer"), resend(reads, answers(JsonNull)))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun aNewInvitationThatWasNotSavedIsSaidAndNoEmailGoes() = runTest {
        plan = create
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(SignUpEmailResult.NoInvitation("NEW INVITATION notSaved"), resend(noneOpen(), answers(JsonNull)))
        // Used in the meantime: they have signed up.
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(SignUpEmailResult.NoInvitation("JOINED"), resend(noneOpen(), answers(JsonNull)))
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
        plan = create
        for (function in listOf("inviteEmailOrgLookupConstraints", "resendInvitationPlan", "newInvitationMessage", "RESEND_INVITATION_REFUSALS")) {
            assertEquals(function, SignUpEmailResult.RulesUnavailable, resend(noneOpen(), answers(JsonNull) - function))
        }
        assertTrue(sent.isEmpty())
    }
}
