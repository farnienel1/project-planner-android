package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.HomeCustomise
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.ppNavyBackdrop
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor

/** The ⚙ sheet over Home (iOS `.sheet(isPresented: $showingAdminOverviewCustomize)`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeMetricsSheetHost(
    customise: HomeCustomise,
    draft: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = state,
        containerColor = PPInk.Page,
        dragHandle = null,
        modifier = Modifier.testTag("home.metrics"),
    ) {
        HomeMetricsSheetContent(customise, draft, onAdd, onRemove, onSave, onCancel)
    }
}

/**
 * iOS `AdminHomeOverviewCustomizeSheet` ("Dashboard metrics"): the navy bar with Cancel and Save, "Shown on home (up to
 * N)" over the chosen figures on the navy (each with − while more than one is shown, an empty dashed slot for each free
 * place), the note, then "Add metrics": every other metric with its number now and ⊕ (dimmed once the maximum is
 * shown). The metrics, their titles, numbers, order and the maximum are the rulebook's ([HomeCustomise]); the list a ⊕
 * makes is `homeOverviewChosenMetrics`' answer. Save is off while nothing is chosen, as iOS.
 */
@Composable
internal fun HomeMetricsSheetContent(
    customise: HomeCustomise,
    draft: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val byId = customise.metrics.associateBy { it.id }
    val addable = customise.metrics.filter { it.id !in draft }
    val full = draft.size >= customise.max
    Column(Modifier.fillMaxWidth()) {
        // iOS `.navigationTitle("Dashboard metrics")` inline on `ppNavyNavigationBar`, Cancel and Save in white.
        Row(
            Modifier.fillMaxWidth().background(PPColor.Navy).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("home.metrics.cancel")) {
                Text(stringResource(R.string.home_metrics_cancel), style = SettingsText.Body, fontSize = barButtonFontSize(), color = Color.White)
            }
            Text(
                stringResource(R.string.home_metrics_title),
                style = SettingsText.Headline,
                fontSize = with(LocalDensity.current) { 17.dp.toSp() },
                color = Color.White,
                // iOS `.navigationBarTitleDisplayMode(.inline)`: one line, cut with "…".
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).testTag("home.metrics.title"),
            )
            TextButton(onClick = onSave, enabled = draft.isNotEmpty(), modifier = Modifier.testTag("home.metrics.save")) {
                Text(
                    stringResource(R.string.home_metrics_save),
                    style = SettingsText.Headline,
                    fontSize = barButtonFontSize(),
                    color = if (draft.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.45f),
                )
            }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                // iOS: `.title3` rounded bold (HomeOverviewCustomization.swift:71–73).
                stringResource(R.string.home_metrics_shown, customise.max),
                style = SettingsText.Title3,
                fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded,
                color = PPInk.Ink,
                modifier = Modifier.testTag("home.metrics.shown"),
            )
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).ppNavyBackdrop()
                    .padding(horizontal = 18.dp, vertical = 16.dp).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (index in 0 until customise.max) {
                    val metric = draft.getOrNull(index)?.let(byId::get)
                    if (metric != null) {
                        ChosenSlot(figureText(metric.value), metric.pillTitle, metric.id, canRemove = draft.size > 1, onRemove = { onRemove(metric.id) }, modifier = Modifier.weight(1f).fillMaxHeight())
                    } else {
                        EmptySlot(Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
            Text(stringResource(R.string.home_metrics_note), style = SettingsText.Footnote, color = PPInk.Ink2)
            Text(
                // iOS: `.title3` rounded bold (HomeOverviewCustomization.swift:99–101).
                stringResource(R.string.home_metrics_add),
                style = SettingsText.Title3,
                fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded,
                color = PPInk.Ink,
                modifier = Modifier.padding(top = 4.dp),
            )
            // iOS `PPMetrics.cardRadius`.
            Column(Modifier.fillMaxWidth().testTag("home.metrics.addable").clip(RoundedCornerShape(22.dp)).background(PPInk.Card).padding(horizontal = 14.dp)) {
                addable.forEachIndexed { index, metric ->
                    val addLabel = stringResource(R.string.home_metrics_add_one, metric.catalogTitle)
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("home.metrics.row.${metric.id}"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(metric.catalogTitle, style = SettingsText.Body, color = PPInk.Ink, modifier = Modifier.testTag("home.metrics.row.${metric.id}.title"))
                            Text(
                                stringResource(R.string.home_metrics_current, figureText(metric.value)),
                                style = SettingsText.Footnote.copy(fontFeatureSettings = "tnum"),
                                color = PPInk.Ink2,
                                modifier = Modifier.testTag("home.metrics.row.${metric.id}.current"),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Box(
                            Modifier.size(44.dp).clip(CircleShape)
                                .clickable(enabled = !full, role = Role.Button, onClickLabel = addLabel) { onAdd(metric.id) }
                                .semantics { contentDescription = addLabel }
                                .testTag("home.metrics.add.${metric.id}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.AddCircle,
                                contentDescription = null,
                                tint = if (full) PPInk.Ink2.copy(alpha = 0.35f) else PPColor.Brand,
                                // iOS: the symbol at 26 points; the touch area round it stays Android's 48 (a button's least).
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    if (index < addable.lastIndex) Box(Modifier.fillMaxWidth().height(0.5.dp).background(PPInk.Line))
                }
            }
        }
    }
}

/** iOS `metricPillReplica`: the number and title on the on-navy fill, with − on its corner while more than one shows. */
@Composable
private fun ChosenSlot(value: String, title: String, id: String, canRemove: Boolean, onRemove: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(14.dp)
    val removeLabel = stringResource(R.string.home_metrics_remove, title)
    Box(modifier.testTag("home.metrics.chosen.$id")) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight().clip(shape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, shape).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // iOS: `.title3` rounded bold, monospaced digits (HomeOverviewCustomization.swift:171–174).
            Text(value, style = SettingsText.Title3.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 1)
            // iOS: `.lineLimit(2)` with `.minimumScaleFactor(0.85)`; cut with "…".
            Text(title, style = SettingsText.Caption, color = PPColor.OnNavyCaption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (canRemove) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-10).dp).size(32.dp).clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = removeLabel, onClick = onRemove)
                    .semantics { contentDescription = removeLabel }
                    .testTag("home.metrics.remove.$id"),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Remove, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                }
            }
        }
    }
}

/** iOS `emptySlotReplica`: a dashed outline, 56 high at least. */
@Composable
private fun EmptySlot(modifier: Modifier) {
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(14f, 11f), 0f) }
    Box(
        modifier.heightIn(min = 56.dp).drawBehind {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.35f),
                cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
            )
        }.testTag("home.metrics.empty"),
    )
}
