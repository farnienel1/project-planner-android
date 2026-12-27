package us.projectplanner.android.ui.deadlines

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SportsScore
import androidx.compose.material3.IconButton
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.rulebook.DeadlineDependants
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.CardLook
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.OnNavyCircleButton
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StartTitleStyle
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.cardRows
import us.projectplanner.android.ui.components.namedAlertTitle
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.dates.OrganizationDayPicker
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.files.StopWaitingButton
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.site.HS

// New / Edit deadline and Reschedule (parity A43): iOS `DLEditDeadlineScreen` and `DLRescheduleSheet`, each a page over the
// deadlines. The refusals and the reasons are the rulebook's words; the rest the iPhone's.

/** What Save waits for, in words; null when it can be saved. */
@Composable
private fun DeadlineSave.words(): String = when (this) {
    is DeadlineSave.Refused -> message
    is DeadlineSave.OnlineOnly -> message
    DeadlineSave.NotAllowed -> stringResource(R.string.deadline_not_allowed)
    is DeadlineSave.Failed -> stringResource(R.string.deadline_not_saved)
    is DeadlineSave.Unconfirmed -> stringResource(if (newer == null && !deleted) R.string.deadline_not_confirmed else R.string.server_wait_not_confirmed)
    else -> stringResource(R.string.engine_failed)
}

/** The page with its button held at the foot (iOS `HSBottomBar`), above the keyboard. */
@Composable
private fun DeadlinePage(title: String, subtitle: String, tag: String, onClose: () -> Unit, bar: @Composable ColumnScope.() -> Unit, body: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(PPInk.Page).imePadding()) {
        Box(Modifier.weight(1f)) {
            PPPage(
                title = title, tag = tag, onBack = null, subtitle = subtitle.takeIf { it.isNotBlank() }, startTitle = StartTitleStyle.Bar,
                leading = { OnNavyCircleButton(36.dp, "$tag.close", onClose, stringResource(R.string.deadline_form_close), Icons.Rounded.Close) },
                body = body,
            )
        }
        DeadlineBottomBar(content = bar)
    }
}

/** The bar at the foot of a deadline page. */
@Composable
internal fun DeadlineBottomBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(PPInk.Card)) {
        Box(Modifier.fillMaxWidth().background(PPInk.Line).padding(top = 1.dp))
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun ColumnScope.SaveButton(text: String, hold: DeadlineSave?, overtaken: DeadlineSave?, busy: Boolean, tag: String, onRefresh: (() -> Unit)?, onClick: () -> Unit, waits: Boolean = false) {
    val stop = overtaken ?: hold
    stop?.let { ReasonOrRetry(it.words(), "$tag.hold", Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center)) }
    // Somebody else saved it since: Reschedule opens again on what is stored now; the form asks again how to keep what was typed.
    if (overtaken != null && onRefresh != null) TextButton(onClick = onRefresh, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("$tag.refresh")) { Text(stringResource(R.string.home_refresh), fontWeight = FontWeight.SemiBold) }
    Button(onClick = onClick, enabled = stop == null && !busy && !waits, shape = CircleShape, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Text(if (busy) stringResource(R.string.deadline_form_saving) else text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

// MARK: - New / Edit

private enum class PickingDay { Start, Due }

@Composable
internal fun DeadlineFormContent(
    ui: DeadlineFormUi, onClose: () -> Unit, onChange: (DeadlineFormFields) -> Unit, onStart: (Boolean) -> Unit, onRefresh: () -> Unit, onSave: () -> Unit,
    /** Null: a file, or a site audit, can't be attached here. */
    onFile: (() -> Unit)? = null, onAudit: (() -> Unit)? = null,
    /** The file is on its way: Save waits for it. */
    fileComing: Boolean = false,
    /** "Stop waiting" for it. */
    onStopWaiting: () -> Unit = {},
    /** "No due date" tapped, and "Clear due date" ([DeadlineFormUi.mayClearDue]). */
    onAddDue: () -> Unit = {}, onClearDue: () -> Unit = {},
) {
    val f = ui.fields
    var picking by rememberSaveable { mutableStateOf<PickingDay?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    DeadlinePage(
        title = stringResource(if (ui.opened == null) R.string.deadline_form_new else R.string.deadline_form_edit),
        subtitle = ui.job.name, tag = "deadlineForm", onClose = onClose,
        bar = {
            // Deleted by somebody else: the rulebook's words, and nothing to ask again.
            val overtaken = ui.overtaken?.let { if (ui.said == null) it else DeadlineSave.Refused(ui.said, deleted = true) }
            SaveButton(stringResource(if (ui.opened == null) R.string.deadline_form_add else R.string.deadline_form_save), ui.hold, overtaken, ui.busy, "deadlineForm.save", onRefresh.takeIf { ui.said == null }, onSave, waits = fileComing)
        },
    ) {
        // What was typed was kept over somebody else's change: what to check before saving again, still there once the alert is closed.
        if (ui.said != null && ui.overtaken == null) item {
            PPCard(radius = 20.dp, modifier = Modifier.padding(top = 12.dp)) {
                Text(ui.said, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.RedText, modifier = Modifier.padding(16.dp).spokenWhenItAppears().testTag("deadlineForm.said"))
            }
        }
        item { GroupTitle(stringResource(R.string.deadline_form_what)) }
        item {
            PPCard {
                Field(f.title, stringResource(R.string.deadline_form_title_hint), "deadlineForm.name", strong = true) { onChange(f.copy(title = it)) }
                Box(Modifier.padding(end = 16.dp)) { RowDivider(start = 16.dp) }
                Field(f.detail, stringResource(R.string.deadline_form_detail_hint), "deadlineForm.detail", lines = 2) { onChange(f.copy(detail = it)) }
            }
        }
        item { GroupTitle(stringResource(R.string.deadline_form_where)) }
        item {
            // iOS `whereSection`: one line that slides sideways, from edge to edge.
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).testTag("deadlineForm.floors"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickChip(stringResource(R.string.deadline_form_custom), f.customFloor, "deadlineForm.floor.custom") { onChange(f.copy(customFloor = !f.customFloor)) }
                DEADLINE_FLOORS.forEach { floor ->
                    PickChip(floor, floor in f.floors, "deadlineForm.floor.$floor") { onChange(f.copy(floors = if (floor in f.floors) f.floors - floor else f.floors + floor)) }
                }
            }
        }
        if (f.customFloor) item {
            PPCard { Field(f.customFloors, stringResource(R.string.deadline_form_custom_hint), "deadlineForm.customFloors", strong = true) { onChange(f.copy(customFloors = it)) } }
        }
        item { GroupTitle(stringResource(R.string.deadline_form_when)) }
        item {
            PPCard {
                ToggleLine(RowTile(Icons.Rounded.PlayCircle, HS.Blue, HS.BlueBg), stringResource(R.string.deadline_form_has_start), stringResource(R.string.deadline_form_has_start_why), f.hasStart, "deadlineForm.hasStart", onStart)
                if (f.hasStart) {
                    RowDivider(start = 62.dp)
                    DayLine(RowTile(Icons.Rounded.CalendarToday, HS.Blue, HS.BlueBg), stringResource(R.string.deadline_form_starts), ui.startText, "deadlineForm.start") { picking = PickingDay.Start }
                }
                RowDivider(start = 62.dp)
                val due = RowTile(Icons.Rounded.SportsScore, PPInk.Blue, PPInk.BlueTint)
                if (f.dueDayKey == null) FieldLine(due, stringResource(R.string.deadline_form_due), stringResource(R.string.deadline_form_no_due), "deadlineForm.due", chosen = false, spokenClick = stringResource(R.string.deadline_form_add_due), onClick = onAddDue)
                else FieldLine(due, stringResource(R.string.deadline_form_due), ui.dueText.ifEmpty { stringResource(R.string.deadline_form_choose_day) }, "deadlineForm.due", chosen = ui.dueText.isNotEmpty(), end = { if (ui.mayClearDue) ClearDue(onClearDue) }) { picking = PickingDay.Due }
            }
        }
        // iOS `whoSection`: the people on this job, then everybody else with their search.
        val (live, extra) = ui.people.partition { it.isLive }
        item { WhoTitle(ui.allLive.takeIf { live.isNotEmpty() }) { onChange(ui.liveTapped()) } }
        if (ui.people.isEmpty()) item {
            PPCard { Text(stringResource(R.string.deadline_form_no_people), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(16.dp).testTag("deadlineForm.noPeople")) }
        }
        // With a key, as every row under the people: more or fewer of them must not move the keyboard's box, nor the page.
        if (live.isNotEmpty()) {
            item(key = "livePeople") { PeopleTitle(stringResource(R.string.deadline_form_live_people), "deadlineForm.livePeople.title") }
            peopleRows(live, f, "deadlineForm.livePeople", onChange)
        }
        if (extra.isNotEmpty()) {
            item(key = "people") {
                Column {
                    PeopleTitle(stringResource(R.string.deadline_form_extra_people), "deadlineForm.people.title")
                    SearchField(search, stringResource(R.string.deadline_form_search_people), "deadlineForm.searchPeople", searchKey = true) { search = it }
                }
            }
            peopleRows(extra.filter { it.name.contains(search.trim(), ignoreCase = true) || it.line.contains(search.trim(), ignoreCase = true) }, f, "deadlineForm.people", onChange)
        }
        item(key = "trade") { PPCard { TradeLine(f.trade.orEmpty(), ui.trades) { onChange(f.copy(trade = it)) } } }
        if (onFile != null || onAudit != null) {
            item(key = "attach.title") { GroupTitle(stringResource(R.string.deadline_form_attach)) }
            item(key = "attach") {
                PPCard {
                    onFile?.let { FieldLine(RowTile(Icons.Rounded.AttachFile, HS.Blue, HS.BlueBg), stringResource(R.string.deadline_file), if (fileComing) stringResource(R.string.site_audit_preparing) else ui.fileName ?: stringResource(R.string.deadline_form_no_file), "deadlineForm.file", enabled = !ui.busy, onClick = it) }
                    if (onFile != null && fileComing) Box(Modifier.padding(start = 50.dp)) { StopWaitingButton("deadlineForm.file", onStopWaiting) }
                    if (onFile != null && onAudit != null) RowDivider(start = 62.dp)
                    onAudit?.let { FieldLine(RowTile(Icons.AutoMirrored.Rounded.Assignment, PPInk.Blue, PPInk.BlueTint), stringResource(R.string.deadline_site_audit), ui.siteAudit?.let { it.title.ifBlank { stringResource(R.string.deadline_form_kept_audit) } } ?: stringResource(R.string.deadline_form_no_audit), "deadlineForm.audit", enabled = !ui.busy, onClick = it) }
                }
            }
        }
        item(key = "flags.title") { GroupTitle(stringResource(R.string.deadline_form_flags)) }
        item(key = "flags") {
            PPCard {
                ToggleLine(RowTile(Icons.Rounded.Flag, PPInk.Red, PPInk.RedTint), stringResource(R.string.deadline_form_critical), stringResource(R.string.deadline_form_critical_why), f.critical, "deadlineForm.critical") { onChange(f.copy(critical = it)) }
                RowDivider(start = 62.dp)
                ToggleLine(RowTile(Icons.Rounded.Notifications, HS.Amber, HS.AmberBg), stringResource(R.string.deadline_form_remind), stringResource(R.string.deadline_form_remind_why), f.reminder, "deadlineForm.reminder") { onChange(f.copy(reminder = it)) }
            }
        }
    }
    picking?.let { day ->
        DayPicker(if (day == PickingDay.Start) f.startDayKey else f.dueDayKey, "deadlineForm.day", onDismiss = { picking = null }) {
            picking = null
            onChange(if (day == PickingDay.Start) f.copy(startDayKey = it) else f.copy(dueDayKey = it))
        }
    }
}

/** "Who", and "Select all live users", or "Clear live" once they are [allLive] ticked (DLScreens.swift:1133). Null: nobody is on this job. */
@Composable
private fun WhoTitle(allLive: Boolean?, onLive: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    GroupTitle(stringResource(R.string.deadline_form_who), Modifier.weight(1f))
    if (allLive != null) {
        Text(
            stringResource(if (allLive) R.string.deadline_form_clear_live else R.string.deadline_form_select_live),
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(PPInk.Blue), textAlign = TextAlign.End,
            modifier = Modifier.padding(start = 8.dp, end = 12.dp, top = 8.dp).clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onLive)
                .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 14.dp).testTag("deadlineForm.live"),
        )
    }
}

/** The line over each of the two groups of people. */
@Composable
private fun PeopleTitle(text: String, tag: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp).testTag(tag))

/** [people] on a card, each row drawn as it comes into sight. */
private fun LazyListScope.peopleRows(people: List<DeadlinePerson>, fields: DeadlineFormFields, tag: String, onChange: (DeadlineFormFields) -> Unit) =
    cardRows(people, tag, { it.id }, CardLook(radius = 20.dp), tag, { RowDivider(start = 58.dp) }) { _, person ->
        val on = person.id in fields.people
        PersonLine(person, on) { onChange(fields.copy(people = if (on) fields.people - person.id else fields.people + person.id)) }
    }

/** Somebody the deadline can be for, ticked when it is. */
@Composable
private fun PersonLine(person: DeadlinePerson, on: Boolean, onToggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { onToggle() }
        .padding(horizontal = 14.dp, vertical = 12.dp).testTag("deadlineForm.person.${person.id}"),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (on) IconTile(Icons.Rounded.CheckCircle, PPInk.Blue, PPInk.BlueTint, size = 32.dp) else IconTile(Icons.Rounded.RadioButtonUnchecked, PPInk.Ink3, PPInk.SlateTint, size = 32.dp)
    Spacer(Modifier.width(12.dp))
    Column {
        Text(person.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        if (person.line.isNotEmpty()) Text(person.line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

@Composable
private fun DayPicker(key: String?, tag: String, onDismiss: () -> Unit, onPicked: (String) -> Unit) = OrganizationDayPickerDialog(
    initialKey = key, okText = stringResource(R.string.deadline_form_ok), cancelText = stringResource(R.string.deadline_form_cancel),
    onDismiss = onDismiss, onPicked = onPicked, okTag = "$tag.ok", cancelTag = "$tag.cancel", tag = "$tag.picker",
)

/** The coloured square before a row's words (iOS `HSIconTile`, 36): the glyph in [tint] on a pale square of its colour. */
private class RowTile(val icon: ImageVector, val tint: Color, val background: Color)

@Composable
private fun RowTile.Draw(tag: String) {
    Box(Modifier.testTag("$tag.icon")) { IconTile(icon, tint, background, size = 36.dp) }
    Spacer(Modifier.width(12.dp))
}

@Composable
private fun DayLine(tile: RowTile, label: String, day: String, tag: String, onClick: () -> Unit) =
    FieldLine(tile, label, day.ifEmpty { stringResource(R.string.deadline_form_choose_day) }, tag, chosen = day.isNotEmpty(), onClick = onClick)

/** A label over what is chosen, tapped to change it (iOS `DLFieldRow`): the days, "File" and "Site audit". */
@Composable
private fun FieldLine(
    tile: RowTile, label: String, value: String, tag: String, enabled: Boolean = true, chosen: Boolean = true, spokenClick: String? = null, end: @Composable () -> Unit = {}, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClickLabel = spokenClick, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        tile.Draw(tag)
        Column(Modifier.weight(1f)) {
            RowLabel(label)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (chosen) PPInk.Ink else PPInk.Ink2, modifier = Modifier.testTag("$tag.value"))
        }
        end()
    }
}

/** iOS "Clear due date": the x beside a day put in on a deadline stored without one. */
@Composable
private fun ClearDue(onClick: () -> Unit) = IconButton(onClick = onClick, modifier = Modifier.testTag("deadlineForm.due.clear")) {
    Icon(Icons.Rounded.Cancel, stringResource(R.string.deadline_form_clear_due), tint = PPInk.Ink2, modifier = Modifier.size(20.dp))
}

/** The small label over a row's value, in capitals (iOS `DLFieldRow`). */
@Composable
private fun RowLabel(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp), fontWeight = FontWeight.Bold, color = PPInk.Ink2)

/** iOS `DLToggleRow`: the switch is the tile's colour while it is on. */
@Composable
private fun ToggleLine(tile: RowTile, title: String, why: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        tile.Draw(tag)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(why, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(8.dp))
        PPSwitch(checked = on, onCheckedChange = null, onColour = tile.tint)
    }
}

@Composable
private fun TradeLine(trade: String, trades: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }.padding(horizontal = 14.dp, vertical = 11.dp).testTag("deadlineForm.trade"), verticalAlignment = Alignment.CenterVertically) {
            RowTile(Icons.Rounded.Handyman, HS.Blue, HS.BlueBg).Draw("deadlineForm.trade")
            Column(Modifier.weight(1f)) {
                RowLabel(stringResource(R.string.deadline_form_trade))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(trade, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f, fill = false).testTag("deadlineForm.trade.value"))
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(16.dp))
                }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            trades.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = { open = false; onPick(name) },
                    trailingIcon = { if (name == trade) Icon(Icons.Rounded.Check, contentDescription = null) },
                    modifier = Modifier.testTag("deadlineForm.trade.$name"),
                )
            }
        }
    }
}

/** iOS `TextField` straight on the card: no box of its own, and a sentence starts with a capital. [strong]: the title and the typed floors, semibold. [lines] or more: it grows to 5. */
@Composable
private fun Field(value: String, hint: String, tag: String, lines: Int = 1, strong: Boolean = false, onChange: (String) -> Unit) {
    val style = if (strong) MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold) else MaterialTheme.typography.bodyMedium
    TextField(
        value = value, onValueChange = onChange, textStyle = style, placeholder = { Text(hint, style = style, color = PPInk.Ink2) },
        singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 5,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            focusedTextColor = PPInk.Ink, unfocusedTextColor = PPInk.Ink,
        ),
        modifier = Modifier.fillMaxWidth().spokenHint(hint, value).testTag(tag),
    )
}

/** A chip to pick (iOS `locationChip`, the reason chips). */
@Composable
internal fun PickChip(text: String, on: Boolean, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    val style = MaterialTheme.typography.labelLarge
    Text(
        text, style = style, autoSize = WholeWordsAutoSize(style.fontSize, minScale = 0.8f, lines = 2), fontWeight = FontWeight.SemiBold,
        color = if (on) Color.White else PPInk.Ink2,
        modifier = Modifier.clip(CircleShape).background(if (on) PPInk.BrandFill else PPInk.Card).border(0.5.dp, if (on) PPInk.BrandFill else PPInk.Line, CircleShape)
            .toggleable(on, enabled = enabled, role = Role.Checkbox) { onClick() }.padding(horizontal = 14.dp, vertical = 9.dp).testTag(tag),
    )
}

// MARK: - Reschedule

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeadlineRescheduleContent(ui: DeadlineRescheduleUi, onClose: () -> Unit, onDay: (String) -> Unit, onReason: (String) -> Unit, onNote: (String) -> Unit, onRefresh: () -> Unit, onConfirm: () -> Unit) {
    val moving = if (ui.movedNote.isEmpty()) PPInk.Ink else if (ui.later) PPInk.RedText else PPInk.GreenText
    DeadlinePage(
        title = stringResource(R.string.deadline_reschedule), subtitle = ui.title, tag = "deadlineMove", onClose = onClose,
        bar = { SaveButton(stringResource(R.string.deadline_move_confirm), ui.hold, ui.overtaken, ui.busy, "deadlineMove.confirm", onRefresh, onConfirm) },
    ) {
        item {
            PPCard(radius = 20.dp, modifier = Modifier.padding(top = 12.dp), tag = "deadlineMove.day") {
                FlowRow(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    DayBlock(stringResource(R.string.deadline_move_currently), ui.currentText, ui.currentWeek, PPInk.Ink2, "deadlineMove.from")
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
                    DayBlock(stringResource(R.string.deadline_move_to), ui.dayText.ifEmpty { stringResource(R.string.deadline_form_choose_day) }, ui.dayWeek, moving, "deadlineMove.to")
                }
            }
        }
        if (ui.movedNote.isNotEmpty()) item {
            Text(ui.movedNote, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = moving, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("deadlineMove.note"))
        }
        // iOS's `DatePicker(.graphical)`: the calendar is on the page, and a day tapped is the day it moves to.
        item { PPCard(radius = 20.dp) { OrganizationDayPicker(ui.dayKey, onPick = onDay, modifier = Modifier.padding(8.dp), tag = "deadlineMove.calendar") } }
        if (ui.later && ui.dependants.rows.isNotEmpty()) item { WaitingWarning(ui.dependants) }
        item { GroupTitle(stringResource(R.string.deadline_move_reason)) }
        item {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.reasons.forEach { reason -> PickChip(reason, reason == ui.reason, "deadlineMove.reason.$reason") { onReason(reason) } }
            }
        }
        item {
            PPCard(radius = 20.dp, modifier = Modifier.padding(top = 8.dp)) {
                Field(ui.note, stringResource(if (ui.noteRequired) R.string.deadline_move_note else R.string.deadline_move_detail), "deadlineMove.detail", lines = 2, onChange = onNote)
            }
        }
    }
}

/** iOS `impactWarning` (DLScreens.swift:860): what waits on this deadline, while the new day is later. The rulebook's words. */
@Composable
private fun WaitingWarning(waiting: DeadlineDependants) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.VioletTint).padding(12.dp).testTag("deadlineMove.waiting"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AccountTree, contentDescription = null, tint = PPInk.VioletText, modifier = Modifier.size(16.dp))
            Text(waiting.heading, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
        }
        waiting.rows.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink) }
        Text(waiting.note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

@Composable
private fun DayBlock(label: String, day: String, week: String, colour: Color, tag: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
        Text(day, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = colour, modifier = Modifier.testTag(tag))
        if (week.isNotEmpty()) Text(stringResource(R.string.deadline_move_week, week), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.week"))
    }
}

// MARK: - What went wrong

/**
 * iOS alert "Deadlines", with the deadline's name when its form has closed. Without a rulebook answer: "Couldn't load the
 * rules — try again", which tries again while there is something to repeat.
 */
@Composable
internal fun DeadlineAlertDialog(alert: DeadlineAlert, onDismiss: () -> Unit, onRetry: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val message = deadlineAlertText(alert)
    val retry = (alert as? DeadlineAlert.RulesUnavailable)?.retry != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(namedAlertTitle(stringResource(R.string.deadline_alert_title), (alert as? DeadlineAlert.Late)?.deadline)) },
        text = { Text(message, modifier = Modifier.testTag("deadline.alert.message")) },
        confirmButton = {
            if (retry) TextButton(onClick = onRetry, modifier = Modifier.testTag("deadline.alert.retry")) { Text(stringResource(R.string.try_again)) }
            else TextButton(onClick = onDismiss, modifier = Modifier.testTag("deadline.alert.ok")) { Text(stringResource(R.string.deadline_form_ok)) }
        },
        dismissButton = if (retry) ({ TextButton(onClick = onDismiss) { Text(stringResource(R.string.deadline_form_cancel)) } }) else null,
    )
}

@Composable
private fun deadlineAlertText(alert: DeadlineAlert): String = when (alert) {
    is DeadlineAlert.Words -> alert.message
    DeadlineAlert.NotAllowed -> stringResource(R.string.deadline_not_allowed)
    DeadlineAlert.NotSaved -> stringResource(R.string.deadline_not_saved)
    DeadlineAlert.FileNotAttached -> stringResource(R.string.deadline_file_not_attached)
    DeadlineAlert.NotConfirmed -> stringResource(R.string.deadline_not_confirmed)
    DeadlineAlert.Overtaken -> stringResource(R.string.server_wait_not_confirmed)
    is DeadlineAlert.RulesUnavailable -> stringResource(R.string.engine_failed)
    is DeadlineAlert.Late -> deadlineAlertText(alert.why)
}
