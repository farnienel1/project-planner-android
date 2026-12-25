package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.OvertimeLines
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.assertNavyBackdrop
import us.projectplanner.android.ui.assertPlainNavyBar
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.leave.AnnualLeaveContent
import us.projectplanner.android.ui.leave.LeaveUi
import us.projectplanner.android.ui.pay.OvertimeLinesContent
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.site.PersonalSiteAuditsContent
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.works.WorksKind
import us.projectplanner.android.ui.works.WorksListContent
import us.projectplanner.android.ui.works.WorksUi
import kotlin.math.roundToInt

/**
 * iOS's navy backdrop (`PPNavyBackdrop` / `ppNavyHeader()`, `PPHomeComponents.swift:17–76`) and family icon tiles
 * (`PPIconTile`): drawn where iOS draws them, at the largest text, in dark mode and on a small phone, with nothing cut.
 * Look only: no rule.
 */
@RunWith(AndroidJUnit4::class)
class NavyBackdropContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Composable
    private fun DemoPage() {
        PPPage(title = "Annual leave report", tag = "demo", onBack = {}, subtitle = "Subtitle under the title", contentSheet = true, inlineTitle = false) {
            item { GroupTitle("Navigate") }
            item {
                PPCard {
                    MenuRow("Projects", Icons.Rounded.Folder, "demo.row", onClick = {}, subtitle = "Every project", family = PPFamily.Sites, titleWeight = FontWeight.Normal)
                    RowDivider()
                    MenuRow("Leave report", Icons.Rounded.WbSunny, "demo.tinted", onClick = {}, family = null, titleWeight = FontWeight.Normal)
                }
            }
            item { Box(Modifier.testTag("demo.tile")) { IconTile(Icons.Rounded.WbSunny, PPFamily.Trade) } }
        }
    }

    @Test fun aPageHeaderDrawsTheBackdropAndRowsDrawFamilyTilesUnderEveryCondition() {
        rule.showUnderEachCondition(content = { DemoPage() }) {
            rule.assertNavyBackdrop(900f)
            rule.assertTextsNotCut("demo.title")
            rule.onNodeWithTag("demo.row").assertUsable()
            rule.assertFamilyTile("demo.row", PPFamily.Sites)
            rule.assertTextsNotCut("demo.row")
            rule.onNodeWithTag("demo.tile").assertUsable()
            rule.assertFamilyTile("demo.tile", PPFamily.Trade)
        }
    }

    @Test fun aRowIosDrawsTintedKeepsItsTintedTile() {
        rule.setContent { DemoPage() }
        val tiles = rule.onAllNodes(
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("demo.tinted")) and
                androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(PPTileFamilyKey),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue("the tinted row drew a family tile", tiles.isEmpty())
    }

    @Test fun theProjectsAndAnnualLeaveHeadersDrawTheBackdrop() {
        // An operative's list keeps its header while it loads; everyone else's shows the bar alone (iOS `showsBlockingLoader`).
        rule.showUnderEachCondition(content = { WorksListContent(WorksKind.Projects, WorksUi.Loading, onChoose = {}, operativeMode = true) }) {
            rule.assertNavyBackdrop(900f)
            rule.assertTextsNotCut("projects.title")
        }
    }

    @Test fun theAnnualLeaveHeaderDrawsTheBackdrop() {
        rule.showUnderEachCondition(content = { AnnualLeaveContent(LeaveUi.Loading, onPage = {}, onMonth = {}) }) {
            rule.assertNavyBackdrop(900f)
            rule.assertTextsNotCut("leave.title")
        }
    }

    /** Pages whose iOS twin has only `.ppNavyNavigationBar()` keep a flat navy header: no grid, no glow. */
    @Test fun aPlainBarPageDrawsFlatNavyUnderEveryCondition() {
        rule.showUnderEachCondition(content = {
            PPPage(title = "Change password", tag = "plain", onBack = {}, subtitle = "Subtitle under the title", plainBar = true, inlineTitle = false) {
                item { PPCard { MenuRow("Projects", Icons.Rounded.Folder, "plain.row", onClick = {}, family = PPFamily.Sites, titleWeight = FontWeight.Normal) } }
            }
        }) {
            rule.assertPlainNavyBar()
            rule.assertTextsNotCut("plain.title")
            rule.onNodeWithTag("plain.row").assertUsable()
        }
    }

    /**
     * Pages whose iOS twin has no navy at all (only an inline `.navigationTitle`, the system's bar; owner ruling 16 Dec,
     * #217 owner question 6) draw no navy: no flat bar and no backdrop. The title is inline and whole, the back chevron
     * usable, and a header chip reads on the page colour, under every condition.
     */
    @Test fun aSystemBarPageDrawsNoNavyUnderEveryCondition() {
        rule.showUnderEachCondition(content = {
            PPPage(
                inlineTitle = false,
                title = "Timesheet", tag = "system", onBack = {}, subtitle = "Subtitle under the title", systemBar = true,
                header = { HeaderChip("Active · 3", selected = false, tag = "system.chip") {} },
            ) {
                item { PPCard { MenuRow("Projects", Icons.Rounded.Folder, "system.row", onClick = {}, family = PPFamily.Sites, titleWeight = FontWeight.Normal) } }
            }
        }) {
            val navy = rule.onAllNodes(
                androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(PPNavyPlainBarKey) or androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(PPNavyBackdropKey),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertTrue("navy drawn on a page whose iOS twin has the system's bar", navy.isEmpty())
            rule.onNodeWithTag("system.systemBar").assertUsable()
            rule.onNodeWithTag("system.back").assertUsable()
            rule.onNodeWithTag("system.title").assertUsable()
            rule.onNodeWithTag("system.chip").assertUsable()
            rule.onNodeWithTag("system.row").assertUsable()
        }
    }

    /** The system bar's pixels are the page colour (no navy), as iOS's bar on `systemGroupedBackground`. */
    @Test fun theSystemBarIsThePageColour() {
        rule.setContent { PPPage(title = "Timesheet", tag = "system", onBack = {}, systemBar = true) { item { PPCard { InfoRow("Hours", "8") } } } }
        val bar = rule.onNodeWithTag("system.systemBar").captureToImage().toPixelMap()
        assertNear("the system bar's bottom right", PPInk.Page, bar[bar.width - 2, bar.height - 2])
        assertNear("the system bar's top right", PPInk.Page, bar[bar.width - 2, 1])
    }

    /** A system-bar page with its own colour (the job location's works canvas): the bar and page are that colour. */
    @Test fun aSystemBarPageCanTakeItsOwnColour() {
        rule.setContent { PPPage(title = "Site location", tag = "system", onBack = {}, systemBar = true, systemBarPage = PPInk.WorksCanvas) { item { PPCard { InfoRow("Hours", "8") } } } }
        val bar = rule.onNodeWithTag("system.systemBar").captureToImage().toPixelMap()
        assertNear("the system bar's bottom right", PPInk.WorksCanvas, bar[bar.width - 2, bar.height - 2])
        val page = rule.onNodeWithTag("system.page").captureToImage().toPixelMap()
        assertNear("the page's bottom right", PPInk.WorksCanvas, page[page.width - 2, page.height - 2])
    }

    @Test fun theOvertimeLinesPageKeepsIosFlatBar() {
        rule.showUnderEachCondition(content = {
            OvertimeLinesContent(PageState.Ready(OvertimeLines("Pat Paye", false, "26 Nov – 25 Dec", emptyList(), 0.0, "", "")), onBack = {})
        }) {
            rule.assertPlainNavyBar()
        }
    }

    @Test fun thePersonalAuditsPageKeepsIosFlatBar() {
        // The title is the rulebook's, so it is there with the page (nothing while it loads).
        val page = PersonalAuditsPage("Personal", "Only you can see your personal site audits.", emptyList())
        rule.showUnderEachCondition(content = { PersonalSiteAuditsContent(PageState.Ready(page), onBack = {}, onOpen = {}) }) {
            rule.assertPlainNavyBar()
            rule.assertTextsNotCut("personalAudits.title")
        }
    }

    /**
     * The pixels: a navy card (bleed 0) shows the glow top right and the grid lines; a header (bleed 900) shows the
     * grid but not the glow, which iOS places 900 above the header.
     */
    @Test fun theBackdropDrawsTheGridAndPutsTheGlowWhereIosDoes() {
        rule.setContent {
            Column {
                Box(Modifier.size(300.dp, 200.dp).ppNavyBackdrop().testTag("card"))
                Box(Modifier.size(300.dp, 200.dp).ppNavyHeader().testTag("header"))
                Box(Modifier.size(300.dp, 60.dp).ppNavyPlainBar().testTag("plain"))
            }
        }
        val density = rule.density.density
        fun PixelMap.at(xDp: Float, yDp: Float): Color = this[(xDp * density).roundToInt(), (yDp * density).roundToInt()]
        val navy = PPColor.Navy

        val card = rule.onNodeWithTag("card").captureToImage().toPixelMap()
        // The glow's centre is 60 in from the right and 90 down: about 55 % of #4B87FF over the navy there.
        val glow = card.at(240f, 95f)
        assertTrue("no glow top right on a card: $glow", glow.blue > navy.blue + 0.35f)
        // Bottom left, off the grid and out of the glow's 150 reach: plain navy.
        assertNear("a card's bottom left", navy, card.at(5f, 195f))
        // A grid line (every 18 from the left) is lighter than the navy beside it, out of the glow's reach.
        val line = card.at(126f, 195f)
        val beside = card.at(135f, 195f)
        assertTrue("no grid line on a card: $line beside $beside", line.red > beside.red + 3f / 255f)

        val header = rule.onNodeWithTag("header").captureToImage().toPixelMap()
        // Top right, off the grid: no glow on a header (iOS puts it 900 above).
        assertNear("a header's top right", navy, header.at(290f, 5f))
        val headerLine = header.at(126f, 5f)
        assertTrue("no grid line on a header: $headerLine", headerLine.red > navy.red + 5f / 255f)

        // The flat bar: navy on the grid's line and in the top right alike.
        val plain = rule.onNodeWithTag("plain").captureToImage().toPixelMap()
        assertNear("the flat bar on a grid line", navy, plain.at(126f, 5f))
        assertNear("the flat bar's top right", navy, plain.at(290f, 5f))
    }

    private fun assertNear(what: String, expected: Color, actual: Color) {
        val off = maxOf(kotlin.math.abs(expected.red - actual.red), kotlin.math.abs(expected.green - actual.green), kotlin.math.abs(expected.blue - actual.blue))
        assertTrue("$what is $actual, not $expected", off <= 3f / 255f)
    }
}
