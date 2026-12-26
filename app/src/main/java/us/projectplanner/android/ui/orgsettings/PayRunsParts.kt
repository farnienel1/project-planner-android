package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.OrgChoice
import us.projectplanner.android.data.PayRunChoices
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.rulebook.PAYMENT_RUN_DAY_BOTH
import us.projectplanner.android.rulebook.PAYMENT_RUN_DAY_ONE
import us.projectplanner.android.rulebook.PAYMENT_RUN_DAY_TWO
import us.projectplanner.android.rulebook.PaymentRunCoverage
import us.projectplanner.android.rulebook.PaymentRunDay
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPInkLight
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SettingsColor
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ppDynamic

// The parts of the Payment runs & timesheets page (iOS `OrganisationInvoicingSettingsView`). Drawing only: every number,
// word of the rulebook's and check comes in already answered.

/**
 * The two payment runs' colours (iOS `PaymentRunStripPalette.run1` / `run2`, web `--blue` / `--ops`), under white words.
 * Run 1 light is iOS's own (6.8:1); its dark (3.4:1) and both of run 2's (4.0 and 1.9) are the same hue made deep enough
 * for 4.5:1 (known issue #23): 4.6, 4.9 and 5.2.
 */
private object RunColor {
    val One: Color get() = ppDynamic(Color(0xFF1E5AA8), Color(0xFF2571E1))
    val Two: Color get() = ppDynamic(Color(0xFF0A7F73), Color(0xFF1A7A6F))
}

/**
 * The month strip's other colours (iOS `PaymentRunStripPalette`): a day in both runs, a day in none (its hatching and its
 * edge), and the words for a month that is not covered once. As the iPhone's, with two reds made deeper to be read (known
 * issue #23): the dark one under white numbers, 4.5:1 for its 2.8:1, and the light one of the words, 5.6:1 for its 4.2:1.
 */
private object StripColor {
    val Both: Color get() = ppDynamic(Color(0xFFD23636), Color(0xFFD93B3B))
    val Hatch: Color get() = ppDynamic(Color(0xFFEEF2F8), Color(0xFF1C2842))
    val Edge: Color get() = ppDynamic(Color(0xFFD5DCE7), Color(0xFF2E3D5C))
    /** On the well: 5.6:1 light, 4.6:1 dark. */
    val NotCovered: Color get() = ppDynamic(PPInkLight.RedText, Color(0xFFFF6B6B))
}

/** Side by side no longer fits: the parts of a row go under each other. */
@Composable
private fun largeText(): Boolean = LocalDensity.current.fontScale > 1.3f

/** iOS `atAGlanceCard`: its title, a bullet for each line of the runs and one for the current run, and what to set first. */
@Composable
internal fun PayRunsGlanceCard(glance: PayRunGlance?, tag: String) {
    val line = when (glance) {
        is PayRunGlance.Current -> stringResource(R.string.org_pay_current, glance.label)
        PayRunGlance.NotConfigured -> stringResource(R.string.org_pay_not_configured)
        PayRunGlance.RulesUnavailable, null -> ""
    }
    val bullet = @Composable { text: String, color: Color, textTag: String ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.padding(top = 8.dp).size(6.dp).background(PPColor.Brand, CircleShape))
            Text(text, style = SettingsText.Body, color = color, modifier = Modifier.weight(1f).testTag(textTag))
        }
    }
    SettingsCard(Modifier.padding(top = 16.dp)) {
        Column(Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.org_pay_at_a_glance), style = SettingsText.Footnote, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
                modifier = Modifier.semantics { heading() },
            )
            (glance as? PayRunGlance.Current)?.lines?.forEachIndexed { i, text -> bullet(text, PPInk.Ink, "$tag.glance.$i") }
            if (glance == PayRunGlance.RulesUnavailable) RulesUnavailableRow("$tag.current", modifier = Modifier, color = PPInk.RedText, style = SettingsText.Body, wordsTag = "$tag.current")
            else bullet(line, PPInk.Ink, "$tag.current")
            Text(stringResource(R.string.org_edit_pay_intro), style = SettingsText.Footnote, color = PPInk.Ink2)
        }
    }
}

/** A weekly run in words under its two days (iOS `recurringRunDisplaySummary`, footnote on a well). */
@Composable
internal fun WeeklyRunNote(text: String, tag: String) {
    Text(
        text, style = SettingsText.Footnote, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
        modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, bottom = 12.dp).clip(RoundedCornerShape(8.dp)).background(SettingsColor.Well)
            .padding(horizontal = 10.dp, vertical = 6.dp).testTag(tag),
    )
}

internal const val PAY_SPECIFIC_DATES = "specific_dates"
private const val PAY_RECURRING_DATE = "recurring_date"

/**
 * iOS `paymentDateModePicker`: "Set payment date/s" and "Recurring payment date" on a well, the one the run mode does not
 * use greyed, as web's.
 */
@Composable
internal fun PayDateModePicker(selected: String, weekly: Boolean, tag: String, enabled: Boolean, onPick: (String) -> Unit) {
    val segment = @Composable { title: Int, mode: String, offered: Boolean, modifier: Modifier ->
        val chosen = mode == selected
        Box(
            modifier.heightIn(min = 48.dp).alpha(if (offered) 1f else 0.45f).clip(RoundedCornerShape(8.dp)).background(if (chosen) PPInk.Card else Color.Transparent)
                .selectable(selected = chosen, enabled = enabled && offered, role = Role.RadioButton) { onPick(mode) }
                .padding(horizontal = 6.dp, vertical = 8.dp).testTag("$tag.$mode"),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(title), style = SettingsText.Footnote, fontWeight = FontWeight.SemiBold, color = if (chosen) PPInk.Ink else PPInk.Ink2, textAlign = TextAlign.Center)
        }
    }
    val well = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SettingsColor.Well).padding(3.dp).testTag(tag)
    if (largeText()) {
        Column(well, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            segment(R.string.org_edit_pay_day_specific, PAY_SPECIFIC_DATES, !weekly, Modifier.fillMaxWidth())
            segment(R.string.org_edit_pay_day_recurring, PAY_RECURRING_DATE, weekly, Modifier.fillMaxWidth())
        }
    } else {
        Row(well, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            segment(R.string.org_edit_pay_day_specific, PAY_SPECIFIC_DATES, !weekly, Modifier.weight(1f))
            segment(R.string.org_edit_pay_day_recurring, PAY_RECURRING_DATE, weekly, Modifier.weight(1f))
        }
    }
}

/** iOS `numberedStep`: the step's number on a brand square, its title and what it is for. */
@Composable
internal fun NumberedStep(step: Int, title: String, description: String?, tag: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp).testTag(tag).semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.defaultMinSize(24.dp, 24.dp).clip(RoundedCornerShape(7.dp)).background(PPInk.BrandFill).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) { Text(step.toString(), style = SettingsText.Footnote, fontWeight = FontWeight.Bold, color = Color.White) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = SettingsText.Body, fontWeight = FontWeight.Bold, color = PPInk.Ink)
            description?.let { Text(it, style = SettingsText.Subheadline, color = PPInk.Ink2) }
        }
    }
}

/** "Run 1" on its colour (iOS `paymentRunRangeRow` and `timesheetRowEditor`). */
@Composable
internal fun RunPill(index: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(if (index == 0) RunColor.One else RunColor.Two).defaultMinSize(52.dp, 28.dp).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(R.string.org_pay_run_n, index + 1), style = SettingsText.Footnote, fontWeight = FontWeight.Bold, color = Color.White) }
}

/** One payment run: its pill, then its start and end day side by side (under each other in large text). */
@Composable
internal fun RunDaysRow(index: Int, days: List<OrgChoice>, start: String, end: String, tag: String, enabled: Boolean, onStart: (String) -> Unit, onEnd: (String) -> Unit) {
    val from = stringResource(R.string.org_pay_start_day)
    val to = stringResource(R.string.org_pay_end_day)
    if (largeText()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 8.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RunPill(index)
            DayBox(from, days, start, "$tag.start", enabled, Modifier.fillMaxWidth(), onStart)
            DayBox(to, days, end, "$tag.end", enabled, Modifier.fillMaxWidth(), onEnd)
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 8.dp).testTag(tag),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom,
        ) {
            RunPill(index, Modifier.padding(bottom = 5.dp))
            DayBox(from, days, start, "$tag.start", enabled, Modifier.weight(1f), onStart)
            DayBox(to, days, end, "$tag.end", enabled, Modifier.weight(1f), onEnd)
        }
    }
}

/**
 * The month under the two runs (iOS `PaymentRunMonthStrip`): the days 1–31 in the colour of their run, which colour is
 * which, and `paymentRunMonthCoverage`'s words. As on the iPhone the numbers keep their size, and TalkBack reads the
 * words instead of 31 numbers.
 */
@Composable
internal fun MonthStrip(coverage: PaymentRunCoverage, tag: String) {
    Column(
        Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SettingsColor.Well)
            .padding(12.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            val perRow = stripDaysPerRow(maxWidth)
            Column(verticalArrangement = Arrangement.spacedBy(StripGap)) {
                coverage.days.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(StripGap)) {
                        row.forEach { StripDay(it, tag, Modifier.weight(1f)) }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StripKey(RunColor.One, 0)
            StripKey(RunColor.Two, 1)
        }
        Text(
            coverage.text, style = SettingsText.Footnote, fontWeight = FontWeight.SemiBold,
            color = if (coverage.complete) PPInk.GreenText else StripColor.NotCovered, modifier = Modifier.testTag("$tag.text"),
        )
    }
}

private val StripGap = 4.dp

/**
 * 31 days in one row where they fit (iOS: on a wide screen), else 16 and 15 as on the iPhone. A phone too narrow for that
 * would cut the numbers, so it has 8 to a row.
 */
internal fun stripDaysPerRow(width: Dp): Int = listOf(31, 16).firstOrNull { (width - StripGap * (it - 1)) / it >= 13.dp } ?: 8

/** One day of the strip: white on its run's colour, or on the card, hatched, when it is in no run. */
@Composable
private fun StripDay(day: PaymentRunDay, tag: String, modifier: Modifier) {
    val shape = RoundedCornerShape(5.dp)
    val fill = when (day.state) {
        PAYMENT_RUN_DAY_ONE -> RunColor.One
        PAYMENT_RUN_DAY_TWO -> RunColor.Two
        PAYMENT_RUN_DAY_BOTH -> StripColor.Both
        else -> null
    }
    val hatch = StripColor.Hatch
    val inNone = Modifier.background(PPInk.Card).drawBehind {
        var x = -size.height
        while (x < size.width) {
            drawLine(hatch, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 3.dp.toPx())
            x += 6.dp.toPx()
        }
    }.border(1.5.dp, StripColor.Edge, shape)
    Box(
        modifier.height(28.dp).clip(shape).then(if (fill != null) Modifier.background(fill) else inNone).testTag("$tag.${day.day}.${day.state}"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            day.day.toString(), color = if (fill != null) Color.White else PPInk.Ink2, maxLines = 1, softWrap = false,
            style = TextStyle(fontSize = with(LocalDensity.current) { 10.5.dp.toSp() }, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        )
    }
}

/** "Run 1" by a small square of its colour. */
@Composable
private fun StripKey(color: Color, index: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(stringResource(R.string.org_pay_run_n, index + 1), style = SettingsText.Footnote, color = PPInk.Ink)
    }
}

/** iOS `monthDayMenuRow`: a small title over a box that opens the month's days; "Select" while none of them is chosen. */
@Composable
internal fun DayBox(label: String, days: List<OrgChoice>, value: String, tag: String, enabled: Boolean, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, role = Role.DropdownList) { open = true }.testTag(tag),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, style = SettingsText.Footnote, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(PPInk.Page).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    days.firstOrNull { it.id == value.trim() }?.title ?: stringResource(R.string.org_edit_pay_select),
                    style = SettingsText.Body, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f),
                )
                Icon(Icons.Rounded.UnfoldMore, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            days.forEach { day ->
                DropdownMenuItem(text = { Text(day.title) }, onClick = { open = false; onPick(day.id) }, modifier = Modifier.testTag("$tag.${day.id}"))
            }
        }
    }
}

/**
 * iOS `payePaydaySection`: the banner while no payday is set, the current PAYE payrun and a change still to start, the
 * picked day, the days to pick from, (while the pick is not saved) the way back to the saved one, and what a payday late
 * in the month means in a shorter one. [saved] and [picked] are "" for none.
 */
@Composable
internal fun PayePaydayCard(view: PayRunsView, choices: PayRunChoices, saved: String, picked: String, tag: String, enabled: Boolean, onPick: (String) -> Unit) {
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            view.payeBanner?.let { PayeBannerText(it, "$tag.banner") }
            Text(view.paye ?: stringResource(R.string.org_pay_paye_none), style = SettingsText.Subheadline, color = PPInk.Ink, modifier = Modifier.testTag("$tag.payrun"))
            view.payePending?.let {
                Text(
                    stringResource(R.string.org_edit_paye_pending, it.day, it.from),
                    style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.pending"),
                )
            }
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(tag), verticalAlignment = Alignment.CenterVertically) {
                Text(choices.payeLabel, style = SettingsText.Body, color = PPInk.Ink, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text(
                    if (picked.isBlank()) stringResource(R.string.org_edit_paye_not_set) else stringResource(R.string.org_edit_paye_day, picked),
                    style = SettingsText.Body, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(PPColor.Brand), textAlign = TextAlign.End,
                )
            }
            PayeDays(choices.payeDays, picked, tag, enabled, onPick)
            val changed = picked != saved
            if (changed) {
                TextButton(onClick = { onPick(saved) }, enabled = enabled, modifier = Modifier.testTag("$tag.drop")) {
                    Text(
                        if (saved.isBlank()) stringResource(R.string.org_edit_paye_clear) else stringResource(R.string.org_edit_paye_keep, saved),
                        style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            picked.trim().toIntOrNull()?.let { choices.payeShortMonthNotes[it] }?.let {
                Text(it, style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.shortMonths"))
            }
            if (changed) {
                Text(stringResource(R.string.org_edit_paye_next), style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.next"))
            }
        }
    }
}

/** The days to pick the PAYE payday from, seven to a row as on the iPhone (five in large text, so no number is cut). */
@Composable
private fun PayeDays(days: List<Int>, picked: String, tag: String, enabled: Boolean, onPick: (String) -> Unit) {
    val perRow = if (largeText()) 5 else 7
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        days.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { day ->
                    val selected = picked.trim() == day.toString()
                    val name = stringResource(R.string.org_edit_paye_day, day.toString())
                    Box(
                        Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (selected) PPInk.BrandFill else SettingsColor.Well)
                            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { onPick(day.toString()) }
                            .semantics { contentDescription = name }.testTag("$tag.$day"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(day.toString(), style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = if (selected) Color.White else PPInk.Ink, modifier = Modifier.spokenByItsRow())
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** iOS `PayePaydayBannerText`: `payePaydayBanner`'s words by an amber triangle. */
@Composable
private fun PayeBannerText(text: String, tag: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SettingsColor.Well).padding(10.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(18.dp))
        Text(text, style = SettingsText.Subheadline, color = PPInk.Ink, modifier = Modifier.weight(1f))
    }
}

/** What stops the unsaved payment runs from being saved, said while they are changed (iOS `inlineValidationError`'s red box). */
@Composable
internal fun PayRunCheckBox(check: PayRunCheck, tag: String) {
    val text = when (check) {
        is PayRunCheck.Refused -> check.message
        PayRunCheck.RulesUnavailable -> stringResource(R.string.engine_failed)
    }
    ReasonOrRetry(
        text, tag,
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.RedTint)
            .padding(12.dp),
        color = PPInk.RedText, style = SettingsText.Subheadline.copy(fontWeight = FontWeight.SemiBold),
        wordsModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** In a card whose choices or words the rulebook did not give. */
@Composable
internal fun NoRulesLine(tag: String) {
    RulesUnavailableRow(tag, modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp), color = PPInk.RedText, style = SettingsText.Subheadline, wordsTag = tag)
}
