package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The More sheet's row details ([MainMenuDetailsBuilder]) against a fake engine whose `mainMenuRowDetails` answer is the
 * contract's "an admin: counts and words" sample (1.137.0, run through the real engine in `MainMenuRulesTest`): the words
 * are only the rulebook's, the inputs are the session's lists in the organisation's zone, nothing shows while a list
 * loads, and a missing answer is "Couldn't load the rules", never a guessed count.
 */
class MainMenuDetailsBuilderTest {
    private val adminAnswer = JsonObject(mapOf(
        "clients" to JsonPrimitive("2 on file"),
        "projects" to JsonPrimitive("1 in progress"),
        "small_works" to JsonPrimitive("1 open"),
        "operatives" to JsonPrimitive("1 team members"),
        "managers" to JsonPrimitive("3 active"),
        "qualifications" to JsonNull,
    ))

    private class Fake(private val details: JsonObject?, private val expiries: Boolean = true) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return when (function) {
                "assignedQualificationExpiries" -> if (expiries) RuleAnswer.Value(JsonArray(emptyList())) else RuleAnswer.NoAnswer("none")
                "mainMenuRowDetails" -> details?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("none")
                else -> RuleAnswer.NoAnswer("not expected: $function")
            }
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private fun row(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })
    private fun rows(vararg items: JsonObject) = Live.Rows(items.toList(), fromCache = false, failedSources = 0)

    private val viewer = JsonObject(mapOf("uid" to JsonPrimitive("a1"), "ids" to JsonArray(listOf(JsonPrimitive("a1")))))
    private val ready = ViewerState.Ready(ReadViewer(viewer, emptyList(), "a@example.com", enforcedReads = false, operativeOwnLeave = false))

    private fun inputs(
        clients: Live = rows(row("id" to "c1"), row("id" to "c2")),
        jobs: Live? = rows(row("id" to "P1", "collection" to "projects")),
        operatives: Live = rows(row("id" to "O1", "email" to " O1@Example.com ", "name" to "Oli")),
        managers: Live = rows(row("id" to "M1")),
        viewerState: ViewerState = ready,
    ) = MainMenuDetailsBuilder.Inputs(clients, jobs, operatives, managers, viewerState)

    private fun builder(engine: RulebookEngine) = MainMenuDetailsBuilder(engine, "America/New_York") { 1_797_843_600_000 }

    @Test fun theDetailsAreTheRulebooksWordsAndARowWithNoneHasNoDetail() = runTest {
        val details = builder(Fake(adminAnswer)).build(inputs())
        assertEquals(
            MenuDetails.Ready(mapOf(
                "clients" to "2 on file",
                "projects" to "1 in progress",
                "small_works" to "1 open",
                "operatives" to "1 team members",
                "managers" to "3 active",
            )),
            details,
        )
    }

    /** A job stored in both collections counts on both rows (iOS `MainMenuCatalog`: `projects + smallWorks`). */
    @Test fun aSmallWorkWhoseIdAProjectHasIsStillCounted() = runTest {
        val engine = Fake(adminAnswer)
        val project = row("id" to "P1", "collection" to "projects")
        val small = row("id" to "P1", "collection" to "smallWorks")
        builder(engine).build(inputs(jobs = Live.Rows(listOf(project), fromCache = false, failedSources = 0, twinSmallWorks = listOf(small))))
        val input = engine.asked.single { it.first == "mainMenuRowDetails" }.second[0].jsonObject
        assertEquals(listOf(project, small), input.getValue("jobs").jsonArray.toList())
    }

    @Test fun theRulesGetTheSessionsListsNowAndTheOrganisationsZone() = runTest {
        val engine = Fake(adminAnswer)
        builder(engine).build(inputs())
        val input = engine.asked.single { it.first == "mainMenuRowDetails" }.second[0].jsonObject
        assertEquals("America/New_York", input.getValue("timeZone").jsonPrimitive.content)
        assertEquals("2026-12-21T09:00:00Z", input.getValue("referenceIso").jsonPrimitive.content)
        assertEquals(2, input.getValue("clients").jsonArray.size)
        assertEquals("P1", input.getValue("jobs").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
        val people = input.getValue("people").jsonObject
        assertEquals("O1", people.getValue("operatives").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals("M1", people.getValue("managers").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals(viewer, input.getValue("viewer"))
        // iOS `Operative.rulebookQualificationRow`: the trimmed lower-case email, active unless stored otherwise.
        val qualification = input.getValue("qualifications").jsonArray.single().jsonObject
        assertEquals("o1@example.com", qualification.getValue("email").jsonPrimitive.content)
        assertEquals(JsonPrimitive(true), qualification.getValue("isActive"))
        assertEquals(JsonArray(emptyList()), qualification.getValue("expiries"))
    }

    @Test fun nothingShowsWhileAListOrTheViewerLoads() = runTest {
        val engine = Fake(adminAnswer)
        assertEquals(MenuDetails.Loading, builder(engine).build(inputs(jobs = null)))
        assertEquals(MenuDetails.Loading, builder(engine).build(inputs(viewerState = ViewerState.Loading)))
        assertTrue("nothing is asked on a guess", engine.asked.none { it.first == "mainMenuRowDetails" })
    }

    /** "0 on file" for clients the phone never read is a guess: a list that failed, or has nothing saved and no server answer, gives no detail. */
    @Test fun aListThatWasNotReadIsNotCounted() = runTest {
        val unread = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        val failed = unread.copy(failedSources = 1)
        suspend fun shown(inputs: MainMenuDetailsBuilder.Inputs) = (builder(Fake(JsonObject(adminAnswer + ("qualifications" to JsonPrimitive("1 expiring"))))).build(inputs) as MenuDetails.Ready).details.keys
        val all = setOf("clients", "projects", "small_works", "operatives", "managers", "qualifications")
        assertEquals(all - "clients", shown(inputs(clients = failed)))
        assertEquals(setOf("clients", "managers"), shown(inputs(jobs = unread, operatives = failed)))
        val projectsOnly = Live.Rows(listOf(row("id" to "P1", "collection" to "projects")), fromCache = true, failedSources = 1)
        assertEquals("the projects came, the small works did not", all - "small_works", shown(inputs(jobs = projectsOnly)))
        assertEquals("managers", all - "managers", shown(inputs(managers = unread)))
        assertEquals("the server says there are none", all, shown(inputs(clients = rows(), managers = rows())))
    }

    @Test fun noAnswerIsCouldntLoadTheRulesNeverACount() = runTest {
        assertEquals(MenuDetails.RulesUnavailable, builder(Fake(null)).build(inputs()))
        assertEquals(MenuDetails.RulesUnavailable, builder(Fake(adminAnswer, expiries = false)).build(inputs()))
        assertEquals(MenuDetails.RulesUnavailable, builder(Fake(adminAnswer)).build(inputs(clients = Live.RulesUnavailable)))
        assertEquals(MenuDetails.RulesUnavailable, builder(Fake(adminAnswer)).build(inputs(viewerState = ViewerState.RulesUnavailable)))
        val notText = JsonObject(adminAnswer + ("clients" to JsonPrimitive(2)))
        assertEquals(MenuDetails.RulesUnavailable, builder(Fake(notText)).build(inputs()))
    }
}
