package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Who sees which deadline and when it was added (DeadlineRules.kt, 1.148.0, Android P21 / P26, known issue #17) answer
 * from the real packed rulebook with the contract's own samples (`ruleCalls` "scopedDeadlines" / "deadlineCreatedAt"),
 * and so does who may change one ("canManageDeadlines", 1.166.0).
 * iOS main cd9b924 still decides both in Swift (`DLStore.scopedItems`, `DLModels.createdAt`).
 */
@RunWith(AndroidJUnit4::class)
class DeadlineScopeRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    /** Android always passes the roster (never `viewerIds`), so the one sample with worked-out ids is not this wrapper's. */
    @Test fun everyScopedDeadlinesSampleWithARosterAnswersAsTheContract() = runTest {
        val all = samples("scopedDeadlines").filter { "viewerIds" !in it.getValue("input").jsonObject }
        assertTrue("the contract has samples", all.size >= 4)
        all.forEach { sample ->
            val input = sample.getValue("input").jsonObject
            val name = sample.getValue("name").jsonPrimitive.content
            val got = engine.scopedDeadlines(
                input.getValue("deadlines").jsonArray.map { it.jsonObject },
                input["viewer"] as? JsonObject,
                (input["roster"] as? JsonArray)?.map { it.jsonObject }.orEmpty(),
            )
            assertEquals(name, sample.getValue("expected").jsonArray.map { it.jsonObject }, got)
        }
    }

    @Test fun aViewerNotKnownYetSeesEveryDeadline() = runTest {
        val items = listOf(JsonObject(mapOf("id" to JsonPrimitive("D-1"), "assigneeUserIds" to JsonArray(listOf(JsonPrimitive("u-x"))))))
        assertEquals(items, engine.scopedDeadlines(items, null, emptyList()))
        assertEquals(emptyList<JsonObject>(), engine.scopedDeadlines(emptyList(), null, emptyList()))
    }

    /** Who may add and change a deadline (1.166.0, P630): the contract's six people. */
    @Test fun everyCanManageDeadlinesSampleAnswersAsTheContract() = runTest {
        val all = samples("canManageDeadlines")
        assertTrue("the contract has samples", all.size >= 6)
        all.forEach { sample ->
            assertEquals(
                sample.getValue("name").jsonPrimitive.content,
                sample.getValue("expected").jsonPrimitive.boolean,
                engine.canManageDeadlines(sample.getValue("args").jsonArray.single().jsonObject),
            )
        }
    }

    /** A deadline's history (1.169.0, P634): the contract's words, each with its stored entry's kind. */
    @Test fun everyHistorySampleReadsAsTheContract() = runTest {
        val all = samples("deadlineHistoryLines")
        assertTrue("the contract has samples", all.size >= 3)
        all.forEach { sample ->
            val (item, zone) = sample.getValue("args").jsonArray
            val stored = item.jsonObject.getValue("history").jsonArray.map { it.jsonObject.getValue("type").jsonPrimitive.content }
            val expected = sample.getValue("expected").jsonArray.mapIndexed { i, line ->
                fun text(name: String) = line.jsonObject.getValue(name).jsonPrimitive.content
                DeadlineHistoryLine(text("id"), text("text"), text("stamp"), stored[i])
            }
            assertEquals(sample.getValue("name").jsonPrimitive.content, listOf(expected), engine.deadlineHistoryLines(listOf(item.jsonObject), zone.jsonPrimitive.content))
        }
        assertEquals(emptyList<List<DeadlineHistoryLine>>(), engine.deadlineHistoryLines(emptyList(), "Europe/London"))
    }

    /** The badge on a deadline's page: its stored status as the contract words it, an unknown one as "Not started". */
    @Test fun everyStatusSampleReadsAsTheContract() = runTest {
        val all = samples("deadlineStatusLabel")
        assertTrue("the contract has samples", all.size >= 2)
        assertEquals(
            all.map { it.getValue("expected").jsonPrimitive.content } + "Not started",
            engine.deadlineStatusLabels(all.map { JsonObject(mapOf("status" to it.getValue("input"))) } + JsonObject(emptyMap())),
        )
        // The four the app draws (iOS `DLStatus`); the contract samples two of its own.
        val drawn = listOf("notStarted" to "Not started", "inProgress" to "In progress", "blocked" to "Blocked", "complete" to "Complete")
        assertEquals(drawn.map { it.second }, engine.deadlineStatusLabels(drawn.map { (status, _) -> JsonObject(mapOf("status" to JsonPrimitive(status))) }))
        assertEquals(emptyList<String>(), engine.deadlineStatusLabels(emptyList()))
    }

    /** What waits on a deadline (1.169.0, P634): sent thin, answered as the contract answers for the whole items. */
    @Test fun everyDependantsSampleReadsAsTheContract() = runTest {
        val all = samples("deadlineDependants")
        assertTrue("the contract has samples", all.size >= 3)
        all.forEach { sample ->
            val (items, id, zone) = sample.getValue("args").jsonArray
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                sample.getValue("name").jsonPrimitive.content,
                listOf(DeadlineDependants(
                    heading = expected.getValue("heading").jsonPrimitive.content,
                    rows = expected.getValue("rows").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content },
                    note = expected.getValue("note").jsonPrimitive.content,
                    ids = expected.getValue("rows").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content },
                )),
                engine.deadlineDependants(items.jsonArray.map { it.jsonObject }, listOf(id.jsonPrimitive.content), zone.jsonPrimitive.content),
            )
        }
        assertEquals("none waits on anything", listOf(DeadlineDependants()), engine.deadlineDependants(emptyList(), listOf("A"), "Europe/London"))
    }

    /**
     * "Must finish first" (known issue #603): over one deadline, asked for each of the others, it has a row exactly where that one
     * waits on the other; an id written in other letter case is the same deadline.
     */
    @Test fun theDependantsOfOneDeadlineSayWhatItWaitsOn() = runTest {
        val item = JsonObject(mapOf(
            "id" to JsonPrimitive("B"), "title" to JsonPrimitive("Second fix"), "dueMs" to JsonNull,
            "dependsOn" to JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("GONE"))),
        ))
        val answers = engine.deadlineDependants(listOf(item), listOf("A", "B", "C"), "Europe/London")
        assertEquals(listOf(true, false, false), answers?.map { it.rows.isNotEmpty() })
        assertEquals("by its own id as given", listOf(listOf("B"), emptyList(), emptyList()), answers?.map { it.ids })
    }

    /** "Waits on this · due 27 Nov" (known issue #603): the contract's days. */
    @Test fun everyShortDaySampleReadsAsTheContract() = runTest {
        val all = samples("deadlineShortDayText")
        assertTrue("the contract has samples", all.size >= 3)
        all.forEach { sample ->
            assertEquals(sample.getValue("name").jsonPrimitive.content, sample.getValue("expected").jsonPrimitive.content, engine.deadlineShortDayText(sample.getValue("input").jsonPrimitive.content))
        }
    }

    @Test fun everyCreatedAtSampleAnswersAsTheContract() = runTest {
        val all = samples("deadlineCreatedAt")
        assertTrue("the contract has samples", all.size >= 4)
        all.forEach { sample ->
            val name = sample.getValue("name").jsonPrimitive.content
            val expected = (sample["expected"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val history: JsonElement = sample["input"] ?: JsonNull
            assertEquals(name, Maybe(expected), engine.deadlineCreatedAt(history))
            // The batched form gives the same answer for an item holding that history.
            assertEquals(name, listOf(expected), engine.deadlineCreatedAts(listOf(JsonObject(mapOf("history" to history)))))
        }
        assertEquals(emptyList<String?>(), engine.deadlineCreatedAts(emptyList()))
    }

    /** `createdAt` reaches `deadlineDisplay`: a deadline with no start paces from when it was added. */
    @Test fun theCreatedTimeGivesADeadlineWithNoStartItsPace() = runTest {
        val item = JsonObject(mapOf(
            "status" to JsonPrimitive("inProgress"), "progress" to JsonPrimitive(10), "title" to JsonPrimitive("Pull cables"),
            "dueMs" to JsonPrimitive(1797595200000.0), // 2026-12-18T12:00:00Z
        ))
        val nowMs = 1796724000000L // 2026-12-08T10:00:00Z
        val withCreated = engine.deadlineDisplays(listOf(item), nowMs, "Europe/London", listOf("2026-11-18T09:00:00.000Z"))!!.single()
        val without = engine.deadlineDisplays(listOf(item), nowMs, "Europe/London")!!.single()
        assertEquals("Behind pace", withCreated.text("statusLabel"))
        assertEquals("On track", without.text("statusLabel"))
    }
}
