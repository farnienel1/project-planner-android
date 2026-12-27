package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.WarningsDraft
import us.projectplanner.android.data.WeekendCoverDraft
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.TwoSides
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsColor
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.asPageState
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect

/** iOS `WarningClashLookaheadMode` raw values, as `parseWarningDetection` answers them. Ids only. */
internal const val MODE_DAYS = "numberOfDays"
internal const val MODE_INVOICING = "endOfInvoicingPeriod"
internal const val MODE_WEEK = "endOfWorkingWeek"

/** A stored id as the picker compares it (iOS `idKey`: trimmed, lower case). */
internal fun idKey(id: String) = id.trim().lowercase()

/** iOS `isExcluded`: any id the person goes by is in [excluded], without case. */
internal fun isExcluded(person: ExcludablePerson, excluded: List<String>) = excluded.any { idKey(it) in person.ids }

/** iOS `togglePerson`: unticking removes every stored id the person goes by; ticking stores their own id. */
internal fun togglePerson(person: ExcludablePerson, excluded: List<String>): List<String> =
    if (isExcluded(person, excluded)) excluded.filterNot { idKey(it) in person.ids } else excluded + person.id

/** iOS `removedSelectedIds`: stored ids no current person goes by (deleted, pending, inactive or unknown). */
internal fun removedIds(people: List<ExcludablePerson>, excluded: List<String>): List<String> {
    val current = people.filter { it.current }.flatMap { it.ids }.toSet()
    return excluded.filterNot { idKey(it) in current }
}

/** iOS `removedUserDetail`: the name or email of a removed person still on the organisation's list, else their id. */
internal fun removedDetail(people: List<ExcludablePerson>, id: String): String = people.firstOrNull { it.id == id }?.name.orEmpty().ifEmpty { id }

/** The colleague a stored [id] names whose account this person may not see; null: anybody else. */
internal fun hiddenPerson(people: List<ExcludablePerson>, id: String): ExcludablePerson? = people.firstOrNull { it.hidden && idKey(id) in it.ids }

/** Whether nobody can say who a stored [id] is: it is not among [people], and not everybody was read ([missing]). */
internal fun personNotRead(people: List<ExcludablePerson>, missing: NotRead?, id: String): Boolean = missing != null && people.none { idKey(id) in it.ids }

/** iOS `filteredUsers`: name or email contains the search, without case. */
internal fun filterPeople(people: List<ExcludablePerson>, query: String): List<ExcludablePerson> {
    val q = query.trim()
    if (q.isEmpty()) return people
    return people.filter { it.name.contains(q, ignoreCase = true) || it.email.contains(q, ignoreCase = true) }
}

/**
 * iOS `OrganisationWarningsSettingsView` as an editor (A74): the detection period with its scan window, the excluded
 * users, the warning types with the weekend "Hours to cover", and the severity guide. Every window, notice and weekend
 * hour is the rulebook's ([OrgEditState.warningsPreview]); the words are iOS's.
 */
internal fun LazyListScope.warningsPage(
    settings: OrganisationSettings,
    edit: OrgEditState,
    base: OrgSettingsEditBase,
    actions: OrgEditActions,
    tag: String,
    people: AccountLoad<List<ExcludablePerson>>,
    onOpenList: () -> Unit,
    onSetUpRuns: () -> Unit,
) {
    val d = edit.warnings ?: base.warnings ?: return
    val enabled = edit.saving == null
    val preview = edit.warningsPreview
    item(key = "$tag.detection") {
        WarningsCard {
            SectionHeader(Icons.Rounded.Schedule, PPFamily.Plan, stringResource(R.string.org_warnings_detection), stringResource(R.string.org_warn_detection_subtitle))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ModeOption(MODE_DAYS, d.mode, stringResource(R.string.org_warnings_mode_days), stringResource(R.string.org_warn_mode_days_detail), "$tag.mode.days", enabled, actions.warningsMode)
                ModeOption(MODE_INVOICING, d.mode, stringResource(R.string.org_warnings_mode_invoicing), stringResource(R.string.org_warn_mode_invoicing_detail), "$tag.mode.invoicing", enabled, actions.warningsMode)
                ModeOption(MODE_WEEK, d.mode, stringResource(R.string.org_warnings_mode_week), stringResource(R.string.org_warn_mode_week_detail), "$tag.mode.week", enabled, actions.warningsMode)
            }
            preview?.fallbackNotice?.let { notice ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.AmberTint)
                        .border(1.dp, PPInk.Amber.copy(alpha = 0.3f), RoundedCornerShape(12.dp)).padding(12.dp).testTag("$tag.lookaheadFallback"),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.Amber, modifier = Modifier.size(16.dp))
                    Text(notice, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink)
                }
            }
            val scan = scanSummary(d.mode, preview?.firstDay, preview?.lastDay)
            when (d.mode) {
                MODE_DAYS -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SettingsColor.Well).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.org_warnings_days_ahead), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            Text(stringResource(R.string.org_warn_days_limits), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                        }
                        StepButton(Icons.Rounded.Remove, stringResource(R.string.org_warn_fewer_days), "$tag.days.minus", enabled && d.days > MIN_DAYS) { actions.warningsDays(d.days - 1) }
                        Text(
                            d.days.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink,
                            textAlign = TextAlign.Center, modifier = Modifier.width(44.dp).testTag("$tag.days"),
                        )
                        StepButton(Icons.Rounded.Add, stringResource(R.string.org_warn_more_days), "$tag.days.plus", enabled && d.days < MAX_DAYS) { actions.warningsDays(d.days + 1) }
                    }
                    InfoBox(scan, "$tag.scan")
                }
                MODE_INVOICING -> {
                    val run = settings.warnings.paymentRun
                    if (run != null) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(0.5.dp, SettingsColor.Separator, RoundedCornerShape(14.dp))
                                .testTag("$tag.invoicingSchedule"),
                        ) {
                            Text(
                                stringResource(R.string.org_warn_schedule_heading), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink2,
                                modifier = Modifier.fillMaxWidth().background(SettingsColor.Well).padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                            TwoSides(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                title = { Text(stringResource(R.string.org_warnings_active_run), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2) },
                            ) {
                                Text(run, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, textAlign = TextAlign.End)
                            }
                        }
                        InfoBox(scan, "$tag.scan")
                    } else {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SettingsColor.Well).padding(14.dp).testTag("$tag.noRuns"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(stringResource(R.string.org_warn_no_runs), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                            Text(
                                stringResource(R.string.org_warn_set_up_runs), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPColor.Brand,
                                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onSetUpRuns).padding(vertical = 12.dp).testTag("$tag.setUpPaymentRuns"),
                            )
                        }
                    }
                }
                else -> InfoBox(scan, "$tag.scan")
            }
            Text(stringResource(R.string.org_warn_refresh_note), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp))
        }
    }
    item(key = "$tag.excludedCard") {
        var expanded by rememberSaveable { mutableStateOf(false) }
        WarningsCard {
            SectionHeader(Icons.Rounded.People, PPFamily.People, stringResource(R.string.org_warn_excluded_title), stringResource(R.string.org_warn_excluded_subtitle))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SettingsColor.Well)
                    .clickable(role = Role.Button) { expanded = !expanded }.padding(14.dp).testTag("$tag.manageExcluded"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.People, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.Card).padding(7.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.org_warnings_excluded), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                if (d.excluded.isNotEmpty()) {
                    Text(
                        d.excluded.size.toString(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPColor.Brand,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(PPColor.Brand.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag("$tag.excludedCount"),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = SettingsColor.Tertiary,
                    modifier = Modifier.rotate(if (expanded) 90f else 0f),
                )
            }
            Text(
                stringResource(R.string.org_warn_open_list), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPColor.Brand,
                modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onOpenList).padding(vertical = 12.dp).testTag("$tag.openFullExclusionList"),
            )
            if (expanded) ExcludedPreview(d, people, enabled, actions, tag)
            Text(stringResource(R.string.org_warn_excluded_footnote), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
        }
    }
    item(key = "$tag.types") {
        WarningsCard {
            SectionHeader(Icons.Rounded.Shield, PPFamily.System, stringResource(R.string.org_warnings_types), stringResource(R.string.org_warn_types_subtitle))
            ToggleRow(stringResource(R.string.org_warnings_clashes), stringResource(R.string.org_warn_clashes_detail), null, d.detectClashes, "$tag.clashes", enabled) {
                actions.warnings(d.copy(detectClashes = it))
            }
            CardDivider(0.dp)
            ToggleRow(
                stringResource(R.string.org_warnings_weekends), stringResource(R.string.org_warn_weekends_detail), stringResource(R.string.org_warn_weekends_footnote),
                d.includeWeekends, "$tag.weekends", enabled, actions.includeWeekends,
            )
            if (d.includeWeekends && preview != null) {
                for (day in listOf(WeekendCoverDraft.SATURDAY, WeekendCoverDraft.SUNDAY)) {
                    // The day as typed when the draft has coverage, else `parseWeekendCoverage`'s (iOS `coverageDay`).
                    CoverageRow(day, d.coverage?.day(day) ?: preview.shown.day(day), preview.resolved(day), "$tag.$day", enabled, actions)
                }
            }
        }
    }
    item(key = "$tag.severity") {
        WarningsCard {
            SectionHeader(Icons.Rounded.Warning, PPFamily.Alert, stringResource(R.string.org_warn_severity), stringResource(R.string.org_warn_severity_subtitle))
            SeverityRow(stringResource(R.string.org_warn_high), stringResource(R.string.org_warn_high_detail), PPInk.Red, PPInk.RedText, PPInk.RedTint, "$tag.high")
            SeverityRow(stringResource(R.string.org_warn_medium), stringResource(R.string.org_warn_medium_detail), PPInk.Amber, PPInk.AmberText, PPInk.AmberTint, "$tag.medium")
            SeverityRow(stringResource(R.string.org_warn_low), stringResource(R.string.org_warn_low_detail_time, settings.cutOff.time), PPInk.Blue, PPInk.BlueText, PPInk.BlueTint, "$tag.low")
        }
    }
}

/** iOS `scanSummary`: the draft's window in words. The dates are the rulebook's; only the wording is here. */
@Composable
private fun scanSummary(mode: String, first: String?, last: String?): String {
    if (first == null || last == null) return stringResource(R.string.org_warn_scan_unknown)
    val a = dayLabel(first)
    val b = dayLabel(last)
    return when (mode) {
        MODE_INVOICING -> stringResource(R.string.org_warn_scan_invoicing, a, b)
        MODE_WEEK -> stringResource(R.string.org_warn_scan_week, a, b)
        else -> stringResource(R.string.org_warn_scan_days, a, b)
    }
}

/** iOS `warningsCard`: 18 in, the card colour, the card radius, 14 between rows. */
@Composable
private fun WarningsCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun SectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, family: PPFamily, title: String, subtitle: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        IconTile(icon, family, 36.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.spokenAsHeading())
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
}

/** iOS `modeOption`: a radio card, brand-edged when chosen. */
@Composable
private fun ModeOption(mode: String, selected: String, label: String, description: String, tag: String, enabled: Boolean, onPick: (String) -> Unit) {
    val on = mode == selected
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (on) PPColor.Brand.copy(alpha = 0.08f) else SettingsColor.Well)
            .border(2.dp, if (on) PPColor.Brand else Color.Transparent, shape)
            .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onPick(mode) }
            .padding(14.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
            tint = if (on) PPColor.Brand else PPInk.Ink3, modifier = Modifier.padding(top = 2.dp).size(18.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (on) PPColor.Brand else PPInk.Ink)
            Text(description, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) {
        Icon(
            icon, contentDescription = label, tint = if (enabled) PPInk.Ink else PPInk.Ink3,
            modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.Card)
                .border(0.5.dp, SettingsColor.Separator, RoundedCornerShape(8.dp)).padding(7.dp),
        )
    }
}

/** iOS `infoBox`: brand info icon and text on a pale brand box. */
@Composable
private fun InfoBox(text: String, tag: String) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(PPColor.Brand.copy(alpha = 0.08f)).border(1.dp, PPColor.Brand.copy(alpha = 0.2f), shape)
            .padding(12.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.Info, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = PPColor.Brand)
    }
}

/** iOS `toggleRow`: title, detail, an optional italic footnote, and the switch; the whole row is the tap target. */
@Composable
private fun ToggleRow(title: String, detail: String, footnote: String?, on: Boolean, tag: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            footnote?.let { Text(it, style = MaterialTheme.typography.labelSmall, fontStyle = FontStyle.Italic, color = PPInk.Ink2) }
        }
        PPSwitch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * iOS `weekendCoverageRow`: the day's switch and, when on, its "Hours to cover" as two `HH:MM` fields. A field shows the
 * stored time, else the hours the day is checked against now (`resolveWeekendCoverageDay`). The fields go under their
 * words where a small phone or large text has no room for both (they are wider here than iOS's 72 pt).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoverageRow(
    day: String,
    stored: us.projectplanner.android.data.CoverDraft,
    resolved: us.projectplanner.android.data.CoverDraft,
    tag: String,
    enabled: Boolean,
    actions: OrgEditActions,
) {
    val title = stringResource(if (day == WeekendCoverDraft.SUNDAY) R.string.org_hours_sunday else R.string.org_hours_saturday)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CardDivider(0.dp)
        ToggleRow(title, stringResource(R.string.org_warn_day_detail, title), null, stored.enabled, tag, enabled) { actions.coverDay(day, it) }
        if (stored.enabled) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.org_warnings_hours_to_cover), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
                    modifier = Modifier.padding(end = 12.dp).testTag("$tag.coverHours"),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TimeField(stringResource(R.string.org_warn_cover_start), stored.start ?: resolved.start.orEmpty(), "$tag.coverStart", enabled) { actions.coverTime(day, true, it) }
                    Text("–", color = PPInk.Ink2)
                    TimeField(stringResource(R.string.org_warn_cover_end), stored.end ?: resolved.end.orEmpty(), "$tag.coverEnd", enabled) { actions.coverTime(day, false, it) }
                }
            }
        }
    }
}

/**
 * iOS `WarningCoverageTimeField`: an `HH:MM` field, 72 wide with the time in its middle, so two of them stand beside "Hours to
 * cover"; [label] ("From", "To") is TalkBack's only, said with the time. What is typed goes to the draft once it is a time, so
 * Save has it whatever has the keyboard; leaving the field, or Done, writes it as "08:00", or puts the last time back when it
 * is not one.
 */
@Composable
private fun TimeField(label: String, value: String, tag: String, enabled: Boolean, onChange: (String) -> Unit) {
    val keyboard = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    // Only while the field has the keyboard, and after the phone was turned (known issue #980); else the field shows [value].
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    // It has the keyboard again then, so leaving the field still puts the last time back: never a half time shown as if kept.
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (typed != null) focus.requestFocus() }
    val shown = typed ?: value
    val style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, color = if (enabled) PPInk.Ink else PPInk.Ink2)
    // 72 at the phone's normal text; larger text widens it with the time.
    val width = with(LocalDensity.current) { 36.dp + 36.sp.toDp() }
    BasicTextField(
        value = shown,
        onValueChange = { text ->
            typed = text
            typedClock(text)?.takeIf { it != value }?.let(onChange)
        },
        enabled = enabled,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(PPInk.Blue),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { keyboard.clearFocus() }),
        modifier = Modifier.width(width).focusRequester(focus).onFocusChanged {
            if (focused && !it.isFocused) typed = null
            focused = it.isFocused
        }.spokenField(label, shown).testTag(tag),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(PPInk.Page).padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (shown.isEmpty()) Text("07:30", style = style, color = PPInk.Ink2)
                inner()
            }
        },
    )
}

/** What iOS's time field takes ("8:05" as "08:05"), or null. The window itself is read by `parseWeekendCoverage`. */
internal fun typedClock(text: String): String? {
    val (hour, minute) = TYPED_CLOCK.matchEntire(text.trim())?.destructured ?: return null
    return if (hour.toInt() < 24 && minute.toInt() < 60) "${hour.padStart(2, '0')}:$minute" else null
}

private val TYPED_CLOCK = Regex("([0-9]{1,2}):([0-9]{2})")

@Composable
private fun SeverityRow(title: String, detail: String, dot: Color, text: Color, background: Color, tag: String) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(background).border(1.dp, dot.copy(alpha = 0.2f), shape).padding(12.dp)
            .semantics(mergeDescendants = true) {}.testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(dot))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = text)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = text)
        }
    }
}

/**
 * iOS `excludedUsersPreview`: the excluded people the page knows, someone who has left included, each with a remove
 * button; "No users excluded" when none is known, and "Not loaded yet" while not everybody was read. An id nobody on the list has is only in the full list ("Removed user").
 */
@Composable
private fun ExcludedPreview(d: WarningsDraft, people: AccountLoad<List<ExcludablePerson>>, enabled: Boolean, actions: OrgEditActions, tag: String) {
    // Somebody is left out, and who is not known yet: never "No users excluded" beside their number.
    if (d.excluded.isNotEmpty() && people !is AccountLoad.Ready) {
        if (people == AccountLoad.Loading) LoadingRow("$tag.excludedPeople")
        else RulesUnavailableRow("$tag.excludedPeople", modifier = Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
        return
    }
    val known = (people as? AccountLoad.Ready)?.value.orEmpty()
    val listed = d.excluded.mapNotNull { id -> known.firstOrNull { it.id == id } }
    if (listed.isEmpty()) {
        val notRead = d.excluded.isNotEmpty() && (people as? AccountLoad.Ready)?.missing != null
        Text(
            stringResource(if (notRead) R.string.list_not_read else R.string.org_warn_none_excluded), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("$tag.noneExcluded"),
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        listed.forEach { person ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SettingsColor.Well).padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("$tag.row.${person.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    person.name.take(1).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                    textAlign = TextAlign.Center, modifier = Modifier.size(28.dp).clip(CircleShape).background(PPInk.Line).padding(top = 6.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(person.name, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                IconButton(
                    onClick = { actions.excluded(d.excluded.filterNot { it == person.id }) },
                    enabled = enabled,
                    modifier = Modifier.testTag("$tag.row.${person.id}.close"),
                ) {
                    Icon(
                        Icons.Rounded.Close, contentDescription = stringResource(R.string.org_warn_remove_person, person.name), tint = PPInk.RedText,
                        modifier = Modifier.size(26.dp).clip(CircleShape).background(PPInk.RedTint).padding(6.dp),
                    )
                }
            }
        }
    }
}

/**
 * iOS `WarningExcludedUsersPickerView`: "Removed user" rows for stored ids no current person goes by, then the current
 * people with a tick, searchable by name or email. Changes go into the Warnings draft; nothing is written until Save.
 */
@Composable
internal fun ExcludedUsersPicker(
    excluded: List<String>,
    people: AccountLoad<List<ExcludablePerson>>,
    enabled: Boolean,
    onChange: (List<String>) -> Unit,
    onBack: () -> Unit,
) {
    val tag = "warningExcludedUsersPicker"
    var query by rememberSaveable { mutableStateOf("") }
    PPPage(title = stringResource(R.string.org_warn_excluded_title), tag = tag, onBack = onBack, plainBar = true) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.org_warn_picker_search)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).spokenHint(stringResource(R.string.org_warn_picker_search), query).testTag("$tag.search"),
            )
        }
        val missing = (people as? AccountLoad.Ready)?.missing
        stateItems(people.asPageState(), tag) { list ->
            val removed = removedIds(list, excluded)
            val current = list.filter { it.current }
            if (removed.isNotEmpty()) {
                item {
                    SettingsCard(tag = "$tag.removed") {
                        removed.forEachIndexed { index, id ->
                            if (index > 0) CardDivider()
                            val hidden = hiddenPerson(list, id)
                            PickRow(
                                hidden?.name ?: stringResource(if (personNotRead(list, missing, id)) R.string.list_not_read else R.string.org_warn_picker_removed),
                                if (hidden != null) stringResource(R.string.org_warn_picker_hidden) else removedDetail(list, id),
                                true, "$tag.removed.$id", enabled,
                            ) { onChange(excluded.filterNot { it == id }) }
                        }
                    }
                }
                if (removed.any { hiddenPerson(list, it) == null && !personNotRead(list, missing, it) }) item { SettingsFooter(stringResource(R.string.org_warn_picker_removed_footer)) }
            }
            if (current.isEmpty()) {
                item { SettingsCard { Text(stringResource(R.string.org_warn_picker_empty), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp).testTag("$tag.empty")) } }
            } else {
                val shown = filterPeople(current, query)
                if (shown.isNotEmpty()) {
                    item {
                        SettingsCard {
                            shown.forEachIndexed { index, person ->
                                if (index > 0) CardDivider()
                                PickRow(person.name, person.email, isExcluded(person, excluded), "$tag.row.${person.id}", enabled) { onChange(togglePerson(person, excluded)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(title: String, detail: String, ticked: Boolean, tag: String, enabled: Boolean, onToggle: () -> Unit) {
    val state = stringResource(if (ticked) R.string.org_warn_excluded_state else R.string.org_warn_included_state)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = ticked, enabled = enabled, role = Role.Checkbox) { onToggle() }
            .semantics { stateDescription = state; contentDescription = "$title, $detail" }
            .padding(horizontal = SettingsCardInset, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.spokenByItsRow())
            Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.spokenByItsRow())
        }
        Icon(
            if (ticked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
            tint = if (ticked) PPInk.Green else PPInk.Ink3,
        )
    }
}
