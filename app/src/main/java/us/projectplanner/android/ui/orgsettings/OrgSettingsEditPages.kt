package us.projectplanner.android.ui.orgsettings

import us.projectplanner.android.data.SheetDeadlineEdit
import us.projectplanner.android.data.SheetDeadlineRow
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.ServerWaitState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import us.projectplanner.android.ui.theme.PPColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import androidx.activity.compose.BackHandler
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.OrgChoice
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SaveNoteLine
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.StickySaveBar
import us.projectplanner.android.ui.settings.UnsavedLeaveGuard
import us.projectplanner.android.ui.settings.ValueRow
import us.projectplanner.android.ui.settings.WithSaveBar

/** The page's save id. */
internal val OrgSection.save: OrgSettingsSave
    get() = when (this) {
        OrgSection.Company -> OrgSettingsSave.Company
        OrgSection.Currency -> OrgSettingsSave.Currency
        OrgSection.Hours -> OrgSettingsSave.Hours
        OrgSection.Schedule -> OrgSettingsSave.Schedule
        OrgSection.CutOff -> OrgSettingsSave.CutOff
        OrgSection.PayRuns -> OrgSettingsSave.PayRuns
        OrgSection.Warnings -> OrgSettingsSave.Warnings
        OrgSection.Leave -> OrgSettingsSave.Leave
    }

/**
 * Whether [section] opens as an editor: an admin, a page that saves, (Payment runs) an `invoicing` map on the server,
 * and (Warnings) no nested `settings.warningDetection` map ([OrgSettingsEditBase.warnings], known issue #20).
 */
internal fun editable(section: OrgSection, settings: OrganisationSettings?, edit: OrgEditState): Boolean {
    val base = settings?.edit ?: return false
    if (edit.mayEdit != true) return false
    return when (section) {
        OrgSection.PayRuns -> base.payRuns != null
        OrgSection.Warnings -> base.warnings != null
        OrgSection.Leave -> base.leave != null
        else -> true
    }
}

/** What the editors call ([OrgSettingsEditController]). No-ops by default, for a page drawn in a test. */
data class OrgEditActions(
    val company: (us.projectplanner.android.data.CompanyDraft) -> Unit = {},
    val companyCountry: (String) -> Unit = {},
    val companyPostcode: (String) -> Unit = {},
    /** iOS "Upload logo (JPEG)": the photo picker. */
    val pickLogoPhoto: () -> Unit = {},
    /** iOS "Upload PDF": the file picker for a PDF. */
    val pickLogoPdf: () -> Unit = {},
    val removeLogo: () -> Unit = {},
    val currency: (String) -> Unit = {},
    val hoursField: (List<String>, JsonElement) -> Unit = { _, _ -> },
    val hoursFrom: (String) -> Unit = {},
    val schedule: (us.projectplanner.android.data.ScheduleOptionsDraft) -> Unit = {},
    val newItem: (String) -> Unit = {},
    val addItem: () -> Unit = {},
    val removeItem: (String) -> Unit = {},
    val cutOff: (us.projectplanner.android.data.CutOffDraft) -> Unit = {},
    val payRuns: (us.projectplanner.android.data.PayRunsDraft) -> Unit = {},
    val paymentDate: (Int, String) -> Unit = { _, _ -> },
    val recurringPayDay: (String) -> Unit = {},
    /** "How you run pay" chose a mode (`date_ranges` / `recurring_timeframe`; 1.146.0, P116). */
    val payRunMode: (String) -> Unit = {},
    /** A choice on timesheet reminder row (index), and "Reset to payment-day defaults". */
    val deadline: (Int, SheetDeadlineEdit) -> Unit = { _, _ -> },
    val deadlineReset: (Int) -> Unit = {},
    val save: (OrgSettingsSave) -> Unit = {},
    val scheduleHours: () -> Unit = {},
    val cancelScheduled: () -> Unit = {},
    val discard: () -> Unit = {},
    val warnings: (us.projectplanner.android.data.WarningsDraft) -> Unit = {},
    val warningsMode: (String) -> Unit = {},
    val warningsDays: (Int) -> Unit = {},
    val includeWeekends: (Boolean) -> Unit = {},
    val coverDay: (String, Boolean) -> Unit = { _, _ -> },
    val coverTime: (String, Boolean, String) -> Unit = { _, _, _ -> },
    val excluded: (List<String>) -> Unit = {},
    val leave: (us.projectplanner.android.data.LeaveDefaultsDraft) -> Unit = {},
    /** The leave year's start or end month (1–12); the other follows. */
    val leaveStart: (Int) -> Unit = {},
    val leaveEnd: (Int) -> Unit = {},
)

/**
 * An Organisation settings page as an editor (wave 6 slice 1): the iOS page's fields, the sticky Save (greyed offline
 * with the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`), the "Unsaved changes" guard and the line under the editor.
 */
@Composable
internal fun OrgSettingsEditContent(
    section: OrgSection,
    settings: OrganisationSettings,
    edit: OrgEditState,
    actions: OrgEditActions,
    onBack: () -> Unit,
    /** Warnings: the people the exclusion list offers ([OrgSettingsViewModel.people]). */
    people: AccountLoad<List<ExcludablePerson>> = AccountLoad.Loading,
    /** Warnings' "Set up payment runs" opens Payment runs & timesheets. */
    onOpenSection: (OrgSection) -> Unit = {},
) {
    val page = section.save
    val base = settings.edit ?: return
    val dirty = edit.dirty(page, base)
    val tag = "orgSettings.${section.id}"
    val blocked = when (val gate = edit.gates[page]) {
        is ActionGate.Disabled -> gate.message
        ActionGate.RulesUnavailable -> stringResource(R.string.engine_failed)
        ActionGate.Enabled -> null
        null -> ""
    }
    var askApply by rememberSaveable { mutableStateOf(false) }
    var askSchedule by rememberSaveable { mutableStateOf(false) }
    var askCancel by rememberSaveable { mutableStateOf(false) }
    // Warnings' full exclusion list (iOS pushes `WarningExcludedUsersPickerView`): drawn over the page, the draft kept.
    var picking by rememberSaveable { mutableStateOf(false) }
    UnsavedLeaveGuard(dirty = dirty, onLeave = { actions.discard(); onBack() }, onDiscard = { actions.discard() }) { back ->
        if (section == OrgSection.Warnings && picking) {
            BackHandler { picking = false }
            ExcludedUsersPicker(
                excluded = (edit.warnings ?: base.warnings)?.excluded.orEmpty(),
                people = people,
                enabled = edit.saving == null,
                onChange = actions.excluded,
                onBack = { picking = false },
            )
        } else WithSaveBar(
            bar = {
                // Waiting for the server (known issue #128): no "Saving…" spinner; Save stays off until the server answers.
                val waiting = edit.notes[page] is OrgNote.WaitingForServer
                // Company details: off while a picked logo is still copied or checked, so Save never drops it.
                val picking = page == OrgSettingsSave.Company && edit.logoChecking
                StickySaveBar(
                    dirty = dirty && !waiting && !picking,
                    saving = edit.saving == page && !waiting,
                    onSave = { if (page == OrgSettingsSave.Hours) askApply = true else actions.save(page) },
                    tag = "$tag.save",
                    blockedMessage = blocked,
                )
            },
        ) {
            // iOS: only the Warnings page has the navy header with its subtitle; the others the flat bar.
            val navyHeader = section == OrgSection.Warnings
            PPPage(
                plainBar = !navyHeader,
                subtitle = if (navyHeader) stringResource(R.string.org_warnings_header) else null,
                title = stringResource(section.titleRes()),
                tag = tag,
                onBack = back,
            ) {
                when (section) {
                    OrgSection.Company -> companyPage(edit, base, actions, tag, settings.logoUrl)
                    OrgSection.Currency -> currencyPage(edit, base, actions, tag)
                    OrgSection.Hours -> hoursPage(settings, edit, base, actions, tag, edit.gates[OrgSettingsSave.Hours], onSchedule = { askSchedule = true }, onCancel = { askCancel = true })
                    OrgSection.Schedule -> schedulePage(edit, base, actions, tag)
                    OrgSection.CutOff -> cutOffPage(settings, edit, base, actions, tag)
                    OrgSection.PayRuns -> payRunsPage(settings, edit, base, actions, tag)
                    OrgSection.Warnings -> warningsPage(settings, edit, base, actions, tag, people, onOpenList = { picking = true }, onSetUpRuns = { onOpenSection(OrgSection.PayRuns) })
                    OrgSection.Leave -> leavePage(edit, base, actions, tag)
                }
                edit.notes[page]?.let { note -> item { NoteLine(note, page, "$tag.note") } }
                item { Spacer(Modifier.padding(bottom = 24.dp)) }
            }
        }
    }
    if (askApply) {
        AlertDialog(
            onDismissRequest = { askApply = false },
            title = { Text(stringResource(R.string.org_edit_apply_title)) },
            text = { Text(stringResource(R.string.org_edit_apply_message)) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { askApply = false; actions.save(OrgSettingsSave.Hours) }, modifier = Modifier.testTag("$tag.applyFromToday")) {
                        Text(stringResource(R.string.org_edit_apply_today))
                    }
                    TextButton(onClick = { askApply = false; askSchedule = true }, modifier = Modifier.testTag("$tag.scheduleForLaterDate")) {
                        Text(stringResource(R.string.org_edit_apply_later))
                    }
                    TextButton(onClick = { askApply = false }, modifier = Modifier.testTag("$tag.cancelApply")) {
                        Text(stringResource(R.string.org_edit_cancel))
                    }
                }
            },
        )
    }
    if (askSchedule) {
        AlertDialog(
            onDismissRequest = { askSchedule = false },
            title = { Text(stringResource(R.string.org_edit_schedule_title)) },
            text = {
                EditField(stringResource(R.string.org_edit_schedule_date), edit.hoursFrom, "$tag.scheduleDate", enabled = true, onChange = actions.hoursFrom)
            },
            confirmButton = {
                TextButton(
                    onClick = { askSchedule = false; actions.scheduleHours() },
                    enabled = edit.gates[OrgSettingsSave.Hours] == ActionGate.Enabled && edit.saving == null,
                    modifier = Modifier.testTag("$tag.scheduleConfirm"),
                ) { Text(stringResource(R.string.org_edit_schedule)) }
            },
            dismissButton = { TextButton(onClick = { askSchedule = false }) { Text(stringResource(R.string.org_edit_cancel)) } },
        )
    }
    if (askCancel) {
        AlertDialog(
            onDismissRequest = { askCancel = false },
            title = { Text(stringResource(R.string.org_edit_cancel_scheduled_title)) },
            text = { Text(stringResource(R.string.org_edit_cancel_scheduled_message)) },
            confirmButton = {
                TextButton(onClick = { askCancel = false; actions.cancelScheduled() }, modifier = Modifier.testTag("$tag.confirmCancelScheduled")) {
                    Text(stringResource(R.string.org_edit_cancel_change), color = PPInk.RedText)
                }
            },
            dismissButton = { TextButton(onClick = { askCancel = false }) { Text(stringResource(R.string.org_edit_keep)) } },
        )
    }
}

internal fun OrgSection.titleRes(): Int = when (this) {
    OrgSection.Company -> R.string.org_company_details
    OrgSection.Currency -> R.string.org_currency
    OrgSection.Hours -> R.string.org_working_hours
    OrgSection.Leave -> R.string.org_annual_leave
    OrgSection.Schedule -> R.string.org_schedule_options
    OrgSection.Warnings -> R.string.org_warnings
    OrgSection.CutOff -> R.string.org_material_cut_off
    OrgSection.PayRuns -> R.string.org_payment_runs
}

@Composable
private fun NoteLine(note: OrgNote, page: OrgSettingsSave, tag: String) {
    when (note) {
        OrgNote.Saved -> SaveNoteLine(
            stringResource(
                when (page) {
                    OrgSettingsSave.Hours -> R.string.org_edit_hours_saved
                    OrgSettingsSave.Warnings -> R.string.org_warn_saved
                    else -> R.string.org_edit_saved
                },
            ),
            ok = true, tag = tag,
        )
        OrgNote.NotAllowed -> SaveNoteLine(stringResource(R.string.org_edit_not_allowed), ok = false, tag = tag)
        OrgNote.RulesUnavailable -> SaveNoteLine(stringResource(R.string.engine_failed), ok = false, tag = tag)
        OrgNote.LeaveDaysNeeded -> SaveNoteLine(stringResource(R.string.org_edit_leave_days_needed), ok = false, tag = tag)
        is OrgNote.Failed -> SaveNoteLine(note.message, ok = false, tag = tag)
        // The logo's upload or link failed; Storage may give no words (iOS shows `error.localizedDescription`).
        is OrgNote.LogoFailed -> {
            val fallback = stringResource(R.string.org_logo_failed)
            SaveNoteLine(note.message.ifBlank { fallback }, ok = false, tag = tag)
        }
        is OrgNote.WaitingForServer -> ServerWaitNote(if (note.red) ServerWaitState.NOT_CONFIRMED else ServerWaitState.WAITING, tag, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
}

// MARK: Company details

private fun LazyListScope.companyPage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String, logoUrl: String?) {
    val d = edit.company ?: base.company
    val enabled = edit.saving == null
    val choices = edit.companyChoices
    item {
        SettingsCard {
            EditField(stringResource(R.string.org_company_name), d.name, "$tag.name", enabled) { actions.company(d.copy(name = it)) }
            CardDivider()
            EditField(stringResource(R.string.org_company_abbreviation), d.abbreviation, "$tag.abbreviation", enabled) { actions.company(d.copy(abbreviation = it)) }
        }
    }
    item { SettingsFooter(stringResource(R.string.org_edit_abbreviation_hint)) }
    item {
        SettingsCard {
            ChoiceRow(stringResource(R.string.org_company_country), choices?.countries.orEmpty(), d.countryCode, "$tag.country", enabled, onPick = actions.companyCountry)
            CardDivider()
            val regions = choices?.regions
            if (regions != null && regions.isEmpty()) {
                ValueRow(stringResource(R.string.org_company_region), stringResource(R.string.org_edit_no_regions), "$tag.region")
            } else {
                ChoiceRow(stringResource(R.string.org_company_region), regions.orEmpty(), d.regionId, "$tag.region", enabled) { actions.company(d.copy(regionId = it)) }
            }
        }
    }
    choices?.regionPrompt?.let { prompt -> item { SettingsFooter(prompt, "$tag.regionPrompt") } }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_edit_office_toggle), d.hasOfficeAddress, "$tag.hasOffice", enabled) { actions.company(d.copy(hasOfficeAddress = it)) }
            if (d.hasOfficeAddress) {
                CardDivider()
                EditField(stringResource(R.string.org_edit_line1), d.line1, "$tag.line1", enabled) { actions.company(d.copy(line1 = it)) }
                EditField(stringResource(R.string.org_edit_line2), d.line2, "$tag.line2", enabled) { actions.company(d.copy(line2 = it)) }
                EditField(stringResource(R.string.org_edit_city), d.city, "$tag.city", enabled) { actions.company(d.copy(city = it)) }
                EditField(stringResource(R.string.org_edit_county), d.county, "$tag.county", enabled) { actions.company(d.copy(county = it)) }
                // iOS `UKPostcodeText.inputValue` while typing: the rulebook's `postcodeInputValue`.
                EditField(stringResource(R.string.org_edit_postcode), d.postcode, "$tag.postcode", enabled) { actions.companyPostcode(it) }
            }
        }
    }
    companyLogoSection(edit, actions, tag, logoUrl, enabled)
}

// MARK: Currency

private fun LazyListScope.currencyPage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val chosen = edit.currency ?: base.currencyCode
    val options = edit.currencies ?: return
    item { GroupTitle(stringResource(R.string.org_currency_section)) }
    item {
        SettingsCard {
            options.forEachIndexed { index, option ->
                if (index > 0) CardDivider()
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = edit.saving == null) { actions.currency(option.code) }
                        .padding(horizontal = 16.dp, vertical = 12.dp).testTag("$tag.option.${option.code}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${option.symbol} ${option.code} — ${option.title}", style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                    if (option.code == chosen) Icon(Icons.Rounded.Check, contentDescription = null, tint = PPInk.Green)
                }
            }
        }
    }
    options.firstOrNull { it.code == chosen }?.let { c ->
        item { GroupTitle(stringResource(R.string.org_currency_preview)) }
        item {
            SettingsCard {
                ValueRow(stringResource(R.string.org_currency_symbol), c.symbol, "$tag.symbol")
                CardDivider()
                ValueRow(stringResource(R.string.org_currency_code), c.code, "$tag.code")
                CardDivider()
                ValueRow(stringResource(R.string.org_currency_example), c.example, "$tag.example")
            }
        }
    }
}

// MARK: Working hours

private fun LazyListScope.hoursPage(
    settings: OrganisationSettings,
    edit: OrgEditState,
    base: OrgSettingsEditBase,
    actions: OrgEditActions,
    tag: String,
    /** Working hours' `offlineAvailability` answer: Schedule and Cancel scheduled are offered only when it is [ActionGate.Enabled]. */
    gate: ActionGate?,
    onSchedule: () -> Unit,
    onCancel: () -> Unit,
) {
    val p = edit.hours ?: base.policy
    val enabled = edit.saving == null
    fun field(vararg path: String): JsonElement? = path.fold(p as JsonElement?) { at, key -> (at as? JsonObject)?.get(key) }
    fun text(vararg path: String) = (field(*path) as? JsonPrimitive)?.content.orEmpty()
    fun flag(vararg path: String) = (field(*path) as? JsonPrimitive)?.content == "true"
    item { SettingsFooter(stringResource(R.string.org_edit_hours_intro)) }
    settings.hours.scheduledFrom?.let { from ->
        item { SettingsFooter(stringResource(R.string.org_hours_scheduled, dayLabel(from)), "$tag.scheduled") }
        item {
            TextButton(onClick = onCancel, enabled = enabled && gate == ActionGate.Enabled, modifier = Modifier.padding(horizontal = 8.dp).testTag("$tag.cancelScheduled")) {
                Text(stringResource(R.string.org_edit_cancel_scheduled), color = PPInk.RedText)
            }
        }
    }
    // A72: the admins' Working hours history, under the scheduled change as iOS (`showsHistory`).
    workingHoursHistory(historyCard(edit.mayEdit, settings.hours.history), tag)
    // A72: the day drawn and "Week at a glance", following the draft.
    workingHoursPictures(p, edit.hoursPreview?.glance, tag)
    item { GroupTitle(stringResource(R.string.org_hours_weekday)) }
    item {
        SettingsCard {
            EditField(stringResource(R.string.org_hours_day_starts), text("standardDayStart"), "$tag.dayStarts", enabled) { actions.hoursField(listOf("standardDayStart"), JsonPrimitive(it)) }
            EditField(stringResource(R.string.org_hours_day_ends), text("standardDayEnd"), "$tag.dayEnds", enabled) { actions.hoursField(listOf("standardDayEnd"), JsonPrimitive(it)) }
            EditField(stringResource(R.string.org_edit_break_start), text("breakWindowStart"), "$tag.breakStart", enabled) { actions.hoursField(listOf("breakWindowStart"), JsonPrimitive(it)) }
            EditField(stringResource(R.string.org_edit_break_end), text("breakWindowEnd"), "$tag.breakEnd", enabled) { actions.hoursField(listOf("breakWindowEnd"), JsonPrimitive(it)) }
            NumberField(stringResource(R.string.org_edit_break_minutes), field("unpaidBreakMinutes"), "$tag.breakMinutes", enabled) { actions.hoursField(listOf("unpaidBreakMinutes"), it) }
            SwitchRow(stringResource(R.string.org_edit_break_paid), flag("breakPaid"), "$tag.breakPaid", enabled) { actions.hoursField(listOf("breakPaid"), JsonPrimitive(it)) }
            NumberField(stringResource(R.string.org_hours_overtime), field("weekdayOutsideStandardMultiplier"), "$tag.overtime", enabled) { actions.hoursField(listOf("weekdayOutsideStandardMultiplier"), it) }
        }
    }
    item { SettingsFooter(stringResource(R.string.org_edit_time_hint)) }
    edit.hoursPreview?.let { preview ->
        preview.error?.let { item { SaveNoteLine(it, ok = false, tag = "$tag.error") } }
        preview.paidDayLine?.let { item { SettingsFooter(it, "$tag.paidDayLine") } }
        preview.dayRateNote?.let { item { SettingsFooter(it, "$tag.dayRateNote") } }
    }
    for (day in listOf("saturday", "sunday")) {
        item { GroupTitle(stringResource(if (day == "saturday") R.string.org_hours_saturday else R.string.org_hours_sunday)) }
        item {
            SettingsCard {
                if (day == "sunday") {
                    SwitchRow(stringResource(R.string.org_edit_same_as_saturday), flag(day, "sameAsSaturday"), "$tag.$day.same", enabled) { actions.hoursField(listOf(day, "sameAsSaturday"), JsonPrimitive(it)) }
                }
                if (day == "saturday" || !flag(day, "sameAsSaturday")) {
                    val all = flag(day, "allHoursAtMultiplierMode")
                    SwitchRow(stringResource(R.string.org_edit_all_hours), all, "$tag.$day.allHours", enabled) { actions.hoursField(listOf(day, "allHoursAtMultiplierMode"), JsonPrimitive(it)) }
                    if (all) {
                        NumberField(stringResource(R.string.org_edit_all_hours_multiplier), field(day, "allHoursMultiplier"), "$tag.$day.allMultiplier", enabled) { actions.hoursField(listOf(day, "allHoursMultiplier"), it) }
                    } else {
                        EditField(stringResource(R.string.org_edit_window_start), text(day, "definedWindowStart"), "$tag.$day.start", enabled) { actions.hoursField(listOf(day, "definedWindowStart"), JsonPrimitive(it)) }
                        EditField(stringResource(R.string.org_edit_window_end), text(day, "definedWindowEnd"), "$tag.$day.end", enabled) { actions.hoursField(listOf(day, "definedWindowEnd"), JsonPrimitive(it)) }
                        NumberField(stringResource(R.string.org_edit_counts_as), field(day, "countsAsStandardHours"), "$tag.$day.countsAs", enabled) { actions.hoursField(listOf(day, "countsAsStandardHours"), it) }
                        NumberField(stringResource(R.string.org_edit_outside_multiplier), field(day, "outsideWindowMultiplier"), "$tag.$day.outside", enabled) { actions.hoursField(listOf(day, "outsideWindowMultiplier"), it) }
                    }
                    // iOS `weekendLunchBreakContent`: what the day does not store shows the weekday lunch, and stays unset until changed.
                    val lunch = edit.hoursPreview?.weekend?.get(day)
                    SwitchRow(
                        lunch?.lunchTitle ?: stringResource(R.string.org_edit_weekend_break_paid), lunch?.paid ?: flag(day, "breakPaid"), "$tag.$day.breakPaid", enabled,
                        subtitle = lunch?.let { listOfNotNull(stringResource(if (it.paid) R.string.org_edit_lunch_paid else R.string.org_edit_lunch_unpaid), it.lunchDetail).joinToString(" · ") },
                    ) { actions.hoursField(listOf(day, "breakPaid"), JsonPrimitive(it)) }
                    lunch?.let {
                        val length = if (day == "saturday") R.string.org_edit_saturday_break_length else R.string.org_edit_sunday_break_length
                        NumberField(stringResource(length), field(day, "breakMinutes") ?: it.minutes, "$tag.$day.breakMinutes", enabled) { v -> actions.hoursField(listOf(day, "breakMinutes"), v) }
                        EditField(stringResource(R.string.org_edit_weekend_break_start), field(day, "breakWindowStart")?.let { text(day, "breakWindowStart") } ?: it.start, "$tag.$day.breakStart", enabled) { v -> actions.hoursField(listOf(day, "breakWindowStart"), JsonPrimitive(v)) }
                        EditField(stringResource(R.string.org_edit_weekend_break_end), field(day, "breakWindowEnd")?.let { text(day, "breakWindowEnd") } ?: it.end, "$tag.$day.breakEnd", enabled) { v -> actions.hoursField(listOf(day, "breakWindowEnd"), JsonPrimitive(v)) }
                    }
                }
            }
        }
        edit.hoursPreview?.weekend?.get(day)?.dayRateNote?.let { item { SettingsFooter(it, "$tag.$day.dayRateNote") } }
        (if (day == "saturday") edit.hoursPreview?.saturday else edit.hoursPreview?.sunday)?.let { item { SettingsFooter(it, "$tag.$day.preview") } }
    }
    item {
        TextButton(onClick = onSchedule, enabled = enabled && gate == ActionGate.Enabled, modifier = Modifier.padding(horizontal = 8.dp).testTag("$tag.schedule")) {
            Text(stringResource(R.string.org_edit_apply_later))
        }
    }
}

// MARK: Schedule options

private fun LazyListScope.schedulePage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val d = edit.schedule ?: base.scheduleOptions
    val enabled = edit.saving == null
    item { GroupTitle(stringResource(R.string.org_schedule_section)) }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_edit_office), d.showOffice, "$tag.office", enabled) { actions.schedule(d.copy(showOffice = it)) }
            CardDivider()
            SwitchRow(stringResource(R.string.org_edit_wfh), d.showWorkingFromHome, "$tag.wfh", enabled) { actions.schedule(d.copy(showWorkingFromHome = it)) }
            CardDivider()
            SwitchRow(stringResource(R.string.org_edit_site_survey), d.showSiteSurvey, "$tag.siteSurvey", enabled) { actions.schedule(d.copy(showSiteSurvey = it)) }
            d.customItems.forEachIndexed { index, item ->
                CardDivider()
                SwitchRow(item, d.customItemEnabled[item] ?: true, "$tag.custom.$index", enabled) { actions.schedule(d.copy(customItemEnabled = d.customItemEnabled + (item to it))) }
                TextButton(onClick = { actions.removeItem(item) }, enabled = enabled, modifier = Modifier.padding(start = 8.dp).testTag("$tag.custom.$index.remove")) {
                    Text(stringResource(R.string.org_edit_remove), color = PPInk.RedText)
                }
            }
        }
    }
    item {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { EditField(stringResource(R.string.org_edit_new_item), edit.newItem, "$tag.newItem", enabled, padded = false, onChange = actions.newItem) }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = actions.addItem, enabled = enabled && edit.newItem.isNotBlank(), modifier = Modifier.testTag("$tag.add")) {
                Text(stringResource(R.string.org_edit_add))
            }
        }
    }
}

// MARK: Material cut-off

private fun LazyListScope.cutOffPage(settings: OrganisationSettings, edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val d = edit.cutOff ?: base.cutOff
    val enabled = edit.saving == null
    // Off, there is no time or weekend to choose (iOS `.disabled(!draft.enabled)`).
    val choosing = enabled && d.on
    // A stored time that is not one of the choices still shows (the rulebook's `formatMaterialCutOffClock`).
    val time = if (d.minutes == base.cutOff.minutes) settings.cutOff.time else edit.cutOffTimes?.firstOrNull { it.id == d.minutes?.toString() }?.title.orEmpty()
    item { SettingsFooter(stringResource(R.string.org_cut_off_intro)) }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_cut_off_toggle), d.on, "$tag.toggle", enabled, stringResource(R.string.org_cut_off_toggle_subtitle)) { actions.cutOff(d.copy(on = it)) }
        }
    }
    item { GroupTitle(stringResource(R.string.org_cut_off_section)) }
    item {
        SettingsCard {
            ChoiceRow(stringResource(R.string.org_cut_off_time), edit.cutOffTimes.orEmpty(), d.minutes?.toString().orEmpty(), "$tag.time", choosing, chosenTitle = time) {
                actions.cutOff(d.copy(minutes = it.toIntOrNull() ?: d.minutes))
            }
        }
    }
    item { SettingsFooter(if (d.on) stringResource(R.string.org_cut_off_footer_on, time) else stringResource(R.string.org_cut_off_footer_off), "$tag.footer") }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_cut_off_saturday), d.saturday, "$tag.saturday", choosing) { actions.cutOff(d.copy(saturday = it)) }
            CardDivider()
            SwitchRow(stringResource(R.string.org_cut_off_sunday), d.sunday, "$tag.sunday", choosing) { actions.cutOff(d.copy(sunday = it)) }
        }
    }
}

// MARK: Annual leave

/** iOS `OrganisationAnnualLeaveDefaultsView`: days per year, the 12-month leave year, carrying over, and the bank holiday region. */
private fun LazyListScope.leavePage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val stored = base.leave ?: return
    val d = edit.leave ?: stored.draft
    val enabled = edit.saving == null
    item { GroupTitle(stringResource(R.string.org_leave_applies)) }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_applies_detail)) }
    item { GroupTitle(stringResource(R.string.org_leave_allowance)) }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_allowance_help)) }
    item { SettingsCard { EditField(stringResource(R.string.org_leave_days_per_year), d.days, "$tag.days", enabled, KeyboardType.Decimal) { actions.leave(d.copy(days = it)) } } }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_half_days)) }
    item { GroupTitle(stringResource(R.string.org_leave_year)) }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_year_help)) }
    item {
        SettingsCard {
            val months = (1..12).map { OrgChoice(it.toString(), monthLong(it)) }
            ChoiceRow(stringResource(R.string.org_edit_leave_starts), months, d.startMonth.toString(), "$tag.start", enabled) { it.toIntOrNull()?.let(actions.leaveStart) }
            CardDivider()
            ChoiceRow(stringResource(R.string.org_edit_leave_ends), months, d.endMonth.toString(), "$tag.end", enabled) { it.toIntOrNull()?.let(actions.leaveEnd) }
            CardDivider()
            Text(
                stringResource(R.string.org_leave_year_value, monthLong(d.startMonth), monthLong(d.endMonth)),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("$tag.year"),
            )
            CardDivider()
            SwitchRow(stringResource(R.string.org_leave_carry), d.carriesOver, "$tag.carry", enabled, stringResource(R.string.org_edit_leave_carry_detail)) { actions.leave(d.copy(carriesOver = it)) }
            if (d.carriesOver) {
                EditField(stringResource(R.string.org_leave_carry_max), d.maxCarry, "$tag.carryMax", enabled, KeyboardType.Decimal) { actions.leave(d.copy(maxCarry = it)) }
            }
        }
    }
    if (d.carriesOver) item { SettingsFooter(stringResource(R.string.org_edit_leave_carry_blank, stored.suggestedMaxCarry)) }
    item { GroupTitle(stringResource(R.string.org_leave_region)) }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_region_help)) }
    item {
        SettingsCard {
            val title = stored.regions.firstOrNull { it.id == d.regionId }?.title ?: stored.savedRegionTitle.orEmpty()
            Text(
                stringResource(R.string.org_edit_leave_region_syncs), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag("$tag.regionSyncs"),
            )
            if (stored.regions.isEmpty()) {
                Text(
                    stringResource(R.string.org_edit_no_regions), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("$tag.noRegions"),
                )
            } else {
                ChoiceRow(stringResource(R.string.org_edit_leave_region), stored.regions, d.regionId, "$tag.region", enabled, chosenTitle = title.ifEmpty { null }) { actions.leave(d.copy(regionId = it)) }
            }
            if (title.isNotEmpty()) {
                Text(
                    stringResource(R.string.org_edit_leave_region_current, title), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("$tag.regionCurrent"),
                )
            }
        }
    }
}

// MARK: Payment runs & timesheets

private fun LazyListScope.payRunsPage(settings: OrganisationSettings, edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val d = edit.payRuns ?: base.payRuns ?: return
    val enabled = edit.saving == null
    val weekdays = edit.payChoices?.weekdays.orEmpty()
    // iOS `atAGlanceCard` (`currentRunLine` over the unsaved choices): the read-only page's card, from the draft.
    item { GroupTitle(stringResource(R.string.org_pay_at_a_glance)) }
    item {
        SettingsCard {
            val line = when (val glance = edit.payRunGlance) {
                is PayRunGlance.Current -> stringResource(R.string.org_pay_current, glance.label)
                PayRunGlance.NotConfigured -> stringResource(R.string.org_pay_not_configured)
                PayRunGlance.RulesUnavailable -> stringResource(R.string.engine_failed)
                null -> ""
            }
            Text(
                line,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                color = if (edit.payRunGlance == PayRunGlance.RulesUnavailable) PPInk.RedText else PPInk.Ink,
                modifier = Modifier.padding(16.dp).testTag("$tag.current"),
            )
        }
    }
    item { SettingsFooter(stringResource(R.string.org_edit_pay_intro)) }
    item { GroupTitle("1. " + stringResource(R.string.org_pay_how)) }
    item {
        // iOS `paymentRunModeButton`: the two ways to run pay; choosing one asks `paymentRunSettingsAfterModeChange`.
        Column(Modifier.padding(horizontal = 16.dp)) {
            RunModeOption(
                stringResource(R.string.org_pay_mode_ranges), stringResource(R.string.org_pay_mode_ranges_description),
                stringResource(R.string.org_pay_mode_ranges_example), d.runMode == RUN_DATE_RANGES, "$tag.mode.$RUN_DATE_RANGES", enabled,
            ) { actions.payRunMode(RUN_DATE_RANGES) }
            Spacer(Modifier.heightIn(min = 10.dp))
            RunModeOption(
                stringResource(R.string.org_pay_mode_recurring), stringResource(R.string.org_pay_mode_recurring_description),
                stringResource(R.string.org_pay_mode_recurring_example), d.runMode == RUN_RECURRING, "$tag.mode.$RUN_RECURRING", enabled,
            ) { actions.payRunMode(RUN_RECURRING) }
        }
    }
    item { GroupTitle("2. " + stringResource(R.string.org_pay_periods)) }
    item {
        SettingsCard {
            if (d.runMode == RUN_RECURRING) {
                ChoiceRow(stringResource(R.string.org_pay_start_day), weekdays, d.recurringStart, "$tag.start", enabled) { actions.payRuns(d.copy(recurringStart = it)) }
                CardDivider()
                ChoiceRow(stringResource(R.string.org_pay_end_day), weekdays, d.recurringEnd, "$tag.end", enabled) { actions.payRuns(d.copy(recurringEnd = it)) }
            } else {
                d.ranges.forEachIndexed { index, (start, end) ->
                    if (index > 0) CardDivider()
                    Text(stringResource(R.string.org_pay_run_n, index + 1), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
                    fun withRange(pair: Pair<String, String>) = d.copy(ranges = d.ranges.toMutableList().also { it[index] = pair })
                    NumberText(stringResource(R.string.org_edit_pay_start), start, "$tag.run.$index.start", enabled) { actions.payRuns(withRange(it to end)) }
                    NumberText(stringResource(R.string.org_edit_pay_end), end, "$tag.run.$index.end", enabled) { actions.payRuns(withRange(start to it)) }
                }
            }
        }
    }
    item { GroupTitle("3. " + stringResource(R.string.org_pay_day)) }
    item {
        SettingsCard {
            // The payment date setting goes with the run mode (`paymentRunSettingsAfterModeChange`); shown by its rows.
            if (d.payDateMode == "specific_dates") {
                repeat(maxOf(d.ranges.size, d.paymentDates.size)) { index ->
                    NumberText(stringResource(R.string.org_pay_date_n, index + 1), d.paymentDates.getOrElse(index) { "" }, "$tag.payDate.$index", enabled) { actions.paymentDate(index, it) }
                }
            } else {
                ChoiceRow(stringResource(R.string.org_pay_day), weekdays, d.recurringPayDay, "$tag.payDay", enabled, onPick = actions.recurringPayDay)
            }
        }
    }
    // iOS `timesheetSubmissionSection`: when timesheets are due and when people are reminded, for each run.
    item { GroupTitle("4. " + stringResource(R.string.org_edit_deadline_title)) }
    item { SettingsFooter(stringResource(if (d.runMode == RUN_RECURRING) R.string.org_edit_deadline_intro_recurring else R.string.org_edit_deadline_intro_ranges)) }
    item {
        SettingsCard {
            val deadlines = edit.deadlines
            val rows = deadlines?.value.orEmpty()
            if (rows.isEmpty()) {
                Text(
                    stringResource(if (deadlines != null && deadlines.value == null) R.string.engine_failed else R.string.org_edit_deadline_empty),
                    style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(16.dp).testTag("$tag.deadlines.empty"),
                )
            }
            rows.forEachIndexed { index, row ->
                if (index > 0) CardDivider()
                DeadlineRowEditor(row, index, d.runMode == RUN_RECURRING, weekdays, edit.cutOffTimes.orEmpty(), enabled, actions, "$tag.deadline.$index")
            }
        }
    }
    item { GroupTitle("5. " + stringResource(R.string.org_pay_line_manager)) }
    item {
        SettingsCard {
            ReminderRow(edit.payChoices?.reminderDays.orEmpty(), d.reminderDays, "$tag.reminder", enabled) { actions.payRuns(d.copy(reminderDays = it)) }
        }
    }
    edit.reminderSummary?.let { item { SettingsFooter(it, "$tag.reminderSummary") } }
    item { GroupTitle("6. " + stringResource(R.string.org_pay_note)) }
    item { SettingsCard { EditField(stringResource(R.string.org_pay_note), d.note, "$tag.note", enabled, singleLine = false) { actions.payRuns(d.copy(note = it)) } } }
    item { GroupTitle("7. " + stringResource(R.string.org_pay_paye)) }
    item {
        SettingsCard {
            Text(settings.payRuns.payeHelp, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
            NumberText(stringResource(R.string.org_pay_paye), d.payePayday, "$tag.paye", enabled) { actions.payRuns(d.copy(payePayday = it)) }
        }
    }
    item { SettingsFooter(stringResource(R.string.org_edit_paye_short_month)) }
    item { SettingsFooter(stringResource(R.string.org_edit_paye_next)) }
}

// MARK: Rows

private const val RUN_DATE_RANGES = "date_ranges"
private const val RUN_RECURRING = "recurring_timeframe"

/**
 * iOS `paymentRunModeButton`: a circle (filled with a tick when chosen), the title, what it means and an example; the
 * chosen one on a light brand fill with a faint brand outline, the other on the card with none.
 */
@Composable
private fun RunModeOption(title: String, description: String, example: String, selected: Boolean, tag: String, enabled: Boolean, onPick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(if (selected) PPColor.Brand.copy(alpha = 0.08f) else PPInk.Card)
            .border(1.dp, if (selected) PPColor.Brand.copy(alpha = 0.35f) else Color.Transparent, shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
            .padding(12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (selected) PPColor.Brand else PPInk.Ink2, modifier = Modifier.padding(top = 1.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = 3.dp))
            Text(example, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

@Composable
private fun EditField(
    label: String,
    value: String,
    tag: String,
    enabled: Boolean,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    padded: Boolean = true,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        enabled = enabled,
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
        modifier = (if (padded) Modifier.padding(horizontal = 16.dp, vertical = 6.dp) else Modifier).fillMaxWidth().testTag(tag),
    )
}

/** A whole-number field kept as typed; the rulebook checks it on Save. */
@Composable
private fun NumberText(label: String, value: String, tag: String, enabled: Boolean, onChange: (String) -> Unit) =
    EditField(label, value, tag, enabled, KeyboardType.Number, onChange = onChange)

/**
 * A number of the working-hours policy. The text is kept as typed; the policy gets a number when it is one, else the
 * text, which `validatePayrollTimePolicy` refuses.
 */
@Composable
private fun NumberField(label: String, value: JsonElement?, tag: String, enabled: Boolean, onChange: (JsonElement) -> Unit) {
    val stored = (value as? JsonPrimitive)?.content.orEmpty()
    var text by remember { mutableStateOf(stored) }
    LaunchedEffect(stored) { if (typedNumber(text) != value) text = stored }
    EditField(label, text, tag, enabled, KeyboardType.Decimal) {
        text = it
        onChange(typedNumber(it))
    }
}

internal fun typedNumber(text: String): JsonPrimitive {
    val t = text.trim()
    return t.toLongOrNull()?.let(::JsonPrimitive) ?: t.toDoubleOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(t)
}

@Composable
private fun SwitchRow(title: String, on: Boolean, tag: String, enabled: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    // One switch named by its title and subtitle (iOS `Toggle`); the whole row is the tap target, 48 dp at least.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    choices: List<OrgChoice>,
    selected: String,
    tag: String,
    enabled: Boolean,
    /** What to show for a saved value that is not one of [choices]. */
    chosenTitle: String? = null,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled && choices.isNotEmpty()) { open = true }
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            Spacer(Modifier.width(12.dp).weight(1f))
            Text(choices.firstOrNull { it.id == selected }?.title ?: chosenTitle ?: stringResource(R.string.org_edit_choose), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { c ->
                DropdownMenuItem(text = { Text(c.title) }, onClick = { open = false; onPick(c.id) }, modifier = Modifier.testTag("$tag.${c.id}"))
            }
        }
    }
}

/** One run's timesheet deadline and reminder (iOS `timesheetRowEditor`). [times] are the half-hour choices; a stored time in between still shows. */
@Composable
private fun DeadlineRowEditor(
    row: SheetDeadlineRow,
    index: Int,
    weekly: Boolean,
    weekdays: List<OrgChoice>,
    times: List<OrgChoice>,
    pageEnabled: Boolean,
    actions: OrgEditActions,
    tag: String,
) {
    val enabled = pageEnabled && row.paidOn != null
    val monthDays = remember { (1..31).map { OrgChoice(it.toString(), it.toString()) } }
    val paid = row.paidOn
    Column(Modifier.padding(top = 10.dp).testTag(tag)) {
        if (!weekly) {
            Text(stringResource(R.string.org_pay_run_n, index + 1), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Text(
            when {
                paid == null -> stringResource(R.string.org_edit_deadline_no_date)
                weekly -> stringResource(R.string.org_edit_deadline_paid_every, paid)
                else -> stringResource(R.string.org_edit_deadline_paid_on, paid)
            },
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 16.dp).testTag("$tag.paid"),
        )
        val by = stringResource(R.string.org_edit_deadline_by)
        val send = stringResource(R.string.org_edit_deadline_notify)
        if (weekly) {
            ChoiceRow(by, weekdays, row.deadlineWeekday, "$tag.day", enabled) { actions.deadline(index, SheetDeadlineEdit(deadlineWeekday = it)) }
        } else {
            ChoiceRow(by, monthDays, row.deadlineDay.toString(), "$tag.day", enabled) { actions.deadline(index, SheetDeadlineEdit(deadlineDay = it.toIntOrNull())) }
        }
        ChoiceRow(stringResource(R.string.org_edit_deadline_time), times, row.deadlineMinutes.toString(), "$tag.time", enabled, chosenTitle = row.deadlineTime) {
            actions.deadline(index, SheetDeadlineEdit(deadlineMinutes = it.toIntOrNull()))
        }
        if (weekly) {
            ChoiceRow(send, weekdays, row.notifyWeekday, "$tag.notifyDay", enabled) { actions.deadline(index, SheetDeadlineEdit(notifyWeekday = it)) }
        } else {
            ChoiceRow(send, monthDays, row.notifyDay.toString(), "$tag.notifyDay", enabled) { actions.deadline(index, SheetDeadlineEdit(notifyDay = it.toIntOrNull())) }
        }
        ChoiceRow(stringResource(R.string.org_edit_deadline_notify_time), times, row.notifyMinutes.toString(), "$tag.notifyTime", enabled, chosenTitle = row.notifyTime) {
            actions.deadline(index, SheetDeadlineEdit(notifyMinutes = it.toIntOrNull()))
        }
        if (row.preview.isNotEmpty()) {
            Text(row.preview, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("$tag.preview"))
        }
        if (row.customised) {
            TextButton(onClick = { actions.deadlineReset(index) }, enabled = enabled, modifier = Modifier.padding(horizontal = 8.dp).testTag("$tag.reset")) {
                Text(stringResource(R.string.org_edit_deadline_reset))
            }
        } else {
            Text(
                stringResource(R.string.org_edit_deadline_auto), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("$tag.auto"),
            )
        }
    }
}

@Composable
private fun ReminderRow(options: List<Int>, selected: Int, tag: String, enabled: Boolean, onPick: (Int) -> Unit) {
    val choices = options.map { OrgChoice(it.toString(), pluralStringResource(R.plurals.org_edit_pay_reminder_days, it, it)) }
    ChoiceRow(stringResource(R.string.org_pay_line_manager), choices, selected.toString(), tag, enabled) { id -> id.toIntOrNull()?.let(onPick) }
}
