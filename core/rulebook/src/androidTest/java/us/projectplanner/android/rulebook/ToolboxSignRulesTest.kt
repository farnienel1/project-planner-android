package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The toolbox talk signing wrappers (ToolboxSignRules.kt, rulebook 1.152.0 P360 and P472) answer from the real packed
 * rulebook exactly as the contract's own samples (`ruleCalls`).
 */
@RunWith(AndroidJUnit4::class)
class ToolboxSignRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonObject.words(name: String) = this[name]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.array(name: String) = this[name] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.texts(name: String) = array(name).map { it.jsonPrimitive.content }
    private fun JsonObject.objects(name: String) = array(name).map { it.jsonObject }

    private fun JsonObject.args() = getValue("args").jsonArray
    private fun JsonObject.number(name: String) = getValue(name).jsonPrimitive.long

    // MARK: What a person is asked to sign

    private fun JsonObject.rows(name: String) = objects(name).map {
        ToolboxSignerRow(
            it.words("issueId")!!, it.words("signatureId")!!, it.words("signatureUserId")!!, it.words("title")!!, it.words("reference")!!, it.words("trade")!!,
            it.words("whenText")!!, it.words("state")!!, it.words("stateText")!!, it.getValue("canSign").jsonPrimitive.boolean,
            it.number("signedCount").toInt(), it.number("recipientCount").toInt(),
        )
    }

    @Test fun everyToSignSampleAnswersAsTheContract() = runTest {
        samples("toolboxTalksToSign").forEach { sample ->
            val input = sample.input()
            val expected = sample.getValue("expected").jsonObject
            val answer = engine.toolboxTalksToSign(
                input.objects("issues"), input.objects("signatures"), input.objects("talks"), input.objects("libraryTalks"), input.objects("ramsDocuments"),
                input.texts("personIds"), input.words("weekDayKey"), input.number("nowMs"), input.words("timeZone")!!,
            )
            assertEquals(
                sample.name(),
                ToolboxSignerLists(
                    expected.objects("weeks").map { ToolboxSignerWeek(it.words("dayKey")!!, it.words("label")!!) }, expected.words("weekDayKey"),
                    expected.words("title")!!, expected.words("emptyTitle")!!, expected.words("emptyMessage")!!,
                    expected.rows("rows"), expected.rows("assigned"), expected.number("bannerCount").toInt(),
                ),
                answer,
            )
        }
    }

    /** Asked with only the person's own rows, as the page does for the other weeks, each week lists the same talks. */
    @Test fun eachWeekListsWhatTheRulebookListsForIt() = runTest {
        val input = samples("toolboxTalksToSign").first().input()
        suspend fun lists(week: String?) = engine.toolboxTalksToSign(
            input.objects("issues"), input.objects("signatures"), input.objects("talks"), input.objects("libraryTalks"), input.objects("ramsDocuments"),
            input.texts("personIds"), week, input.number("nowMs"), input.words("timeZone")!!,
        )!!
        val first = lists(null)
        val weeks = first.weeks.map { it.dayKey }
        assertTrue(weeks.size > 1)
        val own = first.assigned.map { it.issueId }
        val ownRows = first.assigned.map { it.signatureId }
        assertEquals(
            weeks.map { week -> lists(week).rows.map { it.issueId } },
            engine.toolboxTalksToSignInWeeks(
                input.objects("issues").filter { it.words("id") in own }, input.objects("signatures").filter { it.words("id") in ownRows },
                input.texts("personIds"), weeks, input.number("nowMs"), input.words("timeZone")!!,
            ),
        )
        assertEquals(emptyList<List<String>>(), engine.toolboxTalksToSignInWeeks(emptyList(), emptyList(), emptyList(), emptyList(), 0, "Europe/London"))
    }

    @Test fun everyOverdueTitleAndTradeSampleAnswersAsTheContract() = runTest {
        samples("toolboxIssueIsOverdue").forEach {
            val (issue, now, zone) = it.args()
            assertEquals(it.name(), listOf(it.getValue("expected").jsonPrimitive.boolean), engine.toolboxIssuesOverdue(listOf(issue.jsonObject), now.jsonPrimitive.long, zone.jsonPrimitive.content))
        }
        samples("toolboxIssueTitle").forEach {
            val input = it.input()
            assertEquals(
                it.name(), listOf(it.words("expected")),
                engine.toolboxIssueTitles(listOf(input.getValue("issue").jsonObject), input.objects("talks"), input.objects("libraryTalks"), input.objects("ramsDocuments")),
            )
        }
        val trades = samples("toolboxTalkTradeText")
        assertEquals(trades.map { it.words("expected") }, engine.toolboxTalkTradeTexts(trades.map { it.args()[0].jsonObject }))
        assertEquals("Overdue", engine.toolboxOverdueLabel())
    }

    @Test fun aBuiltInTalkIsFoundByItsIdAlone() = runTest {
        val none = JsonArray(emptyList())
        val picked = engine.toolboxTalkPicker(none, none, "", null)!!.groups.first().talks.first()
        val (talk, gone) = engine.toolboxLibraryTalks(listOf(picked.id, "not-a-talk"))!!
        assertEquals(picked.title, talk.value?.text("title"))
        assertEquals("the same small line as its row in the library", picked.detailText, engine.toolboxTalkDetailText(talk.value!!))
        assertEquals(null, gone.value)
    }

    // MARK: The reminder

    @Test fun everyReminderTitleSampleAnswersAsTheContract() = runTest {
        samples("toolboxReminderTalkTitle").forEach {
            val input = it.input()
            assertEquals(it.name(), it.words("expected"), engine.toolboxReminderTalkTitle(input.getValue("issue").jsonObject, input.objects("talks"), input.objects("ramsDocuments")))
        }
    }

    /** The samples name the sender by id alone; the app hands over the signed-in person's document. Both are one person. */
    @Test fun everyReminderSampleInThePhonesWordsAnswersAsTheContract() = runTest {
        val phone = samples("toolboxTalkReminder").filter { it.input().words("words") != "web" }
        assertTrue(phone.size >= 3)
        phone.forEach { sample ->
            val input = sample.input()
            val expected = sample.getValue("expected").jsonObject
            val answer = engine.toolboxTalkReminder(
                input.getValue("issue").jsonObject, input.objects("signatures"), input.words("talkTitle")!!,
                JsonObject(mapOf("id" to JsonPrimitive(input.words("sender")))), input.objects("roster"),
                input.words("jobId")!!, input.words("jobCollection")!!, input.getValue("nowMs").jsonPrimitive.long,
            )
            assertEquals(
                sample.name(),
                ToolboxReminder(
                    expected.texts("pendingUserIds"),
                    expected.objects("fieldWrites").map { ToolboxReminderField(it.texts("fieldPath"), it.getValue("value")) },
                    expected.objects("arrayRows"), expected.texts("timestampFields"), expected.objects("notices"),
                ),
                answer,
            )
        }
    }

    @Test fun theWordsOnATalkToSign() = runTest {
        assertEquals(ToolboxSignerCopy("Open to sign", "View signed", "Assigned to me", "Sign now"), engine.toolboxSignerCopy())
    }
}
