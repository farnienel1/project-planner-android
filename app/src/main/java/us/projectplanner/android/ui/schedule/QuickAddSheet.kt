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
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic

/*
 * Quick Add (slice S6): iOS ScheduleQuickAddSheet.swift, the sheet an empty tile of a job's week grid opens. Look only:
 * every word that comes from data is [QuickAddController]'s, from the rulebook. iOS sizes written `.system(size:)` do
 * not grow with the phone's text size, so those texts sit in [IosFixed]; iOS text styles (.footnote, .caption,
 * .subheadline, .body, .title3) grow.
 */

/** iOS `ProjectWorksRevampColors` (ProjectSmallWorksRevampTokens.swift), light and dark. Display only. */
internal object QuickAddColors {
    val Canvas: Color get() = ppDynamic(Color(0xFFF7F8FA), Color(0xFF12141A))
    val Surface: Color get() = ppDynamic(Color.White, Color(0xFF1C1F28))
    val Ink: Color get() = ppDynamic(Color(0xFF0B1020), Color(0xFFF3F5F8))
    val Muted: Color get() = ppDynamic(Color(0xFF6B7280), Color(0xFF9EA7B5))
    val Border: Color get() = ppDynamic(Color(0xFFEEF0F3), Color(0xFF2E3240))
    val SearchBorder: Color get() = ppDynamic(Color(0xFFE5E7EB), Color(0xFF383D4C))
    val Blue: Color get() = ppDynamic(Color(0xFF185FA5), Color(0xFF61A7E8))
    val BlueTint: Color get() = ppDynamic(Color(0xFFE6F1FB), Color(0xFF1C2C3F))
    val UpcomingAmber: Color get() = ppDynamic(Color(0xFF854F0B), Color(0xFFF4C460))
    val DisabledFill: Color get() = ppDynamic(Color(0xFFD1D6DE), Color(0xFF434857))
}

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
                    color = QuickAddColors.Ink,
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
        Text(ui.dateText, fontSize = 12.sp, color = QuickAddColors.Muted, modifier = Modifier.testTag("scheduleQuickAdd.date"))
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
                    Icon(Icons.Rounded.EventRepeat, contentDescription = null, tint = QuickAddColors.Muted, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(note, fontSize = 11.sp, color = QuickAddColors.Muted)
                }
            }
        }
    }
    if (ui.customNotBuilt) {
        Text(
            stringResource(R.string.schedule_booking_custom_not_built),
            style = MaterialTheme.typography.bodySmall,
            color = QuickAddColors.Muted,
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
                    .background(QuickAddColors.Surface)
                    .border(0.5.dp, QuickAddColors.Border, RoundedCornerShape(12.dp))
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
    val ink = if (selected) QuickAddColors.Blue else QuickAddColors.Ink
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
                .background(if (selected) QuickAddColors.BlueTint else QuickAddColors.Surface)
                .border(if (selected) 1.5.dp else 0.5.dp, if (selected) QuickAddColors.Blue else QuickAddColors.Border, shape)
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
 * iOS `HoursBreakdownCardView`: "HOW THE HOURS ADD UP" with the day's header detail, then Normal hours / Overtime /
 * Total paid hours (`bookingHoursBreakdownDays`' rows, words and figures as the rulebook gives them).
 */
@Composable
private fun HoursBreakdownCard(breakdown: Breakdown) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(QuickAddColors.Canvas)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("booking.hoursBreakdownCard"),
    ) {
        // iOS joins the title and the day's detail into one Text, so they wrap together word by word.
        val title = stringResource(R.string.booking_edit_how_hours_add_up).uppercase()
        val detailSize = MaterialTheme.typography.bodySmall.fontSize
        val header = buildAnnotatedString {
            append(title)
            if (breakdown.headerDetail.isNotBlank()) {
                withStyle(SpanStyle(fontWeight = FontWeight.Normal, letterSpacing = 0.sp, fontSize = detailSize)) { append("  " + breakdown.headerDetail) }
            }
        }
        Text(
            header,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = QuickAddColors.Muted,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).semantics { heading() },
        )
        breakdown.rows.forEachIndexed { index, row ->
            val overtime = row.kind == "overtime"
            val total = row.kind == "total"
            if (index > 0 && !overtime && breakdown.rows[index - 1].kind != "overtime") {
                Box(Modifier.fillMaxWidth().height(if (total) 1.5.dp else 1.dp).background(if (total) QuickAddColors.SearchBorder else QuickAddColors.Border))
            }
            val ink = if (overtime) QuickAddColors.UpcomingAmber else QuickAddColors.Ink
            val spoken = row.accessibilityLabel
            Row(
                Modifier
                    // The tag sits outside the spoken row: `clearAndSetSemantics` hides what comes after it.
                    .testTag("booking.hoursBreakdownRow.${row.kind}")
                    .fillMaxWidth()
                    .padding(vertical = if (overtime) 4.dp else 0.dp)
                    .then(
                        if (overtime) {
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(QuickAddColors.UpcomingAmber.copy(alpha = 0.12f))
                                .border(1.dp, QuickAddColors.UpcomingAmber.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        } else Modifier,
                    )
                    // iOS reads the rulebook's spoken row (`accessibilityLabel`) in place of the row's texts.
                    .then(if (spoken != null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier)
                    .padding(horizontal = if (overtime) 12.dp else 0.dp, vertical = if (overtime) 10.dp else 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        row.label,
                        style = if (total) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                        fontWeight = if (total) FontWeight.Bold else FontWeight.SemiBold,
                        color = ink,
                    )
                    row.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = if (overtime) QuickAddColors.UpcomingAmber else QuickAddColors.Muted) }
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    row.value,
                    style = if (total) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    fontWeight = if (total) FontWeight.Bold else FontWeight.SemiBold,
                    color = ink,
                )
            }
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
                    .background(QuickAddColors.DisabledFill)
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
            color = QuickAddColors.Muted,
            modifier = Modifier.testTag("scheduleQuickAdd.saveNotBuilt"),
        )
    }
}
