package us.projectplanner.android.ui.site

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Settings
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.VariationTwinWarning
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.SaidStrip
import us.projectplanner.android.ui.components.dashedEdge
import us.projectplanner.android.ui.components.notReadNow
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.files.AttachmentPicker
import us.projectplanner.android.ui.files.PreparingLine
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.materials.RulesRetry
import us.projectplanner.android.ui.theme.PPColor

// The variation form (parity A52): iOS `VariationEditorSheet`. Words exactly as iOS; every figure, refusal and stored line
// is the rulebook's, asked by `VariationEditorController`.

/** What the form can do; one object so the screens and their tests pass it whole. */
interface VariationEditorActions {
    fun cancel()
    fun save()
    fun retry()
    fun setHeading(text: String)
    fun setDescription(text: String)
    fun setNumber(text: String)
    fun useNextNumber()
    fun openLabour()
    fun cancelLabour()
    fun chooseTrade(trade: String)
    fun addTrade(typed: String)
    fun setOperatives(text: String)
    fun bumpOperatives(by: Int)
    fun setHours(text: String)
    fun bumpHours(by: Double)
    fun commitLabour()
    fun addSeparateLabour()
    fun mergeLabour()
    fun editLabour(id: String)
    fun removeLabour(id: String)
    fun setMaterial(value: MaterialComposer)
    fun pickMaterial(hit: VariationMaterialHit)
    fun commitMaterial()
    fun cancelMaterial()
    fun editMaterial(id: String)
    fun removeMaterial(id: String)
    fun setCustom(value: VariationCostInput)
    fun commitCustom()
    fun cancelCustom()
    fun editCustom(id: String)
    fun removeCustom(id: String)
    fun setSubcontractor(value: VariationCostInput)
    fun commitSubcontractor()
    fun cancelSubcontractor()
    fun editSubcontractor(id: String)
    fun removeSubcontractor(id: String)
    fun removeEvidence(id: String)
    /** "Stop waiting" for the photos and files on their way. */
    fun stopWaiting()
    fun undo()
    /** The field [VariationEditorUi.focus] names has the keyboard now: it is not asked for again. */
    fun focused() {}
}

/**
 * New variation / Edit variation. iOS keeps the totals and "Save variation" at the foot of the screen; with very large
 * text they are the last thing in the form instead, so the fields always have room.
 */
@Composable
internal fun VariationEditorContent(ui: VariationEditorUi, actions: VariationEditorActions, picker: AttachmentPicker = AttachmentPicker({}, {}, {})) {
    var picking by rememberSaveable { mutableStateOf(false) }
    // "All trades" stands in for the form: where it was scrolled to and "More detail" are kept for the way back.
    val pages = rememberSaveableStateHolder()
    if (picking) {
        BackHandler { picking = false }
        VariationTradesContent(
            ui.trades,
            onChoose = { actions.chooseTrade(it); picking = false },
            onAdd = { actions.addTrade(it); picking = false },
            onClose = { picking = false },
            rulesUnavailable = ui.tradesUnavailable,
            onRetry = actions::retry,
        )
        return
    }
    pages.SaveableStateProvider("editor") { EditorPage(ui, actions, picker) { picking = true } }
}

/** The form is being saved: its boxes and buttons are off, as what they changed would not be sent. */
private val LocalHeld = compositionLocalOf { false }

@Composable
private fun EditorPage(ui: VariationEditorUi, actions: VariationEditorActions, picker: AttachmentPicker, onPick: () -> Unit) = CompositionLocalProvider(LocalHeld provides ui.busy) {
    val pinned = LocalDensity.current.fontScale <= PINNED_FOOTER_MAX_SCALE
    Column(Modifier.fillMaxSize().background(PPInk.Page).imePadding()) {
        Box(Modifier.weight(1f)) {
            PPPage(
                plainBar = true,
                title = stringResource(if (ui.editingId == null) R.string.variation_editor_new else R.string.variation_editor_edit),
                tag = "variationEditor",
                onBack = null,
                inlineTitle = true,
                actions = {
                    BarButton(stringResource(R.string.variation_editor_cancel), "variationEditor.cancel", onClick = actions::cancel)
                    BarButton(stringResource(R.string.variation_editor_save), "variationEditor.save", enabled = ui.canSave, onClick = actions::save)
                },
            ) {
                ui.blocked?.let { item { Box(Modifier.padding(horizontal = 16.dp)) { OfflineNote(it, "variationEditor.offline") } } }
                ui.trackerUnread?.let { item { Box(Modifier.padding(horizontal = 16.dp)) { OfflineNote(numberingUnread(it), "variationEditor.numbering") } } }
                if (ui.noName) item { ErrorLine(VariationEditorError.NoName, "variationEditor.noName") }
                if (ui.rulesUnavailable) item { RulesRetry("variationEditor", actions::retry) }
                item { DetailsCard(ui, actions) }
                item { LabourCard(ui, actions, onPick) }
                item { MaterialsCard(ui, actions) }
                if (ui.canSeeCosts) {
                    item { CustomCard(ui, actions) }
                    item { SubcontractorsCard(ui, actions) }
                }
                item { EvidenceCard(ui, actions, picker) }
                ui.evidenceNotice?.let { item { Text(it, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("variations.evidence.keptNotice")) } }
                if (!pinned) {
                    ui.toast?.let { item { Toast(it, actions::undo) } }
                    item { Footer(ui, actions::save) }
                }
            }
        }
        // iOS says it at the end of the form. Under it here: in sight from either Save, and from a row far up.
        ui.error?.let { SaidStrip(if (pinned) Modifier else Modifier.navigationBarsPadding()) { ErrorLine(it) } }
        if (pinned) {
            ui.toast?.let { Toast(it, actions::undo) }
            Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
            Footer(ui, actions::save, Modifier.navigationBarsPadding())
        }
    }
}

/** Up to this text size the foot stays on screen, as iOS; above it, it scrolls with the form. */
private const val PINNED_FOOTER_MAX_SCALE = 1.3f

@Composable
private fun BarButton(text: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.defaultMinSize(minWidth = 1.dp).testTag(tag)) {
        Text(text, color = if (enabled) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
    }
}

// MARK: - Cards

/** iOS `formCard()`: radius 22, a hairline, 12 between cards. */
@Composable
private fun FormCard(tag: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.padding(horizontal = 14.dp).padding(top = 12.dp).fillMaxWidth().clip(shape).background(PPInk.Card).border(1.dp, PPInk.Line, shape).testTag(tag)) { content() }
}

/** iOS `sectionHeader`: the name and its pill, green once there is something in it. */
@Composable
private fun CardHeader(title: String, pill: String, active: Boolean, tag: String) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = PPInk.Ink, modifier = Modifier.spokenAsHeading())
        Text(
            pill, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = if (active) PPInk.GreenText else PPInk.Ink,
            modifier = Modifier.clip(CircleShape).background(if (active) PPInk.GreenTint else PPInk.SlateTint).padding(horizontal = 12.dp, vertical = 5.dp).testTag(tag),
        )
    }
}

@Composable
private fun CardBody(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp)) { content() }

@Composable
private fun Quiet(text: String, tag: String? = null) =
    Text(text, fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.padding(vertical = 4.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier))

/** iOS `formMicroLabel()`. */
@Composable
private fun MicroLabel(text: String) = Text(text.uppercase(), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = PPInk.Ink2)

/** The tinted box the lines are typed in (iOS: blue while a line is being changed). */
@Composable
private fun Composer(editing: Boolean, tag: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.padding(top = 10.dp).fillMaxWidth().clip(shape).background(if (editing) PPInk.BlueTint else PPInk.SlateTint)
            .border(1.dp, if (editing) PPInk.Blue.copy(alpha = 0.3f) else PPInk.Line, shape).padding(12.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) { content() }
}

/** [spoken]: what the screen reader says, where the iPhone says more than the box shows ("Qty": "Quantity or length"). */
@Composable
private fun Field(
    value: String, label: String, tag: String, decimal: Boolean = false, onDone: (() -> Unit)? = null, spoken: String = label,
    focus: Boolean = false, onFocused: () -> Unit = {}, onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(label, color = PPInk.Ink2) },
        enabled = !LocalHeld.current,
        singleLine = true,
        textStyle = TextStyle(fontSize = 16.sp, color = PPInk.Ink),
        keyboardOptions = siteKeyboard(decimal, if (onDone != null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = onDone?.let { done -> { done() } }),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, disabledContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line, disabledBorderColor = PPInk.Line),
        modifier = Modifier.fillMaxWidth().takesFocus(focus, onFocused).spokenField(spoken, value).testTag(tag),
    )
}

/** iOS `focusedField = …`: the keyboard goes to this field when [asked], once ([VariationEditorActions.focused]). */
@Composable
private fun Modifier.takesFocus(asked: Boolean, onFocused: () -> Unit): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(asked) {
        if (asked) {
            requester.requestFocus()
            onFocused()
        }
    }
    return focusRequester(requester)
}

/** Two fields side by side (iOS), or one under the other when [room], at the phone's text size, is not there for both. */
@Composable
private fun SideBySide(room: Dp, secondWeight: Float, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints {
        if (maxWidth >= room * LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { first() }
                Box(Modifier.weight(secondWeight)) { second() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { first(); second() }
        }
    }
}

/** iOS `composerButton`: filled blue, or plain on the card. */
@Composable
private fun RowScope.ComposerButton(text: String, primary: Boolean, tag: String, mayPress: Boolean = true, onClick: () -> Unit) {
    val enabled = mayPress && !LocalHeld.current
    Box(
        Modifier.weight(1f).heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(14.dp))
            .background(if (primary) PPInk.BrandFill else PPInk.Card)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = if (primary) Color.White else PPInk.Ink2, textAlign = TextAlign.Center) }
}

/** A line of a card: what it is, its figure, Edit and Remove (iOS `gearshape` and `xmark`). */
@Composable
private fun LineRowEdit(tag: String, title: String, details: List<String>, figure: String?, editing: Boolean, last: Boolean, onEdit: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.testTag(tag)) {
        FlowRow(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (editing) PPInk.BlueTint else Color.Transparent).padding(horizontal = if (editing) 10.dp else 0.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).widthIn(min = 110.dp)) {
                Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                details.filter { it.isNotEmpty() }.forEach { Text(it, fontSize = 12.5.sp, color = PPInk.Ink2) }
            }
            if (figure != null) {
                Text(
                    figure, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = PPInk.Ink,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(PPInk.SlateTint).padding(horizontal = 11.dp, vertical = 5.dp).testTag("$tag.figure"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                LineButton(Icons.Rounded.Settings, stringResource(R.string.variation_editor_edit_line, title), "$tag.edit", PPInk.Ink2, PPInk.Card, onEdit)
                LineButton(Icons.Rounded.Close, stringResource(R.string.variation_editor_remove_line, title), "$tag.remove", PPInk.Red, PPInk.RedTint, onRemove, edge = PPInk.Red.copy(alpha = 0.26f))
            }
        }
        if (!editing && !last) Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
    }
}

@Composable
private fun LineButton(icon: ImageVector, label: String, tag: String, tint: Color, fill: Color, onClick: () -> Unit, edge: Color = PPInk.Line) {
    Box(
        Modifier.size(48.dp).clickable(enabled = !LocalHeld.current, role = Role.Button, onClick = onClick).semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(11.dp)
        Box(Modifier.size(34.dp).clip(shape).background(fill).border(1.dp, edge, shape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        }
    }
}

/** [hours] as the rulebook wrote them ([VariationFigures.hoursTexts]); "—" until it has. */
private fun VariationFigures.hoursText(hours: Double?): String = hoursTexts[hours] ?: VariationEditorUi.DASH

// MARK: - Details

@Composable
private fun DetailsCard(ui: VariationEditorUi, actions: VariationEditorActions) {
    var numbering by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    FormCard("variationEditor.details") {
        // The two fields have 16 of their own inside, as the number has around it (iOS: plain text on the card, no boxes).
        Column(Modifier.padding(top = 14.dp, bottom = 8.dp)) {
            val note = stringResource(
                when (ui.numberNote) {
                    VariationNumberNote.NEXT_IN_TRACKER -> R.string.variation_editor_next_in_tracker
                    VariationNumberNote.NEXT -> R.string.variation_editor_next_number
                    VariationNumberNote.OWN -> R.string.variation_editor_your_number
                    VariationNumberNote.FIXED -> R.string.variation_editor_fixed
                },
            )
            val number = ui.number ?: VariationEditorUi.DASH
            val label = stringResource(R.string.variation_editor_number_label, number)
            Box(
                Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(enabled = ui.editingId == null && ui.number != null && !ui.busy, role = Role.Button) { numbering = true }
                    .semantics { contentDescription = label }.testTag("variationEditor.number"),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    stringResource(R.string.variation_editor_number, number, note), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = PPInk.VioletText,
                    modifier = Modifier.clip(CircleShape).background(PPInk.VioletTint).padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            OutlinedTextField(
                value = ui.heading,
                onValueChange = actions::setHeading,
                placeholder = { Text(stringResource(R.string.variation_editor_heading), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink2) },
                textStyle = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink),
                enabled = !ui.busy,
                singleLine = true,
                keyboardOptions = siteKeyboard(),
                colors = bareFieldColours(),
                modifier = Modifier.fillMaxWidth().spokenHint(stringResource(R.string.variation_editor_heading), ui.heading).testTag("variationEditor.heading"),
            )
            OutlinedTextField(
                value = ui.description,
                onValueChange = actions::setDescription,
                placeholder = { Text(stringResource(R.string.variation_editor_description), fontSize = 15.sp, color = PPInk.Ink2) },
                textStyle = TextStyle(fontSize = 15.sp, color = PPInk.Ink2),
                enabled = !ui.busy,
                minLines = if (expanded) 8 else 3,
                maxLines = if (expanded) 8 else 3,
                keyboardOptions = siteKeyboard(),
                colors = bareFieldColours(),
                modifier = Modifier.fillMaxWidth().spokenHint(stringResource(R.string.variation_editor_description), ui.description).testTag("variationEditor.description"),
            )
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.padding(horizontal = 4.dp).testTag("variationEditor.more")) {
                Text(stringResource(if (expanded) R.string.variation_editor_less else R.string.variation_editor_more), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = PPInk.BlueText)
            }
        }
    }
    if (numbering) {
        NumberDialog(ui.number.orEmpty(), own = ui.numberNote == VariationNumberNote.OWN, onSave = { actions.setNumber(it); numbering = false }, onNext = { actions.useNextNumber(); numbering = false }, onCancel = { numbering = false })
    }
}

@Composable
private fun bareFieldColours() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent, disabledBorderColor = Color.Transparent,
    focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, disabledContainerColor = PPInk.Card,
)

/** iOS alert "VO number": Save, "Use next number" once a number has been typed, Cancel. */
@Composable
private fun NumberDialog(number: String, own: Boolean, onSave: (String) -> Unit, onNext: () -> Unit, onCancel: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf(number) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.variation_editor_number_title)) },
        text = {
            Field(typed, stringResource(R.string.variation_editor_number_title), "variationEditor.number.field", onDone = { onSave(typed) }) { typed = it }
        },
        confirmButton = { TextButton(onClick = { onSave(typed) }, modifier = Modifier.testTag("variationEditor.number.save")) { Text(stringResource(R.string.variation_editor_save)) } },
        dismissButton = {
            FlowRow {
                if (own) TextButton(onClick = onNext, modifier = Modifier.testTag("variationEditor.number.next")) { Text(stringResource(R.string.variation_editor_use_next)) }
                TextButton(onClick = onCancel, modifier = Modifier.testTag("variationEditor.number.cancel")) { Text(stringResource(R.string.variation_editor_cancel)) }
            }
        },
    )
}

// MARK: - Labour

@Composable
private fun LabourCard(ui: VariationEditorUi, actions: VariationEditorActions, onPick: () -> Unit) {
    val hours = ui.figures.labourHours
    FormCard("variationEditor.labour") {
        CardHeader(stringResource(R.string.variation_editor_labour), stringResource(R.string.variations_hrs_chip, ui.figures.hoursText(hours)), (hours ?: 0.0) > 0, "variationEditor.labour.total")
        CardBody {
            if (ui.labour.isEmpty()) Quiet(stringResource(R.string.variation_editor_no_labour))
            ui.labour.forEachIndexed { index, line ->
                LineRowEdit(
                    "variationEditor.labour.$index", line.text("trade").orEmpty(), listOfNotNull(ui.figures.crewTexts[line.id]),
                    stringResource(R.string.variations_hrs_chip, ui.figures.hoursText(line.number("hours"))),
                    editing = ui.labourComposer.editId == line.id, last = index == ui.labour.lastIndex,
                    onEdit = { actions.editLabour(line.id) }, onRemove = { actions.removeLabour(line.id) },
                )
            }
            if (ui.labourComposer.open) LabourComposerBox(ui, actions, onPick) else DashedButton(stringResource(R.string.variation_editor_add_labour), "variationEditor.labour.add", onClick = actions::openLabour)
        }
    }
}

@Composable
private fun DashedButton(text: String, tag: String, mayPress: Boolean = true, onClick: () -> Unit) {
    val enabled = mayPress && !LocalHeld.current
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.45f).clip(shape).dashedEdge(16.dp, PPInk.Line)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(12.dp).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = PPInk.BlueText, textAlign = TextAlign.Center) }
}

@Composable
private fun LabourComposerBox(ui: VariationEditorUi, actions: VariationEditorActions, onPick: () -> Unit) {
    val composer = ui.labourComposer
    val editing = composer.editId != null
    Composer(editing, "variationEditor.labour.composer") {
        MicroLabel(stringResource(if (editing) R.string.variation_editor_editing_line else R.string.variation_editor_new_labour))
        val trade = if (composer.trade.isEmpty()) stringResource(R.string.variation_editor_choose_trade) else stringResource(R.string.variation_editor_change_the_trade, composer.trade)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(PPInk.Card).clickable(enabled = !ui.busy, role = Role.Button, onClick = onPick)
                .semantics { contentDescription = trade }.padding(13.dp).testTag("variationEditor.labour.trade"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val none = composer.trade.isEmpty()
            Text(composer.trade.ifEmpty { stringResource(R.string.variation_editor_choose_trade) }, fontSize = 16.sp, fontWeight = if (none) FontWeight.Normal else FontWeight.SemiBold, color = if (none) PPInk.Ink2 else PPInk.Ink, modifier = Modifier.spokenByItsRow().weight(1f))
            Text(stringResource(R.string.variation_editor_change_trade), fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.spokenByItsRow())
        }
        if (composer.trade.isEmpty() && ui.tradesUnavailable) RulesRetry("variationEditor.trades", actions::retry)
        if (composer.trade.isEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ui.tradeChips.forEachIndexed { index, trade -> Chip(trade, "variationEditor.labour.chip.$index", PPInk.Ink) { actions.chooseTrade(trade) } }
                Chip(stringResource(R.string.variation_editor_all_trades), "variationEditor.labour.allTrades", PPInk.BlueText, onPick)
            }
        }
        Stepper(
            stringResource(R.string.variation_editor_operatives), composer.operatives, "variationEditor.labour.operatives",
            stringResource(R.string.variation_editor_operatives_field), stringResource(R.string.variation_editor_fewer_operatives), stringResource(R.string.variation_editor_more_operatives),
            canLower = (composer.crew ?: 1) > 1, decimal = false,
            onLower = { actions.bumpOperatives(-1) }, onRaise = { actions.bumpOperatives(1) }, onType = actions::setOperatives,
        )
        Stepper(
            stringResource(R.string.variation_editor_hours_each), composer.hours, "variationEditor.labour.hours",
            stringResource(R.string.variation_editor_hours_field), stringResource(R.string.variation_editor_fewer_hours), stringResource(R.string.variation_editor_more_hours),
            canLower = composer.hoursEach > 0, decimal = true,
            onLower = { actions.bumpHours(-0.5) }, onRaise = { actions.bumpHours(0.5) }, onType = actions::setHours,
            // iOS puts the Add button over the keyboard while the hours are typed, but not while the box asks about the trade.
            onDone = if (composer.canCommit && ui.sameTradeLine == null) actions::commitLabour else null,
            focus = ui.focus == VariationEditorField.HOURS, onFocused = actions::focused,
        )
        if (ui.hourShortcuts.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ui.hourShortcuts.forEachIndexed { index, day -> Chip(day.label, "variationEditor.labour.hours.$index", PPInk.BlueText) { actions.setHours(numberInput(day.hours)) } }
            }
        }
        val twin = ui.sameTradeLine
        if (twin != null) SameTradeBox(composer, ui.figures.twinWarning, actions)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (editing || composer.trade.isNotEmpty()) ComposerButton(stringResource(R.string.variation_editor_cancel), false, "variationEditor.labour.cancel", onClick = actions::cancelLabour)
            val total = ui.figures.composerHours
            val title = when {
                editing -> stringResource(R.string.variation_editor_update_line)
                total != null && total > 0 -> stringResource(R.string.variation_editor_add_hours, ui.figures.hoursText(total))
                else -> stringResource(R.string.variation_editor_add)
            }
            ComposerButton(title, true, "variationEditor.labour.commit", mayPress = composer.canCommit, onClick = actions::commitLabour)
        }
    }
}

/** iOS's amber box over "Add separate" and "Merge", in place of Cancel and Add, while the trade is on the variation already. */
@Composable
private fun SameTradeBox(composer: LabourComposer, warning: VariationTwinWarning?, actions: VariationEditorActions) {
    if (warning != null) Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(PPInk.AmberTint).padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag("variationEditor.labour.sameTrade"),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text("⚠", fontSize = 13.sp, color = PPInk.AmberText)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = PPInk.AmberText)) { append(warning.bold) }
                append(warning.rest)
            },
            fontSize = 12.5.sp, color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("variationEditor.labour.sameTrade.text"),
        )
    }
    val separate: @Composable RowScope.() -> Unit = { ComposerButton(stringResource(R.string.variation_editor_add_separate), false, "variationEditor.labour.separate", mayPress = composer.canCommit, onClick = actions::addSeparateLabour) }
    val merge: @Composable RowScope.() -> Unit = { ComposerButton(stringResource(R.string.variation_editor_merge), true, "variationEditor.labour.merge", mayPress = composer.canCommit, onClick = actions::mergeLabour) }
    // In large text each has the whole width.
    if (LocalDensity.current.fontScale > PINNED_FOOTER_MAX_SCALE) {
        Row { separate() }
        Row { merge() }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { separate(); merge() }
    }
}

@Composable
private fun Chip(text: String, tag: String, colour: Color, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(enabled = !LocalHeld.current, role = Role.Button, onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colour, modifier = Modifier.clip(CircleShape).background(PPInk.Card).border(1.dp, PPInk.Line, CircleShape).padding(horizontal = 13.dp, vertical = 8.dp))
    }
}

/** iOS `stepperBox`: −, the number to type over, +. */
@Composable
private fun Stepper(
    title: String, value: String, tag: String, field: String, fewer: String, more: String, canLower: Boolean, decimal: Boolean,
    onLower: () -> Unit, onRaise: () -> Unit, onType: (String) -> Unit, onDone: (() -> Unit)? = null, focus: Boolean = false, onFocused: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.Card).padding(10.dp)) {
        MicroLabel(title)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StepButton("−", fewer, "$tag.less", canLower, onLower)
            OutlinedTextField(
                value = value,
                onValueChange = onType,
                enabled = !LocalHeld.current,
                singleLine = true,
                textStyle = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = PPInk.Ink, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = onDone?.let { done -> { done() } }),
                shape = RoundedCornerShape(11.dp),
                colors = bareFieldColours(),
                modifier = Modifier.weight(1f).takesFocus(focus, onFocused).spokenField(field, value).testTag(tag),
            )
            StepButton("+", more, "$tag.more", true, onRaise)
        }
    }
}

@Composable
private fun StepButton(sign: String, label: String, tag: String, mayPress: Boolean, onClick: () -> Unit) {
    val enabled = mayPress && !LocalHeld.current
    Box(
        Modifier.size(48.dp).alpha(if (enabled) 1f else 0.3f).clip(RoundedCornerShape(11.dp)).background(PPInk.SlateTint)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(sign, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = PPInk.BlueText, modifier = Modifier.spokenByItsRow()) }
}

// MARK: - Materials

@Composable
private fun MaterialsCard(ui: VariationEditorUi, actions: VariationEditorActions) {
    FormCard("variationEditor.materials") {
        CardHeader(stringResource(R.string.variation_materials), pluralStringResource(R.plurals.variation_editor_lines, ui.materials.size, ui.materials.size), ui.materials.isNotEmpty(), "variationEditor.materials.total")
        CardBody {
            if (ui.materials.isEmpty()) Quiet(stringResource(R.string.variation_editor_no_materials))
            ui.materials.forEachIndexed { index, line ->
                LineRowEdit(
                    "variationEditor.material.$index", line.text("name").orEmpty(), emptyList(), line.text("quantity").orEmpty(),
                    editing = ui.materialComposer.editId == line.id, last = index == ui.materials.lastIndex,
                    onEdit = { actions.editMaterial(line.id) }, onRemove = { actions.removeMaterial(line.id) },
                )
            }
            MaterialComposerBox(ui, actions)
        }
    }
}

@Composable
private fun MaterialComposerBox(ui: VariationEditorUi, actions: VariationEditorActions) {
    val composer = ui.materialComposer
    val editing = composer.editId != null
    Composer(editing, "variationEditor.material.composer") {
        MicroLabel(stringResource(if (editing) R.string.variation_editor_editing_line else R.string.variation_editor_new_material))
        SideBySide(
            230.dp, secondWeight = 0.55f,
            {
                Field(
                    composer.name, stringResource(R.string.variation_editor_material_name), "variationEditor.material.name", onDone = actions::commitMaterial,
                    focus = ui.focus == VariationEditorField.MATERIAL_NAME, onFocused = actions::focused,
                ) { actions.setMaterial(composer.copy(name = it)) }
            },
            {
                Field(
                    composer.quantity, stringResource(R.string.variation_editor_quantity_short), "variationEditor.material.quantity", decimal = true, onDone = actions::commitMaterial,
                    spoken = stringResource(R.string.variation_editor_quantity_spoken), focus = ui.focus == VariationEditorField.MATERIAL_QUANTITY, onFocused = actions::focused,
                ) { actions.setMaterial(composer.copy(quantity = it)) }
            },
        )
        if (ui.units.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(PPInk.Card).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                ui.units.forEach { unit ->
                    val on = composer.unit == unit
                    val label = stringResource(R.string.variation_editor_unit, unit)
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(if (on) PPInk.BrandFill else Color.Transparent)
                            .clickable(enabled = !ui.busy, role = Role.RadioButton) { actions.setMaterial(composer.copy(unit = unit)) }
                            .semantics { contentDescription = label; selected = on }.testTag("variationEditor.material.unit.$unit"),
                        contentAlignment = Alignment.Center,
                    ) { Text(unit, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (on) Color.White else PPInk.Ink2, modifier = Modifier.spokenByItsRow()) }
                }
            }
        }
        if (ui.suggestionsUnavailable) RulesRetry("variationEditor.material.suggestions", actions::retry)
        if (ui.suggestions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.Card).testTag("variationEditor.material.suggestions")) {
                ui.suggestions.forEachIndexed { index, hit ->
                    if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !ui.busy, role = Role.Button) { actions.pickMaterial(hit) }.padding(horizontal = 13.dp, vertical = 14.dp).testTag("variationEditor.material.suggestion.$index"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(hit.name, fontSize = 14.5.sp, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        Text(hit.unit, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (editing) ComposerButton(stringResource(R.string.variation_editor_cancel), false, "variationEditor.material.cancel", onClick = actions::cancelMaterial)
            ComposerButton(stringResource(if (editing) R.string.variation_editor_update_line else R.string.variation_editor_add_material), true, "variationEditor.material.commit", mayPress = composer.name.isNotBlank(), onClick = actions::commitMaterial)
        }
    }
}

// MARK: - Custom items and subcontractors (`canSeeVariationCosts`)

@Composable
private fun CustomCard(ui: VariationEditorUi, actions: VariationEditorActions) {
    val typed = ui.customComposer
    FormCard("variationEditor.custom") {
        CardHeader(stringResource(R.string.variation_editor_custom), ui.figures.customTotal ?: VariationEditorUi.DASH, ui.customLines.isNotEmpty(), "variationEditor.custom.total")
        CardBody {
            if (ui.customLines.isEmpty()) Quiet(stringResource(R.string.variation_editor_no_custom))
            ui.customRows.forEachIndexed { index, line ->
                LineRowEdit("variationEditor.custom.$index", line.title, listOf(line.detail, line.figure), null, editing = typed.id == line.id, last = index == ui.customLines.lastIndex, onEdit = { actions.editCustom(line.id) }, onRemove = { actions.removeCustom(line.id) })
            }
            Composer(typed.id.isNotEmpty(), "variationEditor.custom.composer") {
                MicroLabel(stringResource(if (typed.id.isEmpty()) R.string.variation_editor_new_custom else R.string.variation_editor_editing_line))
                Field(typed.name, stringResource(R.string.variation_editor_name), "variationEditor.custom.name") { actions.setCustom(typed.copy(name = it)) }
                Field(typed.description, stringResource(R.string.variation_editor_line_description), "variationEditor.custom.description") { actions.setCustom(typed.copy(description = it)) }
                CostFields(typed, stringResource(R.string.variation_editor_cost_each, ui.currencySymbol), "variationEditor.custom", actions::setCustom)
                LineTotal(ui.figures.customComposerTotal, "variationEditor.custom.lineTotal")
                CostButtons(typed.id.isEmpty(), stringResource(R.string.variation_editor_add_custom), "variationEditor.custom", actions::cancelCustom, actions::commitCustom)
            }
        }
    }
}

@Composable
private fun SubcontractorsCard(ui: VariationEditorUi, actions: VariationEditorActions) {
    val typed = ui.subcontractorComposer
    FormCard("variationEditor.subcontractors") {
        CardHeader(stringResource(R.string.variation_editor_subcontractors), ui.figures.subcontractorTotal ?: VariationEditorUi.DASH, ui.subcontractorLines.isNotEmpty(), "variationEditor.subcontractors.total")
        CardBody {
            if (ui.subcontractorLines.isEmpty()) Quiet(stringResource(R.string.variation_editor_no_subcontractors))
            ui.subcontractorRows.forEachIndexed { index, line ->
                val quote = if (line.detail.isEmpty()) "" else stringResource(R.string.variation_editor_quote, line.detail)
                LineRowEdit("variationEditor.subcontractor.$index", line.title, listOf(quote, line.figure), null, editing = typed.id == line.id, last = index == ui.subcontractorLines.lastIndex, onEdit = { actions.editSubcontractor(line.id) }, onRemove = { actions.removeSubcontractor(line.id) })
            }
            Composer(typed.id.isNotEmpty(), "variationEditor.subcontractor.composer") {
                MicroLabel(stringResource(if (typed.id.isEmpty()) R.string.variation_editor_new_subcontractor else R.string.variation_editor_editing_line))
                if (ui.firms.isNotEmpty()) FirmPicker(ui.firms) { (id, name) -> actions.setSubcontractor(typed.copy(subcontractorId = id, name = name)) }
                Field(typed.name, stringResource(R.string.variation_editor_subcontractor_name), "variationEditor.subcontractor.name") { actions.setSubcontractor(typed.copy(name = it)) }
                Field(typed.quoteNumber, stringResource(R.string.variation_editor_quote_number), "variationEditor.subcontractor.quote") { actions.setSubcontractor(typed.copy(quoteNumber = it)) }
                CostFields(typed, stringResource(R.string.variation_editor_cost, ui.currencySymbol), "variationEditor.subcontractor", actions::setSubcontractor)
                LineTotal(ui.figures.subcontractorComposerTotal, "variationEditor.subcontractor.lineTotal")
                CostButtons(typed.id.isEmpty(), stringResource(R.string.variation_editor_add_subcontractor), "variationEditor.subcontractor", actions::cancelSubcontractor, actions::commitSubcontractor)
            }
        }
    }
}

@Composable
private fun CostFields(typed: VariationCostInput, costLabel: String, tag: String, onChange: (VariationCostInput) -> Unit) {
    SideBySide(
        270.dp, secondWeight = 1f,
        { Field(typed.quantity, stringResource(R.string.variation_editor_quantity), "$tag.quantity", decimal = true) { onChange(typed.copy(quantity = it)) } },
        { Field(typed.cost, costLabel, "$tag.cost", decimal = true) { onChange(typed.copy(cost = it)) } },
    )
}

@Composable
private fun LineTotal(total: String?, tag: String) =
    Text(stringResource(R.string.variation_editor_line_total, total ?: VariationEditorUi.DASH), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag(tag))

@Composable
private fun CostButtons(isNew: Boolean, add: String, tag: String, onCancel: () -> Unit, onCommit: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isNew) ComposerButton(stringResource(R.string.variation_editor_cancel), false, "$tag.cancel", onClick = onCancel)
        ComposerButton(if (isNew) add else stringResource(R.string.variation_editor_update_line), true, "$tag.commit", onClick = onCommit)
    }
}

/** iOS menu "Pick a subcontractor". */
@Composable
private fun FirmPicker(firms: List<Pair<String, String>>, onPick: (Pair<String, String>) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = !LocalHeld.current, role = Role.Button) { open = true }.testTag("variationEditor.subcontractor.pick"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.Groups, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.variation_editor_pick_subcontractor), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = PPInk.BlueText)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            firms.forEachIndexed { index, firm ->
                DropdownMenuItem(text = { Text(firm.second) }, onClick = { open = false; onPick(firm) }, modifier = Modifier.testTag("variationEditor.subcontractor.firm.$index"))
            }
        }
    }
}

// MARK: - Evidence, the error line, the foot and the undo note

/** iOS `evidenceCard`: the files on the variation and the ones waiting for Save, and the three ways to add one. */
@Composable
private fun EvidenceCard(ui: VariationEditorUi, actions: VariationEditorActions, picker: AttachmentPicker) {
    val files = ui.evidence
    val limit = ui.evidenceLimit
    val full = limit != null && files.size >= limit
    var choosing by rememberSaveable { mutableStateOf(false) }
    FormCard("variationEditor.evidence") {
        CardHeader(stringResource(R.string.variation_evidence), pluralStringResource(R.plurals.variation_editor_files, files.size, files.size), files.isNotEmpty(), "variationEditor.evidence.total")
        CardBody {
            files.forEachIndexed { index, file -> EvidenceRow(file, "variationEditor.evidence.$index", enabled = !ui.busy) { actions.removeEvidence(file.id) } }
            if (ui.checkingFiles) PreparingLine("variationEditor.evidence.coming", start = 0.dp, actions::stopWaiting)
            val canAdd = limit != null && !ui.busy && !full
            if (files.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().dashedEdge(18.dp, PPInk.Line).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.variation_evidence_none), fontSize = 13.5.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(if (canAdd) 1f else 0.45f).clip(RoundedCornerShape(14.dp)).background(PPInk.SlateTint)
                            .clickable(enabled = canAdd, role = Role.Button) { choosing = true }.padding(12.dp).testTag("variationEditor.takePhotosOrChooseFiles"),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.variation_evidence_add_first), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center) }
                    if (limit != null) EvidenceNote(stringResource(R.string.variation_evidence_as_many, limit))
                }
            } else {
                DashedButton(stringResource(R.string.variation_evidence_add_more), "variationEditor.addMoreEvidence", mayPress = canAdd) { choosing = true }
                if (limit != null) EvidenceNote(
                    stringResource(if (full) R.string.variation_evidence_limit else R.string.variation_evidence_added, files.size, limit), Modifier.padding(top = 9.dp),
                )
            }
        }
    }
    if (choosing) EvidenceChoices(picker) { choosing = false }
}

@Composable
private fun EvidenceNote(text: String, modifier: Modifier = Modifier) =
    Text(text, fontSize = 12.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = modifier.fillMaxWidth().testTag("variationEditor.evidence.note"))

/** One file: iOS's badge (its extension), its name, "— queued" while it waits for Save, and Remove. */
@Composable
private fun EvidenceRow(file: VariationEvidenceRow, tag: String, enabled: Boolean, onRemove: () -> Unit) {
    val badge = file.name.substringAfterLast('.', "").take(4).uppercase()
    Row(
        Modifier.padding(top = 7.dp).fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(PPInk.SlateTint).padding(start = 11.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            badge.ifEmpty { stringResource(R.string.variation_evidence_file) }, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = PPInk.BlueText,
            modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(PPInk.BlueTint).padding(horizontal = 6.dp, vertical = 8.dp),
        )
        Text(
            if (file.queued) stringResource(R.string.variation_evidence_queued, file.name) else file.name,
            fontSize = 13.5.sp, color = PPInk.Ink, modifier = Modifier.weight(1f).padding(vertical = 8.dp).testTag("$tag.name"),
        )
        Box(Modifier.alpha(if (enabled) 1f else 0.4f)) {
            LineButton(Icons.Rounded.Close, stringResource(R.string.variation_editor_remove_line, file.name), "$tag.remove", PPInk.Red, PPInk.RedTint, { if (enabled) onRemove() }, edge = PPInk.Red.copy(alpha = 0.26f))
        }
    }
}

/** iOS `.confirmationDialog("Evidence")`: Take photo, Photo library, Choose files, Cancel. */
@Composable
private fun EvidenceChoices(picker: AttachmentPicker, onClose: () -> Unit) {
    @Composable
    fun choice(text: Int, tag: String, open: () -> Unit) = TextButton(
        onClick = { onClose(); open() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
    ) { Text(stringResource(text)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.variation_evidence)) },
        text = {
            Column {
                choice(R.string.variation_evidence_take_photo, "variationEditor.takePhoto", picker.camera)
                choice(R.string.variation_evidence_library, "variationEditor.photoLibrary", picker.library)
                choice(R.string.variation_evidence_choose_files, "variationEditor.chooseFiles", picker.files)
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("variationEditor.cancel2")) { Text(stringResource(R.string.variation_editor_cancel)) } },
    )
}

@Composable
internal fun variationErrorText(error: VariationEditorError): String = when (error) {
    is VariationEditorError.Words -> error.text
    is VariationEditorError.OpenLine -> error.text
    VariationEditorError.Hours -> stringResource(R.string.variation_editor_hours_unavailable)
    VariationEditorError.Rules -> stringResource(R.string.engine_failed)
    VariationEditorError.NoName -> stringResource(R.string.variation_editor_no_name)
    VariationEditorError.NotRead -> stringResource(R.string.variation_editor_not_read)
    is VariationEditorError.SavedWithoutFiles -> when (val why = error.why) {
        null -> pluralStringResource(R.plurals.variation_evidence_not_uploaded, error.count, error.count)
        else -> stringResource(R.string.variation_evidence_saved_but, variationErrorText(why))
    }
    is VariationEditorError.EvidenceOverLimit ->
        stringResource(R.string.variation_evidence_full, error.limit) + ". " + pluralStringResource(R.plurals.variation_evidence_not_added, error.count, error.count)
    is VariationEditorError.FileNotRemoved -> stringResource(R.string.variation_evidence_not_removed, variationErrorText(error.why))
    VariationEditorError.TradeNotAdded -> stringResource(R.string.variation_editor_trade_not_added)
}

/** [variationErrorText] where no page is drawn: what the app says once the page has closed. */
internal fun Resources.variationErrorText(error: VariationEditorError): String = when (error) {
    is VariationEditorError.Words -> error.text
    is VariationEditorError.OpenLine -> error.text
    VariationEditorError.Hours -> getString(R.string.variation_editor_hours_unavailable)
    VariationEditorError.Rules -> getString(R.string.engine_failed)
    VariationEditorError.NoName -> getString(R.string.variation_editor_no_name)
    VariationEditorError.NotRead -> getString(R.string.variation_editor_not_read)
    is VariationEditorError.SavedWithoutFiles -> when (val why = error.why) {
        null -> getQuantityString(R.plurals.variation_evidence_not_uploaded, error.count, error.count)
        else -> getString(R.string.variation_evidence_saved_but, variationErrorText(why))
    }
    is VariationEditorError.EvidenceOverLimit ->
        getString(R.string.variation_evidence_full, error.limit) + ". " + getQuantityString(R.plurals.variation_evidence_not_added, error.count, error.count)
    is VariationEditorError.FileNotRemoved -> getString(R.string.variation_evidence_not_removed, variationErrorText(error.why))
    VariationEditorError.TradeNotAdded -> getString(R.string.variation_editor_trade_not_added)
}

@Composable
private fun ErrorLine(error: VariationEditorError, tag: String = "variationEditor.error") {
    Text(
        variationErrorText(error), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.RedText,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Assertive }.testTag(tag),
    )
}

@Composable
private fun Footer(ui: VariationEditorUi, onSave: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).testTag("variationEditor.footer"), verticalArrangement = Arrangement.spacedBy(9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val hours = ui.figures.labourHours
            FootPill(stringResource(R.string.variations_hrs_chip, ui.figures.hoursText(hours)), (hours ?: 0.0) > 0)
            FootPill(pluralStringResource(R.plurals.variation_editor_materials, ui.materials.size, ui.materials.size), ui.materials.isNotEmpty())
            FootPill(pluralStringResource(R.plurals.variation_editor_evidence_files, ui.evidence.size, ui.evidence.size), ui.evidence.isNotEmpty())
        }
        Row { ComposerButton(stringResource(if (ui.busy) R.string.variation_editor_saving else R.string.variation_editor_save_variation), true, "variationEditor.saveVariation", mayPress = ui.canSave, onClick = onSave) }
        // iOS shows this line on Edit too, where nothing is reopened and nobody is told (known issue #515).
        if (ui.editingId == null) {
            Text(stringResource(R.string.variation_editor_saves_as, ui.jobName), fontSize = 12.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.testTag("variationEditor.savesAs"))
        }
    }
}

@Composable
private fun FootPill(text: String, on: Boolean) {
    Text(
        text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) PPInk.GreenText else PPInk.Ink2,
        modifier = Modifier.clip(CircleShape).background(if (on) PPInk.GreenTint else PPInk.Card).border(1.dp, if (on) Color.Transparent else PPInk.Line, CircleShape).padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

/** iOS `undoToast`: navy, white words, "Undo" after a remove. */
@Composable
private fun Toast(toast: VariationToast, onUndo: () -> Unit) {
    val text = when (toast) {
        is VariationToast.Removed -> stringResource(R.string.variation_editor_removed, toast.name)
        is VariationToast.Updated -> stringResource(R.string.variation_editor_updated, toast.name)
        is VariationToast.Merged -> stringResource(R.string.variation_editor_merged, toast.trade, toast.hours ?: VariationEditorUi.DASH)
        is VariationToast.EvidenceFull -> stringResource(R.string.variation_evidence_full, toast.limit)
        is VariationToast.EvidenceRoom -> pluralStringResource(R.plurals.variation_evidence_room, toast.room, toast.room)
    }
    Row(
        Modifier.padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ToastNavy).padding(horizontal = 16.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("variationEditor.toast"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = Color.White, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        if (toast is VariationToast.Removed) {
            TextButton(onClick = onUndo, modifier = Modifier.testTag("variationEditor.undo")) { Text(stringResource(R.string.variation_editor_undo), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ToastBlue) }
        }
    }
}

/** iOS `undoToast`'s own colours, the same in light and dark. */
private val ToastNavy = Color(0xFF0E1726)
private val ToastBlue = Color(0xFF7FB0FF)

// MARK: - All trades

/** iOS sheet "All trades": search, "+ Custom trade" and the rulebook's list ([VariationEditorUi.trades]). */
@Composable
internal fun VariationTradesContent(
    trades: List<String>, onChoose: (String) -> Unit, onAdd: (String) -> Unit, onClose: () -> Unit,
    rulesUnavailable: Boolean = false, onRetry: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") }
    // iOS `focusedField = .customTrade`: the keyboard opens on the name once, when "+ Custom trade" is tapped.
    var nameAsked by remember { mutableStateOf(false) }
    val shown = if (query.isBlank()) trades else trades.filter { it.contains(query.trim(), ignoreCase = true) }
    PPPage(title = stringResource(R.string.variation_editor_all_trades), tag = "variationTrades", onBack = onClose, inlineTitle = true, plainBar = true) {
        item { Column(Modifier.padding(16.dp)) { Field(query, stringResource(R.string.variation_editor_search_trades), "variationTrades.search") { query = it } } }
        item {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (adding) {
                    Field(typed, stringResource(R.string.variation_editor_trade_name), "variationTrades.name", onDone = { onAdd(typed) }, spoken = stringResource(R.string.variation_editor_trade_name_spoken), focus = nameAsked, onFocused = { nameAsked = false }) { typed = it }
                    Row { ComposerButton(stringResource(R.string.variation_editor_add), true, "variationTrades.add", mayPress = typed.isNotBlank()) { onAdd(typed) } }
                    Quiet(stringResource(R.string.variation_editor_trade_note), "variationTrades.note")
                } else {
                    DashedButton(stringResource(R.string.variation_editor_custom_trade), "variationTrades.custom") { adding = true; nameAsked = true }
                }
            }
        }
        if (rulesUnavailable) item { RulesRetry("variationTrades", onRetry) }
        itemsIndexed(shown, key = { _, trade -> trade }) { index, trade ->
            Column {
                Text(
                    trade, fontSize = 15.5.sp, color = PPInk.Ink,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onChoose(trade) }.padding(horizontal = 16.dp, vertical = 14.dp).testTag("variationTrades.row.$index"),
                )
                Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
            }
        }
    }
}

// MARK: - The list's and the detail page's parts

/** What is said while the job's tracker settings, which number its variations, are not read ([VariationsPage.trackerUnread]). */
@Composable
private fun numberingUnread(why: NotRead): String = stringResource(if (notReadNow(why) == null) R.string.loading else R.string.variations_tracker_not_loaded)

/** iOS "Add variation" at the foot of the list, greyed out with the reason while the job's details are not loaded or its tracker could not be read ([VariationEditorController.canAdd]). */
@Composable
internal fun AddVariationBar(enabled: Boolean, trackerUnread: NotRead? = null, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PPInk.Page).navigationBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.42f).clip(CircleShape).background(PPInk.BrandFill)
                .clickable(enabled = enabled, role = Role.Button, onClick = onAdd).padding(horizontal = 16.dp, vertical = 13.dp).testTag("variations.add"),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            Text(stringResource(R.string.variations_add), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
        if (!enabled) {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(if (trackerUnread == NotRead.FAILED) R.string.variations_tracker_not_loaded else R.string.variations_add_no_name), fontSize = 13.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.testTag("variations.add.off"))
        }
    }
}

/** iOS alert "Submit to client?": Mark submitted / Cancel. */
@Composable
internal fun SubmitVariationDialog(onSubmit: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.variation_submit_title), modifier = Modifier.testTag("variation.submit")) },
        text = { Text(stringResource(R.string.variation_submit_message)) },
        confirmButton = { TextButton(onClick = onSubmit, modifier = Modifier.testTag("variation.submit.confirm")) { Text(stringResource(R.string.variation_submit_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("variation.submit.cancel")) { Text(stringResource(R.string.variation_editor_cancel)) } },
    )
}

/** The alert's title, on the page and when the app says it ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
internal val VariationAlert.title: Int
    get() = when (about) {
        VariationAlert.About.STATUS -> R.string.variation_status_failed
        VariationAlert.About.EDIT -> R.string.variation_editor_edit
        VariationAlert.About.SAVE -> R.string.variation_editor_save_variation
        VariationAlert.About.SAVED -> R.string.variation_saved_title
        VariationAlert.About.TRADE -> R.string.variation_editor_trade_not_added_title
    }

/** The alert's words, after the variation they are about when it names one ([VariationAlert.of]): "VO-003 on High Street: …". */
@Composable
private fun variationAlertText(alert: VariationAlert): String {
    val words = variationErrorText(alert.error)
    return alert.of?.let { stringResource(R.string.variation_alert_of, it.number, it.jobName, words) } ?: words
}

/** [variationAlertText] where no page is drawn: what the app says once the page has closed. */
internal fun Resources.variationAlertText(alert: VariationAlert): String {
    val words = variationErrorText(alert.error)
    return alert.of?.let { getString(R.string.variation_alert_of, it.number, it.jobName, words) } ?: words
}

/** The alert as the app says it once the page has closed; null: one it does not say. [said] and [named] give the words. */
internal fun VariationAlert.lateReason(said: (VariationAlert) -> String, named: (Int) -> String): LateReason? = when {
    about == VariationAlert.About.EDIT -> null
    // The variation is saved: never under "Change not saved".
    about == VariationAlert.About.SAVED || about == VariationAlert.About.TRADE -> LateReason.Warning(title, said(this))
    error == VariationEditorError.Rules -> LateReason.NoRules(named(title))
    else -> LateReason.Words(said(this), named(title))
}

/** iOS alert "Could not update status" / OK; the same for a variation that cannot be opened to edit, or a save whose form was closed. */
@Composable
internal fun VariationAlertDialog(alert: VariationAlert, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(alert.title), modifier = Modifier.testTag("variation.alert.title")) },
        text = { Text(variationAlertText(alert), modifier = Modifier.testTag("variation.alert.message")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("variation.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
    )
}
