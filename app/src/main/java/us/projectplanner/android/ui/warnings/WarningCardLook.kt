package us.projectplanner.android.ui.warnings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.ppDynamic

/** Larger text than this stacks what the iPhone puts side by side, so no word is split. Layout only. */
@Composable
internal fun warningsLargeText(): Boolean = LocalDensity.current.fontScale > 1.3f

/**
 * A card's coloured header, top to bottom: the iPhone's red, orange and graphite (`BookingClashWarningCard.headerColors`,
 * `WarningsUI.highHeader`, `PPFamily.trade` / `.system`), each taken dark enough for its white words (4.5:1; the
 * iPhone's lighter tops give about 3:1).
 */
internal fun warningHeader(severity: String?, kind: String?): List<Color> = when {
    kind == NoticeRow.MATERIALS || kind == NoticeRow.QUALIFICATION || kind == NoticeRow.UNVERIFIED -> GRAPHITE
    severity == SEVERITY_HIGH && kind == null -> listOf(Color(0xFFB3261E), Color(0xFF8C1A14))
    severity == SEVERITY_HIGH -> listOf(Color(0xFFD12F35), Color(0xFFB0262B))
    severity == SEVERITY_MEDIUM -> listOf(Color(0xFFB35C10), Color(0xFF8F4A0A))
    kind == null -> listOf(Color(0xFF4A6572), Color(0xFF33474F))
    else -> GRAPHITE
}

private val GRAPHITE = listOf(Color(0xFF666D80), Color(0xFF4A5060))

/** A warning's card: the coloured [header] over its [content], in one rounded shape (iOS `PPMetrics.cardRadius`). */
@Composable
internal fun WarningCardShell(tag: String, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card).border(1.dp, PPInk.Line, shape).testTag(tag),
        content = content,
    )
}

/**
 * The header: the title in white and the priority beside it; with large text the priority goes under the title. A row
 * with no priority of its own (a card the rulebook did not answer for) has no badge.
 */
@Composable
internal fun WarningCardHeader(title: String, severity: String?, badge: String?, colours: List<Color>, tag: String) {
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Text(title, fontSize = 16.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = modifier.testTag("$tag.title"))
    }
    val modifier = Modifier.fillMaxWidth().background(Brush.verticalGradient(colours)).padding(horizontal = 14.dp, vertical = 11.dp).testTag("$tag.top")
    if (warningsLargeText()) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title.isNotBlank()) words(Modifier)
            if (severity != null && badge != null) WarningPriorityBadge(badge, "$tag.priority")
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            words(Modifier.weight(1f))
            if (severity != null && badge != null) WarningPriorityBadge(badge, "$tag.priority")
        }
    }
}

/** iOS `WarningPriorityBadge`: the priority in white capitals on the header, in a faint white capsule. */
@Composable
private fun WarningPriorityBadge(words: String, tag: String) {
    Row(
        // iOS `.frame(height: 24)`: at larger text the words outgrow it, so 4 above and below keep them off the edge.
        Modifier.heightIn(min = 24.dp).border(0.5.dp, Color.White.copy(alpha = 0.55f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
        Text(words, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, color = Color.White)
    }
}

/** iOS's filled card buttons: the blue "Book labour for this day" and the green "Approve for weekly report". */
@Composable
internal fun WarningFilledButton(
    text: String,
    icon: ImageVector,
    fill: Brush,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val ink = if (enabled) Color.White else PPInk.Ink2
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .then(if (enabled) Modifier.background(fill) else Modifier.background(ClashGround))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp).testTag("$tag.busy"), color = ink, strokeWidth = 2.dp)
        else Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Text(text, fontSize = 15.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
    }
}

/** iOS's approve green, its top a little deeper so the white words read at 4.5:1. */
internal val WARNING_APPROVE_GREENS = listOf(Color(0xFF1B7F56), Color(0xFF146341))
internal val WarningApproveFill: Brush get() = Brush.verticalGradient(WARNING_APPROVE_GREENS)
internal val WarningBookFill: Brush get() = Brush.verticalGradient(listOf(PPInk.BrandFill, PPInk.BrandFill))

/** The footer's ground (iOS `WarningsUI.footerFill`, `PPColor.well`). */
internal val WarningFooterFill: Color get() = ppDynamic(Color(0xFFF7F8FA), Color(0xFF242426))

/** One button of a card's footer: its words, whether it is the quiet Dismiss, and what it does. */
internal class FooterButton(val text: String, val tag: String, val quiet: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

/** The footer's buttons in one row with a hairline between them; one under the other with large text. */
@Composable
internal fun WarningFooterButtons(buttons: List<FooterButton>) {
    if (buttons.isEmpty()) return
    val shape = RoundedCornerShape(14.dp)
    val box = Modifier.fillMaxWidth().clip(shape).background(PPInk.Card).border(0.5.dp, PPInk.Line, shape)
    val button: @Composable (FooterButton, Modifier) -> Unit = { b, modifier ->
        TextButton(onClick = b.onClick, enabled = b.enabled, modifier = modifier.heightIn(min = 48.dp).testTag(b.tag)) {
            Text(
                b.text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                color = if (b.quiet && b.enabled) PPInk.Ink2 else Color.Unspecified,
            )
        }
    }
    if (warningsLargeText()) {
        Column(box) {
            buttons.forEachIndexed { i, b ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
                button(b, Modifier.fillMaxWidth())
            }
        }
    } else {
        Row(box.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            buttons.forEachIndexed { i, b ->
                if (i > 0) Box(Modifier.padding(vertical = 8.dp).width(1.dp).fillMaxHeight().background(PPInk.Line))
                button(b, Modifier.weight(1f))
            }
        }
    }
}

internal const val SEVERITY_HIGH = "high"
internal const val SEVERITY_MEDIUM = "medium"
internal const val SEVERITY_LOW = "low"
