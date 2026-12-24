package us.projectplanner.android.ui.legal

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.LegalPackWriter
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** The terms page is one for the whole app: what came of one person's acceptance is never said to the next. */
@OptIn(ExperimentalCoroutinesApi::class)
class LegalTermsViewModelTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** Answers nothing, once [answers] is complete. */
    private class Engine(val answers: CompletableDeferred<Unit>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            answers.await()
            return RuleAnswer.NoAnswer("no engine")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = error("no write")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun errorCode(error: Throwable): String? = null
    }

    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))

    @Test fun theFormerPersonsAnswerIsNotShownToTheNext() = runTest {
        val answers = CompletableDeferred<Unit>()
        val engine = Engine(answers)
        val vm = LegalTermsViewModel(LegalPack("", "", "", "1", "", documents = emptyList()), LegalPackWriter(engine, FirestoreWriter(engine, NoSink, PendingWrites())))
        vm.keepFor("u1")
        vm.welcome(session, isSuperAdmin = false) {}
        runCurrent()
        assertTrue(vm.ui.value.saving)
        vm.keepFor("u2")
        answers.complete(Unit)
        runCurrent()
        assertEquals(LegalTermsUi(userId = "u2"), vm.ui.value)
    }
}
