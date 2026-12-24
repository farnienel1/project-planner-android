package us.projectplanner.android.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.JobTasksState
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskSlice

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
        jobs = emptyMap(), nowMs = 0, fromCache = failed, failedSources = if (failed) 1 else 0, tasksFailed = failed,
    )
    /** iOS `canShowSettingsCog`: the pencil follows `taskAccess(role).canEdit`, nothing else. */
    @Test fun thePencilFollowsTaskAccess() {
        fun canEdit(access: Map<String, Boolean>) =
            (JobTasksViewModel.present(JobTasksState.Ready(board(false).copy(access = access), none, emptyList(), emptyList()), "active") as JobTasksUi.Ready).canEdit
        assertTrue(canEdit(mapOf("canEdit" to true)))
        assertFalse(canEdit(mapOf("canEdit" to false, "canCreate" to true, "canAct" to true)))
        assertFalse(canEdit(emptyMap()))
    }

    private val none = TaskSlice(mapOf("active" to 0), emptyMap())

    /** The tasks could not be read: the hub and the job's page say so with Retry, never "no tasks"; read, they list. */
    @Test fun tasksThatCouldNotBeReadAreNotNoTasks() {
        fun hub(failed: Boolean) = TasksHubViewModel.present(TaskHubState.Ready(board(failed), "mine", none), null) as TasksHubUi.Ready
        fun job(failed: Boolean) = JobTasksViewModel.present(JobTasksState.Ready(board(failed), none, emptyList(), emptyList()), "active") as JobTasksUi.Ready
        assertTrue(hub(true).failed)
        assertTrue(job(true).failed)
        assertFalse(hub(false).failed)
        assertFalse(job(false).failed)
    }
}
