package us.projectplanner.android.ui.jobview

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.JobVisibilityPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VisibilityPerson
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class JobVisibilityContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val page = JobVisibilityPage(
        SiteJob("p1", "projects", "P1", "High Street"),
        found = true,
        allowed = true,
        people = listOf(
            VisibilityPerson("olga", "Olga Gone", "olga@example.test", "inactive", canSee = true),
            VisibilityPerson("ollie", "Ollie Op", "ollie@example.test", "active", canSee = false),
            VisibilityPerson("ann", "Ann Active", "ann@example.test", "active", canSee = true),
            VisibilityPerson("pip", "Pip Pending", "pip@example.test", "pending", canSee = true),
        ),
    )

    @Test fun activeOperativesByDefaultWithWhoCanSeeTheJob() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}) }
        rule.onNodeWithText("Hide this job from these operatives").assertIsDisplayed()
        rule.onNodeWithText("P1 · High Street").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.hidden.ollie").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.visible.ann").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.row.pip").assertDoesNotExist()
    }

    @Test fun theFilterShowsEachSegment() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.filter.inactive").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.filter.pending").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.pip").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.filter.all").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertIsDisplayed()
    }

    @Test fun notAllowedShowsNoList() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page.copy(allowed = false, people = emptyList())), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.filter").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.list").assertDoesNotExist()
    }

    @Test fun aJobThatIsNotThereSaysSo() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page.copy(found = false, people = emptyList())), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.notFound").assertIsDisplayed()
        rule.onNodeWithText("Hide this job from these operatives").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.filter").assertDoesNotExist()
    }

    @Test fun loadingIsNeverEmpty() {
        rule.setContent { JobVisibilityContent(PageState.Loading, onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.loading").assertIsDisplayed()
    }
}
