package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic

/** One choice of a [PPSegmentedControl]. [tag] is its test tag; [enabled] false greys it out and ignores taps. */
data class PPSegment(val tag: String, val enabled: Boolean = true)

/**
 * The iPhone's segmented control (SwiftUI `Picker` with `.pickerStyle(.segmented)`, UIKit's `UISegmentedControl`
 * default look; the app sets no appearance of its own, so it is the system's): a grey track (`tertiarySystemFill`,
 * radius 9, 2 inside) with the chosen segment as a raised pill (radius 7) in white (light mode) or #636366 (dark mode)
 * with a soft shadow, the rest transparent. Words are the system's 13 pt, semibold when chosen. At least iOS's 32 tall.
 *
 * Drawing only: what each choice does is the caller's. Each segment is `selectable` with [Role.Tab], so it reads as
 * chosen or not, as Material's segmented button did.
 */
@Composable
fun PPSegmentedControl(
    segments: List<PPSegment>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (index: Int, selected: Boolean) -> Unit,
) {
    val track = RoundedCornerShape(9.dp)
    val thumb = RoundedCornerShape(7.dp)
    Row(
        modifier.heightIn(min = 32.dp).clip(track).background(PPSystem.TertiaryFill).padding(2.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { i, segment ->
            val selected = i == selectedIndex
            // iOS draws a thin separator between two segments when neither is the chosen one.
            if (i > 0) {
                val line = !selected && i - 1 != selectedIndex
                Box(Modifier.width(1.dp).height(16.dp).background(if (line) PPSystem.Separator else Color.Transparent))
            }
            Box(
                Modifier.weight(1f).heightIn(min = 28.dp)
                    .then(if (selected) Modifier.shadow(2.dp, thumb, clip = false, ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.12f)) else Modifier)
                    .clip(thumb)
                    .background(if (selected) SegmentThumb else Color.Transparent)
                    .selectable(selected = selected, enabled = segment.enabled, role = Role.Tab) { onSelect(i) }
                    .alpha(if (segment.enabled) 1f else 0.35f)
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag(segment.tag),
                contentAlignment = Alignment.Center,
            ) { label(i, selected) }
        }
    }
}

/** The chosen segment's pill: white in light mode, iOS's dark `selectedSegmentTintColor` (#636366) in dark mode. */
private val SegmentThumb: Color get() = ppDynamic(Color.White, Color(0xFF636366))
