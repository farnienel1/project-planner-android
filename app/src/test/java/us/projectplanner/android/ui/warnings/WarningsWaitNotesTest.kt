package us.projectplanner.android.ui.warnings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WarningsWaitNote

/**
 * The note while Warnings has not finished its first scan (`warningsWaitNote`, 1.196.0, P465): what the rule is told of the page,
 * and when it is asked again. A stand-in answers; the real one: `WarningsWaitRulesTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsWaitNotesTest {
    private val asked = mutableListOf<JsonObject>()
    private val constants = mutableMapOf("WARNINGS_WEAK_SIGNAL_SECONDS" to 10, "WARNINGS_WAIT_RECHECK_SECONDS" to 1)
    private val engine = object : RulebookEngine {
        override val state = MutableStateFlow<EngineState>(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            check(function == "warningsWaitNote")
            val input = args[0].jsonObject.also { asked += it }
            fun yes(name: String) = input.getValue(name).jsonPrimitive.boolean
            val weak = yes("online") && !yes("liveScanDone") && yes("waitingForServer") && !yes("refreshing") && input.getValue("waitedSeconds").jsonPrimitive.long >= 10
            return RuleAnswer.Value(JsonObject(mapOf("kind" to JsonPrimitive(if (weak) "weakSignal" else "updating"), "text" to JsonPrimitive(if (weak) "WEAK" else ""))))
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call ->
            check(call.constant)
            constants[call.function]?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("none")
        }
    }
    private val waiting = WarningsWait(online = true, liveScanDone = false, waitingForServer = true, refreshing = false, savedListShown = false)
    private val weak = WarningsWaitNote("weakSignal", "WEAK")

    @Test fun theNoteComesAfterTheWaitAndGoesWithTheScan() = runTest {
        val page = MutableStateFlow(waiting)
        val seen = mutableListOf<WarningsWaitNote?>()
        val job = launch { WarningsWaitNotes(engine, "Europe/London", testTimeSource).of(page).toList(seen) }
        runCurrent()
        assertEquals("nothing to say yet", listOf(null), seen)
        // A change of the page asks at once, and the wait goes on from where it was.
        advanceTimeBy(6_000)
        page.value = waiting.copy(savedListShown = true)
        runCurrent()
        advanceTimeBy(3_999)
        assertEquals(listOf(null), seen)
        advanceTimeBy(2)
        assertEquals(listOf(null, weak), seen)
        assertEquals("asked on opening, on the change and at ten seconds", listOf(0L, 6L, 10L), asked.map { it.getValue("waitedSeconds").jsonPrimitive.long })
        advanceTimeBy(3_000)
        assertEquals("then every second", listOf(11L, 12L, 13L), asked.drop(3).map { it.getValue("waitedSeconds").jsonPrimitive.long })
        page.value = waiting.copy(liveScanDone = true, waitingForServer = false)
        runCurrent()
        assertEquals(listOf(null, weak, null), seen)
        val before = asked.size
        advanceTimeBy(60_000)
        assertEquals("the scan is done: not asked again", before, asked.size)
        job.cancel()
    }

    /** Nothing but time can change it only while the page waits for the server; and without the rule's seconds none are made up. */
    @Test fun itIsAskedAgainOnlyWhileItCanChange() = runTest {
        for (page in listOf(waiting.copy(online = false), waiting.copy(waitingForServer = false), waiting.copy(refreshing = true))) {
            asked.clear()
            val job = launch { WarningsWaitNotes(engine, "Europe/London", testTimeSource).of(MutableStateFlow(page)).toList(mutableListOf()) }
            advanceTimeBy(60_000)
            assertEquals("$page", 1, asked.size)
            job.cancel()
        }
        constants -= "WARNINGS_WEAK_SIGNAL_SECONDS"
        asked.clear()
        val job = launch { WarningsWaitNotes(engine, "Europe/London", testTimeSource).of(MutableStateFlow(waiting)).toList(mutableListOf()) }
        advanceTimeBy(60_000)
        assertEquals(1, asked.size)
        job.cancel()
    }

    /** A list from this phone's copy alone is a saved one, without a time that could be too new; an empty one is not shown as one. */
    @Test fun whatTheRuleIsToldOfThePage() = runTest {
        val row = NoticeRow("q1", NoticeRow.QUALIFICATION, "2026-12-21", "Qualification expired", "x")
        fun ready(cacheOnly: Boolean, vararg rows: NoticeRow) = WarningsState.Ready(rows.toList(), emptyList(), null, fromCache = cacheOnly, failedSources = 0, cacheOnly = cacheOnly)
        fun of(scan: WarningsState?, list: WarningsState.Ready?, refreshing: Boolean = false) = WarningsWait.of(scan, list, online = true, refreshing = refreshing)
        assertEquals("no answer from the scan yet: it is working, not waiting", waiting.copy(waitingForServer = false), of(null, null))
        assertEquals(waiting, of(WarningsState.Loading, null))
        val saved = ready(cacheOnly = true, row)
        assertEquals(waiting.copy(savedListShown = true), of(saved, saved))
        val none = ready(cacheOnly = true)
        assertEquals(waiting, of(none, none))
        val live = ready(cacheOnly = false, row)
        assertEquals(waiting.copy(liveScanDone = true, waitingForServer = false), of(live, live))
        // A refresh keeps the list that is there; the new scan has said nothing yet.
        assertEquals(waiting.copy(liveScanDone = true, waitingForServer = false, refreshing = true), of(null, live, refreshing = true))
        assertEquals("a failed read is not a weak signal", waiting.copy(waitingForServer = false), of(WarningsState.RulesUnavailable("users"), null))

        for ((page, savedAt) in listOf(waiting to "null", waiting.copy(savedListShown = true) to "not known")) {
            asked.clear()
            val job = launch { WarningsWaitNotes(engine, "Europe/London", testTimeSource).of(MutableStateFlow(page)).toList(mutableListOf()) }
            runCurrent()
            assertEquals(savedAt, asked.single().getValue("savedAt").jsonPrimitive.content)
            job.cancel()
        }
    }
}
