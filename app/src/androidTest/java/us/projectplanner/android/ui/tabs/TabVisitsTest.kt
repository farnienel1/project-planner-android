package us.projectplanner.android.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.tabVisits

/** Projects and Small works start again on each new visit of their tab (iOS builds the screen anew); nothing else counts. */
@RunWith(AndroidJUnit4::class)
class TabVisitsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun onlyAnotherTabIsANewVisit() {
        var tab by mutableStateOf(MainTab.Projects)
        var other by mutableStateOf(0)
        var seen = -1
        rule.setContent {
            other
            seen = tabVisits(tab)
        }
        rule.runOnIdle { assertEquals(0, seen); other++ }
        rule.runOnIdle { assertEquals(0, seen); tab = MainTab.Home }
        rule.runOnIdle { assertEquals(1, seen); tab = MainTab.Projects }
        rule.runOnIdle { assertEquals(2, seen) }
    }
}
