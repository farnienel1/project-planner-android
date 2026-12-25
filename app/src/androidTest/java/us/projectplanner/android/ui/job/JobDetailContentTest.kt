package us.projectplanner.android.ui.job

import androidx.activity.ComponentActivity
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import us.projectplanner.android.ui.textOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.familyTileIn
import us.projectplanner.android.ui.theme.PPFamily
import kotlin.math.abs
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class JobDetailContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ready(
        managers: String? = "Mo Manager",
        location: String? = "1 High Street",
        description: String? = "Fit-out",
        daysLeft: Int? = 12,
        daysCaption: String? = null,
        mapsUrl: String? = MAPS_URL,
    ) = JobUi.Ready(
        smallWorks = false, jobNumber = "P-104", siteName = "High Street", client = "Acme", status = "active",
        typeLabel = "CAT A", openTasks = 2, progress = 37, daysLeft = daysLeft, daysCaption = daysCaption,
        tiles = listOf(
            JobTileUi(JobTile.Scheduling, 1, danger = true),
            JobTileUi(JobTile.Tasks, 2, danger = false),
            JobTileUi(JobTile.Deadlines, null, danger = false),
        ),
        managers = managers, timeline = "01 Dec 26 – 20 Dec 26", description = description, location = location, offline = false,
        mapsUrl = mapsUrl,
    )

    private val opened = mutableListOf<JobTile>()
    private var locations = 0

    private fun show(ui: JobUi) = rule.setContent { JobDetailContent(ui, onBack = {}, onOpenTile = { opened += it }, onOpenLocation = { locations++ }) }

    /** A notice's section (iOS `applyCatalogueDeepLinkFocus`): opened once the job shows, once, and only a tile this person has. */
    @Test fun aNoticesSectionOpensOnceTheJobShows() {
        var ui by mutableStateOf<JobUi>(JobUi.Loading)
        var tile by mutableStateOf(JobTile.Deadlines)
        rule.setContent { key(tile) { OpenStartTile(ui, tile) { opened += it } } }
        rule.waitForIdle()
        assertEquals("not before the job shows", emptyList<JobTile>(), opened)
        ui = ready()
        rule.waitForIdle()
        ui = ready(daysLeft = 11)
        rule.waitForIdle()
        assertEquals(listOf(JobTile.Deadlines), opened)
        tile = JobTile.Variations
        rule.waitForIdle()
        assertEquals("no Variations tile: the job stays", listOf(JobTile.Deadlines), opened)
    }

    @Test fun theHeroAndTiles() {
        show(ready())
        // iOS `detailRootTitle` in the bar, then `detailHeroCard`: the client over the job number, the site name under it.
        rule.onNodeWithTag("job.title").assertTextEquals("Project")
        rule.onNodeWithTag("job.hero.client").assertTextEquals("ACME")
        rule.onNodeWithTag("job.hero.number").assertTextEquals("P-104")
        rule.onNodeWithTag("job.hero.site").assertTextEquals("High Street")
        val tops = listOf("client", "number", "site").map { rule.onNodeWithTag("job.hero.$it").getUnclippedBoundsInRoot().top }
        assertEquals("the client first, the site last", tops.sorted(), tops)
        rule.onNodeWithTag("job.hero.type").assertTextEquals("CAT A")
        rule.onNodeWithText("Open tasks").assertIsDisplayed()
        rule.onNodeWithTag("job.tile.Scheduling.badge", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("job.tile.Tasks.badge", useUnmergedTree = true).assertTextEquals("2")
        rule.onNodeWithText("My Tasks").assertIsDisplayed()
        rule.onNodeWithTag("job.tile.Deadlines").performClick()
        assertEquals(listOf(JobTile.Deadlines), opened)
    }

    /**
     * iOS `overviewTiles` and `PPManageTileLabel`: Home's quick-action tiles, four in a row on the page itself (no card),
     * the count on the icon's top right corner, 6 out.
     */
    @Test fun theManageTilesAreHomesQuickActionTiles() {
        val tiles = listOf(JobTile.Scheduling, JobTile.Tasks, JobTile.Materials, JobTile.HealthSafety, JobTile.Deadlines)
        show(ready().copy(tiles = tiles.map { JobTileUi(it, if (it == JobTile.Scheduling) 12 else null, danger = it == JobTile.Scheduling) }))
        rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.tile.Scheduling"))
        val tops = tiles.map { rule.onNodeWithTag("job.tile.$it").getUnclippedBoundsInRoot().top }
        assertEquals("the first four side by side", 1, tops.take(4).distinct().size)
        assertTrue("the fifth in the next row", tops[4] > tops[0])

        rule.onNodeWithTag("job.tile.Materials").assertUsable()
        rule.assertLiftedTile("job.tile.Materials", PPFamily.Trade)
        // No card: the page itself shows by the tile's edge, beside the name's empty second line.
        val pixels = rule.onNodeWithTag("job.tile.Materials").captureToImage().toPixelMap()
        val edge = with(rule.density) { pixels[2.dp.roundToPx(), pixels.height - 14.dp.roundToPx()] }
        val off = listOf(edge.red - PPInk.Page.red, edge.green - PPInk.Page.green, edge.blue - PPInk.Page.blue).maxOf { abs(it) }
        assertTrue("the tile's edge is $edge, not the page's ${PPInk.Page}", off <= 3f / 255f)

        val icon = rule.familyTileIn("job.tile.Scheduling").getUnclippedBoundsInRoot()
        val badge = rule.onNodeWithTag("job.tile.Scheduling.badge", useUnmergedTree = true).assertTextEquals("12").getUnclippedBoundsInRoot()
        assertEquals("6 past the icon's right edge", icon.right.value + 6f, badge.right.value, 1f)
        assertEquals("6 above its top", icon.top.value - 6f, badge.top.value, 1f)
        assertTrue("at least 20 high: ${badge.height}", badge.height >= 19.5.dp)
    }

    /** iOS `openVariationCount` on the Variations tile: how many are open, and no badge at none or while it is not known. */
    @Test fun theVariationsTileShowsHowManyAreOpen() {
        var open by mutableStateOf<Int?>(4)
        rule.setContent {
            val job = ready().let { it.copy(smallWorks = true, tiles = it.tiles + JobTileUi(JobTile.Variations, open, danger = false)) }
            JobDetailContent(job, onBack = {}, onOpenTile = { opened += it }, onOpenLocation = {})
        }
        rule.onNodeWithTag("job.title").assertTextEquals("Small work")
        rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.tile.Variations"))
        rule.onNodeWithTag("job.tile.Variations.badge", useUnmergedTree = true).assertTextEquals("4")
        rule.onNodeWithTag("job.tile.Variations").performClick()
        assertEquals(listOf(JobTile.Variations), opened)
        listOf(0, null).forEach { none ->
            open = none
            rule.waitForIdle()
            rule.onNodeWithTag("job.tile.Variations.badge", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /** P32 (1.144.0): the Active users tile, last in Manage, with how many people were booked on the job. */
    @Test fun theActiveUsersTile() {
        show(ready().let { it.copy(tiles = it.tiles + JobTileUi(JobTile.ActiveUsers, 3, danger = false)) })
        rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.tile.ActiveUsers"))
        rule.onNodeWithText("Active users").assertIsDisplayed()
        rule.onNodeWithTag("job.tile.ActiveUsers.badge", useUnmergedTree = true).assertTextEquals("3")
        rule.onNodeWithTag("job.tile.ActiveUsers").performClick()
        assertEquals(listOf(JobTile.ActiveUsers), opened)
    }

    /** P19 in 1.122.2: the hero's bar, "% Complete" and days stat are `worksCardProgress` / `worksCardDeadline`'s. */
    @Test fun theHeroShowsTheRulebooksProgressAndDays() {
        show(ready())
        rule.onNodeWithTag("job.hero.progress").assertExists()
        rule.onNodeWithText("37%").assertIsDisplayed()
        rule.onNodeWithText("Complete").assertIsDisplayed()
        rule.onNodeWithText("12").assertIsDisplayed()
        rule.onNodeWithText("Days left").assertIsDisplayed()
    }

    /** A finished job reads "100%" at every text size: the narrow third of a small phone never drops the "%". */
    @Test fun theHeroNumbersAreWholeAtTheLargestText() {
        val done = ready(daysLeft = 365).copy(progress = 100, openTasks = 128)
        rule.showUnderEachCondition(content = { JobDetailContent(done, onBack = {}, onOpenTile = {}, onOpenLocation = {}) }) {
            mapOf("complete" to "100%", "daysLeft" to "365", "openTasks" to "128").forEach { (stat, value) ->
                rule.textOf("job.hero.$stat").assertTextEquals(value).assertTextNotCut()
            }
        }
    }

    @Test fun oneDayLeftIsSingular() {
        show(ready(daysLeft = 1))
        rule.onNodeWithText("Day left").assertIsDisplayed()
    }

    @Test fun noDayCountShowsTheRulebooksLabel() {
        show(ready(daysLeft = null, daysCaption = "Completed"))
        rule.onNodeWithText("—").assertIsDisplayed()
        rule.onNodeWithText("Completed").assertIsDisplayed()
    }

    @Test fun theDetailsAndLocation() {
        show(ready())
        rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.location"))
        rule.onNodeWithText("Mo Manager").assertIsDisplayed()
        rule.onNodeWithText("01 Dec 26 – 20 Dec 26").assertIsDisplayed()
        rule.onNodeWithText("1 High Street").assertIsDisplayed()
        rule.onNodeWithTag("job.location").performClick()
        assertEquals(1, locations)
    }

    /** iOS `detailSummaryCard`: the client always, the Manager row only with a manager, and the words for what is missing. */
    @Test fun aJobWithoutAManagerDescriptionOrAddressSaysSo() {
        show(ready(managers = null, description = null, location = null))
        rule.onNodeWithText("My Tasks").assertIsDisplayed()
        rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.location"))
        rule.onNodeWithTag("job.details.client").assertExists()
        rule.onNodeWithTag("job.details.manager").assertDoesNotExist()
        rule.onNodeWithText("No description added").assertIsDisplayed()
        rule.onNodeWithText("Address, map and directions").assertIsDisplayed()
    }

    /** Known issue #799: this page follows the job by itself and has no pull to refresh, so it doesn't ask for one. */
    @Test fun aMissingJobSaysWhatToDo() {
        show(JobUi.NotFound)
        rule.onNodeWithTag("job.notFound").assertIsDisplayed()
        rule.onNodeWithText("Go back and try again.").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        show(JobUi.RulesUnavailable)
        rule.onNodeWithTag("job.rulesUnavailable").assertIsDisplayed()
    }

    /** The job was deleted, or taken from this person, while its Location page was open: not a rules failure to try again. */
    @Test fun theLocationPageOfAMissingJobSaysWhatToDo() {
        rule.showUnderEachCondition(content = { JobLocationContent(JobUi.NotFound, onBack = {}) }) {
            rule.onNodeWithTag("jobLocation.notFound").assertIsDisplayed()
            rule.onNodeWithText("Go back and try again.").assertIsDisplayed()
            rule.onNodeWithTag("jobLocation.rulesUnavailable").assertDoesNotExist()
        }
    }

    @Test fun theLocationPage() {
        rule.setContent { JobLocationContent(ready(location = null, mapsUrl = null), onBack = {}) }
        rule.onNodeWithTag("jobLocation.address").assertTextEquals("Site Location not available")
        rule.onNodeWithTag("jobLocation.maps").assertDoesNotExist()
    }

    /** Known issue #491 (7): the small button for whoever has the Active users tile, and nobody else. */
    @Test fun theLocationPageOpensActiveUsers() {
        var opens = 0
        val withTile = ready().let { it.copy(tiles = it.tiles + JobTileUi(JobTile.ActiveUsers, 3, danger = false)) }
        rule.showUnderEachCondition(content = { JobLocationContent(withTile, onBack = {}, onOpenActiveUsers = { opens++ }) }) { condition ->
            rule.onNodeWithTag("jobLocation.activeUsers").assertUsable()
            rule.textOf("jobLocation.activeUsers").assertTextNotCut()
            if (condition.dark) rule.textOf("jobLocation.activeUsers").assertStandsOutInDark()
        }
        rule.onNodeWithTag("jobLocation.activeUsers").performClick()
        assertEquals(1, opens)
    }

    @Test fun withoutTheActiveUsersTileTheLocationPageHasNoButton() {
        rule.setContent { JobLocationContent(ready(), onBack = {}) }
        rule.onNodeWithTag("jobLocation.activeUsers").assertDoesNotExist()
    }

    @Test fun theLocationPageHandsTheRulebooksLinkToMaps() {
        val opened = mutableListOf<Pair<String, Boolean>>()
        rule.setContent { JobLocationContent(ready(), onBack = {}) { url, google -> opened += url to google } }
        rule.onNodeWithTag("jobLocation.maps").performClick()
        rule.onNodeWithTag("jobLocation.googleMaps").performClick()
        assertEquals(listOf(MAPS_URL to false, MAPS_URL to true), opened)
    }

    /** A still map with the job's pin (iOS `siteLocationSection`); none without a place. */
    @Test fun theLocationPageShowsTheJobOnASmallMap() {
        rule.setContent { JobLocationContent(ready(), onBack = {}, place = us.projectplanner.android.rulebook.MapPoint(51.5, -0.12)) }
        rule.onNodeWithTag("jobLocation.page").performScrollToNode(hasTestTag("jobLocation.map"))
        rule.onNodeWithTag("jobLocation.map").assertIsDisplayed()
        rule.onNodeWithTag("jobLocation.map.pin.site").assertIsDisplayed()
        rule.onNodeWithTag("jobLocation.map.zoomIn").assertDoesNotExist()
        rule.onNodeWithTag("jobLocation.map.credit").assertExists()
    }

    @Test fun aJobWithNoPlaceHasNoSmallMap() {
        rule.setContent { JobLocationContent(ready(), onBack = {}) }
        rule.onNodeWithTag("jobLocation.address").assertTextEquals("1 High Street")
        rule.onNodeWithTag("jobLocation.map").assertDoesNotExist()
    }

    @Test fun anAddressTheRuleCannotMapHasNoMapsButtons() {
        // `openMapsForProject` answered no link (an address such as "TBC"): the address shows, the buttons do not (#44).
        rule.setContent { JobLocationContent(ready(location = "TBC", mapsUrl = null), onBack = {}) }
        rule.onNodeWithTag("jobLocation.address").assertTextEquals("TBC")
        rule.onNodeWithTag("jobLocation.maps").assertDoesNotExist()
        rule.onNodeWithTag("jobLocation.googleMaps").assertDoesNotExist()
    }

    @Test fun thePinWhenThereIsNoAddress() {
        val job = kotlinx.serialization.json.JsonObject(mapOf(
            "latitude" to kotlinx.serialization.json.JsonPrimitive(51.5),
            "longitude" to kotlinx.serialization.json.JsonPrimitive(-0.12345678),
        ))
        assertEquals("51.50000, -0.12346", JobDetailViewModel.location(job, null))
    }

    /**
     * Launch checklist 6.7: a job's page at the largest text, in dark mode, on a small phone and all together: Back,
     * the title, the hero's figures, every Manage tile and the location row can be reached and pressed. Each tile's
     * name is as iOS's `PPQuickActionTile` (owner decision 14 Dec, Q-tiles, match the iPhone; replaces the 11 Nov
     * "wrap"): two lines at most, ending in "…" where it does not fit (`lineLimit(2, reservesSpace: true)`,
     * `PPHomeComponents.swift:360`; tail truncation is SwiftUI's default).
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var backs = 0
        rule.showUnderEachCondition(content = {
            JobDetailContent(ready(), onBack = { backs++ }, onOpenTile = { opened += it }, onOpenLocation = { locations++ })
        }) { condition ->
            rule.onNodeWithTag("job.back").assertUsable().performClick()
            rule.onNodeWithTag("job.title").assertUsable().assertTextNotCut()
            listOf("client", "number", "site").forEach { rule.onNodeWithTag("job.hero.$it").assertUsable().assertTextNotCut() }
            rule.onNodeWithTag("job.hero.complete").assertUsable()
            rule.onNodeWithTag("job.hero.daysLeft").assertUsable()
            listOf(JobTile.Scheduling, JobTile.Tasks, JobTile.Deadlines).forEach { tile ->
                rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.tile.${tile.name}"))
                rule.onNodeWithTag("job.tile.${tile.name}").assertUsable()
                // As Home's tiles, a quarter of the phone wide: a word still too wide at 85 % is broken, as SwiftUI does
                // (`.lineLimit(2, reservesSpace: true)` after `.minimumScaleFactor(0.85)`, PPHomeComponents.swift:360–361).
                tileNames(tile).forEach { it.assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true) }
            }
            rule.onNodeWithTag("job.tile.Tasks").performClick()
            if (condition.dark) tileNames(JobTile.Tasks).forEach { it.assertStandsOutInDark() }
            rule.onNodeWithTag("job.page").performScrollToNode(hasTestTag("job.location"))
            rule.onNodeWithTag("job.location").assertUsable().performClick()
        }
        val times = PhoneCondition.entries.size
        assertEquals(times, backs)
        assertEquals(List(times) { JobTile.Tasks }, opened)
        assertEquals(times, locations)
    }

    /** The name of a Manage tile (every text in it but its count badge), each as its own node. */
    private fun tileNames(tile: JobTile) =
        rule.onAllNodes(
            hasAnyAncestor(hasTestTag("job.tile.${tile.name}")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                !hasTestTag("job.tile.${tile.name}.badge"),
            useUnmergedTree = true,
        ).let { nodes ->
            val count = nodes.fetchSemanticsNodes().size
            assertTrue("no name in job.tile.${tile.name}", count > 0)
            List(count) { nodes[it] }
        }

    private companion object {
        const val MAPS_URL = "https://www.google.com/maps/search/?api=1&query=1%20High%20Street"
    }
}
