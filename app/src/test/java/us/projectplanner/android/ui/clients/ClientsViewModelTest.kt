package us.projectplanner.android.ui.clients

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.ClientSave
import us.projectplanner.android.data.JobTypeSave
import us.projectplanner.android.data.JobTypesEditing
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorkCatalogueData
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.components.PageState

/**
 * The gates of Clients, a client's page, Delete Client and Job types ([ClientsViewModel]): each is its own rulebook
 * answer for the signed-in person, nothing is read before a page's gate opens, no answer says so and is asked again, and
 * a delete goes out with that same person. The answers here are stand-ins; the real ones are `ClientsJobTypesRulesTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClientsViewModelTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** [may]: the gates' answers; a name left out gives none. */
    private class Engine(val may: MutableMap<String, Boolean>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val value: JsonElement = when (function) {
                "canOpenClients", "canOpenJobTypes", "canDeleteClient" -> may[function]?.let(::JsonPrimitive)
                "isOrganizationSuperAdmin" -> JsonPrimitive(args[1].jsonObject["creatorUserId"] == JsonPrimitive("u1"))
                "isLegacyPlaceholderDocumentId" -> JsonPrimitive(false)
                "parseClientDocument" -> if (args.size > 1 && args[1] is JsonObject) JsonObject(args[1].jsonObject + ("id" to args[0])) else JsonNull
                "clientsListOrder" -> args[0]
                "tidyUkPostcodesInText" -> JsonPrimitive("tidied " + (args[0] as JsonPrimitive).content)
                else -> null
            } ?: return RuleAnswer.NoAnswer("not canned: $function")
            return RuleAnswer.Value(value)
        }
    }

    private class Listener : PlannedListener {
        val read = mutableListOf<String>()
        private val acme = StoredDocument("C1", JsonObject(mapOf("name" to JsonPrimitive("Acme Homes"), "address" to JsonPrimitive("1 High St"))))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            read += queries.map { it.collection }
            return if (queries.map { it.collection } == listOf("clients")) flowOf(PlannedRows(listOf(acme), fromCache = false, failedSources = 0)) else emptyFlow()
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOf(StoredDocument(organizationId, JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"))))), fromCache = false, failedSources = 0))
        override fun listenDocument(path: String): Flow<PlannedRows> { read += path; return emptyFlow() }
    }

    private class Clients : ClientEditing {
        val deletes = mutableListOf<Pair<JsonObject, String>>()
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): ClientSave? = null
        override fun newClientId() = "NEW"
        override suspend fun create(session: Session, user: JsonObject, id: String, input: ClientInput) = error("not here")
        override suspend fun edit(session: Session, user: JsonObject, opened: JsonObject, input: ClientInput) = error("not here")
        override suspend fun delete(session: Session, user: JsonObject, id: String): ClientSave { deletes += user to id; return ClientSave.Saved(id) }
    }

    private object JobTypes : JobTypesEditing {
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): JobTypeSave? = null
        override suspend fun add(session: Session, name: String) = error("not here")
        override suspend fun remove(session: Session, name: String) = error("not here")
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(mapOf("role" to JsonPrimitive("admin"))),
    )

    private inner class Page(scope: TestScope, val engine: Engine, fromJobForm: Boolean = false) {
        val listener = Listener()
        val clients = Clients()
        val model = ClientsViewModel(clients, JobTypes)
        val locked = mutableListOf<String>()

        init {
            models += model
            val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), scope.backgroundScope, nowMs = { 1_800_000_000_000 })
            model.open(session, engine, listener, WorkCatalogueData(engine, org, listener, session, scope.backgroundScope), client = "C1", fromJobForm = fromJobForm)
            scope.backgroundScope.launch { model.clients.collect {} }
            scope.backgroundScope.launch { model.jobTypes.collect {} }
            scope.backgroundScope.launch { model.clientsLocked.collect { if (it) locked += "clients" } }
            scope.backgroundScope.launch { model.jobTypesLocked.collect { if (it) locked += "jobTypes" } }
        }

        val names get() = (model.clients.value as? PageState.Ready)?.value?.map { it.name to it.address }
    }

    private val models = mutableListOf<ClientsViewModel>()

    /** Ends each model even when a check fails: a gate still without an answer is asked for ever, and [runTest] would wait. */
    private fun pageTest(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        try { body() } finally { models.forEach { it.viewModelScope.cancel() } }
    }

    private fun answers(vararg may: Pair<String, Boolean>) = Engine(mutableMapOf(*may))

    @Test fun eachPageOpensOrClosesOnItsOwnAnswer() = pageTest {
        val page = Page(this, answers("canOpenClients" to true, "canOpenJobTypes" to false, "canDeleteClient" to false))
        assertEquals(listOf("Acme Homes" to "tidied 1 High St"), page.names)
        assertEquals(PageState.Loading, page.model.jobTypes.value)
        assertEquals("only Job types closes", listOf("jobTypes"), page.locked)
        assertEquals(PageGate.Locked, page.model.deleteGate.value)
    }

    @Test fun aRefusedPageReadsNoClient() = pageTest {
        val page = Page(this, answers("canOpenClients" to false, "canOpenJobTypes" to true, "canDeleteClient" to false))
        assertEquals(PageState.Loading, page.model.clients.value)
        assertEquals(listOf("clients"), page.locked)
        assertFalse("got ${page.listener.read}", "clients" in page.listener.read)
    }

    @Test fun noAnswerSaysSoThenIsAskedAgain() = pageTest {
        val engine = answers()
        val page = Page(this, engine)
        assertEquals(PageState.RulesUnavailable, page.model.clients.value)
        assertEquals(PageState.RulesUnavailable, page.model.jobTypes.value)
        assertEquals("Edit Client says so where Delete would be", PageGate.Unanswered, page.model.deleteGate.value)
        assertTrue(page.locked.isEmpty())
        // Every gate answers its second ask, so nothing is left asking when the test ends.
        engine.may += mapOf("canOpenClients" to true, "canDeleteClient" to true, "canOpenJobTypes" to false)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(listOf("Acme Homes" to "tidied 1 High St"), page.names)
        assertEquals(PageGate.Open, page.model.deleteGate.value)
        assertEquals(listOf("jobTypes"), page.locked)
    }

    /** RULEBOOK §35: a manager keeps "Manage job types…" on the job form, whatever `canOpenJobTypes` says of the page. */
    @Test fun jobTypesFromAJobFormHaveNoGateOfTheirOwn() = pageTest {
        val page = Page(this, answers("canOpenJobTypes" to false), fromJobForm = true)
        assertTrue(page.locked.isEmpty())
        assertEquals("the list itself has no rules here", PageState.RulesUnavailable, page.model.jobTypes.value)
        assertEquals("the clients stay closed", PageState.Loading, page.model.clients.value)
        assertEquals(PageGate.Asking, page.model.deleteGate.value)
    }

    @Test fun deleteGoesOutAsTheSignedInPersonAndClosesTheClient() = pageTest {
        val page = Page(this, answers("canOpenClients" to true, "canOpenJobTypes" to true, "canDeleteClient" to true))
        assertEquals(PageGate.Open, page.model.deleteGate.value)
        val editor = page.model.editor.value!!
        editor.openEdit((page.model.clients.value as PageState.Ready).value.single().row!!)
        editor.askDelete()
        assertTrue(editor.confirmDelete.value)
        assertFalse(editor.deleted.value)
        editor.delete()
        val (user, id) = page.clients.deletes.single()
        assertEquals("C1", id)
        assertEquals("with the organisation's super admin answer, as the page's own gates", JsonPrimitive(true), user["organizationSuperAdmin"])
        assertEquals(JsonPrimitive("admin"), user["role"])
        assertTrue(editor.deleted.value)
    }
}
