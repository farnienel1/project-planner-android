package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `timesheetSelfApproved` takes the sheet and `{ selfSigned }`, and its answer is read as given. The answers here are the rule's
 * own for these sheets (its source, run in Node); the packed rulebook's are in `TimesheetSignRulesTest`.
 */
class TimesheetSelfApprovedArgsTest {
    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val sheet = json(
        """{"operativeSignedAtMs":1797530400000,"operativeSignedByName":"Sam Lee","managerSignedAt":{"_seconds":1797444000,"_nanoseconds":0},
            "managerSignedByName":"Pat Lee","managerSignedByUserId":"M-1","managerSignatureImageBase64":"c2ln","managerNote":"Two sites"}""",
    )

    @Test fun theSheetAndWhoSignsAreSentAndTheSheetComesBack() = runTest {
        val approved = json(
            """{"operativeSignedAtMs":1797530400000,"operativeSignedByName":"Sam Lee","managerSignedAt":null,"managerSignedByName":null,
                "managerSignedByUserId":null,"managerSignatureImageBase64":null,"managerNote":"Two sites"}""",
        )
        for (selfSigned in listOf(true, false)) {
            val answer = if (selfSigned) approved else sheet
            val engine = Recording(answer)
            assertEquals(answer, engine.timesheetSelfApproved(sheet, selfSigned))
            assertEquals(listOf("timesheetSelfApproved" to JsonArray(listOf(sheet, json("""{"selfSigned":$selfSigned}""")))), engine.asked)
        }
    }

    @Test fun anythingElseIsNoAnswer() = runTest {
        for (answer in listOf(null, JsonNull, JsonPrimitive(true), JsonArray(emptyList()))) {
            assertNull(Recording(answer).timesheetSelfApproved(sheet, selfSigned = true))
        }
    }
}
