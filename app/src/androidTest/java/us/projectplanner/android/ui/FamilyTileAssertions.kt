package us.projectplanner.android.ui

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.components.PPNavyBackdropKey
import us.projectplanner.android.ui.components.PPTileFamilyKey
import us.projectplanner.android.ui.theme.PPFamily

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
