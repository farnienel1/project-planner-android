package us.projectplanner.android.ui.compliance

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog

/**
 * Upload / Edit details / Replace file (iOS `OrgComplianceDocumentForm`): the file (Add and Replace, with the
 * rulebook's replace note), the type from the section's `documentTypes`, the name, "Has an expiry date" with the day,
 * then the section's issuer, reference and (insurance only) cover fields. Every word but "Add to …", "Choose a file",
 * "Change file" and "(optional)" (iOS's own) is the rulebook's `ORG_COMPLIANCE_LABELS` / section text. The check and the
 * save are the controller's. Back and Cancel close it. While saving, as iOS (owner decision 14 Dec, Q-compliance):
 * Choose file stays usable (`InsuranceAccreditationsView.swift:527`, never disabled; the controller keeps the file the
 * save is uploading, known issue #138), Cancel is off (`.disabled(saving)`, :586) and the form can't be closed any other
 * way (`.interactiveDismissDisabled(saving)`, :598): the system Back does nothing and the back arrow is hidden.
 */
@Composable
internal fun ComplianceFormDialog(
    form: ComplianceForm,
    labels: Map<String, String>,
    saveOffline: String?,
    onEdit: ((ComplianceForm) -> ComplianceForm) -> Unit,
    onChooseFile: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    val section = form.mode.section
    val heading = when (form.mode) {
        is ComplianceFormMode.Add -> stringResource(R.string.compliance_add_to, section.title)
        is ComplianceFormMode.Edit -> labels["edit"].orEmpty()
        is ComplianceFormMode.Replace -> labels["replace"].orEmpty()
    }
    Dialog(onDismissRequest = { if (!form.saving) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PPPage(systemBar = true, title = heading, tag = "orgCompliance.form", onBack = onClose.takeUnless { form.saving }) {
            if (form.mode.needsFile) {
                item {
                    PPCard(tag = "orgCompliance.form.fileCard") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = onChooseFile, modifier = Modifier.padding(horizontal = 6.dp).testTag("orgCompliance.form.chooseFile")) {
                                Text(stringResource(if (form.file == null) R.string.compliance_choose_file else R.string.compliance_change_file), fontWeight = FontWeight.SemiBold)
                            }
                            if (form.reading) {
                                val reading = stringResource(R.string.hsu_reading)
                                CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = reading }.testTag("orgCompliance.form.reading"), strokeWidth = 2.dp)
                            }
                        }
                        // A file the picker gave no name shows no name line (the stored name comes from `orgComplianceFileName`).
                        form.file?.takeIf { it.name.isNotBlank() }?.let {
                            Text(it.name, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 20.dp, end = 16.dp, bottom = 10.dp).testTag("orgCompliance.form.fileName"))
                        }
                    }
                }
                if (form.mode is ComplianceFormMode.Replace) {
                    item { Note(labels["replaceHelper"].orEmpty(), "orgCompliance.form.replaceHelper") }
                }
            }
            item {
                PPCard(tag = "orgCompliance.form.detailsCard") {
                    TypePicker(form, labels["docType"].orEmpty(), onEdit)
                    Field(labels["title"].orEmpty(), form.title, "orgCompliance.form.title", placeholder = labels["titlePlaceholder"]) { v -> onEdit { it.copy(title = v, titleTouched = true) } }
                    // One switch named by its label (iOS `Toggle(label, isOn:)`); the whole row is the tap target, 48 dp at least.
                    // Usable while saving, as iOS's, which is never disabled (`InsuranceAccreditationsView.swift:552`; owner
                    // decision 14 Dec, match the iPhone).
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = form.hasExpiry, role = Role.Switch, onValueChange = { on -> onEdit { it.copy(hasExpiry = on) } })
                            .padding(horizontal = 16.dp, vertical = 6.dp).testTag("orgCompliance.form.hasExpiry"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(labels["expiryToggle"].orEmpty(), color = PPInk.Ink, modifier = Modifier.weight(1f))
                        PPSwitch(checked = form.hasExpiry, onCheckedChange = null)
                    }
                    if (form.hasExpiry) {
                        ExpiryField(labels["expiry"].orEmpty(), form) { day -> onEdit { it.copy(expiresOn = day) } }
                    }
                }
            }
            if (form.hasExpiry) item { Note(labels["expiryHelper"].orEmpty(), "orgCompliance.form.expiryHelper") }
            item {
                PPCard(tag = "orgCompliance.form.moreCard") {
                    Field(stringResource(R.string.compliance_optional, section.issuerLabel), form.issuer, "orgCompliance.form.issuer") { v -> onEdit { it.copy(issuer = v) } }
                    Field(stringResource(R.string.compliance_optional, section.referenceLabel), form.reference, "orgCompliance.form.reference") { v -> onEdit { it.copy(reference = v) } }
                    section.coverLabel?.let { cover ->
                        Field(stringResource(R.string.compliance_optional, cover), form.cover, "orgCompliance.form.cover", number = true) { v -> onEdit { it.copy(cover = v) } }
                    }
                }
            }
            form.problem?.let { problem ->
                item {
                    Text(problemText(problem), style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag("orgCompliance.form.problem"))
                }
            }
            saveOffline?.let { item { Note(it, "orgCompliance.form.offline") } }
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onClose, enabled = !form.saving, modifier = Modifier.weight(1f).testTag("orgCompliance.form.cancel")) { Text(labels["cancel"].orEmpty()) }
                    // iOS: a spinner in Save's place while saving (`InsuranceAccreditationsView.swift:589`).
                    if (form.saving) {
                        val saving = stringResource(R.string.compliance_saving)
                        Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = saving }.testTag("orgCompliance.form.saving"), strokeWidth = 2.dp)
                        }
                    } else {
                        Button(onClick = onSave, enabled = saveOffline == null && form.mayPressSave, modifier = Modifier.weight(1f).testTag("orgCompliance.form.save")) {
                            Text(labels["save"].orEmpty())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag(tag))
}

@Composable
private fun Field(label: String, value: String, tag: String, placeholder: String? = null, number: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        // iOS leaves the keyboard as it is, which starts a sentence with a capital.
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(tag),
    )
}

/** iOS's type Picker: the section's `documentTypes`, plus a stored type it does not list (labelled by the rulebook). */
@Composable
private fun TypePicker(form: ComplianceForm, label: String, onEdit: ((ComplianceForm) -> ComplianceForm) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val types = form.mode.section.documentTypes
    val stored = (form.mode as? ComplianceFormMode.Edit)?.entry ?: (form.mode as? ComplianceFormMode.Replace)?.entry
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("orgCompliance.form.docType"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = PPInk.Ink2, modifier = Modifier.weight(1f))
            Text(form.docTypeLabel, color = PPInk.Ink, fontWeight = FontWeight.SemiBold)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            types.forEach { type ->
                DropdownMenuItem(text = { Text(type.label) }, onClick = { open = false; onEdit { it.copy(docType = type.key) } }, modifier = Modifier.testTag("orgCompliance.form.type.${type.key}"))
            }
            if (stored != null && types.none { it.key == stored.docType } && stored.docType.isNotEmpty()) {
                DropdownMenuItem(text = { Text(form.docTypeLabel) }, onClick = { open = false; onEdit { it.copy(docType = stored.docType) } })
            }
        }
    }
}

/** The expiry day (`YYYY-MM-DD`) picked on the calendar; UTC midnights only, never the phone's zone (as the claims form). */
@Composable
private fun ExpiryField(label: String, form: ComplianceForm, onPicked: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("orgCompliance.form.expiry"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = PPInk.Ink2, modifier = Modifier.weight(1f))
        Text(form.expiryText.ifBlank { form.expiresOn }, color = PPInk.Ink, fontWeight = FontWeight.SemiBold)
    }
    if (open) {
        // The organisation's calendar (known issue #135; iOS sets `OrganizationRulebookContext.timeZone` on this picker,
        // `InsuranceAccreditationsView.swift` :557). No expiry stored yet: it opens on the organisation's current month.
        OrganizationDayPickerDialog(
            initialKey = form.expiresOn,
            okText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.cancel),
            onDismiss = { open = false },
            onPicked = { key ->
                onPicked(key)
                open = false
            },
            okTag = "orgCompliance.form.expiry.ok",
            tag = "orgCompliance.form.expiry.calendar",
        )
    }
}
