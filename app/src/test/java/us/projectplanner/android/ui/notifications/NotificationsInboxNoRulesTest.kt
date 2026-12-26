package us.projectplanner.android.ui.notifications

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.data.NotificationReadWriter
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
import us.projectplanner.android.ui.nav.OpenPages
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes

/** "Couldn't load the rules — try again" under "Mark all read": until the inbox closes, however often it is drawn anew. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsInboxNoRulesTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** Gives no answer, once [asked] says so. */
    private class Engine(val asked: CompletableDeferred<Unit>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked.await()
            return RuleAnswer.NoAnswer("not canned")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private object Sink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun errorCode(error: Throwable): String? = null
    }

    private val none = JsonObject(emptyMap())
    private val session = Session("u1", "me@example.test", "o1", "Test", "Europe/London", "operative", none, none)
    private val row = InboxRow("n1", "general", "Title", "Message", null, 0L, isRead = false, destination = null)
    private val asked = CompletableDeferred<Unit>()
    private val pages = OpenPages()
    private val page = Page(Routes.NOTIFICATIONS)

    private fun TestScope.opened(): NotificationsInboxViewModel {
        val engine = Engine(asked)
        val reads = NotificationReadWriter(engine, FirestoreWriter(engine, Sink, PendingWrites()), MutableStateFlow(true), backgroundScope)
        val model = NotificationsInboxViewModel({ _, _, _ -> error("opened with lists of its own") }, reads)
        model.open(session, flowOf(AccountLoad.Ready(listOf(row))), flowOf(1))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.inbox.collect {} }
        pages.now(listOf(page))
        pages.startAgainAfter(model, backgroundScope) { it.route == Routes.NOTIFICATIONS }
        return model
    }

    @Test fun theLineStaysWhileTheInboxIsOpenAndGoesOnceItHasClosed() = runTest(UnconfinedTestDispatcher()) {
        val model = opened()
        asked.complete(Unit)
        model.markAllRead()
        advanceUntilIdle()
        assertEquals(true, model.markAllNoRules.value)
        // The phone is turned, or the session is read again: the page opens its view model once more.
        model.open(session, flowOf(AccountLoad.Ready(listOf(row))), flowOf(1))
        assertEquals("still being read", true, model.markAllNoRules.value)
        pages.now(emptyList())
        advanceUntilIdle()
        assertEquals("the next visit starts without it", false, model.markAllNoRules.value)
    }

    @Test fun anAnswerThatComesOnceTheInboxHasClosedIsNotSaidAtTheNextVisit() = runTest(UnconfinedTestDispatcher()) {
        val model = opened()
        model.markAllRead()
        pages.now(emptyList())
        advanceUntilIdle()
        asked.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, model.markAllNoRules.value)
    }
}
