package us.projectplanner.android.ui.site

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import us.projectplanner.android.ui.components.FormWindow
import us.projectplanner.android.ui.components.GradientIconTile
import us.projectplanner.android.ui.components.ServerWaitNote
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.PersonalAuditDraft
import us.projectplanner.android.data.PersonalAuditPhoto
import us.projectplanner.android.data.PersonalAuditProgress
import us.projectplanner.android.data.PersonalSiteAuditEditor
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditFieldCounter
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.files.PreparingLine
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.session.PageSends
import java.io.File
import java.util.UUID
import javax.inject.Inject
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.theme.ppDynamic

/**
 * Create Personal Site Audit's form ([PersonalAuditFormController]), kept here so the form and a save in progress
 * outlive a rotation or the camera recreating the activity. One per page (or per claim page, for "Add site audit").
 */
@HiltViewModel
class PersonalSiteAuditCreateViewModel @Inject constructor(
    private val editor: PersonalSiteAuditEditor,
    private val lateRefusals: LateRefusals,
    private val sends: PageSends,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private var form: PersonalAuditFormController? = null
    private var opened: String? = null

    init {
        // Picks left by a process that was killed mid-form (a day old or more).
        viewModelScope.launch(Dispatchers.IO) {
            val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            folder().listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
        }
    }

    /** The online state the Save gate follows. */
    val online get() = editor.online

    /** The form for [session], made once per session. */
    fun form(session: Session, engine: RulebookEngine): PersonalAuditFormController {
        val key = "${session.uid}/${session.organizationId}"
        val current = form
        if (current != null && opened == key) return current
        current?.close()
        opened = key
        return PersonalAuditFormController(
            engine, editor, session, viewModelScope,
            redraw = { file, spec, stamp -> withContext(Dispatchers.IO) { redrawSiteAuditPhoto(file, spec, stamp) } },
            unreadable = context.getString(R.string.pay_claims_file_unreadable),
            sends = sends.turn(session, "personalAudit"),
            late = { lateRefusals.refusedFor(session, it) },
        ).also { form = it }
    }

    /**
     * The photos picked but not uploaded yet (`cache/personalAudits`): their own folder, so the viewer's one-hour sweep
     * of `cache/viewer` never removes a pick while the form is open. The form deletes its picks when it closes.
     */
    fun folder(): File = File(context.cacheDir, "personalAudits").apply { mkdirs() }

    override fun onCleared() {
        // viewModelScope is already cancelled here, so the picked copies are deleted in place; a save still running goes on.
        form?.pageGone()
    }
}

/** The form, open: empty, or as it was when Android closed the app behind the camera or the photo library. */
@Composable
private fun openForm(viewModel: PersonalSiteAuditCreateViewModel, session: Session, engine: RulebookEngine): PersonalAuditFormController {
    val form = remember(session) { viewModel.form(session, engine) }
    val filled = rememberFilledForm { form.filled() }
    LaunchedEffect(form) { form.open(filled.take()) }
    return form
}

/** The Create Personal Site Audit page (Site audits › Personal › Create Personal Site Audit). */
@Composable
fun PersonalSiteAuditCreateScreen(viewModel: PersonalSiteAuditCreateViewModel, session: Session, engine: RulebookEngine, onBack: () -> Unit) {
    val form = openForm(viewModel, session, engine)
    PersonalAuditForm(viewModel, form, onClose = {
        form.close()
        onBack()
    })
}

/**
 * Create Personal Site Audit over a claim's "Choose a personal site audit" list (wave 5 Q36: "Add site audit" can make
 * one). Once saved it closes, and the new audit is in the list to pick.
 */
@Composable
fun PersonalSiteAuditCreateDialog(session: Session, engine: RulebookEngine, onClose: () -> Unit) {
    val viewModel: PersonalSiteAuditCreateViewModel = hiltViewModel(key = "personalAuditCreate.claim")
    val form = openForm(viewModel, session, engine)
    val close = {
        form.close()
        onClose()
    }
    FormWindow(close) {
        Column(Modifier.fillMaxSize()) { PersonalAuditForm(viewModel, form, onClose = close) }
    }
}

/** The form with its camera and photo library pickers. */
@Composable
private fun PersonalAuditForm(viewModel: PersonalSiteAuditCreateViewModel, form: PersonalAuditFormController, onClose: () -> Unit) {
    val ui by form.ui.collectAsStateWithLifecycle()
    val online by viewModel.online.collectAsStateWithLifecycle()
    LaunchedEffect(online) { form.refreshGate() }
    val saved = ui?.savedId != null || ui?.earlierSaved == true
    LaunchedEffect(saved) { if (saved) onClose() }
    val context = LocalContext.current
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    val noCamera = stringResource(R.string.pay_claims_no_camera)
    // The camera's file is kept across the activity being recreated while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        cameraPath = null
        if (shot == null) return@rememberLauncherForActivityResult
        if (!taken) {
            shot.delete()
            return@rememberLauncherForActivityResult
        }
        // Out of the viewer's swept folder into the form's own (the form removes its location once checked).
        form.cameraPhoto(unreadable) {
            withContext(Dispatchers.IO) {
                if (shot.length() <= 0) null
                else File(viewModel.folder(), shot.name).takeIf { shot.renameTo(it) || runCatching { shot.copyTo(it, overwrite = true); shot.delete() }.isSuccess }
            }
        }
    }
    fun adopt(uri: Uri?) {
        uri ?: return
        // The copy may outlast this page.
        val app = context.applicationContext
        form.libraryPhoto(unreadable, facts = { pickedFacts(app, uri) }) { name -> copyPicked(app, uri, viewModel::folder, "audit", name) }
    }
    val library = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { adopt(it) }

    PersonalSiteAuditCreateContent(
        ui = ui,
        onClose = onClose,
        onEdit = form::edit,
        onEditPhoto = form::editPhoto,
        onRemovePhoto = form::removePhoto,
        onTakePhoto = {
            // The camera writes into the viewer folder (its FileProvider); the photo is moved out once taken.
            val file = File(File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER).apply { mkdirs() }, "audit-photo-${UUID.randomUUID()}.jpg")
            cameraPath = file.path
            form.pickerOpened()
            try {
                camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file))
            } catch (e: ActivityNotFoundException) {
                cameraPath = null
                form.photoRefused(noCamera)
            }
        },
        onChoosePhoto = { form.pickerOpened(); library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onStopWaiting = form::stopWaiting,
        onSave = form::save,
    )
}

/**
 * The form as iOS `PersonalSiteAuditCreateView` lays it out: the privacy note, Details (job number, job name, title,
 * author, date), Photos (each with when it was taken, title, location and comments, with the rulebook's counters), Take
 * photo / Photo library, the error, and Save audit ("Uploading photo i of n", "Saving audit" while saving). No type
 * tiles (owner Q91, P130 (b)).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonalSiteAuditCreateContent(
    ui: PersonalAuditFormUi?,
    onClose: () -> Unit,
    onEdit: ((PersonalAuditDraft) -> PersonalAuditDraft) -> Unit,
    onEditPhoto: (String, (PersonalAuditPhoto) -> PersonalAuditPhoto) -> Unit,
    onRemovePhoto: (String) -> Unit,
    onTakePhoto: () -> Unit,
    onChoosePhoto: () -> Unit,
    /** "Stop waiting" for a photo on its way. */
    onStopWaiting: () -> Unit = {},
    onSave: () -> Unit,
) {
    val words = ui?.words
    PPPage(plainBar = true, title = words?.title ?: "", tag = "personalAuditCreate", onBack = onClose) {
        if (ui == null) return@PPPage
        if (words == null) {
            item { AuditNotice(ui.notice) }
            return@PPPage
        }
        // The audit this page was left with is still on its way: the form comes, or closes, once it is over.
        if (ui.waitsForEarlier) {
            item { AuditLine(stringResource(R.string.personal_audit_saving), "personalAuditCreate.waits", PPInk.Ink2) }
            return@PPPage
        }
        ui.earlierWait?.let { item { ServerWaitNote(it, "personalAuditCreate.earlier", Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) } }
        val enabled = ui.canEdit
        // Said before anything is typed, and again beside Save. The row is always there: one that comes and goes with the
        // signal takes the keyboard from the field being typed in.
        item { ui.offlineMessage?.let { AuditLine(it, "personalAuditCreate.offlineTop", PPInk.Ink2) } }
        item {
            Text(
                "${words.note} ${stringResource(R.string.personal_audit_not_linked)}",
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("personalAuditCreate.note"),
            )
        }
        if (words.types.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.site_audit_type), rounded = false) }
            item { SiteAuditTypeTiles(words.types, ui.draft.type, "personalAuditCreate.type", enabled) { type -> onEdit { it.copy(type = type) } } }
        }
        item { SectionTitle(stringResource(R.string.personal_audit_details), rounded = false) }
        item {
            PPCard(radius = 20.dp, tag = "personalAuditCreate.details") {
                Column(Modifier.padding(vertical = 6.dp)) {
                    AuditIconRow(Icons.Rounded.Tag, PPInk.Green) { AuditField(words.label("jobNumber"), ui.draft.jobNumber, stringResource(R.string.personal_audit_job_number_hint), ui.counters[PersonalAuditFormUi.counterKey("jobNumber")], "personalAuditCreate.jobNumber", enabled) { v -> onEdit { it.copy(jobNumber = v) } } }
                    AuditIconRow(Icons.Rounded.Folder, PPInk.Green) { AuditField(words.label("jobName"), ui.draft.jobName, stringResource(R.string.personal_audit_job_name_hint), ui.counters[PersonalAuditFormUi.counterKey("jobName")], "personalAuditCreate.jobName", enabled) { v -> onEdit { it.copy(jobName = v) } } }
                    AuditIconRow(Icons.Rounded.Edit, PPInk.Blue) { AuditField(words.label("customTitle"), ui.draft.customTitle, stringResource(R.string.personal_audit_title_hint), ui.counters[PersonalAuditFormUi.counterKey("customTitle")], "personalAuditCreate.customTitle", enabled) { v -> onEdit { it.copy(customTitle = v) } } }
                    AuditIconRow(Icons.Rounded.Person, AuditRowPink) { LabelledValue(stringResource(R.string.site_audit_author), ui.draft.authorName.ifBlank { "—" }, "personalAuditCreate.author") }
                    AuditIconRow(Icons.Rounded.CalendarToday, PPInk.Violet) { AuditDayField(stringResource(R.string.site_audit_date), ui.draft.date, ui.dateText, "personalAuditCreate.date", enabled) { day -> onEdit { it.copy(date = day) } } }
                }
            }
        }
        item {
            SectionTitle(
                if (ui.draft.photos.isEmpty()) stringResource(R.string.personal_audit_photos)
                else stringResource(R.string.personal_audit_photos_count, ui.draft.photos.size),
                rounded = false,
            )
        }
        ui.draft.photos.forEach { photo ->
            item(key = "photo-${photo.id}") {
                PPCard(radius = 20.dp, tag = "personalAuditCreate.photo.${photo.id}") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PhotoPreview(photo.source.file, "personalAuditCreate.photo.${photo.id}.preview")
                        ui.taken[photo.id]?.takeIf { it.isNotBlank() }?.let {
                            Text(stringResource(R.string.site_audit_photo_taken, it), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("personalAuditCreate.photo.${photo.id}.taken"))
                        }
                        AuditField(words.label("title"), photo.title, null, ui.counters[PersonalAuditFormUi.counterKey("title", photo.id)], "personalAuditCreate.photo.${photo.id}.title", enabled) { v -> onEditPhoto(photo.id) { it.copy(title = v) } }
                        AuditField(words.label("location"), photo.location, null, ui.counters[PersonalAuditFormUi.counterKey("location", photo.id)], "personalAuditCreate.photo.${photo.id}.location", enabled) { v -> onEditPhoto(photo.id) { it.copy(location = v) } }
                        AuditField(words.label("comments"), photo.comments, null, ui.counters[PersonalAuditFormUi.counterKey("comments", photo.id)], "personalAuditCreate.photo.${photo.id}.comments", enabled, singleLine = false) { v -> onEditPhoto(photo.id) { it.copy(comments = v) } }
                        TextButton(onClick = { onRemovePhoto(photo.id) }, enabled = enabled, modifier = Modifier.testTag("personalAuditCreate.photo.${photo.id}.remove")) {
                            Text(stringResource(R.string.personal_audit_remove), color = PPInk.RedText)
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onTakePhoto, enabled = enabled, contentPadding = IconButtonPadding, modifier = Modifier.weight(1f).testTag("personalAuditCreate.takePhoto")) {
                    ButtonIcon(Icons.Rounded.CameraAlt)
                    Text(stringResource(R.string.personal_audit_take_photo))
                }
                OutlinedButton(onClick = onChoosePhoto, enabled = enabled, contentPadding = IconButtonPadding, modifier = Modifier.weight(1f).testTag("personalAuditCreate.choosePhoto")) {
                    ButtonIcon(Icons.Rounded.PhotoLibrary)
                    Text(stringResource(R.string.personal_audit_photo_library))
                }
            }
        }
        if (ui.photosComing > 0) item { PreparingLine("personalAuditCreate.photoComing", onStop = onStopWaiting) }
        ui.photoError?.let { item { AuditLine(it, "personalAuditCreate.photoError", PPInk.Red) } }
        if (ui.photosGone > 0) item { AuditLine(pluralStringResource(R.plurals.files_picked_gone, ui.photosGone, ui.photosGone), "personalAuditCreate.photosGone", PPInk.Red) }
        ui.offlineMessage?.let { item { AuditLine(it, "personalAuditCreate.offline", PPInk.Ink2) } }
        ui.notice?.let { item { AuditNotice(it) } }
        if (ui.kept) {
            item { AuditLine(stringResource(R.string.site_audit_kept_note), "personalAuditCreate.kept", PPInk.Ink2) }
            item {
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("personalAuditCreate.done")) { Text(stringResource(R.string.done)) }
            }
            return@PPPage
        }
        ui.serverWait?.let { item { ServerWaitNote(it, "personalAuditCreate", Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) } }
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f).testTag("personalAuditCreate.cancel")) {
                    Text(stringResource(R.string.personal_audit_cancel))
                }
                Button(onClick = onSave, enabled = ui.canSave, modifier = Modifier.weight(1f).testTag("personalAuditCreate.save")) {
                    Text(
                        when (val progress = ui.progress) {
                            is PersonalAuditProgress.Uploading -> stringResource(R.string.personal_audit_uploading, progress.number, progress.total)
                            PersonalAuditProgress.Saving -> stringResource(R.string.personal_audit_saving)
                            null -> stringResource(R.string.personal_audit_save)
                        },
                    )
                }
            }
        }
    }
}

/** iOS `SiteAuditRowIconChip` before a row of the Details card; with very large text the words have the whole row. */
@Composable
internal fun AuditIconRow(icon: ImageVector, colour: Color, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (LocalDensity.current.fontScale <= SIDE_BY_SIDE_MAX_SCALE) {
            Spacer(Modifier.width(14.dp))
            GradientIconTile(icon, SolidColor(colour))
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

/** Up to this text size two things sit side by side as on the iPhone; above it the words need the whole width. */
internal const val SIDE_BY_SIDE_MAX_SCALE = 1.3f

/** iOS `ProjectWorksRevampColors.pinRoseFg`: the tile beside Author. */
internal val AuditRowPink: Color get() = ppDynamic(Color(0xFF993556), Color(0xFFF4A7C0))

@Composable
internal fun AuditField(
    label: String,
    value: String,
    hint: String?,
    counter: SiteAuditFieldCounter?,
    tag: String,
    enabled: Boolean,
    singleLine: Boolean = true,
    /** iOS `siteAuditClearButton`: a cross that empties the field, while there is something in it. */
    clearable: Boolean = false,
    /** iOS `fieldBlock(required: true)`: a red star after the label. */
    required: Boolean = false,
    onChange: (String) -> Unit,
) {
    val clear = stringResource(R.string.site_audit_clear, label.lowercase())
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = {
                val star = PPInk.RedText
                Text(buildAnnotatedString { append(label); if (required) withStyle(SpanStyle(color = star)) { append("*") } })
            },
            placeholder = hint?.let { { Text(it) } },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 2,
            maxLines = if (singleLine) 1 else 5,
            enabled = enabled,
            keyboardOptions = siteKeyboard(),
            trailingIcon = if (!clearable || !enabled || value.isEmpty()) null else {
                { IconButton(onClick = { onChange("") }, modifier = Modifier.testTag("$tag.clear")) { Icon(Icons.Rounded.Cancel, contentDescription = clear, tint = PPInk.Ink3) } }
            },
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
        // iOS `PersonalSiteAuditFieldCounter`: "34 / 120", red when over.
        counter?.let {
            Text(
                it.label,
                style = MaterialTheme.typography.labelSmall,
                color = if (it.over) PPInk.RedText else PPInk.Ink2,
                modifier = Modifier.align(Alignment.End).testTag("$tag.counter"),
            )
        }
    }
}

/** The picked photo, drawn small (display only: what is uploaded is the picked file as it is). */
@Composable
internal fun PhotoPreview(file: File, tag: String, modifier: Modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp), scale: ContentScale = ContentScale.Fit) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= PREVIEW_EDGE_PX || bounds.outHeight / (sample * 2) >= PREVIEW_EDGE_PX) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    bitmap?.let {
        Image(
            it.asImageBitmap(),
            contentDescription = null,
            contentScale = scale,
            modifier = modifier.clip(RoundedCornerShape(12.dp)).testTag(tag),
        )
    }
}

/** The longest side a preview is decoded at (display only). */
private const val PREVIEW_EDGE_PX = 1024

@Composable
internal fun LabelledValue(label: String, value: String, tag: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        Text(value, color = PPInk.Ink)
    }
}

/** A day (`YYYY-MM-DD`) picked on the calendar; UTC midnights only, never the phone's zone (as the claim form). */
@Composable
internal fun AuditDayField(label: String, dayKey: String, shown: String, tag: String, enabled: Boolean, onPicked: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { open = true }.padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        Text(shown.ifBlank { dayKey }, color = PPInk.Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("$tag.value"))
    }
    if (open) {
        // The organisation's calendar (known issue #135; iOS `PersonalSiteAuditViews.swift` :292 sets its zone).
        OrganizationDayPickerDialog(
            initialKey = dayKey,
            okText = stringResource(R.string.pay_claims_ok),
            cancelText = stringResource(R.string.personal_audit_cancel),
            onDismiss = { open = false },
            onPicked = { key ->
                onPicked(key)
                open = false
            },
            okTag = "$tag.ok",
            tag = "$tag.calendar",
        )
    }
}

@Composable
internal fun AuditLine(text: String, tag: String, colour: Color) {
    // A refusal is heard as it comes up; a count of photos on their way is not said at each one.
    val heard = if (colour == PPInk.Ink2) Modifier else Modifier.spokenWhenItAppears()
    Text(text, color = PPInk.textFor(colour), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).then(heard).testTag(tag))
}

@Composable
private fun AuditNotice(notice: PersonalAuditNotice?) {
    when (notice) {
        is PersonalAuditNotice.Text -> AuditLine(notice.message, "personalAuditCreate.notice", PPInk.Red)
        is PersonalAuditNotice.RulesUnavailable -> Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("personalAuditCreate.rulesUnavailable"))
            TextButton(onClick = notice.retry, modifier = Modifier.testTag("personalAuditCreate.retry")) { Text(stringResource(R.string.try_again)) }
        }
        PersonalAuditNotice.NotSaveable -> AuditLine(stringResource(R.string.personal_audit_cannot_save), "personalAuditCreate.notice", PPInk.Red)
        PersonalAuditNotice.NotKept -> AuditLine(stringResource(R.string.site_audit_not_kept), "personalAuditCreate.notice", PPInk.Red)
        PersonalAuditNotice.Failed -> AuditLine(stringResource(R.string.personal_audit_failed), "personalAuditCreate.notice", PPInk.Red)
        null -> Unit
    }
}
