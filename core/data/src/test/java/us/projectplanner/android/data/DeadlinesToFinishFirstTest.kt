package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * "Must finish first" on a deadline's page (parity A43, known issue #603): `deadlineDependants` over the one deadline, asked for each
 * of the job's. Its answers here are canned; the real rule is asked on the emulator (`DeadlineScopeRulesTest`).
 */
class DeadlinesToFinishFirstTest {
    private fun deadline(id: String, title: String, vararg waitsOn: String) = buildJsonObject {
        put("id", id); put("title", title); put("dueMs", JsonNull); put("history", JsonArray(emptyList()))
        put("dependsOn", JsonArray(waitsOn.map(::JsonPrimitive)))
    }
    private val steels = deadline("A", "Steels")
    private val firstFix = deadline("B", "First fix", "a")
    private val boarding = deadline("C", "Boarding")

    private val asked = mutableListOf<Pair<List<String?>, String>>()
    private fun engine(without: String? = null) = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
        "deadlineDependants" to { args: JsonArray ->
            val id = (args[1] as JsonPrimitive).content
            asked += args[0].jsonArray.map { (it.jsonObject["id"] as? JsonPrimitive)?.content } to id
            buildJsonObject {
                put("heading", if (id == "A") "1 deadline depends on this" else "")
                put("rows", buildJsonArray { if (id == "A") add(buildJsonObject { put("id", "B"); put("text", "· First fix — no due date") }) })
                put("note", "")
            }
        },
        "deadlineCreatedAt" to { _: JsonArray -> JsonNull },
        "deadlineDisplay" to { _: JsonArray -> buildJsonObject { put("dueText", "Due in 3 days") } },
    ) - setOfNotNull(without))

    private suspend fun ask(engine: CannedEngine, items: List<JsonObject>) = deadlinesToFinishFirst(engine, items, listOf(steels, firstFix, boarding), 0L, "Europe/London")

    @Test fun aDeadlineNamesWhatItWaitsOnWithTheRulebooksDueWords() = runTest {
        assertEquals(listOf(listOf(DeadlineToFinishFirst("Steels", "Due in 3 days")), emptyList()), ask(engine(), listOf(firstFix, boarding)))
        assertEquals("only the one that waits is sent, for each deadline of the job", listOf("A", "B", "C").map { listOf("B") to it }, asked)
    }

    @Test fun nothingIsAskedWhenNoneWaitsOnAnything() = runTest {
        val engine = engine()
        assertEquals(listOf(emptyList<DeadlineToFinishFirst>(), emptyList()), ask(engine, listOf(steels, boarding)))
        assertEquals(emptyList<String>(), engine.calls)
    }

    @Test fun noAnswerIsNoList() = runTest {
        assertNull(ask(engine(without = "deadlineDependants"), listOf(firstFix)))
        assertNull(ask(engine(without = "deadlineDisplay"), listOf(firstFix)))
    }
}
