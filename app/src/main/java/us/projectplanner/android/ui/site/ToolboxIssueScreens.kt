package us.projectplanner.android.ui.site

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.runtime.key
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsScheduledTalks
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ToolboxIssueOutcome
import us.projectplanner.android.data.ToolboxIssuer
import us.projectplanner.android.rulebook.ToolboxPeopleGroup
import us.projectplanner.android.rulebook.ToolboxPerson
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.rulebook.ToolboxTalkRowFacts
import us.projectplanner.android.rulebook.ToolboxTalkPicker
import us.projectplanner.android.rulebook.ToolboxScheduleChoice
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.CardLook
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.components.cardRows
import us.projectplanner.android.ui.components.clearOfTheSides
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.standingItem
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.offline.onlineOnlyReason
import us.projectplanner.android.ui.theme.PPSystem
import java.util.Locale

/*
 * Issuing or scheduling a toolbox talk, sending one to more people, and the talks still scheduled (parity A54). iOS:
 * `ProjectHealthSafetyView.swift` `HSIssueTalkSheet` (:1980), `HSAddRecipientsSheet` (:2662) and `HSScheduledTalksView`
 * (:2469). The order of the page is the iPhone's; the titles, the people list's words, the chips and the buttons that
 * send are the rulebook's (`TOOLBOX_ISSUE_COPY`, `toolboxTalkPicker`, `toolboxTalkRecipientChoices`,
 * `toolboxScheduleTime`). Unlike the iPhone's sheet a talk can be scheduled here, as on web.
 */

/** What the pages can do ([ToolboxIssueController]). */
internal interface ToolboxIssueActions {
    fun edit(change: (ToolboxIssueForm) -> ToolboxIssueForm)
    fun togglePerson(userId: String)
    fun setPeople(userIds: List<String>, on: Boolean)
    fun send()
    fun close()
}

/** The open form as a full-screen page over Health & Safety. */
@Composable
internal fun ToolboxIssueDialog(form: ToolboxIssueForm, page: PageState<ToolboxIssuePage>, sending: Boolean, actions: ToolboxIssueActions) {
    WholePageDialog(onDismissRequest = actions::close) {
        ToolboxIssueContent(form, page, sending, actions)
    }
}

/**
 * "Issue toolbox talk" / "Schedule toolbox talk", "Send to further operatives" when [ToolboxIssueForm.adding] is set, or
 * "Send RAMS for signatures" when [ToolboxIssueForm.signing] is (the RAMS and who must sign it, nothing else): the talk
 * (with the library behind "View Library"), when it goes out, who gets it, the people chosen, and the button.
 */
@Composable
internal fun ToolboxIssueContent(form: ToolboxIssueForm, page: PageState<ToolboxIssuePage>, sending: Boolean, actions: ToolboxIssueActions) {
    // Under its talk's id, as the two in [WhenCard]: never open over the next new talk after Android ended the app (known issue #1543).
    var picking by key(form.issueId) { rememberSaveable { mutableStateOf(false) } }
    if (picking) {
        BackHandler { picking = false }
        ToolboxLibraryContent(form, page, actions, onClose = { picking = false }, onPick = { talk -> actions.edit { it.copy(talk = talk) }; picking = false })
    }
    // iOS opens the library inside the form, which stays where it was scrolled to.
    PageUnderSheet(covered = picking) { ToolboxIssueFormPage(form, page, sending, actions, onLibrary = { picking = true }) }
}

@Composable
private fun ToolboxIssueFormPage(form: ToolboxIssueForm, page: PageState<ToolboxIssuePage>, sending: Boolean, actions: ToolboxIssueActions, onLibrary: () -> Unit) {
    val ready = (page as? PageState.Ready)?.value
    val signing = form.signing
    val title = when {
        signing != null -> signing.copy.heading
        ready == null -> stringResource(if (form.adding != null) R.string.tbi_send_further else R.string.tbi_quick_issue)
        form.adding != null -> ready.copy.addTitle
        form.scheduled -> ready.copy.scheduleTitle
        else -> ready.copy.issueTitle
    }
    // With the phone's text well above standard the button scrolls with the page, so it never covers half a small phone.
    val pinned = LocalDensity.current.fontScale <= 1.3f
    val offline = onlineOnlyReason(ToolboxIssuer.ACTION)
    Column(Modifier.fillMaxSize().background(PPInk.Page).imePadding()) {
        Box(Modifier.weight(1f)) {
            PPPage(title = title, tag = "toolboxIssue", onBack = actions::close, inlineTitle = true, plainBar = true) {
                stateItems(page, "toolboxIssue") { p ->
                    // Where the button scrolls with the page, why it is off is said here too, before anything is picked. It comes and
                    // goes with the signal, in a row that is always there: one more row above the search takes the keyboard from it.
                    if (!pinned) standingItem { offline?.let { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "toolboxIssue.offlineTop") } } }
                    if (signing != null) {
                        item { TalkCard(signing.rams.title, stringResource(R.string.hs_rams_meta, signing.rams.trade, signing.rams.version), "toolboxIssue.rams") }
                        item { SheetNote(signing.copy.intro, "toolboxIssue.intro") }
                        p.people.bookedText?.let { text -> item { SheetNote(text, "toolboxIssue.booked") } }
                    } else if (form.adding != null) {
                        item { CapsTitle(stringResource(R.string.tbi_selected_talk)) }
                        item { TalkCard(form.adding.title, null, "toolboxIssue.talk") }
                    } else {
                        item { CapsTitle(stringResource(R.string.tbi_selected_talk)) }
                        item {
                            form.talk?.let { TalkCard(it.title, it.detailText, "toolboxIssue.talk") }
                                ?: TalkCard(null, stringResource(R.string.tbi_no_talk), "toolboxIssue.noTalk")
                        }
                        item { LinkButton(stringResource(R.string.tbi_view_library), "toolboxIssue.viewLibrary", onClick = onLibrary) }
                        item { CapsTitle(stringResource(R.string.tbi_when)) }
                        item { WhenCard(form, p, actions) }
                    }
                    item { CapsTitle(if (form.adding != null) p.copy.addHeading else stringResource(R.string.tbi_recipients)) }
                    recipients(form, p, actions)
                    if (form.newTalk) item { IssuerCard(p.copy.signAsIssuer, form.includeIssuer) { on -> actions.edit { it.copy(includeIssuer = on) } } }
                    if (p.chosen.isNotEmpty()) {
                        item { CapsTitle(stringResource(R.string.tbi_chosen)) }
                        item { ChosenCard(p.chosen, actions::togglePerson) }
                    }
                    if (!pinned) item { SendFooter(form, p, sending, held = offline, actions::send) }
                }
            }
        }
        if (pinned && ready != null) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
            SendFooter(form, ready, sending, held = offline, actions::send, Modifier.background(PPInk.Card).clearOfTheSides().navigationBarsPadding())
        }
    }
}

/** iOS's section labels on the sheet: small, semibold, capitals. */
@Composable
private fun CapsTitle(text: String) {
    Text(
        text.uppercase(Locale.UK),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = PPInk.Ink2,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 6.dp).spokenAsHeading(),
    )
}

/** A sentence of the rulebook's over the people of a RAMS. */
@Composable
private fun SheetNote(text: String, tag: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag(tag))

/** The chosen talk (iOS "Selected toolbox talk"), or the line asking for one. */
@Composable
private fun TalkCard(title: String?, detail: String?, tag: String) {
    PPCard(radius = HS.CardRadius, tag = tag) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink) }
            detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2) }
        }
    }
}

@Composable
private fun LinkButton(text: String, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = PPInk.textFor(HS.Blue),
        modifier = modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 12.dp).testTag(tag),
    )
}

/** One choice of a row of chips; the chosen one is filled. */
@Composable
internal fun PickChip(text: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = if (chosen) Color.White else PPInk.Ink,
        modifier = Modifier.clip(CircleShape).background(if (chosen) HS.TealButton else PPInk.Card)
            .then(if (chosen) Modifier else Modifier.border(0.5.dp, PPSystem.Separator, CircleShape))
            .clickable(role = Role.Tab, onClick = onClick).semantics { selected = chosen }
            .padding(horizontal = 15.dp, vertical = 10.dp).testTag(tag),
    )
}

/** The rulebook's chips in one row that scrolls sideways, as iOS's. The first is chosen until another is. */
@Composable
private fun ChipRow(chips: List<String>, chosen: String?, tag: String, onPick: (String?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEachIndexed { index, chip ->
            val on = if (chosen == null) index == 0 else chip == chosen
            PickChip(chip, on, "$tag.$chip", onClick = hsSelect { onPick(chip.takeIf { index != 0 }) })
        }
    }
}

// MARK: - When

/** "Issue now" or "Schedule talk", then the day and time on the organisation's clock and when that is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WhenCard(form: ToolboxIssueForm, page: ToolboxIssuePage, actions: ToolboxIssueActions) {
    var pickingDay by key(form.issueId) { rememberSaveable { mutableStateOf(false) } }
    var pickingTime by key(form.issueId) { rememberSaveable { mutableStateOf(false) } }
    val choice = form.time ?: page.schedule.choice
    Column {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PickChip(page.copy.issueNow, !form.scheduled, "toolboxIssue.when.now") { actions.edit { it.copy(scheduled = false) } }
            PickChip(page.copy.scheduleTalk, form.scheduled, "toolboxIssue.when.schedule") { actions.edit { it.copy(scheduled = true, time = it.time ?: choice) } }
        }
        if (form.scheduled) {
            PPCard(radius = HS.CardRadius, tag = "toolboxIssue.schedule") {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    ValueRow(stringResource(R.string.tbi_date), page.schedule.dayText, "toolboxIssue.date") { pickingDay = true }
                    RowDivider(0.dp)
                    ValueRow(stringResource(R.string.tbi_time), choice.time, "toolboxIssue.time") { pickingTime = true }
                    page.schedule.time.goesLiveText.takeIf { it.isNotEmpty() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(vertical = 8.dp).testTag("toolboxIssue.goesLive"))
                    }
                }
            }
        }
    }
    if (pickingDay) {
        OrganizationDayPickerDialog(
            initialKey = choice.dayKey,
            okText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.cancel),
            onDismiss = { pickingDay = false },
            onPicked = { day -> pickingDay = false; actions.edit { it.copy(time = (it.time ?: choice).copy(dayKey = day)) } },
            okTag = "toolboxIssue.day.ok",
            cancelTag = "toolboxIssue.day.cancel",
            tag = "toolboxIssue.day.picker",
        )
    }
    if (pickingTime) {
        // The rulebook's clock time ("08:00"), taken apart for the picker and put back the same way; 24-hour, as it.
        val (hour, minute) = choice.time.split(':').mapNotNull { it.toIntOrNull() }.let { (it.getOrNull(0) ?: 0) to (it.getOrNull(1) ?: 0) }
        val state = rememberTimePickerState(initialHour = hour.coerceIn(0, 23), initialMinute = minute.coerceIn(0, 59), is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            title = { Text(stringResource(R.string.tbi_time)) },
            text = { TimeInput(state, modifier = Modifier.testTag("toolboxIssue.time.input")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickingTime = false
                        val time = String.format(Locale.ROOT, "%02d:%02d", state.hour, state.minute)
                        actions.edit { it.copy(time = ToolboxScheduleChoice((it.time ?: choice).dayKey, time)) }
                    },
                    modifier = Modifier.testTag("toolboxIssue.time.ok"),
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingTime = false }, modifier = Modifier.testTag("toolboxIssue.time.cancel")) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun ValueRow(label: String, value: String, tag: String, onClick: () -> Unit) {
    val description = stringResource(R.string.tbi_change, label, value)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.textFor(HS.Blue),
            textAlign = TextAlign.End,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .padding(horizontal = 10.dp, vertical = 10.dp).testTag(tag),
        )
    }
}

// MARK: - Who

/** The chips (with "Live" after the first, as iOS; a RAMS's have it already), the search, then the rulebook's people by trade. */
private fun LazyListScope.recipients(form: ToolboxIssueForm, page: ToolboxIssuePage, actions: ToolboxIssueActions) {
    item {
        val chips = page.people.trades.let { if (form.signing != null) it else it.take(1) + page.copy.liveChip + it.drop(1) }
        ChipRow(chips, form.peopleTrade, "toolboxIssue.trade") { trade -> actions.edit { it.copy(peopleTrade = trade) } }
    }
    item { SearchField(form.peopleSearch, page.copy.searchPeople, "toolboxIssue.search") { text -> actions.edit { it.copy(peopleSearch = text) } } }
    if (page.peopleUnread != null && page.people.groups.isEmpty()) {
        item { NotReadCard(page.peopleUnread, "toolboxIssue.people") }
    } else if (page.people.groups.isEmpty()) {
        item { TalkCard(null, page.people.emptyText, "toolboxIssue.noPeople") }
    } else {
        val chosen = form.chosen.toSet()
        page.people.groups.forEachIndexed { index, group ->
            val name = "people-$index-${group.trade}"
            item(key = name) { PeopleGroupTitle(group, all = group.people.all { it.userId in chosen }, page.copy.selectAll, page.copy.clearGroup, actions) }
            cardRows(group.people, name, { it.userId }, CardLook(radius = HS.CardRadius), "toolboxIssue.people.${group.trade}", { RowDivider(14.dp) }) { _, person ->
                RecipientRow(person, on = person.userId in chosen, page.copy.liveChip, actions)
            }
        }
    }
}

@Composable
private fun PeopleGroupTitle(group: ToolboxPeopleGroup, all: Boolean, selectAll: String, clear: String, actions: ToolboxIssueActions) {
    // "Select all" and "Live" end their rows (the iPhone has "Select all in…" on a line of its own, and no "Live"); they go under
    // the words where one of them would be split.
    BesideOrUnder(0.dp, Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp), atEdge = true) {
        Text(group.trade, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("toolboxIssue.group.${group.trade}.title"))
        LinkButton(if (all) clear else selectAll, "toolboxIssue.group.${group.trade}") { actions.setPeople(group.people.map { it.userId }, on = !all) }
    }
}

@Composable
private fun RecipientRow(person: ToolboxPerson, on: Boolean, liveChip: String, actions: ToolboxIssueActions) {
    val choose = hsSelect { actions.togglePerson(person.userId) }
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { choose() }
            .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp).testTag("toolboxIssue.person.${person.userId}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val name = @Composable { modifier: Modifier ->
            Text(person.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = modifier.testTag("toolboxIssue.person.${person.userId}.name"))
        }
        if (!person.live) name(Modifier.weight(1f)) else BesideOrUnder(8.dp, Modifier.weight(1f), atEdge = true) {
            name(Modifier)
            SitePill(liveChip, HS.Green, HS.GreenBg, tag = "toolboxIssue.person.${person.userId}.live")
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
            tint = if (on) HS.Teal else PPInk.Ink3, modifier = Modifier.size(24.dp),
        )
    }
}

/** "Sign as issuer": the sender signs the talk too. */
@Composable
private fun IssuerCard(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    PPCard(radius = HS.CardRadius, tag = "toolboxIssue.issuerCard") {
        Row(
            Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 52.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp).testTag("toolboxIssue.issuer"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Icon(
                if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
                tint = if (on) HS.Teal else PPInk.Ink3, modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** iOS "Names Selected Recipients": each person chosen, with a red button that takes them off. */
@Composable
private fun ChosenCard(people: List<ToolboxChosenPerson>, onRemove: (String) -> Unit) {
    PPCard(radius = HS.CardRadius, tag = "toolboxIssue.chosen") {
        people.forEachIndexed { index, person ->
            val remove = stringResource(R.string.tbi_remove_person, person.name)
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(person.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("toolboxIssue.chosen.${person.userId}"))
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onRemove(person.userId) }
                        .semantics { contentDescription = remove }.testTag("toolboxIssue.chosen.${person.userId}.remove"),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.RemoveCircle, contentDescription = null, tint = PPInk.RedText, modifier = Modifier.size(22.dp)) }
            }
            if (index < people.lastIndex) RowDivider(14.dp)
        }
    }
}

/**
 * How many are chosen, and the button in the rulebook's words. It is off, as iOS's, until a talk and somebody are
 * chosen and (when scheduling) the day and time are a real moment; what may be sent is still the rulebook's to say.
 */
@Composable
private fun SendFooter(form: ToolboxIssueForm, page: ToolboxIssuePage, sending: Boolean, held: String?, onSend: () -> Unit, modifier: Modifier = Modifier) {
    val somebody = page.chosen.isNotEmpty() || (form.includeIssuer && form.newTalk)
    val ready = somebody && (!form.newTalk || (form.talk != null && (!form.scheduled || page.schedule.time.publishAtMs != null)))
    val enabled = ready && !sending && held == null
    val label = when {
        sending -> stringResource(R.string.tbi_sending)
        form.signing != null -> form.signing.copy.button
        form.adding != null -> page.copy.addRecipients
        form.scheduled -> page.schedule.time.buttonText
        else -> page.copy.issueNow
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("toolboxIssue.footer"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Only the sender signs: nobody else is asked for, so "Select at least one recipient." would be wrong.
        if (page.chosen.isNotEmpty() || !somebody) {
            Text(page.selectedText, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("toolboxIssue.selected"))
        }
        held?.let { OfflineNote(it, "toolboxIssue.offline") }
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = if (enabled) Color.White else PPInk.Ink2,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (enabled) HS.TealButton else PPInk.SlateTint)
                .clickable(enabled = enabled, role = Role.Button, onClick = onSend).padding(horizontal = 12.dp, vertical = 14.dp).testTag("toolboxIssue.send"),
        )
    }
}

// MARK: - The library

/** "View Library": the rulebook's talks under their headings, with its chips and search. A tap picks one and goes back. */
@Composable
internal fun ToolboxLibraryContent(
    form: ToolboxIssueForm,
    page: PageState<ToolboxIssuePage>,
    actions: ToolboxIssueActions,
    onClose: () -> Unit,
    onPick: (ToolboxPickerTalk) -> Unit,
) {
    PPPage(title = stringResource(R.string.tbi_library), tag = "toolboxLibrary", onBack = onClose, inlineTitle = true, plainBar = true) {
        stateItems(page, "toolboxLibrary") { p ->
            val library = p.library ?: return@stateItems
            toolboxLibraryItems(
                library, p.libraryIncomplete, form.talkSearch, form.talkTrade, "toolboxLibrary",
                onSearch = { text -> actions.edit { it.copy(talkSearch = text) } },
                onTrade = { trade -> actions.edit { it.copy(talkTrade = trade) } },
                onOpen = onPick,
            ) { talk ->
                val chosen = form.talk?.id == talk.id
                Icon(
                    if (chosen) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
                    tint = if (chosen) HS.Teal else PPInk.Ink3, modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * The rulebook's talks with its search, chips, count and headings: "View Library" on the issue form and the Library tab
 * draw the same list. [belowChips] is the tab's own button under the chips; [end] is what each talk's card ends with; a
 * tap on the card is [onOpen]. A talk with [facts] is drawn as the iPhone's `HSLibraryRow`. Every tag starts with [tag].
 */
internal fun LazyListScope.toolboxLibraryItems(
    library: ToolboxTalkPicker,
    incomplete: Boolean,
    search: String,
    trade: String?,
    tag: String,
    onSearch: (String) -> Unit,
    onTrade: (String?) -> Unit,
    onOpen: (ToolboxPickerTalk) -> Unit,
    facts: Map<String, ToolboxTalkRowFacts> = emptyMap(),
    belowChips: (@Composable () -> Unit)? = null,
    end: @Composable (ToolboxPickerTalk) -> Unit,
) {
    item(key = "$tag.search") { SearchField(search, library.searchPlaceholder, "$tag.search", searchKey = true, onChange = onSearch) }
    item(key = "$tag.trade") { ChipRow(library.trades, trade, "$tag.trade", onTrade) }
    belowChips?.let { item { it() } }
    if (incomplete) item { TalkCard(null, stringResource(R.string.tbi_library_incomplete), "$tag.incomplete") }
    item {
        Text(
            library.countText, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
            modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 8.dp).testTag("$tag.count"),
        )
    }
    if (library.groups.isEmpty()) item { TalkCard(null, library.emptyText, "$tag.empty") }
    library.groups.forEachIndexed { at, group ->
        item(key = "category-$at") { CapsTitle(group.category) }
        itemsIndexed(group.talks, key = { index, talk -> "talk-$at-$index-${talk.id}" }) { _, talk ->
            PPCard(radius = HS.CardRadius, tag = "$tag.talk.${talk.id}", onClick = hsTap { onOpen(talk) }) {
                val known = facts[talk.id]
                if (known != null) LibraryTalkRow(talk, known, "$tag.talk.${talk.id}") { end(talk) } else Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(talk.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        if (talk.detailText.isNotBlank()) Text(talk.detailText, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    }
                    Spacer(Modifier.width(10.dp))
                    end(talk)
                }
            }
        }
    }
}

/** iOS `HSLibraryRow`: the title and purpose with "Approved" or "Draft", then the reference, the trade and [end]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryTalkRow(talk: ToolboxPickerTalk, facts: ToolboxTalkRowFacts, tag: String, end: @Composable () -> Unit) {
    val stacked = LocalDensity.current.fontScale > 1.3f
    val status = @Composable {
        if (facts.approved) HsBadge(facts.statusText, Icons.Rounded.CheckCircle, HS.Green, HS.GreenBg)
        else HsBadge(facts.statusText, Icons.Rounded.Edit, HS.Amber, HS.AmberBg)
    }
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            IconTile(if (facts.uploaded) Icons.Rounded.UploadFile else Icons.Rounded.Description, if (facts.uploaded) HS.Violet else HS.Teal, if (facts.uploaded) HS.VioletBg else HS.GreenBg, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(talk.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                if (facts.purpose.isNotBlank()) {
                    Text(facts.purpose, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.purpose"))
                }
            }
            if (!stacked) {
                Spacer(Modifier.width(6.dp))
                status()
            }
        }
        val pills = @Composable { modifier: Modifier ->
            FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (stacked) status()
                // An uploaded talk has no reference; the iPhone shows its long id there (known issue #650).
                if (talk.reference.isNotBlank()) SitePill(talk.reference, PPInk.Ink2, PPInk.SlateTint)
                SitePill(facts.tradeText, HS.Blue, HS.BlueBg)
                if (facts.uploaded) SitePill(stringResource(R.string.hsd_your_upload), HS.Violet, HS.VioletBg)
            }
        }
        // [end] at the right edge; under the pills, there too, with large text.
        if (stacked) {
            pills(Modifier)
            Box(Modifier.align(Alignment.End)) { end() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                pills(Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                end()
            }
        }
    }
}

// MARK: - Scheduled talks

/** iOS `HSScheduledTalksView`: the talks waiting for their time. A tap opens the talk's own page ([ScheduledTalkContent]). */
@Composable
internal fun ScheduledTalksDialog(scheduled: HsScheduledTalks, onClose: () -> Unit, onOpen: (HsIssueView) -> Unit, unread: NotRead? = null) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) { ScheduledTalksContent(scheduled, onClose, onOpen, unread) }
}

@Composable
internal fun ScheduledTalksContent(scheduled: HsScheduledTalks, onClose: () -> Unit, onOpen: (HsIssueView) -> Unit, unread: NotRead? = null) {
    PPPage(title = scheduled.title, tag = "toolboxScheduled", onBack = onClose, inlineTitle = true, plainBar = true) {
        item { Spacer(Modifier.height(8.dp)) }
        if (unread != null) item { NotReadCard(unread, "toolboxScheduled") }
        else if (scheduled.talks.isEmpty()) item { TalkCard(null, scheduled.emptyText, "toolboxScheduled.empty") }
        itemsIndexed(scheduled.talks, key = { index, talk -> "$index-${talk.issue.id}" }) { _, talk ->
            PPCard(radius = HS.CardRadius, tag = "toolboxScheduled.talk.${talk.issue.id}", onClick = { onOpen(talk.issue) }) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(talk.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(talk.whenText, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                    Text(talk.recipientsText, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                }
            }
        }
    }
}

// MARK: - What a press came to

/** The alert after a press that is not simply saved. What it came to and every refusal are the rulebook's own sentences. */
@Composable
internal fun ToolboxIssueOutcomeAlert(end: ToolboxIssueEnd, onClose: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val lines = when (val outcome = end.outcome) {
        is ToolboxIssueOutcome.Saved, is ToolboxIssueOutcome.AlreadySent, ToolboxIssueOutcome.NobodyNew, ToolboxIssueOutcome.Unconfirmed -> end.words
        is ToolboxIssueOutcome.Refused -> listOf(outcome.message)
        is ToolboxIssueOutcome.Offline -> listOf(outcome.message)
        ToolboxIssueOutcome.RulesUnavailable -> listOf(stringResource(R.string.engine_failed))
        is ToolboxIssueOutcome.Failed ->
            listOf(
                outcome.message.trim().takeIf { it.isNotEmpty() }?.let { stringResource(if (end.rams) R.string.tbi_rams_not_sent_reason else R.string.tbi_not_sent_reason, it) }
                    ?: stringResource(if (end.rams) R.string.tbi_rams_not_sent else R.string.tbi_not_sent),
            )
    }
    if (lines.isEmpty()) return
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.hs_title)) },
        text = { Text(lines.joinToString("\n\n"), modifier = Modifier.testTag("toolboxIssue.outcome")) },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("toolboxIssue.outcome.ok")) { Text(stringResource(R.string.ok)) } },
    )
}
