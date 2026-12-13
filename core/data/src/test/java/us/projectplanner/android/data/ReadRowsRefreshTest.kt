package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Materials pull to refresh (iOS `MaterialsView` `.refreshable`, :63): a pull runs the reader again over the documents
 * the listener holds, and the listener is kept (a restarted one would start with nothing held, known issue #85).
 * The reader here is a stand-in; the real one is the rulebook's `parseMaterialLineDocument`.
 */
@OptIn(ExperimentalCoroutinesApi::class) // TestCoroutineScheduler.advanceTimeBy / runCurrent
class ReadRowsRefreshTest {
    private class CountingListener : PlannedListener {
        val rows = MutableStateFlow<PlannedRows?>(null)
        var listens = 0
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            listens++
            return rows.filterNotNull()
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val plan = flowOf<List<PlannedQuery>?>(listOf(PlannedQuery.Where("materials", "projectId", "in", listOf("job1"))))

    private fun server(vararg ids: String) =
        PlannedRows(ids.map { StoredDocument(it, JsonObject(emptyMap())) }, fromCache = false, failedSources = 0)

    private fun row(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id)))

    @Test fun aPullRunsTheReaderAgainOverTheHeldDocumentsAndKeepsTheListener() = runTest {
        val listener = CountingListener()
        val retries = MutableStateFlow(0)
        val parsed = mutableListOf<List<String>>()
        val seen = mutableListOf<Live>()
        listener.readRows("org-1", plan, retries) { docs -> docs.map { it.id }.also { parsed += it }.map(::row) }
            .onEach { seen += it }.launchIn(backgroundScope)
        listener.rows.value = server("m1", "m2")
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("m1", "m2")), parsed)

        retries.value += 1
        testScheduler.runCurrent()
        assertEquals("the reader ran again over the same documents", listOf(listOf("m1", "m2"), listOf("m1", "m2")), parsed)
        assertEquals("the listener was kept", 1, listener.listens)
        // The same answer twice is one list on screen (nothing flickers).
        assertEquals(listOf<Live>(Live.Rows(listOf(row("m1"), row("m2")), false, 0)), seen)
    }

    /** A reader with no answer shows "Couldn't load the rules"; a pull asks it again and the lines come back. */
    @Test fun aPullAfterNoAnswerReadsTheLinesAgain() = runTest {
        val listener = CountingListener()
        val retries = MutableStateFlow(0)
        var answer = false
        val seen = mutableListOf<Live>()
        listener.readRows("org-1", plan, retries) { docs -> if (answer) docs.map { row(it.id) } else null }
            .onEach { seen += it }.launchIn(backgroundScope)
        listener.rows.value = server("m1")
        testScheduler.runCurrent()
        assertEquals(listOf<Live>(Live.RulesUnavailable), seen)

        answer = true
        retries.value += 1
        testScheduler.runCurrent()
        assertEquals(listOf(Live.RulesUnavailable, Live.Rows(listOf(row("m1")), false, 0)), seen)
        assertEquals(1, listener.listens)
    }

    /** Without a refresh (every other caller) the reader runs once per snapshot, as before. */
    @Test fun withoutRetriesTheReaderRunsOncePerSnapshot() = runTest {
        val listener = CountingListener()
        var runs = 0
        listener.readRows("org-1", plan) { docs -> runs++; docs.map { row(it.id) } }.launchIn(backgroundScope)
        listener.rows.value = server("m1")
        testScheduler.runCurrent()
        listener.rows.value = server("m1", "m2")
        testScheduler.runCurrent()
        assertEquals(2, runs)
        assertEquals(1, listener.listens)
    }

    /**
     * Without a refresh the reader sees every snapshot the listener sends, even ones that arrive while it is still busy
     * with the one before (no `combine` in between to keep only the latest), as before pull to refresh.
     */
    @Test fun withoutRetriesASlowReaderStillSeesEverySnapshot() = runTest {
        val burst = object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flow {
                emit(server("m1"))
                emit(server("m1", "m2"))
                emit(server("m1", "m2", "m3"))
            }
            override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
            override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
            override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
        }
        val parsed = mutableListOf<List<String>>()
        val seen = mutableListOf<Live>()
        burst.readRows("org-1", plan) { docs ->
            delay(1_000)
            docs.map { it.id }.also { parsed += it }.map(::row)
        }.onEach { seen += it }.launchIn(backgroundScope)
        testScheduler.advanceTimeBy(10_000)
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("m1"), listOf("m1", "m2"), listOf("m1", "m2", "m3")), parsed)
        assertEquals(3, seen.size)
    }
}
