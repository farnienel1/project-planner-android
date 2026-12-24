package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Overtime times go in quarter hours, one left as it was passes (rulebook 1.167.0, RULEBOOK §25): every contract example
 * (`CrossPlatformContract.json` `ruleCalls`) of the ⚙'s start, preview, check and choice goes through its wrapper and gives
 * the contract's answer on the real rulebook.
 */
@RunWith(AndroidJUnit4::class)
class OvertimeQuarterHourRulesTest {
    private val engine get() = TestEngine.engine

    /** Runs [answer] on each example of [function], which has at least [atLeast]. */
    private fun everyExample(function: String, atLeast: Int, answer: suspend (JsonObject) -> JsonElement?) = runTest {
        val examples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
        assertEquals("$function has ${examples.size} examples", true, examples.size >= atLeast)
        for (c in examples) assertEquals(c["name"].toString(), CanonicalJson.write(c["expected"]), CanonicalJson.write(answer(c)))
    }

    private fun JsonObject.input() = getValue("input").jsonObject

    private fun JsonObject.arguments() = getValue("args").jsonArray

    @Test fun theCogOpensAtTheContractsTimes() = everyExample("overtimeCogStart", atLeast = 3) { c ->
        engine.overtimeCogStart(c.input().getValue("booking").jsonObject, c.input()["requestLine"] as? JsonObject)
    }

    @Test fun theCogsPreviewIsTheContracts() = everyExample("overtimeCogPreview", atLeast = 2) { c -> engine.overtimeCogPreview(c.input()) }

    @Test fun aSavedCogGivesTheContractsChoice() = everyExample("overtimeChoiceAfter", atLeast = 4) { c ->
        engine.overtimeChoiceAfter(c.arguments()[0], c.arguments()[1].jsonObject)
    }

    @Test fun aChangeIsRefusedInTheContractsWords() = everyExample("overtimeEditValidationError", atLeast = 5) { c ->
        val answer = engine.overtimeEditValidationError(c.arguments()[0].jsonObject, (c.arguments()[1] as JsonArray).map { it.jsonObject })!!
        answer.value?.let(::JsonPrimitive) ?: JsonNull
    }
}
