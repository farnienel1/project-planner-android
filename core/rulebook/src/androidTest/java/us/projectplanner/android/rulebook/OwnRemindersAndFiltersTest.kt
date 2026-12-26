package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Qualification reminders" above a person's own tasks (P791) and the remembered task filters that are no longer offered
 * (P154), RULEBOOK 1.179.0 §34, from the real packed rulebook with the contract's own samples.
 */
@RunWith(AndroidJUnit4::class)
class OwnRemindersAndFiltersTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    private fun JsonObject.rows(name: String) = getValue(name).jsonArray.map { it.jsonObject }

    @Test fun everyReminderSampleAnswersAsTheContract() = runTest {
        val all = samples("ownQualificationReminders")
        assertTrue("the contract has samples", all.size >= 3)
        all.forEach { sample ->
            val input = sample.getValue("input").jsonObject
            val expected = sample.rows("expected").map { OwnQualificationReminder(it.text("id")!!, it.text("title")!!, it.text("text")!!) }
            assertEquals(sample.text("name"), expected, engine.ownQualificationReminders(input.rows("operatives"), input.text("referenceIso")!!, input.text("timeZone")!!))
        }
        assertEquals(emptyList<OwnQualificationReminder>(), engine.ownQualificationReminders(emptyList(), "2026-09-16T09:00:00.000Z", "Europe/London"))
        assertEquals("Qualification reminders", engine.ownQualificationRemindersHeading())
    }

    @Test fun everyFilterSampleAnswersAsTheContract() = runTest {
        val all = samples("pruneTaskFilters")
        assertTrue("the contract has samples", all.size >= 9)
        all.forEach { sample ->
            val (filters, offered) = sample.getValue("args").jsonArray.map { it.jsonObject }
            assertEquals(sample.text("name"), TaskFilterSet.of(sample.getValue("expected")), engine.pruneTaskFilters(
                TaskFilterSet.of(filters)!!,
                loaded = offered.getValue("loaded").jsonPrimitive.boolean,
                locations = offered.rows("locations"),
                creators = offered.rows("creators").map { TaskFilterChoice(it.text("value")!!, it.text("label")!!, it.getValue("count").jsonPrimitive.int) },
                personKeys = (offered["personKeys"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content },
            ))
        }
    }

    /** As the app asks: the jobs and the "Assigned by" list as the app builds them; "Assigned to" is judged when the people are given. */
    @Test fun aJobThatIsGoneGoesAndSoDoesAnAssignedToWhoHasLeft() = runTest {
        val jobs = listOf(JsonObject(mapOf("id" to JsonPrimitive("j1"), "kind" to JsonPrimitive("project"), "code" to JsonPrimitive("P-1"), "name" to JsonPrimitive("High St"))))
        val task = JsonObject(mapOf(
            "id" to JsonPrimitive("t1"), "title" to JsonPrimitive("Fix"), "status" to JsonPrimitive("To Do"), "priority" to JsonPrimitive("Normal"),
            "projectId" to JsonPrimitive("j1"), "createdBy" to JsonPrimitive("Bo Boss"), "createdByUserId" to JsonPrimitive("u-bo"), "assignedOperativeIds" to JsonArray(emptyList()),
        ))
        val creators = engine.taskFilterOptions(listOf(task), jobs, mapOf("u-bo" to "p:bo"), emptyList())!!.creators
        assertEquals(listOf("p:bo"), creators.map { it.value })
        val stored = TaskFilterSet(projectId = "gone", creatorKey = "p:bo", assigneeKey = "p:left", priority = "High", due = "week")
        assertEquals(stored.copy(projectId = ""), engine.pruneTaskFilters(stored, loaded = true, jobs, creators))
        assertEquals(stored.copy(projectId = "", creatorKey = ""), engine.pruneTaskFilters(stored, loaded = true, jobs, emptyList()))
        // The app gives the people too: somebody who has left goes, somebody still here stays, and so does a person none of the
        // lists knows, whom a task may still name.
        val people = mapOf("u-al" to "p:al", "u-bo" to "p:bo")
        assertEquals(stored.copy(projectId = "", assigneeKey = ""), engine.pruneTaskFilters(stored, loaded = true, jobs, creators, people))
        for (kept in listOf("p:al", "id:u-old")) {
            assertEquals(kept, engine.pruneTaskFilters(stored.copy(assigneeKey = kept), loaded = true, jobs, creators, people)!!.assigneeKey)
        }
        assertEquals("not before everything has loaded", stored, engine.pruneTaskFilters(stored, loaded = false, emptyList(), emptyList(), people))
        assertEquals("not before everything has loaded", stored, engine.pruneTaskFilters(stored, loaded = false, emptyList(), emptyList()))
    }
}
