package us.projectplanner.android.ui.materials

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Inventory
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.WholesalerContactInput
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.namedAlertTitle
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

// The wholesaler editor's screens (parity A51): iOS `WholesalerEditorSheet` (Add / Edit Wholesaler), its Delete alert,
// and the "+" / Edit buttons of `WholesalersListContent` and `WholesalerDetailView`. Words exactly as iOS; every rule is
// the rulebook's, asked by `WholesalerEditor`.

/** iOS `PPOnNavyCircleButtonStyle(size: 36)` with an icon: "+" on the list, Edit on the detail page. */
@Composable
internal fun NavyCircleAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(tag).semantics { contentDescription = label }) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

/** The list's "+" (iOS toolbar `plus`). */
@Composable
internal fun WholesalerAddAction(onAdd: () -> Unit) =
    NavyCircleAction(Icons.Rounded.Add, stringResource(R.string.wholesaler_add), "wholesalers.add", onAdd)

/** The detail page's Edit (iOS toolbar `square.and.pencil`). */
@Composable
internal fun WholesalerEditAction(onEdit: () -> Unit) =
    NavyCircleAction(Icons.Rounded.Edit, stringResource(R.string.wholesaler_edit_title), "wholesaler.edit", onEdit)

/**
 * iOS `WholesalerEditorSheet` as a page over the list or detail: Cancel and Save in the bar (Save greyed out until there
 * is a name and a contact with name and email, or while a save is on its way), "WHOLESALER DETAILS" (Name, Trade /
 * category, Address · optional, Account number · optional), "STAFF / CONTACTS · N" with each contact's Name, Email,
 * Mobile · WhatsApp (optional), the PRIMARY tag or "Make primary" and "…" › Remove (more than one contact), "Add
 * contact", and on Edit "Delete Wholesaler". A contact Save was refused for says why in its row. Offline, the rulebook's words sit under the bar and Save and Delete are
 * greyed out. Cancel works while a save is on its way, as on iOS, and waits only for a delete.
 */
@Composable
internal fun WholesalerEditorContent(
    ui: WholesalerEditorUi,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onChange: (WholesalerInput) -> Unit,
    onContact: (WholesalerContactInput) -> Unit,
    onAddContact: () -> Unit,
    onMakePrimary: (String) -> Unit,
    onRemoveContact: (String) -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
) {
    val input = ui.input
    PPPage(
        plainBar = true,
        title = stringResource(if (ui.editingId == null) R.string.wholesaler_add_title else R.string.wholesaler_edit_title),
        tag = "wholesalerEditor",
        onBack = null,
        inlineTitle = true,
        barStays = true,
        actions = {
            TextButton(onClick = onCancel, enabled = !ui.deleting, modifier = Modifier.testTag("wholesalerEditor.cancel")) {
                Text(stringResource(R.string.catalogue_cancel), color = Color.White)
            }
            TextButton(onClick = onSave, enabled = ui.saveEnabled, modifier = Modifier.testTag("wholesalerEditor.save")) {
                Text(stringResource(R.string.catalogue_save), color = if (ui.saveEnabled) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.Bold)
            }
        },
    ) {
        ui.blocked?.let { item { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "wholesalerEditor.offline") } } }
        if (ui.rulesUnavailable || ui.formUnavailable || (ui.needContactUnavailable && input.contacts.isEmpty())) item { RulesRetry("wholesalerEditor", onRetry) }
        ui.serverWait?.let { item { ServerWaitNote(it, "wholesalerEditor", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
        item { EditorSection(stringResource(R.string.wholesaler_editor_details)) }
        item {
            PPCard(tag = "wholesalerEditor.details") {
                EditorField(Icons.Rounded.Apartment, PPFamily.People, stringResource(R.string.wholesaler_field_name), input.name, required = true, tag = "wholesalerEditor.name") { onChange(input.copy(name = it)) }
                EditorField(Icons.Rounded.Star, PPFamily.Trade, stringResource(R.string.wholesaler_field_trade), input.trade, required = false, tag = "wholesalerEditor.trade") { onChange(input.copy(trade = it)) }
                EditorField(Icons.Rounded.Place, PPFamily.Sites, stringResource(R.string.wholesaler_field_address), input.address, required = false, tag = "wholesalerEditor.address") { onChange(input.copy(address = it)) }
                EditorField(Icons.Rounded.Inventory, PPFamily.System, stringResource(R.string.wholesaler_field_account), input.accountNumber, required = false, tag = "wholesalerEditor.account") { onChange(input.copy(accountNumber = it)) }
            }
        }
        item { EditorSection(stringResource(R.string.wholesaler_editor_contacts, input.contacts.size)) }
        item {
            PPCard(tag = "wholesalerEditor.contacts") {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Nothing while the sentence is still on its way.
                    val needContact = ui.needContact ?: stringResource(R.string.engine_failed).takeIf { ui.needContactUnavailable }
                    if (input.contacts.isEmpty() && needContact != null) {
                        Text(needContact, fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.padding(4.dp).testTag("wholesalerEditor.needContact"))
                    }
                    input.contacts.forEach { contact ->
                        ContactEditRow(contact, ui.refusedWords(contact), canRemove = input.contacts.size > 1, onContact = onContact, onMakePrimary = onMakePrimary, onRemove = onRemoveContact)
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onAddContact).padding(vertical = 6.dp).testTag("wholesalerEditor.addContact"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.BlueTint), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.wholesaler_add_contact), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = PPColor.Brand)
                    }
                }
            }
        }
        if (ui.editingId != null) {
            item {
                val enabled = !ui.busy && ui.blocked == null && !ui.rulesUnavailable && ui.serverWait == null
                Column(Modifier.padding(top = 8.dp)) {
                    PPCard(tag = "wholesalerEditor.delete", onClick = if (enabled) onDelete else null) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            val tint = if (enabled) PPInk.Red else PPInk.Ink3
                            Icon(Icons.Rounded.Delete, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.wholesaler_delete), color = PPInk.textFor(tint), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorSection(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
    )
}

/** iOS `editorField`: the tinted icon tile, the label in capitals and the field ("Required" / "Optional"). */
@Composable
private fun EditorField(icon: ImageVector, family: PPFamily, label: String, value: String, required: Boolean, tag: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 4.dp).size(30.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.SlateTint), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = family.top, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(label.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
            EditorTextField(value, stringResource(if (required) R.string.wholesaler_required else R.string.catalogue_optional), tag, onChange = onChange)
        }
    }
}

@Composable
private fun EditorTextField(value: String, placeholder: String, tag: String, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = materialKeyboard(keyboard),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
        modifier = Modifier.fillMaxWidth().spokenHint(placeholder, value).testTag(tag),
    )
}

/** iOS `contactEditRow`: the initial, Name, Email, Mobile · WhatsApp (optional), why Save was [refused] for it, PRIMARY or "Make primary", and "…" › Remove. */
@Composable
private fun ContactEditRow(
    contact: WholesalerContactInput,
    refused: String?,
    canRemove: Boolean,
    onContact: (WholesalerContactInput) -> Unit,
    onMakePrimary: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val tag = "wholesalerEditor.contact.${contact.id}"
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.SlateTint).padding(12.dp).testTag(tag),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(PPFamily.People.top), contentAlignment = Alignment.Center) {
            Text(
                contact.name.take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 1, lineHeight = 1.2.em, autoSize = IosLineLimitShrink(12.sp, minScale = 0.5f),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EditorTextField(contact.name, stringResource(R.string.wholesaler_contact_name), "$tag.name") { onContact(contact.copy(name = it)) }
            EditorTextField(contact.email, stringResource(R.string.wholesaler_contact_email), "$tag.email", KeyboardType.Email) { onContact(contact.copy(email = it)) }
            EditorTextField(contact.phone, stringResource(R.string.wholesaler_contact_mobile), "$tag.mobile", KeyboardType.Phone) { onContact(contact.copy(phone = it)) }
            if (refused != null) {
                Text(refused, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$tag.refused"))
            }
            if (contact.isPrimary) {
                Text(
                    stringResource(R.string.wholesaler_primary_note), fontSize = 11.sp, fontWeight = FontWeight.Black, color = PPInk.GreenText,
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(PPInk.GreenTint).padding(horizontal = 6.dp, vertical = 2.dp).testTag("$tag.primary"),
                )
            } else {
                TextButton(onClick = { onMakePrimary(contact.id) }, modifier = Modifier.testTag("$tag.makePrimary")) {
                    Text(stringResource(R.string.wholesaler_make_primary), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = PPColor.Brand)
                }
            }
        }
        if (canRemove) {
            var menu by remember { mutableStateOf(false) }
            Box {
                val more = spokenFor(stringResource(R.string.wholesaler_contact_more), contact.name)
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("$tag.more").semantics { contentDescription = more }) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = PPInk.Ink2)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.wholesaler_contact_remove), color = PPInk.RedText) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = PPInk.Red) },
                        onClick = { menu = false; onRemove(contact.id) },
                        modifier = Modifier.testTag("$tag.remove"),
                    )
                }
            }
        }
    }
}

/** iOS alert "Delete Wholesaler": "Are you sure you want to delete …? This cannot be undone." Cancel / Delete. */
@Composable
internal fun WholesalerDeleteConfirm(name: String, onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.wholesaler_delete), modifier = Modifier.testTag("wholesalerEditor.deleteConfirm")) },
        text = { Text(stringResource(R.string.wholesaler_delete_message, name.trim())) },
        confirmButton = {
            TextButton(onClick = onDelete, modifier = Modifier.testTag("wholesalerEditor.deleteConfirm.delete")) {
                Text(stringResource(R.string.wholesaler_delete_button), color = PPInk.RedText)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("wholesalerEditor.deleteConfirm.cancel")) {
                Text(stringResource(R.string.catalogue_cancel))
            }
        },
    )
}

/** "Could not save wholesaler" / "Could not delete wholesaler" (OK), or "Couldn't load the rules — try again". */
@Composable
internal fun WholesalerAlertDialog(alert: WholesalerAlert, onDismiss: () -> Unit, onRetry: () -> Unit) {
    if (LocalAppLockCovering.current) return
    when (alert) {
        is WholesalerAlert.RulesUnavailable -> AlertDialog(
            onDismissRequest = onDismiss,
            text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("wholesaler.alert.rulesUnavailable")) },
            // With nothing to repeat (the sheet that asked has closed), the words with OK only.
            confirmButton = {
                if (alert.retry != null) TextButton(onClick = onRetry, modifier = Modifier.testTag("wholesaler.alert.retry")) { Text(stringResource(R.string.try_again)) }
                else TextButton(onClick = onDismiss, modifier = Modifier.testTag("wholesaler.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) }
            },
            dismissButton = { if (alert.retry != null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.catalogue_cancel)) } },
        )
        is WholesalerAlert.SaveFailed, is WholesalerAlert.DeleteFailed, is WholesalerAlert.Incomplete -> {
            val (title, message) = when (alert) {
                is WholesalerAlert.SaveFailed -> R.string.wholesaler_could_not_save to alert.message
                is WholesalerAlert.DeleteFailed -> R.string.wholesaler_could_not_delete to alert.message
                is WholesalerAlert.Incomplete -> R.string.wholesaler_could_not_save to alert.message
                else -> return
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(namedAlertTitle(stringResource(title), (alert as? WholesalerAlert.SaveFailed)?.firm), modifier = Modifier.testTag("wholesaler.alert.title")) },
                text = { Text(message, modifier = Modifier.testTag("wholesaler.alert.message")) },
                confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("wholesaler.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
            )
        }
    }
}
