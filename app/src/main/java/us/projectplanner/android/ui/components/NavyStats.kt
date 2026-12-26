package us.projectplanner.android.ui.components

import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFont

/** One figure on the navy header (iOS `PPStat`): its value in [tint], its label and, under it, an optional [hint]. */
data class NavyStat(val value: String, val label: String, val tag: String, val hint: String? = null, val tint: Color = Color.White, val hintTint: Color? = null)

/** iOS `PPStat(highlight:)`: the hi-vis amber while there is something to look at, white otherwise. */
fun statTint(highlight: Boolean): Color = if (highlight) PPColor.WarningAmber else Color.White

/**
 * The figures of a navy header (iOS `PPStat` with `PPStatDivider`): side by side in equal widths with a hairline between
 * them. When one figure's longest word is wider than its share, or its label needs more than iOS's two lines (large text on
 * a small phone), they stand under each other instead, so a figure such as "4.5h OT × 1.5 = 6.75h" is never split inside a
 * number and no label ends in "…". [compact] is iOS's `PPStatRow`
 * (`.title2` figures, 22), used by the booking pages; `PPStat`'s are `.title` (28). [shrinkTo]: the figure stays on one
 * line, drawn down to this share of its size first (a wholesaler's `statTile`: `lineLimit(1)`, 0.55). Look only, no rule.
 */
@Composable
fun NavyStats(stats: List<NavyStat>, modifier: Modifier = Modifier, labelColour: Color = PPColor.OnNavyCaption, compact: Boolean = false, shrinkTo: Float? = null) {
    val typography = MaterialTheme.typography
    val figure = (if (compact) typography.headlineSmall else typography.headlineMedium).copy(fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
    val words = stats.map { stat ->
        maxOf(
            if (shrinkTo == null) widestWord(stat.value, figure) else lineWidth(stat.value, figure.copy(fontSize = figure.fontSize * shrinkTo)),
            widestWord(stat.label, typography.labelMedium),
            widestWord(stat.hint.orEmpty(), typography.labelSmall),
        )
    }
    val measurer = rememberTextMeasurer()
    val label = typography.labelMedium
    Layout(
        contents = listOf(
            { stats.forEach { Stat(it, figure, if (compact && shrinkTo == null) 4.dp else 6.dp, labelColour, shrinkTo) } },
            { repeat(stats.size - 1) { Box(Modifier.background(PPColor.OnNavyStroke)) } },
        ),
        modifier = modifier.fillMaxWidth(),
    ) { (figures, lines), constraints ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val line = 1.dp.roundToPx()
        val share = (width - (gap * 2 + line) * lines.size) / figures.size.coerceAtLeast(1)
        val fits = share > 0 && words.all { it <= share } &&
            stats.all { measurer.measure(it.label, label, constraints = Constraints(maxWidth = share)).lineCount <= 2 }
        if (fits) {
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

/**
 * iOS `PPStat` (PPHomeComponents.swift:191–220): the figure rounded bold, its label under it in `.caption` on at most two
 * lines, then the hint in `.caption2`. Tagged `<tag>`, `<tag>.value` and `<tag>.label`.
 */
@Composable
private fun Stat(stat: NavyStat, figure: TextStyle, gap: Dp, labelColour: Color, shrinkTo: Float?) {
    Column(Modifier.spokenTogether().testTag(stat.tag), verticalArrangement = Arrangement.spacedBy(gap)) {
        Text(
            stat.value, style = figure, color = stat.tint, maxLines = if (shrinkTo == null) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
            autoSize = shrinkTo?.let { IosLineLimitShrink(figure.fontSize, minScale = it) }, modifier = Modifier.testTag("${stat.tag}.value"),
        )
        Text(
            stat.label, style = MaterialTheme.typography.labelMedium, color = labelColour, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("${stat.tag}.label"),
        )
        stat.hint?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, fontWeight = if (stat.hintTint != null) FontWeight.SemiBold else null, color = stat.hintTint ?: labelColour, modifier = Modifier.testTag("${stat.tag}Hint"))
        }
    }
}

/** The width in px of [text] on one line. Look only. */
@Composable
private fun lineWidth(text: String, style: TextStyle): Int {
    val measurer = rememberTextMeasurer()
    return remember(text, style, measurer) { measurer.measure(text, style, softWrap = false).size.width }
}

/** The width in px of [text]'s widest word. Words end at spaces only: a range such as "07:30–13:00" stays whole. Look only. */
@Composable
internal fun widestWord(text: String, style: TextStyle): Int {
    val measurer = rememberTextMeasurer()
    return remember(text, style, measurer) {
        text.split(' ', '\n').filter { it.isNotEmpty() }.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0
    }
}
