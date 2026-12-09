package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
}
