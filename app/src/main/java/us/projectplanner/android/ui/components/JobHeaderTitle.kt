package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

/**
 * iOS `PPJobHeaderBlock` (PPBookingComponents.swift:642–685) on the navy header of Schedule booking and Book sub
 * contractors: a green building for a project or an amber hammer for small works, 44, beside the job's number and its name
 * in `.title3` rounded bold, then [detail] (the client) and the address with its pin. Tagged `<tag>.jobHeader`, the number
 * `<tag>.jobNumber`, the detail `<tag>.jobDetail`.
 */
@Composable
internal fun JobHeaderBlock(jobNumber: String, siteName: String, smallWorks: Boolean, tag: String, detail: String? = null, address: String? = null) {
    Column(Modifier.fillMaxWidth().testTag("$tag.jobHeader").padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(if (smallWorks) Icons.Rounded.Handyman else Icons.Rounded.Apartment, if (smallWorks) PPFamily.Trade else PPFamily.Sites, size = 44.dp, lifted = true)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(jobNumber, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = PPColor.Glow, modifier = Modifier.testTag("$tag.jobNumber"))
                Text(siteName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White)
            }
        }
        if (!detail.isNullOrBlank()) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("$tag.jobDetail"))
        }
        if (!address.isNullOrBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Place, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(15.dp))
                Text(address, style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary)
            }
        }
    }
}

/**
 * iOS `PPGlanceHeadline` (PPBookingComponents.swift:217–241): the [eyebrow], then [primary] in white, "·" and [secondary]
 * dimmed, all `.title2` rounded bold on one line; [secondary] goes under it when the line is too narrow.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlanceHeadline(eyebrow: String, primary: String, primaryTag: String, secondary: String? = null, secondaryTag: String = "$primaryTag.secondary") {
    val style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NavyEyebrow(eyebrow)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(primary, style = style, color = Color.White, modifier = Modifier.testTag(primaryTag))
            if (!secondary.isNullOrBlank()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("·", style = style, color = PPColor.OnNavySecondary, modifier = Modifier.clearAndSetSemantics {})
                Text(secondary, style = style, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.testTag(secondaryTag))
            }
        }
    }
}

/** One step of a [StepTracker] (iOS `PPStepTrackerItem`). */
internal data class TrackerStep(val number: Int, val title: String, val done: Boolean, val current: Boolean)

/**
 * iOS `PPStepTracker` (PPBookingComponents.swift:694–732): each step's number in a ring, or a tick, its name in
 * `.footnote` semibold and a 4-point bar under it: [doneColour] when done, amber stripes on the step in hand, else faint.
 * The steps stand under each other when a name would be cut (large text on a small phone). Not tappable, as on the iPhone.
 * TalkBack reads each step once, with iOS's "Done", "Current step" or "Not started".
 */
@Composable
internal fun StepTracker(steps: List<TrackerStep>, modifier: Modifier = Modifier, doneColour: Color = PPFamily.Sites.top) {
    EqualOrStacked(8.dp, modifier.fillMaxWidth()) {
        steps.forEach { step ->
            val state = stringResource(
                when {
                    step.done -> R.string.step_done
                    step.current -> R.string.step_current
                    else -> R.string.step_not_started
                },
            )
            Column(Modifier.semantics(mergeDescendants = true) { stateDescription = state }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val words = if (step.done || step.current) Color.White else PPColor.OnNavySecondary
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (step.done) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = doneColour, modifier = Modifier.size(16.dp))
                    else Box(Modifier.size(16.dp).border(1.3.dp, words, CircleShape), contentAlignment = Alignment.Center) {
                        // The ring is a fixed picture, as the SF Symbol is: its number does not grow out of it.
                        Text(step.number.toString(), fontSize = with(LocalDensity.current) { 9.dp.toSp() }, lineHeight = with(LocalDensity.current) { 11.dp.toSp() }, fontWeight = FontWeight.Bold, color = words)
                    }
                    Text(step.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = words, maxLines = 1)
                }
                Box(
                    Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                        .then(if (step.current) Modifier.overtimeStripes() else Modifier.background(if (step.done) doneColour else PPColor.OnNavyFill)),
                )
            }
        }
    }
}

/** iOS `PPOvertimeFill`: `overtimeDeep` stripes, 6 apart and 2 wide, on the overtime amber. */
private fun Modifier.overtimeStripes(): Modifier = background(PPFamily.Trade.top).drawBehind {
    val gap = 6.dp.toPx()
    var x = -size.height
    while (x < size.width + size.height) {
        drawLine(PPFamily.Trade.bottom.copy(alpha = 0.55f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 2.dp.toPx())
        x += gap
    }
}
