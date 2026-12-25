package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Keeps a page clear of what stands at the sides of a phone turned on its side: the camera's cut-out, and Android's own
 * three buttons, which move from the bottom to the side there and would lie over the page's (iOS: a page's content keeps
 * inside the safe area). Nothing on an upright phone. The room is taken once: a page inside a page that has it adds none.
 */
@Composable
fun Modifier.clearOfTheSides(insets: WindowInsets = WindowInsets.safeDrawing): Modifier =
    windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal))
