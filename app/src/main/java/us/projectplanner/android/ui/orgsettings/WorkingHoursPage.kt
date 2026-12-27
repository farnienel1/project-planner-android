package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import us.projectplanner.android.ui.components.AlertDialog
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.HoursChoices
import us.projectplanner.android.data.HoursGlance
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.WeekendCountsAs
import us.projectplanner.android.data.WeekendExample
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.TwoSides
import us.projectplanner.android.ui.components.rememberFollowingText
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SaveNoteLine
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter

/** Reads the draft for the page; nothing is worked out from it here. */
private class HoursDraft(val policy: JsonObject, val edit: OrgEditState, val actions: OrgEditActions, val tag: String) {
    val enabled = edit.saving == null
    val choices: HoursChoices? get() = edit.hoursPreview?.choices

    fun at(vararg path: String): JsonElement? =
        path.fold(policy as JsonElement?) { at, key -> (at as? JsonObject)?.get(key) }?.takeUnless { it is JsonNull }

    fun text(vararg path: String): String = (at(*path) as? JsonPrimitive)?.content.orEmpty()
    fun flag(vararg path: String): Boolean = (at(*path) as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true
    fun set(value: JsonElement, vararg path: String) = actions.hoursField(path.toList(), value)
    fun offStep(vararg path: String): Boolean = path.joinToString(".") in edit.hoursPreview?.offStep.orEmpty()
}

/**
 * Working hours & overtime as an editor (parity A72), in iOS `OrganisationWorkingHoursView`'s order: the scheduled
 * change, the history, the two pictures, Monday to Friday, Saturday, Sunday, what the rulebook refuses, Schedule and
 * Clear. Every hour, sentence, step and list of times is the rulebook's ([OrgEditState.hoursPreview]).
 */
internal fun LazyListScope.hoursPage(
    settings: OrganisationSettings,
    edit: OrgEditState,
    base: OrgSettingsEditBase,
    actions: OrgEditActions,
    tag: String,
    /** Working hours' `offlineAvailability` answer: Schedule and Cancel scheduled are offered only when it is [ActionGate.Enabled]. */
    gate: ActionGate?,
    dirty: Boolean,
    onSchedule: () -> Unit,
    onCancel: () -> Unit,
) {
    val d = HoursDraft(edit.hours ?: base.policy, edit, actions, tag)
    val preview = edit.hoursPreview
    item { SettingsFooter(stringResource(R.string.org_edit_hours_intro)) }
    settings.hours.scheduledFrom?.let { from ->
        item { SettingsFooter(stringResource(R.string.org_hours_scheduled, dayLabel(from)), "$tag.scheduled") }
        item {
            TextButton(onClick = onCancel, enabled = d.enabled && gate == ActionGate.Enabled, modifier = Modifier.padding(horizontal = 8.dp).testTag("$tag.cancelScheduled")) {
                Text(stringResource(R.string.org_edit_cancel_scheduled), color = PPInk.RedText)
            }
        }
    }
    if (edit.hoursUnanswered) item { RulesUnavailableRow(tag, style = MaterialTheme.typography.bodySmall) }
    workingHoursHistory(historyCard(edit.mayEdit, settings.hours.history), tag)
    workingHoursPictures(d.policy, preview?.glance, tag)
    item { GroupTitle(stringResource(R.string.hours_weekday_title)) }
    item { WeekdayCard(d) }
    for (day in listOf("saturday", "sunday")) {
        item { GroupTitle(stringResource(if (day == "saturday") R.string.org_hours_saturday else R.string.org_hours_sunday)) }
        item { WeekendCard(d, day) }
    }
    // iOS: the refusal under the cards, only once something was changed.
    if (dirty) preview?.error?.let { item { SaveNoteLine(it, ok = false, tag = "$tag.error") } }
    item { SettingsFooter(stringResource(R.string.hours_applies), "$tag.applies") }
    item { ScheduleAndClear(d, gate, dirty, onSchedule) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleAndClear(d: HoursDraft, gate: ActionGate?, dirty: Boolean, onSchedule: () -> Unit) {
    FlowRow(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = onSchedule, enabled = d.enabled && gate == ActionGate.Enabled && d.edit.hoursPreview?.error == null, modifier = Modifier.testTag("${d.tag}.schedule")) {
            Text(stringResource(R.string.org_edit_apply_later))
        }
        // Out of the box first: a rate still typed in would otherwise stay in it for a while ([MultiplierBox]).
        val focus = LocalFocusManager.current
        TextButton(onClick = { focus.clearFocus(); d.actions.discard() }, enabled = d.enabled && dirty, modifier = Modifier.testTag("${d.tag}.clear")) {
            Text(stringResource(R.string.hours_clear))
        }
    }
}

@Composable
private fun WeekdayCard(d: HoursDraft) = SettingsCard {
    Block {
        SideBySide(
            { TimeBox(d, stringResource(R.string.org_hours_day_starts), "dayStarts", "standardDayStart") },
            { TimeBox(d, stringResource(R.string.org_hours_day_ends), "dayEnds", "standardDayEnd") },
        )
    }
    CardDivider()
    Block {
        // iOS `weekdayPaidDayLine`: no paid-hours box, the paid day is the rulebook's line.
        Title(stringResource(R.string.hours_paid_day))
        Text(d.edit.hoursPreview?.paidDayLine ?: stringResource(R.string.hours_paid_day_invalid), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("${d.tag}.paidDayLine"))
        Note(stringResource(R.string.hours_paid_day_note))
        d.edit.hoursPreview?.dayRateNote?.let { Note(it, "${d.tag}.dayRateNote") }
    }
    CardDivider()
    val paid = d.flag("breakPaid")
    Block {
        Title(stringResource(R.string.hours_lunch))
        Note(stringResource(if (paid) R.string.hours_lunch_paid_note else R.string.hours_lunch_unpaid_note))
        Choice(listOf(R.string.hours_unpaid, R.string.hours_paid), if (paid) 1 else 0, "${d.tag}.breakPaid", d.enabled) { d.set(JsonPrimitive(it == 1), "breakPaid") }
        LengthBox(d, stringResource(R.string.hours_break_length), "breakMinutes", d.at("unpaidBreakMinutes") as? JsonPrimitive, "unpaidBreakMinutes")
        SideBySide(
            { TimeBox(d, stringResource(R.string.hours_break_starts), "breakStart", "breakWindowStart", lunch = true) },
            { TimeBox(d, stringResource(R.string.hours_break_ends), "breakEnd", "breakWindowEnd", lunch = true) },
        )
    }
    CardDivider()
    Block {
        MultiplierBox(d, stringResource(R.string.hours_overtime), stringResource(R.string.hours_overtime_note, d.text("standardDayStart"), d.text("standardDayEnd")), "overtime", "weekdayOutsideStandardMultiplier")
    }
}

/** iOS `saturdaySection` / `sundaySection`. */
@Composable
private fun WeekendCard(d: HoursDraft, day: String) = SettingsCard {
    val saturday = day == "saturday"
    Block { Note(stringResource(if (saturday) R.string.hours_saturday_intro else R.string.hours_sunday_intro)) }
    val same = !saturday && d.flag(day, "sameAsSaturday")
    if (!saturday) {
        SwitchRow(stringResource(R.string.org_edit_same_as_saturday), same, "${d.tag}.$day.same", d.enabled, stringResource(R.string.hours_same_as_saturday_note)) { d.actions.sundaySameAsSaturday(it) }
    }
    if (same) {
        Block { Note(stringResource(R.string.hours_sunday_as_saturday), "${d.tag}.$day.asSaturday") }
    } else {
        val all = d.flag(day, "allHoursAtMultiplierMode")
        Block { Choice(listOf(R.string.hours_all_hours, R.string.hours_window), if (all) 0 else 1, "${d.tag}.$day.allHours", d.enabled) { d.set(JsonPrimitive(it == 0), day, "allHoursAtMultiplierMode") } }
        if (all) EveryHour(d, day) else Window(d, day)
        CardDivider()
        WeekendLunch(d, day)
    }
    Example(d, day)
}

@Composable
private fun EveryHour(d: HoursDraft, day: String) = Block {
    // iOS reads the stored switch (`settings.breakPaid == false`): a day with none has a paid lunch, as `weekendBreakFor`.
    val unpaid = d.at(day, "breakPaid")?.let { (it as? JsonPrimitive)?.content == "false" } == true
    if (day == "saturday") {
        MultiplierBox(d, stringResource(R.string.hours_every_hour_saturday), null, "$day.allMultiplier", day, "allHoursMultiplier")
        val rate = (HoursGlanceText.week(d.policy, HoursGlance()).saturday as? GlanceLine.EveryHour)?.multiplier.orEmpty()
        Note(stringResource(if (unpaid) R.string.hours_saturday_all_note_unpaid else R.string.hours_saturday_all_note, rate), "${d.tag}.$day.allNote")
    } else {
        MultiplierBox(d, stringResource(R.string.hours_every_hour_sunday), stringResource(if (unpaid) R.string.hours_every_hour_sunday_note_unpaid else R.string.hours_every_hour_sunday_note), "$day.allMultiplier", day, "allHoursMultiplier")
    }
}

/** iOS `saturdayWindowContent`: the window, "Same as Monday–Friday" or "Counts as", the note, and the rate outside it. */
@Composable
private fun ColumnScope.Window(d: HoursDraft, day: String) {
    Block {
        SideBySide(
            { TimeBox(d, stringResource(R.string.hours_window_start), "$day.start", day, "definedWindowStart") },
            { TimeBox(d, stringResource(R.string.hours_window_end), "$day.end", day, "definedWindowEnd") },
        )
    }
    val box = d.edit.hoursPreview?.countsAs?.get(day)
    // No answer for this one box (the whole page's is said at the top).
    if (box == null && d.edit.hoursPreview != null) Block {
        RulesUnavailableRow("${d.tag}.$day.countsAs", modifier = Modifier, style = MaterialTheme.typography.bodySmall, wordsTag = "${d.tag}.$day.countsAs.unanswered")
    }
    box?.let {
        SwitchRow(box.sameAsWeekdayLabel, box.sameAsWeekday, "${d.tag}.$day.sameAsWeekday", d.enabled) { d.actions.weekendSameAsWeekday(day, it) }
        if (!box.sameAsWeekday) CountsAsRow(d, day, box)
    }
    Block {
        d.edit.hoursPreview?.weekend?.get(day)?.dayRateNote?.let { Note(it, "${d.tag}.$day.dayRateNote") }
        MultiplierBox(d, stringResource(R.string.hours_outside), stringResource(R.string.hours_outside_note), "$day.outside", day, "outsideWindowMultiplier")
        WindowBar(d.text(day, "definedWindowStart"), d.text(day, "definedWindowEnd"))
    }
}

/** iOS `stepperRow` + `WorkingHoursStepper`: − and + with the number between; each press is `weekendCountsAsStep`'s. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountsAsRow(d: HoursDraft, day: String, box: WeekendCountsAs) {
    val shown = stringResource(R.string.hours_worded, box.hours)
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(box.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        Row(Modifier.clip(RoundedCornerShape(11.dp)).background(PPInk.Page), verticalAlignment = Alignment.CenterVertically) {
            StepButton("–", "${box.label}: ${stringResource(R.string.hours_less)}", "${d.tag}.$day.countsAs.less", d.enabled) { d.actions.weekendCountsAsStep(day, false) }
            Text(shown, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 52.dp).testTag("${d.tag}.$day.countsAs"))
            StepButton("+", "${box.label}: ${stringResource(R.string.hours_more)}", "${d.tag}.$day.countsAs.more", d.enabled) { d.actions.weekendCountsAsStep(day, true) }
        }
    }
}

@Composable
private fun StepButton(sign: String, spoken: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.width(48.dp).heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = spoken }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(sign, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.clearAndSetSemantics {}) }
}

/** iOS `WorkingHoursTimelineBar`: the window on 06:00 to 18:00. Decoration: the boxes above say the times. */
@Composable
private fun WindowBar(start: String, end: String) {
    val from = HoursGlanceText.clockMinutes(start) ?: return
    val to = HoursGlanceText.clockMinutes(end) ?: return
    val fill = PPInk.Amber
    Canvas(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(PPInk.Line).clearAndSetSemantics {}) {
        fun x(minutes: Int) = (minutes.coerceIn(6 * 60, 18 * 60) - 6 * 60) / (12f * 60f) * size.width
        if (to > from) drawRect(fill, Offset(x(from), 0f), Size(x(to) - x(from), size.height))
    }
}

/** iOS `weekendLunchBreakContent`: what the day does not store shows the weekday lunch, and stays unset until changed. */
@Composable
private fun WeekendLunch(d: HoursDraft, day: String) {
    val lunch = d.edit.hoursPreview?.weekend?.get(day) ?: return
    Block {
        Title(lunch.lunchTitle)
        lunch.lunchDetail?.let { Note(it, "${d.tag}.$day.lunchDetail") }
        Choice(listOf(R.string.hours_paid, R.string.hours_unpaid), if (lunch.paid) 0 else 1, "${d.tag}.$day.breakPaid", d.enabled) { d.set(JsonPrimitive(it == 0), day, "breakPaid") }
        LengthBox(d, stringResource(if (day == "saturday") R.string.hours_saturday_break_length else R.string.hours_sunday_break_length), "$day.breakMinutes", lunch.minutes, day, "breakMinutes")
        SideBySide(
            { TimeBox(d, stringResource(R.string.hours_break_start), "$day.breakStart", day, "breakWindowStart", lunch = true, shown = lunch.start) },
            { TimeBox(d, stringResource(R.string.hours_break_end), "$day.breakEnd", day, "breakWindowEnd", lunch = true, shown = lunch.end) },
        )
    }
}

/** iOS `WorkingHoursWeekendPreview`: the rulebook's summary, then its worked example of the day. */
@Composable
private fun Example(d: HoursDraft, day: String) {
    val summary = (if (day == "saturday") d.edit.hoursPreview?.saturday else d.edit.hoursPreview?.sunday) ?: return
    val accent = if (day == "saturday") PPInk.AmberText else PPInk.RedText
    CardDivider()
    Block {
        Note(summary, "${d.tag}.$day.preview")
        d.edit.hoursPreview?.examples?.get(day)?.let { example ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (day == "saturday") PPInk.AmberTint else PPInk.RedTint).padding(14.dp).testTag("${d.tag}.$day.example"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(if (day == "saturday") R.string.hours_saturday_example else R.string.hours_sunday_example, example.start, example.end),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accent,
                )
                if (example.lines.isEmpty()) example.line?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink) }
                else example.lines.forEach { ExampleLine(it, accent) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExampleLine(line: WeekendExample.Line, accent: Color) {
    FlowRow(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(line.label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (line.total) FontWeight.SemiBold else FontWeight.Normal, color = if (line.total) accent else PPInk.Ink2, modifier = Modifier.padding(end = 8.dp))
        Text(line.value, style = MaterialTheme.typography.bodyMedium, fontWeight = if (line.total) FontWeight.Black else FontWeight.Bold, color = if (line.total) accent else PPInk.Ink)
    }
}

// MARK: The boxes

@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.spokenAsHeading())

@Composable
private fun Note(text: String, tag: String? = null) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)

/** Two boxes side by side (iOS `HStack`), under each other when the text is too large for both. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SideBySide(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    val least = if (LocalDensity.current.fontScale > 1.3f) 220.dp else 110.dp
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.widthIn(min = least).weight(1f)) { first() }
        Box(Modifier.widthIn(min = least).weight(1f)) { second() }
    }
}

/** iOS `WorkingHoursSegmentedPicker` with two choices; [tag]`.0` and `.1` in the order given. */
@Composable
private fun Choice(titles: List<Int>, selected: Int, tag: String, enabled: Boolean, onPick: (Int) -> Unit) {
    PPSegmentedControl(titles.indices.map { PPSegment("$tag.$it", enabled) }, selected, { if (it != selected) onPick(it) }, Modifier.fillMaxWidth().testTag(tag)) { index, on ->
        Text(stringResource(titles[index]), style = MaterialTheme.typography.bodySmall, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = PPInk.Ink, textAlign = TextAlign.Center)
    }
}

/** iOS `WorkingHoursTimeField`: a list of the times on the rulebook's step; a stored time off it stays as "07:45 (saved)". */
@Composable
private fun TimeBox(d: HoursDraft, label: String, tag: String, vararg path: String, lunch: Boolean = false, shown: String = d.text(*path)) {
    val times = d.choices?.let { if (lunch) it.breakTimes else it.dayTimes }.orEmpty()
    HoursPickBox(label, shown, shown, times.map { it to it }, d.offStep(*path), "${d.tag}.$tag", d.enabled) { d.set(JsonPrimitive(it), *path) }
}

/** iOS `breakLengthRow`. */
@Composable
private fun LengthBox(d: HoursDraft, label: String, tag: String, minutes: JsonPrimitive?, vararg path: String) {
    val value = minutes?.content.orEmpty()
    val choices = d.choices?.breakMinutes.orEmpty().map { it.toString() to stringResource(R.string.hours_minutes, it.toString()) }
    HoursPickBox(label, value, if (value.isEmpty()) "" else stringResource(R.string.hours_minutes, value), choices, d.offStep(*path), "${d.tag}.$tag", d.enabled) { picked ->
        picked.toIntOrNull()?.let { d.set(JsonPrimitive(it), *path) }
    }
}

/**
 * iOS `WorkingHoursMultiplierField`: typed, with an x after it. The text is kept as typed; the policy gets a number when it
 * is one, else the text, which `validatePayrollTimePolicy` refuses. A rate somebody else saved comes in once the box is left or
 * nothing is typed for a while, never between two keys ([rememberFollowingText]).
 */
@Composable
private fun MultiplierBox(d: HoursDraft, title: String, note: String?, tag: String, vararg path: String) {
    val value = d.at(*path)
    val stored = (value as? JsonPrimitive)?.content.orEmpty()
    var typed by remember { mutableStateOf(stored) }
    val box = rememberFollowingText(if (typedNumber(typed) == value) typed else stored, d.enabled)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Title(title)
            note?.let { Note(it) }
        }
        OutlinedTextField(
            value = box.text,
            onValueChange = { typed = it; box.type(it); d.set(typedNumber(it), *path) },
            enabled = d.enabled,
            singleLine = true,
            suffix = { Text("x", color = PPInk.Ink2) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
            modifier = Modifier.width(104.dp).onFocusChanged { box.focused(it.isFocused) }.spokenField(title, box.text).testTag("${d.tag}.$tag"),
        )
    }
}

// MARK: Schedule

/** iOS `scheduleChangeSheet`: "Effective from" on a calendar from the first day a change may start, then Schedule. */
@Composable
internal fun ScheduleHoursDialog(edit: OrgEditState, actions: OrgEditActions, tag: String, onDismiss: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hours_schedule_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val label = stringResource(R.string.hours_schedule_from)
                // The box is the button: [TwoSides] is only as tall as its words.
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { picking = true }
                        .semantics(mergeDescendants = true) {}.testTag("$tag.scheduleDate"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    TwoSides(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        title = { Text(label, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink) },
                    ) {
                        Text(if (edit.hoursFrom.isBlank()) "—" else dayLabel(edit.hoursFrom), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(PPInk.Blue))
                    }
                }
                Text(stringResource(R.string.hours_schedule_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onDismiss(); actions.scheduleHours() },
                enabled = edit.gates[OrgSettingsSave.Hours] == ActionGate.Enabled && edit.saving == null && edit.hoursFrom.isNotBlank() && edit.hoursPreview?.error == null,
                modifier = Modifier.testTag("$tag.scheduleConfirm"),
            ) { Text(stringResource(R.string.org_edit_schedule)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.org_edit_cancel)) } },
    )
    if (picking) {
        OrganizationDayPickerDialog(
            initialKey = edit.hoursFrom.ifBlank { null },
            okText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.org_edit_cancel),
            onDismiss = { picking = false },
            onPicked = { actions.hoursFrom(it); picking = false },
            firstKey = edit.firstScheduleDay,
            okTag = "$tag.scheduleDate.ok",
            tag = "$tag.scheduleDate.calendar",
        )
    }
}
