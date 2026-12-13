package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertIsNamedRadioButton

/**
 * The claim form's "Approved by" list (iOS `Picker("Approved by (required)")` in `PayeClaimsViews`): each approver is
 * one radio button named by its line, so TalkBack reads "Mia Manager (Line manager), Radio button, selected".
 */
@RunWith(AndroidJUnit4::class)
class ClaimApproverRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(largeFont: Boolean = false) {
        rule.setContent {
            var chosen by remember { mutableStateOf("mia") }
            val rows = @Composable {
                Column {
                    ClaimApproverRow("Mia Manager (Line manager)", selected = chosen == "mia", tag = "approver.mia") { chosen = "mia" }
                    ClaimApproverRow("Ada Admin (Admin)", selected = chosen == "ada", tag = "approver.ada") { chosen = "ada" }
                }
            }
            if (largeFont) SmallPhoneLargeFont(rows) else rows()
        }
    }

    @Test fun eachApproverIsOneNamedRadioButtonAndItsWordsPickIt() {
        show()
        rule.onNodeWithTag("approver.mia").assertIsNamedRadioButton("Mia Manager (Line manager)").assertIsSelected()
        rule.onNodeWithTag("approver.ada").assertIsNamedRadioButton("Ada Admin (Admin)").assertIsNotSelected()
        rule.onNodeWithText("Ada Admin (Admin)", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("approver.ada").assertIsSelected()
        rule.onNodeWithTag("approver.mia").assertIsNotSelected()
        // One radio button per approver: the drawn circle is not a second, unnamed one.
        assertEquals(2, rule.onAllNodes(isSelectable()).fetchSemanticsNodes().size)
    }

    @Test fun atTwiceTheFontSizeTheNamesStillShowInsideThePhone() {
        show(largeFont = true)
        rule.onNodeWithText("Mia Manager (Line manager)", useUnmergedTree = true).assertIsDisplayed()
        val row = rule.onNodeWithTag("approver.ada").assertIsNamedRadioButton("Ada Admin").getUnclippedBoundsInRoot()
        assertTrue("row right edge ${row.right}", row.right <= 360.dp)
    }
}
