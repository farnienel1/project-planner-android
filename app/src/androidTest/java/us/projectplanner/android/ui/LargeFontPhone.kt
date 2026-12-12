package us.projectplanner.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/**
 * A small phone (360 × 640 dp) with the text at twice its size (Settings › Display › Font size, at the largest the
 * accessibility settings allow). What doesn't fit is cut off at the phone's edge, so a test can ask whether the page's
 * main button can still be reached and seen.
 */
@Composable
fun SmallPhoneLargeFont(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
        Box(Modifier.size(width = 360.dp, height = 640.dp)) { content() }
    }
}

/**
 * Scrolls the node into view when it sits in something that scrolls; on a page that doesn't scroll, leaves it where
 * it is, so a following `assertIsDisplayed` says whether the page cut it off.
 */
fun SemanticsNodeInteraction.scrollIntoReach(): SemanticsNodeInteraction {
    var parent = fetchSemanticsNode().parent
    while (parent != null) {
        if (parent.config.contains(SemanticsActions.ScrollBy)) return performScrollTo()
        parent = parent.parent
    }
    return this
}
