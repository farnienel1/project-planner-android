package us.projectplanner.android.ui.clients

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState

/**
 * Who may open Clients, Job types and Wholesalers ([mayOpen]) against a fake engine: the answer is only ever the rulebook's
 * `canOpenClients` / `canOpenJobTypes` / `canOpenNavigationPage` for the person as the menu passes them (`organizationSuperAdmin` added from
 * `isOrganizationSuperAdmin`), and a missing answer is no answer, never a guess. The real engine's answers are tested on
 * the emulator (`ClientsJobTypesRulesTest`).
 */
class CataloguePageGateTest {
    private class Fake(
        private val superAdmin: Boolean? = false,
        private val clients: Boolean? = true,
        private val jobTypes: Boolean? = false,
        private val wholesalers: Boolean? = false,
    ) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            fun answer(value: Boolean?) = value?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("none")
            return when (function) {
                "isOrganizationSuperAdmin" -> answer(superAdmin)
                "canOpenClients" -> answer(clients)
                "canOpenJobTypes" -> answer(jobTypes)
                "canOpenNavigationPage" -> answer(wholesalers)
                else -> RuleAnswer.NoAnswer("not expected: $function")
            }
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private val session = Session(
        uid = "u1",
        email = "a@example.com",
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = "manager",
        user = JsonObject(mapOf("isSuperAdmin" to JsonPrimitive(false), "organizationId" to JsonPrimitive("org1"))),
        userDocument = JsonObject(mapOf("role" to JsonPrimitive("manager"))),
    )

    @Test fun eachPageIsItsOwnRulebookAnswer() = runTest {
        val engine = Fake(clients = true, jobTypes = false)
        assertEquals(true, mayOpen(engine, session, "someone-else", CataloguePage.Clients))
        assertEquals(false, mayOpen(engine, session, "someone-else", CataloguePage.JobTypes))
        assertEquals(listOf("isOrganizationSuperAdmin", "canOpenClients", "isOrganizationSuperAdmin", "canOpenJobTypes"), engine.asked.map { it.first })
    }

    @Test fun thePersonGoesToTheRulesAsStoredWithTheOrganisationsSuperAdminAnswer() = runTest {
        val engine = Fake(superAdmin = true)
        mayOpen(engine, session, creatorUserId = "u1", page = CataloguePage.JobTypes)
        val (_, orgArgs) = engine.asked.first { it.first == "isOrganizationSuperAdmin" }
        assertEquals(JsonPrimitive("u1"), orgArgs[1].jsonObject["creatorUserId"])
        val (_, pageArgs) = engine.asked.first { it.first == "canOpenJobTypes" }
        assertEquals(JsonPrimitive("manager"), pageArgs[0].jsonObject["role"])
        assertEquals(JsonPrimitive(true), pageArgs[0].jsonObject["organizationSuperAdmin"])
        assertEquals(JsonPrimitive(false), pageArgs[1].jsonObject["profileLoading"])
    }

    /** Known issue #1351: Wholesalers opened from an old notice asks what the menu asked before it left the row out. */
    @Test fun wholesalersIsTheMenusAnswerForTheSamePerson() = runTest {
        val engine = Fake(superAdmin = true, wholesalers = false)
        assertEquals(false, mayOpen(engine, session, "u1", CataloguePage.Wholesalers))
        val (_, args) = engine.asked.last { it.first == "canOpenNavigationPage" }
        assertEquals(JsonPrimitive(true), args[0].jsonObject["organizationSuperAdmin"])
        assertEquals(JsonPrimitive("wholesalers"), args[1])
        assertEquals(true, mayOpen(Fake(wholesalers = true), session, null, CataloguePage.Wholesalers))
        assertNull(mayOpen(Fake(wholesalers = null), session, null, CataloguePage.Wholesalers))
    }

    /** A firm's documents are read by whoever has the page: the company's creator with no admin mark too (1.188.0, point 73). */
    @Test fun subContractorsIsTheMenusAnswerForTheSamePerson() = runTest {
        val engine = Fake(superAdmin = true, wholesalers = true)
        assertEquals(true, mayOpen(engine, session, "u1", CataloguePage.SubContractors))
        val (_, args) = engine.asked.last { it.first == "canOpenNavigationPage" }
        assertEquals(JsonPrimitive(true), args[0].jsonObject["organizationSuperAdmin"])
        assertEquals(JsonPrimitive("subContractors"), args[1])
    }

    @Test fun noAnswerAtEitherStepIsNoAnswer() = runTest {
        assertNull(mayOpen(Fake(superAdmin = null), session, null, CataloguePage.Clients))
        assertNull(mayOpen(Fake(clients = null), session, null, CataloguePage.Clients))
        assertNull(mayOpen(Fake(jobTypes = null), session, null, CataloguePage.JobTypes))
    }

    /** Only a page the rulebook opened shows its data; no answer says so; asking and refused stay loading as they close. */
    @Test fun aPageShowsItsDataOnlyOnceOpen() {
        val ready = PageState.Ready(listOf("CAT A"))
        assertEquals(ready, PageGate.Open.page(ready))
        assertEquals(PageState.RulesUnavailable, PageGate.Unanswered.page(ready))
        assertEquals(PageState.Loading, PageGate.Asking.page(ready))
        assertEquals(PageState.Loading, PageGate.Locked.page(ready))
    }
}
