package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The iPhone's segmented control and iOS `PPSegmentedPills` (`PPBookingComponents.swift:579–614`) keep their iOS look
 * but every segment takes touches over at least 48 dp, Android's touch target, in light and dark mode, at the largest
 * text and on a small phone. Look only: no rule.
 */
@RunWith(AndroidJUnit4::class)
class SegmentedControlsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val segments = listOf(PPSegment("seg.a"), PPSegment("seg.b"), PPSegment("seg.c", enabled = false))
    private val pills = listOf(PPSegment("pill.AM"), PPSegment("pill.PM"), PPSegment("pill.FULL_DAY"), PPSegment("pill.CUSTOM", enabled = false))

    @Test fun everySegmentIsAtLeast48dpTallUnderEveryCondition() {
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).padding(16.dp)) {
                PPSegmentedControl(segments, selectedIndex = 0, onSelect = {}, modifier = Modifier.fillMaxWidth()) { i, _ ->
                    Text(listOf("Order", "Quote", "Other")[i], fontSize = 13.sp, maxLines = 1)
                }
                PPSegmentedPills(pills, listOf("AM", "PM", "Full day", "Custom"), selectedIndex = 2, onSelect = {}, modifier = Modifier.fillMaxWidth())
            }
        }) {
            for (s in segments + pills) rule.onNodeWithTag(s.tag).assertUsable().assertHeightIsAtLeast(48.dp)
            rule.onNodeWithTag("seg.a").assertIsSelected()
            rule.onNodeWithTag("seg.b").assertIsNotSelected()
            rule.onNodeWithTag("seg.c").assertIsNotEnabled()
            rule.onNodeWithTag("pill.FULL_DAY").assertIsSelected()
            rule.onNodeWithTag("pill.AM").assertIsNotSelected()
            rule.onNodeWithTag("pill.CUSTOM").assertIsNotEnabled()
        }
    }
}
