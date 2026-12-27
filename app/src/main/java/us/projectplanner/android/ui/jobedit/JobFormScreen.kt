package us.projectplanner.android.ui.jobedit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.FormManager
import us.projectplanner.android.data.JobFormInput
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.clients.clientEditorHost
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.map.PinPickerDialog
import us.projectplanner.android.ui.map.WithMapTiles
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.ppDynamic
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the form's controls do. */
data class JobFormActions(
    val onCancel: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onEdit: ((JobFormInput) -> JobFormInput) -> Unit = {},
    val onPostcode: (String) -> Unit = {},
    val onLocationMode: (Boolean) -> Unit = {},
    val onApplyPicks: (Set<String>) -> Unit = {},
    val onRemoveManager: (FormManager) -> Unit = {},
    val onCreateClient: () -> Unit = {},
    val onManageJobTypes: () -> Unit = {},
)

/** Create project / Create small works ([jobId] null) or Edit a job, for the person in [session]. */
@Composable
fun JobFormScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobFormViewModel,
    jobId: String?,
    kind: String,
    onClose: () -> Unit,
    onManageJobTypes: () -> Unit = {},
    page: Page? = null,
) {
    // As on Add user: Android may close the app behind another one. First, as the form starts from what it kept.
    KeepFilledForm(now = viewModel::filled, reopen = viewModel::reopen)
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind, shared.openPages.isOpen(page)) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val closed by viewModel.closed.collectAsStateWithLifecycle()
    val office by viewModel.office.collectAsStateWithLifecycle()
    LaunchedEffect(closed) { if (closed) onClose() }
    val newClient by viewModel.clientEditor.collectAsStateWithLifecycle()
    // "Create client…" shows New Client over the form, which keeps its place and its text underneath.
    val formState = rememberSaveableStateHolder()
    if (newClient?.let { clientEditorHost(it) } == true) return
    formState.SaveableStateProvider("form") {
        WithMapTiles {
            JobFormContent(
                ui, creating = jobId == null, smallWorks = kind == "smallWorks", office = office,
                actions = JobFormActions(
                    onCancel = onClose,
                    onSave = viewModel::save,
                    onEdit = viewModel::edit,
                    onPostcode = viewModel::postcode,
                    onLocationMode = viewModel::locationMode,
                    onApplyPicks = viewModel::applyPicks,
                    onRemoveManager = viewModel::removeManager,
                    onCreateClient = { newClient?.openNew() },
                    onManageJobTypes = onManageJobTypes,
                ),
            )
        }
    }
}

/** iOS `ProjectWorksRevampColors` on Android's tokens, and the small works rust accent (`CreateSmallWorksView`). */
private object FormInk {
    val Rust: Color get() = ppDynamic(Color(0xFF993C1D), Color(0xFFF08A5D))
    /** The filled "Create small works" button, white words on it: the iPhone's one rust, light and dark. */
    val RustFill = Color(0xFF993C1D)
    val RustTint: Color get() = ppDynamic(Color(0xFFFFF0E0), Color(0xFF3A2216))
    val Amber: Color get() = ppDynamic(Color(0xFFD97805), Color(0xFFF5B93A))
    val Remove: Color get() = ppDynamic(Color(0xFFBD3333), Color(0xFFFF6369))
    val ManagerTop = Color(0xFF534AB7)
    val ManagerBottom = Color(0xFF7F78DE)
}

/** The form is being saved: its fields and buttons are off until the answer, with what was typed still to be read. */
private val LocalFormSaving = compositionLocalOf { false }

private fun accent(smallWorks: Boolean) = if (smallWorks) FormInk.Rust else PPInk.Blue
private fun accentTint(smallWorks: Boolean) = if (smallWorks) FormInk.RustTint else PPInk.BlueTint

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)

/** An organisation day key as the iPhone writes it ("Tue 1 Dec 2026"). Display only. */
internal fun dayText(key: String): String = runCatching { LocalDate.parse(key).format(dayFormat) }.getOrDefault(key)

/** The page for one state, with no live data (tests). [office] is where "Set pin on map" opens for a job without a pin. */
@Composable
internal fun JobFormContent(ui: JobFormUi, creating: Boolean, smallWorks: Boolean, actions: JobFormActions = JobFormActions(), office: MapPoint? = null) {
    val ready = ui as? JobFormUi.Ready
    val title = stringResource(
        when {
            creating && smallWorks -> R.string.job_create_title_small_works
            creating -> R.string.job_create_title_project
            smallWorks -> R.string.job_edit_title_small_works
            else -> R.string.job_edit_title_project
        },
    )
    var pickingManagers by rememberSaveable { mutableStateOf(false) }
    var settingAddress by rememberSaveable { mutableStateOf(false) }
    var pickingDay by rememberSaveable { mutableStateOf<String?>(null) }
    var settingPin by rememberSaveable { mutableStateOf(false) }
    // iOS `addressFieldsExpanded`: setting a pin folds a new job's address away behind a row that shows it again.
    var addressOpen by rememberSaveable { mutableStateOf(true) }
    // Why a save was refused stands under the form's last box, as on the iPhone (`EditProjectView.swift` :170,
    // `CreateProjectView.swift` :172), often out of sight of Save and Create: the page goes there, once for each refusal, the
    // same reason twice too, and not again when the phone is turned.
    val list = rememberLazyListState()
    val refusals = ready?.refusals
    var refusalsShown by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(refusals) {
        // Fewer than were shown: Android closed the app meanwhile, and the form counts from 0 again.
        if (refusals == null || refusals == refusalsShown) return@LaunchedEffect
        refusalsShown = refusals
        if (ready?.error == null) return@LaunchedEffect
        val last = snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 } - 1
        list.animateScrollToItem(last)
    }
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) {
            CompositionLocalProvider(LocalFormSaving provides (ready?.busy == true)) { PPPage(
                plainBar = true,
                // Save is in it; a new job's Create button has its own bar at the foot.
                barStays = !creating,
                title = title,
                tag = "jobForm",
                listState = list,
                onBack = null,
                inlineTitle = true,
                actions = {
                    TextButton(onClick = actions.onCancel, modifier = Modifier.testTag("jobForm.cancel")) {
                        Text(stringResource(R.string.job_form_cancel), color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    // iOS Edit: the Save capsule, brand when there is something valid to save.
                    if (!creating && ready != null) {
                        TextButton(
                            onClick = actions.onSave,
                            enabled = ready.canSave,
                            modifier = Modifier.testTag("jobForm.save"),
                        ) {
                            Text(
                                stringResource(R.string.job_form_save),
                                color = if (ready.canSave) Color.White else PPColor.OnNavySecondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                },
            ) {
                when (ui) {
                    JobFormUi.Loading -> item { LoadingRow("jobForm.loading") }
                    JobFormUi.RulesUnavailable -> item { RulesUnavailableRow("jobForm", modifier = Modifier.padding(24.dp)) }
                    is JobFormUi.Unread -> item { NotReadCard(ui.why, "jobForm", record = true) }
                    JobFormUi.NotFound, JobFormUi.NotAllowed -> item { UnavailableNotice(Icons.Rounded.FolderOpen, stringResource(R.string.job_unavailable), "jobForm.unavailable") }
                    is JobFormUi.Ready -> if (ui.creating) {
                        createBody(
                            ui, actions, onPickManagers = { pickingManagers = true }, onPickDay = { pickingDay = it },
                            onSetPin = { settingPin = true }, addressOpen = addressOpen, onOpenAddress = { addressOpen = true },
                        )
                    } else {
                        editBody(ui, actions, onPickManagers = { pickingManagers = true }, onPickDay = { pickingDay = it }, onSetAddress = { settingAddress = true }, onSetPin = { settingPin = true })
                    }
                }
            } }
            if (ready?.busy == true) {
                Row(
                    Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(PPInk.Card).padding(16.dp).testTag("jobForm.saving"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.job_form_saving), color = PPInk.Ink)
                }
            }
        }
        if (creating && ready != null) CreateBar(ready, actions.onSave)
    }

    if (ready != null && pickingManagers) {
        ManagersPickSheet(ready, onDone = { actions.onApplyPicks(it); pickingManagers = false }, onCancel = { pickingManagers = false })
    }
    if (ready != null && settingAddress) {
        SetAddressSheet(ready.input, actions, onClose = { settingAddress = false })
    }
    if (ready != null && settingPin) {
        PinPickerDialog(
            pin = ready.pin?.let { (latitude, longitude) -> MapPoint(latitude, longitude) },
            start = office,
            onCancel = { settingPin = false },
            onUse = { place ->
                // Saved with the form: the rulebook's job writers decide the pin's fields (`jobCreateDocument`, `jobSaveFields`).
                actions.onEdit { it.copy(usesPin = true, latitude = place.latitude, longitude = place.longitude) }
                addressOpen = false
                settingPin = false
            },
        )
    }
    val which = pickingDay
    if (ready != null && which != null) {
        val start = which == "start"
        OrganizationDayPickerDialog(
            initialKey = if (start) ready.input.startDayKey else ready.input.endDayKey,
            okText = stringResource(R.string.job_form_done),
            cancelText = stringResource(R.string.job_form_cancel),
            onDismiss = { pickingDay = null },
            onPicked = { key ->
                actions.onEdit { if (start) it.copy(startDayKey = key) else it.copy(endDayKey = key) }
                pickingDay = null
            },
            tag = "jobForm.dayPicker",
        )
    }
}

// ---- Create ----------------------------------------------------------------------------------------------------

private fun androidx.compose.foundation.lazy.LazyListScope.createBody(
    ui: JobFormUi.Ready,
    actions: JobFormActions,
    onPickManagers: () -> Unit,
    onPickDay: (String) -> Unit,
    onSetPin: () -> Unit,
    addressOpen: Boolean,
    onOpenAddress: () -> Unit,
) {
    val input = ui.input
    val pinSet = ui.pin != null
    item { CreateHero(ui.smallWorks) }
    item { RequiredProgress(ui) }
    item { SectionHeader(stringResource(R.string.job_form_section_basics), required = true) }
    item {
        FormCard {
            FieldRow(Icons.Rounded.Tag, accentTint(ui.smallWorks), accent(ui.smallWorks), stringResource(R.string.job_form_reference),
                stringResource(if (ui.smallWorks) R.string.job_form_reference_hint_small_works else R.string.job_form_reference_hint_project),
                input.jobNumber, required = true, tag = "jobForm.reference") { v -> actions.onEdit { it.copy(jobNumber = v) } }
            FormDivider()
            FieldRow(Icons.Rounded.TextFields, PPInk.VioletTint, PPInk.VioletText, stringResource(R.string.job_form_site_name),
                stringResource(R.string.job_form_site_name_hint), input.siteName, required = true, tag = "jobForm.siteName") { v -> actions.onEdit { it.copy(siteName = v) } }
        }
    }
    item { AddressHeader(pinSet) }
    if (pinSet && !addressOpen) item { OpenAddressRow(onOpenAddress) }
    else item {
        FormCard {
            FieldRow(Icons.Rounded.LocationOn, PPInk.RedTint, PPInk.RedText, stringResource(R.string.job_form_address1),
                stringResource(R.string.job_form_address1_hint), input.addressLine1, required = true, satisfied = pinSet, tag = "jobForm.address1") { v -> actions.onEdit { it.copy(addressLine1 = v) } }
            FormDivider()
            FieldRow(Icons.Rounded.CropFree, PPInk.SlateTint, PPInk.Ink2, stringResource(R.string.job_form_address2),
                stringResource(R.string.job_form_address2_hint), input.addressLine2, tag = "jobForm.address2") { v -> actions.onEdit { it.copy(addressLine2 = v) } }
            FormDivider()
            FieldRow(Icons.Rounded.Apartment, PPInk.SlateTint, PPInk.Ink2, stringResource(R.string.job_form_town),
                stringResource(R.string.job_form_town_hint), input.townCity, required = true, satisfied = pinSet, tag = "jobForm.town") { v -> actions.onEdit { it.copy(townCity = v) } }
            FormDivider()
            FieldRow(Icons.Rounded.Mail, PPInk.SlateTint, PPInk.Ink2, stringResource(R.string.job_form_postcode),
                stringResource(R.string.job_form_postcode_hint), input.postcode, required = true, satisfied = pinSet, postcode = true, tag = "jobForm.postcode", onChange = actions.onPostcode)
        }
    }
    item { SetPinRow(ui.smallWorks, pinSet, onSetPin) }
    item { SectionHeader(stringResource(R.string.job_form_section_timeline), required = true) }
    item { TimelineCard(ui, onPickDay) }
    item { DurationBanner(ui) }
    item { SectionHeader(stringResource(R.string.job_form_section_classification)) }
    item { ClassificationCard(ui, actions) }
    item { SectionHeader(stringResource(R.string.job_form_section_team), required = true) }
    item { ManagersEditor(ui, actions, onPickManagers) }
    item { SectionHeader(stringResource(R.string.job_form_section_description), subtitle = stringResource(R.string.job_form_optional)) }
    item {
        DescriptionCard(
            input.description,
            stringResource(if (ui.smallWorks) R.string.job_form_description_hint_small_works else R.string.job_form_description_hint_project),
        ) { v -> actions.onEdit { it.copy(description = v) } }
    }
    ui.error?.let { item { ErrorText(it, ui.smallWorks) } }
}

@Composable
private fun CreateHero(smallWorks: Boolean) {
    PPCard(tag = "jobForm.hero") {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.BottomEnd) {
                IconTile(if (smallWorks) Icons.Rounded.Handyman else Icons.Rounded.Folder, if (smallWorks) PPFamily.Trade else PPFamily.Sites, size = 52.dp, lifted = true)
                PlusBadge(Modifier.offset(x = 4.dp, y = 4.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                // iOS `heroCard` (CreateProjectView.swift:250–252): `.headline` rounded, bold.
                Text(
                    stringResource(if (smallWorks) R.string.job_form_hero_small_works else R.string.job_form_hero_project),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink,
                )
                Text(stringResource(R.string.job_form_hero_hint), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        }
    }
}

@Composable
private fun PlusBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.size(18.dp).clip(CircleShape).background(PPInk.Card).padding(2.dp).clip(CircleShape).background(PPInk.BrandFill),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp)) }
}

@Composable
private fun RequiredProgress(ui: JobFormUi.Ready) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.Card)
            .border(0.5.dp, PPInk.Line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp).testTag("jobForm.required"),
    ) {
        Row {
            Text(stringResource(R.string.job_form_required_fields), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.job_form_required_count, ui.requiredFilled, ui.requiredTotal), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.testTag("jobForm.required.count"))
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(PPInk.Line)) {
            val fraction = if (ui.requiredTotal > 0) (ui.requiredFilled.toFloat() / ui.requiredTotal).coerceIn(0.04f, 1f) else 0.04f
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(CircleShape).background(accent(ui.smallWorks)))
        }
    }
}

@Composable
private fun SectionHeader(title: String, required: Boolean = false, subtitle: String? = null) {
    Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.spokenAsHeading())
        if (required) {
            Spacer(Modifier.width(8.dp))
            Pill(stringResource(R.string.job_form_required_badge), PPInk.RedText, PPInk.RedTint)
        }
        subtitle?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, fontSize = 11.sp, color = PPInk.Ink2)
        }
    }
}

@Composable
private fun AddressHeader(pinSet: Boolean) {
    Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.job_form_section_address).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.spokenAsHeading())
        Spacer(Modifier.width(8.dp))
        if (pinSet) Pill(stringResource(R.string.job_form_map_pin_set), PPInk.GreenText, PPInk.GreenTint)
        else Pill(stringResource(R.string.job_form_required_badge), PPInk.RedText, PPInk.RedTint)
    }
}

@Composable
private fun Pill(text: String, ink: Color, tint: Color) {
    Text(
        text, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = ink,
        modifier = Modifier.clip(CircleShape).background(tint).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun FormCard(tag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    PPCard(tag = tag) { Column(Modifier.padding(horizontal = 14.dp), content = content) }
}

@Composable
private fun FormDivider() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(PPInk.Line))
}

@Composable
private fun SmallTile(icon: ImageVector, tint: Color, ink: Color) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
    }
}

/** iOS `createFieldRow`: a tinted tile, a small label over the field, and a red * (a green tick once a pin stands in). */
@Composable
private fun FieldRow(
    icon: ImageVector?,
    tint: Color,
    ink: Color,
    label: String,
    placeholder: String,
    value: String,
    required: Boolean = false,
    satisfied: Boolean = false,
    postcode: Boolean = false,
    tag: String,
    onChange: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            SmallTile(icon, tint, ink)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 11.sp, color = PPInk.Ink2)
            Spacer(Modifier.height(4.dp))
            PlainField(value, placeholder, postcode, tag, onChange, spoken = label)
        }
        if (required) {
            Spacer(Modifier.width(8.dp))
            if (satisfied) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Green, modifier = Modifier.size(12.dp))
            else Text("*", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PPInk.RedText)
        }
    }
}

@Composable
private fun PlainField(value: String, placeholder: String, postcode: Boolean, tag: String, onChange: (String) -> Unit, singleLine: Boolean = true, spoken: String? = null) {
    val typed = rememberTypedText(value)
    BasicTextField(
        value = typed.text,
        onValueChange = {
            typed.type(it)
            onChange(it)
        },
        enabled = !LocalFormSaving.current,
        singleLine = singleLine,
        textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink),
        cursorBrush = SolidColor(PPInk.Blue),
        keyboardOptions = if (postcode) {
            KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)
        } else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).then(if (spoken != null) Modifier.spokenField(spoken, typed.text) else Modifier.spokenHint(placeholder, typed.text)).testTag(tag),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                if (typed.text.isEmpty()) Text(placeholder, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
                inner()
            }
        },
    )
}

/** iOS `setPinOnMapRow`: opens the pin picker; says whether a pin is set. */
@Composable
private fun SetPinRow(smallWorks: Boolean, pinSet: Boolean, onSetPin: () -> Unit) {
    PPCard(tag = "jobForm.setPin", onClick = if (LocalFormSaving.current) null else onSetPin) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallTile(Icons.Rounded.Map, accentTint(smallWorks), accent(smallWorks))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.job_form_set_pin), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                Text(
                    stringResource(if (pinSet) R.string.job_form_pin_set else R.string.job_form_set_pin_hint),
                    fontSize = 11.sp, color = if (pinSet) PPInk.GreenText else PPInk.Ink2, modifier = Modifier.testTag("jobForm.setPin.state"),
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
        }
    }
}

/** iOS `expandAddressFieldsRow`: the address of a new job with a pin, folded away until it is asked for. */
@Composable
private fun OpenAddressRow(onOpen: () -> Unit) {
    PPCard(tag = "jobForm.openAddress", onClick = onOpen) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallTile(Icons.Rounded.KeyboardArrowDown, PPInk.SlateTint, PPInk.Ink2)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.job_form_address_hidden), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                Text(stringResource(R.string.job_form_address_show), fontSize = 11.sp, color = PPInk.Ink2)
            }
        }
    }
}

@Composable
private fun TimelineCard(ui: JobFormUi.Ready, onPickDay: (String) -> Unit) {
    FormCard(tag = "jobForm.timeline") {
        DateRow(Icons.Rounded.CalendarMonth, PPInk.GreenTint, PPInk.Green, stringResource(R.string.job_form_start), ui.input.startDayKey, "jobForm.start") { onPickDay("start") }
        FormDivider()
        DateRow(Icons.Rounded.Flag, PPInk.RedTint, PPInk.RedText, stringResource(R.string.job_form_end), ui.input.endDayKey, "jobForm.end") { onPickDay("end") }
    }
}

@Composable
private fun DateRow(icon: ImageVector?, tint: Color, ink: Color, label: String, key: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !LocalFormSaving.current, role = Role.Button, onClick = onClick).padding(vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SmallTile(icon, tint, ink)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 11.sp, color = PPInk.Ink2)
            Text(dayText(key), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.value"))
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
    }
}

/** iOS create "Duration: n days" (`calendarDaysBetween`, never below 0 as the iPhone shows it). */
@Composable
private fun DurationBanner(ui: JobFormUi.Ready) {
    val days = ui.durationDays ?: return
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(accentTint(ui.smallWorks)).padding(10.dp).testTag("jobForm.duration"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Schedule, contentDescription = null, tint = accent(ui.smallWorks), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(pluralStringResource(R.plurals.job_form_duration, maxOf(0, days), maxOf(0, days)), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = accent(ui.smallWorks))
    }
}

/** iOS Edit "Project duration: m months, d days" (`EditProjectView.durationBanner`: blue for a small work too), the words `jobDurationText`'s. */
@Composable
private fun EditDurationBanner(ui: JobFormUi.Ready) {
    if (ui.durationText.isEmpty()) return
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(PPInk.BlueTint).padding(10.dp).testTag("jobForm.editDuration"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Schedule, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.job_form_project_duration, ui.durationText), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.BlueText)
    }
}

@Composable
private fun ClassificationCard(ui: JobFormUi.Ready, actions: JobFormActions) {
    FormCard(tag = "jobForm.classification") {
        MenuRow(
            icon = Icons.Rounded.Apartment, tint = PPInk.AmberTint, ink = PPInk.Amber,
            label = stringResource(R.string.job_form_client),
            value = ui.clientName,
            placeholder = stringResource(if (ui.creating) R.string.job_form_choose_client else R.string.job_form_select_client),
            required = ui.creating,
            options = ui.clients.map { it.id to it.name },
            unread = ui.clientsUnread,
            tag = "jobForm.client",
            more = stringResource(R.string.job_form_create_client),
            onMore = actions.onCreateClient,
        ) { id -> actions.onEdit { it.copy(clientId = id) } }
        FormDivider()
        MenuRow(
            icon = Icons.Rounded.GridView, tint = PPInk.VioletTint, ink = PPInk.VioletText,
            label = stringResource(if (ui.creating) R.string.job_form_job_type_optional else R.string.job_form_job_type),
            value = ui.input.jobType.takeIf { it.isNotEmpty() },
            placeholder = stringResource(if (ui.creating) R.string.job_form_select_job_type else R.string.job_form_select_type),
            options = ui.jobTypes.map { it to it },
            unread = ui.jobTypesUnread,
            tag = "jobForm.jobType",
            more = stringResource(R.string.job_form_manage_job_types),
            onMore = actions.onManageJobTypes,
        ) { name -> actions.onEdit { it.copy(jobType = name) } }
    }
}

/** iOS `clientMenuRow` / `jobTypeMenuRow`: the row opens a menu of [options] (`id` to label), then [more]; [unread]: the list was not read, said first. */
@Composable
private fun MenuRow(
    icon: ImageVector,
    tint: Color,
    ink: Color,
    label: String,
    value: String?,
    placeholder: String,
    required: Boolean = false,
    options: List<Pair<String, String>>,
    unread: NotRead?,
    tag: String,
    more: String,
    onMore: () -> Unit,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !LocalFormSaving.current, role = Role.Button) { open = true }
                .padding(vertical = 10.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallTile(icon, tint, ink)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 11.sp, color = PPInk.Ink2)
                Text(value ?: placeholder, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (value == null) PPInk.Ink2 else PPInk.Ink, modifier = Modifier.testTag("$tag.value"))
            }
            if (required) {
                Text("*", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PPInk.RedText)
                Spacer(Modifier.width(8.dp))
            }
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.testTag("$tag.menu")) {
            if (unread != null) Text(
                stringResource(if (unread == NotRead.FAILED) R.string.list_not_read_failed else R.string.list_not_read),
                fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).testTag("$tag.notRead"),
            )
            options.forEach { (id, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = { open = false; onPick(id) },
                    modifier = Modifier.testTag("$tag.option.$id"),
                )
            }
            DropdownMenuItem(text = { Text(more) }, onClick = { open = false; onMore() }, modifier = Modifier.testTag("$tag.more"))
        }
    }
}

@Composable
private fun DescriptionCard(value: String, placeholder: String, onChange: (String) -> Unit) {
    val typed = rememberTypedText(value)
    PPCard(tag = "jobForm.description") {
        Box(Modifier.padding(14.dp).heightIn(min = 88.dp)) {
            BasicTextField(
                value = typed.text,
                onValueChange = {
                    typed.type(it)
                    onChange(it)
                },
                enabled = !LocalFormSaving.current,
                textStyle = TextStyle(fontSize = 13.sp, color = PPInk.Ink),
                cursorBrush = SolidColor(PPInk.Blue),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).spokenHint(placeholder, typed.text).testTag("jobForm.description.field"),
                decorationBox = { inner ->
                    Box {
                        if (typed.text.isEmpty()) Text(placeholder, fontSize = 13.sp, color = PPInk.Ink2)
                        inner()
                    }
                },
            )
        }
    }
}

@Composable
private fun ErrorText(error: JobFormError, smallWorks: Boolean) {
    val text = when (error) {
        is JobFormError.Message -> error.text
        JobFormError.RulesUnavailable -> stringResource(R.string.engine_failed)
        is JobFormError.Failed -> stringResource(
            if (smallWorks) R.string.job_form_error_failed_small_works else R.string.job_form_error_failed_project,
            error.message.orEmpty(),
        )
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag("jobForm.error"))
}

/** iOS `bottomCreateBar`: the Create button, greyed until the form is complete, with the hint under it. */
@Composable
private fun CreateBar(ui: JobFormUi.Ready, onCreate: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(PPInk.Page).navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Button(
            onClick = onCreate,
            enabled = ui.canSave,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (ui.smallWorks) FormInk.RustFill else PPInk.BrandFill, contentColor = Color.White,
                disabledContainerColor = PPInk.Slate, disabledContentColor = Color.White,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("jobForm.create"),
        ) {
            Icon(if (ui.smallWorks) Icons.Rounded.Handyman else Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (ui.smallWorks) R.string.job_form_create_small_works else R.string.job_form_create_project), fontWeight = FontWeight.Medium)
        }
        // The rulebook's one message (`jobFormRequiredProgress`'s `firstError`: "Fill the 7 required fields to continue",
        // "Please select a client", the dates…); none once the form is complete.
        val hint = when {
            ui.offlineMessage != null -> ui.offlineMessage
            ui.rulesUnanswered -> stringResource(R.string.engine_failed)
            else -> ui.requiredMessage
        }
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            ReasonOrRetry(hint, "jobForm.createHint", style = LocalTextStyle.current.copy(fontSize = 11.sp))
        }
    }
}

// ---- Edit ------------------------------------------------------------------------------------------------------

private fun androidx.compose.foundation.lazy.LazyListScope.editBody(
    ui: JobFormUi.Ready,
    actions: JobFormActions,
    onPickManagers: () -> Unit,
    onPickDay: (String) -> Unit,
    onSetAddress: () -> Unit,
    onSetPin: () -> Unit,
) {
    val input = ui.input
    item { EditHero(ui) }
    ui.offlineMessage?.let { message ->
        item { Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("jobForm.offline")) }
    }
    // Why Save is grey: the rulebook's one message for an edit (`jobFormRequiredProgress`'s `firstError`), as under Create.
    ui.requiredMessage?.takeIf { ui.offlineMessage == null }?.let { message ->
        item { Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("jobForm.saveHint")) }
    }
    item { SectionHeader(stringResource(R.string.job_form_section_project)) }
    item {
        FormCard {
            FieldRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_reference), stringResource(R.string.job_form_reference),
                input.jobNumber, tag = "jobForm.reference") { v -> actions.onEdit { it.copy(jobNumber = v) } }
            FormDivider()
            FieldRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_project_name), stringResource(R.string.job_form_project_name),
                input.siteName, tag = "jobForm.siteName") { v -> actions.onEdit { it.copy(siteName = v) } }
        }
    }
    item { SectionHeader(stringResource(R.string.job_form_section_location)) }
    item { LocationSwitch(input.usesPin, actions.onLocationMode) }
    if (!input.usesPin) {
        item { FormCard(tag = "jobForm.addressCard") { AddressFields(input, actions) } }
    } else {
        item { PinCard(ui, onSetAddress, onSetPin) }
    }
    item { SectionHeader(stringResource(R.string.job_form_section_timeline)) }
    item {
        FormCard(tag = "jobForm.timeline") {
            DateRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_start), input.startDayKey, "jobForm.start") { onPickDay("start") }
            FormDivider()
            DateRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_end), input.endDayKey, "jobForm.end") { onPickDay("end") }
        }
    }
    item { EditDurationBanner(ui) }
    item { SectionHeader(stringResource(R.string.job_form_section_classification)) }
    item { ClassificationCard(ui, actions) }
    item { SectionHeader(stringResource(R.string.job_form_section_team)) }
    item {
        if (ui.canChangeManagers) ManagersEditor(ui, actions, onPickManagers) else ManagersReadOnly(ui)
    }
    item { SectionHeader(stringResource(R.string.job_form_description_optional)) }
    item { DescriptionCard(input.description, stringResource(R.string.job_form_description_hint_edit)) { v -> actions.onEdit { it.copy(description = v) } } }
    if (ui.rulesUnanswered && ui.error == null) item {
        RulesUnavailableRow("jobForm.error", modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, wordsTag = "jobForm.error")
    }
    ui.error?.let { item { ErrorText(it, ui.smallWorks) } }
}

@Composable
private fun EditHero(ui: JobFormUi.Ready) {
    PPCard(tag = "jobForm.hero") {
        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(if (ui.smallWorks) Icons.Rounded.Handyman else Icons.Rounded.Folder, if (ui.smallWorks) PPFamily.Trade else PPFamily.Sites, size = 64.dp, lifted = true)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // iOS job number (EditProjectView.swift:289–291): `.title3` rounded, bold.
                Text(ui.input.jobNumber, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
                if (ui.input.jobType.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        ui.input.jobType.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Medium, color = PPInk.VioletText,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(PPInk.VioletTint).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.job_form_edit_hint), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
}

/** iOS segmented `Picker` "Address" / "Map pin". */
@Composable
private fun LocationSwitch(usesPin: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(PPInk.SlateTint).padding(2.dp),
    ) {
        listOf(false to R.string.job_form_mode_address, true to R.string.job_form_mode_pin).forEach { (pin, label) ->
            val selected = usesPin == pin
            Text(
                stringResource(label),
                fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = PPInk.Ink,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if (selected) PPInk.Card else Color.Transparent)
                    .clickable(enabled = !LocalFormSaving.current, role = Role.Tab) { onChange(pin) }.semantics { this.selected = selected }
                    .padding(vertical = 7.dp).testTag(if (pin) "jobForm.mode.pin" else "jobForm.mode.address"),
            )
        }
    }
}

@Composable
private fun ColumnScope.AddressFields(input: JobFormInput, actions: JobFormActions) {
    FieldRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_address1), stringResource(R.string.job_form_address1),
        input.addressLine1, tag = "jobForm.address1") { v -> actions.onEdit { it.copy(addressLine1 = v) } }
    FormDivider()
    FieldRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_address2_edit), stringResource(R.string.job_form_address2_edit),
        input.addressLine2, tag = "jobForm.address2") { v -> actions.onEdit { it.copy(addressLine2 = v) } }
    FormDivider()
    FieldRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_town), stringResource(R.string.job_form_town),
        input.townCity, tag = "jobForm.town") { v -> actions.onEdit { it.copy(townCity = v) } }
    FormDivider()
    FieldRow(null, Color.Transparent, Color.Transparent, stringResource(R.string.job_form_postcode), stringResource(R.string.job_form_postcode),
        input.postcode, postcode = true, tag = "jobForm.postcode", onChange = actions.onPostcode)
}

/** iOS `mapPinLocationCard`: the pin (to 5 places) or "No pin set yet", "Set pin on map" and "Set address". */
@Composable
private fun PinCard(ui: JobFormUi.Ready, onSetAddress: () -> Unit, onSetPin: () -> Unit) {
    FormCard(tag = "jobForm.pinCard") {
        val pin = ui.pin
        Text(
            if (pin != null) stringResource(R.string.job_form_pinned_at, "%.5f".format(Locale.UK, pin.first), "%.5f".format(Locale.UK, pin.second))
            else stringResource(R.string.job_form_no_pin),
            fontSize = 13.sp, fontWeight = if (pin != null) FontWeight.Medium else FontWeight.Normal,
            color = if (pin != null) PPInk.Ink else PPInk.Ink2,
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp).testTag("jobForm.pin"),
        )
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !LocalFormSaving.current, role = Role.Button, onClick = onSetPin).heightIn(min = 48.dp).padding(vertical = 12.dp).testTag("jobForm.setPin"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Map, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.job_form_set_pin), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
        }
        FormDivider()
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !LocalFormSaving.current, role = Role.Button, onClick = onSetAddress).padding(vertical = 12.dp).testTag("jobForm.setAddress"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.TextFields, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.job_form_set_address), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.BlueText, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
        }
    }
}

/** iOS `quickAddressFormSheet` ("Set address"): the four address fields; Cancel and Save both close it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetAddressSheet(input: JobFormInput, actions: JobFormActions, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = PPInk.Page) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp).testTag("jobForm.addressSheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose, modifier = Modifier.testTag("jobForm.addressSheet.cancel")) { Text(stringResource(R.string.job_form_cancel), color = PPInk.BlueText) }
                Text(stringResource(R.string.job_form_set_address), fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("jobForm.addressSheet.save")) { Text(stringResource(R.string.job_form_save), color = PPInk.BlueText, fontWeight = FontWeight.SemiBold) }
            }
            FormCard { AddressFields(input, actions) }
        }
    }
}

// ---- Managers ----------------------------------------------------------------------------------------------------

/** iOS `ProjectAssignedManagersEditor`: "Managers" with "+ Add", each manager with a remove button. */
@Composable
private fun ManagersEditor(ui: JobFormUi.Ready, actions: JobFormActions, onPick: () -> Unit) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PPInk.Card)
            .border(0.5.dp, PPInk.Line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp).testTag("jobForm.managers"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.job_form_managers), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !LocalFormSaving.current, role = Role.Button, onClick = onPick).padding(horizontal = 6.dp, vertical = 6.dp).testTag("jobForm.managers.add"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.job_form_add), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.BlueText)
            }
        }
        val managers = ui.input.managers
        if (managers.isEmpty()) {
            Text(stringResource(R.string.job_form_no_managers), fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.padding(vertical = 8.dp).testTag("jobForm.managers.none"))
        }
        managers.forEachIndexed { index, manager ->
            if (index > 0) FormDivider()
            ManagerRow(manager, onRemove = { actions.onRemoveManager(manager) })
        }
    }
}

@Composable
private fun ManagerRow(manager: FormManager, onRemove: () -> Unit) {
    val name = manager.name.trim().ifEmpty { stringResource(R.string.job_form_assigned_manager) }
    val former = manager.note != null
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("jobForm.manager.${manager.id}"), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    if (former) listOf(FormInk.Amber, FormInk.Amber.copy(alpha = 0.75f)) else listOf(FormInk.ManagerTop, FormInk.ManagerBottom),
                ),
            ),
            contentAlignment = Alignment.Center,
        ) { Text(initials(manager.name), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Color.White) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            if (manager.email.isNotEmpty()) Text(manager.email, fontSize = 11.sp, color = PPInk.Ink2)
            manager.note?.let { Text(it, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.AmberText, modifier = Modifier.testTag("jobForm.manager.${manager.id}.former")) }
        }
        val label = stringResource(R.string.job_form_remove_manager, name)
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(enabled = !LocalFormSaving.current, role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = label }.testTag("jobForm.manager.${manager.id}.remove"),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.RemoveCircle, contentDescription = null, tint = FormInk.Remove, modifier = Modifier.size(20.dp)) }
    }
}

/** Initials for the avatar circle ("?" when none), as iOS draws a manager's. Display only. */
internal fun initials(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val value = when {
        words.isEmpty() -> ""
        words.size == 1 -> words[0].take(1)
        else -> words.first().take(1) + words.last().take(1)
    }.uppercase()
    return value.ifEmpty { "?" }
}

/**
 * iOS's read-only managers for someone who may not change them (`canChangeJobManagers` false): words on the page, with no card
 * behind them (EditProjectView.swift:558–571).
 */
@Composable
private fun ManagersReadOnly(ui: JobFormUi.Ready) {
    val assigned = stringResource(R.string.job_form_assigned_manager)
    val names = ui.input.managers.map { m ->
        val label = m.name.trim().ifEmpty { assigned }
        m.note?.let { "$label ($it)" } ?: label
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).testTag("jobForm.managersReadOnly")) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.job_form_managers), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Spacer(Modifier.height(6.dp))
            Text(if (names.isEmpty()) stringResource(R.string.job_form_no_managers) else names.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (ui.smallWorks) R.string.job_form_managers_read_only_small_works else R.string.job_form_managers_read_only_project),
                style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
            )
        }
    }
}

/** iOS `ProjectManagersMultiPickSheet`: tick as many as needed, then Done. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManagersPickSheet(ui: JobFormUi.Ready, onDone: (Set<String>) -> Unit, onCancel: () -> Unit) {
    // Kept when the phone is turned, as the search beside it.
    var ticked by rememberSaveable { mutableStateOf(ui.input.managers.map { JobFormViewModel.key(it) }.toSet()) }
    var search by rememberSaveable { mutableStateOf("") }
    val needle = search.trim()
    // The list's own search box, as iOS `.searchable` (display filter of the rows shown, not a rule).
    val rows = if (needle.isEmpty()) ui.pickRows else ui.pickRows.filter { it.name.contains(needle, ignoreCase = true) || it.email.contains(needle, ignoreCase = true) }
    ModalBottomSheet(onDismissRequest = onCancel, containerColor = PPInk.Page) {
        Column(Modifier.navigationBarsPadding().testTag("jobForm.pickSheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("jobForm.pickSheet.cancel")) { Text(stringResource(R.string.job_form_cancel), color = PPInk.BlueText) }
                Text(
                    if (ticked.isEmpty()) stringResource(R.string.job_form_managers) else stringResource(R.string.job_form_managers_count, ticked.size),
                    fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f).testTag("jobForm.pickSheet.title"),
                )
                TextButton(onClick = { onDone(ticked) }, modifier = Modifier.testTag("jobForm.pickSheet.done")) {
                    Text(stringResource(R.string.job_form_done), color = PPInk.BlueText, fontWeight = FontWeight.SemiBold)
                }
            }
            PPCard {
                Box(Modifier.padding(horizontal = 14.dp)) {
                    PlainField(search, stringResource(R.string.job_form_search_managers), postcode = false, tag = "jobForm.pickSheet.search", onChange = { search = it })
                }
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                if (ui.pickRows.isEmpty()) item {
                    if (ui.candidatesUnread != null) NotReadCard(ui.candidatesUnread, "jobForm.pickSheet")
                    else Text(
                        if (ui.hasNoCandidates) ui.noCandidatesMessage else stringResource(R.string.job_form_all_added),
                        color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                            .testTag(if (ui.hasNoCandidates) "jobForm.pickSheet.noCandidates" else "jobForm.pickSheet.allAdded"),
                    )
                }
                items(rows, key = { it.key }) { row ->
                    val on = row.key in ticked
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { ticked = if (on) ticked - row.key else ticked + row.key }
                            .semantics { selected = on }.padding(horizontal = 20.dp, vertical = 10.dp).testTag("jobForm.pickSheet.row.${row.key}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
                            tint = if (on) PPInk.Blue else PPInk.Ink2, modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.name.trim().ifEmpty { stringResource(R.string.job_form_assigned_manager) }, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                            if (row.email.isNotEmpty()) Text(row.email, fontSize = 12.sp, color = PPInk.Ink2)
                            row.note?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.AmberText) }
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}
