package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/** The names kept of deleted people ([OrganizationData.formerPeople]; known issue #572, RULEBOOK §11). */
@OptIn(ExperimentalCoroutinesApi::class)
class FormerPeopleTest {
    private class Listener : PlannedListener {
        override val retryAsks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val collections = mutableListOf<String>()
        var former: Flow<PlannedRows> = emptyFlow()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            collections += queries.map { (it as PlannedQuery.All).collection }
            return former
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun rows(vararg documents: StoredDocument, fromCache: Boolean = false, failed: Int = 0) = PlannedRows(documents.toList(), fromCache, failed)
    private val session = Session("ada", "ada@x.test", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), figuresObj("role" to "admin"))
    private val listener = Listener()

    private fun former(viewerMayBook: Boolean?): ReportEngine = ReportEngine(
        *listOfNotNull(viewerMayBook?.let { may -> "canScheduleOperatives" to { _: JsonArray -> JsonPrimitive(may) } }).toTypedArray(),
        "DELETED_PEOPLE_COLLECTION" to { JsonPrimitive("deletedPeople") },
        "parseFormerPersonDocument" to { args -> if ((args[1] as JsonObject).isEmpty()) JsonNull else JsonObject((args[1] as JsonObject) + ("id" to args[0])) },
    )
    private val jane = StoredDocument("jane", figuresObj("displayName" to "Jane Smith"))
    private fun TestScope.formerOf(engine: ReportEngine): List<List<JsonObject>?> {
        val seen = mutableListOf<List<JsonObject>?>()
        val data = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        backgroundScope.launch { data.formerPeople.collect { seen += it } }
        runCurrent()
        return seen
    }

    @Test fun staffReadTheNamesKeptOfDeletedPeople() = runTest {
        listener.former = flowOf(rows(jane, StoredDocument("torn", JsonObject(emptyMap()))))
        val named = figuresObj("displayName" to "Jane Smith", "id" to "jane")
        assertEquals("nothing waits for them, and a record nobody can read is left out", listOf(emptyList(), listOf(named)), formerOf(former(true)))
        assertEquals(listOf("deletedPeople"), listener.collections)
    }

    /** The security rules refuse an operative: never asked for. And refused after all: none, and the page goes on. */
    @Test fun nobodyElseAsksForThem() = runTest {
        listener.former = flowOf(rows(jane))
        assertEquals(listOf(emptyList<JsonObject>()), formerOf(former(false)))
        assertEquals(listOf(emptyList<JsonObject>()), formerOf(former(null)))
        assertTrue(listener.collections.isEmpty())
        listener.former = flowOf(rows(fromCache = true, failed = 1))
        assertEquals(listOf(emptyList<JsonObject>()), formerOf(former(true)))
    }

    /** An answer the rulebook could not give is not "nobody was deleted". */
    @Test fun noAnswerIsNotNobody() = runTest {
        listener.former = flowOf(rows(jane))
        assertEquals(null, formerOf(former(true).apply { answers -= "parseFormerPersonDocument" }).last())
    }

    /** And Try again asks for them again, though the pages share what was read (known issue #1733). Fails without the fix. */
    @Test fun tryAgainAsksForThemAgain() = runTest {
        listener.former = flowOf(rows(jane))
        val engine = former(true)
        val rule = engine.answers.remove("parseFormerPersonDocument")!!
        val seen = formerOf(engine)
        listener.retryAsks.tryEmit(Unit)
        runCurrent()
        assertEquals("still no answer", null, seen.last())
        engine.answers["parseFormerPersonDocument"] = rule
        advanceTimeBy(600_000)
        assertEquals("never by itself", null, seen.last())
        listener.retryAsks.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf("jane"), seen.last()?.map { (it["id"] as JsonPrimitive).content })
    }

    /** No answer for who may read them, or for where they are kept, is not kept as "nobody". Fails without the fix. */
    @Test fun whoMayReadThemIsAskedAgain() = runTest {
        listener.former = flowOf(rows(jane))
        for (rule in listOf("canScheduleOperatives", "DELETED_PEOPLE_COLLECTION")) {
            val engine = former(true)
            val answer = engine.answers.remove(rule)!!
            val seen = formerOf(engine)
            assertEquals(rule, listOf(emptyList<JsonObject>()), seen)
            engine.answers[rule] = answer
            advanceTimeBy(600_000)
            assertEquals("$rule: never by itself", 1, engine.calls.count { it.first == rule })
            listener.retryAsks.tryEmit(Unit)
            runCurrent()
            assertEquals(rule, listOf("jane"), seen.last()?.map { (it["id"] as JsonPrimitive).content })
            assertEquals(rule, 2, engine.calls.count { it.first == rule })
        }
    }
}
