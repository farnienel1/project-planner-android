package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The toolbox talk issuing wrappers (ToolboxIssueRules.kt, rulebook 1.162.0 P470 and the scheduled talks of 1.152.0
 * P360) answer from the real packed rulebook exactly as the contract's own samples (`ruleCalls`). The picker's and the
 * talk reader's samples pass their own small `library`, which the app never does (the built-in talks are inside the
 * script), so those two are read against the engine's own answer without one.
 */
@RunWith(AndroidJUnit4::class)
class ToolboxIssueRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonObject.args() = getValue("args").jsonArray
    private fun JsonObject.expected() = getValue("expected").jsonObject
    private fun JsonObject.words(name: String) = this[name]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.array(name: String) = this[name] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.texts(name: String) = array(name).map { it.jsonPrimitive.content }
    private fun JsonObject.objects(name: String) = array(name).map { it.jsonObject }

    // MARK: The writes

    private fun assertWrite(sample: JsonObject, answer: ToolboxTalkWrite?) {
        val expected = sample.expected()
        assertNotNull(sample.name(), answer)
        assertEquals(sample.name(), expected, answer!!.plan)
        assertEquals(sample.name(), expected.words("action"), answer.action)
        assertEquals(sample.name(), expected.getValue("withWriteMetadata").jsonPrimitive.boolean, answer.withWriteMetadata)
        assertEquals(sample.name(), expected.words("refusal"), answer.refusal)
        assertEquals(sample.name(), expected.words("message"), answer.message)
        assertEquals(sample.name(), expected.objects("notices"), answer.notices)
        assertEquals(sample.name(), expected["sameTalk"]?.jsonPrimitive?.boolean, answer.sameTalk)
        assertEquals(sample.name(), expected["notOnIssueUserIds"]?.let { expected.texts("notOnIssueUserIds") }, answer.notOnIssueUserIds)
        assertEquals(sample.name(), expected["addedUserIds"]?.let { expected.texts("addedUserIds") }, answer.addedUserIds)
    }

    @Test fun everyIssueSampleAnswersAsTheContract() = runTest {
        samples("toolboxTalkIssueWrite").forEach { assertWrite(it, engine.toolboxTalkIssueWrite(it.input())) }
    }

    /** The same issue id with other people picked: nothing is written, and only the people on the stored talk are told. */
    @Test fun aRetryWithOtherPeopleTellsOnlyTheStoredOnes() = runTest {
        val sample = samples("toolboxTalkIssueWrite").single { it.name().startsWith("a retry with other people") }
        val answer = engine.toolboxTalkIssueWrite(sample.input())
        assertEquals(ToolboxWriteAction.NONE, answer?.action)
        assertEquals(null, answer?.message)
        assertEquals(listOf("U-2"), answer?.notices?.map { it.text("userId") })
    }

    @Test fun everyAddPeopleSampleAnswersAsTheContract() = runTest {
        samples("toolboxTalkAddRecipientsWrite").forEach { assertWrite(it, engine.toolboxTalkAddRecipientsWrite(it.input())) }
    }

    /**
     * A lost answer (`earlierTry`, 1.166.0): found stored, the people the first try added are told under the ids they had
     * then; without it nobody is. (The contract's two samples add only the sender, who is never told.)
     */
    @Test fun aTryAgainAfterALostAnswerTellsUnderTheFirstIds() = runTest {
        val input = samples("toolboxTalkAddRecipientsWrite").single { it.name().startsWith("two more people") }.input()
        val first = engine.toolboxTalkAddRecipientsWrite(input)!!
        assertEquals(listOf("U-2", "U-4"), first.addedUserIds)
        assertTrue(first.notices.isNotEmpty())
        val nowMs = input.getValue("nowMs").jsonPrimitive.long
        val stored = JsonObject(input.getValue("stored").jsonObject + first.plan.getValue("update").jsonObject)
        val again = JsonObject(input + mapOf("stored" to stored, "nowMs" to JsonPrimitive(nowMs + 60_000)))
        val earlier = JsonObject(mapOf("nowMs" to JsonPrimitive(nowMs), "addedUserIds" to JsonArray(first.addedUserIds!!.map(::JsonPrimitive))))
        val answer = engine.toolboxTalkAddRecipientsWrite(JsonObject(again + ("earlierTry" to earlier)))!!
        assertEquals(ToolboxWriteAction.NONE, answer.action)
        assertEquals(first.notices, answer.notices)
        assertEquals(emptyList<String>(), answer.addedUserIds)
        assertEquals(emptyList<JsonObject>(), engine.toolboxTalkAddRecipientsWrite(again)!!.notices)
        // Never stored after all: added now, under the first try's ids.
        val late = engine.toolboxTalkAddRecipientsWrite(JsonObject(input + mapOf("nowMs" to JsonPrimitive(nowMs + 60_000), "earlierTry" to earlier)))!!
        assertEquals(first.notices, late.notices)
        assertEquals(first.addedUserIds, late.addedUserIds)
    }

    // MARK: A RAMS to be signed (1.184.0, P710)

    /** 1.188.0, point 69: whoever is newly asked is told, as for a talk; never the sender, nobody twice. */
    @Test fun everyRamsWriteSampleAnswersAsTheContractAndTellsThoseNewlyAsked() = runTest {
        val told = samples("ramsSignatureWrite").flatMap { sample ->
            val answer = engine.ramsSignatureWrite(sample.args()[0].jsonObject)
            assertWrite(sample, answer)
            answer!!.notices.map { it.text("title") to it.text("userId") }
        }
        assertEquals(listOf("RAMS to sign" to "u-bob", "RAMS to sign" to "u-ann"), told)
    }

    @Test fun theRequestOfARamsIsTheContracts() = runTest {
        samples("ramsSignatureRequest").forEach { sample ->
            val (issues, id) = sample.args()
            assertEquals(sample.name(), Maybe(sample["expected"] as? JsonObject), engine.ramsSignatureRequest(issues.jsonArray.map { it.jsonObject }, id.jsonPrimitive.content))
        }
    }

    @Test fun theWordsOfARamsToBeSignedArePacked() = runTest {
        val copy = engine.ramsSignatureCopy()!!
        assertEquals(listOf("Send for signatures", "Send RAMS for signatures"), listOf(copy.button, copy.heading))
        assertTrue(copy.intro, copy.intro.startsWith("Choose everyone who must sign this RAMS."))
    }

    // MARK: The people

    @Test fun everyPeopleSampleAnswersAsTheContract() = runTest {
        samples("toolboxTalkRecipientChoices").forEach { sample ->
            assertPeople(sample, sample.input()) { sources, job, sent, search, trade -> engine.toolboxTalkRecipientChoices(sources, job, sent, search, trade) }
        }
    }

    /** P710 (1.184.0): "Live" is among the chips, and `bookedText` is said when nobody booked can sign. */
    @Test fun everySampleOfWhoSignsARamsAnswersAsTheContract() = runTest {
        samples("ramsRecipientChoices").forEach { sample ->
            assertPeople(sample, sample.args()[0].jsonObject) { sources, job, sent, search, trade -> engine.ramsRecipientChoices(sources, job, sent, search, trade) }
        }
    }

    private suspend fun assertPeople(
        sample: JsonObject,
        input: JsonObject,
        ask: suspend (ToolboxPeopleSources, String, List<String>, String, String?) -> ToolboxRecipientChoices?,
    ) {
        val expected = sample.expected()
        val answer = ask(
            ToolboxPeopleSources(input.array("users"), input.array("operatives"), input.array("managers"), input.array("bookings"), input.array("managerSiteBookings")),
            input.words("jobId").orEmpty(),
            input.texts("alreadySentUserIds"),
            input.words("search").orEmpty(),
            input.words("trade"),
        )
        val wanted = ToolboxRecipientChoices(
            trades = expected.texts("trades"),
            groups = expected.objects("groups").map { group ->
                ToolboxPeopleGroup(group.words("trade")!!, group.objects("people").map { person ->
                    ToolboxPerson(person.words("userId")!!, person.words("name")!!, person.words("trade")!!, person.getValue("live").jsonPrimitive.boolean)
                })
            },
            eligibleUserIds = expected.texts("eligibleUserIds"),
            emptyText = expected.words("emptyText")!!,
            bookedText = expected.words("bookedText"),
        )
        assertEquals(sample.name(), wanted, answer)
    }

    @Test fun everySelectedTextSampleAnswersAsTheContract() = runTest {
        samples("toolboxRecipientsSelectedText").forEach {
            assertEquals(it.name(), it["expected"]?.jsonPrimitive?.content, engine.toolboxRecipientsSelectedText(it.getValue("input").jsonPrimitive.int))
        }
    }

    // MARK: When

    @Test fun everyScheduleSampleAnswersAsTheContract() = runTest {
        samples("toolboxScheduleDefaults").forEach {
            val expected = it.expected()
            assertEquals(
                it.name(), ToolboxScheduleChoice(expected.words("dayKey")!!, expected.words("time")!!),
                engine.toolboxScheduleDefaults(it.args()[0].jsonPrimitive.long, it.args()[1].jsonPrimitive.content),
            )
        }
        samples("toolboxScheduleTime").forEach {
            val input = it.input()
            val expected = it.expected()
            assertEquals(
                it.name(),
                ToolboxScheduleTime(
                    publishAtMs = expected.getValue("publishAtMs").jsonPrimitive.longOrNull,
                    isPast = expected.getValue("isPast").jsonPrimitive.boolean,
                    buttonText = expected.words("buttonText")!!,
                    goesLiveText = expected.words("goesLiveText")!!,
                ),
                engine.toolboxScheduleTime(
                    ToolboxScheduleChoice(input.words("dayKey").orEmpty(), input.words("time").orEmpty()),
                    input.getValue("nowMs").jsonPrimitive.long, input.words("timeZone")!!,
                ),
            )
        }
    }

    @Test fun scheduledTalksAnswerAsTheContract() = runTest {
        samples("toolboxScheduledTalks").forEach { sample ->
            val input = sample.input()
            val expected = sample.expected()
            // The sample passes its own `libraryTalks`, for titles only; the job's talks and the library's are one list here.
            val answer = engine.toolboxScheduledTalks(
                input.objects("issues"), input.objects("talks") + input.objects("libraryTalks"), input.objects("ramsDocuments"),
                input.getValue("nowMs").jsonPrimitive.long, input.words("timeZone")!!,
            )
            assertEquals(sample.name(), expected.words("title"), answer?.title)
            assertEquals(sample.name(), expected.words("emptyText"), answer?.emptyText)
            assertEquals(sample.name(), expected.objects("rows").map { it.words("issueId") to it.words("whenText") }, answer?.rows?.map { it.issueId to it.whenText })
            assertEquals(sample.name(), expected.objects("rows").map { it.words("recipientsText") }, answer?.rows?.map { it.recipientsText })
        }
    }

    // MARK: The counts

    @Test fun theCountsAnswerAsTheContract() = runTest {
        val all = samples("healthSafetyHubStats")
        assertTrue(all.size >= 2)
        all.forEach { sample ->
            val input = sample.args().single().jsonObject
            fun list(name: String) = if (input[name] is JsonArray) input.objects(name) else emptyList()
            fun count(name: String) = sample.expected().getValue(name).jsonPrimitive.int
            assertEquals(
                sample.name(),
                HealthSafetyHubStats(count("talksIssued"), count("scheduledTalks"), count("ramsDocuments"), count("signatureCount"), count("signedCount"), count("awaitingSignatures")),
                engine.healthSafetyHubStats(list("issues"), list("signatures"), list("ramsDocuments"), list("roster"), input.getValue("nowMs").jsonPrimitive.long),
            )
        }
    }

    /** Every unsigned row on the job, and none on a job without any (iOS `pendingSignatureCount`). */
    @Test fun awaitingCountsEveryUnsignedRowOnTheJob() = runTest {
        fun row(issue: String, user: String, status: String) = objOf("""{"id":"$issue-$user","issueId":"$issue","userId":"$user","status":"$status"}""")
        val issues = listOf("I1", "I2", "I9").map { objOf("""{"id":"$it","talkId":"T1","status":"awaiting"}""") }
        val rows = listOf(row("I1", "u1", "signed"), row("I1", "u2", "pending"), row("I1", "u3", "signed"), row("I2", "u1", "pending"), row("I9", "u4", "signed"))
        assertEquals(
            HealthSafetyHubStats(talksIssued = 3, signatureCount = 5, signedCount = 3, awaitingSignatures = 2),
            engine.healthSafetyHubStats(issues, rows, emptyList(), emptyList(), 1_798_104_600_000),
        )
        assertEquals(HealthSafetyHubStats(), engine.healthSafetyHubStats(emptyList(), emptyList(), emptyList(), emptyList(), 1_798_104_600_000))
    }

    // MARK: The library

    @Test fun thePlatformsTalksAnswerAsTheContract() = runTest {
        samples("toolboxPlatformLibraryTalks").forEach { assertEquals(it.name(), it["expected"], engine.toolboxPlatformLibraryTalks(it.input())) }
        assertEquals(listOf("toolboxTalkLibrary", "toolboxLibrary", "healthSafetyLibrary"), engine.toolboxPlatformLibraryDocIds())
    }

    private val none = JsonArray(emptyList())
    private val uploaded = JsonArray(listOf(objOf("""{"id":"up-1","title":"Hot works","category":"General","isGeneral":true,"source":"uploaded"}""")))

    /** RULEBOOK §39: 568 built-in talks, and the job's own upload with them. */
    @Test fun thePickerHoldsTheBuiltInTalksAndTheJobsOwn() = runTest {
        val builtIn = engine.toolboxTalkPicker(none, none, "", null)!!
        assertEquals("568 talks", builtIn.countText)
        assertEquals(listOf("All", "General"), builtIn.trades.take(2))
        assertEquals(568, builtIn.groups.sumOf { it.talks.size })
        assertEquals("Search toolbox talks", builtIn.searchPlaceholder)
        val withUpload = engine.toolboxTalkPicker(none, uploaded, "hot works", "General")!!
        assertTrue(withUpload.groups.flatMap { it.talks }.any { it.id == "up-1" && it.title == "Hot works" })
        val nothing = engine.toolboxTalkPicker(none, none, "no talk is called this", null)!!
        assertEquals(emptyList<ToolboxPickerGroup>(), nothing.groups)
        assertEquals("No talks match this search.", nothing.emptyText)
    }

    @Test fun thePickerReadsTheEnginesOwnAnswer() = runTest {
        val input = objOf("""{"platformTalks":[],"storedTalks":[],"search":"ladder","trade":null}""")
        val raw = engine.call("toolboxTalkPicker", JsonArray(listOf(input))).valueOrNull()!!.jsonObject
        val read = engine.toolboxTalkPicker(none, none, "ladder", null)!!
        assertTrue(read.groups.isNotEmpty())
        assertEquals(raw.objects("groups").map { it.words("category") }, read.groups.map { it.category })
        assertEquals(
            raw.objects("groups").flatMap { it.objects("talks") }.map { listOf(it.words("id"), it.words("reference"), it.words("title"), it.words("detailText")) },
            read.groups.flatMap { it.talks }.map { listOf(it.id, it.reference, it.title, it.detailText) },
        )
    }

    /** What a Library row says besides its title comes from the same talks the picker lists, one for one. */
    @Test fun theJobsTalksAreTheOnesThePickerLists() = runTest {
        val rows = engine.toolboxTalksForJob(none, uploaded)!!
        val listed = engine.toolboxTalkPicker(none, uploaded, "", null)!!.groups.flatMap { it.talks }.map { it.id }
        assertEquals(listed.sorted(), rows.map { it.words("id").orEmpty() }.sorted())
        assertEquals("every id once", rows.size, rows.map { it.words("id") }.toSet().size)
        val own = rows.single { it.words("id") == "up-1" }
        assertEquals("uploaded", own.words("source"))
        val builtIn = rows - own
        assertTrue(builtIn.none { it.words("source") == "uploaded" })
        assertTrue(rows.all { it.words("status") in setOf("draft", "approved") })
        assertTrue(builtIn.all { !it.words("purpose").isNullOrBlank() })
        val trades = engine.toolboxTalkTradeTexts(rows)!!
        assertEquals(rows.size, trades.size)
        assertTrue(trades.all { it.isNotBlank() })
    }

    @Test fun aTalkIsFoundByItsIdInAnyCase() = runTest {
        val id = engine.toolboxTalkPicker(none, none, "", null)!!.groups.first().talks.first().id
        val talk = engine.toolboxTalkById(none, none, id.lowercase())?.value
        assertEquals(id, talk?.text("id"))
        assertTrue(talk?.text("purpose").orEmpty().isNotEmpty())
        assertEquals(Maybe(null), engine.toolboxTalkById(none, none, "no such talk"))
        assertEquals("Hot works", engine.toolboxTalkById(none, uploaded, "UP-1")?.value?.text("title"))
    }

    // MARK: Words

    @Test fun theScreensWordsAreTheRulebooks() = runTest {
        assertEquals(
            ToolboxIssueCopy(
                issueTitle = "Issue toolbox talk",
                scheduleTitle = "Schedule toolbox talk",
                issueNow = "Issue now",
                scheduleTalk = "Schedule talk",
                addTitle = "Send to further operatives",
                addHeading = "People who have not received this talk yet",
                addRecipients = "Add recipients",
                signAsIssuer = "Sign as issuer",
                searchPeople = "Search people or trade",
                selectAll = "Select all",
                clearGroup = "Clear",
                liveChip = "Live",
            ),
            engine.toolboxIssueCopy(),
        )
    }

    /** What a repeated press came to (1.166.0): the sentences the page shows, as packed. */
    @Test fun whatAPressCameToIsWordedByTheRulebook() = runTest {
        val copy = engine.toolboxIssueOutcomeCopy()!!
        val packed = (engine.constant("TOOLBOX_ISSUE_COPY") as RuleAnswer.Value).json as JsonObject
        assertEquals(
            listOf("alreadySent", "alreadySentAdded", "alreadyScheduled", "alreadyScheduledAdded", "nobodyNew", "otherTalkSent", "notConfirmed").map { packed.text(it) },
            listOf(copy.alreadySent, copy.alreadySentAdded, copy.alreadyScheduled, copy.alreadyScheduledAdded, copy.nobodyNew, copy.otherTalkSent, copy.notConfirmed),
        )
        assertEquals("Everyone you picked already has this talk, so nothing was sent.", copy.nobodyNew)
        val samples = samples("toolboxTalkNotNotifiedText")
        assertTrue(samples.size >= 3)
        for (sample in samples) {
            val args = sample["args"] as? JsonArray ?: JsonArray(listOf(sample.getValue("input")))
            fun said(key: String) = (args.getOrNull(1) as? JsonObject)?.get(key)?.jsonPrimitive?.boolean ?: false
            assertEquals(sample.name(), listOf(sample.getValue("expected").jsonPrimitive.content), engine.toolboxTalkNotNotifiedTexts(listOf(args[0].jsonPrimitive.int), said("scheduled"), said("rams")))
        }
        assertTrue("a RAMS is among them (1.191.0)", samples.any { "RAMS" in it.getValue("expected").jsonPrimitive.content })
    }

    /** Issuing is on no offline list, so it is online only (RULEBOOK §2), as every action the rulebook does not name. */
    @Test fun issuingIsOnlineOnly() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("health_safety.issue_toolbox_talk"))
    }
}
