package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * Retry, Try again and pull to refresh (iOS each store's `loadData()`): what failed is asked again and waited for, what
 * the rulebook did not answer is put to it again, and what works is left alone. The rulebook is canned; Firestore's part is
 * `RefusedReadsEmulatorTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadRetriesTest {
    // MARK: The wait

    @Test fun itWaitsUntilEveryReadAskedAgainHasAnswered() = runTest {
        val retries = ReadRetries()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        retries.add { first }
        retries.add { second }
        var back = false
        backgroundScope.launch { retries.askAndWait(); back = true }
        runCurrent()
        first.complete(Unit)
        runCurrent()
        assertFalse(back)
        second.complete(Unit)
        runCurrent()
        assertTrue(back)
    }

    /** No signal: the page's loading state ends by itself. */
    @Test fun aReadThatNeverAnswersIsLetGo() = runTest {
        val retries = ReadRetries(waitMs = 10_000)
        retries.add { CompletableDeferred<Unit>() }
        var back = false
        backgroundScope.launch { retries.askAndWait(); back = true }
        advanceTimeBy(9_999)
        assertFalse(back)
        advanceTimeBy(2)
        assertTrue(back)
    }

    @Test fun aClosedListenerIsNotAskedAgain() = runTest {
        val retries = ReadRetries()
        var asks = 0
        val reads = ReadRetries.Reads { asks++; CompletableDeferred(Unit) }
        retries.add(reads)
        retries.askAndWait()
        retries.remove(reads)
        retries.askAndWait()
        assertEquals(1, asks)
    }

    @Test fun anAskEndsWhenItsLastSourceAnswersOrTheListenerCloses() {
        val asks = AskedSources()
        val none = CompletableDeferred<Unit>().also { asks.ask(emptySet(), it) }
        assertTrue("nothing had failed", none.isCompleted)
        val both = CompletableDeferred<Unit>().also { asks.ask(setOf(0, 2), it) }
        val one = CompletableDeferred<Unit>().also { asks.ask(setOf(2), it) }
        asks.answered(2)
        assertTrue(one.isCompleted)
        assertFalse(both.isCompleted)
        asks.answered(1)
        assertFalse(both.isCompleted)
        asks.answered(0)
        assertTrue(both.isCompleted)
        val open = CompletableDeferred<Unit>().also { asks.ask(setOf(1), it) }
        asks.close()
        assertTrue(open.isCompleted)
    }

    // MARK: A question with no answer

    @Test fun aQuestionWithNoAnswerIsAskedAgainOnEachAskUntilItHasOne() = runTest {
        val retries = ReadRetries()
        var questions = 0
        val answers = ArrayDeque(listOf<String?>(null, null, "yes"))
        val seen = mutableListOf<String?>()
        backgroundScope.launch {
            MutableStateFlow(1).mapLatestAgain(retries.asked, { it == null }) { questions++; answers.removeFirst() }.collect { seen += it }
        }
        runCurrent()
        repeat(3) { retries.askAndWait(); runCurrent() }
        assertEquals(listOf(null, null, "yes"), seen)
        assertEquals("answered: not asked a fourth time", 3, questions)
    }

    /** Known issue #792: Try again on a page starts its whole read again, its own documents included, until it has its answer. */
    @Test fun aPageWithNoAnswerIsReadAgainFromTheStartAndOneWithItsAnswerIsLeftAlone() = runTest {
        val retries = ReadRetries()
        var reads = 0
        val page = flow<String?> {
            reads++
            emit("Loading")
            emit(if (reads < 3) null else "The page")
            awaitCancellation()
        }
        val seen = mutableListOf<String?>()
        backgroundScope.launch { page.startedAgain(retries.asked) { it == null }.collect { seen += it } }
        runCurrent()
        assertEquals("nobody has asked yet", listOf("Loading", null), seen)
        repeat(3) { retries.askAndWait(); runCurrent() }
        assertEquals(listOf("Loading", null, "Loading", null, "Loading", "The page"), seen)
        assertEquals("it has its answer: not read a fourth time", 3, reads)
    }

    /** Nobody ever asks through this listener: the page is the read as it was. */
    @Test fun aPageNobodyAsksAgainIsReadOnce() = runTest {
        val page = flowOf<String?>(null)
        assertSame(page, page.startedAgain(null) { it == null })
    }

    /** One collection of a page (materials, wholesalers, sent orders): its documents came, but the rulebook could not read them. */
    @Test fun aCollectionTheRulebookCouldNotReadIsReadAgainOnTryAgain() = runTest {
        val retries = ReadRetries()
        val reads: PlannedListener = Listener(retries, this)
        val listener = object : PlannedListener by reads {
            override val retryAsks: Flow<Unit> get() = retries.asked
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                flowOf(PlannedRows(listOf(StoredDocument("w1", JsonObject(mapOf("firstName" to JsonPrimitive("Ann"))))), fromCache = false, failedSources = 0))
        }
        var answers = false
        val seen = mutableListOf<Live>()
        backgroundScope.launch {
            listener.readRows("O1", flowOf(listOf(PlannedQuery.All("wholesalers")))) { rows -> if (answers) rows.map { it.data } else null }.collect { seen += it }
        }
        runCurrent()
        assertEquals(listOf<Live>(Live.RulesUnavailable), seen)
        answers = true
        retries.askAndWait()
        runCurrent()
        assertEquals(2, seen.size)
        assertEquals("Ann", (seen.last() as Live.Rows).items.single().text("firstName"))
    }

    // MARK: A list

    /** A listener whose reads fail until somebody asks again; then the server's answer comes a second later. */
    private class Listener(private val retries: ReadRetries, scope: TestScope) : PlannedListener {
        override val retryAsks: Flow<Unit> get() = retries.asked
        val users = MutableStateFlow<PlannedRows?>(PlannedRows(emptyList(), fromCache = true, failedSources = 1))
        val onServer = PlannedRows(listOf(StoredDocument("ann", JsonObject(mapOf("firstName" to JsonPrimitive("Ann"))))), fromCache = false, failedSources = 0)
        init {
            retries.add {
                scope.backgroundScope.launch {
                    kotlinx.coroutines.delay(1_000)
                    users.value = onServer
                }
            }
        }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val session = Session(
        "ann", "ann@test.example", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()), null,
    )
    private val rules = mapOf<String, (JsonArray) -> JsonElement>(
        "MEMBER_NAMES_COLLECTION" to { _ -> JsonPrimitive("memberNames") },
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
    )

    private fun TestScope.usersSeen(rules: Map<String, (JsonArray) -> JsonElement>, listener: Listener): List<Any?> {
        val out = mutableListOf<Any?>()
        val org = OrganizationData(CannedEngine(rules), listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        backgroundScope.launch {
            org.users.collect { live -> out += (live as? Live.Rows)?.let { rows -> rows.items.map { it.text("firstName") } to rows.failedSources } ?: live }
        }
        return out
    }

    /** Managers, Operatives, Manage users and every page built from the people list. */
    @Test fun aListThatFailedShowsItsRowsAfterRetry() = runTest {
        val retries = ReadRetries()
        val seen = usersSeen(rules, Listener(retries, this))
        runCurrent()
        assertEquals(listOf<Any?>(emptyList<String>() to 1), seen)
        retries.askAndWait()
        runCurrent()
        assertEquals("the rows are here when the wait ends", listOf("Ann") to 0, seen.last())
    }

    /** The documents were read but the rulebook did not answer for them: Retry reads the same documents again. */
    @Test fun aListTheRulebookDidNotAnswerForIsReadAgainOnRetry() = runTest {
        val retries = ReadRetries()
        val working = rules.toMutableMap()
        working -= "parseUserDocument"
        val listener = Listener(retries, this)
        listener.users.value = listener.onServer
        val seen = usersSeen(working, listener)
        runCurrent()
        assertEquals(Live.RulesUnavailable, seen.last())
        working += rules
        retries.askAndWait()
        runCurrent()
        assertEquals(listOf("Ann") to 0, seen.last())
    }

    /** Tasks hub, a job's Tasks: the tasks are listened to once the rulebook says which collection they are in. */
    @Test fun theTasksAreListenedToOnceTheRegisterAnswers() = runTest {
        val retries = ReadRetries()
        val answers = mutableMapOf<String, (JsonArray) -> JsonElement>("parseTaskDocument" to { a -> JsonObject(mapOf("id" to a[0])) })
        val listener = object : PlannedListener by Listener(retries, this@runTest) {
            override val retryAsks: Flow<Unit> get() = retries.asked
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                flowOf(PlannedRows(listOf(StoredDocument("t1", JsonObject(emptyMap()))), fromCache = false, failedSources = 0))
        }
        val seen = mutableListOf<Live>()
        backgroundScope.launch { organizationTasks(CannedEngine(answers), listener, session).collect { seen += it } }
        runCurrent()
        assertEquals(listOf<Live>(Live.RulesUnavailable), seen)
        answers["liveCollection"] = { _ -> JsonObject(mapOf("path" to JsonPrimitive("organizations/{orgId}/tasks"))) }
        retries.askAndWait()
        runCurrent()
        assertEquals(listOf("t1"), (seen.last() as Live.Rows).items.map { it.text("id") })
    }

    /**
     * One press of Try again puts a question to the rulebook once more, also when it still has no answer. Failed before with an ask that
     * waits for whoever listens (a [MutableSharedFlow] without room, as other tests' listeners have): signing up anew after each answer
     * heard the same ask again, without end.
     */
    @Test fun anAskPutsAQuestionOnceMoreAndNoOftener() = runTest(UnconfinedTestDispatcher()) {
        val asks = MutableSharedFlow<Unit>()
        val listener = object : PlannedListener by Listener(ReadRetries(), this@runTest) {
            override val retryAsks: Flow<Unit> get() = asks
        }
        var times = 0
        var answered: String? = "nothing yet"
        backgroundScope.launch {
            answered = listener.answerOnAsk {
                check(++times < 10) { "the same ask is heard again and again" }
                "the answer".takeIf { times == 4 }
            }
        }
        assertEquals("as it opens", 1, times)
        asks.emit(Unit)
        assertEquals("the first ask", 2, times)
        asks.emit(Unit)
        assertEquals("the second", 3, times)
        assertEquals("nothing yet", answered)
        asks.emit(Unit)
        assertEquals("the answer", answered)
        asks.emit(Unit)
        assertEquals("answered: never again", 4, times)
    }
}
