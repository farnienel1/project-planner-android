package us.projectplanner.android.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.JobTasksState
import us.projectplanner.android.data.NotRead
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskPeople
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.rulebook.TaskWords
import org.junit.Assert.assertNull

/** Known issue #19: a job's Tasks page for a job that isn't loaded says so, never "no tasks" or a rules failure. */
class JobTasksPresentTest {
    @Test fun aMissingJobIsNotFound() {
        assertEquals(JobTasksUi.NotFound, JobTasksViewModel.present(JobTasksState.NotFound, "active"))
        assertEquals(JobTasksUi.RulesUnavailable, JobTasksViewModel.present(JobTasksState.RulesUnavailable, "active"))
        assertEquals(JobTasksUi.Loading, JobTasksViewModel.present(JobTasksState.Loading, "mine"))
    }

    private fun board(failed: Boolean) = TaskBoardState.Ready(
        visible = emptyList(), mineIds = emptySet(), role = JsonObject(emptyMap()), access = emptyMap(), defaultScope = "mine",
        scopes = emptyList(), tabLabels = listOf("active" to "Active"), tabKeys = emptyMap(), words = emptyMap(), people = emptyMap(),
        jobs = emptyMap(), nowMs = 0, fromCache = failed, failedSources = if (failed) 1 else 0, tasksUnread = NotRead.FAILED.takeIf { failed },
    )

    /** The hub's circles (iOS `assigneeInitialsRow`): everybody once, in the board's order, with who was removed. */
    @Test fun aCardCarriesThePeopleAndWhoWasRemoved() {
        fun task(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive("Snag list")))
        val words = TaskWords("To do", "grey", "High", "amber", "Due today", null, "amber", false, 0, 0)
        val people = listOf("Mo Manager" to false, "Removed user" to true, "Al Op" to false)
        val known = board(false).copy(
            words = mapOf("t1" to words, "t2" to words),
            people = mapOf("t1" to TaskPeople(listOf("Mo Manager"), listOf("Removed user", "Al Op"), anyRemoved = true, assignees = people)),
        )
        assertEquals(listOf(people, emptyList()), TaskCardUi.list(known, listOf(task("t1"), task("t2"))).map { it.assignees })
    }

    /** iOS `canShowSettingsCog`: the pencil follows `taskAccess(role).canEdit`, nothing else. */
    @Test fun thePencilFollowsTaskAccess() {
        fun canEdit(access: Map<String, Boolean>) =
            (JobTasksViewModel.present(JobTasksState.Ready(board(false).copy(access = access), none, emptyList(), emptyList()), "active") as JobTasksUi.Ready).canEdit
        assertTrue(canEdit(mapOf("canEdit" to true)))
        assertFalse(canEdit(mapOf("canEdit" to false, "canCreate" to true, "canAct" to true)))
        assertFalse(canEdit(emptyMap()))
    }

    /** RULEBOOK 1.188.0 (point 169): New task on the hub follows `taskAccess(role).canCreate`, as on a job's page. */
    @Test fun newTaskOnTheHubFollowsTaskAccess() {
        fun canCreate(access: Map<String, Boolean>) =
            (TasksHubViewModel.present(TaskHubState.Ready(board(false).copy(access = access), "mine", none), null) as TasksHubUi.Ready).canCreate
        assertTrue(canCreate(mapOf("canCreate" to true)))
        assertFalse(canCreate(mapOf("canCreate" to false, "canEdit" to true, "canAct" to true)))
        assertFalse(canCreate(emptyMap()))
    }

    private val none = TaskSlice(mapOf("active" to 0), emptyMap())

    /** The tasks could not be read: the hub and the job's page say so with Retry, never "no tasks"; read, they list. */
    @Test fun tasksThatCouldNotBeReadAreNotNoTasks() {
        fun hub(failed: Boolean) = TasksHubViewModel.present(TaskHubState.Ready(board(failed), "mine", none), null) as TasksHubUi.Ready
        fun job(failed: Boolean) = JobTasksViewModel.present(JobTasksState.Ready(board(failed), none, emptyList(), emptyList()), "active") as JobTasksUi.Ready
        assertEquals(NotRead.FAILED, hub(true).unread)
        assertEquals(NotRead.FAILED, job(true).unread)
        assertNull(hub(false).unread)
        assertNull(job(false).unread)
    }
}
