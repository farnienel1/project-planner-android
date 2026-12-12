package us.projectplanner.android.ui.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.tabs.TabBarOrder

/**
 * The tabs and More rows a person gets ([menuStateFor]) against a fake engine: the pages are only ever the rulebook's
 * `navigationPages` answer (here the 1.122.2 answers for a manager and an operative, run with node), "Edit main menu
 * bar" follows the session's `permissionLevelOf` answer (iOS `isOperativeMode`), and any missing answer is "Couldn't load the rules". The real
 * engine's `navigationPages` is tested on the emulator (`NavigationAndWorksCardsContractTest`).
 */
class MenuRulesTest {
    private val manager = listOf("home", "projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help")
    private val operative = listOf("home", "projects", "smallWorks", "annualLeave", "settings")

    private class Fake(
        private val pages: List<String>?,
        private val superAdmin: Boolean? = false,
    ) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return when (function) {
                "isOrganizationSuperAdmin" -> superAdmin?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("none")
                "navigationPages" -> pages?.let { p -> RuleAnswer.Value(JsonArray(p.map { JsonPrimitive(it) })) } ?: RuleAnswer.NoAnswer("none")
                else -> RuleAnswer.NoAnswer("not expected: $function")
            }
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private fun session(
        parsed: Map<String, JsonElement>,
        stored: Map<String, JsonElement> = mapOf("role" to JsonPrimitive("manager")),
        level: String = "manager",
    ) = Session(
        uid = "u1",
        email = "a@example.com",
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = level,
        user = JsonObject(parsed),
        userDocument = JsonObject(stored),
    )

    private val managerParsed = mapOf("isSuperAdmin" to JsonPrimitive(false), "organizationId" to JsonPrimitive("org1"), "operativeMode" to JsonPrimitive(false))
    private val operativeParsed = mapOf("isSuperAdmin" to JsonPrimitive(false), "organizationId" to JsonPrimitive("org1"), "operativeMode" to JsonPrimitive(true))

    @Test fun pagesAreTheRulebooksAnswer() = runTest {
        val engine = Fake(manager)
        val state = menuStateFor(engine, session(managerParsed), creatorUserId = "someone-else")
        assertEquals(MenuState.Ready(manager.toSet(), operativeMode = false), state)
        // The bar a manager gets from that answer: Home, Projects, Small Works; Annual Leave, Wholesalers, Settings, Help under More.
        assertEquals(TabBarOrder.Layout(listOf("home", "projects", "smallWorks"), listOf("annualLeave", "wholesalers", "settings", "help")),
            TabBarOrder.layout(emptyList(), (state as MenuState.Ready).pages))
    }

    @Test fun theStoredUserGoesToTheRulesWithTheOrganisationsSuperAdminAnswer() = runTest {
        val engine = Fake(manager, superAdmin = true)
        menuStateFor(engine, session(managerParsed), creatorUserId = "u1")
        val (_, orgArgs) = engine.asked.first { it.first == "isOrganizationSuperAdmin" }
        assertEquals("u1", orgArgs[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("u1", orgArgs[1].jsonObject["creatorUserId"]!!.jsonPrimitive.content)
        val (_, pageArgs) = engine.asked.first { it.first == "navigationPages" }
        assertEquals(JsonPrimitive("manager"), pageArgs[0].jsonObject["role"])
        assertEquals(JsonPrimitive(true), pageArgs[0].jsonObject["organizationSuperAdmin"])
        assertEquals(JsonPrimitive(false), pageArgs[1].jsonObject["profileLoading"])
    }

    @Test fun operativeModeHidesTheEditCard() = runTest {
        assertEquals(MenuState.Ready(operative.toSet(), operativeMode = true), menuStateFor(Fake(operative), session(operativeParsed, level = "operative"), null))
    }

    /** A legacy operative (the operative role, no flag): `permissionLevelOf` says operative, as iOS `isOperativeMode`. */
    @Test fun aLegacyOperativeRoleIsOperativeMode() = runTest {
        val parsed = managerParsed + ("operativeMode" to JsonPrimitive(false))
        val stored = mapOf("role" to JsonPrimitive("operative"))
        assertEquals(MenuState.Ready(operative.toSet(), operativeMode = true), menuStateFor(Fake(operative), session(parsed, stored, "operative"), null))
    }

    @Test fun anAdminIsNeverInOperativeMode() = runTest {
        assertEquals(true, (menuStateFor(Fake(manager), session(managerParsed, level = "admin"), null) as MenuState.Ready).operativeMode.not())
    }

    @Test fun noPagesAnswerIsRulesUnavailable() = runTest {
        assertEquals(MenuState.RulesUnavailable, menuStateFor(Fake(null), session(managerParsed), null))
    }

    @Test fun noSuperAdminAnswerIsRulesUnavailable() = runTest {
        assertEquals(MenuState.RulesUnavailable, menuStateFor(Fake(manager, superAdmin = null), session(managerParsed), null))
    }
}
