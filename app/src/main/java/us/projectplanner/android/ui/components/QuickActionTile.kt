package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.theme.PPFamily

/** iOS `PPQuickActionGrid` (`PPDesign/PPHomeComponents.swift`), its sizes from `PPMetrics` (`PPTheme.swift:115–118`). */
object QuickActionGrid {
    const val COLUMNS = 4
    val RowSpacing = 18.dp
    val ColumnSpacing = 6.dp
    val IconSize = 58.dp
}

/** iOS `PPQuickActionTile`'s label size, 12.5 pt, growing with the text size (`@ScaledMetric(relativeTo: .caption)`). */
private val LABEL_SIZE = 12.5.sp

/**
 * iOS `PPQuickActionTile` (`PPHomeComponents.swift`), the one tile Home's quick actions and a job's Manage grid share
 * there, so the two cannot drift: the 58-point lifted family tile, with [iconOverlay] on it, then the [title] 7 below in
 * 12.5 semibold. The title's two lines are always reserved (`lineLimit(2, reservesSpace: true)`), it shrinks to 85 %
 * (`minimumScaleFactor(0.85)`) and then ends in "…", at most 82 wide (owner decision 14 Dec, Q-tiles, match the iPhone).
 * Drawing only: the tap and the words are the caller's.
 */
@Composable
fun QuickActionTile(
    title: String,
    icon: ImageVector,
    family: PPFamily,
    titleModifier: Modifier = Modifier,
    iconOverlay: @Composable BoxScope.() -> Unit = {},
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            IconTile(icon, family, size = QuickActionGrid.IconSize, lifted = true)
            iconOverlay()
        }
        Text(
            title,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = LABEL_SIZE),
            fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink,
            textAlign = TextAlign.Center,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            autoSize = IosLineLimitShrink(LABEL_SIZE, minScale = 0.85f),
            modifier = Modifier.padding(top = 7.dp).widthIn(max = 82.dp).then(titleModifier),
        )
    }
}
