package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.JobActiveUsersPage
import us.projectplanner.android.data.JobVisibilityPage
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.clients.ClientDetailContent
import us.projectplanner.android.ui.clients.ClientDetailUi
import us.projectplanner.android.ui.job.JobDetailContent
import us.projectplanner.android.ui.job.JobLocationContent
import us.projectplanner.android.ui.job.JobUi
import us.projectplanner.android.ui.jobactive.JobActiveUsersContent
import us.projectplanner.android.ui.jobedit.JobFormContent
import us.projectplanner.android.ui.jobedit.JobFormUi
import us.projectplanner.android.ui.jobview.JobVisibilityContent
import us.projectplanner.android.ui.deadlines.DeadlinesContent
import us.projectplanner.android.ui.deadlines.DeadlinesUi
import us.projectplanner.android.ui.materials.CatalogueItemContent
import us.projectplanner.android.ui.materials.WholesalerContent
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.people.PersonContent
import us.projectplanner.android.ui.schedule.JobSchedulingContent
import us.projectplanner.android.ui.schedule.JobSchedulingUi
import us.projectplanner.android.ui.schedulesub.ScheduleSubcontractorActions
import us.projectplanner.android.ui.schedulesub.ScheduleSubcontractorContent
import us.projectplanner.android.ui.schedulesub.ScheduleSubcontractorUi
import us.projectplanner.android.ui.schedulewizard.ScheduleBookingActions
import us.projectplanner.android.ui.schedulewizard.ScheduleBookingContent
import us.projectplanner.android.ui.schedulewizard.ScheduleBookingUi
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.site.PersonalSiteAuditContent
import us.projectplanner.android.ui.site.SiteAuditDetailContent
import us.projectplanner.android.ui.subcontractors.FirmContent
import us.projectplanner.android.ui.tasks.JobTasksContent
import us.projectplanner.android.ui.tasks.JobTasksUi
import us.projectplanner.android.ui.tasks.TaskDetailContent
import us.projectplanner.android.ui.tasks.TaskDetailUi

/** Known issue #1678: a page of one record that the phone could not read said that it was gone. Every such page, without a signal. */
@RunWith(AndroidJUnit4::class)
class RecordNotReadContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val why = NotRead.WAITING
    private val job = SiteJob("p1", "projects", "P1", "High Street")

    /** Each page by its tag, with the tag of what it says of a record that is gone. */
    private val pages: List<Triple<String, String, @Composable () -> Unit>> = listOf(
        Triple("job", "job.notFound") { JobDetailContent(JobUi.Unread(why), {}, {}, {}) },
        Triple("jobLocation", "jobLocation.notFound") { JobLocationContent(JobUi.Unread(why), {}) },
        Triple("jobForm", "jobForm.unavailable") { JobFormContent(JobFormUi.Unread(why), creating = false, smallWorks = false) },
        Triple("jobTasks", "jobTasks.notFound") { JobTasksContent(JobTasksUi.Unread(why), {}, {}, {}) },
        Triple("task", "task.notFound") { TaskDetailContent(TaskDetailUi.Unread(why), {}) },
        Triple("deadlines", "deadlines.notShown") { DeadlinesContent(DeadlinesUi.Unread(why), {}, {}, {}) },
        Triple("jobgrid", "jobgrid.notFound") { JobSchedulingContent(JobSchedulingUi.Unread(why), {}, {}) },
        Triple("scheduleOperative", "scheduleOperative.notFound") { ScheduleBookingContent(ScheduleBookingUi.Unread(why), ScheduleBookingActions()) },
        Triple("scheduleSubcontractor", "scheduleSubcontractor.notFound") { ScheduleSubcontractorContent(ScheduleSubcontractorUi.Unread(why), ScheduleSubcontractorActions()) },
        Triple("userProfile", "userProfile.notFound") { PersonContent(PageState.RecordUnread(why), {}) },
        Triple("clientDetails", "clientDetails.notFound") { ClientDetailContent(PageState.Ready(ClientDetailUi(null, emptyList()), missing = why), {}, {}) },
        Triple("firm", "firm.notFound") { FirmContent(PageState.Ready(null, missing = why), {}) },
        Triple("wholesaler", "wholesaler.gone") { WholesalerContent(PageState.Ready(null, missing = why), {}) },
        Triple("catalogueItem", "catalogueItem.gone") { CatalogueItemContent(PageState.Ready(null, missing = why), {}) },
        Triple("siteAuditDetail", "siteAuditDetail.notFound") { SiteAuditDetailContent(PageState.Ready(SiteAuditsPage(job, emptyList()), missing = why), "a1", {}, {}) },
        Triple("personalAudit", "personalAudit.notFound") { PersonalSiteAuditContent(PageState.Ready(PersonalAuditsPage("", "", emptyList()), missing = why), "a1", {}) },
        Triple("projectVisibilitySettings", "projectVisibilitySettings.notFound") {
            JobVisibilityContent(PageState.Ready(JobVisibilityPage(job, found = false, allowed = true, people = emptyList()), missing = why), {})
        },
        Triple("projectActiveOperatives", "projectActiveOperatives.unavailable") {
            JobActiveUsersContent(PageState.Ready(JobActiveUsersPage(job, found = false, allowed = false, users = null, complete = true), missing = why), {})
        },
    )

    @Test fun aRecordNobodyCouldReadIsNotSaidToBeGone() {
        var at by mutableStateOf(0)
        var asked = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asked++ }) { WithSignal(online = false) { key(at) { pages[at].third() } } } }
        pages.forEachIndexed { index, (tag, gone, _) ->
            rule.runOnIdle { at = index }
            rule.onNodeWithTag("$tag.notRead.title", useUnmergedTree = true).assertExists(tag).assertTextEquals("Not loaded yet")
            rule.onNodeWithTag("$tag.notRead.message", useUnmergedTree = true).assertTextEquals("Check your connection and try again.")
            rule.onNodeWithTag(gone).assertDoesNotExist()
            rule.onNodeWithTag("$tag.notRead.retry").performClick()
            rule.runOnIdle { assertEquals(tag, index + 1, asked) }
        }
    }

    /** With a signal it is still loading. The record that comes after all is shown, whatever else was not read. */
    @Test fun withASignalARecordIsStillLoadingAndOneThatIsThereIsShown() {
        rule.setContent { WithSignal(online = true) { TaskDetailContent(TaskDetailUi.Unread(why), {}) } }
        rule.onNodeWithTag("task.loading").assertIsDisplayed()
        rule.onNodeWithTag("task.notRead").assertDoesNotExist()
        val there = PageState.Ready("here", missing = why)
        assertEquals(there, there.record { true })
        assertEquals(PageState.RecordUnread(why), there.record { false })
        assertEquals("the server said so", PageState.Ready("here"), PageState.Ready("here").record { false })
    }

    @Test fun itsWordsFitUnderEachCondition() {
        rule.showUnderEachCondition(content = { WithSignal(online = false) { NotReadCard(why, "record", record = true) } }) { rule.assertTextsNotCut("record.notRead") }
    }
}
