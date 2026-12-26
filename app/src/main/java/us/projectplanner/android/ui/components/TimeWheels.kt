package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import us.projectplanner.android.R

/** Where a time's two wheels stand. [minutes]: after midnight, as the rulebook takes a clock time. */
@Stable
class TimeWheelsState internal constructor(internal val hours: LazyListState, internal val ofTheHour: LazyListState) {
    internal val hour by derivedStateOf { hours.middle(HOURS) }
    internal val minute by derivedStateOf { ofTheHour.middle(MINUTES) }
    val minutes: Int get() = hour * MINUTES + minute
}

/** The row nearest the middle: the one half or more of which has gone past gives way to the next. */
private fun LazyListState.middle(count: Int): Int {
    val row = layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
    return (firstVisibleItemIndex + if (row > 0 && firstVisibleItemScrollOffset * 2 > row) 1 else 0).coerceIn(0, count - 1)
}

/** Two wheels standing at [minutes] after midnight, kept when the phone is turned. */
@Composable
fun rememberTimeWheels(minutes: Int): TimeWheelsState {
    val hours = rememberLazyListState(minutes / MINUTES % HOURS)
    val ofTheHour = rememberLazyListState(minutes % MINUTES)
    return remember(hours, ofTheHour) { TimeWheelsState(hours, ofTheHour) }
}

/**
 * iOS's time wheel (`DatePicker(.hourAndMinute)`): hours 00 to 23 and every minute, each turned by a finger, the one chosen
 * in the band across the middle. A tap on another row brings it there. TalkBack has each wheel as one thing that goes up
 * and down. Five rows are in sight, three with very large text. Rows are tagged `<tag>.hour.N` and `<tag>.minute.N`.
 */
@Composable
fun TimeWheels(state: TimeWheelsState, tag: String, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale > 1.3f
    val style = MaterialTheme.typography.titleLarge
    // A row is as high as its number, whatever the size of the text.
    val row = with(LocalDensity.current) { style.lineHeight.toDp() + 8.dp }.coerceAtLeast(40.dp)
    val shown = if (large) 3 else 5
    Box(modifier.fillMaxWidth().testTag(tag), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(row).clip(RoundedCornerShape(10.dp)).background(PPInk.BlueTint))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Wheel(state.hours, state.hour, HOURS, stringResource(R.string.time_wheel_hour), "$tag.hour", row, shown)
            Text(":", style = style, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.spokenByItsRow())
            Wheel(state.ofTheHour, state.minute, MINUTES, stringResource(R.string.time_wheel_minute), "$tag.minute", row, shown)
        }
    }
}

@Composable
private fun Wheel(list: LazyListState, chosen: Int, count: Int, name: String, tag: String, row: Dp, shown: Int) {
    val scope = rememberCoroutineScope()
    LazyColumn(
        state = list,
        flingBehavior = rememberSnapFlingBehavior(list),
        contentPadding = PaddingValues(vertical = row * (shown / 2)),
        modifier = Modifier.width(row * 2).height(row * shown).testTag(tag).semantics {
            contentDescription = name
            stateDescription = twoDigits(chosen)
            progressBarRangeInfo = ProgressBarRangeInfo(chosen.toFloat(), 0f..(count - 1).toFloat(), count - 2)
            setProgress { to ->
                val next = to.roundToInt().coerceIn(0, count - 1)
                if (next == chosen) false else {
                    scope.launch { list.scrollToItem(next) }
                    true
                }
            }
        },
    ) {
        items(count) { number ->
            Box(
                Modifier.fillMaxWidth().height(row).clickable { scope.launch { list.animateScrollToItem(number) } }.spokenByItsRow().testTag("$tag.$number"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    twoDigits(number), style = MaterialTheme.typography.titleLarge, fontWeight = if (number == chosen) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (number == chosen) PPInk.Ink else PPInk.Ink2,
                )
            }
        }
    }
}

private fun twoDigits(number: Int) = number.toString().padStart(2, '0')

private const val HOURS = 24
private const val MINUTES = 60
