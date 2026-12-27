package us.projectplanner.android.ui.pay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.OvertimeActions
import us.projectplanner.android.data.OvertimeChoices
import us.projectplanner.android.data.OvertimePage
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.OvertimeEarlyWarning
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * "This period hasn't ended yet" before Generate overtime report (RULEBOOK §25, 1.194.2): asked, answered and left as the page's
 * buttons drive it. The answers are hand-canned; the real ones: `OvertimeReportCheckRulesTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OvertimeEarlyReportTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject
    private val question = obj("""{"title":"This period hasn't ended yet","message":"It runs on.","confirm":"Generate anyway","cancel":"Cancel"}""")

    /** [early]: the answer to `overtimeReportEarlyWarning`; null: none. */
    private inner class Engine(var early: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        /** Set: the question's answer waits for it. */
        var held: CompletableDeferred<Unit>? = null
        private val canned = mapOf<String, JsonElement>(
            "dayKeyInOrganizationZone" to JsonPrimitive("2026-12-11"), "offlineAvailability" to JsonPrimitive("onlineOnly"), "syncWriteAllowed" to JsonPrimitive(true),
            "writeMetadataFields" to obj("""{"updatedFrom":"android"}"""), "personSignatureName" to JsonPrimitive("Pat Paye"),
            "overtimeReportSnapshot" to obj("""{"userId":"u1","rangeStart":"2026-11-26","rangeEnd":"2026-12-25"}"""),
            "newRecordSaveOutcome" to JsonPrimitive("saved"), "parseOvertimeReportDocument" to obj("""{"id":"new"}"""),
            "overtimeGenerateReady" to obj("""{"ready":true,"message":null}"""), "overtimeReportCheck" to JsonPrimitive("upToDate"), "overtimeReportRows" to obj("""{"totalValue":"2h"}"""),
        )
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            if (it.function == "overtimeReportEarlyWarning") held?.await()
            (if (it.function == "overtimeReportEarlyWarning") early else canned[it.function])?.let(RuleAnswer::Value) ?: RuleAnswer.NoAnswer("test: ${it.function}")
        }
        fun questions() = asked.filter { it.function == "overtimeReportEarlyWarning" }.map { it.args.toString() }
    }

    /** Keeps what was written; the server's answer waits until the test gives it. */
    private class Sink : WriteSink {
        val saved = mutableListOf<String>()
        val waiting = mutableListOf<(Throwable?) -> Unit>()
        override val serverTimestamp: Any = "NOW"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no update")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) { saved += path; waiting += onComplete }
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no transaction")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no batch")
        override fun errorCode(error: Throwable): String? = null
        fun answer() { waiting.forEach { it(null) }; waiting.clear() }
    }

    private fun TestScope.page(engine: Engine, sink: Sink, mine: Boolean = true): OvertimeController {
        val page = OvertimePage(personId = "u1", personName = "Pat Paye", visible = true, mine = mine, rangeStart = "2026-11-26", rangeEnd = "2026-12-25", rangeTitle = "26 Nov – 25 Dec")
        val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", obj("""{"id":"u1"}"""), JsonObject(emptyMap()))
        val online = MutableStateFlow(true)
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = CoroutineScope(backgroundScope.coroutineContext + dispatcher)
        val writer = FirestoreWriter(engine, sink, PendingWrites())
        val actions = OvertimeActions(engine, session, writer, NewRecordSaver(engine, writer, scope), OfflineGate(engine), online, nowMs = { 1_796_990_400_000L }, savedReports = { _, _ -> emptyList() })
        val controller = OvertimeController(engine, OvertimeChoices(engine), actions, scope, flowOf(PayLoad.Ready(page, offline = false)), online)
        backgroundScope.launch(dispatcher) { controller.state.collect { } }
        runCurrent()
        return controller
    }

    private fun TestScope.tap(action: () -> Unit) { action(); runCurrent() }

    @Test fun aRunningPeriodAsksAndSavesNothingUntilGenerateAnyway() = runTest {
        val engine = Engine(question)
        val sink = Sink()
        val page = page(engine, sink)
        tap(page::generate)
        assertEquals(OvertimeEarlyWarning("This period hasn't ended yet", "It runs on.", "Generate anyway", "Cancel"), page.state.value.early)
        assertEquals("the page's last day, and the company's day", listOf("""[{"rangeEnd":"2026-12-25","todayKey":"2026-12-11"}]"""), engine.questions())
        assertTrue("nothing is saved by asking", sink.saved.isEmpty())
        assertEquals("and the page can be used", false to null, page.state.value.let { it.busy to it.message })

        // Pressed twice before the question has gone: one report.
        page.generateAnyway()
        page.generateAnyway()
        runCurrent()
        page.generateAnyway()
        runCurrent()
        assertNull(page.state.value.early)
        assertEquals(1, sink.saved.size)
        sink.answer()
        runCurrent()
        assertEquals(OvertimeMessage.Kind.ReportSaved, page.state.value.message)
        assertEquals("its PDF is shared as before", "2026-11-26", page.state.value.share?.start)
        assertEquals("asked once", 1, engine.questions().size)
    }

    @Test fun cancelLeavesThePageAsItWas() = runTest {
        val sink = Sink()
        val page = page(Engine(question), sink)
        val before = page.state.value
        tap(page::generate)
        tap(page::dismissEarly)
        assertEquals(before, page.state.value)
        // What was asked before is answered: "Generate anyway" pressed after Cancel is nothing.
        tap(page::generateAnyway)
        assertTrue(sink.saved.isEmpty())
        // Asked again at the next press.
        tap(page::generate)
        assertEquals("Cancel", page.state.value.early?.cancel)
    }

    @Test fun aPeriodThatHasEndedIsSavedAtOnce() = runTest {
        val sink = Sink()
        val page = page(Engine(JsonNull), sink)
        page.generate()
        page.generate()
        runCurrent()
        assertNull(page.state.value.early)
        assertEquals(1, sink.saved.size)
    }

    @Test fun withoutTheRulebooksAnswerNothingIsSaved() = runTest {
        val sink = Sink()
        val engine = Engine(null)
        val page = page(engine, sink)
        tap(page::generate)
        assertEquals(OvertimeMessage.Kind.RulesUnavailable, page.state.value.message)
        assertEquals(false to null, page.state.value.let { it.busy to it.early })
        assertTrue(sink.saved.isEmpty())
        engine.early = JsonNull
        tap(page::generate)
        assertEquals("tried again", 1, sink.saved.size)
    }

    /** The question belongs to the page it was asked on: closed, open or not answered yet, it never waits at the next visit. */
    @Test fun theQuestionGoesWithThePage() = runTest {
        val sink = Sink()
        val open = page(Engine(question), sink)
        tap(open::generate)
        tap(open::startAgain)
        assertNull(open.state.value.early)

        for (early in listOf(question, JsonNull)) {
            val engine = Engine(early).apply { held = CompletableDeferred() }
            val page = page(engine, sink)
            tap(page::generate)
            assertTrue("one question at a time", page.state.value.busy)
            tap(page::generate)
            tap(page::startAgain)
            assertEquals("not busy at the next visit", false, page.state.value.busy)
            engine.held!!.complete(Unit)
            runCurrent()
            assertEquals(1, engine.questions().size)
            assertEquals(false to null, page.state.value.let { it.busy to it.early })
        }
        assertTrue("and nothing is saved by itself", sink.saved.isEmpty())
    }

    @Test fun sharingASavedReportNeverAsks() = runTest {
        val engine = Engine(question)
        val page = page(engine, Sink())
        tap { page.share(obj("""{"totalValue":"2h"}""")) }
        assertEquals("2026-12-25", page.state.value.share?.end)
        assertTrue(engine.questions().isEmpty())
    }

    @Test fun somebodyElsesReportIsRefusedWithoutAQuestion() = runTest {
        val engine = Engine(question)
        val sink = Sink()
        val page = page(engine, sink, mine = false)
        tap(page::generate)
        assertEquals(OvertimeMessage.Kind.NotAllowed, page.state.value.message)
        assertTrue(engine.questions().isEmpty() && sink.saved.isEmpty())
    }
}
