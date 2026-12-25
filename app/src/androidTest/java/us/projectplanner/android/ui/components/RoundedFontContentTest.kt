package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertIsHeading
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

/**
 * iOS's rounded design (`design: .rounded`) is drawn in Nunito ([PPFont.Rounded]) exactly where iOS uses it, and the
 * system font everywhere else: a `PPNavyPageTitle` page title, `PPSectionHeader`, `PPStat` (the navy stat tile) and
 * initials avatars that iOS draws rounded; a page whose iOS title is the system's `.navigationTitle` and a section
 * header iOS draws in the system font keep Android's font. Typography only: no rule.
 */
@RunWith(AndroidJUnit4::class)
class RoundedFontContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun roundedWhereIosIsRoundedAndNowhereElse() {
        rule.setContent {
            Column {
                PPPage(title = "Annual leave report", tag = "rounded", onBack = {}, roundedTitle = true, inlineTitle = false) {
                    item { SectionTitle("Upcoming leave") }
                    item { SectionTitle("Approved clashes", rounded = false) }
                    item { NavyStats(listOf(NavyStat("12", "Pending manager signature", "rounded.stat"))) }
                    item { Avatar("Pat Paye", rounded = true) }
                    item { Avatar("Sam Site") }
                }
            }
        }
        assertEquals(PPFont.Rounded, layoutOf("Annual leave report").layoutInput.style.fontFamily)
        assertEquals(FontWeight.Bold, layoutOf("Annual leave report").layoutInput.style.fontWeight)
        assertEquals(PPFont.Rounded, layoutOf("Upcoming leave").layoutInput.style.fontFamily)
        assertNotEquals(PPFont.Rounded, layoutOf("Approved clashes").layoutInput.style.fontFamily)
        assertEquals(PPFont.Rounded, layoutOf("12").layoutInput.style.fontFamily)
        assertEquals(FontWeight.Bold, layoutOf("12").layoutInput.style.fontWeight)
        assertEquals(PPFont.Rounded, layoutOf("PP").layoutInput.style.fontFamily)
        assertNotEquals(PPFont.Rounded, layoutOf("SS").layoutInput.style.fontFamily)
        // The page's title and its section titles are headings for TalkBack, which jumps from one to the next.
        for (title in listOf("Annual leave report", "Upcoming leave", "Approved clashes")) rule.onNodeWithText(title).assertIsHeading()
    }

    @Test fun aSystemTitlePageKeepsTheSystemFont() {
        rule.setContent { PPPage(title = "Notifications", tag = "plain", onBack = {}, inlineTitle = false) { item { SectionTitle("Today") } } }
        assertNotEquals(PPFont.Rounded, layoutOf("Notifications").layoutInput.style.fontFamily)
    }

    /**
     * iOS `PPMenuRowLabel` and `PPGroupLabel` (`PPMenuComponents.swift:39–50`, :76–84): the row's name is body (17) in
     * the regular weight, its second line footnote (13), and the group's title footnote semibold with 0.8 tracking.
     */
    @Test fun menuRowsAndGroupTitlesAreTheIphonesSizesAndWeights() {
        rule.setContent {
            Column {
                GroupTitle("Navigate")
                MenuRow("Projects", Icons.Rounded.Folder, "sizes.row", onClick = {}, subtitle = "Every project", family = PPFamily.Sites, titleWeight = FontWeight.Normal)
            }
        }
        val name = layoutOf("Projects").layoutInput.style
        assertEquals(17.sp, name.fontSize)
        assertEquals(FontWeight.Normal, name.fontWeight)
        assertEquals(13.sp, layoutOf("Every project").layoutInput.style.fontSize)
        val group = layoutOf("NAVIGATE").layoutInput.style
        assertEquals(13.sp, group.fontSize)
        assertEquals(FontWeight.SemiBold, group.fontWeight)
        assertEquals(0.8.sp, group.letterSpacing)
    }

    /**
     * In the app's theme a page's words are iOS's Dynamic Type sizes at the default text size, with iOS's line heights and
     * no extra space between letters (parity A1): size, line height by iOS style name.
     */
    @Test fun theThemesTextStylesAreTheIphones() {
        val styles = mutableMapOf<String, TextStyle>()
        rule.setContent {
            ProjectPlannerTheme {
                val type = MaterialTheme.typography
                styles += mapOf(
                    "largeTitle" to type.headlineLarge, "title" to type.headlineMedium, "title2" to type.headlineSmall, "title3" to type.titleLarge,
                    "headline" to type.titleMedium, "body" to type.bodyLarge, "subheadline" to type.bodyMedium, "footnote" to type.bodySmall,
                    "caption" to type.labelMedium, "caption2" to type.labelSmall,
                )
                Text("Site diary", style = type.bodyLarge)
            }
        }
        rule.waitForIdle()
        assertEquals(
            mapOf(
                "largeTitle" to (34 to 41), "title" to (28 to 34), "title2" to (22 to 28), "title3" to (20 to 25), "headline" to (17 to 22),
                "body" to (17 to 22), "subheadline" to (15 to 20), "footnote" to (13 to 18), "caption" to (12 to 16), "caption2" to (11 to 13),
            ),
            styles.mapValues { (_, style) -> style.fontSize.value.toInt() to style.lineHeight.value.toInt() },
        )
        assertTrue(styles.values.all { it.letterSpacing == 0.sp })
        assertEquals(17.sp, layoutOf("Site diary").layoutInput.style.fontSize)
    }

    /** Nunito is really bundled and drawn: the same words at the same size lay out to another width than the system font's. */
    @Test fun nunitoIsBundledAndDrawn() {
        rule.setContent {
            Column {
                Text("Who is off, and when", fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, modifier = Modifier.testTag("nunito"))
                Text("Who is off, and when", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("system"))
            }
        }
        val nunito = rule.onNodeWithTag("nunito").fetchSemanticsNode().size.width
        val system = rule.onNodeWithTag("system").fetchSemanticsNode().size.width
        assertTrue("Nunito draws its own glyphs: $nunito px vs $system px", nunito != system)
    }

    /** The rounded words still fit in light and dark mode, at the largest text and on a small phone. */
    @Test fun roundedTitlesStayWholeUnderEveryCondition() {
        rule.showUnderEachCondition(content = {
            PPPage(title = "Annual leave report", tag = "rounded", onBack = {}, roundedTitle = true, inlineTitle = false) {
                item { SectionTitle("Who is off, and when") }
                item { NavyStats(listOf(NavyStat("12", "Pending manager signature", "rounded.stat"))) }
            }
        }) {
            rule.onNode(hasText("Annual leave report")).assertUsable()
            rule.assertTextsNotCut("rounded.page")
        }
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val node = rule.onNode(hasText(text, substring = false), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }
}
