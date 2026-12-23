package us.projectplanner.android.ui.materials

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.ppNavyPlainBar

/** "Review materials" presented as a sheet over the Send list (iOS `.sheet(item: $resendDialog)`, no drag handle); a swipe down cancels. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ResendReviewSheet(review: ResendReviewUi, onToggle: (String) -> Unit, onCancel: () -> Unit, onContinue: () -> Unit) {
    val state = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = state, containerColor = PPInk.Page, dragHandle = null, modifier = Modifier.testTag("$REVIEW.sheet")) {
        ResendReviewContent(review, onToggle, onCancel, onContinue)
    }
}

/**
 * iOS `MaterialsResendIncludeExcludeSheet`: the navy bar (Cancel, "Review materials", Continue), the rulebook's headline
 * and subheadline (`resendHeadline`, `resendSubheadline`), "Already sent for quote" and "Already ordered" with the red ×
 * on each line, and "New items", which always go. Every word is the rulebook's (`MATERIAL_RESEND_REVIEW_COPY`) except the
 * line's status, the app's own label as everywhere in Materials. Continue needs one line left in.
 */
@Composable
internal fun ResendReviewContent(review: ResendReviewUi, onToggle: (String) -> Unit, onCancel: () -> Unit, onContinue: () -> Unit) {
    val copy = review.copy
    Column(Modifier.fillMaxWidth().testTag(REVIEW)) {
        val enabled = review.chosen.isNotEmpty()
        ReviewBar(
            Modifier.fillMaxWidth().ppNavyPlainBar().heightIn(min = 52.dp).padding(horizontal = 4.dp),
            cancel = { TextButton(onClick = onCancel, modifier = Modifier.testTag("$REVIEW.cancel")) { Text(copy.cancelLabel, color = Color.White) } },
            title = {
                Text(
                    copy.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("$REVIEW.title"),
                )
            },
            confirm = {
                TextButton(onClick = onContinue, enabled = enabled, modifier = Modifier.testTag("$REVIEW.continue")) {
                    Text(copy.continueLabel, color = if (enabled) Color.White else Color.White.copy(alpha = 0.6f), fontWeight = FontWeight.SemiBold)
                }
            },
        )
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(review.headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$REVIEW.headline"))
            Text(review.subheadline, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("$REVIEW.subheadline"))
            if (review.alreadyQuoted.isNotEmpty()) {
                Section(copy.alreadyQuotedTitle, copy.excludeHint, MaterialsTheme.Primary, review.alreadyQuoted, review.excluded, onToggle, "$REVIEW.alreadyQuoted")
            }
            if (review.alreadyOrdered.isNotEmpty()) {
                Section(copy.alreadyOrderedTitle, copy.excludeHint, MaterialsTheme.Success, review.alreadyOrdered, review.excluded, onToggle, "$REVIEW.alreadyOrdered")
            }
            if (review.fresh.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("$REVIEW.newItems")) {
                    Text(copy.newItemsTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    review.fresh.forEach { LineRow(it, excluded = false, onToggle = null) }
                }
            }
        }
    }
}

/**
 * iOS's inline navigation bar: Cancel, the title centred, Continue. The title sits between the buttons while its longest
 * word fits there; with the largest text on a small phone it takes its own line under them (full width, wrapping whole
 * words) instead of being split mid-word or shrunk below the person's text size.
 */
@Composable
private fun ReviewBar(modifier: Modifier, cancel: @Composable () -> Unit, title: @Composable () -> Unit, confirm: @Composable () -> Unit) {
    Layout(contents = listOf(cancel, title, confirm), modifier = modifier) { (cancelM, titleM, confirmM), constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val left = cancelM.first().measure(loose)
        val right = confirmM.first().measure(loose)
        val titleMeasurable = titleM.first()
        val side = maxOf(left.width, right.width)
        val between = (width - 2 * side).coerceAtLeast(0)
        val longestWord = titleMeasurable.minIntrinsicWidth(Constraints.Infinity)
        val inline = longestWord <= between
        val text = titleMeasurable.measure(loose.copy(maxWidth = if (inline) between else width))
        val buttonsHeight = maxOf(left.height, right.height)
        val height = if (inline) maxOf(buttonsHeight, text.height, constraints.minHeight) else maxOf(buttonsHeight + text.height, constraints.minHeight)
        layout(width, height) {
            if (inline) {
                left.placeRelative(0, (height - left.height) / 2)
                right.placeRelative(width - right.width, (height - right.height) / 2)
                text.placeRelative((width - text.width) / 2, (height - text.height) / 2)
            } else {
                left.placeRelative(0, (buttonsHeight - left.height) / 2)
                right.placeRelative(width - right.width, (buttonsHeight - right.height) / 2)
                text.placeRelative((width - text.width) / 2, buttonsHeight)
            }
        }
    }
}

@Composable
private fun Section(title: String, hint: String, tint: Color, lines: List<ReviewLine>, excluded: Set<String>, onToggle: (String) -> Unit, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(8.dp).clip(CircleShape).background(tint))
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        lines.forEach { LineRow(it, excluded = it.id in excluded, onToggle = onToggle) }
    }
}

/** iOS `materialRow`: the name (struck through when left out), the quantity and the status; the red × or the + to toggle. */
@Composable
private fun LineRow(line: ReviewLine, excluded: Boolean, onToggle: ((String) -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.Card).padding(14.dp).testTag("$REVIEW.line.${line.id}"),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                line.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = if (excluded) PPInk.Ink2 else PPInk.Ink,
                textDecoration = if (excluded) TextDecoration.LineThrough else null,
                modifier = Modifier.testTag("$REVIEW.line.${line.id}.name"),
            )
            Text(line.quantity, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
            Text(materialStatusLabel(line.status), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$REVIEW.line.${line.id}.status"))
        }
        if (onToggle != null) {
            Spacer(Modifier.width(8.dp))
            val description = stringResource(if (excluded) R.string.materials_review_include else R.string.materials_review_exclude, line.name)
            Icon(
                if (excluded) Icons.Rounded.AddCircle else Icons.Rounded.Cancel,
                contentDescription = null,
                tint = if (excluded) MaterialsTheme.Primary else PPInk.RedText,
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { onToggle(line.id) }
                    .semantics { contentDescription = description }.padding(10.dp).testTag("$REVIEW.line.${line.id}.toggle"),
            )
        }
    }
}

private const val REVIEW = "materialsResendIncludeExclude"
