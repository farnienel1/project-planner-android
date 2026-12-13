package us.projectplanner.android.ui.settings

import androidx.compose.ui.test.performClick
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertIsNamedSwitch
import us.projectplanner.android.ui.assertNoUnnamedToggles

/**
 * The organisation settings' read-only switches (`ReadOnlySwitchRow`: carry over, clashes, weekends, cut-off…) as iOS
 * shows a disabled `Toggle`: one switch named by its title, its state read out, and off for taps.
 */
@RunWith(AndroidJUnit4::class)
class ReadOnlySwitchRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun aReadOnlySwitchIsNamedSaysItsStateAndCannotBeFlipped() {
        rule.setContent {
            Column {
                ReadOnlySwitchRow("Carry over unused days", on = true, tag = "carry")
                ReadOnlySwitchRow("Include weekends", on = false, tag = "weekends", subtitle = "Saturday and Sunday count")
            }
        }
        rule.onNodeWithTag("carry").assertIsNamedSwitch("Carry over unused days").assertIsOn().assertIsNotEnabled()
        rule.onNodeWithTag("weekends").assertIsNamedSwitch("Include weekends").assertIsOff().assertIsNotEnabled()
        rule.onNodeWithText("Saturday and Sunday count", useUnmergedTree = true).assertIsDisplayed()
        rule.assertNoUnnamedToggles()
    }

    /** At twice the font size on a small phone the title still shows and the row stays inside the phone's width. */
    @Test fun atTwiceTheFontSizeTheTitleStillShows() {
        rule.setContent {
            SmallPhoneLargeFont { ReadOnlySwitchRow("Detect booking clashes across the organisation", on = true, tag = "clashes") }
        }
        rule.onNodeWithText("Detect booking clashes across the organisation", useUnmergedTree = true).assertIsDisplayed()
        val row = rule.onNodeWithTag("clashes").assertIsNamedSwitch("Detect booking clashes").getUnclippedBoundsInRoot()
        assertTrue("row right edge ${row.right}", row.right <= 360.dp)
    }

    /** A tap on a read-only switch, or on its words, changes nothing: it stays as stored. */
    @Test fun aTapOnAReadOnlySwitchChangesNothing() {
        rule.setContent { ReadOnlySwitchRow("Carry over unused days", on = true, tag = "carry") }
        rule.onNodeWithTag("carry").performClick()
        rule.onNodeWithText("Carry over unused days", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("carry").assertIsOn().assertIsNotEnabled()
    }
}
