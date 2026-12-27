package us.projectplanner.android.ui.materials

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.MaterialSuggestion
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.namedAlertTitle
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.theme.PPColor

// Add material / Edit material (parity A48): iOS `MaterialsAddWithCatalogueSheet` and `MaterialsOrderUnitRow`, as a
// page over the job's materials (as the catalogue editor). Words exactly as iOS; every rule is the rulebook's.

/**
 * iOS `MaterialsAddWithCatalogueSheet`: Cancel and Save in the bar (Save greyed out without a name or a quantity above
 * 0, offline, or while a save is on its way), MATERIAL (the search field or the matched catalogue item), the predictions
 * with "Use … as custom item", the predictions hint, ITEM DETAILS, QUANTITY / ORDER UNIT with the unit's hint and
 * WHAT'S IN ONE / MEASURE, DATE NEEDED and NOTES. No category suggestion chips (P82 (a)) and no duplicate warning (P68):
 * known issue #240.
 */
@Composable
internal fun MaterialLineEditorContent(
    ui: MaterialLineEditorUi,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onSearch: (String) -> Unit,
    onPick: (MaterialSuggestion) -> Unit,
    onUseCustom: () -> Unit,
    onClearMatch: () -> Unit,
    onToggleDetails: () -> Unit,
    onChange: (MaterialLineForm) -> Unit,
    onUnit: (String) -> Unit,
    onMeasure: (String) -> Unit,
    onDay: (String) -> Unit,
    onRetryUnits: () -> Unit,
) = key(ui.opened?.id) {
    // Under its line: the calendar and the day marked on it are never another line's after Android ended the app (known issue #1543).
    val form = ui.form
    var picking by rememberSaveable { mutableStateOf(false) }
    PPPage(
        plainBar = true,
        title = stringResource(if (ui.opened == null) R.string.material_line_add_title else R.string.material_line_edit_title),
        tag = "materialLine",
        onBack = null,
        inlineTitle = true,
        barStays = true,
        actions = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("materialLine.cancel")) {
                Text(stringResource(R.string.material_line_cancel), color = Color.White)
            }
            TextButton(onClick = onSave, enabled = ui.saveEnabled, modifier = Modifier.testTag("materialLine.save")) {
                Text(stringResource(R.string.material_line_save), color = if (ui.saveEnabled) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        ui.blocked?.let { message -> item { OfflineNote(message, "materialLine.offline") } }
        item { Section(stringResource(R.string.material_line_section_material)) }
        val matched = form.selected
        item {
            if (matched != null) MatchedCard(matched, form.editMatched, onToggleDetails, onClearMatch)
            else SearchField(form.query, onSearch)
        }
        if (form.showsSuggestions) {
            if (ui.suggestionsUnavailable) {
                item { RulesUnavailableRow("materialLine.suggestions", modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
            } else {
                item { Suggestions(form.query, ui.suggestions, ui.catalogueUnread, onPick, onUseCustom) }
            }
        }
        if (matched == null) item { Hint() }
        if (form.showsDetails) {
            item { Section(stringResource(R.string.material_line_section_details)) }
            item {
                // iOS `customDetailsSection`: the boxes stand straight on the page, no card round them.
                Column(Modifier.testTag("materialLine.details")) {
                    if (matched == null) {
                        Field(stringResource(R.string.material_line_item_name), form.name, required = true, placeholder = stringResource(R.string.material_line_item_name_placeholder), tag = "materialLine.itemName") { onChange(form.copy(name = it)) }
                    }
                    Field(stringResource(R.string.material_line_category), form.category, required = true, placeholder = stringResource(R.string.material_line_category_placeholder), tag = "materialLine.category") { onChange(form.copy(category = it)) }
                    if (ui.categoryChips.isNotEmpty()) {
                        CategoryChips(ui.categoryChips, "materialLine.chips", Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { onChange(form.copy(category = it)) }
                    }
                    Field(null, form.brand, placeholder = stringResource(R.string.material_line_manufacturer), tag = "materialLine.manufacturer") { onChange(form.copy(brand = it)) }
                    Field(null, form.productCode, placeholder = stringResource(R.string.material_line_code_optional), tag = "materialLine.code") { onChange(form.copy(productCode = it)) }
                    Field(null, form.size, placeholder = stringResource(R.string.material_line_size_optional), tag = "materialLine.size") { onChange(form.copy(size = it)) }
                    Field(null, form.websiteURL, placeholder = stringResource(R.string.material_line_website), keyboard = KeyboardType.Uri, tag = "materialLine.website") { onChange(form.copy(websiteURL = it)) }
                }
            }
        }
        val units = ui.units
        if (units == null) {
            item { RulesRetry("materialLine.units", onRetryUnits) }
        } else {
            item { QuantityRow(ui, units, onChange, onUnit, onMeasure) }
        }
        item { Section(stringResource(R.string.material_line_date_needed)) }
        item {
            PPCard(radius = 11.dp, tag = "materialLine.date", onClick = { picking = true }) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(if (form.dayKey.isEmpty()) ui.noDateText else MaterialsFormat.medium(form.dayKey), color = PPInk.Ink, modifier = Modifier.testTag("materialLine.date.value"))
                }
            }
        }
        item { Section(stringResource(R.string.material_line_notes)) }
        item {
            OutlinedTextField(
                value = form.notes,
                onValueChange = { onChange(form.copy(notes = it)) },
                placeholder = { Text(stringResource(R.string.material_line_notes_placeholder)) },
                minLines = 2,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = RoundedCornerShape(11.dp),
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).spokenHint(stringResource(R.string.material_line_notes_placeholder), form.notes).testTag("materialLine.notes"),
            )
        }
        ui.serverWait?.let { item { ServerWaitNote(it, "materialLine", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) } }
    }
    if (picking) {
        OrganizationDayPickerDialog(
            initialKey = form.dayKey.ifEmpty { null },
            okText = stringResource(R.string.material_line_ok),
            cancelText = stringResource(R.string.material_line_cancel),
            onDismiss = { picking = false },
            onPicked = { onDay(it); picking = false },
            okTag = "materialLine.date.ok",
            tag = "materialLine.dayPicker",
        )
    }
}

@Composable
private fun Section(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
    )
}

/** iOS: the magnifying glass and "Try 2.5mm LS or a product code", outlined in the brand colour. */
@Composable
private fun SearchField(query: String, onSearch: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onSearch,
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialsTheme.Primary) },
        placeholder = { Text(stringResource(R.string.material_line_search), fontSize = 13.sp) },
        singleLine = true,
        // What is typed here becomes a custom item's name ("Use “…” as custom item").
        keyboardOptions = materialKeyboard(KeyboardType.Text),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card,
            focusedBorderColor = MaterialsTheme.Primary, unfocusedBorderColor = MaterialsTheme.Primary,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).spokenHint(stringResource(R.string.material_line_search), query).testTag("materialLine.search"),
    )
}

/** iOS `matchedCard`: the item, its brand, code and size, ⚙ (this line's details) and ✕ (not this item). */
@Composable
private fun MatchedCard(item: MaterialSuggestion, editing: Boolean, onToggleDetails: () -> Unit, onClear: () -> Unit) {
    PPCard(radius = 20.dp, tag = "materialLine.matched") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f, fill = false).testTag("materialLine.matched.name"))
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Green, modifier = Modifier.size(14.dp))
                    }
                    Text(item.brandText, fontSize = 11.sp, color = PPInk.Ink2)
                    item.productCode?.let { Text(stringResource(R.string.material_line_code, it), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialsTheme.PrimaryText) }
                    item.sizeText.ifEmpty { null }?.let { Text(it, fontSize = 11.sp, color = PPInk.Ink2) }
                }
                RoundButton(Icons.Rounded.Settings, stringResource(R.string.material_line_edit_details), MaterialsTheme.Primary, MaterialsTheme.PrimaryTint, "materialLine.matched.details", onToggleDetails)
                Spacer(Modifier.width(8.dp))
                RoundButton(Icons.Rounded.Close, stringResource(R.string.material_line_clear_match), PPInk.Ink2, PPInk.Page, "materialLine.matched.clear", onClear)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(if (editing) R.string.material_line_matched_edit else R.string.material_line_matched_auto),
                fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.GreenText,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPInk.GreenTint).padding(8.dp).testTag("materialLine.matched.note"),
            )
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, tint: Color, background: Color, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(background).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp)) }
}

/** iOS `suggestionsList`: "N matches" / "No items match", each prediction, then "Use “…” as custom item". [unread]: nothing found in a catalogue nobody read. */
@Composable
private fun Suggestions(query: String, suggestions: List<MaterialSuggestion>, unread: NotRead?, onPick: (MaterialSuggestion) -> Unit, onUseCustom: () -> Unit) {
    PPCard(radius = 20.dp, tag = "materialLine.suggestions") {
        Text(
            if (suggestions.isEmpty() && unread != null) stringResource(if (unread == NotRead.FAILED) R.string.list_not_read_failed else R.string.list_not_read)
            else if (suggestions.isEmpty()) stringResource(R.string.material_line_no_match) else pluralStringResource(R.plurals.material_line_matches, suggestions.size, suggestions.size),
            fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp).testTag("materialLine.suggestions.count"),
        )
        // iOS: the matches scroll in a list of 420 at most, so "Use “…” as custom item" and the boxes under it stay near.
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).testTag("materialLine.suggestions.list")) {
            suggestions.forEach { s -> SuggestionRow(s, query, onPick) }
        }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onUseCustom).padding(9.dp).testTag("materialLine.useCustom"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(MaterialsTheme.Well), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(stringResource(R.string.material_line_use_custom, query), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText)
                Text(stringResource(R.string.material_line_use_custom_detail), fontSize = 11.sp, color = PPInk.Ink2)
            }
        }
    }
}

/** iOS `suggestionRow`: the box (catalogue) or clock (used before), the name, "Brand · Code · Unit · Size: x", and where it is from. */
@Composable
private fun SuggestionRow(s: MaterialSuggestion, query: String, onPick: (MaterialSuggestion) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(s) }.background(MaterialsTheme.PrimaryTint.copy(alpha = 0.35f))
            .padding(9.dp).testTag("materialLine.suggestion.${s.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(MaterialsTheme.PrimaryTint), contentAlignment = Alignment.Center) {
            Icon(if (s.fromCatalogue) Icons.Rounded.Inventory2 else Icons.Rounded.History, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(highlighted(s.name, query), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            Text(subtitle(s), fontSize = 11.sp, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("materialLine.suggestion.${s.id}.subtitle"))
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(if (s.fromCatalogue) R.string.material_line_in_catalogue else R.string.material_line_previously_used),
            fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText,
        )
    }
}

/** iOS `highlighted`: the first place the typed words stand in the name, on pale amber. */
@Composable
private fun highlighted(name: String, query: String): AnnotatedString {
    val typed = query.trim()
    val at = if (typed.isEmpty()) -1 else name.indexOf(typed, ignoreCase = true)
    val tint = PPInk.AmberTint
    return buildAnnotatedString {
        append(name)
        if (at >= 0) addStyle(SpanStyle(background = tint), at, at + typed.length)
    }
}

/** iOS `autocompleteSubtitle`: `materialBrandText` · code or "—" · the unit with what is in one · "Size: " `materialSizeText`. */
@Composable
private fun subtitle(s: MaterialSuggestion): String {
    val unit = if (s.content.isEmpty()) s.unitLabel else stringResource(R.string.material_line_unit_in_one, s.unitLabel, s.content)
    val parts = mutableListOf(s.brandText, s.productCode ?: stringResource(R.string.material_line_no_code), unit)
    if (s.sizeText.isNotEmpty()) parts += stringResource(R.string.material_line_size, s.sizeText)
    return parts.joinToString(" · ")
}

/** iOS `customHint`: the lightbulb and how predictions work. */
@Composable
private fun Hint() {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialsTheme.PrimaryTint).padding(8.dp)
            .testTag("materialLine.hint"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lightbulb, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(7.dp))
        Text(stringResource(R.string.material_line_hint), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText)
    }
}

/** iOS `MaterialsOrderUnitRow`: QUANTITY and ORDER UNIT, the unit's hint, then WHAT'S IN ONE and MEASURE when it has measures. */
@Composable
private fun QuantityRow(ui: MaterialLineEditorUi, units: List<UnitOption>, onChange: (MaterialLineForm) -> Unit, onUnit: (String) -> Unit, onMeasure: (String) -> Unit) {
    val form = ui.form
    val unit = ui.unit
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                SmallLabel(stringResource(R.string.material_line_quantity))
                OutlinedTextField(
                    value = form.quantity,
                    onValueChange = { onChange(form.copy(quantity = it)) },
                    placeholder = { Text(stringResource(R.string.material_line_quantity_placeholder)) },
                    singleLine = true,
                    // iOS `.keyboardType(detail?.decimalQuantity == true ? .decimalPad : .numberPad)`.
                    keyboardOptions = KeyboardOptions(keyboardType = if (unit?.decimalQuantity == true) KeyboardType.Decimal else KeyboardType.Number),
                    shape = RoundedCornerShape(11.dp),
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().spokenField(stringResource(R.string.material_line_quantity), form.quantity).testTag("materialLine.quantity"),
                )
            }
            Column(Modifier.weight(1f)) {
                SmallLabel(stringResource(R.string.material_line_order_unit))
                Menu(
                    value = unit?.label ?: form.orderUnit,
                    options = units.map { it.unit to it.label },
                    tag = "materialLine.unit",
                    onPick = onUnit,
                )
            }
        }
        unit?.hint?.ifEmpty { null }?.let { Text(it, fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.testTag("materialLine.unitHint")) }
        val measures = unit?.measures.orEmpty()
        if (measures.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    SmallLabel(stringResource(R.string.material_line_whats_in_one))
                    OutlinedTextField(
                        value = form.contentAmount,
                        onValueChange = { onChange(form.copy(contentAmount = it)) },
                        placeholder = { Text(stringResource(R.string.material_line_whats_in_one_placeholder)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(11.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth().spokenField(stringResource(R.string.material_line_whats_in_one), form.contentAmount).testTag("materialLine.contentAmount"),
                    )
                }
                Column(Modifier.weight(1f)) {
                    SmallLabel(stringResource(R.string.material_line_measure))
                    Menu(
                        value = form.contentMeasure ?: measures.first(),
                        options = measures.map { it to it },
                        tag = "materialLine.measure",
                        onPick = onMeasure,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallLabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.padding(bottom = 6.dp))
}

/** iOS `Picker(...).pickerStyle(.menu)`: the value, tapped for the menu of options. */
@Composable
private fun Menu(value: String, options: List<Pair<String, String>>, tag: String, onPick: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(11.dp)).background(PPInk.Card)
                .border(0.5.dp, PPInk.Line, RoundedCornerShape(11.dp))
                .clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 12.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, color = MaterialsTheme.PrimaryText, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("$tag.value"))
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = MaterialsTheme.Primary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { open = false; onPick(key) },
                    modifier = Modifier.testTag("$tag.option.$key"),
                )
            }
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line,
)

/** iOS's keyboard for words starts with a capital letter; one for an address, an email or a number does not. */
internal fun materialKeyboard(type: KeyboardType) = KeyboardOptions(
    capitalization = if (type == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
    keyboardType = type,
)

/** A text field with iOS's small label (red * when required) over it; no label where iOS has none. */
@Composable
private fun Field(
    label: String?,
    value: String,
    required: Boolean = false,
    placeholder: String,
    keyboard: KeyboardType = KeyboardType.Text,
    tag: String,
    onChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        if (label != null) {
            Row {
                Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
                if (required) Text("*", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText)
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text(placeholder) },
            singleLine = true,
            keyboardOptions = materialKeyboard(keyboard),
            shape = RoundedCornerShape(10.dp),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().then(if (label != null) Modifier.spokenField(label, value) else Modifier.spokenHint(placeholder, value)).testTag(tag),
        )
    }
}

/** iOS "Could not save" / "Could Not Delete Material" (OK), or "Couldn't load the rules — try again". */
@Composable
internal fun MaterialLineAlertDialog(alert: MaterialLineAlert, onDismiss: () -> Unit, onRetry: () -> Unit, onAddAnyway: () -> Unit = {}) {
    if (LocalAppLockCovering.current) return
    when (alert) {
        is MaterialLineAlert.Duplicate -> DuplicateMaterialDialog(alert.message, onDismiss, onAddAnyway)
        is MaterialLineAlert.RulesUnavailable -> AlertDialog(
            onDismissRequest = onDismiss,
            title = alert.item?.let { { Text(it, modifier = Modifier.testTag("materialLine.alert.title")) } },
            text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("materialLine.alert.rulesUnavailable")) },
            // With nothing to repeat (the sheet that asked has closed), the words with OK only.
            confirmButton = {
                if (alert.retry != null) TextButton(onClick = onRetry, modifier = Modifier.testTag("materialLine.alert.retry")) { Text(stringResource(R.string.try_again)) }
                else TextButton(onClick = onDismiss, modifier = Modifier.testTag("materialLine.alert.ok")) { Text(stringResource(R.string.material_line_ok)) }
            },
            dismissButton = { if (alert.retry != null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.material_line_cancel)) } },
        )
        is MaterialLineAlert.SaveFailed -> FailedDialog(namedAlertTitle(stringResource(R.string.material_line_could_not_save), alert.item), alert.message, onDismiss)
        is MaterialLineAlert.DeleteFailed -> FailedDialog(namedAlertTitle(stringResource(R.string.materials_could_not_delete), alert.item), alert.message, onDismiss)
    }
}

@Composable
private fun FailedDialog(title: String, message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, modifier = Modifier.testTag("materialLine.alert.title")) },
        text = { Text(message, modifier = Modifier.testTag("materialLine.alert.message")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("materialLine.alert.ok")) { Text(stringResource(R.string.material_line_ok)) } },
    )
}

/** iOS "Add" (`Label("Add", systemImage: "plus")`, bordered prominent capsule in the brand colour) on the day's header. */
@Composable
internal fun AddLineButton(onAdd: () -> Unit) = CompositionLocalProvider(
    // As high as the row's other buttons, and higher only where larger text needs it.
    LocalMinimumInteractiveComponentSize provides 0.dp,
) {
    Button(
        onClick = onAdd,
        shape = CircleShape,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = Modifier.heightIn(min = 34.dp).testTag("materials.add"),
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.materials_add), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
