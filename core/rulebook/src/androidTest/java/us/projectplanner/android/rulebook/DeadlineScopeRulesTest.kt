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
