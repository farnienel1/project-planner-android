package us.projectplanner.android.ui.pay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
import org.junit.Test
import us.projectplanner.android.data.OvertimeActions
import us.projectplanner.android.data.OvertimeChoices
import us.projectplanner.android.data.OvertimeLineItem
import us.projectplanner.android.data.OvertimePage
import us.projectplanner.android.data.OvertimeWork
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
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The overtime ⚙ as the page drives it (rulebook 1.167.0): it opens at what the rulebook says (for whoever decides, at what the
 * person asked for), and a change the rulebook refuses is said in its words and never kept. The answers are hand-canned; the real
 * ones: `OvertimeQuarterHourRulesTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OvertimeCogControllerTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val refused = "Start and finish times go in quarter hours (for example 07:30 or 07:45)."
    private val booking = obj("""{"id":"b1","collection":"bookings","workStartTime":"07:30","workEndTime":"17:00"}""")
    private val requestLine = obj("""{"bookingId":"b1","action":"edit","proposedStart":"07:10","proposedEnd":"18:50","proposedMultiplier":1.5}""")
    private val line = OvertimeLineItem(obj("""{"bookingId":"b1","collection":"bookings"}"""), booking, "request")

    /** The answers the ⚙ needs; [answers] on top, one of them null for "no answer". */
    private inner class Engine(private val answers: Map<String, JsonElement?>) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        /** Set: the answer to this function waits for the second. */
        var held: Pair<String, CompletableDeferred<Unit>>? = null
        val choice = obj("""{"mark":"none","edit":{"start":"07:15","end":"18:50","multiplier":2}}""")
        private val canned = mapOf<String, JsonElement?>(
            "overtimeRateControl" to obj("""{"organizationLabel":"Organisation (×1.5)","steps":[1,1.5,2]}"""),
            "overtimeCogStart" to obj("""{"start":"07:10","end":"18:50","multiplier":1.5}"""),
            "bookingWheelTimes" to obj("""{"start":"07:15","end":"18:45","startMoved":true,"endMoved":true,"midnightFinish":false}"""),
            "formatOverviewHours" to JsonPrimitive("1.5"),
            "overtimeEditValidationError" to JsonNull,
            "formatPayePayrunDay" to JsonPrimitive("27 Nov"),
            "overtimeLineChoice" to JsonNull,
            "overtimeChoiceAfter" to choice,
        ) + answers
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            held?.let { (function, answer) -> if (function == it.function) answer.await() }
            canned[it.function]?.let { value -> RuleAnswer.Value(value) } ?: RuleAnswer.NoAnswer("test: ${it.function}")
        }

        /** The ⚙ choices asked for: (booking, request line, start). */
        fun saved() = asked.filter { it.function == "overtimeChoiceAfter" }.map { (it.args[1] as JsonObject).let { e -> Triple(e["booking"], e["requestLine"], e["start"]) } }

        /** The choice the last ✓ ✕ ⚙ started from; `JsonNull`: nothing was marked. */
        fun startedFrom() = asked.last { it.function == "overtimeChoiceAfter" }.args[0]
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "NOW"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun errorCode(error: Throwable): String? = null
    }

    /** The answer to every write waits in [waiting] until the test gives it. */
    private class HeldSink : WriteSink by NoSink {
        val waiting = mutableListOf<(Throwable?) -> Unit>()
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) { waiting += onComplete }
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) { waiting += onComplete }
    }

    /** What sending and withdrawing ask on the way to the write. */
    private val writes = mapOf<String, JsonElement?>(
        "offlineAvailability" to JsonPrimitive("onlineOnly"), "syncWriteAllowed" to JsonPrimitive(true), "writeMetadataFields" to obj("""{"updatedFrom":"android"}"""),
        "OVERTIME_NO_LINES_MESSAGE" to JsonPrimitive("Nothing to send"), "overtimeSubmitLines" to obj("""{"lines":[{"bookingId":"b1"}]}"""),
        "overtimeRequestWriteFields" to obj("""{"status":"pending"}"""), "overtimeRequestsSuperseded" to JsonArray(emptyList()),
        "overtimeRequestWithdrawWriteFields" to obj("""{"status":"withdrawn"}"""),
    )

    /** [job]: the page's own, which ends when the person signs out or changes company. */
    private fun TestScope.page(engine: Engine, sink: WriteSink = NoSink, job: Job = Job(backgroundScope.coroutineContext[Job]), mine: Boolean = true): OvertimeController {
        val page = OvertimePage(
            personId = "u1", personName = "Pat Paye", visible = true, mine = mine, rangeStart = "2026-11-26", rangeEnd = "2026-12-25", rangeTitle = "26 Nov – 25 Dec",
            organization = obj("""{"countryCode":"GB"}"""), timeZone = "Europe/London", requests = listOf(obj("""{"id":"r1"}""")),
        )
        val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", obj("""{"id":"u1"}"""), JsonObject(emptyMap()))
        val online = MutableStateFlow(true)
        val dispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = CoroutineScope(backgroundScope.coroutineContext + dispatcher + job)
        val writer = FirestoreWriter(engine, sink, PendingWrites())
        val actions = OvertimeActions(engine, session, writer, NewRecordSaver(engine, writer, scope), OfflineGate(engine), online)
        val controller = OvertimeController(engine, OvertimeChoices(engine), actions, scope, flowOf(PayLoad.Ready(page, offline = false)), online)
        backgroundScope.launch(dispatcher) { controller.state.collect { } }
        runCurrent()
        return controller
    }

    @Test fun whoeverDecidesOpensAtWhatWasAskedForAndSavesFromThere() = runTest {
        val engine = Engine(emptyMap())
        val page = page(engine)
        page.openDeciderCog(booking, requestLine)
        runCurrent()
        val cog = page.state.value.cog!!
        assertEquals(listOf("07:10", "18:50", 1.5, requestLine), listOf(cog.start.start, cog.start.end, cog.start.multiplier, cog.requestLine))

        page.saveCog("07:10", "18:50", 2.0)
        runCurrent()
        assertEquals(listOf(Triple(booking, requestLine, JsonPrimitive("07:10"))), engine.saved())
        assertNull(page.state.value.cog)
        assertNull(page.state.value.message)
    }

    @Test fun aRefusedTimeIsSaidAndNotKept() = runTest {
        val engine = Engine(mapOf("overtimeEditValidationError" to JsonPrimitive(refused)))
        val page = page(engine)
        page.openCog(line)
        runCurrent()
        page.saveCog("07:20", "17:00", null)
        runCurrent()
        assertEquals(OvertimeMessage.Text(refused), page.state.value.message)
        assertEquals("the choice stays as it was", emptyList<Any>(), engine.saved())
        // Their own line: nothing was asked for by anybody else.
        assertEquals(JsonNull, (engine.asked.single { it.function == "overtimeCogStart" }.args.single() as JsonObject)["requestLine"])
    }

    /** A manager's own line changes at once: `overtimeDirectWrites` refuses without a reason, so the rulebook is asked for it first. */
    @Test fun aDirectChangeIsCheckedOnItsBookingBeforeItIsSaved() = runTest {
        val direct = OvertimeLineItem(line.line, booking, OvertimeWork.DIRECT)
        fun RuleCall.action() = (args.single() as JsonObject)["action"]

        val refusing = Engine(mapOf("overtimeEditValidationError" to JsonPrimitive(refused)))
        val stopped = page(refusing)
        stopped.openCog(direct)
        runCurrent()
        stopped.saveCog("07:20", "17:00", null)
        runCurrent()
        assertEquals(OvertimeMessage.Text(refused), stopped.state.value.message)
        assertEquals(emptyList<Any>(), refusing.asked.filter { it.function == "overtimeDirectWrites" })
        // The booking's own times go with the question: one that stays as it was may be on any minute.
        assertEquals(
            Json.parseToJsonElement("""[{"start":"07:30","end":"17:00"}]"""),
            refusing.asked.last { it.function == "overtimeEditValidationError" }.args[1],
        )

        val allowing = Engine(mapOf(
            "offlineAvailability" to JsonPrimitive("onlineOnly"), "EDIT_OF_MISSING_DOCUMENT_MESSAGE" to JsonPrimitive("Gone"),
            "OVERTIME_LINE_STATE_LABELS" to obj("""{"reopened":"Changed"}"""), "overtimeDirectWrites" to JsonNull,
        ))
        val asked = page(allowing)
        asked.openCog(direct)
        runCurrent()
        asked.saveCog("07:15", "17:00", 2.0)
        runCurrent()
        assertEquals(obj("""{"action":"edit","start":"07:15","end":"17:00","multiplier":2.0}"""), allowing.asked.single { it.function == "overtimeDirectWrites" }.action())
        assertEquals(OvertimeMessage.Kind.NotAllowed, asked.state.value.message)
        assertEquals("never kept as a choice", emptyList<Any>(), allowing.saved())
    }

    @Test fun aChangeTheRulebookCannotCheckIsNotKept() = runTest {
        val engine = Engine(mapOf("overtimeEditValidationError" to null))
        val page = page(engine)
        page.openCog(line)
        runCurrent()
        page.saveCog("07:15", "17:00", null)
        runCurrent()
        assertEquals(OvertimeMessage.Kind.RulesUnavailable, page.state.value.message)
        assertEquals(emptyList<Any>(), engine.saved())
    }

    @Test fun withoutItsStartTheSheetStaysClosed() = runTest {
        val page = page(Engine(mapOf("overtimeCogStart" to null)))
        page.openCog(line)
        runCurrent()
        assertNull(page.state.value.cog)
        assertEquals(OvertimeMessage.Kind.RulesUnavailable, page.state.value.message)
    }

    /** The iPhone keeps the marks not sent, the open ⚙ and what was said in the view: they go with the page. */
    @Test fun theNextVisitStartsWithoutTheMarksNotSentAndWhatWasSaid() = runTest {
        val engine = Engine(emptyMap())
        val page = page(engine)
        repeat(2) { page.decide("b1", "tick"); runCurrent() }
        assertEquals("the second tap starts from the first", engine.choice, engine.startedFrom())
        page.openDeciderCog(booking, requestLine)
        runCurrent()
        assertEquals("b1", page.state.value.cog?.bookingId)

        page.startAgain()
        runCurrent()
        assertNull(page.state.value.cog)
        page.decide("b1", "tick")
        runCurrent()
        assertEquals("nothing is marked at the next visit", JsonNull, engine.startedFrom())

        val silent = page(Engine(mapOf("overtimeCogStart" to null)))
        silent.openCog(line)
        runCurrent()
        assertEquals(OvertimeMessage.Kind.RulesUnavailable, silent.state.value.message)
        silent.startAgain()
        runCurrent()
        assertNull(silent.state.value.message)
    }

    /** A right taken away, or a request that goes, in the moment before the tap (known issue 1061). */
    @Test fun aSaveTheAppDoesNotAllowSaysSo() = runTest {
        val taps = listOf<Triple<String, Boolean, (OvertimeController) -> Unit>>(
            Triple("Send for approval", false) { page -> page.send() },
            Triple("Withdraw request", false) { page -> page.withdraw("r1") },
            Triple("Withdraw a request that has gone", true) { page -> page.withdraw("gone") },
            Triple("Generate overtime report", false) { page -> page.generate() },
        )
        for ((what, mine, tap) in taps) {
            val page = page(Engine(writes), mine = mine)
            tap(page)
            runCurrent()
            assertEquals(what, OvertimeMessage.Kind.NotAllowed, page.state.value.message)
            assertEquals("$what: the buttons are free again", false, page.state.value.busy)
        }
    }

    private val direct = OvertimeLineItem(line.line, booking, OvertimeWork.DIRECT)

    /** ✕ or ⚙ was tapped and the page closed before the rulebook had answered. */
    @Test fun noSheetOrQuestionOpensByItselfAtTheNextVisit() = runTest {
        val taps = listOf<Pair<String, (OvertimeController) -> Unit>>(
            "overtimeCogStart" to { page -> page.openCog(line) },
            "overtimeStrikeOutcome" to { page -> page.cross(line) },
            "overtimeStrikeOutcome" to { page -> page.cross(direct) },
        )
        for ((asked, tap) in taps) for (closes in listOf(false, true)) {
            val engine = Engine(mapOf("overtimeStrikeOutcome" to obj("""{"kind":"delete","warning":{"title":"Remove this booking?"}}""")))
            val page = page(engine)
            val answer = CompletableDeferred<Unit>()
            engine.held = asked to answer
            tap(page)
            runCurrent()
            if (closes) page.startAgain()
            answer.complete(Unit)
            runCurrent()
            assertEquals("$asked, closed first: $closes", !closes, page.state.value.let { it.cog != null || it.confirm != null })
            assertNull(page.state.value.message)
        }
    }

    /** What was tapped just before the page closed: a mark goes with the page, a change that saves at once is still saved. */
    @Test fun afterThePageClosedAMarkIsDroppedAndAChangeAtOnceIsSaved() = runTest {
        val engine = Engine(mapOf(
            "offlineAvailability" to JsonPrimitive("onlineOnly"), "EDIT_OF_MISSING_DOCUMENT_MESSAGE" to JsonPrimitive("Gone"),
            "OVERTIME_LINE_STATE_LABELS" to obj("""{"reopened":"Changed"}"""), "overtimeDirectWrites" to JsonNull,
        ))
        val page = page(engine)
        fun closedBeforeTheAnswer(function: String, tap: () -> Unit) {
            val answer = CompletableDeferred<Unit>()
            engine.held = function to answer
            tap()
            runCurrent()
            page.startAgain()
            answer.complete(Unit)
            runCurrent()
        }
        closedBeforeTheAnswer("overtimeChoiceAfter") { page.decide("b1", "tick") }
        page.decide("b1", "tick")
        runCurrent()
        assertEquals("the first tap marked nothing", JsonNull, engine.startedFrom())

        for ((item, saves) in listOf(line to 0, direct to 1)) {
            page.openCog(item)
            runCurrent()
            val marked = engine.saved().size
            closedBeforeTheAnswer("overtimeEditValidationError") { page.saveCog("07:15", "17:00", 2.0) }
            assertEquals(item.mode, saves to marked, engine.asked.count { it.function == "overtimeDirectWrites" } to engine.saved().size)
        }
        assertEquals("and what came of it is told", OvertimeMessage.Kind.NotAllowed, page.state.value.message)
    }

    /** A save was still running when the page closed: once saved, the marks left there go too; not saved, they stay to try again. */
    @Test fun marksNotSentGoOnceTheSaveOfAClosedPageHasComeThrough() = runTest {
        for (failure in listOf(null, IllegalStateException("No"))) {
            val engine = Engine(writes)
            val sink = HeldSink()
            val page = page(engine, sink)
            page.decide("b1", "tick")
            runCurrent()
            page.withdraw("r1")
            runCurrent()
            page.share(obj("{}"))
            page.startAgain()
            runCurrent()
            assertEquals("still saving, and no report opens by itself", true to null, page.state.value.let { it.busy to it.share })
            sink.waiting.single()(failure)
            runCurrent()
            assertEquals(false, page.state.value.busy)
            page.decide("b1", "tick")
            runCurrent()
            assertEquals("refused with: $failure", if (failure == null) JsonNull else engine.choice, engine.startedFrom())
        }
    }

    /** "This period hasn't ended yet" was open while a change was being saved: it does not wait at the next visit. */
    @Test fun theReportQuestionGoesWithAPageThatIsStillSaving() = runTest {
        val sink = HeldSink()
        val page = page(Engine(writes + mapOf(
            "dayKeyInOrganizationZone" to JsonPrimitive("2026-12-11"),
            "overtimeReportEarlyWarning" to obj("""{"title":"This period hasn't ended yet","message":"It runs on.","confirm":"Generate anyway","cancel":"Cancel"}"""),
        )), sink)
        page.generate()
        runCurrent()
        assertEquals("Generate anyway", page.state.value.early?.confirm)
        page.withdraw("r1")
        runCurrent()
        page.startAgain()
        runCurrent()
        assertEquals("still saving, no question", true to null, page.state.value.let { it.busy to it.early })
        sink.waiting.single()(null)
        runCurrent()
        assertEquals("and none after it", false to null, page.state.value.let { it.busy to it.early })
    }

    /** Known issue 1262: the page's own work ends when the person signs out or changes company; the line manager is still told. */
    @Test fun whoeverDecidesIsToldAlsoWhenThePagesWorkEndsBeforeTheAnswer() = runTest {
        val engine = Engine(writes)
        val sink = HeldSink()
        val work = Job(backgroundScope.coroutineContext[Job])
        val page = page(engine, sink, work)
        page.send()
        runCurrent()
        fun told() = engine.asked.count { it.function == "overtimeRequestRecipients" }
        assertEquals("one request is on its way, nobody told yet", 1 to 0, sink.waiting.size to told())
        work.cancel()
        sink.waiting.single()(null)
        runCurrent()
        assertEquals(1, told())
    }
}
