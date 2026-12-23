package us.projectplanner.android.ui.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes

/** Which pages keep the bottom bar ([MainTab.pushes]): those the iPhone pushes inside the open tab. Look only, no rule. */
class TabPushesTest {
    private fun orgPage(section: String) = Page(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to section))

    @Test fun settingsPagesKeepTheBarInSettingsOnly() {
        listOf(Page(Routes.APPEARANCE), Page(Routes.MY_PROFILE), Page(Routes.ORGANISATION_SETTINGS), orgPage("payRuns"), Page(Routes.HELP)).forEach { page ->
            assertEquals(page.route, listOf(MainTab.Settings), MainTab.entries.filter { it.pushes(page) })
        }
    }

    /** iOS `OrganisationSettingsHubView` :338: Company details is a sheet; every other section is a `NavigationLink`. */
    @Test fun companyDetailsIsASheet() {
        assertFalse(MainTab.Settings.pushes(orgPage("company")))
        listOf("currency", "hours", "leave", "schedule", "warnings", "cutOff", "payRuns").forEach { assertTrue(it, MainTab.Settings.pushes(orgPage(it))) }
    }

    @Test fun aDetailPageKeepsTheBarInItsOwnTab() {
        assertTrue(MainTab.AnnualLeave.pushes(Page(Routes.PERSON_LEAVE)))
        assertTrue(MainTab.SubContractors.pushes(Page(Routes.SUBCONTRACTOR)))
        assertTrue(MainTab.Wholesalers.pushes(Page(Routes.WHOLESALER)))
    }

    /** iOS: a job hides the bar (`HideBottomMenuKey`); people, tasks and the menu's pages are sheets or full-screen covers. */
    @Test fun jobsAndSheetsCoverTheBar() {
        listOf(Routes.JOB, Routes.JOB_CREATE, Routes.PERSON, Routes.TASKS, Routes.TIMESHEETS, Routes.LEAVE_REPORT).forEach { route ->
            assertEquals(route, emptyList<MainTab>(), MainTab.entries.filter { it.pushes(Page(route)) })
        }
    }
}
