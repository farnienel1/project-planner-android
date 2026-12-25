package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

// The titles iOS draws on a pushed page's navy header, under the small title in the bar (`PPNavyPageComponents.swift:27–57`,
// `PPHomeComponents.swift:152–172`). Look only: what they say is the caller's, no rule.

/** The big icon at the right of a header title: iOS `PPIconTile(symbol:family:size:)` beside `PPNavyPageTitle`. */
data class TitleTileIcon(val icon: ImageVector, val family: PPFamily, val size: Dp = 40.dp)

/** iOS's line in capitals over a navy title: `.caption2` semibold, letters 1.1 apart, `onNavySecondary`. */
@Composable
fun NavyEyebrow(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp, color = PPColor.OnNavySecondary, modifier = modifier)
}

/**
 * iOS `PPNavyPageTitle`: [eyebrow] in capitals, [title] in `.largeTitle` rounded bold on one line that shrinks to 60 % and
 * then ends in "…", and [subtitle] in `.subheadline` medium on at most two lines. [tile] is the icon some pages have at the
 * right. Tagged `<tag>.eyebrow`, `<tag>.heading`, `<tag>.headingNote` and `<tag>.headingIcon`.
 */
@Composable
fun NavyPageTitle(title: String, tag: String, modifier: Modifier = Modifier, eyebrow: String? = null, subtitle: String? = null, tile: TitleTileIcon? = null) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!eyebrow.isNullOrBlank()) NavyEyebrow(eyebrow, Modifier.testTag("$tag.eyebrow"))
            val style = MaterialTheme.typography.headlineLarge
            Text(
                title, style = style, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = IosLineLimitShrink(style.fontSize, minScale = 0.6f), modifier = Modifier.spokenAsHeading().testTag("$tag.heading"),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("$tag.headingNote"),
                )
            }
        }
        tile?.let { Box(Modifier.testTag("$tag.headingIcon")) { IconTile(it.icon, it.family, size = it.size) } }
    }
}

/**
 * iOS `PPOverviewTitle`: [eyebrow] in capitals, then [count] in white and [label] in white at 60 %, both `.title3` rounded
 * bold on one line; the page's [note] under them in `.footnote`. The count is tagged `<tag>.count`.
 */
@Composable
fun OverviewTitle(eyebrow: String, count: String, label: String, tag: String, modifier: Modifier = Modifier, note: String? = null, tile: TitleTileIcon? = null) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            NavyEyebrow(eyebrow, Modifier.spokenAsHeading())
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val style = MaterialTheme.typography.titleLarge
                Text(count, style = style, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 1, modifier = Modifier.testTag("$tag.count"))
                Text(label, style = style, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.countLabel"))
            }
            if (!note.isNullOrBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary)
        }
        tile?.let { Box(Modifier.testTag("$tag.headingIcon")) { IconTile(it.icon, it.family, size = it.size) } }
    }
}

/**
 * iOS `PPOnNavyPill` (PPNavyPageComponents.swift:57–81): [text] in `.caption` semibold on a glass capsule with a hairline,
 * [icon] or a white [dot] before it. At least iOS's 26 tall; taller when the words grow.
 */
@Composable
fun NavyPill(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, dot: Boolean = false) {
    Row(
        modifier.semantics(mergeDescendants = true) {}.heightIn(min = 26.dp).clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot) Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
        icon?.let { Icon(it, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp)) }
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}
