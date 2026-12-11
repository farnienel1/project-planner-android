package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The data check's plumbing ([DataParityMonitor], [DataParityLedger]): what it gives the rulebook, in which order, when
 * it waits, which listeners it reloads and what it keeps. Every decision (due, compare, two looks, log) is a canned
 * rulebook answer here; the real answers are `DataParityContractTest` (core:rulebook, emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataParityMonitorTest {
    private val org = "org-1"

    private val allKeys = listOf("projects", "users", "operatives", "clients", "bookings")

    private fun checks(keys: List<String>) = JsonArray(keys.map { key ->
        JsonObject(mapOf(
            "key" to JsonPrimitive(key), "collection" to JsonPrimitive(key),
            "scope" to JsonPrimitive(if (key == "users") "users" else "organization"),
            "windowed" to JsonPrimitive(key == "bookings"), "label" to JsonPrimitive(key),
        ))
    })

    private fun result(reload: List<String>, tag: String): JsonObject = JsonObject(mapOf(
        "ok" to JsonPrimitive(reload.isEmpty()),
        "reloadKeys" to JsonArray(reload.map(::JsonPrimitive)),
        "checked" to JsonArray(emptyList()),
        "tag" to JsonPrimitive(tag),
    ))

    /** A rulebook whose answers are canned; each call is recorded with its arguments. */
    private class ScriptedEngine(val answers: MutableMap<String, (JsonArray) -> JsonElement?>) : RulebookEngine {
        val calls = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c.function to c.args
            answers[c.function]?.invoke(c.args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned")
        }
        fun inputs(function: String): List<JsonArray> = calls.filter { it.first == function }.map { it.second }
    }

    private class FakeServer(var settled: Boolean = true) : DataParityServer {
        val counted = mutableListOf<ParityQuery>()
        var answer: (ParityQuery) -> List<Long?> = { listOf(2L) }
        override suspend fun counts(query: ParityQuery): List<Long?> {
            counted += query
            return answer(query)
        }
        override suspend fun pendingWritesSettled(timeoutMs: Long): Boolean = settled
    }

    private class MemoryLog : DataParityLogStore {
        val saved = mutableMapOf<String, List<JsonObject>>()
        override fun load(organizationId: String): List<JsonObject> = saved[organizationId].orEmpty()
        override fun save(organizationId: String, log: List<JsonObject>) { saved[organizationId] = log }
    }

    private fun rows(vararg ids: String, pending: Boolean = false, answered: Boolean = true) = PlannedRows(
        ids.map { StoredDocument(it, JsonObject(emptyMap())) }, fromCache = !answered, failedSources = 0,
        pendingWrites = pending, serverAnswered = answered,
    )

    /** A listener that gives [rows] once and stays attached; counts how often it was attached. */
    private class FakeListener(var rows: PlannedRows) {
        var attached = 0
        fun open(): Flow<PlannedRows> = flow {
            attached++
            emit(rows)
            awaitCancellation()
        }
    }

    private class Setup(
        val engine: ScriptedEngine,
        val ledger: DataParityLedger,
        val server: FakeServer,
        val log: MemoryLog,
        val online: MutableStateFlow<Boolean>,
        val monitor: DataParityMonitor,
    )

    private fun TestScope.setup(
        first: JsonObject = result(emptyList(), "first"),
        second: JsonObject? = null,
        confirmed: JsonObject? = null,
        recheck: JsonObject? = null,
        due: Boolean = true,
        keys: List<String> = allKeys,
        holds: (DataParityLedger) -> List<Flow<*>> = { emptyList() },
        listWaitMs: Long = 0,
    ): Setup {
        val compares = ArrayDeque(listOfNotNull(first, second, recheck))
        val engine = ScriptedEngine(mutableMapOf(
            "DATA_PARITY_CHECKS" to { checks(keys) },
            "DATA_PARITY_MIN_INTERVAL_MS" to { JsonPrimitive(600_000) },
            "DATA_PARITY_CONFIRM_DELAY_MS" to { JsonPrimitive(5_000) },
            "dataParityCheckDue" to { JsonPrimitive(due) },
            "dataParityCheck" to { compares.removeFirstOrNull() ?: result(emptyList(), "extra") },
            "dataParityConfirm" to { confirmed ?: result(emptyList(), "confirmed") },
            "dataParitySumCounts" to { a -> JsonPrimitive(a[0].jsonArray.sumOf { it.jsonPrimitive.content.toLong() }) },
            "isLegacyPlaceholderDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content == "INITIAL-PLACEHOLDER") },
            "dataParityLogEntry" to { a -> JsonObject(a[0].jsonObject + ("entry" to JsonPrimitive(true))) },
            "dataParityLogAppend" to { a -> JsonArray(a[0].jsonArray + a[1]) },
        ))
        val ledger = DataParityLedger()
        val server = FakeServer()
        val log = MemoryLog()
        val online = MutableStateFlow(true)
        val monitor = DataParityMonitor(
            engine, ledger, server, log, online, org, backgroundScope, nowMs = { 1_000_000 },
            holdLists = holds(ledger), listWaitMs = listWaitMs, io = StandardTestDispatcher(testScheduler),
        )
        return Setup(engine, ledger, server, log, online, monitor)
    }

    private fun TestScope.listen(ledger: DataParityLedger, key: String, query: ParityQuery, listener: FakeListener) {
        backgroundScope.launch { ledger.track(key, query) { listener.open() }.collect { } }
        runCurrent()
    }

    private fun plan(collection: String, dateFromMs: Long? = null) =
        ParityQuery.Plan("org-1", listOf(PlannedQuery.All(collection)), dateFromMs)

    private fun listsOf(input: JsonArray): Map<String, JsonObject> =
        input[0].jsonObject["lists"]!!.jsonArray.associate { it.jsonObject["key"]!!.jsonPrimitive.content to it.jsonObject }

    @Test fun eachListIsGivenWithItsCountsOrWhyItWasSkipped() = runTest {
        val s = setup()
        // Projects: the reader kept two of the three documents; the third is the legacy placeholder.
        listen(s.ledger, "projects", plan("projects"), FakeListener(rows("p1", "p2", "INITIAL-PLACEHOLDER")))
        s.ledger.noteReader("projects", listOf("p1", "p2", "INITIAL-PLACEHOLDER"), listOf("p1", "p2"))
        listen(s.ledger, "users", ParityQuery.Users("org-1"), FakeListener(rows("u1", "u2")))
        listen(s.ledger, "operatives", plan("operatives"), FakeListener(rows("o1", pending = true)))
        listen(s.ledger, "bookings", plan("bookings", dateFromMs = 42), FakeListener(rows(answered = false)))
        s.server.settled = false

        s.monitor.run("manual")

        val lists = listsOf(s.engine.inputs("dataParityCheck").single())
        assertEquals(JsonPrimitive(2), lists["projects"]!!["serverCount"])
        assertEquals(JsonArray(listOf(JsonPrimitive("p1"), JsonPrimitive("p2"))), lists["projects"]!!["localIds"])
        assertEquals(JsonPrimitive(1), lists["projects"]!!["readerDroppedCount"])
        assertEquals(JsonArray(listOf(JsonPrimitive("u1"), JsonPrimitive("u2"))), lists["users"]!!["localIds"])
        assertEquals(JsonPrimitive(0), lists["users"]!!["readerDroppedCount"])
        assertEquals(JsonPrimitive("pendingWrites"), lists["operatives"]!!["skipped"])
        assertEquals(JsonPrimitive("awaitingServerSnapshot"), lists["bookings"]!!["skipped"])
        // No screen listens to clients: the rulebook records it as not listening.
        assertEquals(JsonPrimitive("notListening"), lists["clients"]!!["skipped"])
        // Only the compared lists were counted, each with the listener's own query.
        assertEquals(listOf(plan("projects"), ParityQuery.Users("org-1")), s.server.counted)
        // Nothing differed: no second look, no reload, one log entry kept on this phone.
        assertTrue(s.engine.inputs("dataParityConfirm").isEmpty())
        assertEquals(1, s.monitor.log.value.size)
        assertEquals(s.monitor.log.value, s.log.saved["org-1"])
        val entryInput = s.engine.inputs("dataParityLogEntry").single()[0].jsonObject
        assertEquals(JsonPrimitive("manual"), entryInput["trigger"])
        assertEquals(JsonNull, entryInput["recheck"])
        assertFalse(s.monitor.isRunning.value)
    }

    @Test fun writesConfirmedInTimeAreCompared() = runTest {
        val s = setup()
        listen(s.ledger, "operatives", plan("operatives"), FakeListener(rows("o1", pending = true)))
        s.server.settled = true
        s.monitor.run("manual")
        val lists = listsOf(s.engine.inputs("dataParityCheck").single())
        assertNull(lists["operatives"]!!["skipped"])
    }

    @Test fun aPlanReadingSingleDocumentsIsNotCounted() = runTest {
        val s = setup()
        val query = ParityQuery.Plan("org-1", listOf(PlannedQuery.Documents("projects", listOf("p1"))), null)
        listen(s.ledger, "projects", query, FakeListener(rows("p1")))
        s.monitor.run("manual")
        assertEquals(JsonPrimitive("documentReads"), listsOf(s.engine.inputs("dataParityCheck").single())["projects"]!!["skipped"])
        assertTrue(s.server.counted.isEmpty())
    }

    @Test fun aConfirmedMismatchReloadsTheListenerAndChecksAgain() = runTest {
        val s = setup(
            first = result(listOf("operatives"), "first"),
            second = result(listOf("operatives"), "second"),
            confirmed = result(listOf("operatives"), "confirmed"),
            recheck = result(emptyList(), "recheck"),
        )
        val operatives = FakeListener(rows("o1"))
        listen(s.ledger, "operatives", plan("operatives"), operatives)
        assertEquals(1, operatives.attached)

        backgroundScope.launch { s.monitor.run("timer") }
        runCurrent()
        // The second look waits the rulebook's delay and compares only the list that differed.
        assertEquals(1, s.engine.inputs("dataParityCheck").size)
        advanceTimeBy(5_001)
        assertEquals(listOf("operatives"), listsOf(s.engine.inputs("dataParityCheck")[1]).keys.toList())
        val confirm = s.engine.inputs("dataParityConfirm").single()[0].jsonObject
        assertEquals(JsonPrimitive("first"), confirm["first"]!!.jsonObject["tag"])
        assertEquals(JsonPrimitive("second"), confirm["confirm"]!!.jsonObject["tag"])
        // Heal: the listener is removed and attached again, then the list is checked again after it settles.
        runCurrent()
        assertEquals(2, operatives.attached)
        advanceTimeBy(3_001)
        assertEquals(3, s.engine.inputs("dataParityCheck").size)
        val entry = s.engine.inputs("dataParityLogEntry").single()[0].jsonObject
        assertEquals(JsonPrimitive("timer"), entry["trigger"])
        assertEquals(JsonPrimitive("confirmed"), entry["first"]!!.jsonObject["tag"])
        assertEquals(JsonPrimitive("recheck"), entry["recheck"]!!.jsonObject["tag"])
        assertEquals(1, s.log.saved["org-1"]!!.size)
    }

    @Test fun aMismatchTheSecondLookDoesNotFindIsNotReloaded() = runTest {
        val s = setup(
            first = result(listOf("operatives"), "first"),
            second = result(emptyList(), "second"),
            confirmed = result(emptyList(), "confirmed"),
        )
        val operatives = FakeListener(rows("o1"))
        listen(s.ledger, "operatives", plan("operatives"), operatives)
        backgroundScope.launch { s.monitor.run("open") }
        advanceTimeBy(10_000)
        assertEquals(1, operatives.attached)
        assertEquals(2, s.engine.inputs("dataParityCheck").size)
        assertEquals(JsonNull, s.engine.inputs("dataParityLogEntry").single()[0].jsonObject["recheck"])
    }

    @Test fun notDueOrNoRulebookAnswerRecordsNothing() = runTest {
        val s = setup(due = false)
        s.monitor.run("timer")
        assertTrue(s.engine.inputs("dataParityCheck").isEmpty())
        assertTrue(s.log.saved.isEmpty())

        val t = setup()
        t.engine.answers.remove("dataParityCheck")
        t.monitor.run("manual")
        assertTrue(t.engine.inputs("dataParityLogEntry").isEmpty())
        assertTrue(t.log.saved.isEmpty())
        assertFalse(t.monitor.isRunning.value)
    }

    @Test fun dueIsAskedWithTheLastCheckAndTheConnection() = runTest {
        val s = setup()
        s.log.saved["org-1"] = listOf(JsonObject(mapOf("atMs" to JsonPrimitive(123_000))))
        s.online.value = false
        s.monitor.start()
        advanceTimeBy(20_001)
        val due = s.engine.inputs("dataParityCheckDue").single()[0].jsonObject
        assertEquals(JsonPrimitive("open"), due["trigger"])
        assertEquals(123_000L, due["lastCheckedMs"]!!.jsonPrimitive.content.toLong())
        assertEquals(JsonPrimitive(false), due["online"])
    }

    @Test fun triggersOpenTimerForegroundAndCheckNow() = runTest {
        val s = setup()
        s.monitor.start()
        s.monitor.start() // once per session
        // The first start is the "open" check, not a return to the foreground.
        s.monitor.foregroundChanged(true)
        runCurrent()
        assertTrue(s.engine.inputs("dataParityCheckDue").isEmpty())
        advanceTimeBy(20_001)
        assertEquals(listOf("open"), triggers(s))
        // In the background the timer does not run; coming back does.
        s.monitor.foregroundChanged(false)
        advanceTimeBy(600_001)
        assertEquals(listOf("open"), triggers(s))
        s.monitor.foregroundChanged(true)
        runCurrent()
        assertEquals(listOf("open"), triggers(s))
        advanceTimeBy(20_001)
        assertEquals(listOf("open", "foreground"), triggers(s))
        advanceTimeBy(600_000)
        assertEquals(listOf("open", "foreground", "timer"), triggers(s))
        s.monitor.checkNow()
        runCurrent()
        assertEquals(listOf("open", "foreground", "timer", "manual"), triggers(s))
    }

    @Test fun oneCheckAtATime() = runTest {
        val s = setup(first = result(listOf("operatives"), "first"), second = result(listOf("operatives"), "second"))
        listen(s.ledger, "operatives", plan("operatives"), FakeListener(rows("o1")))
        s.monitor.checkNow()
        runCurrent()
        assertTrue(s.monitor.isRunning.value)
        s.monitor.checkNow()
        runCurrent()
        assertEquals(1, s.engine.inputs("dataParityCheckDue").size)
        advanceTimeBy(10_000)
        assertFalse(s.monitor.isRunning.value)
    }

    @Test fun theForegroundCheckWaitsWhileTheListenersReattach() = runTest {
        val s = setup()
        s.monitor.start()
        advanceTimeBy(20_001)
        s.monitor.foregroundChanged(false)
        s.monitor.foregroundChanged(true)
        advanceTimeBy(19_000)
        assertEquals(listOf("open"), triggers(s))
        advanceTimeBy(1_001)
        assertEquals(listOf("open", "foreground"), triggers(s))
        // Gone again before the wait ended: no foreground check.
        s.monitor.foregroundChanged(false)
        s.monitor.foregroundChanged(true)
        advanceTimeBy(5_000)
        s.monitor.foregroundChanged(false)
        advanceTimeBy(20_000)
        assertEquals(listOf("open", "foreground"), triggers(s))
    }

    @Test fun checkNowWithNoLiveListHoldsTheListsAndComparesThem() = runTest {
        val live = MutableStateFlow(rows("o1", answered = false))
        var attached = 0
        val s = setup(keys = listOf("operatives"), listWaitMs = 20_000, holds = { ledger ->
            listOf(ledger.track("operatives", plan("operatives")) { attached++; live })
        })
        // No screen listens: a page is open and the tabs' lists have stopped.
        assertNull(s.ledger.snapshot("operatives"))
        s.monitor.checkNow()
        runCurrent()
        // The check holds the list itself and waits for its server answer before comparing.
        assertEquals(1, attached)
        assertTrue(s.engine.inputs("dataParityCheck").isEmpty())
        advanceTimeBy(5_000)
        assertTrue(s.engine.inputs("dataParityCheck").isEmpty())
        live.value = rows("o1", "o2")
        advanceTimeBy(1_000)
        val lists = listsOf(s.engine.inputs("dataParityCheck").single())
        assertNull(lists["operatives"]!!["skipped"])
        assertEquals(JsonArray(listOf(JsonPrimitive("o1"), JsonPrimitive("o2"))), lists["operatives"]!!["localIds"])
        assertEquals(listOf(plan("operatives")), s.server.counted)
        // Afterwards the list is let go.
        runCurrent()
        assertFalse(s.monitor.isRunning.value)
        assertNull(s.ledger.snapshot("operatives"))
    }

    @Test fun aHeldListWithNoServerAnswerInTimeIsComparedAsItIs() = runTest {
        val s = setup(keys = listOf("operatives"), listWaitMs = 20_000, holds = { ledger ->
            listOf(ledger.track("operatives", plan("operatives")) { FakeListener(rows("o1", answered = false)).open() })
        })
        s.monitor.checkNow()
        advanceTimeBy(19_000)
        assertTrue(s.engine.inputs("dataParityCheck").isEmpty())
        advanceTimeBy(1_500)
        assertEquals(JsonPrimitive("awaitingServerSnapshot"), listsOf(s.engine.inputs("dataParityCheck").single())["operatives"]!!["skipped"])
    }

    @Test fun theLogIsLoadedBeforeAnyCheckAndSavedAfterIt() = runTest {
        val s = setup()
        s.log.saved["org-1"] = listOf(JsonObject(mapOf("atMs" to JsonPrimitive(5))))
        // "Check now" before the session started the monitor still reads the log first, so it never saves over it.
        s.monitor.run("manual")
        assertEquals(2, s.log.saved["org-1"]!!.size)
        assertEquals(s.monitor.log.value, s.log.saved["org-1"])
        assertEquals(5L, s.engine.inputs("dataParityCheckDue").single()[0].jsonObject["lastCheckedMs"]!!.jsonPrimitive.content.toLong())
    }

    private fun triggers(s: Setup) = s.engine.inputs("dataParityCheckDue").map { it[0].jsonObject["trigger"]!!.jsonPrimitive.content }

    // MARK: Ledger

    @Test fun ledgerHoldsTheNewestLiveListenerAndForgetsItWhenItStops() = runTest {
        val ledger = DataParityLedger()
        assertNull(ledger.snapshot("tasks"))
        val a = backgroundScope.launch { ledger.track("tasks", plan("tasks")) { FakeListener(rows("t1")).open() }.collect { } }
        runCurrent()
        assertEquals(listOf("t1"), ledger.snapshot("tasks")!!.ids)
        val b = backgroundScope.launch { ledger.track("tasks", plan("tasks")) { FakeListener(rows("t1", "t2")).open() }.collect { } }
        runCurrent()
        assertEquals(listOf("t1", "t2"), ledger.snapshot("tasks")!!.ids)
        b.cancel()
        runCurrent()
        assertEquals(listOf("t1"), ledger.snapshot("tasks")!!.ids)
        a.cancel()
        runCurrent()
        assertNull(ledger.snapshot("tasks"))
    }

    @Test fun ledgerReaderNoteFollowsTheRows() = runTest {
        val ledger = DataParityLedger()
        val listener = FakeListener(rows("p1", "INITIAL-PLACEHOLDER"))
        backgroundScope.launch { ledger.track("projects", plan("projects")) { listener.open() }.collect { } }
        runCurrent()
        assertNull(ledger.snapshot("projects")!!.readerKeptIds)
        // A note for other rows is not this listener's.
        ledger.noteReader("projects", listOf("p9"), listOf("p9"))
        assertNull(ledger.snapshot("projects")!!.readerKeptIds)
        ledger.noteReader("projects", listOf("INITIAL-PLACEHOLDER", "p1"), listOf("p1"))
        assertEquals(listOf("p1"), ledger.snapshot("projects")!!.readerKeptIds)
        // Reload: a fresh listener starts with nothing noted and no server answer yet.
        listener.rows = rows("p1", "p2", answered = false)
        ledger.reload("projects")
        runCurrent()
        assertEquals(2, listener.attached)
        val held = ledger.snapshot("projects")!!
        assertEquals(listOf("p1", "p2"), held.ids)
        assertNull(held.readerKeptIds)
        assertFalse(held.serverAnswered)
    }
}
