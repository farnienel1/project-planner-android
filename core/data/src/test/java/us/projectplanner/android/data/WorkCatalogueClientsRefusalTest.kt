package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Known issue #85: client documents that arrived but none could be read keep the clients held, as iOS's clients
 * listener passes `rowCount` to `LiveSnapshotMerge.apply` (ProjectStore.swift:564-568). A really empty server answer
 * still empties the list. The rulebook answers are canned.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkCatalogueClientsRefusalTest {
    /** `parseClientDocument` keeps the id, or answers null for an id starting "bad"; no document is the placeholder. */
    private object ClientEngine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            val id = (c.args.getOrNull(0) as? JsonPrimitive)?.content.orEmpty()
            when (c.function) {
                "parseClientDocument" -> RuleAnswer.Value(if (id.startsWith("bad")) JsonNull else JsonObject(mapOf("id" to JsonPrimitive(id))))
                "clientsListOrder" -> RuleAnswer.Value(c.args[0])
                "isLegacyPlaceholderDocumentId" -> RuleAnswer.Value(JsonPrimitive(false))
                else -> RuleAnswer.NoAnswer("not canned: ${c.function}")
            }
        }
    }

    private class ClientsListener : PlannedListener {
        val clients = MutableStateFlow<PlannedRows?>(null)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries == listOf<PlannedQuery>(PlannedQuery.All("clients"))) clients.filterNotNull() else emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun server(vararg ids: String) =
        PlannedRows(ids.map { StoredDocument(it, JsonObject(emptyMap())) }, fromCache = false, failedSources = 0)

    /** The page of one client (or firm) that is not listed: gone only when the server said so. */
    @Test fun aClientNobodyCouldReadIsNotGone() = runTest {
        val listener = ClientsListener()
        val session = Session("ann", "ann@test.example", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val org = OrganizationData(ClientEngine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        val catalogue = WorkCatalogueData(ClientEngine, org, listener, session, backgroundScope)
        val list = MutableStateFlow<CatalogueState<List<String>>>(CatalogueState.Ready(listOf("c1"), fromCache = true, failedSources = 0, missing = NotRead.WAITING))
        val seen = mutableListOf<CatalogueState<String?>>()
        backgroundScope.launch { catalogue.item(list) { all -> all.firstOrNull { it == "c2" } }.collect { seen += it } }
        runCurrent()
        assertEquals("the server may still answer", listOf<CatalogueState<String?>>(CatalogueState.Loading), seen)
        advanceTimeBy(60_000)
        assertEquals("nobody answered, and the page has waited", NotRead.FAILED, (seen.last() as CatalogueState.Ready).missing)
        list.value = CatalogueState.Ready(listOf("c1"), fromCache = false, failedSources = 0)
        runCurrent()
        assertEquals("the server did", CatalogueState.Ready(null, fromCache = false, failedSources = 0), seen.last())
    }

    @Test fun unreadClientsSnapshotKeepsTheClientsHeld() = runTest {
        val listener = ClientsListener()
        val session = Session("ann", "ann@test.example", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val org = OrganizationData(ClientEngine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        val catalogue = WorkCatalogueData(ClientEngine, org, listener, session, backgroundScope)
        val seen = mutableListOf<List<String>?>()
        backgroundScope.launch {
            catalogue.clientRows.collect { live -> seen += (live as? Live.Rows)?.items?.map { (it["id"] as JsonPrimitive).content } }
        }
        listener.clients.value = server("c1", "c2")
        runCurrent()
        listener.clients.value = server("bad1", "bad2")
        runCurrent()
        assertEquals("the unread snapshot is not passed on", listOf(listOf("c1", "c2")), seen)
        listener.clients.value = server()
        runCurrent()
        assertEquals("a really empty server answer empties the list", listOf(listOf("c1", "c2"), emptyList()), seen)
    }
}
