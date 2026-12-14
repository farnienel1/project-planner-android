package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/*
 * The My list fields queued offline shown over the stored document (WorksListData.withQueuedPicks), as Firestore's
 * set-merge puts them on the phone's copy. Which jobs the list then holds is the rulebook's (`parseMyWorksPicks`,
 * `myWorksList`), tested on the emulator (WorksListDataTest).
 */
class WorksListQueuedPicksTest {
    private fun ids(vararg id: String) = JsonArray(id.map(::JsonPrimitive))

    @Test fun nothingQueuedLeavesTheStoredDocument() {
        val stored = Live.Rows(listOf(JsonObject(mapOf("projects" to ids("j1")))), fromCache = false, failedSources = 0)
        assertSame(stored, stored.withQueuedPicks(null))
        assertSame(stored, stored.withQueuedPicks(JsonObject(emptyMap())))
    }

    @Test fun aQueuedKindReplacesTheStoredOneAndKeepsTheOther() {
        val stored = Live.Rows(
            listOf(JsonObject(mapOf("projects" to ids("j1"), "smallWorks" to ids("s1")))), fromCache = true, failedSources = 1,
        )
        val shown = stored.withQueuedPicks(JsonObject(mapOf("projects" to ids("j2", "j3"))))
        assertEquals(listOf(JsonObject(mapOf("projects" to ids("j2", "j3"), "smallWorks" to ids("s1")))), shown.items)
        // The server state is unchanged: the queue is not a server answer.
        assertEquals(true, shown.fromCache)
        assertEquals(1, shown.failedSources)
    }

    @Test fun aQueuedListWithNoStoredDocumentIsTheQueuedFields() {
        val missing = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
        val queued = JsonObject(mapOf("smallWorks" to ids("s1")))
        assertEquals(listOf(queued), missing.withQueuedPicks(queued).items)
    }
}
