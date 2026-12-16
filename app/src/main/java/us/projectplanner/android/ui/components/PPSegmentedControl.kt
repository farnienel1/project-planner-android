package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic

/** One choice of a [PPSegmentedControl] or [PPSegmentedPills]. [tag] is its test tag; [enabled] false greys it out. */
data class PPSegment(val tag: String, val enabled: Boolean = true)

/** iOS `PPBookingColor.selected` (#0E1A2E light, #3A5FA8 dark): the chosen pill's fill, under white words. */
internal val PPSegmentedPillsSelected: Color get() = ppDynamic(Color(0xFF0E1A2E), Color(0xFF3A5FA8))

/** Android's touch target: every segment is at least this tall, whatever its drawn size. */
private val TouchTarget = 48.dp

/**
 * The iPhone's segmented control (SwiftUI `Picker` with `.pickerStyle(.segmented)`, UIKit's `UISegmentedControl`
 * default look; the app sets no appearance of its own, so it is the system's): a grey track (`tertiarySystemFill`,
 * radius 9, 2 inside) with the chosen segment as a raised pill (radius 7) in white (light mode) or #636366 (dark mode)
 * with a soft shadow, the rest transparent. Words are the caller's (13 pt, semibold when chosen). Drawn at least iOS's
 * 32 tall; each segment takes touches over at least 48 dp (Android's touch target), the extra above and below the track.
 *
 * Drawing only: what each choice does is the caller's. Each segment is `selectable` with [Role.Tab], so it reads as
 * chosen or not.
 */
@Composable
fun PPSegmentedControl(
    segments: List<PPSegment>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (index: Int, selected: Boolean) -> Unit,
) = SegmentRow(
    segments, selectedIndex, onSelect, modifier,
    track = PPSystem.TertiaryFill, trackRadius = 9.dp, inset = 2.dp, gap = 0.dp,
    thumb = ppDynamic(Color.White, Color(0xFF636366)), thumbShape = RoundedCornerShape(7.dp), thumbShadow = true,
    thumbMinHeight = 28.dp, thumbPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp), separators = true, label = label,
)

/**
 * iOS `PPSegmentedPills` (`PPDesign/PPBookingComponents.swift:579–614`; the Book people hours picker, AM | PM | Full day
 * | Custom, `ScheduleOperativeView.swift:1082–1092`): a capsule track in `PPColor.well` (`tertiarySystemFill`), 4 inside
 * and 4 between, the chosen option a filled capsule in `PPBookingColor.selected` (#0E1A2E light, #3A5FA8 dark) with white
 * words, the others clear with primary words (a disabled one secondary at 60 %). Words `.subheadline` semibold (15), one
 * line, shrinking to 70 %, 9 above and below. Each option takes touches over at least 48 dp.
 */
@Composable
fun PPSegmentedPills(
    segments: List<PPSegment>,
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = SegmentRow(
    segments, selectedIndex, onSelect, modifier,
    track = PPSystem.TertiaryFill, trackRadius = null, inset = 4.dp, gap = 4.dp,
    thumb = PPSegmentedPillsSelected, thumbShape = CircleShape, thumbShadow = false,
    thumbMinHeight = 0.dp, thumbPadding = PaddingValues(horizontal = 6.dp, vertical = 9.dp), separators = false,
) { i, selected ->
    val enabled = segments[i].enabled
    Text(
        titles[i],
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        color = when {
            selected -> Color.White
            enabled -> PPSystem.Label
            else -> PPSystem.SecondaryLabel.copy(alpha = PPSystem.SecondaryLabel.alpha * 0.6f)
        },
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = IosLineLimitShrink(maxFontSize = 15.sp, minScale = 0.7f),
    )
}

/**
 * The shared row: the track is drawn behind the segments, as tall as the tallest chosen-pill area plus [inset] above
 * and below and centred, so a segment can take touches over [TouchTarget] while the track keeps iOS's height.
 * [trackRadius] null draws a capsule.
 */
@Composable
private fun SegmentRow(
    segments: List<PPSegment>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
    track: Color,
    trackRadius: Dp?,
    inset: Dp,
    gap: Dp,
    thumb: Color,
    thumbShape: Shape,
    thumbShadow: Boolean,
    thumbMinHeight: Dp,
    thumbPadding: PaddingValues,
    separators: Boolean,
    label: @Composable (index: Int, selected: Boolean) -> Unit,
) {
    val thumbHeight = remember { mutableIntStateOf(0) }
    Row(
        modifier.heightIn(min = TouchTarget)
            .drawBehind {
                val h = thumbHeight.intValue + 2 * inset.toPx()
                if (thumbHeight.intValue > 0) {
                    val radius = trackRadius?.toPx() ?: (h / 2)
                    drawRoundRect(track, topLeft = Offset(0f, (size.height - h) / 2), size = Size(size.width, h), cornerRadius = CornerRadius(radius))
                }
            }
            .padding(horizontal = inset)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        segments.forEachIndexed { i, segment ->
            val selected = i == selectedIndex
            // iOS's segmented control draws a thin separator between two segments when neither is the chosen one.
            if (separators && i > 0) {
                val line = !selected && i - 1 != selectedIndex
                Box(Modifier.width(1.dp).height(16.dp).background(if (line) PPSystem.Separator else Color.Transparent))
            }
            Box(
                Modifier.weight(1f).heightIn(min = TouchTarget)
                    .selectable(selected = selected, enabled = segment.enabled, role = Role.Tab) { onSelect(i) }
                    .testTag(segment.tag),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = thumbMinHeight)
                        .onSizeChanged { if (it.height > thumbHeight.intValue) thumbHeight.intValue = it.height }
                        .then(if (selected && thumbShadow) Modifier.shadow(2.dp, thumbShape, clip = false, ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.12f)) else Modifier)
                        .clip(thumbShape)
                        .background(if (selected) thumb else Color.Transparent)
                        .alpha(if (segment.enabled || !separators) 1f else 0.35f)
                        .padding(thumbPadding),
                    contentAlignment = Alignment.Center,
                ) { label(i, selected) }
            }
        }
    }
}
