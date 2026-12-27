package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

class OutboxReplayerTest {
    private val engine = CannedEngine(cannedOfflineRules)
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)

    private fun TestScope.replayer(e: CannedEngine = engine, s: OutboxStore = store) =
        OutboxReplayer(s, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), e, backgroundScope) { 42L }

    @Test fun nobodySignedInSendsNothing() = runTest {
        store.enqueue(partialEntry())
        assertEquals(ReplayReport(0, 0, 0), replayer().replay(null))
        assertTrue(sink.written.isEmpty())
        assertEquals(1, store.entries.value.size)
    }

    @Test fun aQueuedChangeIsSentAsAnOfflineReplayAndLeavesTheQueue() = runTest {
        store.enqueue(partialEntry(set = mapOf("firstName" to "Ann"), remove = listOf("nickname")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertEquals("Ann", fields["firstName"])
        assertEquals("DELETE", fields["nickname"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertTrue(store.entries.value.isEmpty())
        assertTrue("syncWriteAllowed" in engine.calls)
    }

    @Test fun aChangeWithoutMetadataIsSentWithoutIt() = runTest {
        store.enqueue(partialEntry(actionId = "notifications.own_toggles", withMetadata = false))
        replayer().replay("u1")
        assertEquals(setOf("firstName"), sink.written.single().second.keys)
    }

    /** Another account's change is never written as this one, never shown to it, and stays for its own account. */
    @Test fun anotherAccountsChangeIsNotWrittenNorShownAndStaysQueued() = runTest {
        store.enqueue(partialEntry(id = "theirs", userId = "u2"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 0, waiting = 1), r.replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf("theirs"), store.entries.value.map { it.id })
        assertTrue(r.refused.value.isEmpty())
        assertEquals(ReplayReport(1, 0, 0), r.replay("u2"))
    }

    /** A change that joins the queued one before the pass reaches it is sent with it, never dropped. */
    @Test fun aChangeJoinedDuringAPassIsSent() = runTest {
        store.enqueue(partialEntry(id = "first", path = "users/u1"))
        store.enqueue(partialEntry(id = "second", path = "users/u1/settings/x", set = mapOf("a" to "1")))
        sink.onUpdate = { path ->
            if (path == "users/u1") runBlocking {
                store.enqueue(partialEntry(id = "later", path = "users/u1/settings/x", set = mapOf("b" to "2")))
            }
        }
        replayer().replay("u1")
        val second = sink.written.single { it.first == "users/u1/settings/x" }.second
        assertEquals("1", second["a"])
        assertEquals("2", second["b"])
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aWriteFirestoreHoldsLeavesTheQueueAndIsNotSentAgain() = runTest {
        sink.answerAtOnce = null
        store.enqueue(partialEntry())
        val r = replayer()
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        r.replay("u1")
        assertEquals(1, sink.written.size)
    }

    @Test fun aLateFinalRefusalIsReported() = runTest {
        sink.answerAtOnce = null
        store.enqueue(partialEntry(id = "a"))
        val r = replayer()
        r.replay("u1")
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals("a", r.refused.value.single().entry.id)
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aLatePassingFailureGoesBackInTheQueue() = runTest {
        sink.answerAtOnce = null
        store.enqueue(partialEntry(id = "a"))
        val r = replayer()
        r.replay("u1")
        sink.finish!!(Refusal("unavailable"))
        testScheduler.runCurrent()
        assertTrue(r.refused.value.isEmpty())
        assertEquals(1, store.entries.value.single().attemptCount)
    }

    @Test fun aDeletedDocumentIsAFinalRefusalWithTheRulebooksMessage() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        store.enqueue(partialEntry(id = "a"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        assertEquals("This was deleted on another device.", r.refused.value.single().message)
    }

    @Test fun aPermissionRefusalIsFinalWhenTheRulebookSaysSo() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueue(partialEntry(id = "a"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        assertTrue("replayRefusedIsFinal" in engine.calls)
        // Firestore's own error text is not shown: the alert uses the app's fallback.
        assertNull(r.refused.value.single().message)
    }

    @Test fun aPassingFailureStaysQueuedAndCountsUntilTheLimit() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        store.enqueue(partialEntry(id = "a"))
        val r = replayer()
        repeat(OutboxReplayer.MAX_ATTEMPTS) { assertEquals(ReplayReport(0, 1, 0), r.replay("u1")) }
        assertEquals(OutboxReplayer.MAX_ATTEMPTS, store.entries.value.single().attemptCount)
        // At the limit it waits for Retry or Discard: not sent again.
        assertEquals(ReplayReport(0, 0, 0, waiting = 1), r.replay("u1"))
        assertEquals(OutboxReplayer.MAX_ATTEMPTS, sink.written.size)
        r.retry("a")
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
    }

    /** Firestore throws for a bad path: that entry counts a failed try; the next one is still sent. */
    @Test fun anErrorOnOneEntryNeverStopsThePass() = runTest {
        store.enqueue(partialEntry(id = "bad", path = "users/u1/odd"))
        store.enqueue(partialEntry(id = "good", path = "users/u2"))
        sink.onUpdate = { path -> if (path == "users/u1/odd") throw IllegalArgumentException("odd path") }
        assertEquals(ReplayReport(1, 1, 0), replayer().replay("u1"))
        assertEquals(listOf("bad"), store.entries.value.map { it.id })
        assertEquals(1, store.entries.value.single().attemptCount)
    }

    /** After a sign-out mid-pass, nothing more is sent for the old account. */
    @Test fun aSignOutStopsThePassForTheOldAccount() = runTest {
        store.enqueue(partialEntry(id = "a", path = "users/a"))
        store.enqueue(partialEntry(id = "b", path = "users/b"))
        val r = replayer()
        sink.onUpdate = { r.signedIn(null) }
        r.replay("u1")
        assertEquals(1, sink.written.size)
        // Theirs still, and nobody else sees it (1.190.0, point 46).
        assertEquals(listOf("b"), store.everyEntry.value.map { it.id })
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun discardRemovesAChangeUnsent() = runTest {
        store.enqueue(partialEntry(id = "a"))
        replayer().discard("a")
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun withoutARulebookAnswerThePassStopsAndNothingCounts() = runTest {
        val bare = CannedEngine(cannedOfflineRules - "syncWriteAllowed")
        val s = OutboxStore(bare, MemoryOutboxFile(), Dispatchers.Unconfined)
        s.enqueue(partialEntry(id = "a"))
        s.enqueue(partialEntry(id = "b", path = "users/other"))
        assertEquals(ReplayReport(0, 0, 0), replayer(bare, s).replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf(0, 0), s.entries.value.map { it.attemptCount })
        assertNull(s.entries.value.first().lastError)
    }

    @Test fun anOperationFromANewerBuildIsKeptAndNotCounted() = runTest {
        store.enqueue(partialEntry(id = "a").copy(operation = "bookingCreate"))
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertEquals(0, store.entries.value.single().attemptCount)
        assertTrue(sink.written.isEmpty())
    }

    /** The billing details' queued whole document is sent as a set (no merge), server-time `updatedAt`, no metadata. */
    @Test fun aQueuedWholeDocumentIsReplayedAsASet() = runTest {
        store.enqueue(wholeDocumentEntry(fields = mapOf("vatNumber" to "GB1", "utrNumber" to "", "updatedByUserId" to "u1")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("users/u1/private/taxIds", path)
        assertEquals(false, merge)
        assertEquals(mapOf("vatNumber" to "GB1", "utrNumber" to "", "updatedByUserId" to "u1", "updatedAt" to "SERVER_TIME"), fields)
        assertTrue(store.entries.value.isEmpty())
    }

    /** A queued ⚙ My list is sent as iOS `writeMyWorksPicks` writes it: a set-merge, server-time `updatedAt`, no metadata. */
    @Test fun aQueuedMyListIsReplayedAsASetMerge() = runTest {
        store.enqueue(myListEntry(ids = listOf("j1", "j2")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/worksListPicks/u1", path)
        assertEquals(true, merge)
        assertEquals(mapOf("projects" to listOf("j1", "j2"), "updatedAt" to "SERVER_TIME"), fields)
        assertTrue(store.entries.value.isEmpty())
    }

    /**
     * A set-merge never edits a missing document, so its refusal is read as a create's (`isCreate: true`). With the
     * 1.124.0 pack's `replayRefusedIsFinal` (node run: `{ code: 'not-found', isCreate: true }` → false), a not-found
     * stays queued and is tried again.
     */
    @Test fun aRefusedMyListReplayIsReadAsACreate() = runTest {
        val asked = mutableListOf<String>()
        val real = CannedEngine(
            cannedOfflineRules + ("replayRefusedIsFinal" to { a ->
                val o = a[0].jsonObject
                val code = o["code"]?.jsonPrimitive?.content
                val isCreate = o["isCreate"]?.jsonPrimitive?.content
                asked += "$code/$isCreate"
                JsonPrimitive(code == "permission-denied" || (isCreate == "false" && code == "not-found"))
            }),
        )
        val s = OutboxStore(real, MemoryOutboxFile(), Dispatchers.Unconfined)
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        s.enqueue(myListEntry(id = "a"))
        val r = replayer(real, s)
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertEquals(listOf("not-found/true"), asked)
        assertEquals(1, s.entries.value.single().attemptCount)
        assertTrue(r.refused.value.isEmpty())
    }

    // MARK: - A phone with no space left

    /** Each change is sent once in this run, whatever its answer, and the file follows as soon as there is space. */
    @Test fun onAFullPhoneNothingIsSentTwiceNorLost() = runTest {
        val file = MemoryOutboxFile()
        val s = OutboxStore(engine, file, Dispatchers.Unconfined)
        s.enqueue(partialEntry(id = "sent", path = "users/a"))
        s.enqueue(partialEntry(id = "refused", path = "users/b"))
        s.enqueue(partialEntry(id = "again", path = "users/c"))
        s.enqueue(partialEntry(id = "last", path = "users/d"))
        file.full = true
        sink.onUpdate = { path ->
            sink.answerAtOnce = when (path) {
                "users/b" -> Result.failure(Refusal("permission-denied"))
                "users/c" -> Result.failure(Refusal("unavailable"))
                else -> Result.success(Unit)
            }
        }
        val r = replayer(s = s)
        assertEquals(ReplayReport(2, 1, 1), r.replay("u1"))
        assertEquals(listOf("users/a", "users/b", "users/c", "users/d"), sink.written.map { it.first })
        assertEquals(listOf("refused"), r.refused.value.map { it.entry.id })
        assertEquals(listOf("again" to 1), s.entries.value.map { it.id to it.attemptCount })
        assertTrue(s.wasSent("sent"))
        // The next pass sends only the one that waits.
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertEquals("users/c", sink.written.drop(4).single().first)
        // Killed now, the file still holds all four: nothing is lost. With space again the next pass brings it up to date.
        fun saved() = OutboxStore(engine, MemoryOutboxFile(file.text), Dispatchers.Unconfined).also { runBlocking { it.load() } }.entries.value
        assertEquals(4, saved().size)
        file.full = false
        r.replay(null)
        s.load()
        assertEquals(s.entries.value, saved())
    }

    /** Refused late and to be tried again: it had left the queue, and it is back in it though the file cannot take it. */
    @Test fun aLateFailureOnAFullPhoneIsNotLost() = runTest {
        val file = MemoryOutboxFile()
        val s = OutboxStore(engine, file, Dispatchers.Unconfined)
        sink.answerAtOnce = null
        s.enqueue(partialEntry(id = "a"))
        replayer(s = s).replay("u1")
        assertTrue(s.entries.value.isEmpty())
        file.full = true
        sink.finish!!(Refusal("unavailable"))
        testScheduler.runCurrent()
        assertEquals(listOf("a"), s.entries.value.map { it.id })
    }
}
