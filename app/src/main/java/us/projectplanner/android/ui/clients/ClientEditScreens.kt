package us.projectplanner.android.ui.clients

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.namedAlertTitle
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.materials.RulesRetry

/**
 * New Client or Edit Client while it is open (true), else nothing (false), with their alerts either way. [deleteGate]:
 * `canDeleteClient`'s answer for Edit Client.
 */
@Composable
internal fun clientEditorHost(c: ClientEditorController, deleteGate: PageGate = PageGate.Locked): Boolean {
    val editor by c.editor.collectAsState()
    val alert by c.alert.collectAsState()
    val confirmDelete by c.confirmDelete.collectAsState()
    val open = editor
    if (open != null) {
        BackHandler(onBack = c::cancel)
        ClientEditorContent(open, onCancel = c::cancel, onSave = c::save, onChange = c::change, deleteGate = deleteGate, onDelete = c::askDelete, onRetry = c::retryBlocked)
        if (confirmDelete) ClientDeleteConfirm(open.opened?.text("name").orEmpty(), onDelete = c::delete, onCancel = c::cancelDelete)
    }
    alert?.let { ClientAlertDialog(it, onDismiss = c::dismissAlert, onRetry = c::retryAlert) }
    return open != null
}

/**
 * iOS `CreateClientView` / `EditClientView`: Cancel in the bar, "Client Information" (Client Name, Email, Phone, Address),
 * "Create Client" or "Save Changes" greyed out without a name, and "Delete Client" on Edit when [deleteGate] is open.
 * With no rulebook answer yet it says so where Delete would be; the page asks again by itself.
 */
@Composable
internal fun ClientEditorContent(
    ui: ClientEditorUi,
    onCancel: () -> Unit = {},
    onSave: () -> Unit = {},
    onChange: (ClientInput) -> Unit = {},
    deleteGate: PageGate = PageGate.Locked,
    onDelete: () -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val new = ui.opened == null
    val input = ui.input
    PPPage(
        plainBar = true,
        title = stringResource(if (new) R.string.client_new_title else R.string.client_edit_title),
        tag = "clientEditor",
        onBack = null,
        inlineTitle = true,
        actions = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("clientEditor.cancel")) {
                Text(stringResource(R.string.catalogue_cancel), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        ui.blocked?.let { item { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "clientEditor.offline") } } }
        if (ui.rulesUnavailable) item { RulesRetry("clientEditor", onRetry) }
        ui.serverWait?.let { item { ServerWaitNote(it, "clientEditor", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
        item { GroupTitle(stringResource(R.string.client_information)) }
        item {
            PPCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ClientField(R.string.client_name, input.name, "clientEditor.name", KeyboardType.Text, KeyboardCapitalization.Words) { onChange(input.copy(name = it)) }
                    ClientField(R.string.client_email, input.email, "clientEditor.email", KeyboardType.Email) { onChange(input.copy(email = it)) }
                    ClientField(R.string.client_phone, input.phone, "clientEditor.phone", KeyboardType.Phone) { onChange(input.copy(phone = it)) }
                    ClientField(R.string.client_address, input.address, "clientEditor.address", KeyboardType.Text, KeyboardCapitalization.Words) { onChange(input.copy(address = it)) }
                }
            }
        }
        item { WideButton(stringResource(if (new) R.string.client_create else R.string.client_save), "clientEditor.save", ui.saveEnabled, ui.busy, onClick = onSave) }
        if (!new && deleteGate == PageGate.Unanswered) item {
            RulesUnavailableRow("clientEditor.delete", modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
        if (!new && deleteGate == PageGate.Open) item {
            TextButton(
                onClick = onDelete, enabled = ui.free,
                colors = ButtonDefaults.textButtonColors(containerColor = PPInk.Card, contentColor = PPInk.RedText, disabledContainerColor = PPInk.Card, disabledContentColor = PPInk.Ink3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp).testTag("clientEditor.delete"),
            ) { Text(stringResource(R.string.client_delete), fontWeight = FontWeight.SemiBold) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ClientField(label: Int, value: String, tag: String, keyboard: KeyboardType, capitals: KeyboardCapitalization = KeyboardCapitalization.None, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(stringResource(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitals),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = PPInk.Line),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/** iOS's full-width button: brand, or grey while it cannot be pressed. */
@Composable
internal fun WideButton(text: String, tag: String, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White, disabledContainerColor = PPInk.Slate, disabledContentColor = Color.White),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp).testTag(tag),
    ) {
        if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), color = Color.White, strokeWidth = 2.dp)
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

/** iOS alert "Delete Client": Cancel / Delete. [name]: the client's stored one, whatever is typed in the form. */
@Composable
internal fun ClientDeleteConfirm(name: String, onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.client_delete), modifier = Modifier.testTag("clientEditor.deleteConfirm")) },
        text = { Text(stringResource(R.string.client_delete_message, name)) },
        confirmButton = {
            TextButton(onClick = onDelete, modifier = Modifier.testTag("clientEditor.deleteConfirm.delete")) { Text(stringResource(R.string.client_delete_button), color = PPInk.RedText) }
        },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("clientEditor.deleteConfirm.cancel")) { Text(stringResource(R.string.catalogue_cancel)) } },
    )
}

@Composable
internal fun ClientAlertDialog(alert: ClientAlert, onDismiss: () -> Unit, onRetry: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val (title, message) = when (alert) {
        is ClientAlert.Created -> stringResource(R.string.client_created_title) to stringResource(R.string.client_created_message, alert.name)
        is ClientAlert.NotSaved -> namedAlertTitle(stringResource(R.string.client_not_saved), alert.client) to alert.message
        is ClientAlert.NotDeleted -> namedAlertTitle(stringResource(R.string.client_not_deleted), alert.client) to alert.message
        is ClientAlert.RulesUnavailable -> alert.client to stringResource(R.string.engine_failed)
    }
    val retry = (alert as? ClientAlert.RulesUnavailable)?.retry != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = title?.let { { Text(it, modifier = Modifier.testTag("client.alert.title")) } },
        text = { Text(message, modifier = Modifier.testTag("client.alert.message")) },
        confirmButton = {
            if (retry) TextButton(onClick = onRetry, modifier = Modifier.testTag("client.alert.retry")) { Text(stringResource(R.string.try_again)) }
            else TextButton(onClick = onDismiss, modifier = Modifier.testTag("client.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) }
        },
        dismissButton = { if (retry) TextButton(onClick = onDismiss) { Text(stringResource(R.string.catalogue_cancel)) } },
    )
}
