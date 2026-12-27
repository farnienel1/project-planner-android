package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import us.projectplanner.android.data.SheetDeadlineEdit
import us.projectplanner.android.data.SheetDeadlineRow
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.rememberFollowingText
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.UnfoldMore
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.focus.onFocusChanged
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.theme.PPColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.Dp
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.OrgChoice
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.rulebook.CompanyLogoCopy
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.OnNavyCircleButton
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SaveNoteLine
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.SettingsText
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
 * and (Warnings) settings that could be read ([OrgSettingsEditBase.warnings]).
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
    val companyAbbreviation: (String) -> Unit = {},
    /** "Upload logo": the photo picker. */
    val pickLogoPhoto: () -> Unit = {},
    /** iOS "Upload PDF": the file picker for a PDF. */
    val pickLogoPdf: () -> Unit = {},
    val removeLogo: () -> Unit = {},
    /** "Clear selection": the picked file goes, the saved logo is back. */
    val clearPickedLogo: () -> Unit = {},
    val currency: (String) -> Unit = {},
    val hoursField: (List<String>, JsonElement) -> Unit = { _, _ -> },
    val hoursFrom: (String) -> Unit = {},
    /** "Same setup as Saturday" on Sunday. */
    val sundaySameAsSaturday: (Boolean) -> Unit = {},
    /** "Same as Monday–Friday" on `saturday` / `sunday`. */
    val weekendSameAsWeekday: (String, Boolean) -> Unit = { _, _ -> },
    /** + (true) or − on that day's "Counts as". */
    val weekendCountsAsStep: (String, Boolean) -> Unit = { _, _ -> },
    val openSchedule: () -> Unit = {},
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
    /** Step 3 chose how the payment date is set (`specific_dates` / `recurring_date`). */
    val payDateMode: (String) -> Unit = {},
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
    /** Warnings opened from the Warnings page: a save goes back to it (iOS `onSaved`). */
    closesWhenSaved: Boolean = false,
    /** [OrgSettingsEditController.unsaved], asked while a notice's page covers this one. */
    stillUnsaved: () -> Boolean = { true },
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
    // Whether the day being asked for is for changed hours, or for the ones in use ("Schedule change" with nothing changed).
    var scheduleChanged by rememberSaveable { mutableStateOf(false) }
    var askCancel by rememberSaveable { mutableStateOf(false) }
    // Android ended the app over a question about changed hours: they are gone, so it goes too. "Apply from today" would close it and
    // save nothing, and Schedule would schedule the hours in use (known issue #1546).
    val nothingToApply = !dirty && (askApply || askSchedule && scheduleChanged)
    LaunchedEffect(nothingToApply) {
        if (!nothingToApply) return@LaunchedEffect
        askApply = false
        askSchedule = false
    }
    // Warnings' full exclusion list (iOS pushes `WarningExcludedUsersPickerView`): drawn over the page, the draft kept.
    var picking by rememberSaveable { mutableStateOf(false) }
    var askItem by rememberSaveable { mutableStateOf(false) }
    // iOS closes Currency and Company details once they are saved (`dismiss()`; Company details after 0.6 s of "Saved."),
    // and Warnings when it was opened from the Warnings page ([closesWhenSaved], iOS `onSaved`).
    // Only a Save pressed on this visit closes the page: a note left by an earlier one does not.
    var closeWhenSaved by rememberSaveable { mutableStateOf(false) }
    val savedNow = edit.saving == null && edit.notes[page] == OrgNote.Saved && !dirty
    LaunchedEffect(closeWhenSaved, savedNow) {
        if (!closeWhenSaved || !savedNow) return@LaunchedEffect
        if (section == OrgSection.Company) delay(COMPANY_SAVED_MILLIS)
        onBack()
    }
    // iOS: Working hours saved or scheduled goes back to the page before. What was saved before this page opened doesn't count.
    val hoursSavedBefore = remember { edit.hoursSaves }
    LaunchedEffect(edit.hoursSaves) { if (section == OrgSection.Hours && edit.hoursSaves != hoursSavedBefore) onBack() }
    UnsavedLeaveGuard(dirty = dirty, onLeave = { actions.discard(); onBack() }, onDiscard = { actions.discard() }, stillUnsaved = stillUnsaved) { back ->
        val choosing = section == OrgSection.Warnings && picking
        if (choosing) {
            BackHandler { picking = false }
            ExcludedUsersPicker(
                excluded = (edit.warnings ?: base.warnings)?.excluded.orEmpty(),
                people = people,
                enabled = edit.saving == null,
                onChange = actions.excluded,
                onBack = { picking = false },
            )
        }
        // iOS pushes that list, so the page under it stays where it was scrolled to.
        PageUnderSheet(covered = choosing) {
            // iOS Currency: "Save currency" stands at the end of the page, with no bar under it.
            val saveInPage = section == OrgSection.Currency
            // iOS says nothing after these pages' Save: it turns grey (known issue #942).
            val note = edit.notes[page]?.takeUnless { it == OrgNote.Saved && section in SilentSaves }
            // iOS says every answer at the end of the page. Here one that did not go through stands over a Save that stays in sight.
            val overSave = !saveInPage && note != null && note != OrgNote.Saved
            val saveBar: @Composable () -> Unit = {
                    // Waiting for the server (known issue #128): no "Saving…" spinner; Save stays off until the server answers.
                    val waiting = edit.notes[page] is OrgNote.WaitingForServer
                    // Company details: off while a picked logo is still copied or checked, so Save never drops it, and while a
                    // new country has no region picked (iOS `regionBlocksSave`).
                    val picking = page == OrgSettingsSave.Company && (edit.logoChecking || edit.companyChoices?.regionBlocksSave == true)
                    StickySaveBar(
                        // Working hours: off while the rulebook refuses the draft (iOS `isFormValid`); its sentence is on the page.
                        dirty = dirty && !waiting && !picking && !(page == OrgSettingsSave.Hours && edit.hoursPreview?.error != null),
                        saving = edit.saving == page && !waiting,
                        onSave = {
                            closeWhenSaved = section == OrgSection.Company || section == OrgSection.Currency || closesWhenSaved
                            if (page == OrgSettingsSave.Hours) askApply = true else actions.save(page)
                        },
                        tag = "$tag.save",
                        blockedMessage = blocked,
                        title = stringResource(if (saveInPage) R.string.org_edit_save_currency else R.string.own_save),
                        inPage = saveInPage,
                        // iOS: Working hours and Currency have a Save of their own, without the bar's sentence.
                        tellsWhatSaveDoes = !waiting && section != OrgSection.Hours && section != OrgSection.Currency,
                        said = if (overSave) ({ NoteLine(note, page, "$tag.note", edit.logoWords, side = 0.dp) }) else null,
                    )
            }
            WithSaveBar(bar = { if (!saveInPage) saveBar() }) {
                // iOS: only the Warnings page has the navy header with its subtitle; the others the flat bar.
                val navyHeader = section == OrgSection.Warnings
                PPPage(
                    plainBar = !navyHeader,
                    header = { if (navyHeader) OrgWarningsHeading(tag) },
                    title = stringResource(section.titleRes()),
                    tag = tag,
                    onBack = back,
                    actions = {
                        if (section == OrgSection.Schedule && edit.saving == null) {
                            OnNavyCircleButton(
                                36.dp, "$tag.addItem", onClick = { actions.newItem(""); askItem = true },
                                label = stringResource(R.string.org_edit_add_item_title), glyph = Icons.Rounded.Add,
                            )
                        }
                    },
                ) {
                    when (section) {
                        OrgSection.Company -> companyPage(edit, base, actions, tag, settings)
                        OrgSection.Currency -> currencyPage(edit, base, actions, tag)
                        OrgSection.Hours -> hoursPage(settings, edit, base, actions, tag, edit.gates[OrgSettingsSave.Hours], dirty = dirty, onSchedule = { actions.openSchedule(); scheduleChanged = dirty; askSchedule = true }, onCancel = { askCancel = true })
                        OrgSection.Schedule -> schedulePage(edit, base, actions, tag)
                        OrgSection.CutOff -> cutOffPage(settings, edit, base, actions, tag)
                        OrgSection.PayRuns -> payRunsPage(settings, edit, base, actions, tag)
                        OrgSection.Warnings -> warningsPage(settings, edit, base, actions, tag, people, onOpenList = { picking = true }, onSetUpRuns = { onOpenSection(OrgSection.PayRuns) })
                        OrgSection.Leave -> leavePage(edit, base, actions, tag)
                    }
                    if (note != null && !overSave) item { NoteLine(note, page, "$tag.note", edit.logoWords) }
                    if (saveInPage) item { saveBar() }
                }
                AbbreviationLimit(edit.abbreviationLimits)
            }
        }
    }
    if (askApply && !nothingToApply) {
        AlertDialog(
            onDismissRequest = { askApply = false },
            title = { Text(stringResource(R.string.org_edit_apply_title)) },
            text = { Text(stringResource(R.string.org_edit_apply_message)) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { askApply = false; actions.save(OrgSettingsSave.Hours) }, modifier = Modifier.testTag("$tag.applyFromToday")) {
                        Text(stringResource(R.string.org_edit_apply_today))
                    }
                    TextButton(onClick = { askApply = false; actions.openSchedule(); scheduleChanged = true; askSchedule = true }, modifier = Modifier.testTag("$tag.scheduleForLaterDate")) {
                        Text(stringResource(R.string.org_edit_apply_later))
                    }
                    TextButton(onClick = { askApply = false }, modifier = Modifier.testTag("$tag.cancelApply")) {
                        Text(stringResource(R.string.org_edit_cancel))
                    }
                }
            },
        )
    }
    if (askItem) {
        val close = { askItem = false; actions.newItem("") }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.org_edit_add_item_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.org_edit_add_item_message), modifier = Modifier.padding(bottom = 12.dp).testTag("$tag.addItemMessage"))
                    EditField(stringResource(R.string.org_edit_new_item), edit.newItem, "$tag.newItem", enabled = true, padded = false, onChange = actions.newItem)
                }
            },
            confirmButton = {
                TextButton(onClick = { askItem = false; actions.addItem() }, enabled = edit.newItem.isNotBlank(), modifier = Modifier.testTag("$tag.add")) {
                    Text(stringResource(R.string.org_edit_add))
                }
            },
            dismissButton = { TextButton(onClick = close, modifier = Modifier.testTag("$tag.addItemCancel")) { Text(stringResource(R.string.org_edit_cancel)) } },
        )
    }
    if (askSchedule && !nothingToApply) ScheduleHoursDialog(edit, actions, tag, onDismiss = { askSchedule = false })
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
    OrgSection.Schedule -> R.string.org_schedule_section
    OrgSection.Warnings -> R.string.org_warnings
    OrgSection.CutOff -> R.string.org_material_cut_off
    OrgSection.PayRuns -> R.string.org_payment_runs
}

/** The pages whose iPhone twin only greys its Save once saved (`OrganisationInvoicingSettingsView` and its like). */
private val SilentSaves = setOf(OrgSection.PayRuns, OrgSection.CutOff, OrgSection.Leave, OrgSection.Schedule)

@Composable
private fun NoteLine(note: OrgNote, page: OrgSettingsSave, tag: String, logoWords: CompanyLogoCopy?, side: Dp = 20.dp) {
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
        OrgNote.NotAllowed -> SaveNoteLine(stringResource(R.string.org_edit_not_allowed), ok = false, tag = tag, side = side)
        OrgNote.RulesUnavailable -> SaveNoteLine(stringResource(R.string.engine_failed), ok = false, tag = tag, side = side)
        // Schedule options: iOS "Not saved" alert's sentence, with the reason after it.
        is OrgNote.Failed -> SaveNoteLine(if (page == OrgSettingsSave.Schedule) stringResource(R.string.org_schedule_not_saved, note.message) else note.message, ok = false, tag = tag, side = side)
        // The logo's upload or link failed; Storage may give no words (iOS shows `error.localizedDescription`).
        is OrgNote.LogoFailed -> {
            val fallback = logoWords?.saveFailed ?: stringResource(R.string.engine_failed)
            SaveNoteLine(note.message.ifBlank { fallback }, ok = false, tag = tag, side = side)
        }
        is OrgNote.WaitingForServer -> ServerWaitNote(if (note.red) ServerWaitState.NOT_CONFIRMED else ServerWaitState.WAITING, tag, Modifier.padding(horizontal = side, vertical = 4.dp))
    }
}

/** Why [page] was not saved, in [NoteLine]'s words, for the app to say once the page's model has gone; [about]: the page's title. Null: it was saved. */
internal fun OrgNote.lateReason(page: OrgSettingsSave, about: String?): LateReason? = when (this) {
    OrgNote.Saved, is OrgNote.WaitingForServer -> null
    OrgNote.NotAllowed -> LateReason.Own(R.string.org_edit_not_allowed, about)
    OrgNote.RulesUnavailable -> LateReason.NoRules(about)
    // Its sentence names the page already.
    is OrgNote.Failed -> if (page == OrgSettingsSave.Schedule) LateReason.Own(R.string.org_schedule_not_saved, detail = message) else LateReason.Words(message, about)
    is OrgNote.LogoFailed -> if (message.isBlank()) LateReason.NoRules(about) else LateReason.Words(message, about)
}

// MARK: Company details

/** iOS `showAbbreviationLimitToast`: 1.4 seconds at the top, under the bar, each time more is typed than the abbreviation keeps. */
@Composable
private fun AbbreviationLimit(times: Int) {
    var seen by rememberSaveable { mutableIntStateOf(times) }
    if (times == seen) return
    LaunchedEffect(times) {
        delay(ABBREVIATION_LIMIT_MILLIS)
        seen = times
    }
    Box(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 72.dp), contentAlignment = Alignment.TopCenter) {
        Text(
            stringResource(R.string.company_details_abbreviation_limit),
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(PPColor.Navy.copy(alpha = 0.94f)).padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }.testTag("orgSettings.company.abbreviationLimit"),
        )
    }
}

private const val ABBREVIATION_LIMIT_MILLIS = 1_400L

/** iOS `CompanyDetailsEditView.save`: how long "Saved." is read before the page closes. */
private const val COMPANY_SAVED_MILLIS = 600L

private fun LazyListScope.companyPage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String, settings: OrganisationSettings) {
    val d = edit.company ?: base.company
    val enabled = edit.saving == null
    val choices = edit.companyChoices
    item { GroupTitle(stringResource(R.string.company_details_name_title)) }
    item {
        SettingsCard { EditField(stringResource(R.string.org_company_name), d.name, "$tag.name", enabled) { actions.company(d.copy(name = it)) } }
    }
    item { GroupTitle(stringResource(R.string.company_details_abbreviation_title)) }
    item {
        // iOS `handleAbbreviationTyping`: the rulebook's `normalizeDocumentAbbreviation` while typing.
        SettingsCard { EditField(stringResource(R.string.org_company_abbreviation), d.abbreviation, "$tag.abbreviation", enabled, capitals = true, shownAs = edit.abbreviationShown) { actions.companyAbbreviation(it) } }
    }
    item { SettingsFooter(stringResource(R.string.company_details_abbreviation_footer)) }
    item { GroupTitle(stringResource(R.string.company_details_office_title)) }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_edit_office_toggle), d.hasOfficeAddress, "$tag.hasOffice", enabled) { actions.company(d.copy(hasOfficeAddress = it)) }
            CardDivider()
            ChoiceRow(stringResource(R.string.org_company_country), choices?.countries.orEmpty(), d.countryCode, "$tag.country", enabled, valueColor = MenuBlue, onPick = actions.companyCountry)
            CardDivider()
            val regions = choices?.regions
            if (regions != null && regions.isEmpty()) {
                // iOS: this sentence alone, with no row to pick from.
                Text(
                    stringResource(R.string.org_edit_no_regions), style = SettingsText.Footnote, color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag("$tag.region"),
                )
            } else {
                ChoiceRow(stringResource(R.string.org_company_region), regions.orEmpty(), d.regionId, "$tag.region", enabled, valueColor = MenuBlue) { actions.company(d.copy(regionId = it)) }
            }
            choices?.regionPrompt?.let { SettingsFooter(it, "$tag.regionPrompt", if (choices.regionBlocksSave) PPInk.RedText else PPInk.Ink2) }
            if (d.hasOfficeAddress) {
                CardDivider()
                EditField(stringResource(R.string.org_edit_line1), d.line1, "$tag.line1", enabled) { actions.company(d.copy(line1 = it)) }
                EditField(stringResource(R.string.org_edit_line2), d.line2, "$tag.line2", enabled) { actions.company(d.copy(line2 = it)) }
                EditField(stringResource(R.string.org_edit_city), d.city, "$tag.city", enabled) { actions.company(d.copy(city = it)) }
                EditField(stringResource(R.string.org_edit_county), d.county, "$tag.county", enabled) { actions.company(d.copy(county = it)) }
                // iOS `UKPostcodeText.inputValue` while typing: the rulebook's `postcodeInputValue`.
                EditField(stringResource(R.string.org_edit_postcode), d.postcode, "$tag.postcode", enabled, capitals = true, shownAs = edit.postcodeShown) { actions.companyPostcode(it) }
            } else choices?.mapDefault?.let {
                CardDivider()
                Text(
                    it, style = SettingsText.Footnote, color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag("$tag.mapDefault"),
                )
            }
        }
    }
    item { SettingsFooter(stringResource(R.string.company_details_office_footer)) }
    companyLogoSection(edit, actions, tag, settings, enabled)
}

// MARK: Currency

private fun LazyListScope.currencyPage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val chosen = edit.currency ?: base.currencyCode
    val options = edit.currencies ?: return
    item { GroupTitle(stringResource(R.string.org_currency_organisation)) }
    item {
        // iOS: one menu, "£ GBP — Pound sterling", with no name beside it (it is read out).
        SettingsCard {
            ChoiceRow(
                stringResource(R.string.org_currency_section), options.map { OrgChoice(it.code, "${it.symbol} ${it.code} — ${it.title}") }, chosen, "$tag.option",
                enabled = edit.saving == null, valueColor = MenuBlue, titleShown = false, onPick = actions.currency,
            )
        }
    }
    item { SettingsFooter(stringResource(R.string.org_currency_footer), "$tag.footer") }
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

// MARK: Schedule options

/** iOS `MyScheduleGeneralOptionsView`: the intro, the three standard options, then the company's own ones. "+" is in the bar. */
private fun LazyListScope.schedulePage(edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val d = edit.schedule ?: base.scheduleOptions
    val enabled = edit.saving == null
    item {
        SettingsCard(Modifier.padding(top = 16.dp)) {
            Text(
                stringResource(R.string.org_schedule_intro), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag("$tag.intro"),
            )
        }
    }
    item { GroupTitle(stringResource(R.string.org_schedule_additional)) }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_edit_office), d.showOffice, "$tag.office", enabled) { actions.schedule(d.copy(showOffice = it)) }
            CardDivider()
            SwitchRow(stringResource(R.string.org_edit_wfh), d.showWorkingFromHome, "$tag.wfh", enabled) { actions.schedule(d.copy(showWorkingFromHome = it)) }
            CardDivider()
            SwitchRow(stringResource(R.string.org_edit_site_survey), d.showSiteSurvey, "$tag.siteSurvey", enabled) { actions.schedule(d.copy(showSiteSurvey = it)) }
        }
    }
    if (d.customItems.isEmpty()) return
    item { GroupTitle(stringResource(R.string.org_schedule_custom)) }
    item {
        SettingsCard {
            d.customItems.forEachIndexed { index, item ->
                if (index > 0) CardDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SwitchRow(item, d.customItemEnabled[item] ?: true, "$tag.custom.$index", enabled) { actions.schedule(d.copy(customItemEnabled = d.customItemEnabled + (item to it))) }
                    }
                    IconButton(onClick = { actions.removeItem(item) }, enabled = enabled, modifier = Modifier.padding(end = 6.dp).testTag("$tag.custom.$index.remove")) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.org_edit_remove_item, item), tint = PPInk.RedText)
                    }
                }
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
            ChoiceRow(stringResource(R.string.org_cut_off_time), edit.cutOffTimes.orEmpty(), d.minutes?.toString().orEmpty(), "$tag.time", choosing, chosenTitle = time, valueColor = MenuBlue) {
                actions.cutOff(d.copy(minutes = it.toIntOrNull() ?: d.minutes))
            }
        }
    }
    item { SettingsFooter(if (d.on) stringResource(R.string.org_cut_off_footer_on, time) else stringResource(R.string.org_cut_off_footer_off), "$tag.footer") }
    item {
        SettingsCard {
            SwitchRow(stringResource(R.string.org_cut_off_saturday), d.saturday, "$tag.saturday", choosing, stringResource(R.string.org_cut_off_saturday_subtitle)) { actions.cutOff(d.copy(saturday = it)) }
            CardDivider()
            SwitchRow(stringResource(R.string.org_cut_off_sunday), d.sunday, "$tag.sunday", choosing, stringResource(R.string.org_cut_off_sunday_subtitle)) { actions.cutOff(d.copy(sunday = it)) }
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
    item {
        SettingsCard {
            EditField(
                stringResource(R.string.org_leave_days_per_year), d.days, "$tag.days", enabled, KeyboardType.Decimal,
                example = stringResource(R.string.org_edit_leave_days_example), unit = stringResource(R.string.org_edit_leave_days_unit),
            ) { actions.leave(d.copy(days = it)) }
        }
    }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_half_days)) }
    item { GroupTitle(stringResource(R.string.org_leave_year)) }
    item { SettingsFooter(stringResource(R.string.org_edit_leave_year_help)) }
    item {
        SettingsCard {
            LeaveYearMonths(d.startMonth, d.endMonth, tag, enabled, actions)
            CardDivider()
            Text(
                stringResource(R.string.org_leave_year_value, monthLong(d.startMonth), monthLong(d.endMonth)),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag("$tag.year"),
            )
            CardDivider()
            SwitchRow(stringResource(R.string.org_leave_carry), d.carriesOver, "$tag.carry", enabled, stringResource(R.string.org_edit_leave_carry_detail)) { actions.leave(d.copy(carriesOver = it)) }
            if (d.carriesOver) {
                EditField(stringResource(R.string.org_leave_carry_max), d.maxCarry, "$tag.carryMax", enabled, KeyboardType.Decimal, example = stored.suggestedMaxCarry) { actions.leave(d.copy(maxCarry = it)) }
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
                modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, top = 12.dp).testTag("$tag.regionSyncs"),
            )
            if (stored.regions.isEmpty()) {
                Text(
                    stringResource(R.string.org_edit_no_regions), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag("$tag.noRegions"),
                )
            } else {
                ChoiceRow(stringResource(R.string.org_edit_leave_region), stored.regions, d.regionId, "$tag.region", enabled, chosenTitle = title.ifEmpty { null }, valueColor = MenuBlue) { actions.leave(d.copy(regionId = it)) }
            }
            if (title.isNotEmpty()) {
                Text(
                    stringResource(R.string.org_edit_leave_region_current, title), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink,
                    modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, bottom = 12.dp).testTag("$tag.regionCurrent"),
                )
            }
        }
    }
}

// MARK: Payment runs & timesheets

private fun LazyListScope.payRunsPage(settings: OrganisationSettings, edit: OrgEditState, base: OrgSettingsEditBase, actions: OrgEditActions, tag: String) {
    val saved = base.payRuns ?: return
    val d = edit.payRuns ?: saved
    val enabled = edit.saving == null
    // Null: one of the rulebook's choices or words had no answer; the cards that need them say so.
    val choices = edit.payChoices
    val weekdays = choices?.weekdays.orEmpty()
    val weekly = d.runMode == RUN_RECURRING
    fun step(n: Int) = "$tag.step.$n"
    // iOS `atAGlanceCard` (`currentRunLine` over the unsaved choices).
    item { PayRunsGlanceCard(edit.payRunGlance, tag) }
    item { NumberedStep(1, stringResource(R.string.org_pay_how), stringResource(R.string.org_edit_pay_how_detail), step(1)) }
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
                stringResource(R.string.org_pay_mode_recurring_example), weekly, "$tag.mode.$RUN_RECURRING", enabled,
            ) { actions.payRunMode(RUN_RECURRING) }
        }
    }
    item {
        NumberedStep(
            2, stringResource(R.string.org_pay_periods),
            stringResource(if (weekly) R.string.org_edit_pay_periods_detail_recurring else R.string.org_edit_pay_periods_detail_ranges), step(2),
        )
    }
    item {
        SettingsCard {
            when {
                choices == null -> NoRulesLine("$tag.periods.noRules")
                weekly -> {
                    ChoiceRow(stringResource(R.string.org_pay_start_day), weekdays, d.recurringStart, "$tag.start", enabled, valueColor = MenuBlue) { actions.payRuns(d.copy(recurringStart = it)) }
                    ChoiceRow(stringResource(R.string.org_pay_end_day), weekdays, d.recurringEnd, "$tag.end", enabled, valueColor = MenuBlue) { actions.payRuns(d.copy(recurringEnd = it)) }
                    edit.payRunWeek?.let { WeeklyRunNote(it, "$tag.week") }
                }
                else -> {
                    d.ranges.forEachIndexed { index, (start, end) ->
                        if (index > 0) CardDivider()
                        fun withRange(pair: Pair<String, String>) = d.copy(ranges = d.ranges.toMutableList().also { it[index] = pair })
                        RunDaysRow(
                            index, choices.monthDays, start, end, "$tag.run.$index", enabled,
                            onStart = { actions.payRuns(withRange(it to end)) }, onEnd = { actions.payRuns(withRange(start to it)) },
                        )
                    }
                    when (val strip = edit.payRunStrip) {
                        is PayRunStrip.Days -> MonthStrip(strip.coverage, "$tag.strip")
                        PayRunStrip.RulesUnavailable -> NoRulesLine("$tag.strip.noRules")
                        null -> Unit
                    }
                }
            }
        }
    }
    item { NumberedStep(3, stringResource(R.string.org_pay_day), stringResource(R.string.org_edit_pay_day_detail), step(3)) }
    item {
        SettingsCard {
            // The payment date setting goes with the run mode (`paymentRunSettingsAfterModeChange`).
            PayDateModePicker(d.payDateMode, weekly, "$tag.dateMode", enabled, actions.payDateMode)
            when {
                choices == null -> NoRulesLine("$tag.payDay.noRules")
                d.payDateMode == PAY_SPECIFIC_DATES -> Column(Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(maxOf(d.ranges.size, d.paymentDates.size)) { index ->
                        DayBox(
                            stringResource(R.string.org_pay_date_n, index + 1), choices.monthDays, d.paymentDates.getOrElse(index) { "" },
                            "$tag.payDate.$index", enabled, Modifier.fillMaxWidth(),
                        ) { actions.paymentDate(index, it) }
                    }
                }
                else -> ChoiceRow(
                    stringResource(R.string.org_edit_pay_day_recurring), weekdays.map { it.copy(title = stringResource(R.string.org_pay_every, it.title)) },
                    d.recurringPayDay, "$tag.payDay", enabled, valueColor = MenuBlue, onPick = actions.recurringPayDay,
                )
            }
        }
    }
    // iOS `timesheetSubmissionSection`: when timesheets are due and when people are reminded, for each run.
    item {
        NumberedStep(
            4, stringResource(R.string.org_edit_deadline_title),
            stringResource(if (weekly) R.string.org_edit_deadline_intro_recurring else R.string.org_edit_deadline_intro_ranges), step(4),
        )
    }
    item {
        SettingsCard {
            val deadlines = edit.deadlines
            // A weekly run's rows are picked from the rulebook's weekdays.
            val rows = deadlines?.value.orEmpty().takeUnless { weekly && choices == null }.orEmpty()
            if (rows.isEmpty()) {
                ReasonOrRetry(
                    stringResource(if ((deadlines != null && deadlines.value == null) || (weekly && choices == null)) R.string.engine_failed else R.string.org_edit_deadline_empty),
                    "$tag.deadlines.empty", Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            rows.forEachIndexed { index, row ->
                if (index > 0) CardDivider()
                DeadlineRowEditor(row, index, weekly, weekdays, edit.cutOffTimes.orEmpty(), enabled, actions, "$tag.deadline.$index")
            }
        }
    }
    // iOS `lineManagerReminderSection`: every word is the rulebook's (§4.5, 1.78.0).
    item { NumberedStep(5, choices?.reminder?.label ?: stringResource(R.string.org_pay_line_manager), choices?.reminder?.help, step(5)) }
    item {
        SettingsCard {
            if (choices == null) NoRulesLine("$tag.reminder.noRules")
            else {
                ReminderRow(choices.reminder.daysLabel, choices.reminderDays, d.reminderDays, "$tag.reminder", enabled) { actions.payRuns(d.copy(reminderDays = it)) }
                edit.reminderSummary?.let {
                    Text(it, style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, bottom = 6.dp).testTag("$tag.reminderSummary"))
                }
                Text(
                    choices.reminder.adminNote, style = SettingsText.Footnote, color = PPInk.Ink2,
                    modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, bottom = 12.dp).testTag("$tag.reminderNote"),
                )
            }
        }
    }
    item { NumberedStep(6, stringResource(R.string.org_pay_note), stringResource(R.string.org_edit_pay_note_detail), step(6)) }
    item { SettingsCard { EditField(stringResource(R.string.org_pay_note), d.note, "$tag.note", enabled, singleLine = false, minLines = 4) { actions.payRuns(d.copy(note = it)) } } }
    item { NumberedStep(7, stringResource(R.string.org_pay_paye), settings.payRuns.payeHelp, step(7)) }
    item {
        if (choices == null) SettingsCard { NoRulesLine("$tag.paye.noRules") }
        else PayePaydayCard(settings.payRuns, choices, saved.payePayday, d.payePayday, "$tag.paye", enabled) { actions.payRuns(d.copy(payePayday = it)) }
    }
    // iOS: the check of the unsaved choices shows only while no save has said something itself.
    edit.payRunCheck?.takeIf { edit.notes[OrgSettingsSave.PayRuns] == null }?.let { item { PayRunCheckBox(it, "$tag.check") } }
}

// MARK: Rows

private const val RUN_DATE_RANGES = "date_ranges"
internal const val RUN_RECURRING = "recurring_timeframe"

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
    minLines: Int = 1,
    /** iOS `.textInputAutocapitalization(.characters)` with no autocorrection; else a sentence's capitals, as its fields have. */
    capitals: Boolean = false,
    /** Grey example shown in the empty box while it is typed in (iOS: the field's prompt). */
    example: String? = null,
    /** The word after the number ("days"). */
    unit: String? = null,
    /** What was typed, and how the rulebook writes it: shown at once. */
    shownAs: Pair<String, String>? = null,
    onChange: (String) -> Unit,
) {
    // As typed while it is typed in: what somebody else saved meanwhile never comes in between two keys.
    val typed = rememberFollowingText(value, enabled)
    LaunchedEffect(shownAs, typed.text) { if (shownAs != null && typed.text == shownAs.first) typed.type(shownAs.second) }
    OutlinedTextField(
        value = typed.text,
        onValueChange = { typed.type(it); onChange(it) },
        label = { Text(label) },
        placeholder = example?.let { { Text(it) } },
        suffix = unit?.let { { Text(it) } },
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            capitalization = if (capitals) KeyboardCapitalization.Characters else KeyboardCapitalization.Sentences,
            autoCorrectEnabled = if (capitals) false else null,
        ),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
        modifier = (if (padded) Modifier.padding(horizontal = SettingsCardInset, vertical = 6.dp) else Modifier).fillMaxWidth()
            .onFocusChanged { typed.focused(it.isFocused) }.testTag(tag),
    )
}

internal fun typedNumber(text: String): JsonPrimitive {
    val t = text.trim()
    return t.toLongOrNull()?.let(::JsonPrimitive) ?: t.toDoubleOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(t)
}

@Composable
internal fun SwitchRow(title: String, on: Boolean, tag: String, enabled: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    // One switch named by its title and subtitle (iOS `Toggle`); the whole row is the tap target, 48 dp at least.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = SettingsCardInset, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        Spacer(Modifier.width(8.dp))
        PPSwitch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    choices: List<OrgChoice>,
    selected: String,
    tag: String,
    enabled: Boolean,
    /** iOS `dayMenuRow` and its like: the value in this colour, semibold, with the up and down arrows of a menu. */
    valueColor: Color,
    /** What to show for a saved value that is not one of [choices]. */
    chosenTitle: String? = null,
    /** False: only the value is drawn, and [title] is read out before it (iOS's `Picker(title)` as a menu on its own). */
    titleShown: Boolean = true,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val value = choices.firstOrNull { it.id == selected }?.title ?: chosenTitle ?: stringResource(R.string.org_edit_choose)
    // A long title and its value do not fit beside each other in large text, nor a long value at any size: the value goes
    // under it.
    val stacked = !titleShown || LocalDensity.current.fontScale > 1.3f || value.length > LONG_MENU_VALUE
    Box {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled && choices.isNotEmpty()) { open = true }
                .then(if (titleShown) Modifier else Modifier.semantics { contentDescription = "$title, $value" })
                .padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A menu's value is a word or two and stays whole: on a small phone the title wraps beside it.
            Column(Modifier.weight(1f)) {
                if (titleShown) Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                // Without its title the row says both itself.
                if (stacked) MenuValue(value, valueColor, enabled, if (titleShown) Modifier else Modifier.spokenByItsRow())
            }
            if (!stacked) {
                Spacer(Modifier.width(12.dp))
                MenuValue(value, valueColor, enabled)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { c ->
                DropdownMenuItem(text = { Text(c.title) }, onClick = { open = false; onPick(c.id) }, modifier = Modifier.testTag("$tag.${c.id}"))
            }
        }
    }
}

/**
 * iOS `HStack(alignment: .bottom)`: "Starts" over its month, "→", "Ends" over its month; one under the other at large text,
 * where two months do not fit beside each other.
 */
@Composable
private fun LeaveYearMonths(start: Int, end: Int, tag: String, enabled: Boolean, actions: OrgEditActions) {
    val starts: @Composable (Modifier) -> Unit = { m -> MonthMenu(stringResource(R.string.org_edit_leave_starts), start, "$tag.start", enabled, m, actions.leaveStart) }
    val ends: @Composable (Modifier) -> Unit = { m -> MonthMenu(stringResource(R.string.org_edit_leave_ends), end, "$tag.end", enabled, m, actions.leaveEnd) }
    if (LocalDensity.current.fontScale > 1.3f) {
        Column {
            starts(Modifier.fillMaxWidth())
            ends(Modifier.fillMaxWidth())
        }
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        starts(Modifier.weight(1f))
        Text("→", style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, modifier = Modifier.padding(bottom = 10.dp).clearAndSetSemantics {})
        ends(Modifier.weight(1f))
    }
}

/** iOS `monthMenu`: the title small over the month's menu. */
@Composable
private fun MonthMenu(title: String, selected: Int, tag: String, enabled: Boolean, modifier: Modifier, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().clickable(enabled = enabled) { open = true }.padding(start = SettingsCardInset, end = 8.dp, top = 12.dp, bottom = 10.dp).testTag(tag),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
            MenuValue(monthLong(selected), MenuBlue, enabled)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (month in 1..12) DropdownMenuItem(text = { Text(monthLong(month)) }, onClick = { open = false; onPick(month) }, modifier = Modifier.testTag("$tag.$month"))
        }
    }
}

/** More letters than this in a menu's value ("England and Wales" is 17) go under its title. */
private const val LONG_MENU_VALUE = 20

/** What a menu row has chosen, with the menu's up and down arrows: [color], or grey while it cannot be opened. */
@Composable
private fun MenuValue(value: String, color: Color, enabled: Boolean, modifier: Modifier = Modifier) {
    val shown = if (enabled) color else PPInk.Ink2
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = shown, modifier = modifier.weight(1f, fill = false))
        Icon(Icons.Rounded.UnfoldMore, contentDescription = null, tint = shown, modifier = Modifier.padding(start = 6.dp).size(18.dp))
    }
}

/** iOS `.foregroundStyle(PPColor.brand)` on a menu's value: the brand blue as words (known issue #23). */
private val MenuBlue: Color get() = PPInk.textFor(PPColor.Brand)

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
            RunPill(index, Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, bottom = 8.dp))
        }
        Text(
            when {
                paid == null -> stringResource(R.string.org_edit_deadline_no_date)
                weekly -> stringResource(R.string.org_edit_deadline_paid_every, paid)
                else -> stringResource(R.string.org_edit_deadline_paid_on, paid)
            },
            style = SettingsText.Body, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.padding(horizontal = SettingsCardInset).testTag("$tag.paid"),
        )
        val by = stringResource(R.string.org_edit_deadline_by)
        val send = stringResource(R.string.org_edit_deadline_notify)
        if (weekly) {
            ChoiceRow(by, weekdays, row.deadlineWeekday, "$tag.day", enabled, valueColor = MenuBlue) { actions.deadline(index, SheetDeadlineEdit(deadlineWeekday = it)) }
        } else {
            ChoiceRow(by, monthDays, row.deadlineDay.toString(), "$tag.day", enabled, valueColor = MenuBlue) { actions.deadline(index, SheetDeadlineEdit(deadlineDay = it.toIntOrNull())) }
        }
        ChoiceRow(stringResource(R.string.org_edit_deadline_time), times, row.deadlineMinutes.toString(), "$tag.time", enabled, chosenTitle = row.deadlineTime, valueColor = MenuBlue) {
            actions.deadline(index, SheetDeadlineEdit(deadlineMinutes = it.toIntOrNull()))
        }
        if (weekly) {
            ChoiceRow(send, weekdays, row.notifyWeekday, "$tag.notifyDay", enabled, valueColor = MenuBlue) { actions.deadline(index, SheetDeadlineEdit(notifyWeekday = it)) }
        } else {
            ChoiceRow(send, monthDays, row.notifyDay.toString(), "$tag.notifyDay", enabled, valueColor = MenuBlue) { actions.deadline(index, SheetDeadlineEdit(notifyDay = it.toIntOrNull())) }
        }
        ChoiceRow(stringResource(R.string.org_edit_deadline_notify_time), times, row.notifyMinutes.toString(), "$tag.notifyTime", enabled, chosenTitle = row.notifyTime, valueColor = MenuBlue) {
            actions.deadline(index, SheetDeadlineEdit(notifyMinutes = it.toIntOrNull()))
        }
        if (row.preview.isNotEmpty()) {
            Text(
                row.preview, style = SettingsText.Subheadline, color = PPInk.Ink,
                modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPInk.Page).padding(10.dp).testTag("$tag.preview"),
            )
        }
        if (row.customised) {
            TextButton(onClick = { actions.deadlineReset(index) }, enabled = enabled, modifier = Modifier.padding(horizontal = 8.dp).testTag("$tag.reset")) {
                Text(stringResource(R.string.org_edit_deadline_reset))
            }
        } else {
            Text(
                stringResource(R.string.org_edit_deadline_auto), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, bottom = 12.dp).testTag("$tag.auto"),
            )
        }
    }
}

@Composable
private fun ReminderRow(title: String, options: List<Int>, selected: Int, tag: String, enabled: Boolean, onPick: (Int) -> Unit) {
    val choices = options.map { OrgChoice(it.toString(), pluralStringResource(R.plurals.org_edit_pay_reminder_days, it, it)) }
    ChoiceRow(title, choices, selected.toString(), tag, enabled, valueColor = PPInk.Ink) { id -> id.toIntOrNull()?.let(onPick) }
}
