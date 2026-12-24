package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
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
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import java.io.File

/**
 * Issuing a toolbox talk and sending it to more people ([ToolboxIssuer], parity A54, RULEBOOK §39 P470). The rulebook's
 * answers are the contract's own samples (`toolboxTalkIssueWrite`, `toolboxTalkAddRecipientsWrite`), read from the
 * mirrored fixture; core/rulebook ToolboxIssueRulesTest runs the real pack on the emulator.
 */
class ToolboxIssuerTest {
    private fun samples(function: String): List<JsonObject> = contract
        .filter { it["function"]!!.jsonPrimitive.content == function }

    private fun answer(function: String, name: String): JsonObject =
        samples(function).single { it["name"]!!.jsonPrimitive.content.startsWith(name) }["expected"]!!.jsonObject

    private fun issue(name: String) = answer("toolboxTalkIssueWrite", name)
    private fun add(name: String) = answer("toolboxTalkAddRecipientsWrite", name)

    private val issueInputs = mutableListOf<JsonObject>()
    private val addInputs = mutableListOf<JsonObject>()
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val rowsWritten = mutableListOf<JsonObject>()
    private var noticeReport: (JsonObject) -> NoticeReport = { NoticeReport(written = 1) }

    private val sender = obj("""{"id":"u1","firstName":"Sam","surname":"Test","email":"sam@test.example"}""")
    private val session = Session("u1", "sam@test.example", "o1", "TEST", "Europe/London", "admin", sender, JsonObject(emptyMap()))
    private val path = "organizations/o1/settings/healthSafety_projects_p1"
    private val olderPath = "organizations/o1/settings/healthSafety_p1"
    private val issueId = "0F8FAD5B-D9CB-469F-A165-70867728950E"
    private val talk = obj("""{"id":"TBT-GEN-001","referenceCode":"TBT-GEN-001","title":"Ladders"}""")
    private val roster = listOf(obj("""{"id":"U-1"}"""), obj("""{"id":"U-2"}"""))
    private val job = ToolboxJob("p1", false, "Station Road")

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    /** [issued] and [added] answer in turn, the last one again for every later call. */
    private fun rules(issued: List<JsonObject> = emptyList(), added: List<JsonObject> = emptyList()): Map<String, (JsonArray) -> JsonElement> {
        val issues = ArrayDeque(issued)
        val adds = ArrayDeque(added)
        fun next(from: ArrayDeque<JsonObject>) = if (from.size > 1) from.removeFirst() else from.first()
        return cannedWriteRules + buildMap {
            put("healthSafetyDocumentIds") { _ -> JsonArray(listOf("healthSafety_projects_p1", "healthSafety_p1").map(::JsonPrimitive)) }
            put("offlineAvailability") { _ -> JsonPrimitive("onlineOnly") }
            put("OFFLINE_ONLINE_ONLY_MESSAGE") { _ -> JsonPrimitive("You need a connection.") }
            put("normalizeDocumentId") { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) }
            if (issued.isNotEmpty()) put("toolboxTalkIssueWrite") { a -> issueInputs += a[0].jsonObject; next(issues) }
            if (added.isNotEmpty()) put("toolboxTalkAddRecipientsWrite") { a -> addInputs += a[0].jsonObject; next(adds) }
        }
    }

    private fun TestScope.issuer(rules: Map<String, (JsonArray) -> JsonElement>): ToolboxIssuer {
        val engine = CannedEngine(rules)
        return ToolboxIssuer(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online,
            notices = { _, _, inputs, _ ->
                // The notices are written only once the server has the save.
                assertTrue(sink.transactionRuns > 0)
                rowsWritten += inputs
                noticeReport(inputs.single())
            },
            scope = backgroundScope, nowMs = { 1_798_104_600_000 },
        )
    }

    private fun request(people: List<String> = listOf("U-1", "U-2"), picked: JsonObject? = talk, includeIssuer: Boolean = false, scheduled: Boolean = false, publishAtMs: Long? = null) =
        ToolboxIssueRequest(job, issueId, picked, people, includeIssuer, scheduled, publishAtMs, roster)

    private fun addRequest(people: List<String> = listOf("U-2", "U-4")) = ToolboxAddPeopleRequest(job, "ISSUE-1", "Ladders", people, roster)

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.rows(field: String) = this[field] as List<Map<String, Any?>>

    /** The stored document with this form's issue on it, sent to [people]. */
    private fun storedIssue(talkId: String = "TBT-GEN-001", people: String = "\"U-1\"") =
        obj("""{"issues":[{"id":"${issueId.lowercase()}","talkId":"$talkId","recipientUserIds":[$people]}]}""")

    // MARK: Issuing

    @Test fun aJobsFirstTalkCreatesTheDocumentThenTellsEachPerson() = runTest {
        val expected = issue("the job’s first talk")
        assertEquals(ToolboxIssueOutcome.Saved(issueId), issuer(rules(listOf(expected))).issue(session, request(includeIssuer = true)))
        val (written, fields) = sink.committedMerges.single()
        assertEquals(path, written)
        assertTrue(sink.committedUpdates.isEmpty())
        assertEquals(listOf("U-1", "U-2", "U-3"), fields.rows("issues").single()["recipientUserIds"])
        assertEquals("TIMESTAMP(1798104600000)", fields.rows("issues").single()["issuedAt"])
        assertEquals("TIMESTAMP(1797811200000)", fields.rows("issues").single()["weekCommencing"])
        assertEquals("Ladders", fields.rows("talks").single()["title"])
        assertEquals(3, fields.rows("signatures").size)
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        // The rulebook's own rows, with the organisation and the sender the notice writer needs.
        assertEquals(expected["notices"]!!.jsonArray.map { it.jsonObject["id"] }, rowsWritten.map { it["id"] })
        assertTrue(rowsWritten.all { it["organizationId"] == JsonPrimitive("o1") && it["actorUserId"] == JsonPrimitive("u1") })
    }

    @Test fun theRulebookIsGivenTheDocumentReadInTheTransactionAndTheSendersOwnNames() = runTest {
        sink.docs[path] = obj("""{"issues":[{"id":"ISSUE-1"}]}""")
        issuer(rules(listOf(issue("a talk the job already has")))).issue(session, request(includeIssuer = true))
        val input = issueInputs.single()
        assertEquals(sink.docs[path]?.keys?.contains("issues"), true)
        assertEquals(obj("""{"issues":[{"id":"ISSUE-1"}]}"""), input["stored"])
        assertEquals(sender, input["issuer"])
        assertEquals(JsonPrimitive(issueId), input["issueId"])
        assertEquals(talk, input["talk"])
        assertEquals(JsonArray(roster), input["roster"])
        assertEquals(JsonPrimitive("projects"), input["jobCollection"])
        assertEquals(JsonPrimitive("Station Road"), input["siteName"])
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
        assertEquals(JsonPrimitive(true), input["includeIssuer"])
        assertEquals(JsonNull, input["publishAt"])
    }

    @Test fun anotherTalkIsAPartialUpdateAndEveryStoredInstantStaysATimestamp() = runTest {
        sink.docs[path] = obj("""{"issues":[{"id":"ISSUE-1"}]}""")
        assertEquals(ToolboxIssueOutcome.Saved(issueId), issuer(rules(listOf(issue("a talk the job already has")))).issue(session, request()))
        assertTrue(sink.committedMerges.isEmpty())
        val fields = sink.committedUpdates.single().second
        assertEquals(setOf("issues", "signatures", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals("TIMESTAMP(1765789200000)", fields.rows("issues")[1]["issuedAt"])
        assertEquals("TIMESTAMP(1765800000000)", fields.rows("signatures").last()["signedAt"])
    }

    @Test fun aScheduledTalkCarriesItsTimeAndIsAMergeForAFirstTalk() = runTest {
        issuer(rules(listOf(issue("scheduled for later")))).issue(session, request(scheduled = true, publishAtMs = 1_798_531_200_000))
        assertEquals(JsonPrimitive(true), issueInputs.single()["scheduled"])
        assertEquals(JsonPrimitive(1_798_531_200_000), issueInputs.single()["publishAt"])
        val issue = sink.committedMerges.single().second.rows("issues").single()
        assertEquals("scheduled", issue["status"])
        assertEquals("TIMESTAMP(1798531200000)", issue["publishAt"])
    }

    @Test fun aRefusalIsInTheRulebooksWordsAndWritesNothing() = runTest {
        assertEquals(ToolboxIssueOutcome.Refused("Choose a toolbox talk."), issuer(rules(listOf(issue("no talk chosen")))).issue(session, request(picked = null)))
        assertEquals(JsonNull, issueInputs.single()["talk"])
        assertTrue(sink.committedMerges.isEmpty() && sink.committedUpdates.isEmpty() && rowsWritten.isEmpty())
    }

    // MARK: The same form pressed again

    @Test fun aRetryOfTheSamePressWritesNothingAndTellsTheStoredPeople() = runTest {
        sink.docs[path] = storedIssue()
        val outcome = issuer(rules(listOf(issue("a retry: already stored")), listOf(add("only people who have it")))).issue(session, request(people = listOf("U-1")))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false), outcome)
        assertTrue(sink.committedMerges.isEmpty() && sink.committedUpdates.isEmpty())
        assertEquals(listOf("U-1"), rowsWritten.map { it["userId"]!!.jsonPrimitive.content })
    }

    /** People picked since the first press are never said to have it: they are added to the stored talk, then told. */
    @Test fun aRetryWithMorePeopleAddsThemToTheStoredTalk() = runTest {
        sink.docs[path] = storedIssue()
        val added = add("two more people")
        val outcome = issuer(rules(listOf(issue("a retry with other people")), listOf(added))).issue(session, request(people = listOf("U-1", "U-2"), includeIssuer = true))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = true), outcome)
        assertEquals(JsonArray(listOf("U-1", "U-2", "u1").map(::JsonPrimitive)), addInputs.single()["addedUserIds"])
        assertEquals(JsonPrimitive(issueId), addInputs.single()["issueId"])
        assertEquals(sender, addInputs.single()["sender"])
        assertEquals(storedIssue(), addInputs.single()["stored"])
        assertEquals(1, sink.committedUpdates.size)
        val told = issue("a retry with other people")["notices"]!!.jsonArray + added["notices"]!!.jsonArray
        assertEquals(told.map { it.jsonObject["id"] }, rowsWritten.map { it["id"] })
    }

    /** The first press had sent another talk: the people picked now are not sent that one under this one's name. */
    @Test fun aRetryWithAnotherTalkAddsNobody() = runTest {
        sink.docs[path] = storedIssue(talkId = "TBT-GEN-002")
        val outcome = issuer(rules(listOf(issue("a retry with other people")), listOf(add("two more people")))).issue(session, request())
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false), outcome)
        assertTrue(addInputs.isEmpty() && sink.committedUpdates.isEmpty())
    }

    // MARK: More people

    @Test fun morePeopleAreAddedToTheTalkAndToldOfIt() = runTest {
        sink.docs[path] = obj("""{"issues":[{"id":"ISSUE-1"}]}""")
        val expected = add("two more people")
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1"), issuer(rules(added = listOf(expected))).addPeople(session, addRequest()))
        val fields = sink.committedUpdates.single().second
        assertEquals(listOf("old-ann", "U-2", "U-4"), fields.rows("issues").single()["recipientUserIds"])
        assertEquals("Ladders", addInputs.single()["talkTitle"]!!.jsonPrimitive.content)
        assertEquals(expected["notices"]!!.jsonArray.size, rowsWritten.size)
    }

    /** A talk only the job's older document holds is added to there, not refused as deleted. */
    @Test fun aTalkOnTheOlderDocumentIsFoundThere() = runTest {
        sink.docs[olderPath] = obj("""{"issues":[{"id":"ISSUE-1"}]}""")
        val outcome = issuer(rules(added = listOf(add("deleted on another device"), add("two more people")))).addPeople(session, addRequest())
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1"), outcome)
        assertEquals(listOf(JsonNull, sink.docs.getValue(olderPath).let { obj("""{"issues":[{"id":"ISSUE-1"}]}""") }), addInputs.map { it["stored"] })
        assertEquals(olderPath, sink.committedUpdates.single().first)
    }

    @Test fun aTalkDeletedMeanwhileIsSaidInTheRulebooksWords() = runTest {
        val outcome = issuer(rules(added = listOf(add("deleted on another device")))).addPeople(session, addRequest())
        assertEquals(ToolboxIssueOutcome.Refused("This was deleted on another device."), outcome)
        assertEquals(2, addInputs.size)
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun peopleWhoAlreadyHaveItAreNotSentItAgain() = runTest {
        sink.docs[path] = obj("""{"issues":[{"id":"ISSUE-1"}]}""")
        assertEquals(ToolboxIssueOutcome.NobodyNew, issuer(rules(added = listOf(add("only people who have it")))).addPeople(session, addRequest()))
        assertTrue(sink.committedUpdates.isEmpty() && rowsWritten.isEmpty())
    }

    // MARK: When it cannot be sent

    @Test fun offlineNothingIsSent() = runTest {
        online.value = false
        val engine = rules(listOf(issue("the job’s first talk")))
        val outcome = issuer(engine).issue(session, request())
        assertTrue(outcome.toString(), outcome is ToolboxIssueOutcome.Offline)
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun noRulesNoWrite() = runTest {
        assertEquals(ToolboxIssueOutcome.RulesUnavailable, issuer(rules()).issue(session, request()))
        assertEquals(ToolboxIssueOutcome.RulesUnavailable, issuer(rules()).addPeople(session, addRequest()))
        assertTrue(sink.committedMerges.isEmpty() && rowsWritten.isEmpty())
    }

    @Test fun aServerRefusalTellsNobodyAndTheNextPressKeepsTheSameId() = runTest {
        sink.transactionErrors.addLast(Refusal("permission-denied"))
        val issuer = issuer(rules(listOf(issue("the job’s first talk"))))
        val first = issuer.issue(session, request())
        assertTrue(first.toString(), first is ToolboxIssueOutcome.Failed)
        assertTrue(rowsWritten.isEmpty() && sink.committedMerges.isEmpty())
        assertEquals(ToolboxIssueOutcome.Saved(issueId), issuer.issue(session, request()))
        assertEquals(listOf(JsonPrimitive(issueId)), issueInputs.map { it["issueId"] }.distinct())
    }

    /** The talk is sent whether or not a notification could be written; the screen says how many were not told. */
    @Test fun aNotificationThatFailedIsCounted() = runTest {
        noticeReport = { if (it["userId"] == JsonPrimitive("U-2")) NoticeReport(notWritten = 1) else NoticeReport(written = 1) }
        assertEquals(ToolboxIssueOutcome.Saved(issueId, notTold = 1), issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request()))
        noticeReport = { throw Refusal("unavailable") }
        sink.docs.clear()
        assertEquals(ToolboxIssueOutcome.Saved(issueId, notTold = 2), issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request()))
        noticeReport = { NoticeReport(alreadyStored = 1) }
        sink.docs.clear()
        assertEquals(ToolboxIssueOutcome.Saved(issueId), issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request()))
    }

    private companion object {
        val contract: List<JsonObject> by lazy {
            Json.parseToJsonElement(File("../rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
                .jsonObject["ruleCalls"]!!.jsonArray.map { it.jsonObject }
        }
    }
}
