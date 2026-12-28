package us.projectplanner.android.data.offline

import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.SyncFailedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

class OutboxStoreTest {
    private fun store(file: MemoryOutboxFile = MemoryOutboxFile(), engine: CannedEngine = CannedEngine(cannedOfflineRules)) =
        OutboxStore(engine, file, Dispatchers.Unconfined)

    @Test fun anActionAllowedOfflineIsQueuedAndSaved() = runTest {
        val file = MemoryOutboxFile()
        val s = store(file)
        assertEquals(OutboxStore.EnqueueResult.Queued, s.enqueue(partialEntry(id = "a")))
        assertEquals(listOf("a"), s.entries.value.map { it.id })
        assertEquals(1, s.changes.value)
        // A new store on the same file finds it after a restart.
        val again = store(file)
        again.load()
        assertEquals(listOf("a"), again.entries.value.map { it.id })
    }

    @Test fun onlineOnlyAndReadOnlyActionsAreNotQueued() = runTest {
        val s = store()
        assertEquals(OutboxStore.EnqueueResult.OnlineOnly, s.enqueue(partialEntry(actionId = "billing.change_plan")))
        assertEquals(OutboxStore.EnqueueResult.OnlineOnly, s.enqueue(partialEntry(actionId = "view.dashboard")))
        assertTrue(s.entries.value.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsQueued() = runTest {
        val s = store(engine = CannedEngine(emptyMap()))
        assertEquals(OutboxStore.EnqueueResult.RulesUnavailable, s.enqueue(partialEntry()))
        assertTrue(s.entries.value.isEmpty())
    }

    @Test fun aLaterChangeOfTheSameDocumentJoinsTheQueuedOne() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", set = mapOf("firstName" to "Ann", "phone" to "1"), remove = listOf("nickname")))
        s.enqueue(partialEntry(id = "b", set = mapOf("firstName" to "Anna", "nickname" to "A"), remove = listOf("phone")))
        val only = s.entries.value.single()
        assertEquals("a", only.id)
        val p = only.partial()
        assertEquals(mapOf("firstName" to JsonPrimitive("Anna"), "nickname" to JsonPrimitive("A")), p.set)
        assertEquals(listOf("phone"), p.remove)
    }

    @Test fun changesOfOtherDocumentsAccountsOrActionsStaySeparate() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a"))
        s.enqueue(partialEntry(id = "b", path = "users/u2"))
        s.enqueue(partialEntry(id = "c", userId = "u2"))
        s.enqueue(partialEntry(id = "d", actionId = "notifications.own_toggles"))
        s.enqueue(partialEntry(id = "e", withMetadata = false))
        assertEquals(listOf("a", "b", "c", "d", "e"), s.entries.value.map { it.id })
    }

    /** Firestore refuses an update that names `a` and `a.b`, so such changes stay apart. */
    @Test fun aFieldInsideAnotherFieldDoesNotJoin() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", set = mapOf("notifications" to "x")))
        s.enqueue(partialEntry(id = "b", set = mapOf("notifications.email" to "y")))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
    }

    /** Fails when a change joins the first that fits: the one between them is sent after it, and its older value stays. */
    @Test fun aChangeJoinsOnlyTheLastOneOfItsDocument() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", set = mapOf("firstName" to "Ann")))
        s.claim("a")
        s.enqueue(partialEntry(id = "b", set = mapOf("firstName" to "Anna")))
        s.release("a")
        s.enqueue(partialEntry(id = "c", set = mapOf("firstName" to "Annie")))
        assertEquals(listOf("a" to "Ann", "b" to "Annie"), s.entries.value.map { it.id to (it.partial().set["firstName"] as JsonPrimitive).content })
    }

    /** One in between that changes something else is no reason to wait: the first takes it in, with what the phone had before both. */
    @Test fun aChangeOfSomethingElseInBetweenDoesNotKeepTwoApart() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", set = mapOf("leaveNotices" to "off"), actionId = "notifications.own_toggles"))
        s.enqueue(partialEntry(id = "b", set = mapOf("phone" to "1")))
        s.enqueue(partialEntry(id = "c", set = mapOf("leaveNotices" to "on"), actionId = "notifications.own_toggles"))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
        assertEquals(JsonPrimitive("on"), s.entries.value.first().partial().set["leaveNotices"])
        // The same field through another action, or in another company's name, is one to wait behind.
        s.enqueue(partialEntry(id = "d", set = mapOf("leaveNotices" to "x")))
        s.enqueue(partialEntry(id = "e", set = mapOf("leaveNotices" to "off"), actionId = "notifications.own_toggles"))
        assertEquals("d went into b, and e waits behind it", listOf("a", "b", "e"), s.entries.value.map { it.id })
    }

    /** The same with one in between that it cannot join: it waits behind it. */
    @Test fun aChangeIsNotPutBeforeOneItCannotJoin() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", set = mapOf("notifications" to "x")))
        s.enqueue(partialEntry(id = "b", set = mapOf("notifications.email" to "y")))
        s.enqueue(partialEntry(id = "c", set = mapOf("notifications" to "z")))
        assertEquals(listOf("a", "b", "c"), s.entries.value.map { it.id })
        assertEquals(JsonPrimitive("x"), s.entries.value.first().partial().set["notifications"])
    }

    @Test fun aChangeStoppedAtTheTryLimitIsNotJoined() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", attempts = OutboxReplayer.MAX_ATTEMPTS))
        s.enqueue(partialEntry(id = "b", set = mapOf("firstName" to "Anna")))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
    }

    @Test fun aChangeBeingSentIsNotJoinedAndClaimGivesTheCurrentEntry() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", set = mapOf("firstName" to "Ann")))
        s.enqueue(partialEntry(id = "a2", set = mapOf("phone" to "1")))
        val claimed = s.claim("a")!!
        assertEquals(setOf("firstName", "phone"), claimed.partial().set.keys)
        assertNull(s.claim("a"))
        s.enqueue(partialEntry(id = "b", set = mapOf("firstName" to "Anna")))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
        s.release("a")
        assertEquals("a", s.claim("a")?.id)
        assertNull(s.claim("gone"))
    }

    @Test fun failuresCountOnlyWhenTheyAreAttemptsAndRetryStartsAgain() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a"))
        s.markFailed("a", "unavailable", countsAsAttempt = true)
        s.markFailed("a", "no rules", countsAsAttempt = false)
        assertEquals(1, s.entries.value.single().attemptCount)
        assertEquals("no rules", s.entries.value.single().lastError)
        val before = s.changes.value
        s.resetAttempts("a")
        assertEquals(0, s.entries.value.single().attemptCount)
        assertEquals(before + 1, s.changes.value)
        s.remove("a")
        assertTrue(s.entries.value.isEmpty())
    }

    @Test fun aChangePutBackGoesFirst() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "b", path = "users/b"))
        s.putBack(partialEntry(id = "a", path = "users/a", attempts = 1))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
    }

    /** A change made before the queue was read never saves over the saved queue. */
    @Test fun theSavedQueueIsReadBeforeAnyChange() = runTest {
        val file = MemoryOutboxFile()
        store(file).enqueue(partialEntry(id = "a"))
        val s = store(file)
        s.markFailed("a", "x", countsAsAttempt = true)
        assertEquals(1, s.entries.value.single().attemptCount)
        store(file).remove("other")
        val reread = store(file).also { it.load() }
        assertEquals(listOf("a"), reread.entries.value.map { it.id })
    }

    @Test fun anUnreadableQueueIsKeptAsideAndTheQueueStartsEmpty() = runTest {
        val file = MemoryOutboxFile("not json")
        val s = store(file)
        s.load()
        assertTrue(s.entries.value.isEmpty())
        assertEquals("not json", file.keptAside)
        s.enqueue(partialEntry(id = "a"))
        assertEquals("not json", file.keptAside)
        assertEquals(listOf("a"), s.entries.value.map { it.id })
    }

    /** A later whole-document write (billing details) replaces the queued one; it never joins a partial update. */
    @Test fun aLaterWholeDocumentWriteReplacesTheQueuedOne() = runTest {
        val s = store()
        s.enqueue(wholeDocumentEntry(id = "a", fields = mapOf("vatNumber" to "GB1", "utrNumber" to "1")))
        s.enqueue(wholeDocumentEntry(id = "b", fields = mapOf("vatNumber" to "GB2", "utrNumber" to "")))
        val only = s.entries.value.single()
        assertEquals("a", only.id)
        val p = only.partial()
        assertTrue(p.replacesDocument)
        assertEquals(mapOf("vatNumber" to JsonPrimitive("GB2"), "utrNumber" to JsonPrimitive("")), p.set)
        assertEquals(listOf("updatedAt"), p.serverTimeFields)
    }

    @Test fun aWholeDocumentWriteAndAPartialUpdateStaySeparate() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a", path = "users/u1/private/taxIds", withMetadata = false))
        s.enqueue(wholeDocumentEntry(id = "b"))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
    }

    // MARK: - A phone with no space left

    /** What a restart would find in [file]. */
    private suspend fun kept(file: MemoryOutboxFile) = store(MemoryOutboxFile(file.text)).also { it.load() }.entries.value

    @Test fun aChangeTheFileCannotTakeIsNotKeptAndTheQueueIsWhatTheFileHolds() = runTest {
        val file = MemoryOutboxFile()
        val s = store(file)
        s.enqueue(partialEntry(id = "a", set = mapOf("firstName" to "Ann")))
        file.full = true
        assertEquals("a new one", OutboxStore.EnqueueResult.NotKept to null, s.enqueueWithId(partialEntry(id = "b", path = "users/u1/settings/x")))
        assertEquals("one that would join", OutboxStore.EnqueueResult.NotKept, s.enqueue(partialEntry(id = "c", set = mapOf("firstName" to "Bo"))))
        assertEquals(kept(file), s.entries.value)
        assertEquals(JsonPrimitive("Ann"), s.entries.value.single().partial().set["firstName"])
        assertEquals("nothing new to send", 1, s.changes.value)
        // Space again: the same change is kept.
        file.full = false
        assertEquals(OutboxStore.EnqueueResult.Queued, s.enqueue(partialEntry(id = "b", path = "users/u1/settings/x")))
        assertEquals(listOf("a", "b"), kept(file).map { it.id })
    }

    /** A file that cannot even be read: nothing is added, which would be saved over the real queue. */
    @Test fun aQueueThatCannotBeReadTakesNothing() = runTest {
        val file = MemoryOutboxFile()
        store(file).enqueue(partialEntry(id = "a"))
        var broken = true
        val s = OutboxStore(CannedEngine(cannedOfflineRules), object : OutboxFile by file {
            override fun read(): String? = if (broken) throw IOException("I/O error") else file.read()
        }, Dispatchers.Unconfined)
        assertEquals(OutboxStore.EnqueueResult.NotKept, s.enqueue(partialEntry(id = "b", path = "users/u1/settings/x")))
        broken = false
        s.enqueue(partialEntry(id = "b", path = "users/u1/settings/x"))
        assertEquals(listOf("a", "b"), kept(file).map { it.id })
    }

    /** The page closes while the file is being written: the queue still says what the file holds, and the cancellation goes on. */
    @Test fun aPageThatClosesDuringTheWriteNeverPartsTheQueueFromItsFile() = runTest {
        val file = MemoryOutboxFile()
        val s = OutboxStore(CannedEngine(cannedOfflineRules), file, StandardTestDispatcher(testScheduler))
        var page: Job? = null
        file.onWrite = { page!!.cancel() }
        var wentOn = false
        page = launch {
            try {
                s.enqueue(partialEntry(id = "a"))
                kotlinx.coroutines.yield()
            } catch (e: CancellationException) {
                wentOn = true
                throw e
            }
        }
        page.join()
        assertTrue(wentOn)
        assertEquals(listOf("a"), kept(file).map { it.id })
        assertEquals(kept(file), s.entries.value)
    }

    /** Discard is the person's own word: while the file keeps the change it stays in the list, or it would come back and be sent. */
    @Test fun aDiscardTheFileCannotTakeLeavesTheChangeInTheList() = runTest {
        val file = MemoryOutboxFile()
        val s = store(file)
        s.enqueue(partialEntry(id = "a"))
        file.full = true
        try {
            s.removeAndRestore("a")
            fail("told as discarded")
        } catch (_: IOException) {
        }
        assertEquals(listOf("a"), s.entries.value.map { it.id })
    }

    // MARK: - The file on the phone

    private val folder = java.nio.file.Files.createTempDirectory("outbox").toFile().apply { deleteOnExit() }

    /** Known issue #1730: the new copy is on the disk before it takes the old one's place, so a flat battery leaves one of the two whole. */
    @Test fun theNewCopyIsOnTheDiskBeforeItTakesTheOldOnesPlace() {
        val target = File(folder, "queue.json")
        val seen = mutableListOf<Pair<String?, String>>()
        val sync: (FileDescriptor) -> Unit = { fd ->
            assertTrue(fd.valid())
            seen += target.takeIf { it.exists() }?.readText() to File(folder, "queue.json.tmp").readText()
        }
        val file = AtomicOutboxFile(target, sync)
        file.write("one")
        file.write("two")
        assertEquals(listOf(null to "one", "one" to "two"), seen)
        assertEquals("two", file.read())
        // The phone's own sync, as the app makes it.
        AtomicOutboxFile(target).write("three")
        assertEquals("three", file.read())
    }

    @Test fun aCopyThatDoesNotReachTheDiskLeavesTheOldOneAndNothingElse() {
        val target = File(folder, "queue.json")
        AtomicOutboxFile(target).write("one")
        try {
            AtomicOutboxFile(target) { throw SyncFailedException("No space left on device") }.write("two")
            fail("told as written")
        } catch (_: IOException) {
        }
        assertEquals("one", target.readText())
        assertFalse(File(folder, "queue.json.tmp").exists())
    }

    /** The new copy cannot take the old one's place (here: it is gone again): the old one is never deleted to make way for it. */
    @Test fun aNewCopyThatCannotTakeItsPlaceLeavesTheOldOne() {
        val target = File(folder, "queue.json")
        AtomicOutboxFile(target).write("one")
        try {
            AtomicOutboxFile(target) { File(folder, "queue.json.tmp").delete() }.write("two")
            fail("told as written")
        } catch (_: IOException) {
        }
        assertEquals("one", AtomicOutboxFile(target).read())
        assertFalse(File(folder, "queue.json.tmp").exists())
    }
}
