package us.projectplanner.android.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.HoursBreakdownCard
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem

/*
 * Quick Add (slice S6): iOS ScheduleQuickAddSheet.swift, the sheet an empty tile of a job's week grid opens. Look only:
 * every word that comes from data is [QuickAddController]'s, from the rulebook. iOS sizes written `.system(size:)` do
 * not grow with the phone's text size, so those texts sit in [IosFixed]; iOS text styles (.footnote, .caption,
 * .subheadline, .body, .title3) grow.
 */

/** Text at iOS fixed point sizes: the phone's text size does not change it (iOS `.font(.system(size:))`). */
@Composable
private fun IosFixed(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f), content = content)
}

/** The sheet over the grid (iOS `.sheet(item: $quickAddRequest)`); a swipe down is Cancel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(controller: QuickAddController) {
    if (LocalAppLockCovering.current) return
    val ui by controller.ui.collectAsStateWithLifecycle()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = controller::cancel,
        sheetState = state,
        containerColor = PPSystem.GroupedBackground,
        dragHandle = null,
        modifier = Modifier.testTag("scheduleQuickAdd.sheet"),
    ) {
        QuickAddContent(ui, onSelect = controller::select, onCancel = controller::cancel)
    }
}

/** The sheet's content for one state (tests host it): the navy bar, then the page. */
@Composable
fun QuickAddContent(ui: QuickAddUi, onSelect: (String) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("scheduleQuickAdd")) {
        // iOS `.navigationTitle("Quick Add")` inline on the navy bar, white "Cancel" on the leading side.
        Box(Modifier.fillMaxWidth().background(PPColor.Navy).heightIn(min = 52.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterStart).testTag("scheduleQuickAdd.cancel")) {
                Text(stringResource(R.string.quick_add_cancel), color = Color.White, maxLines = 1)
            }
            Text(
                stringResource(R.string.quick_add_title),
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 96.dp).semantics { heading() }.testTag("scheduleQuickAdd.title"),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(PPSystem.GroupedBackground)
                .verticalScroll(rememberScrollState())
                .padding(18.dp)
                .testTag("scheduleQuickAdd.page"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (ui) {
                QuickAddUi.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.testTag("scheduleQuickAdd.loading"))
                }
                QuickAddUi.RulesUnavailable -> Text(
                    stringResource(R.string.engine_failed),
                    color = RevampColors.Ink,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("scheduleQuickAdd.rulesUnavailable"),
                )
                is QuickAddUi.Ready -> ReadyPage(ui, onSelect)
            }
        }
    }
}

@Composable
private fun ReadyPage(ui: QuickAddUi.Ready, onSelect: (String) -> Unit) {
    IosFixed {
        Text(ui.dateText, fontSize = 12.sp, color = RevampColors.Muted, modifier = Modifier.testTag("scheduleQuickAdd.date"))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.quick_add_slot))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in listOf(ui.firstRow, ui.secondRow)) if (row.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { chip -> SlotChip(chip, chip.word == ui.selected, Modifier.weight(1f), onSelect) }
                }
            }
        }
        ui.weekendNotes.forEach { note ->
            IosFixed {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("booking.weekendNote")) {
                    Icon(Icons.Rounded.EventRepeat, contentDescription = null, tint = RevampColors.Muted, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(note, fontSize = 11.sp, color = RevampColors.Muted)
                }
            }
        }
    }
    if (ui.customNotBuilt) {
        Text(
            stringResource(R.string.schedule_booking_custom_not_built),
            style = MaterialTheme.typography.bodySmall,
            color = RevampColors.Muted,
            modifier = Modifier.testTag("scheduleQuickAdd.customNotBuilt"),
        )
    }
    ui.breakdown?.let { breakdown ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(R.string.quick_add_hours_breakdown))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RevampColors.Surface)
                    .border(0.5.dp, RevampColors.Border, RoundedCornerShape(12.dp))
                    .padding(12.dp)
                    .testTag("scheduleQuickAdd.breakdown"),
            ) { HoursBreakdownCard(breakdown) }
        }
    }
    SaveButton()
}

/** iOS `sectionLabel`: upper case, .footnote semibold, secondary, tracking 0.8. */
@Composable
private fun SectionLabel(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = PPSystem.SecondaryLabel,
        letterSpacing = 0.8.sp,
        modifier = Modifier.semantics { heading() },
    )
}

/** iOS `slotChip`: title 13 semibold, range 11 medium ("Set times" for Custom), blue when picked; faded when off. */
@Composable
private fun SlotChip(chip: QuickAddChip, selected: Boolean, modifier: Modifier, onSelect: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val ink = if (selected) RevampColors.Blue else RevampColors.Ink
    val title = stringResource(
        when (chip.kind) {
            QuickAddController.FULL_DAY -> R.string.quick_add_full_day
            QuickAddController.AM -> R.string.quick_add_am
            QuickAddController.PM -> R.string.quick_add_pm
            else -> R.string.quick_add_custom
        },
    )
    val range = chip.range?.let { (start, end) -> stringResource(R.string.quick_add_range, start, end) } ?: stringResource(R.string.quick_add_set_times)
    val id = when (chip.kind) {
        QuickAddController.FULL_DAY -> "fullDay"
        QuickAddController.AM -> "am"
        QuickAddController.PM -> "pm"
        else -> "custom"
    }
    IosFixed {
        Column(
            modifier
                .alpha(if (chip.enabled) 1f else 0.45f)
                .clip(shape)
                .background(if (selected) RevampColors.BlueTint else RevampColors.Surface)
                .border(if (selected) 1.5.dp else 0.5.dp, if (selected) RevampColors.Blue else RevampColors.Border, shape)
                .semantics { this.selected = selected }
                .clickable(enabled = chip.enabled, role = Role.Button) { onSelect(chip.word) }
                .heightIn(min = 48.dp)
                .padding(vertical = 10.dp)
                .testTag("scheduleQuickAdd.$id"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
            Text(range, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = ink, textAlign = TextAlign.Center)
        }
    }
}

/**
 * iOS's Save (15 semibold, white on the blue fill, grey when off). Off on Android: where Quick Add saves has no rulebook
 * function yet (web proposal P201, known issue #140), so the note under it says so.
 */
@Composable
private fun SaveButton() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IosFixed {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RevampColors.DisabledFill)
                    .heightIn(min = 48.dp)
                    .clickable(enabled = false, role = Role.Button) {}
                    .padding(vertical = 12.dp)
                    .testTag("scheduleQuickAdd.save"),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.quick_add_save), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
        Text(
            stringResource(R.string.quick_add_save_not_built),
            style = MaterialTheme.typography.bodySmall,
            color = RevampColors.Muted,
            modifier = Modifier.testTag("scheduleQuickAdd.saveNotBuilt"),
        )
    }
}
