package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.ui.home.HomeRefreshButton
import us.projectplanner.android.ui.leave.AnnualLeaveContent
import us.projectplanner.android.ui.leave.LeaveUi
import us.projectplanner.android.ui.materials.JobMaterialsContent
import us.projectplanner.android.ui.notifications.NotificationsInboxContent
import us.projectplanner.android.ui.people.ManageUsersContent
import us.projectplanner.android.ui.people.RosterContent
import us.projectplanner.android.ui.switchorg.SwitchOrganisationContent
import us.projectplanner.android.ui.switchorg.SwitchOrganisationUi
import us.projectplanner.android.ui.tasks.TasksHubContent
import us.projectplanner.android.ui.tasks.TasksHubUi
import us.projectplanner.android.ui.works.WorksKind
import us.projectplanner.android.ui.works.WorksListContent
import us.projectplanner.android.ui.works.WorksUi

/**
 * Home's ↻ button (iOS `home.refresh`) and pull to refresh on the lists where iOS has `.refreshable`. Drawing and
 * wiring only: what a refresh does is `ConnectionRefresh` (JVM) and `OfflineSyncControl` (core:data).
 */
@RunWith(AndroidJUnit4::class)
class PullToRefreshContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var pulls = 0
    private val refresh = PageRefresh(refreshing = false) { pulls++ }

    private fun pull(tag: String, content: @Composable () -> Unit) {
        rule.setContent(content)
        rule.onNodeWithTag(tag).performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 600) }
        rule.waitForIdle()
        assertEquals("a pull on $tag", 1, pulls)
    }

    @Test fun theHomeRefreshButtonIsLabelledRefreshAndRefreshes() {
        var taps = 0
        rule.setContent { HomeRefreshButton(busy = false, onClick = { taps++ }) }
        rule.onNodeWithTag("home.refresh")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Refresh")))
            .assertIsEnabled()
            .performClick()
        assertEquals(1, taps)
        rule.onNodeWithTag("home.refresh.spinner").assertDoesNotExist()
    }

    /** iOS: a spinner in place of the arrow, and the button disabled, while the refresh runs. */
    @Test fun theHomeRefreshButtonSpinsAndIgnoresTapsWhileBusy() {
        var taps = 0
        rule.setContent { HomeRefreshButton(busy = true, onClick = { taps++ }) }
        rule.onNodeWithTag("home.refresh.spinner", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("home.refresh").assertIsNotEnabled().performClick()
        assertEquals(0, taps)
    }

    @Test fun pullingProjectsRefreshes() = pull("projects.list") {
        WorksListContent(WorksKind.Projects, WorksUi.Loading, onChoose = {}, refresh = refresh)
    }

    @Test fun pullingSmallWorksRefreshes() = pull("smallWorks.list") {
        WorksListContent(WorksKind.SmallWorks, WorksUi.Loading, onChoose = {}, refresh = refresh)
    }

    @Test fun pullingNotificationsRefreshes() = pull("notifications.page") {
        NotificationsInboxContent(AccountLoad.Ready(emptyList()), "Europe/London", onBack = {}, refresh = refresh, onOpen = {})
    }

    @Test fun pullingTasksRefreshes() = pull("tasks.page") {
        TasksHubContent(TasksHubUi.Loading, {}, {}, {}, {}, refresh = refresh)
    }

    @Test fun pullingAnnualLeaveRefreshes() = pull("leave.screen") {
        AnnualLeaveContent(LeaveUi.Loading, onPage = {}, onMonth = {}, refresh = refresh)
    }

    @Test fun pullingManagersRefreshes() = pull("managers.page") {
        RosterContent(PageState.Loading, "managers", {}, {}, {}, refresh = refresh)
    }

    @Test fun pullingOperativesRefreshes() = pull("operatives.page") {
        RosterContent(PageState.Loading, "operatives", {}, {}, {}, refresh = refresh)
    }

    @Test fun pullingManageUsersRefreshes() = pull("manageUsers.page") {
        ManageUsersContent(PageState.Loading, {}, {}, {}, {}, refresh = refresh)
    }

    /** iOS `MaterialsView` `.refreshable { await loadMaterials(isInitial: false) }`. */
    @Test fun pullingMaterialsRefreshes() = pull("materials.page") {
        JobMaterialsContent(PageState.Loading, onBack = {}, onWeek = {}, onDay = {}, onHistory = {}, refresh = refresh)
    }

    /** iOS `SwitchOrganisationView` `.refreshable { await reloadMemberships() }`. */
    @Test fun pullingSwitchOrganisationReadsTheListAgain() = pull("switchOrganisation.page") {
        SwitchOrganisationContent(SwitchOrganisationUi(rows = emptyList()), onChoose = {}, onRefresh = { pulls++ })
    }

    /** A page given no refresh has no pull (the pages iOS gives no `.refreshable`). */
    @Test fun aPageWithoutRefreshHasNoPull() {
        rule.setContent { WorksListContent(WorksKind.Projects, WorksUi.Loading, onChoose = {}) }
        rule.onNodeWithTag("projects.refreshable").assertDoesNotExist()
        rule.onNodeWithTag("projects.list").performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 600) }
        rule.waitForIdle()
        assertEquals(0, pulls)
    }
}
