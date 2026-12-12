package us.projectplanner.android.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.JobTasksState

/** Known issue #19: a job's Tasks page for a job that isn't loaded says so, never "no tasks" or a rules failure. */
class JobTasksPresentTest {
    @Test fun aMissingJobIsNotFound() {
        assertEquals(JobTasksUi.NotFound, JobTasksViewModel.present(JobTasksState.NotFound, "active"))
        assertEquals(JobTasksUi.RulesUnavailable, JobTasksViewModel.present(JobTasksState.RulesUnavailable, "active"))
        assertEquals(JobTasksUi.Loading, JobTasksViewModel.present(JobTasksState.Loading, "mine"))
    }
}
