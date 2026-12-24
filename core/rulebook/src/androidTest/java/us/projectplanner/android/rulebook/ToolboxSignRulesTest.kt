package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
}
