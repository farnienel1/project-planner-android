package us.projectplanner.android.ui.pay

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.RulebookStamp

/** The words of "Generate Timesheet" ([ownDocumentWords]): without one of them there is no button, so they are asked for again. */
class OwnDocumentWordsTest {
    private class Engine(var silent: String?) : RulebookEngine {
        var asks = 0
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Ready(RulebookStamp("test", ""), 0))
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == "TIMESHEET_GENERATE_LABEL") asks++
            return if (function == silent) RuleAnswer.NoAnswer("silent") else RuleAnswer.Value(JsonPrimitive(function))
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun tryAgainAsksForTheButtonsWordsAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val engine = Engine(silent = "TIMESHEET_SHARE_LABEL")
        val seen = mutableListOf<OwnDocumentWords?>()
        backgroundScope.launch { engine.ownDocumentWords(retries.asked).collect { seen += it } }
        assertEquals(listOf<OwnDocumentWords?>(null), seen)
        engine.silent = null
        retries.askAndWait()
        assertEquals(OwnDocumentWords("TIMESHEET_GENERATE_LABEL", "TIMESHEET_GENERATED_TITLE", "TIMESHEET_SHARE_LABEL", "TIMESHEET_UTR_BLANK_MESSAGE"), seen.last())
        retries.askAndWait()
        assertEquals("answered: not asked again", 2, engine.asks)
    }

    /** What "Generate Timesheet" said, asked or made at the last visit is not shown at the next one; one being made is. */
    @Test fun theNextVisitStartsWithoutTheLastAnswer() {
        val left = OwnDocumentUi("org1/u1/t1", message = "Could not make the PDF")
        for (ui in listOf(left, left.copy(message = null, blankUtr = true), left.copy(message = null, made = File("timesheet.pdf")))) assertEquals(OwnDocumentUi(), ui.closed())
        val making = OwnDocumentUi("org1/u1/t1", busy = true)
        assertEquals(making, making.closed())
    }
}
