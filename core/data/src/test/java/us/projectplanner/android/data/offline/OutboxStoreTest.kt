package us.projectplanner.android.data.offline

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

class OutboxStoreTest {
    private fun store(file: MemoryOutboxFile = MemoryOutboxFile(), engine: CannedEngine = CannedEngine(cannedOfflineRules)) =
        OutboxStore(engine, file)

    @Test fun anActionAllowedOfflineIsQueuedAndSaved() = runTest {
        val file = MemoryOutboxFile()
        val s = store(file)
        assertEquals(OutboxStore.EnqueueResult.Queued, s.enqueue(partialEntry(id = "a")))
        assertEquals(listOf("a"), s.entries.value.map { it.id })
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

    @Test fun aChangeBeingSentIsNotJoined() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a"))
        assertTrue(s.claim("a"))
        assertFalse(s.claim("a"))
        s.enqueue(partialEntry(id = "b", set = mapOf("firstName" to "Anna")))
        assertEquals(listOf("a", "b"), s.entries.value.map { it.id })
        s.release("a")
        assertTrue(s.claim("a"))
    }

    @Test fun failuresCountOnlyWhenTheyAreAttemptsAndRetryStartsAgain() = runTest {
        val s = store()
        s.enqueue(partialEntry(id = "a"))
        s.markFailed("a", "unavailable", countsAsAttempt = true)
        s.markFailed("a", "no rules", countsAsAttempt = false)
        assertEquals(1, s.entries.value.single().attemptCount)
        assertEquals("no rules", s.entries.value.single().lastError)
        s.resetAttempts("a")
        assertEquals(0, s.entries.value.single().attemptCount)
        s.remove("a")
        assertTrue(s.entries.value.isEmpty())
    }

    @Test fun anUnreadableQueueIsKeptAsideAndTheQueueStartsEmpty() = runTest {
        val file = MemoryOutboxFile("not json")
        val s = store(file)
        s.load()
        assertTrue(s.entries.value.isEmpty())
        assertEquals("not json", file.keptAside)
        assertNotNull(file.text)
    }
}
