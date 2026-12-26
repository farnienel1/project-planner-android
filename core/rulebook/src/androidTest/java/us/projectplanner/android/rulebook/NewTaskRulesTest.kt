package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Who a new task starts with, against the real packed rulebook (RULEBOOK 1.181.0 §21, P767). */
@RunWith(AndroidJUnit4::class)
class NewTaskRulesTest {
    private val engine get() = TestEngine.engine

    private val managers = objsOf("""[{"id":"m-1","email":"Sam@site.example","isActive":true},{"id":"m-2","email":"kim@site.example","isActive":false}]""")
    private val operatives = objsOf("""[{"id":"o-1","email":"sam@site.example"},{"id":"o-2","email":"kim@site.example"},{"id":"o-3","email":"ann@site.example","isActive":false}]""")

    private suspend fun ticked(email: String?, managers: List<JsonObject> = this.managers, operatives: List<JsonObject> = this.operatives) =
        engine.newTaskAssignees(email, managers, operatives)

    @Test fun whoeverMakesItIsOnItOnce() = runTest {
        assertEquals("in both lists: the managers row", NewTaskAssignees(listOf("m-1"), emptyList()), ticked(" sam@site.example "))
        assertEquals("in one", NewTaskAssignees(emptyList(), listOf("o-1")), ticked("sam@site.example", managers = emptyList()))
        assertEquals("their managers row is off", NewTaskAssignees(emptyList(), listOf("o-2")), ticked("Kim@site.example"))
    }

    @Test fun twoRowsOfOneEmailAreStillOnePerson() = runTest {
        val twice = objsOf("""[{"id":"o-7","email":"jo@site.example"},{"id":"o-8","email":"JO@site.example"}]""")
        assertEquals(NewTaskAssignees(emptyList(), listOf("o-7")), ticked("jo@site.example", operatives = twice))
    }

    /** The jobs New task offers on the Tasks page (1.188.0, point 169): the contract's sample, "Untitled" and the job that is not live among them. */
    @Test fun theTasksPageOffersEveryLiveJobTheProjectsFirst() = runTest {
        val sample = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .single { it.getValue("function").jsonPrimitive.content == "newTaskJobs" }
        fun jobs(kind: String) = sample.getValue("input").jsonObject.getValue(kind).jsonArray.map { it.jsonObject }
        val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }.map { row ->
            fun text(name: String) = row.getValue(name).jsonPrimitive.content
            NewTaskJob(text("id"), if (text("kind") == "project") "projects" else text("kind"), text("label"))
        }
        assertEquals(3, expected.size)
        // As the app holds them: with more on each row than the rule reads.
        val read = { kind: String -> jobs(kind).map { JsonObject(it + ("collection" to JsonPrimitive(kind))) } }
        assertEquals(expected, engine.newTaskJobs(read("projects"), read("smallWorks")))
        assertEquals(emptyList<NewTaskJob>(), engine.newTaskJobs(emptyList(), emptyList()))
    }

    /** Nobody is an answer. */
    @Test fun whoeverIsInNeitherListStartsWithNobody() = runTest {
        for (email in listOf("ann@site.example", "jo@site.example", "", null)) assertEquals(email, NewTaskAssignees(emptyList(), emptyList()), ticked(email))
    }
}
