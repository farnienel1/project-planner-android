package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The More sheet's row details wrappers (MainMenuRules.kt, RULEBOOK §35, 1.137.0, P381) answer from the real packed
 * rulebook, through the input the app builds ([MainMenuDetailsInput]), with the contract's own samples
 * (`ruleCalls` "mainMenuRowDetails"). iOS twin: `MainMenuCatalog.subtitle` / `toolBadge`.
 */
@RunWith(AndroidJUnit4::class)
class MainMenuRulesTest {
    private val engine get() = TestEngine.engine

    private fun sample(name: String): JsonObject = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .single { it["function"]?.jsonPrimitive?.content == "mainMenuRowDetails" && it["name"]?.jsonPrimitive?.content == name }

    private fun inputOf(sample: JsonObject): MainMenuDetailsInput {
        val input = sample.getValue("input").jsonObject
        fun list(element: JsonElement?) = (element as? JsonArray)?.map { it.jsonObject }.orEmpty()
        val people = input["people"] as? JsonObject
        return MainMenuDetailsInput(
            clients = list(input["clients"]),
            jobs = list(input["jobs"]),
            operatives = list(people?.get("operatives")),
            managers = list(people?.get("managers")),
            qualifications = list(input["qualifications"]),
            viewer = input["viewer"] as? JsonObject,
            referenceIso = input.getValue("referenceIso").jsonPrimitive.content,
            timeZone = input.getValue("timeZone").jsonPrimitive.content,
        )
    }

    @Test fun theRowIdsAreTheRulebooks() = runTest {
        assertEquals(listOf("clients", "projects", "small_works", "operatives", "managers", "qualifications"), engine.mainMenuDetailRowIds())
    }

    @Test fun anAdminGetsTheIphonesCountsAndWords() = runTest {
        assertEquals(
            mapOf(
                "clients" to "2 on file",
                "projects" to "1 in progress",
                "small_works" to "1 open",
                "operatives" to "1 team members",
                "managers" to "3 active",
                "qualifications" to "1 expiring",
            ),
            engine.mainMenuRowDetails(inputOf(sample("an admin: counts and words"))),
        )
    }

    @Test fun nothingLoadedShowsNoughtsAndNoQualificationDetail() = runTest {
        val details = engine.mainMenuRowDetails(inputOf(sample("no viewer, nothing loaded")))
        assertEquals(
            mapOf(
                "clients" to "0 on file",
                "projects" to "0 in progress",
                "small_works" to "0 open",
                "operatives" to "0 team members",
                "managers" to "0 active",
            ),
            details,
        )
    }
}
