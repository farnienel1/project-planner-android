package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Known issue #125: list wrappers that now go to the real packed rulebook in trips ([batchInTrips]) give, for a list
 * longer than one trip, exactly the answers the same rows give one at a time, in the list's order. The one-at-a-time
 * answers are the reference, so no rule is written here; the few fixed values were read with node from the packed
 * 1.122.2.
 */
@RunWith(AndroidJUnit4::class)
class ListTripsEngineTest {
    private val engine get() = TestEngine.engine

    private fun person(i: Int) = objOf(
        """{"id":"u$i","email":"person$i@example.test","name":"Person $i","role":"${if (i % 3 == 0) "manager" else "operative"}",""" +
            """"assignedManagerUserIds":${if (i % 2 == 0) "[\"u0\"]" else "[]"}}""",
    )

    private val many = (0 until 260).map(::person)

    @Test fun taskViewerRolesForMoreThanOneTripAreTheOneAtATimeAnswers() = runTest {
        val all = answered(engine.taskViewerRoles(many))
        assertEquals(260, all.size)
        assertEquals(many.map { answered(engine.taskViewerRoles(listOf(it))).single() }, all)
    }

    @Test fun personIdSetsAndLineManagerLabelsCarryTheWholeRosterInEveryTrip() = runTest {
        val sets = answered(engine.personIdSets(many, many))
        assertEquals(many.map { answered(engine.personIdSets(listOf(it), many)).single() }, sets)
        assertEquals(listOf("u259"), sets.last())
        val labels = answered(engine.lineManagerLabels(many, many))
        assertEquals(many.map { answered(engine.lineManagerLabels(listOf(it), many)).single() }, labels)
        assertEquals("Person 0", labels[258])
        assertEquals("Not set", labels[259])
    }

    @Test fun moneyForMoreThanOneTripIsTheSingleWrappersText() = runTest {
        val amounts = (0 until 260).map { it * 12.5 - 100 }
        val texts = answered(engine.formatMoneyEach(amounts, "EUR"))
        assertEquals(amounts.map { answered(engine.formatMoney(it, "EUR")) }, texts)
        assertEquals("€3,137.50", texts.last())
    }

    @Test fun jobVisibilityForMoreThanOneTripFollowsTheHideList() = runTest {
        val ids = (0 until 260).map { "u$it" }
        val hidden = listOf("u5", "U250", "user:u259")
        val job = JsonObject(mapOf(
            "id" to JsonPrimitive("p1"),
            "collection" to JsonPrimitive("projects"),
            "hiddenOperativeUserIds" to JsonArray(hidden.map(::JsonPrimitive)),
        ))
        val seen = answered(engine.jobVisibleToOperatives(job, ids))
        assertEquals(ids.map { answered(engine.jobVisibleToOperatives(job, listOf(it))).single() }, seen)
        // The rulebook matches ids without case or the `user:` prefix (as in ComplianceAndJobViewContractTest).
        assertEquals(listOf("u5", "u250", "u259"), ids.filterIndexed { i, _ -> !seen[i] })
    }

    @Test fun rosterSegmentsForMoreThanOneTripAreTheOneAtATimeAnswers() = runTest {
        val all = answered(engine.userRosterSegments(many))
        assertEquals(many.map { answered(engine.userRosterSegments(listOf(it))).single() }, all)
    }
}
