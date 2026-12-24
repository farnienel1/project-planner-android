package us.projectplanner.android.ui.components

import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFont

/** One figure on the navy header (iOS `PPStat`): its value, its label and, under it, an optional [hint]. */
data class NavyStat(val value: String, val label: String, val tag: String, val hint: String? = null)

/**
 * The figures of a navy header (iOS `PPStat` with `PPStatDivider`): side by side in equal widths with a hairline between
 * them. When one figure's longest word is wider than its share (large text on a small phone) they stand under each other
 * instead, so a figure such as "4.5h OT × 1.5 = 6.75h" is never split inside a number. Look only, no rule.
 */
@Composable
fun NavyStats(stats: List<NavyStat>, modifier: Modifier = Modifier, labelColour: Color = PPColor.OnNavySecondary) {
    val typography = MaterialTheme.typography
    val words = stats.map { stat ->
        maxOf(
            widestWord(stat.value, typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)),
            widestWord(stat.label, typography.labelSmall),
            widestWord(stat.hint.orEmpty(), typography.labelSmall),
        )
    }
    Layout(
        contents = listOf(
            { stats.forEach { Stat(it, labelColour) } },
            { repeat(stats.size - 1) { Box(Modifier.background(PPColor.OnNavyStroke)) } },
        ),
        modifier = modifier.fillMaxWidth(),
    ) { (figures, lines), constraints ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val line = 1.dp.roundToPx()
        val share = (width - (gap * 2 + line) * lines.size) / figures.size.coerceAtLeast(1)
        if (share > 0 && words.all { it <= share }) {
            val placed = figures.map { it.measure(Constraints.fixedWidth(share)) }
            val height = placed.maxOfOrNull { it.height } ?: 0
            val drawn = lines.map { it.measure(Constraints.fixed(line, height)) }
            layout(width, height) {
                placed.forEachIndexed { i, figure ->
                    val x = i * (share + gap * 2 + line)
                    figure.placeRelative(x, 0)
                    drawn.getOrNull(i)?.placeRelative(x + share + gap, 0)
                }
            }
        } else {
            val placed = figures.map { it.measure(Constraints.fixedWidth(width)) }
            layout(width, placed.sumOf { it.height } + gap * (placed.size - 1).coerceAtLeast(0)) {
                var y = 0
                placed.forEach { it.placeRelative(0, y); y += it.height + gap }
            }
        }
    }
}

/** iOS `PPStat`: `.title` rounded bold (PPHomeComponents.swift:200–202) over its caption. */
@Composable
private fun Stat(stat: NavyStat, labelColour: Color) {
    Column(Modifier.testTag(stat.tag)) {
        Text(stat.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White)
        Text(stat.label, style = MaterialTheme.typography.labelSmall, color = labelColour)
        stat.hint?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = labelColour, modifier = Modifier.padding(top = 4.dp).testTag("${stat.tag}Hint"))
        }
    }
}

/** The width in px of [text]'s widest word. Words end at spaces only: a range such as "07:30–13:00" stays whole. Look only. */
@Composable
internal fun widestWord(text: String, style: TextStyle): Int {
    val measurer = rememberTextMeasurer()
    return remember(text, style, measurer) {
        text.split(' ', '\n').filter { it.isNotEmpty() }.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0
    }
}
