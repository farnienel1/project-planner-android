package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A live list's kept answers ([KeptReads]): only what changed is asked for again, and the list is what it would be without them. */
class KeptReadsTest {
    /** A reader that gives the document back with its id, the zone it was read in; no answer for the ids in [silent]. */
    private class Reader : RulebookEngine {
        val asked = mutableListOf<String>()
        val silent = mutableSetOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val id = (args[0] as JsonPrimitive).content
            asked += id
            if (id in silent) return RuleAnswer.NoAnswer(function)
            return RuleAnswer.Value(JsonObject((args[1] as JsonObject) + mapOf("id" to args[0], "zone" to args[2])))
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun row(id: String, name: String) = StoredDocument(id, JsonObject(mapOf("name" to JsonPrimitive(name))))

    @Test fun onlyTheChangedDocumentIsReadAgainAndTheListIsTheSame() = runTest {
        val engine = Reader()
        val kept = KeptReads()
        val first = listOf(row("a", "Ann"), row("b", "Bob"), row("c", "Cy"))
        assertEquals(Reader().parseOperatives(first, LONDON), engine.parseOperatives(first, LONDON, kept))
        assertEquals(listOf("a", "b", "c"), engine.asked)

        // One changed, one new, one gone, in another order: the same answer as reading everything.
        engine.asked.clear()
        val then = listOf(row("d", "Di"), row("c", "Cy"), row("a", "Anna"))
        assertEquals(Reader().parseOperatives(then, LONDON), engine.parseOperatives(then, LONDON, kept))
        assertEquals(listOf("d", "a"), engine.asked)

        // Gone is forgotten: back again, it is read again.
        engine.asked.clear()
        assertEquals(Reader().parseOperatives(first, LONDON), engine.parseOperatives(first, LONDON, kept))
        assertEquals(listOf("a", "b"), engine.asked)
    }

    @Test fun anotherZoneReadsEverythingAgain() = runTest {
        val engine = Reader()
        val kept = KeptReads()
        val rows = listOf(row("a", "Ann"), row("b", "Bob"))
        engine.parseOperatives(rows, LONDON, kept)
        engine.asked.clear()
        assertEquals(Reader().parseOperatives(rows, "Europe/Dublin"), engine.parseOperatives(rows, "Europe/Dublin", kept))
        assertEquals(listOf("a", "b"), engine.asked)
    }

    @Test fun noAnswerIsNeverKept() = runTest {
        val engine = Reader().apply { silent += "b" }
        val kept = KeptReads()
        val rows = listOf(row("a", "Ann"), row("b", "Bob"))
        assertNull(engine.parseOperatives(rows, LONDON, kept))
        engine.silent.clear()
        engine.asked.clear()
        assertEquals(Reader().parseOperatives(rows, LONDON), engine.parseOperatives(rows, LONDON, kept))
        assertEquals(listOf("b"), engine.asked)
    }

    private companion object {
        const val LONDON = "Europe/London"
    }
}
