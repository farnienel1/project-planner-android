package us.projectplanner.android.ui.site

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.UploadFile
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.HEALTH_SAFETY_UPLOAD_ACTION
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.rulebook.StaffTradeType
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.StopWaitingButton
import us.projectplanner.android.ui.files.rememberOnceTrue
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.offline.onlineOnlyReason

/*
 * Uploading a RAMS, an H&S document or the company's own toolbox talk (parity A54). iOS: `ProjectHealthSafetyView.swift`
 * `HSRamsUploadSheet` (:3286), `HSOtherDocumentUploadSheet` (:3384), `HSUploadTalkSheet` (:3196) with `HSUploadDropZone`,
 * `HSFormField` and `HSFormMenuField`, and the Hub's three quick actions. Words are the iPhone's, except what may be
 * picked, which is the rulebook's `uploadAllowedHint` (iOS still says Word files, which `uploadAllowed` refuses).
 */

/** What the page can do ([HealthSafetyUploadController]). */
internal interface HsUploadActions {
    fun edit(change: (HsUploadForm) -> HsUploadForm)
    fun pick()

    /** "Stop waiting" for a file on its way. */
    fun stopWaiting() {}
    fun save()
    fun close()
}

/** The Hub's three uploads, in the iPhone's order, between "Issue a toolbox talk" and "Scheduled toolbox talks". */
internal fun LazyListScope.uploadActions(onUpload: (HsUploadKind) -> Unit) {
    item { UploadAction(HsUploadKind.Talk, Icons.Rounded.LibraryAdd, HS.Violet, HS.VioletBg, R.string.hsu_quick_talk, R.string.hsu_quick_talk_detail, onUpload) }
    item { UploadAction(HsUploadKind.Rams, Icons.Rounded.NoteAdd, HS.Blue, HS.BlueBg, R.string.hsu_quick_rams, R.string.hsu_quick_rams_detail, onUpload) }
    item { UploadAction(HsUploadKind.Other, Icons.Rounded.CreateNewFolder, HS.NavyIcon, PPInk.SlateTint, R.string.hsu_quick_other, R.string.hsu_quick_other_detail, onUpload) }
}

@Composable
private fun UploadAction(kind: HsUploadKind, icon: ImageVector, tint: Color, tile: Color, title: Int, detail: Int, onUpload: (HsUploadKind) -> Unit) {
    HsActionRow(icon, tint, tile, stringResource(title), stringResource(detail), tag = "healthSafety.hub.upload${kind.name}") { onUpload(kind) }
}

/** iOS `managerRams` / `managerOther`'s filled button over the list ("Upload RAMS", "Add trade / site doc"). */
@Composable
internal fun UploadButton(label: Int, tag: String, onClick: () -> Unit) {
    Button(
        onClick = hsTap(onClick),
        colors = ButtonDefaults.buttonColors(containerColor = HS.BlueButton, contentColor = Color.White),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).heightIn(min = 48.dp).testTag(tag),
    ) {
        Icon(Icons.Rounded.UploadFile, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(label), fontWeight = FontWeight.SemiBold)
    }
}

/** iOS `managerLibrary`'s violet "Upload your own", under the trade chips. */
@Composable
internal fun UploadYourOwn(modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(HS.VioletBg)
            .clickable(role = Role.Button, onClick = hsTap(onClick)).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag("healthSafety.library.upload"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = HS.Violet)
        Spacer(Modifier.width(8.dp))
        val style = MaterialTheme.typography.labelLarge
        Text(
            stringResource(R.string.hsu_upload_your_own), style = style, fontWeight = FontWeight.Bold, color = PPInk.textFor(HS.Violet), textAlign = TextAlign.Center,
            autoSize = WholeWordsAutoSize(style.fontSize, minScale = 0.7f, lines = 3),
        )
    }
}

/**
 * The open upload page, its file picker and the alert for a save that did not go through. [mayUpload]: the page is read and
 * offers this person the uploads; until then a form kept from before does not come back. [onPicked] hears the file.
 */
@Composable
internal fun HealthSafetyUploading(uploading: HealthSafetyUploadController, mayUpload: Boolean, onPicked: (Uri) -> Unit) {
    val form by uploading.form.collectAsStateWithLifecycle()
    // Outside the page, so an answer from the picker is heard after the phone turned.
    val picker = if (rememberOnceTrue(mayUpload)) {
        // Before the picker: the file picked behind the form needs it open (known issue #810).
        KeepFilledForm(now = uploading::filled, reopen = uploading::reopen)
        rememberPhonePicker(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onPicked) }
    } else null
    form?.let { open ->
        val page by uploading.page.collectAsStateWithLifecycle()
        val saving by uploading.saving.collectAsStateWithLifecycle()
        val actions = object : HsUploadActions {
            override fun edit(change: (HsUploadForm) -> HsUploadForm) = uploading.edit(change)
            // Which kinds are offered only; what is taken is `uploadAllowed`'s answer.
            override fun pick() { picker?.launch(if (open.kind == HsUploadKind.Talk) arrayOf("application/pdf") else arrayOf("application/pdf", "image/*")) }
            override fun stopWaiting() = uploading.stopWaiting()
            override fun save() = uploading.save { Feedback.saved(FeedbackOutcomes.healthSafetyUpload(it)) }
            override fun close() = uploading.close()
        }
        WholePageDialog(onDismissRequest = actions::close) {
            HsUploadContent(open, page, saving, actions)
        }
    }
    val outcome by uploading.outcome.collectAsStateWithLifecycle()
    outcome?.let { HsUploadOutcomeAlert(it.kind, it.outcome, onClose = uploading::dismissOutcome, closed = it.closed) }
}

/** The page for one form (tests drive this). */
@Composable
internal fun HsUploadContent(form: HsUploadForm, page: PageState<HsUploadPage>, saving: Boolean, actions: HsUploadActions) {
    val title = when (form.kind) {
        HsUploadKind.Rams -> R.string.hsu_rams_title
        HsUploadKind.Other -> R.string.hsu_other_title
        HsUploadKind.Talk -> R.string.hsu_talk_title
    }
    val offline = onlineOnlyReason(HEALTH_SAFETY_UPLOAD_ACTION)
    Box(Modifier.fillMaxSize().background(PPInk.Page).imePadding()) {
        PPPage(title = stringResource(title), tag = "hsUpload", onBack = actions::close, inlineTitle = true, plainBar = true) {
            stateItems(page, "hsUpload") { ready ->
                // Said before a file is picked, and again beside the button. The row is always there: one that comes and goes
                // with the signal takes the keyboard from the title being typed.
                item { offline?.let { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "hsUpload.offlineTop") } } }
                item {
                    val intro = when (form.kind) {
                        HsUploadKind.Rams -> R.string.hsu_rams_intro
                        HsUploadKind.Other -> R.string.hsu_other_intro
                        HsUploadKind.Talk -> R.string.hsu_talk_intro
                    }
                    Text(stringResource(intro), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
                }
                item {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        DropZone(form, ready.hint, enabled = !saving && !form.reading, onPick = actions::pick)
                        // As on every other form: a file out of the cloud may take minutes, or never come. In the box's own row, so what is typed below keeps the keyboard.
                        if (form.reading) StopWaitingButton("hsUpload.reading", actions::stopWaiting)
                    }
                }
                form.problem?.let { problem ->
                    item {
                        Text(
                            problem.words(), style = MaterialTheme.typography.bodyMedium, color = PPInk.RedText,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("hsUpload.problem"),
                        )
                    }
                }
                item { Details(form, ready, enabled = !saving, actions) }
                if (!form.complete) item { MissingHint(form) }
                item { SaveButton(form, saving, held = offline, actions) }
            }
        }
    }
}

/** iOS `HSUploadDropZone`: the file's name with "Ready to …", or what to pick. */
@Composable
private fun DropZone(form: HsUploadForm, hint: String, enabled: Boolean, onPick: () -> Unit) {
    val filled = form.file != null
    val tone = if (filled) HS.Green else HS.Blue
    val title = when {
        form.reading -> stringResource(R.string.hsu_reading)
        filled -> form.file!!.fileName.ifBlank { stringResource(R.string.hsu_file_chosen) }
        else -> stringResource(when (form.kind) {
            HsUploadKind.Rams -> R.string.hsu_rams_pick
            HsUploadKind.Other -> R.string.hsu_other_pick
            HsUploadKind.Talk -> R.string.hsu_talk_pick
        })
    }
    val detail = when {
        filled -> stringResource(if (form.kind == HsUploadKind.Rams) R.string.hsu_rams_ready else R.string.hsu_ready)
        form.kind == HsUploadKind.Talk -> stringResource(R.string.hsu_talk_pick_detail)
        else -> hint
    }
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .border(2.dp, tone.copy(alpha = if (filled) 0.6f else 0.4f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onPick).padding(22.dp).testTag("hsUpload.pick"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(if (filled) HS.GreenBg else HS.BlueBg), contentAlignment = Alignment.Center) {
            if (form.reading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Icon(if (filled) Icons.Rounded.CheckCircle else Icons.Rounded.UploadFile, contentDescription = null, tint = tone, modifier = Modifier.size(28.dp))
        }
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.testTag("hsUpload.fileName"))
        Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textAlign = TextAlign.Center)
    }
}

/** The fields, in the iPhone's order for each page. */
@Composable
private fun Details(form: HsUploadForm, page: HsUploadPage, enabled: Boolean, actions: HsUploadActions) {
    PPCard(radius = HS.CardRadius, tag = "hsUpload.details") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (form.kind) {
                HsUploadKind.Rams -> {
                    Text(stringResource(R.string.hsu_details).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
                    Field(form.title, R.string.hsu_document_title, R.string.hsu_rams_example, "hsUpload.name", enabled) { text -> actions.edit { it.copy(title = text) } }
                    val none = StaffTradeType("", stringResource(R.string.hsu_unassigned))
                    Choice(
                        stringResource(R.string.hsu_trade_area),
                        page.trades.firstOrNull { it.value == form.trade }?.label ?: stringResource(R.string.hsu_select_trade),
                        listOf(none) + page.trades, "hsUpload.trade", enabled,
                    ) { trade -> actions.edit { it.copy(trade = trade) } }
                    ReviewDate(page, enabled) { day -> actions.edit { it.copy(reviewDay = day) } }
                }
                HsUploadKind.Other -> {
                    Field(form.title, R.string.hsu_document_title, R.string.hsu_other_example, "hsUpload.name", enabled) { text -> actions.edit { it.copy(title = text) } }
                    Field(form.trade.orEmpty(), R.string.hsu_trade, R.string.hsu_optional, "hsUpload.trade", enabled) { text -> actions.edit { it.copy(trade = text) } }
                    Choice(
                        stringResource(R.string.hsu_category), page.categories.firstOrNull { it.value == form.category }?.label.orEmpty(),
                        page.categories, "hsUpload.category", enabled,
                    ) { category -> actions.edit { it.copy(category = category) } }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = form.issuableToClient, enabled = enabled, role = Role.Switch) { on -> actions.edit { it.copy(issuableToClient = on) } }
                            .testTag("hsUpload.issuable"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(page.issuableLabel, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        PPSwitch(checked = form.issuableToClient, onCheckedChange = null, enabled = enabled)
                    }
                }
                HsUploadKind.Talk -> {
                    Text(stringResource(R.string.hsu_talk_fill), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Field(form.title, R.string.hsu_talk_name, R.string.hsu_talk_name_example, "hsUpload.name", enabled) { text -> actions.edit { it.copy(title = text) } }
                    Choice(
                        stringResource(R.string.hsu_trade), form.trade ?: page.trades.firstOrNull()?.label.orEmpty(), page.trades, "hsUpload.trade", enabled,
                    ) { trade -> actions.edit { it.copy(trade = trade) } }
                    Field(form.purpose, R.string.hsu_talk_about, R.string.hsu_talk_about_example, "hsUpload.purpose", enabled, lines = 4) { text -> actions.edit { it.copy(purpose = text) } }
                }
            }
        }
    }
}

@Composable
private fun Field(value: String, label: Int, example: Int, tag: String, enabled: Boolean, lines: Int = 1, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        placeholder = { Text(stringResource(example)) },
        enabled = enabled,
        singleLine = lines == 1,
        minLines = lines,
        maxLines = if (lines == 1) 1 else lines * 2,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/** iOS `HSFormMenuField`: the label over the value, opening the list. */
@Composable
private fun Choice(label: String, value: String, choices: List<StaffTradeType>, tag: String, enabled: Boolean, onChoose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ValueLine(label, value, tag, enabled, Icons.Rounded.KeyboardArrowDown) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(choice.label) }, onClick = { open = false; onChoose(choice.value) }, modifier = Modifier.testTag("$tag.${choice.value.ifEmpty { "none" }}"))
            }
        }
    }
}

@Composable
private fun ReviewDate(page: HsUploadPage, enabled: Boolean, onDay: (String) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    ValueLine(stringResource(R.string.hsu_review_date), page.reviewText, "hsUpload.reviewDate", enabled) { picking = true }
    if (picking) {
        OrganizationDayPickerDialog(
            initialKey = page.reviewDay,
            okText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.cancel),
            onDismiss = { picking = false },
            onPicked = { day -> picking = false; onDay(day) },
            okTag = "hsUpload.reviewDate.ok",
            cancelTag = "hsUpload.reviewDate.cancel",
            tag = "hsUpload.reviewDate.picker",
        )
    }
}

@Composable
private fun ValueLine(label: String, value: String, tag: String, enabled: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val description = stringResource(R.string.hsu_change, label, value)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }.heightIn(min = 48.dp).padding(vertical = 6.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.spokenByItsRow())
            Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.spokenByItsRow())
        }
        icon?.let { Icon(it, contentDescription = null, tint = PPInk.Ink2) }
    }
}

/** Why the button is off (iOS says it on the talk page; Android on all three). */
@Composable
private fun MissingHint(form: HsUploadForm) {
    if (form.reading) return
    Text(
        stringResource(if (form.kind == HsUploadKind.Talk) R.string.hsu_talk_needs else R.string.hsu_title_needed),
        style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("hsUpload.hint"),
    )
}

/** [held]: why it cannot be sent now, said over the button. */
@Composable
private fun SaveButton(form: HsUploadForm, saving: Boolean, held: String?, actions: HsUploadActions) {
    val label = when (form.kind) {
        HsUploadKind.Rams -> R.string.hsu_rams_save
        HsUploadKind.Other -> R.string.hsu_other_save
        HsUploadKind.Talk -> R.string.hsu_talk_save
    }
    Column {
        held?.let { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "hsUpload.offline") } }
        Button(
            onClick = actions::save,
            enabled = form.complete && !saving && held == null,
            colors = ButtonDefaults.buttonColors(containerColor = if (form.kind == HsUploadKind.Talk) HS.TealButton else HS.BlueButton, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp).testTag("hsUpload.save"),
        ) {
            if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.CheckCircle, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (saving) R.string.hsu_saving else label), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun HsPickProblem.words(): String = when (this) {
    is HsPickProblem.Refused -> message
    HsPickProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
    HsPickProblem.Unreadable -> stringResource(R.string.pay_claims_file_unreadable)
    HsPickProblem.PhotoUnreadable -> stringResource(R.string.upload_photo_unreadable)
    HsPickProblem.PdfNeeded -> stringResource(R.string.hsu_talk_pdf_only)
}

/**
 * iOS's "Health & Safety" alert for a save that did not go through; the page behind it stays as it was typed. [closed]:
 * the page was cancelled when the save could no longer be stopped.
 */
@Composable
internal fun HsUploadOutcomeAlert(kind: HsUploadKind, outcome: HsUploadOutcome, closed: Boolean = false, onClose: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val message = when (outcome) {
        HsUploadOutcome.Saved -> if (closed) stringResource(R.string.hsu_saved_after_cancel) else return
        HsUploadOutcome.AlreadySaved -> stringResource(R.string.hsu_already_saved)
        is HsUploadOutcome.Offline -> outcome.message
        HsUploadOutcome.RulesUnavailable -> stringResource(R.string.engine_failed)
        is HsUploadOutcome.Refused -> outcome.message
        HsUploadOutcome.PdfNeeded -> stringResource(R.string.hsu_talk_pdf_only)
        HsUploadOutcome.UploadFailed -> stringResource(when (kind) {
            HsUploadKind.Rams -> R.string.hsu_rams_upload_failed
            HsUploadKind.Other -> R.string.hsu_other_upload_failed
            HsUploadKind.Talk -> R.string.hsu_talk_upload_failed
        })
        HsUploadOutcome.LinkFailed -> stringResource(R.string.hsu_link_failed)
        is HsUploadOutcome.Failed -> outcome.message?.trim()?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.hs_change_failed, it) }
            ?: stringResource(R.string.hs_change_not_saved)
        HsUploadOutcome.Unconfirmed -> stringResource(if (closed) R.string.hsu_unconfirmed_after_cancel else R.string.hsu_unconfirmed)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.hs_title)) },
        text = { Text(message, modifier = Modifier.testTag("hsUpload.outcome")) },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("hsUpload.outcome.ok")) { Text(stringResource(R.string.ok)) } },
    )
}
