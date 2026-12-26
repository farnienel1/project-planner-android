package us.projectplanner.android.ui.site

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.HttpClient
import us.projectplanner.android.data.JobCreatedNotices
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.PostcodeLookup
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.SiteMapUnplacedJob
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.endAll

/** Each visit to the site map starts as the iPhone's: what the last one had switched on or tapped is gone (#815). */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteMapVisitTest {
    @Test fun aNewVisitHasNoJobChosenNoPinPageAndCompletedJobsHidden() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val editor = JobEditor(
            NoAnswers, FirestoreWriter(NoAnswers, NoWrites, PendingWrites()), OfflineGate(NoAnswers), MutableStateFlow(true),
            JobCreatedNotices { error("nothing is saved here") }, backgroundScope,
        )
        val model = SiteMapViewModel(editor, PostcodeLookup(NoAnswers, folder = null, http = HttpClient { _, _, _ -> error("no network here") }), ReadRetries())
        try {
            backgroundScope.launch { model.ui.collect {} }
            val job = SiteMapUnplacedJob("j2", "projects", "P-2", "Low Road", "", "No address", lookupFailed = false, canSetPin = true)
            model.showCompleted(true)
            model.select("j1")
            model.askPin(job)
            assertEquals(SiteMapUi(PageState.Loading, completed = true, selected = "j1", pin = SiteMapPinDraft(job)), model.ui.value)
            model.startAgain()
            assertEquals(SiteMapUi(PageState.Loading), model.ui.value)
        } finally {
            endAll(listOf(model))
            Dispatchers.resetMain()
        }
    }

    /** Known issue #1241: the card's figures are worked out again after some seconds away, and do not blink back to loading. */
    @Test fun theSameJobsFiguresStandWhileTheyAreWorkedOutAgain() = runTest {
        val last = LastAnswer<Any, String>()
        val first = PageState.Ready("9:00")
        assertEquals(listOf(PageState.Loading, first), last.over("j1", flowOf(first)).toList())
        assertEquals(first, last.of("j1"))
        assertEquals(listOf(first, first, PageState.Ready("9:15")), last.over("j1", flowOf(PageState.Loading, PageState.Ready("9:15"))).toList())
        assertEquals("another job", listOf(PageState.Loading), last.over("j2", flowOf(PageState.Loading)).toList().distinct())
        last.over("j1", flowOf(PageState.RulesUnavailable)).toList()
        assertEquals(PageState.Loading, last.of("j1"))
    }

    private object NoAnswers : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("not canned: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private object NoWrites : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = null
    }
}
