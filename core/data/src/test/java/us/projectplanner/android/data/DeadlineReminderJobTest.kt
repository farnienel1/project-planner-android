package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.rulebook.DeadlineListWords
import us.projectplanner.android.rulebook.text

/** What a job's reminder lines are made from (A77): only the server's own answer, and every deadline of the job. */
class DeadlineReminderJobTest {
    private fun obj(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id)))

    /** The viewer sees D1 alone; the job has two. */
    private val page = DeadlinesState.Ready(
        job = obj("job-1"),
        rows = listOf(DeadlineRow(DeadlineCopy(obj("D1"), obj("D1")), JsonObject(emptyMap()), dueDay = "", startDay = "", movedNote = "")),
        roster = listOf(obj("u-pat")), nowMs = 0L, words = DeadlineListWords(emptyMap(), emptyList(), emptyList(), DeadlineListChoices()),
        reopenLabel = "", canManage = false, fromCache = false, failedSources = 0, everyItem = listOf(obj("D1"), obj("D2")),
    )
    private val operatives = Live.Rows(listOf(obj("OP-1")), fromCache = false, failedSources = 0)

    private fun made(state: DeadlinesState, catalogue: Live?) = deadlineReminderJob(state, catalogue) { "Job ${it.text("id")}" }

    @Test fun everyDeadlineOfTheJobAndNotOnlyTheViewersOwn() {
        assertEquals(DeadlineReminderJob("Job job-1", listOf(obj("D1"), obj("D2")), listOf(obj("u-pat")), listOf(obj("OP-1"))), made(page, operatives))
    }

    @Test fun nothingFromThisPhonesOwnCopy() {
        assertNull(made(page.copy(fromCache = true), operatives))
        assertNull(made(page, operatives.copy(fromCache = true, serverAnswered = false)))
    }

    @Test fun nothingFromAListThatFailed() {
        assertNull(made(page.copy(failedSources = 1), operatives))
        assertNull(made(page, operatives.copy(failedSources = 1)))
    }

    @Test fun nothingBeforeThereIsAnAnswer() {
        for (state in listOf(DeadlinesState.Loading, DeadlinesState.RulesUnavailable, DeadlinesState.NotFound)) assertNull("$state", made(state, operatives))
        assertNull(made(page, null))
        assertNull(made(page, Live.RulesUnavailable))
    }
}
