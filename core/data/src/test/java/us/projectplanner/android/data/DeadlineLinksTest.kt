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
import us.projectplanner.android.rulebook.DeadlineDependants

/**
 * "Knock-on effects" on a deadline's page (parity A43, known issue #603): what it waits on ("Must finish first") and what waits on
 * it. `deadlineDependants`' answers here are canned; the real rule is asked on the emulator (`DeadlineScopeRulesTest`).
 */
class DeadlineLinksTest {
    private fun deadline(id: String, title: String, vararg waitsOn: String, due: String? = null) = buildJsonObject {
        put("id", id); put("title", title); put("dueMs", JsonNull); put("history", JsonArray(emptyList()))
        put("dependsOn", JsonArray(waitsOn.map(::JsonPrimitive)))
        if (due != null) put("dueDayKey", due)
    }
    private val steels = deadline("A", "Steels", due = "2026-11-27")
    private val firstFix = deadline("B", "First fix", "a")
    private val boarding = deadline("C", "Boarding")
    private val every = listOf(steels, firstFix, boarding)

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
        "deadlineShortDayText" to { args: JsonArray -> JsonPrimitive("27 Nov".takeIf { (args[0] as JsonPrimitive).content == "2026-11-27" }.orEmpty()) },
    ) - setOfNotNull(without))

    private val none = DeadlineDependants()
    private val firstFixWaits = DeadlineDependants("1 deadline depends on this", listOf("· First fix — no due date"), "", listOf("B"))

    /** [items]: the ones this person sees; [dependants]: the rulebook's answer for each. */
    private suspend fun ask(engine: CannedEngine, items: List<JsonObject>, dependants: List<DeadlineDependants> = items.map { none }) =
        deadlineLinks(engine, items, dependants, every, 0L, "Europe/London")

    @Test fun aDeadlineNamesWhatItWaitsOnWithTheRulebooksDueWords() = runTest {
        val links = ask(engine(), listOf(firstFix, boarding))!!
        assertEquals(listOf(DeadlineLink("A", "Steels", "Due in 3 days", "27 Nov", opens = false)), links[0].before)
        assertEquals(DeadlineLinks(), links[1])
        assertEquals("only the one that waits is sent, for each deadline of the job", listOf("A", "B", "C").map { listOf("B") to it }, asked)
    }

    /** The page lists the deadlines `scopedDeadlines` gives: a line to one of those opens it, one to somebody else's does not. */
    @Test fun aLineOpensOnlyADeadlineThePersonSees() = runTest {
        val all = ask(engine(), listOf(steels, firstFix), listOf(firstFixWaits, none))!!
        assertEquals(listOf(DeadlineLink("B", "First fix", "Due in 3 days", dueDay = null, opens = true)), all[0].after)
        assertEquals(listOf("A" to true), all[1].before.map { it.id to it.opens })
        val steelsOnly = ask(engine(), listOf(steels), listOf(firstFixWaits))!!
        assertEquals(listOf("B" to false), steelsOnly.single().after.map { it.id to it.opens })
    }

    @Test fun nothingIsAskedWhenNoneWaitsOnAnything() = runTest {
        val engine = engine()
        assertEquals(listOf(DeadlineLinks(), DeadlineLinks()), ask(engine, listOf(steels, boarding)))
        assertEquals(emptyList<String>(), engine.calls)
    }

    @Test fun noAnswerIsNoList() = runTest {
        for (missing in listOf("deadlineDependants", "deadlineDisplay", "deadlineShortDayText")) assertNull(missing, ask(engine(without = missing), listOf(firstFix)))
        assertNull(ask(engine(without = "deadlineDisplay"), listOf(steels), listOf(firstFixWaits)))
    }
}
