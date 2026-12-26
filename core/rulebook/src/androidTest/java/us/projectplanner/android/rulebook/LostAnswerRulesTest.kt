package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The wrappers of LostAnswerRules.kt against the real packed rulebook: the contract's samples, and the four sentences. */
@RunWith(AndroidJUnit4::class)
class LostAnswerRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
            .also { assertTrue("$function has samples", it.size >= 6) }

    private fun JsonObject.word(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.content == "true"

    @Test fun whatTheServersCopyMeansIsTheContracts() = runTest {
        for (c in ruleCalls("newRecordSaveOutcome")) {
            val input = c.getValue("input").jsonObject
            val read = input.getValue("read").jsonObject
            val copy = ServerCopy(ServerCopyState.entries.first { it.code == read.word("state") }, read["fields"] as? JsonObject, read.flag("unsent"))
            assertEquals(c.word("name"), c.word("expected"), engine.newRecordSaveOutcome(input.getValue("sent").jsonObject, copy)?.code)
        }
    }

    /** The days go over as Kotlin holds them (2.0): the same number to the rulebook as the stored 2. */
    @Test fun aWholeNumberOfDaysIsTheSameNumber() = runTest {
        val sent = JsonObject(mapOf("days" to JsonPrimitive(2.0)))
        val stored = ServerCopy(ServerCopyState.FOUND, JsonObject(mapOf("days" to JsonPrimitive(2L))))
        assertEquals(NewRecordOutcome.SAVED, engine.newRecordSaveOutcome(sent, stored))
    }

    @Test fun whatTheLeaveFormSaysIsTheContracts() = runTest {
        for (c in ruleCalls("annualLeaveAdjustmentSaveMessage")) {
            val input = c.getValue("input").jsonObject
            val outcome = NewRecordOutcome.entries.first { it.code == input.word("outcome") }
            val expected = c.getValue("expected").takeUnless { it == JsonNull }?.jsonPrimitive?.content
            assertEquals(c.word("name"), Answered(expected), engine.annualLeaveAdjustmentSaveMessage(outcome, input["storedDays"], input.flag("kept"), input.flag("typedSince")))
        }
    }

    @Test fun theReportsWordsAreTheRulebooks() = runTest {
        assertEquals("The report could not be made.", engine.claimReportNotSavedMessage())
        assertEquals(
            "It is not known yet whether this report was saved. Check your connection, then generate it again: the same report is never saved twice.",
            engine.claimReportUnknownMessage(),
        )
        assertEquals("The report could not be sent. Try again.", engine.fileReportNotSentMessage())
        assertEquals("It is not known whether your report was sent. You can send it again: the same report is never made twice.", engine.fileReportUnknownMessage())
    }
}
