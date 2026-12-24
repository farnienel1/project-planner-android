package us.projectplanner.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPNavyBackdropKey
import us.projectplanner.android.ui.components.PPNavyPlainBarKey
import us.projectplanner.android.ui.components.PPTileFamilyKey
import us.projectplanner.android.ui.theme.PPFamily
import kotlin.math.abs
import kotlin.math.sqrt
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit

/**
 * The node tagged [tag] draws exactly one icon tile, and it is iOS `PPIconTile` in [family]'s gradient (white glyph on
 * the family's top-to-bottom colours), not a pale tinted square. Look only.
 */
fun SemanticsNodeInteractionsProvider.assertFamilyTile(tag: String, family: PPFamily) {
    val tiles = onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(PPTileFamilyKey), useUnmergedTree = true)
        .fetchSemanticsNodes()
    assertEquals("$tag draws one family tile", 1, tiles.size)
    assertEquals("$tag's tile family", family.name, tiles.single().config.getOrNull(PPTileFamilyKey))
}

/**
 * The row tagged [tag] has words only, as iOS `OvertimeTile`: [title] starts at the card's own padding of 14, with no icon
 * or initials before it.
 */
fun SemanticsNodeInteractionsProvider.assertWordsOnlyRow(tag: String, title: String) {
    val row = onNodeWithTag(tag).getUnclippedBoundsInRoot()
    val words = onNode(hasText(title) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertEquals("$tag's words start", 14f, (words.left - row.left).value, 0.6f)
}

/** The words tagged [tag] are set at [size] (iOS's text style in points, before the phone's own text size). */
fun SemanticsNodeInteractionsProvider.assertTextSize(tag: String, size: TextUnit) {
    val layouts = mutableListOf<TextLayoutResult>()
    onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
    assertEquals("$tag's text size", size, layouts.single().layoutInput.style.fontSize)
}

/** The one icon tile inside the node tagged [tag]. */
fun SemanticsNodeInteractionsProvider.familyTileIn(tag: String): SemanticsNodeInteraction =
    onNode(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(PPTileFamilyKey), useUnmergedTree = true)

/** As [assertFamilyTile], and the tile is [size] square (iOS `PPIconTile(size:)`). */
fun SemanticsNodeInteractionsProvider.assertFamilyTile(tag: String, family: PPFamily, size: Dp) {
    assertFamilyTile(tag, family)
    val tile = familyTileIn(tag).getUnclippedBoundsInRoot()
    assertEquals("$tag's tile width", size.value, tile.width.value, 0.6f)
    assertEquals("$tag's tile height", size.value, tile.height.value, 0.6f)
}

/**
 * The node tagged [tag], drawn [on] the page's colour (or a card's), draws iOS's big lifted tile (`PPIconTile(size:, lifted: true)`):
 * [size] square in [family]'s gradient, on a soft shadow (just under the tile the colour is no longer [on]).
 * Light mode.
 */
fun ComposeTestRule.assertLiftedTile(tag: String, family: PPFamily, size: Dp = 58.dp, on: Color = PPInk.Page) {
    assertFamilyTile(tag, family, size)
    val tile = familyTileIn(tag).getUnclippedBoundsInRoot()
    val host = onNodeWithTag(tag).getUnclippedBoundsInRoot()
    val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
    val (x, y) = with(density) { ((tile.left + tile.right) / 2 - host.left).roundToPx() to (tile.bottom - host.top + 3.dp).roundToPx() }
    val under = pixels[x, y]
    val off = maxOf(abs(under.red - on.red), abs(under.green - on.green), abs(under.blue - on.blue))
    assertTrue("no soft shadow under $tag's tile: $under", off > 0.05f)
}

/**
 * The card tagged [tag] (a [fill] card with no line round it, on [outside]) has corners of [radius] (iOS `PPMetrics`): on
 * the corner's diagonal the colour just outside that curve is [outside]'s and just inside it the card's.
 */
fun ComposeTestRule.assertCornerRadius(tag: String, radius: Dp, fill: Color = PPInk.Card, outside: Color = PPInk.Page) {
    val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
    val curve = radius * (1f - 1f / sqrt(2f))
    fun at(point: Dp): Color = with(density) { point.roundToPx() }.let { pixels[it, it] }
    fun Color.near(other: Color) = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue)) < 0.02f
    assertTrue("$tag's corners are smaller than $radius", at(curve - 0.7.dp).near(outside))
    assertTrue("$tag's corners are larger than $radius", at(curve + 0.7.dp).near(fill))
}

/**
 * The screen draws iOS `PPNavyBackdrop` (navy, blueprint grid, glow) at least once, with iOS's [bleed] (900 for
 * `ppNavyHeader()`, 0 for a navy card).
 */
fun SemanticsNodeInteractionsProvider.assertNavyBackdrop(bleed: Float = 900f) {
    val backdrops = onAllNodes(SemanticsMatcher.keyIsDefined(PPNavyBackdropKey), useUnmergedTree = true).fetchSemanticsNodes()
    assertTrue("no navy backdrop drawn", backdrops.isNotEmpty())
    assertTrue(
        "no navy backdrop with bleed $bleed (${backdrops.map { it.config.getOrNull(PPNavyBackdropKey) }})",
        backdrops.any { it.config.getOrNull(PPNavyBackdropKey) == bleed },
    )
}

/**
 * The screen's header is iOS `.ppNavyNavigationBar()` alone: flat navy ([PPNavyPlainBarKey]) and no backdrop (no grid,
 * no glow), as on the iOS twin that has no `ppNavyHeader()`.
 */
fun SemanticsNodeInteractionsProvider.assertPlainNavyBar() {
    val bars = onAllNodes(SemanticsMatcher.keyIsDefined(PPNavyPlainBarKey), useUnmergedTree = true).fetchSemanticsNodes()
    assertTrue("no flat navy bar drawn", bars.isNotEmpty())
    val backdrops = onAllNodes(SemanticsMatcher.keyIsDefined(PPNavyBackdropKey), useUnmergedTree = true).fetchSemanticsNodes()
    assertTrue("a backdrop drawn where iOS has the flat bar", backdrops.isEmpty())
}
