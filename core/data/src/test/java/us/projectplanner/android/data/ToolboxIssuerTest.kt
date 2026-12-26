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
import us.projectplanner.android.rulebook.text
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

    /** The same press again: the same talk, nobody missing; the people of [first] are told, when given. */
    private fun pressedAgain(first: JsonObject? = null, sameTalk: Boolean = true) = issue("a retry: already stored").let { again ->
        JsonObject(again + mapOf("sameTalk" to JsonPrimitive(sameTalk), "notOnIssueUserIds" to JsonArray(emptyList()), "notices" to (first ?: again)["notices"]!!))
    }

    /** People found on the talk already whom an earlier try had added ([first]): `earlierTry`'s answer. */
    private fun landed(first: JsonObject) = JsonObject(add("a try again after a lost answer") + ("notices" to first["notices"]!!))

    /** What the rulebook was told of the tries before, on each call. */
    private fun earlierTries() = addInputs.map { input -> (input["earlierTry"] as? JsonObject)?.let { it["addedUserIds"]!!.jsonArray.map { id -> id.jsonPrimitive.content } } }

    private val issueInputs = mutableListOf<JsonObject>()
    private val addInputs = mutableListOf<JsonObject>()
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private var now = 1_798_104_600_000
    private val rowsWritten = mutableListOf<JsonObject>()
    private var noticeReport: (JsonObject) -> NoticeReport = { NoticeReport(written = 1) }
    private var scheduledIds = emptyList<String>()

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
        return cannedWriteRules + cannedTakeBack + buildMap {
            put("healthSafetyDocumentIds") { _ -> JsonArray(listOf("healthSafety_projects_p1", "healthSafety_p1").map(::JsonPrimitive)) }
            put("offlineAvailability") { _ -> JsonPrimitive("onlineOnly") }
            put("OFFLINE_ONLINE_ONLY_MESSAGE") { _ -> JsonPrimitive("You need a connection.") }
            put("normalizeDocumentId") { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) }
            // The reader's rows are the stored ones here; [scheduledIds] are the talks still waiting for their time.
            put("parseHealthSafetyDocument") { a -> a[0] }
            put("toolboxScheduledTalks") { _ ->
                val rows = scheduledIds.map { """{"issueId":"$it","title":"Ladders","whenText":"","recipientsText":""}""" }
                obj("""{"title":"Scheduled","emptyText":"None","rows":$rows}""")
            }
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
            scope = backgroundScope, nowMs = { now },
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
        val outcome = issuer(rules(listOf(issue("scheduled for later")))).issue(session, request(scheduled = true, publishAtMs = 1_798_531_200_000))
        assertEquals(ToolboxIssueOutcome.Saved(issueId, scheduled = true), outcome)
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
        val outcome = issuer(rules(listOf(pressedAgain()))).issue(session, request(people = listOf("U-1")))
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
        // Who is missing from the stored talk is the rulebook's answer (`notOnIssueUserIds`), as it is.
        assertEquals(JsonArray(listOf("U-1", "U-4", "U-3").map(::JsonPrimitive)), addInputs.single()["addedUserIds"])
        assertEquals("no try went unanswered", JsonNull, addInputs.single()["earlierTry"])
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
        val another = JsonObject(issue("a retry with another talk") + ("notOnIssueUserIds" to JsonArray(listOf(JsonPrimitive("U-2")))))
        val outcome = issuer(rules(listOf(another), listOf(add("two more people")))).issue(session, request())
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false, sameTalk = false), outcome)
        assertTrue(addInputs.isEmpty() && sink.committedUpdates.isEmpty())
    }

    /** `sameTalk` or `notOnIssueUserIds` missing from a repeat is no answer: never compared in the app instead. */
    @Test fun aRepeatWithoutWhatDiffersIsNoAnswer() = runTest {
        sink.docs[path] = storedIssue()
        for (field in listOf("sameTalk", "notOnIssueUserIds")) {
            val outcome = issuer(rules(listOf(JsonObject(issue("a retry: already stored") - field)), listOf(add("two more people")))).issue(session, request())
            assertEquals(field, ToolboxIssueOutcome.RulesUnavailable, outcome)
        }
        assertTrue(addInputs.isEmpty() && rowsWritten.isEmpty() && sink.committedUpdates.isEmpty())
    }

    /** The talk stored already may still wait for its time: the page does not say it was sent. */
    @Test fun aRetryOnAScheduledTalkSaysItIsScheduled() = runTest {
        sink.docs[path] = storedIssue()
        scheduledIds = listOf(issueId.lowercase())
        val outcome = issuer(rules(listOf(pressedAgain()))).issue(session, request(people = listOf("U-1")))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false, scheduled = true), outcome)
    }

    // MARK: Saved, and the answer lost

    private fun ids(answer: JsonObject) = answer["notices"]!!.jsonArray.map { it.jsonObject["id"] }

    private fun stored(people: String) = obj("""{"issues":[{"id":"ISSUE-1","recipientUserIds":[$people]}]}""")

    /** Before transaction [run], the server holds what the lost save stored. */
    private fun storedBefore(run: Int, document: JsonObject) {
        sink.beforeTransaction = { if (it == run) sink.docs[path] = document }
    }

    /** Firestore runs the transaction again after a lost reply: the second run finds them all there, and they are still told. */
    @Test fun peopleAddedByASaveWhoseReplyWasLostAreStillTold() = runTest {
        sink.docs[path] = stored("\"old-ann\"")
        sink.lostReplies.addLast(null)
        storedBefore(2, stored("\"old-ann\",\"U-2\",\"U-4\""))
        val added = add("two more people")
        val outcome = issuer(rules(added = listOf(added, landed(added)))).addPeople(session, addRequest())
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1"), outcome)
        assertEquals(2, sink.transactionRuns)
        assertEquals(1, sink.committedUpdates.size)
        assertEquals(listOf(null, listOf("U-2", "U-4")), earlierTries())
        assertEquals(ids(added), rowsWritten.map { it["id"] })
    }

    /** The reply is lost for good: the page cannot say it was sent or not. The next press finds them there and tells them. */
    @Test fun theNextPressTellsThePeopleOfASaveThatCouldNotBeConfirmed() = runTest {
        for (code in listOf("unavailable", "deadline-exceeded", "aborted")) {
            rowsWritten.clear()
            addInputs.clear()
            now = 1_798_104_600_000
            sink.docs[path] = stored("\"old-ann\"")
            sink.lostReplies.addLast(Refusal(code))
            storedBefore(sink.transactionRuns + 2, stored("\"old-ann\",\"U-2\",\"U-4\""))
            val added = add("two more people")
            val issuer = issuer(rules(added = listOf(added, landed(added), add("only people who have it"))))
            assertEquals(code, ToolboxIssueOutcome.Unconfirmed, issuer.addPeople(session, addRequest()))
            assertTrue(code, rowsWritten.isEmpty())
            now += 60_000
            assertEquals(code, ToolboxIssueOutcome.Saved("ISSUE-1"), issuer.addPeople(session, addRequest()))
            assertEquals("the first try's time", JsonPrimitive(1_798_104_600_000), addInputs.last()["earlierTry"]!!.jsonObject["nowMs"])
            assertEquals(code, ids(added), rowsWritten.map { it["id"] })
            // Settled: a third press has nobody new and tells nobody.
            assertEquals(code, ToolboxIssueOutcome.NobodyNew, issuer.addPeople(session, addRequest()))
            assertEquals(code, ids(added).size, rowsWritten.size)
            assertEquals(code, listOf(null, listOf("U-2", "U-4"), null), earlierTries())
        }
    }

    /** Another person is picked before the next press: they are added, and the first ones are told with them. */
    @Test fun aNextPressWithSomebodyElseStillTellsTheFirst() = runTest {
        sink.docs[path] = stored("\"old-ann\"")
        sink.lostReplies.addLast(Refusal("unavailable"))
        storedBefore(2, stored("\"old-ann\",\"U-2\",\"U-4\""))
        val first = add("two more people")
        val forFive = JsonObject(first["notices"]!!.jsonArray.first().jsonObject + mapOf("id" to JsonPrimitive("N-5"), "userId" to JsonPrimitive("U-5")))
        val second = JsonObject(first + mapOf("notices" to JsonArray(listOf(forFive) + first["notices"]!!.jsonArray), "addedUserIds" to JsonArray(listOf(JsonPrimitive("U-5")))))
        val issuer = issuer(rules(added = listOf(first, second)))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.addPeople(session, addRequest()))
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1"), issuer.addPeople(session, addRequest(people = listOf("U-5"))))
        assertEquals(ids(second), rowsWritten.map { it["id"] })
        assertEquals(ids(first).size + 1, rowsWritten.size)
        assertEquals(listOf(null, listOf("U-2", "U-4")), earlierTries())
    }

    /** Two tries that never came back: the third names everybody both put on the talk, and the time of the first. */
    @Test fun everyTryThatWentUnansweredIsGivenBack() = runTest {
        sink.docs[path] = stored("\"old-ann\"")
        repeat(2) { sink.lostReplies.addLast(Refusal("unavailable")) }
        val first = add("two more people")
        val second = JsonObject(first + ("addedUserIds" to JsonArray(listOf(JsonPrimitive("U-5")))))
        val issuer = issuer(rules(added = listOf(first, second, landed(first))))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.addPeople(session, addRequest()))
        now += 60_000
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.addPeople(session, addRequest(people = listOf("U-5"))))
        now += 60_000
        issuer.addPeople(session, addRequest(people = listOf("U-5")))
        assertEquals(listOf(null, listOf("U-2", "U-4"), listOf("U-2", "U-4", "U-5")), earlierTries())
        assertEquals(JsonPrimitive(1_798_104_600_000), addInputs.last()["earlierTry"]!!.jsonObject["nowMs"])
    }

    /** The save never arrived after all: nobody is told of it, and the next press saves it. */
    @Test fun aSaveThatNeverArrivedIsMadeByTheNextPress() = runTest {
        sink.docs[path] = stored("\"old-ann\"")
        sink.transactionErrors.addLast(Refusal("unavailable"))
        val added = add("two more people")
        val issuer = issuer(rules(added = listOf(added)))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.addPeople(session, addRequest()))
        assertTrue(rowsWritten.isEmpty() && sink.committedUpdates.isEmpty())
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1"), issuer.addPeople(session, addRequest()))
        assertEquals(1, sink.committedUpdates.size)
        assertEquals(ids(added), rowsWritten.map { it["id"] })
    }

    /** One press of Issue, run twice by Firestore, is one talk sent: never "had already been sent". */
    @Test fun onePressRunTwiceIsSavedNotAlreadySent() = runTest {
        sink.lostReplies.addLast(null)
        val first = issue("the job’s first talk")
        val outcome = issuer(rules(listOf(first, pressedAgain(first)))).issue(session, request(includeIssuer = true))
        assertEquals(ToolboxIssueOutcome.Saved(issueId), outcome)
        assertEquals(1, sink.committedMerges.size)
        assertEquals(ids(first), rowsWritten.map { it["id"] })
    }

    @Test fun theSamePressAgainAfterALostReplyIsSaved() = runTest {
        sink.lostReplies.addLast(Refusal("unavailable"))
        val first = issue("the job’s first talk")
        val again = pressedAgain(first)
        val issuer = issuer(rules(listOf(first, again)))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(session, request()))
        assertEquals(ToolboxIssueOutcome.Saved(issueId), issuer.issue(session, request()))
        assertEquals(1, sink.committedMerges.size)
        assertEquals(ids(first), rowsWritten.map { it["id"] })
    }

    /** Another talk is picked after a lost reply: the first is said to be saved, and the one picked now not to be sent. */
    @Test fun anotherTalkPickedAfterALostReplyIsNotSaidToBeSent() = runTest {
        sink.lostReplies.addLast(Refusal("unavailable"))
        val first = issue("the job’s first talk")
        val again = pressedAgain(first, sameTalk = false)
        val issuer = issuer(rules(listOf(first, again), listOf(add("two more people"))))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(session, request()))
        val outcome = issuer.issue(session, request(picked = obj("""{"id":"TBT-GEN-002","title":"Hot works"}""")))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false, sameTalk = false), outcome)
        assertTrue(addInputs.isEmpty())
        // The first talk's people are told of the first talk.
        assertEquals(ids(first), rowsWritten.map { it["id"] })
    }

    /** People picked since are added by a save whose reply was lost too: said, and told once. */
    @Test fun peopleAddedByARetryRunTwiceAreToldOnce() = runTest {
        sink.docs[path] = storedIssue()
        sink.lostReplies.addLast(null)
        val added = add("two more people")
        storedBefore(2, storedIssue(people = "\"old-ann\",\"U-1\",\"U-2\",\"U-4\""))
        // The second run names everybody on the stored talk, the person just added too, and nobody is missing any more.
        val first = issue("a retry with other people")
        val named = JsonObject(first + ("notices" to JsonArray(first["notices"]!!.jsonArray + obj("""{"id":"ADDED-ID","userId":"U-4"}"""))))
        val outcome = issuer(rules(listOf(first, pressedAgain(named)), listOf(added))).issue(session, request())
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = true), outcome)
        assertEquals(listOf("U-2", "U-4"), rowsWritten.map { it["userId"]!!.jsonPrimitive.content }.sorted())
        assertEquals(ids(named), rowsWritten.map { it["id"] })
        assertEquals("nobody is left to add", 1, addInputs.size)
    }

    /** Somebody more is picked after people were added by a save that never answered: one notice each, though named twice. */
    @Test fun oneNoticeEachWhenBothAnswersNameThem() = runTest {
        sink.docs[path] = storedIssue()
        sink.lostReplies.addLast(Refusal("unavailable"))
        val added = add("two more people")
        storedBefore(2, storedIssue(people = "\"old-ann\",\"U-1\",\"U-2\",\"U-4\""))
        val first = issue("a retry with other people")
        val named = JsonObject(first + ("notices" to JsonArray(first["notices"]!!.jsonArray + obj("""{"id":"OTHER-ID","userId":"U-4"}"""))))
        val more = JsonObject(added + mapOf(
            "addedUserIds" to JsonArray(listOf(JsonPrimitive("U-5"))),
            "notices" to JsonArray(listOf(obj("""{"id":"N-5","userId":"U-5"}""")) + added["notices"]!!.jsonArray),
        ))
        val issuer = issuer(rules(listOf(first, named), listOf(added, more)))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(session, request()))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = true), issuer.issue(session, request(people = listOf("U-1", "U-2", "U-5"))))
        assertEquals(listOf(null, listOf("U-2", "U-4")), earlierTries())
        assertEquals((ids(first) + ids(more)).toSet(), rowsWritten.map { it["id"] }.toSet())
        assertEquals(rowsWritten.size, rowsWritten.map { it["userId"] }.distinct().size)
    }

    /** "Not sent" is only said when nothing may be stored: a refusal that follows a lost reply does not settle it. */
    @Test fun aRefusalAfterALostReplyIsStillNotConfirmed() = runTest {
        sink.transactionErrors.addLast(Refusal("unavailable"))
        sink.transactionErrors.addLast(Refusal("permission-denied"))
        val issuer = issuer(rules(listOf(issue("the job’s first talk"))))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(session, request()))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(session, request()))
    }

    /** The connection went before anything was handed over: that is known, and said. */
    @Test fun noConnectionBeforeTheSaveIsOffline() = runTest {
        sink.beforeTransaction = { throw Refusal("unavailable") }
        assertEquals(ToolboxIssueOutcome.Offline("You need a connection."), issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request()))
        sink.beforeTransaction = { throw Refusal("internal") }
        val outcome = issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request())
        assertTrue(outcome.toString(), outcome is ToolboxIssueOutcome.Failed)
    }

    /** A late notice a manager may neither read nor write over may be stored already: it is not called "not notified". */
    @Test fun aLateNoticeTheSenderMayNotReadIsNotCountedAsUntold() = runTest {
        sink.docs[path] = storedIssue()
        noticeReport = { NoticeReport(notWritten = 1, unreadable = 1) }
        val again = issuer(rules(listOf(pressedAgain()))).issue(session, request(people = listOf("U-1")))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false), again)
        assertEquals(1, rowsWritten.size)
        // The first time, a refusal is a person who was not told.
        sink.docs.clear()
        assertEquals(ToolboxIssueOutcome.Saved(issueId, notTold = 2), issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request()))
        // A late one that simply failed is not told either.
        noticeReport = { NoticeReport(notWritten = 1) }
        sink.docs[path] = storedIssue()
        val failed = issuer(rules(listOf(pressedAgain()))).issue(session, request(people = listOf("U-1")))
        assertEquals(ToolboxIssueOutcome.AlreadySent(issueId, addedNow = false, notTold = 1), failed)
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
        // On a talk still scheduled the page says so, should somebody not be told.
        scheduledIds = listOf("issue-1")
        sink.docs[path] = obj("""{"issues":[{"id":"ISSUE-1"}]}""")
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1", scheduled = true), issuer(rules(added = listOf(expected))).addPeople(session, addRequest()))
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

    // MARK: A RAMS to be signed (P710)

    private val ramsInputs = mutableListOf<JsonObject>()
    private fun sign(name: String) = answer("ramsSignatureWrite", name)

    /** The job of the contract's samples: a RAMS that was sent (`rams-1`, `issue-1`) and two that were not. */
    private val ramsJob = samples("ramsSignatureWrite").first()["args"]!!.jsonArray[0].jsonObject["stored"]!!.jsonObject

    private fun ramsRules(vararg answers: JsonObject): Map<String, (JsonArray) -> JsonElement> {
        val next = ArrayDeque(answers.toList())
        return rules() + mapOf<String, (JsonArray) -> JsonElement>(
            "ramsSignatureRequest" to { a ->
                a[0].jsonArray.firstOrNull { it.jsonObject["ramsDocumentId"]?.jsonPrimitive?.content?.lowercase() == a[1].jsonPrimitive.content.lowercase() } ?: JsonNull
            },
            "ramsSignatureWrite" to { a -> ramsInputs += a[0].jsonObject; if (next.size > 1) next.removeFirst() else next.first() },
        )
    }

    private fun signRequest(ramsId: String = "rams-2", people: List<String> = listOf("u-ann", "u-bob")) = RamsSignatureRequest(job, "issue-9", ramsId, people, roster)

    /** The stored job once the first request of `rams-2` is on it. */
    private val ramsSent = JsonObject(ramsJob + sign("the first request")["update"]!!.jsonObject)

    /** 1.188.0, point 69: they are told in the rulebook's words, never the sender (`u-ann`), and only once the server has it. */
    @Test fun aRamsGoesOutToBeSignedAndItsPeopleAreTold() = runTest {
        sink.docs[path] = ramsJob
        assertEquals(ToolboxIssueOutcome.Saved("issue-9"), issuer(ramsRules(sign("the first request"))).askToSign(session, signRequest()))
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(setOf("issues", "signatures", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        val issue = fields.rows("issues").first()
        assertEquals(listOf("RAMS-2", listOf("u-ann", "u-bob"), "TIMESTAMP(1797861900000)", "TIMESTAMP(1797861900000)"), listOf("ramsDocumentId", "recipientUserIds", "issuedAt", "weekCommencing").map { issue[it] })
        assertEquals(listOf("u1", "android"), listOf(fields["updatedBy"], fields["updatedFrom"]))
        val told = sign("the first request")["notices"]!!.jsonArray.single().jsonObject
        assertEquals("RAMS to sign" to "u-bob", told.text("title") to told.text("userId"))
        assertEquals(listOf(JsonObject(told + mapOf("organizationId" to JsonPrimitive("o1"), "actorUserId" to JsonPrimitive("u1")))), rowsWritten)
        val input = ramsInputs.single()
        assertEquals("no try before it", JsonNull, input["earlierTry"])
        assertEquals(listOf(ramsJob, JsonPrimitive("issue-9"), obj("""{"id":"rams-2"}"""), sender, JsonArray(roster)), listOf("stored", "issueId", "ramsDocument", "sender", "roster").map { input[it] })
        assertEquals(JsonArray(listOf("u-ann", "u-bob").map(::JsonPrimitive)), input["recipientUserIds"])
    }

    @Test fun morePeopleGoOnTheRequestARamsHas() = runTest {
        sink.docs[path] = ramsJob
        val issuer = issuer(ramsRules(sign("one more person, sent by somebody else"), sign("nobody new")))
        assertEquals(ToolboxIssueOutcome.Saved("issue-1"), issuer.askToSign(session, signRequest("rams-1", listOf("u-ann"))))
        assertEquals(ToolboxIssueOutcome.NobodyNew, issuer.askToSign(session, signRequest("rams-1", listOf("u-bob"))))
        assertEquals(1, sink.committedUpdates.size)
        assertEquals("only the one who is new", listOf("u-ann"), rowsWritten.map { it.text("userId") })
    }

    /** The answer never came, but the request is stored: the same press again says it is sent and writes nothing twice. */
    @Test fun aRamsWhoseReplyWasLostIsSentOnce() = runTest {
        sink.docs[path] = ramsJob
        sink.lostReplies.addLast(Refusal("unavailable"))
        storedBefore(2, ramsSent)
        val again = JsonObject(sign("nobody new") + ("notices" to sign("the first request")["notices"]!!))
        val issuer = issuer(ramsRules(sign("the first request"), again, sign("nobody new")))
        val first = now
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.askToSign(session, signRequest()))
        assertTrue("nobody is told of what may not be saved", rowsWritten.isEmpty())
        now += 60_000
        assertEquals(ToolboxIssueOutcome.Saved("issue-9"), issuer.askToSign(session, signRequest()))
        assertEquals(1, sink.committedUpdates.size)
        assertEquals("the first try's people are told now", listOf("u-bob"), rowsWritten.map { it.text("userId") })
        assertEquals(obj("""{"nowMs":$first,"addedUserIds":["u-ann","u-bob"]}"""), ramsInputs.last()["earlierTry"])
        assertEquals("a later press for the same people", ToolboxIssueOutcome.NobodyNew, issuer.askToSign(session, signRequest()))
    }

    /** The request of a RAMS may be on the job's older document only: people are added to that one, never to a second request. */
    @Test fun theCopyThatHoldsTheRequestIsAskedFirst() = runTest {
        sink.docs[path] = JsonObject(ramsJob - "issues" - "signatures")
        sink.docs[olderPath] = ramsJob
        assertEquals(ToolboxIssueOutcome.Saved("issue-1"), issuer(ramsRules(sign("one more person on"))).askToSign(session, signRequest("rams-1", listOf("u-ann"))))
        assertEquals(ramsJob, ramsInputs.single()["stored"])
        assertEquals(olderPath, sink.committedUpdates.single().first)
    }

    @Test fun aRamsThatIsGoneOrHasNobodyIsRefusedInTheRulebooksWords() = runTest {
        sink.docs[path] = ramsJob
        assertEquals(ToolboxIssueOutcome.Refused("This was deleted on another device."), issuer(ramsRules(sign("a RAMS that is not there"))).askToSign(session, signRequest("rams-7")))
        assertEquals("both copies are asked", 2, ramsInputs.size)
        assertEquals(ToolboxIssueOutcome.Refused("Select at least one recipient."), issuer(ramsRules(sign("nobody chosen"))).askToSign(session, signRequest(people = emptyList())))
        assertEquals(ToolboxIssueOutcome.RulesUnavailable, issuer(ramsRules(sign("nobody chosen")) - "ramsSignatureWrite").askToSign(session, signRequest()))
        online.value = false
        assertTrue(issuer(ramsRules(sign("the first request"))).askToSign(session, signRequest()) is ToolboxIssueOutcome.Offline)
        assertTrue(sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty())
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

    /** RULEBOOK §1 (1.198.0): the job's page is full, said in the rulebook's words. */
    @Test fun aFullPageTellsNobodyAndSaysWhy() = runTest {
        sink.transactionErrors.addLast(Refusal("invalid-argument", OVER_THE_LIMIT))
        assertEquals(ToolboxIssueOutcome.Refused("PAGE FULL"), issuer(rules(listOf(issue("the job’s first talk")))).issue(session, request()))
        assertTrue(rowsWritten.isEmpty() && sink.committedMerges.isEmpty())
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
