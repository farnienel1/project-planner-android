package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * A person's own sign-in email (known issue #1431): what Save on their own page asks Firebase, and what is written after they
 * have signed in with the new address, only on the phone that asked. The rules are canned as web's tests have them; the real
 * ones answer in `OwnEmailRulesTest`, and web's security rules take the batch in `UserEditorRulesEmulatorTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnEmailChangeTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun address(value: JsonElement?) = (value as? JsonPrimitive)?.content.orEmpty().trim().lowercase()

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedAccountRules + mapOf(
        "newEmailRefusal" to { a -> refusalAsked += a.single().jsonObject; cannedNewEmailRefusal(a) },
        "organizationIdFromValue" to { a -> JsonPrimitive((a[0] as? JsonPrimitive)?.content.orEmpty().substringAfterLast('/')) },
        "SELF_EMAIL_INVALID_MESSAGE" to { _ -> JsonPrimitive("Enter a valid email address.") },
        "selfEmailChangeAction" to { a ->
            val input = a.single().jsonObject
            val next = address(input["nextEmail"])
            JsonPrimitive(if (next.isEmpty() || next == address(input["storedEmail"])) "unchanged" else if ('@' !in next) "invalid" else "verifyBeforeUpdate")
        },
        "selfEmailChangeSentMessage" to { a -> JsonPrimitive("We sent a link to ${address(a.single())}.") },
        "signInEmailSyncWrites" to { a ->
            val input = a.single().jsonObject
            val (token, stored, org) = listOf("tokenEmail", "storedEmail", "organizationId").map { input.text(it).orEmpty().trim() }
            if (input["tokenEmailVerified"]!!.jsonPrimitive.booleanOrNull != true || token == stored) JsonNull
            else json("""{"userFields":{"email":"$token"},"claimSet":{"path":"organizations/$org/userEmails/$token","fields":{"userId":"${input.text("userId")}"}},"claimDelete":"organizations/$org/userEmails/$stored"}""")
        },
    )
    private val refusalAsked = mutableListOf<JsonObject>()

    private class Account(var user: SignedInUser?, var answer: AuthResult = AuthResult.Done) : SignInEmailAccount {
        val asked = mutableListOf<Pair<String, String>>()
        var refreshes = 0
        override suspend fun askNewEmail(uid: String, email: String): AuthResult { asked += uid to email; return answer }
        override suspend fun refreshed(uid: String): SignedInUser? { refreshes++; return user?.takeIf { it.uid == uid } }
    }

    private class Noted : PendingSignInEmail {
        val asked = mutableMapOf<String, String>()
        override fun get(uid: String): String? = asked[uid]
        override fun set(uid: String, email: String) { asked[uid] = email }
        override fun clear(uid: String) { asked -= uid }
    }

    private class Documents(val docs: MutableMap<String, JsonObject>, var failing: Map<String, String> = emptyMap()) : UserDeleteReads {
        /** The accounts that name the company. */
        var users = emptyList<StoredDocument>()
        override suspend fun document(path: String): ServerRead<JsonObject?> = failing[path]?.let { ServerRead.Failed(it, "not read") } ?: ServerRead.Found(docs[path])
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> =
            failing[collectionPath]?.let { ServerRead.Failed(it, "not read") } ?: ServerRead.Found(users.filter { collectionPath == "users" && equals == listOf("organizationId" to "org1") })
    }

    private val sam = SignedInUser("U", "new@x.test", emailVerified = true)
    private val session = Session("U", "old@x.test", "org1", "Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val account = Account(sam)
    private val noted = Noted()
    private val sink = FakeSink()
    private val oldClaim = "organizations/org1/userEmails/old@x.test"
    private val documents = Documents(mutableMapOf(
        "users/U" to json("""{"email":"old@x.test","organizationId":"org1","firstName":"Sam"}"""),
        oldClaim to json("""{"userId":"U"}"""),
    ))

    private fun change(rules: Map<String, (JsonArray) -> JsonElement> = answers): OwnEmailChange {
        val engine = CannedEngine(rules)
        return OwnEmailChange(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), documents, account, noted)
    }

    // MARK: Save on their own page

    @Test fun aNewAddressIsConfirmedFirstAndNothingIsWritten() = runTest {
        assertEquals(OwnEmailRequest.Sent("We sent a link to new@x.test."), change().ask(session, "old@x.test", " New@x.test "))
        assertEquals(listOf("U" to "new@x.test"), account.asked)
        assertEquals("kept for after the next sign-in", mapOf("U" to "new@x.test"), noted.asked)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun theSameAddressAndNoAddressAskNothing() = runTest {
        assertEquals(OwnEmailRequest.Unchanged, change().ask(session, "old@x.test", "OLD@x.test"))
        assertEquals(OwnEmailRequest.Unchanged, change().ask(session, "old@x.test", " "))
        assertEquals(OwnEmailRequest.Refused("Enter a valid email address."), change().ask(session, "old@x.test", "new"))
        assertTrue(account.asked.isEmpty() && noted.asked.isEmpty())
    }

    /** 1.186.0: a colleague has it, or who has it could not be read: the rule's words, and no email goes out. */
    @Test fun anAddressAColleagueHasIsNotAskedFor() = runTest {
        val kim = json("""{"organizationId":"org1","email":"New@x.test","firstName":"Kim","passwordSet":true}""")
        documents.users = listOf(StoredDocument("kim", kim))
        assertEquals(OwnEmailRequest.Refused("A user with email new@x.test already exists in this organisation."), change().ask(session, "old@x.test", "new@x.test"))
        val told = refusalAsked.single()
        assertEquals(listOf("U", "old@x.test", "new@x.test"), listOf(told.getValue("person").jsonObject.text("id"), address(told.getValue("before").jsonObject["email"]), address(told.getValue("next").jsonObject["email"])))
        documents.failing = mapOf("users" to "unavailable")
        assertEquals(OwnEmailRequest.Refused(EMAIL_UNREAD), change().ask(session, "old@x.test", "new@x.test"))
        assertTrue(account.asked.isEmpty() && noted.asked.isEmpty())
        // Their own other login, which names this one as its old id.
        documents.failing = emptyMap()
        documents.users = listOf(StoredDocument("kim", JsonObject(kim + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("U")))))))
        assertEquals(OwnEmailRequest.Sent("We sent a link to new@x.test."), change().ask(session, "old@x.test", "new@x.test"))
    }

    /** A colleague whose delete still waits in the queue reads as gone: who has the address is not known, and no email goes out. */
    @Test fun aWriteStillInTheQueueLeavesTheAddressUnread() = runTest {
        sink.answerAtOnce = null
        sink.update("users/kim", emptyMap()) {}
        assertEquals(OwnEmailRequest.Refused(EMAIL_UNREAD), change().ask(session, "old@x.test", "new@x.test"))
        assertTrue(account.asked.isEmpty() && noted.asked.isEmpty())
        sink.deliverHeld()
        assertEquals(OwnEmailRequest.Sent("We sent a link to new@x.test."), change().ask(session, "old@x.test", "new@x.test"))
    }

    @Test fun withoutTheRulesNothingIsSent() = runTest {
        for (missing in listOf("selfEmailChangeAction", "selfEmailChangeSentMessage", "newEmailRefusal", "otherAccountsOnEmail")) {
            assertEquals(missing, OwnEmailRequest.RulesUnavailable, change(answers - missing).ask(session, "old@x.test", "new@x.test"))
        }
        assertEquals(OwnEmailRequest.RulesUnavailable, change(answers - "SELF_EMAIL_INVALID_MESSAGE").ask(session, "old@x.test", "new"))
        assertTrue(account.asked.isEmpty() && noted.asked.isEmpty())
    }

    @Test fun whatFirebaseRefusesIsSaidAndNotWaitedFor() = runTest {
        account.answer = AuthResult.Failed(AuthRepository.SESSION_EXPIRED)
        assertEquals(OwnEmailRequest.Refused(AuthRepository.SESSION_EXPIRED), change().ask(session, "old@x.test", "new@x.test"))
        account.answer = AuthResult.Offline
        assertEquals(OwnEmailRequest.Offline, change().ask(session, "old@x.test", "new@x.test"))
        assertTrue(noted.asked.isEmpty())
    }

    // MARK: After the next sign-in

    @Test fun signedInWithTheAddressAskedForHereTheRecordFollows() = runTest {
        noted.asked["U"] = "new@x.test"
        change().follow(sam)
        val ops = sink.batches.single()
        assertEquals(listOf("users/U", "organizations/org1/userEmails/new@x.test", oldClaim), ops.map { it.path })
        assertEquals(mapOf("email" to "new@x.test", "updatedBy" to "U", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), (ops[0] as SinkOp.UpdateDoc).fields)
        assertEquals("whose it is, and nothing else", mapOf("userId" to "U"), (ops[1] as SinkOp.SetDoc).fields)
        assertTrue(ops[2] is SinkOp.DeleteDoc)
        assertTrue("once", noted.asked.isEmpty())
    }

    /** A record that names its company as a path (a stored reference) is moved like any other. */
    @Test fun aCompanyStoredAsAPathIsFound() = runTest {
        documents.docs["users/U"] = json("""{"email":"old@x.test","organizationId":"organizations/org1","firstName":"Sam"}""")
        noted.asked["U"] = "new@x.test"
        change().follow(sam)
        assertEquals(listOf("users/U", "organizations/org1/userEmails/new@x.test", oldClaim), sink.batches.single().map { it.path })
    }

    @Test fun anAddressNotAskedForHereIsLeftAlone() = runTest {
        // An administrator typed another address for them, or another phone or the website asked.
        change().follow(sam)
        // Somebody else asked on this phone.
        noted.asked["V"] = "new@x.test"
        change().follow(sam)
        // They asked, and are signed in with the old one still.
        noted.asked["U"] = "later@x.test"
        change().follow(sam)
        assertEquals("Firebase is not even asked", 0, account.refreshes)
        assertTrue(sink.batches.isEmpty())
        assertEquals(setOf("U", "V"), noted.asked.keys)
    }

    @Test fun anAddressNotConfirmedYetWaits() = runTest {
        noted.asked["U"] = "new@x.test"
        account.user = sam.copy(emailVerified = false)
        change().follow(sam)
        assertTrue(sink.batches.isEmpty())
        assertEquals(setOf("U"), noted.asked.keys)
    }

    @Test fun aRecordThatHasItAlreadyIsNotWrittenAgain() = runTest {
        noted.asked["U"] = "new@x.test"
        documents.docs["users/U"] = json("""{"email":"new@x.test","organizationId":"org1"}""")
        change().follow(sam)
        assertTrue(sink.batches.isEmpty() && noted.asked.isEmpty())
    }

    @Test fun aColleaguesClaimOnTheOldAddressStays() = runTest {
        for (claim in listOf<JsonObject?>(json("""{"userId":"V"}"""), null)) {
            noted.asked["U"] = "new@x.test"
            if (claim == null) documents.docs -= oldClaim else documents.docs[oldClaim] = claim
            sink.batches.clear()
            change().follow(sam)
            assertEquals("$claim", listOf("users/U", "organizations/org1/userEmails/new@x.test"), sink.batches.single().map { it.path })
        }
    }

    /** Refused, unread or unanswered: nothing is half done, and the next launch or sign-in tries again. */
    @Test fun whatDoesNotGoThroughIsTriedAgain() = runTest {
        noted.asked["U"] = "new@x.test"
        for (path in listOf("users/U", oldClaim)) {
            documents.failing = mapOf(path to "unavailable")
            change().follow(sam)
        }
        documents.failing = emptyMap()
        change(answers - "signInEmailSyncWrites").follow(sam)
        account.user = null
        change().follow(sam)
        account.user = sam
        assertTrue(sink.batches.isEmpty())
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        change().follow(sam)
        assertEquals("one batch, all or nothing", 1, sink.batches.size)
        assertEquals(setOf("U"), noted.asked.keys)

        sink.answerAtOnce = Result.success(Unit)
        change().follow(sam)
        assertTrue(noted.asked.isEmpty())
    }

    @Test fun itRunsOnEachSignIn() = runTest {
        noted.asked["U"] = "new@x.test"
        val users = MutableStateFlow<SignedInUser?>(sam.copy(email = "old@x.test"))
        change().start(backgroundScope, users)
        runCurrent()
        assertTrue(sink.batches.isEmpty())
        users.value = null
        runCurrent()
        users.value = sam
        runCurrent()
        assertEquals(1, sink.batches.size)
    }
}
