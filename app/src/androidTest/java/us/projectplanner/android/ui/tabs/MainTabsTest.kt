package us.projectplanner.android.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainTabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show() = rule.setContent { MainTabs { tab -> Text("showing ${tab.name}") } }

    @Test fun opensOnHomeWithTheIphoneBar() {
        show()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.home").assertIsSelected()
        listOf("tab.projects", "tab.smallWorks", "tab.more").forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
        // Only the tabs everyone gets: Home, Projects, Small Works, More. Role tabs wait for the rulebook (P17).
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(4)
    }

    @Test fun barTabSwitches() {
        show()
        rule.onNodeWithTag("tab.smallWorks").performClick()
        rule.onNodeWithText("showing SmallWorks").assertIsDisplayed()
        rule.onNodeWithTag("tab.smallWorks").assertIsSelected()
    }

    @Test fun moreListsAnnualLeaveAndSettings() {
        show()
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.tab.leave").assertIsDisplayed()
        rule.onNodeWithTag("more.tab.settings").performClick()
        rule.onNodeWithText("showing Settings").assertIsDisplayed()
        rule.onNodeWithTag("tab.more").assertIsSelected()
    }

    @Test fun chosenTabSurvivesRotation() {
        val restore = StateRestorationTester(rule)
        restore.setContent { MainTabs { tab -> Text("showing ${tab.name}") } }
        rule.onNodeWithTag("tab.projects").performClick()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("showing Projects").assertIsDisplayed()
    }

    @Test fun backReturnsHome() {
        show()
        rule.onNodeWithTag("tab.projects").performClick()
        Espresso.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }
}
