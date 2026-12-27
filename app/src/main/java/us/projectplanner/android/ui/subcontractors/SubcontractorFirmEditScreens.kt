package us.projectplanner.android.ui.subcontractors

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.platform.LocalContext
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.SubcontractorFirmInput
import us.projectplanner.android.rulebook.SubcontractorContactForm
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.materials.RulesRetry
import us.projectplanner.android.ui.people.TradeInventory
import us.projectplanner.android.ui.people.TradeSuggestions
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

// The sub contractor sheets (parity A46): iOS `SubcontractorFirmEditorView` and `SubcontractorOperativeEditorSheet`, words
// as iOS. What may be saved and what is stored are the rulebook's, asked by `SubcontractorFirmEditor`.

/**
 * [page] under its sheets (iOS presents them over it): after Cancel or Save it comes back as it was left, scrolled to the
 * same place. True while a sheet is open.
 */
@Composable
internal fun underFirmEditor(c: SubcontractorFirmEditorController?, page: @Composable () -> Unit): Boolean {
    val open = c?.let { firmEditorHost(it) } == true
    PageUnderSheet(covered = open, page)
    return open
}

/** The open sheet over the list or a firm's page (true), else nothing (false); "Not saved" either way. */
@Composable
private fun firmEditorHost(c: SubcontractorFirmEditorController): Boolean {
    KeepFilledForm(now = c::filled, reopen = c::reopen)
    val firm by c.firm.collectAsStateWithLifecycle()
    val operative by c.operative.collectAsStateWithLifecycle()
    val save by c.save.collectAsStateWithLifecycle()
    val notSaved by c.notSaved.collectAsStateWithLifecycle()
    val openOperative = operative
    val openFirm = firm
    if (openOperative != null || openFirm != null) BackHandler(onBack = c::cancel)
    if (openOperative != null) {
        OperativeEditorContent(openOperative, save, onCancel = c::cancel, onSave = c::saveOperative, onChange = c::changeOperative, onTrade = c::pickTrade, onRetry = c::retry)
    } else if (openFirm != null) {
        FirmEditorContent(
            openFirm, save, onCancel = c::cancel, onSave = c::saveFirm, onChange = c::change,
            onAddOperative = { c.openNewOperative(null) }, onRemoveOperative = c::removeContact, onRetry = c::retry,
        )
    }
    notSaved?.let { FirmNotSavedDialog(it, onDismiss = c::dismissNotSaved) }
    return openOperative != null || openFirm != null
}

@Composable
private fun EditorPage(
    title: String,
    tag: String,
    save: FirmSaveState,
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    PPPage(
        plainBar = true,
        title = title,
        tag = tag,
        onBack = null,
        inlineTitle = true,
        barStays = true,
        actions = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("$tag.cancel")) {
                Text(stringResource(R.string.catalogue_cancel), color = Color.White)
            }
            TextButton(onClick = onSave, enabled = canSave, modifier = Modifier.testTag("$tag.save")) {
                Text(stringResource(R.string.catalogue_save), color = if (canSave) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.Bold)
            }
        },
    ) {
        save.blocked?.let { item { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "$tag.offline") } } }
        if (save.rulesUnavailable) item { RulesRetry(tag, onRetry) }
        save.serverWait?.let { item { ServerWaitNote(it, tag, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
        content()
    }
}

/** iOS `SubcontractorFirmEditorView`: the four fields with the trades to pick from, the operatives with a ✕ each, "Add operative". */
@Composable
internal fun FirmEditorContent(
    ui: FirmEditorUi,
    save: FirmSaveState,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onChange: (SubcontractorFirmInput) -> Unit,
    onAddOperative: () -> Unit,
    onRemoveOperative: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val tag = "firmEditor"
    val input = ui.input
    val context = LocalContext.current
    EditorPage(
        stringResource(if (ui.opened == null) R.string.firm_new_title else R.string.firm_edit_title), tag, save,
        canSave = ui.ready && save.open, onCancel = onCancel, onRetry = onRetry,
        onSave = {
            TradeInventory.remember(context, ui.company, listOf(input.trade))
            onSave()
        },
    ) {
        item { GroupTitle(stringResource(R.string.firm_details_section)) }
        item {
            PPCard(radius = 16.dp, tag = "$tag.details") {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(stringResource(R.string.firm_field_name), input.name, "$tag.name", stringResource(R.string.firm_field_name_hint)) { onChange(input.copy(name = it)) }
                    Field(stringResource(R.string.firm_field_trade), input.trade, "$tag.trade", stringResource(R.string.firm_field_trade_hint)) { onChange(input.copy(trade = it)) }
                    // iOS `tradeSuggestions`: the first six that hold what is typed, never the whole list.
                    TradeSuggestions(input.trade, "$tag.trade", ui.company, known = ui.trades, keeps = false) { onChange(input.copy(trade = it)) }
                    Field(stringResource(R.string.firm_field_website), input.website, "$tag.website", stringResource(R.string.firm_field_website_hint), KeyboardType.Uri, KeyboardCapitalization.None) { onChange(input.copy(website = it)) }
                    Field(stringResource(R.string.firm_field_address), input.address, "$tag.address", stringResource(R.string.firm_field_address_hint)) { onChange(input.copy(address = it)) }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { GroupTitle(stringResource(R.string.firm_operatives)) }
                Text(stringResource(R.string.firm_operatives_note), fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.padding(end = 20.dp))
            }
        }
        item {
            PPCard(radius = 16.dp, tag = "$tag.operatives") {
                if (input.contacts.isEmpty()) {
                    Text(stringResource(R.string.firm_no_operatives), fontSize = 14.sp, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("$tag.noOperatives"))
                } else input.contacts.forEachIndexed { index, contact ->
                    if (index > 0) RowDivider()
                    val id = contact.text("id").orEmpty()
                    val name = contact.text("name").orEmpty()
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp).testTag("$tag.person.$id"), verticalAlignment = Alignment.CenterVertically) {
                        InitialsDisc(name)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            Text(contact.text("tradeType")?.ifBlank { null } ?: contact.text("position").orEmpty(), fontSize = 12.sp, color = PPInk.Ink2)
                        }
                        val remove = stringResource(R.string.firm_remove_operative, name)
                        IconButton(onClick = { onRemoveOperative(id) }, enabled = !save.busy, modifier = Modifier.testTag("$tag.person.$id.remove").semantics { contentDescription = remove }) {
                            Icon(Icons.Rounded.Cancel, contentDescription = null, tint = PPInk.Ink2)
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = onAddOperative, enabled = !save.busy, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, PPInk.Line),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("$tag.addOperative"),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.firm_add_operative), fontWeight = FontWeight.SemiBold, color = PPColor.Brand)
            }
        }
    }
}

/** iOS `SubcontractorOperativeEditorSheet`: the firm, first and last name, email and phone, and the trade with its suggestions. */
@Composable
internal fun OperativeEditorContent(
    ui: OperativeEditorUi,
    save: FirmSaveState,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onChange: (SubcontractorContactForm) -> Unit,
    onTrade: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val tag = "operativeEditor"
    val form = ui.form
    val context = LocalContext.current
    EditorPage(
        stringResource(if (ui.editing) R.string.firm_edit_operative else R.string.firm_add_operative), tag, save,
        // Inside the firm sheet nothing is written yet, so only the two names decide.
        canSave = ui.ready && (ui.firm == null || save.open), onCancel = onCancel, onRetry = onRetry,
        onSave = {
            TradeInventory.remember(context, ui.company, listOf(form.tradeType))
            onSave()
        },
    ) {
        item {
            PPCard(radius = 16.dp, tag = "$tag.firm") {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialsDisc(ui.firmName)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(ui.firmName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        Text(stringResource(R.string.firm_roster_note), fontSize = 12.sp, color = PPInk.Ink2)
                    }
                }
            }
        }
        item { GroupTitle(stringResource(R.string.firm_operative_name_section)) }
        item {
            FieldsCard("$tag.names") {
                Field(stringResource(R.string.firm_operative_first_name), form.firstName, "$tag.firstName") { onChange(form.copy(firstName = it)) }
                Field(stringResource(R.string.firm_operative_last_name), form.lastName, "$tag.lastName") { onChange(form.copy(lastName = it)) }
            }
        }
        item { GroupTitle(stringResource(R.string.firm_operative_contact_section)) }
        item {
            FieldsCard("$tag.contact") {
                Field(stringResource(R.string.firm_operative_email), form.email, "$tag.email", keyboard = KeyboardType.Email, capitals = KeyboardCapitalization.None) { onChange(form.copy(email = it)) }
                Field(stringResource(R.string.firm_operative_phone), form.contactNumber, "$tag.phone", keyboard = KeyboardType.Phone, capitals = KeyboardCapitalization.None) { onChange(form.copy(contactNumber = it)) }
            }
        }
        item { GroupTitle(stringResource(R.string.firm_operative_trade_section)) }
        item {
            FieldsCard("$tag.tradeCard") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.firm_operative_trade_suggestions), fontSize = 12.sp, color = PPInk.Ink2)
                }
                Field(stringResource(R.string.firm_operative_trade_section), form.tradeType, "$tag.trade") { onChange(form.copy(tradeType = it)) }
                // iOS `tradeSuggestions`: the first eight that hold what is typed, a trade typed whole among them.
                TradeSuggestions(form.tradeType, "$tag.trade", ui.company, known = ui.suggestions, most = 8, whole = true, keeps = false, onPick = onTrade)
            }
        }
    }
}

@Composable
private fun FieldsCard(tag: String, content: @Composable () -> Unit) = PPCard(radius = 16.dp, tag = tag) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun InitialsDisc(name: String) {
    Box(Modifier.size(30.dp).clip(CircleShape).background(PPFamily.People.top), contentAlignment = Alignment.Center) {
        Text(firmInitials(name), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    tag: String,
    hint: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    capitals: KeyboardCapitalization = KeyboardCapitalization.Words,
    onChange: (String) -> Unit,
) {
    Column {
        Text(label, fontSize = 12.sp, color = PPInk.Ink2)
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { if (hint.isNotEmpty()) Text(hint) },
            singleLine = true,
            // iOS `.autocorrectionDisabled()` on every one of these fields: the keyboard never changes a name.
            keyboardOptions = KeyboardOptions(capitalization = capitals, autoCorrectEnabled = false, keyboardType = keyboard),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
            modifier = Modifier.fillMaxWidth().testTag(tag).spokenField(label, value),
        )
    }
}

/** iOS alert "Not saved": the words, with the operative's name first when it was one operative. */
@Composable
internal fun FirmNotSavedDialog(alert: FirmNotSaved, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.firm_not_saved_title), modifier = Modifier.testTag("firmEditor.notSaved")) },
        text = {
            val words = alert.message
            val text = when {
                words == null -> stringResource(R.string.engine_failed)
                alert.person == null -> words
                else -> stringResource(R.string.firm_not_saved_person, alert.person, words)
            }
            Text(text, modifier = Modifier.testTag("firmEditor.notSaved.message"))
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("firmEditor.notSaved.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
    )
}
