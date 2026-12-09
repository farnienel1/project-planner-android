package us.projectplanner.android.data.offline

import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites

class OutboxSyncTest {
    @Test fun aPassRunsOnlyWhenOnlineWithSomeoneSignedIn() = runTest(UnconfinedTestDispatcher()) {
        val engine = CannedEngine(cannedOfflineRules)
        val sink = FakeSink()
        val store = OutboxStore(engine, MemoryOutboxFile())
        val replayer = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine)
        val online = MutableStateFlow(false)
        val uid = MutableStateFlow<String?>(null)
        val scope = TestScope(testScheduler)
        OutboxSync(online, uid, replayer).start(scope)

        store.enqueue(partialEntry(id = "a"))
        uid.value = "u1"
        scope.testScheduler.runCurrent()
        assertEquals(0, sink.written.size) // offline

        online.value = true
        scope.testScheduler.runCurrent()
        assertEquals(1, sink.written.size)

        store.enqueue(partialEntry(id = "b"))
        online.value = false
        uid.value = null
        online.value = true
        scope.testScheduler.runCurrent()
        assertEquals(1, sink.written.size) // signed out

        uid.value = "u1"
        scope.testScheduler.runCurrent()
        assertEquals(2, sink.written.size)
        scope.coroutineContext.cancelChildren()
    }
}
