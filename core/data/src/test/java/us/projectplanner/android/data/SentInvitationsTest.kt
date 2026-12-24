package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.SentInvitation
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The invitation a manager with Operatives sent (known issue #150 (8)): asked for with the rulebook's queries, answered as
 * web and the iPhone answer it. The queries are the packed rulebook's answer for the same input (1.167.0, run with node);
 * the real rulebook and web's rules are asked on the emulator (`PeopleOvertimeRulesEmulatorTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SentInvitationsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** Mia signs in as mia@x.test; her profile still says old@x.test. */
    private val mia = json("""{"id":"m1","email":"old@x.test","role":"manager","permissions":{"manager":true,"operatives":true}}""")
    private val session = Session(
        uid = "m1", email = "mia@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "manager", user = mia, userDocument = mia,
    )

    private val constraints = Json.parseToJsonElement(
        listOf("Olly@x.test", "olly@x.test").flatMap { email -> listOf("m1", "mia@x.test", "old@x.test").map { email to it } }
            .joinToString(",", "[", "]") { (email, by) -> """[["organizationId","org1"],["email","$email"],["invitedBy","$by"]]""" },
    )

    private var input: JsonObject? = null

    private fun engine(queries: JsonElement? = constraints) = CannedEngine(buildMap<String, (JsonArray) -> JsonElement> {
        if (queries != null) put("invitationListConstraints") { args -> input = args[0].jsonObject; queries }
        put("invitationReadErrorIsSkippable") { args -> JsonPrimitive(args[0] == JsonPrimitive("permission-denied")) }
    })

    /** [answers] by who sent it; a sender with none sent nothing. */
    private class Reads(private val answers: Map<String, ServerRead<List<StoredDocument>>> = emptyMap()) : UserDeleteReads {
        val asked = mutableListOf<String>()
        override suspend fun document(path: String): ServerRead<JsonObject?> = error("no document is read")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked += "$collectionPath ${equals.joinToString { "${it.first}=${it.second}" }}"
            return answers[equals.toMap()["invitedBy"]] ?: ServerRead.Found(emptyList())
        }
    }

    private fun sent(vararg used: Boolean) =
        ServerRead.Found(used.mapIndexed { i, isUsed -> StoredDocument("i$i", json("""{"email":"olly@x.test","isUsed":$isUsed}""")) })

    @Test fun everyQueryIsTheRulebooks() = runTest {
        val reads = Reads()
        assertNull("she invited nobody by that email", SentInvitations(engine(), reads).sentTo(session, " Olly@x.test "))
        assertEquals(json("""{"organizationId":"org1","email":"Olly@x.test","senderIds":["m1","mia@x.test","old@x.test"],"actorManagesOperatives":true}"""), input)
        assertEquals(6, reads.asked.size)
        assertEquals("invitations organizationId=org1, email=Olly@x.test, invitedBy=m1", reads.asked.first())
    }

    @Test fun anInvitationNotUsedYetIsOpenHoweverItWasFiled() = runTest {
        for (sender in listOf("m1", "mia@x.test")) {
            assertEquals(sender, SentInvitation(accepted = false, invitedBy = "m1"), SentInvitations(engine(), Reads(mapOf(sender to sent(false)))).sentTo(session, "Olly@x.test"))
        }
        // One stored without the field was never used either (web `isUsed !== true`, iOS `isUsed != true`).
        val bare = ServerRead.Found(listOf(StoredDocument("i0", json("""{"email":"olly@x.test"}"""))))
        assertEquals(SentInvitation(accepted = false, invitedBy = "m1"), SentInvitations(engine(), Reads(mapOf("m1" to bare))).sentTo(session, "Olly@x.test"))
    }

    @Test fun aUsedOneIsAcceptedUnlessAnotherIsStillOpen() = runTest {
        assertEquals(SentInvitation(accepted = true, invitedBy = "m1"), SentInvitations(engine(), Reads(mapOf("m1" to sent(true, true)))).sentTo(session, "Olly@x.test"))
        assertEquals(SentInvitation(accepted = false, invitedBy = "m1"), SentInvitations(engine(), Reads(mapOf("m1" to sent(true, false)))).sentTo(session, "Olly@x.test"))
    }

    @Test fun aRefusedQueryIsSkippedAndAnyOtherFailureGivesNoInvitation() = runTest {
        // The rules refuse the profile email: it is not the one she signs in with.
        val refused = Reads(mapOf("old@x.test" to ServerRead.Failed("permission-denied", "no"), "m1" to sent(false)))
        assertEquals(SentInvitation(accepted = false, invitedBy = "m1"), SentInvitations(engine(), refused).sentTo(session, "Olly@x.test"))
        val offline = Reads(mapOf("old@x.test" to ServerRead.Failed("unavailable", "offline"), "m1" to sent(false)))
        assertNull(SentInvitations(engine(), offline).sentTo(session, "Olly@x.test"))
    }

    @Test fun withNoEmailOrNoRulebookAnswerNothingIsAsked() = runTest {
        val reads = Reads()
        assertNull(SentInvitations(engine(), reads).sentTo(session, "  "))
        assertNull(SentInvitations(engine(queries = null), reads).sentTo(session, "Olly@x.test"))
        assertTrue("${reads.asked}", reads.asked.isEmpty())
    }

    private fun people(vararg rows: String) = Live.Rows(rows.map(::json), fromCache = false, failedSources = 0)

    /** What Edit user is given while its page is open: nothing until it is read, asked once an email, gone once they join. */
    @Test fun itIsAskedForOnlyWhileThePersonHasNotJoined() = runTest {
        val open = SentInvitation(accepted = false, invitedBy = "m1")
        val asked = mutableListOf<String>()
        val users = MutableStateFlow<Live>(Live.RulesUnavailable)
        val seen = mutableListOf<SentInvitation?>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            sentInvitation(SentInvitationReads { _, email -> asked += email; open }, session, users, "o1").collect { seen += it }
        }
        users.value = people("""{"id":"o1","email":"o1@x.test","passwordSet":false}""")
        users.value = people("""{"id":"o1","email":"o1@x.test","passwordSet":false,"firstName":"Olly"}""")
        assertEquals(listOf(null, open), seen)
        assertEquals(listOf("o1@x.test"), asked)
        users.value = people("""{"id":"o1","email":"o1@x.test","passwordSet":true}""")
        assertEquals(listOf(null, open, null), seen)
        // Somebody with no app login has no email to have been invited by.
        users.value = people("""{"id":"o1","email":"","passwordSet":false,"ghost":true}""")
        assertEquals(listOf("o1@x.test"), asked)
        job.cancel()
    }
}
