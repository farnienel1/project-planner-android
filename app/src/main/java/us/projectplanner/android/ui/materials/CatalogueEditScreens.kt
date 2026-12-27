package us.projectplanner.android.ui.materials

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.namedAlertTitle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Delete
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.SaidUnderThePage
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.theme.PPColor

// The catalogue editor's screens (parity A50): iOS `MaterialCatalogueRootView`'s actions row and alerts,
// `MaterialCatalogueEditorSheet`, the detail's Remove. Words exactly as iOS; every rule is the rulebook's.

/**
 * iOS `catalogueActionsRow` ("Upload / Download", "Add item"), shown only to people `canManageMaterialCatalogue` allows.
 * Offline, "Add item" is greyed out with the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE` under it; Upload / Download
 * stays (downloading and the upload preview write nothing). "Add item" is off too until the catalogue as the server
 * holds it is [loaded]: a new item is checked against it.
 */
@Composable
internal fun CatalogueActions(manage: CatalogueManage, loaded: Boolean, onUploadDownload: () -> Unit, onAdd: () -> Unit, onRetry: () -> Unit) {
    when (manage) {
        CatalogueManage.Loading, CatalogueManage.ReadOnly -> Unit
        CatalogueManage.RulesUnavailable -> RulesRetry("catalogue.actions", onRetry)
        is CatalogueManage.Allowed -> Column(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onUploadDownload,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialsTheme.Primary),
                    modifier = Modifier.weight(1f).testTag("catalogue.uploadDownload"),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.catalogue_upload_download), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialsTheme.PrimaryText)
                }
                Button(
                    onClick = onAdd,
                    enabled = manage.blocked == null && loaded,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
                    modifier = Modifier.weight(1f).testTag("catalogue.addItem"),
                ) {
                    Icon(Icons.Rounded.AddCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.catalogue_add_item), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            manage.blocked?.let { OfflineNote(it, "catalogue.offline") }
        }
    }
}

@Composable
internal fun OfflineNote(message: String, tag: String) {
    Text(message, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.padding(top = 6.dp).testTag(tag))
}

/** "Couldn't load the rules — try again" with Try again, where the buttons would be. */
@Composable
internal fun RulesRetry(tag: String, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("$tag.rulesUnavailable"))
        Spacer(Modifier.height(8.dp))
        Button(onClick = onRetry, modifier = Modifier.testTag("$tag.retry")) { Text(stringResource(R.string.try_again)) }
    }
}

/** The detail page's "Remove from catalogue" (iOS destructive button), greyed out offline. */
@Composable
internal fun CatalogueRemoveButton(blocked: String?, busy: Boolean, onRemove: () -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        PPCard(radius = 20.dp, tag = "catalogueItem.remove", onClick = if (blocked == null && !busy) onRemove else null) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                val tint = if (blocked == null && !busy) PPInk.Red else PPInk.Ink3
                Icon(Icons.Rounded.Delete, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.catalogue_remove_from), color = PPInk.textFor(tint), fontWeight = FontWeight.Medium)
            }
        }
        blocked?.let { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "catalogueItem.offline") } }
    }
}

/** iOS `confirmationDialog("Remove from catalogue?")`: Remove / Cancel. */
@Composable
internal fun CatalogueRemoveConfirm(onRemove: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.catalogue_remove_confirm), modifier = Modifier.testTag("catalogueItem.removeConfirm")) },
        confirmButton = {
            TextButton(onClick = onRemove, modifier = Modifier.testTag("catalogueItem.removeConfirm.remove")) {
                Text(stringResource(R.string.catalogue_remove), color = PPInk.RedText)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("catalogueItem.removeConfirm.cancel")) {
                Text(stringResource(R.string.catalogue_cancel))
            }
        },
    )
}

/** iOS "Duplicate material" (Cancel / Add anyway), with the rulebook's `materialCatalogueDuplicateMessage`. */
@Composable
internal fun DuplicateMaterialDialog(message: String, onCancel: () -> Unit, onAddAnyway: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.material_duplicate_title)) },
        text = { Text(message, modifier = Modifier.testTag("material.duplicate.message")) },
        confirmButton = { TextButton(onClick = onAddAnyway, modifier = Modifier.testTag("material.duplicate.addAnyway")) { Text(stringResource(R.string.material_duplicate_add_anyway)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("material.duplicate.cancel")) { Text(stringResource(R.string.catalogue_cancel)) } },
    )
}

/** iOS `categorySuggestions`: the categories already used, as capsules on one line that scrolls; a tap fills Category. */
@Composable
internal fun CategoryChips(chips: List<String>, tag: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    Row(modifier.horizontalScroll(rememberScrollState()).testTag(tag), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.forEach { chip ->
            Text(
                chip, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText, maxLines = 1,
                modifier = Modifier.clip(CircleShape).background(MaterialsTheme.PrimaryTint).clickable(role = Role.Button) { onPick(chip) }
                    .padding(horizontal = 10.dp, vertical = 5.dp).testTag("$tag.$chip"),
            )
        }
    }
}

/** iOS "Could not save material" / "Could not delete material" (OK), or "Couldn't load the rules — try again". */
@Composable
internal fun CatalogueAlertDialog(alert: CatalogueAlert, onDismiss: () -> Unit, onRetry: () -> Unit, onAddAnyway: () -> Unit = {}) {
    if (LocalAppLockCovering.current) return
    when (alert) {
        is CatalogueAlert.Duplicate -> DuplicateMaterialDialog(alert.message, onDismiss, onAddAnyway)
        is CatalogueAlert.RulesUnavailable -> AlertDialog(
            onDismissRequest = onDismiss,
            title = alert.item?.let { { Text(it, modifier = Modifier.testTag("catalogue.alert.title")) } },
            text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("catalogue.alert.rulesUnavailable")) },
            // With nothing to repeat (the sheet that asked has closed), the words with OK only.
            confirmButton = {
                if (alert.retry != null) TextButton(onClick = onRetry, modifier = Modifier.testTag("catalogue.alert.retry")) { Text(stringResource(R.string.try_again)) }
                else TextButton(onClick = onDismiss, modifier = Modifier.testTag("catalogue.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) }
            },
            dismissButton = { if (alert.retry != null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.catalogue_cancel)) } },
        )
        is CatalogueAlert.SaveFailed, is CatalogueAlert.DeleteFailed -> {
            val (title, message) = when (alert) {
                is CatalogueAlert.SaveFailed -> R.string.catalogue_could_not_save to alert.message
                is CatalogueAlert.DeleteFailed -> R.string.catalogue_could_not_delete to alert.message
                else -> return
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(namedAlertTitle(stringResource(title), (alert as? CatalogueAlert.SaveFailed)?.item), modifier = Modifier.testTag("catalogue.alert.title")) },
                text = { Text(message, modifier = Modifier.testTag("catalogue.alert.message")) },
                confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("catalogue.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
            )
        }
    }
}

/**
 * iOS `MaterialCatalogueEditorSheet` as a page over the catalogue: Cancel and Save in the bar (Save greyed out while the
 * name is blank or a save is on its way), "Item details" (Name *, Category *, Manufacturer / Brand, Product code),
 * "ORDER UNIT" (the rulebook's units with their labels and the chosen unit's hint), "What's in one" with its measure
 * when the unit offers one, the rulebook's refusal in red, and Size. "Category suggestions" are the rulebook's
 * ([CatalogueEditorUi.categoryChips]).
 */
@Composable
internal fun CatalogueEditorContent(
    ui: CatalogueEditorUi,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onChange: (CatalogueItemInput) -> Unit,
    onUnit: (String) -> Unit,
    onMeasure: (String) -> Unit,
    onRetryUnits: () -> Unit,
) {
    // iOS says it over Size. Under the page here: in sight from the Save in the bar.
    val refused = ui.contentError?.let<String, @Composable () -> Unit> { error ->
        { Text(error, fontSize = 13.sp, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).spokenWhenItAppears().testTag("catalogueEditor.contentError")) }
    }
    SaidUnderThePage(refused) { CatalogueEditorPage(ui, onCancel, onSave, onChange, onUnit, onMeasure, onRetryUnits) }
}

@Composable
private fun CatalogueEditorPage(
    ui: CatalogueEditorUi,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onChange: (CatalogueItemInput) -> Unit,
    onUnit: (String) -> Unit,
    onMeasure: (String) -> Unit,
    onRetryUnits: () -> Unit,
) {
    val input = ui.input
    PPPage(
        plainBar = true,
        title = stringResource(if (ui.editingId == null) R.string.catalogue_new_material else R.string.catalogue_edit_material),
        tag = "catalogueEditor",
        onBack = null,
        inlineTitle = true,
        barStays = true,
        // iOS: Cancel at the start of the bar, Save at its end.
        leading = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("catalogueEditor.cancel")) {
                Text(stringResource(R.string.catalogue_cancel), color = Color.White)
            }
        },
        actions = {
            TextButton(onClick = onSave, enabled = ui.saveEnabled, modifier = Modifier.testTag("catalogueEditor.save")) {
                Text(stringResource(R.string.catalogue_save), color = if (ui.saveEnabled) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        item { SectionTitle(stringResource(R.string.catalogue_section_item_details)) }
        item {
            PPCard {
                Field(stringResource(R.string.catalogue_field_name), input.name, required = true, tag = "catalogueEditor.name") { onChange(input.copy(name = it)) }
                Field(stringResource(R.string.catalogue_field_category), input.category, required = true, placeholder = stringResource(R.string.catalogue_field_category_placeholder), tag = "catalogueEditor.category") { onChange(input.copy(category = it)) }
                Field(stringResource(R.string.catalogue_field_brand), input.brand, tag = "catalogueEditor.brand") { onChange(input.copy(brand = it)) }
                Field(stringResource(R.string.catalogue_field_code), input.productCode, tag = "catalogueEditor.code") { onChange(input.copy(productCode = it)) }
            }
        }
        if (ui.categoryChips.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.material_category_suggestions)) }
            item { CategoryChips(ui.categoryChips, "catalogueEditor.chips", Modifier.padding(horizontal = 16.dp)) { onChange(input.copy(category = it)) } }
        }
        item { SectionTitle(stringResource(R.string.catalogue_order_unit)) }
        val units = ui.units
        if (units == null) {
            item { RulesRetry("catalogueEditor.units", onRetryUnits) }
        } else {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    units.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { option -> UnitButton(option, selected = option.unit == input.orderUnit, modifier = Modifier.weight(1f)) { onUnit(option.unit) } }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    ui.unit?.hint?.let { Text(it, fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.testTag("catalogueEditor.hint")) }
                }
            }
            val measures = ui.unit?.measures.orEmpty()
            if (measures.isNotEmpty()) item {
                Column(Modifier.padding(top = 10.dp)) {
                    PPCard {
                        Field(stringResource(R.string.catalogue_whats_in_one), input.contentAmount, placeholder = stringResource(R.string.catalogue_whats_in_one_placeholder), tag = "catalogueEditor.content") { onChange(input.copy(contentAmount = it)) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.catalogue_measure), fontSize = 11.sp, color = PPInk.Ink2)
                        measures.forEach { m ->
                            val selected = m == (input.contentMeasure ?: measures.first())
                            Text(
                                m, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                color = if (selected) MaterialsTheme.PrimaryText else PPInk.Ink,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) MaterialsTheme.PrimaryTint else PPInk.Card)
                                    .spokenAsChosen(selected).clickable(role = Role.RadioButton) { onMeasure(m) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp).testTag("catalogueEditor.measure.$m"),
                            )
                        }
                    }
                }
            }
        }
        ui.serverWait?.let { item { ServerWaitNote(it, "catalogueEditor", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
        item {
            Column(Modifier.padding(top = 10.dp)) {
                PPCard {
                    Field(stringResource(R.string.catalogue_size), input.size, placeholder = stringResource(R.string.catalogue_optional), tag = "catalogueEditor.size") { onChange(input.copy(size = it)) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp).spokenAsHeading(),
    )
}

@Composable
private fun UnitButton(option: UnitOption, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Text(
        option.label,
        fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = modifier.clip(RoundedCornerShape(11.dp))
            .background(if (selected) MaterialsTheme.PrimaryTint else PPInk.Card)
            .border(if (selected) 1.5.dp else 0.5.dp, if (selected) MaterialsTheme.Primary else PPInk.Line, RoundedCornerShape(11.dp))
            .spokenAsChosen(selected).clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp).testTag("catalogueEditor.unit.${option.unit}"),
    )
}

/** iOS `textFieldRow`: a small label (red * when required) over the field. */
@Composable
private fun Field(label: String, value: String, required: Boolean = false, placeholder: String? = null, tag: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row {
            Text(label, fontSize = 10.sp, color = PPInk.Ink2)
            if (required) Text("*", fontSize = 10.sp, color = PPInk.RedText)
        }
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text(placeholder ?: label) },
            singleLine = true,
            keyboardOptions = materialKeyboard(KeyboardType.Text),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
            modifier = Modifier.fillMaxWidth().then(if (placeholder != null) Modifier.spokenField(label, value) else Modifier.spokenHint(label, value)).testTag(tag),
        )
    }
}
