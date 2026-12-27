package us.projectplanner.android.ui.qualifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.PersonSearch
import androidx.compose.material.icons.rounded.School
import androidx.compose.runtime.CompositionLocalProvider
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.nav.ReportUnsaved
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.QualificationDraftRow
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.keepsMoreThanTheBar
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest

/** What the person can press on the qualifications form. */
interface QualificationsFormActions {
    fun add() = Unit
    fun remove(id: String) = Unit
    fun setExpires(id: String, on: Boolean) = Unit
    fun setExpiryDay(id: String, day: String) = Unit
    fun upload(id: String) = Unit
    fun view(url: String) = Unit
    fun report(file: FileReportTarget) = Unit
    fun filter(text: String) = Unit
    fun removeCertificate(id: String) = Unit
    fun save() = Unit
    fun cancel() = Unit
}

/** My Qualifications (iOS `OperativeQualificationsEditorView`, `.myQualifications`). */
@Composable
fun MyQualificationsScreen(session: Session, shared: SessionDataViewModel, viewModel: QualificationsEditorViewModel, onBack: () -> Unit) {
    KeepPresses(viewModel)
    EditorScreen(session, shared, viewModel, personId = null, onBack)
}

/**
 * Presses not saved stay under a tapped notice's page, a tab asks first ([ReportUnsaved]), and they come back after Android
 * closed the app. For the page as a whole: also while its list is still read, and whichever tab of it shows.
 */
@Composable
private fun KeepPresses(viewModel: QualificationsEditorViewModel, personId: String? = null) {
    // Before the file picked behind them (known issue #810): above the editor's picker.
    KeepFilledForm(personId, now = viewModel::filled, reopen = viewModel::reopen)
    ReportUnsaved({ viewModel.unsaved }, onDiscard = viewModel::cancel)
}

/**
 * The Qualifications page (iOS `QualificationsManagementView`): whoever keeps the library
 * (`canManageOrganisationQualifications`) switches between the organisation's list and their own; everybody else with the
 * page has their own.
 */
@Composable
fun QualificationsHubScreen(session: Session, shared: SessionDataViewModel, library: QualificationLibraryViewModel, mine: QualificationsEditorViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { library.open(session, shared) }
    KeepPresses(mine)
    val hub by library.hub.collectAsStateWithLifecycle()
    var organisation by rememberSaveable { mutableStateOf(true) }
    when (val keeps = hub) {
        is PageState.Ready -> if (keeps.value) {
            val switcher: @Composable () -> Unit = { QualificationsHubSwitch(organisation) { organisation = it } }
            if (organisation) {
                // Presses not saved yet on the other tab: leaving goes by it, where they can be saved or thrown away.
                val form by mine.ui.collectAsStateWithLifecycle()
                val back = { if (form.unsaved()) organisation = false else onBack() }
                BackHandler(enabled = form.unsaved()) { organisation = false }
                QualificationLibraryScreen(library, back, switcher)
            } else EditorScreen(session, shared, mine, personId = null, onBack, switcher)
        } else EditorScreen(session, shared, mine, personId = null, onBack)
        PageState.Loading -> PPPage(title = stringResource(R.string.qualifications_title), tag = "qualifications", onBack = onBack) { stateItems(PageState.Loading, "qualifications") {} }
        PageState.RulesUnavailable, is PageState.RecordUnread -> PPPage(title = stringResource(R.string.qualifications_title), tag = "qualifications", onBack = onBack) { stateItems(keeps, "qualifications") {} }
    }
}

private fun PageState<QualificationsFormUi>.unsaved(): Boolean =
    ((this as? PageState.Ready)?.value as? QualificationsFormUi.Listed)?.form?.let { it.hasChanges && !it.saving } == true

/** iOS `Picker("Qualifications")`, segmented under the title: "Organisation Qualifications" and "My Qualifications". */
@Composable
internal fun QualificationsHubSwitch(organisation: Boolean, onSelect: (organisation: Boolean) -> Unit) = PPSegmentedControl(
    listOf(PPSegment("qualifications.tab.organisation"), PPSegment("qualifications.tab.mine")),
    selectedIndex = if (organisation) 0 else 1,
    onSelect = { onSelect(it == 0) },
    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
) { index, selected ->
    Text(
        stringResource(if (index == 0) R.string.qualifications_tab_organisation else R.string.my_qualifications_title),
        style = MaterialTheme.typography.bodySmall, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) PPInk.Ink else Color.White, textAlign = TextAlign.Center,
    )
}

/** Someone else's qualifications, from Edit user (iOS `.manageQualifications`): it closes once saved. */
@Composable
fun PersonQualificationsScreen(session: Session, shared: SessionDataViewModel, viewModel: QualificationsEditorViewModel, personId: String, onBack: () -> Unit) {
    KeepPresses(viewModel, personId)
    EditorScreen(session, shared, viewModel, personId, onBack)
}

@Composable
private fun EditorScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: QualificationsEditorViewModel,
    personId: String?,
    onBack: () -> Unit,
    switcher: (@Composable () -> Unit)? = null,
) {
    LaunchedEffect(session, personId) { viewModel.open(session, shared, personId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val saves by viewModel.saved.collectAsStateWithLifecycle()
    OnceSaved(saves) { if (personId != null) onBack() }
    var picking by rememberSaveable { mutableStateOf(false) }
    var viewing by rememberFileViewerRequest()
    // The qualification the file picker is open for, kept while the activity may be recreated.
    var uploadingFor by rememberSaveable { mutableStateOf<String?>(null) }
    val files = rememberPhonePicker(ActivityResultContracts.OpenDocument()) { uri ->
        val id = uploadingFor
        uploadingFor = null
        if (id != null && uri != null) viewModel.attach(id, uri)
    }
    val reports = rememberFileReports()
    var reporting by rememberFileReportTarget()
    var filter by rememberListFilter(viewModel::filterList)
    val certificate = stringResource(R.string.qualifications_edit_certificate_title)
    val actions = remember(viewModel, certificate) {
        object : QualificationsFormActions {
            override fun add() { viewModel.openPicker(); picking = true }
            override fun remove(id: String) = viewModel.remove(id)
            override fun setExpires(id: String, on: Boolean) = viewModel.setExpires(id, on)
            override fun setExpiryDay(id: String, day: String) = viewModel.setExpiryDay(id, day)
            override fun upload(id: String) { uploadingFor = id; files.launch(arrayOf("application/pdf", "image/*")) }
            // The viewer opens only a link `safeExternalUrl` accepts.
            override fun view(url: String) { viewing = FileViewerRequest(url, certificate, noun = "certificate") }
            override fun report(file: FileReportTarget) { reporting = file }
            override fun filter(text: String) { filter = text }
            override fun removeCertificate(id: String) = viewModel.removeCertificate(id)
            override fun save() = viewModel.save()
            override fun cancel() = viewModel.cancel()
        }
    }
    // The view model outlives the page (it is the session's), so leaving puts the form back as saved.
    CompositionLocalProvider(LocalFileReports provides reports) {
        MyQualificationsContent(ui, onBack = { viewModel.cancel(); onBack() }, mine = personId == null, actions = actions, switcher = switcher, filter = filter)
    }
    if (picking) {
        val picker by viewModel.picker.collectAsStateWithLifecycle()
        WholePageDialog(onDismissRequest = { picking = false }) {
            Box(Modifier.fillMaxSize().background(PPInk.Page)) {
                QualificationPickerContent(picker, viewModel::search, viewModel::choose, viewModel::toggle, onDone = { picking = false }, onAdd = viewModel.entry::add)
            }
        }
        val entry by viewModel.entry.ui.collectAsStateWithLifecycle()
        LibraryEntryDialog(entry, viewModel.entry)
    }
    val notSaved by viewModel.entry.notSaved.collectAsStateWithLifecycle()
    LibraryEntryNotSaved(notSaved, viewModel.entry::dismissNotSaved)
    viewing?.let { FileViewerDialog(it) { viewing = null } }
    reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
}

/**
 * Hears [onSaved] once [saves] has gone up from what it was when the page opened, a turn of the phone in between or not. The
 * count is the view model's: after Android closed the app it starts at 0 again while the page still has the one it saw, so a
 * lower one is only seen, or a page saved once before would close itself and lose the form it kept (known issue #810).
 */
@Composable
internal fun OnceSaved(saves: Int, onSaved: () -> Unit) {
    var seen by rememberSaveable { mutableStateOf(saves) }
    val hear by rememberUpdatedState(onSaved)
    LaunchedEffect(saves) {
        if (saves < seen) seen = saves
        if (saves != seen) hear()
    }
}

/**
 * What is typed in "Filter list" (iOS `@State qualificationSearchText`): the page's own, so a rotation keeps it and leaving the
 * page, whichever way, ends it. [onFilter] hears each change, and "" once the page is gone.
 */
@Composable
internal fun rememberListFilter(onFilter: (String) -> Unit): MutableState<String> {
    val filter = rememberSaveable { mutableStateOf("") }
    val tell by rememberUpdatedState(onFilter)
    LaunchedEffect(filter.value) { tell(filter.value) }
    DisposableEffect(Unit) { onDispose { tell("") } }
    return filter
}

/**
 * One state of the form, with no live data (tests). [mine]: My Qualifications, where Cancel puts the form back as saved;
 * otherwise Edit user's page, where Cancel leaves it (iOS). Leaving with unsaved changes asks first. [switcher]: the
 * Qualifications page's tabs, for whoever keeps the library ([QualificationsHubScreen]). [filter]: what is typed in
 * "Filter list" ([rememberListFilter]); the form's rows are what it finds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyQualificationsContent(
    ui: PageState<QualificationsFormUi>,
    onBack: () -> Unit,
    mine: Boolean = true,
    actions: QualificationsFormActions = object : QualificationsFormActions {},
    switcher: (@Composable () -> Unit)? = null,
    filter: String = "",
) {
    val tag = if (mine) "myQualifications" else "personQualifications"
    val form = ((ui as? PageState.Ready)?.value as? QualificationsFormUi.Listed)?.form
    var leaving by rememberSaveable { mutableStateOf(false) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    // A save on its way cannot be thrown away by leaving: it goes on, and the page has its answer when opened again.
    val unsaved = form?.hasChanges == true && !form.saving
    val back = { if (unsaved) leaving = true else onBack() }
    BackHandler(enabled = unsaved) { leaving = true }
    // Why a save was refused, or that it still waits, is said at the top of the list, and Save can be pressed from anywhere down it:
    // the page goes there, once for each, and not again when the phone is turned.
    val list = rememberLazyListState()
    val said = form?.let { now -> listOfNotNull(now.problem?.let { "${now.refusals} $it" }, "waiting".takeIf { now.waiting }) }
    var told by rememberSaveable { mutableStateOf<List<String>>(ArrayList()) }
    LaunchedEffect(said) {
        if (said == null) return@LaunchedEffect
        val news = said.any { it !in told }
        told = ArrayList(said)
        if (!news) return@LaunchedEffect
        val shown = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        // Row 0 is the header's place in the list, whether it stays over it or not ([PPPage]), and row 1 "Last updated"'s, always
        // there with or without words ([stateItems]): what is said is right under it.
        if (shown.visibleItemsInfo.none { it.index == 1 && it.offset in 0..shown.viewportSize.height / 2 }) list.animateScrollToItem(1)
    }
    PPPage(
        listState = list,
        // Somebody else's list is a page of Edit user, with the system's plain bar.
        plainBar = !mine,
        header = {
            // iOS `qualificationsHeaderTitle` (QualificationsManagementView.swift:137).
            if (mine) NavyPageTitle(stringResource(R.string.my_qualifications_title), "myQualifications", Modifier.padding(top = 14.dp), eyebrow = stringResource(R.string.qualifications_title))
            switcher?.invoke()
        },
        title = stringResource(if (mine) R.string.my_qualifications_title else R.string.qualifications_title),
        tag = tag,
        onBack = if (mine) back else null,
        // The iPhone's Save is in its bar, and the title and the two tabs under it stay as well (QualificationsManagementView.swift:45).
        barStays = true,
        headerStays = if (mine) keepsMoreThanTheBar() else null,
        actions = {
            // iOS `line.3.horizontal.decrease.circle`: "Filter list".
            if (form != null) IconButton(onClick = { filtering = true }, modifier = Modifier.testTag("$tag.filter")) {
                Icon(Icons.Rounded.FilterList, stringResource(R.string.qualifications_filter_title), tint = Color.White)
            }
            if (mine && form != null) {
                IconButton(onClick = actions::add, enabled = form.canEdit, modifier = Modifier.testTag("$tag.barAdd")) {
                    Icon(Icons.Rounded.Add, stringResource(R.string.qualifications_edit_add), tint = if (form.canEdit) Color.White else Color.White.copy(alpha = 0.55f))
                }
            }
            if (!mine || unsaved) {
                TextButton(onClick = if (mine) actions::cancel else onBack, contentPadding = BAR_WORD, modifier = Modifier.testTag("$tag.cancel")) {
                    Text(stringResource(R.string.qualifications_edit_cancel), fontSize = barButtonFontSize(), maxLines = 1, color = Color.White)
                }
            }
            // iOS shows Save from the start, greyed until something changes.
            if (form != null) {
                TextButton(onClick = actions::save, enabled = form.canSave, contentPadding = BAR_WORD, modifier = Modifier.testTag("$tag.save")) {
                    Text(
                        stringResource(if (form.saving && !form.waiting) R.string.qualifications_edit_saving else R.string.qualifications_edit_save),
                        fontSize = barButtonFontSize(), maxLines = 1,
                        color = if (form.canSave) Color.White else Color.White.copy(alpha = 0.55f), fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
    ) {
        stateItems(ui, tag) { value ->
            when (value) {
                is QualificationsFormUi.NotLinked -> item { NotLinkedCard(value, mine, tag) }
                is QualificationsFormUi.Listed -> formItems(value.form, mine, tag, actions)
            }
        }
    }
    if (filtering && form != null) {
        ModalBottomSheet(onDismissRequest = { filtering = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = PPInk.Page, modifier = Modifier.testTag("$tag.filterSheet")) {
            QualificationsFilterContent(filter, "$tag.filterSheet", actions::filter, onDone = { filtering = false })
        }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        modifier = Modifier.testTag("$tag.discard"),
        title = { Text(stringResource(R.string.unsaved_discard_title)) },
        text = { Text(stringResource(R.string.unsaved_message)) },
        confirmButton = {
            TextButton(onClick = { leaving = false; onBack() }, modifier = Modifier.testTag("$tag.discard.confirm")) {
                Text(stringResource(R.string.unsaved_discard_confirm), color = PPInk.RedText)
            }
        },
        dismissButton = {
            TextButton(onClick = { leaving = false }, modifier = Modifier.testTag("$tag.discard.keep")) { Text(stringResource(R.string.unsaved_discard_keep)) }
        },
    )
}

/** Round Cancel and Save in the bar: with "Filter list" and "+" beside them the back arrow keeps its room at the largest text. */
private val BAR_WORD = PaddingValues(horizontal = 8.dp)

/** iOS's "Filter list" sheet: one search field, then Done. */
@Composable
internal fun QualificationsFilterContent(filter: String, tag: String, onFilter: (String) -> Unit, onDone: () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.qualifications_filter_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
        TextButton(onClick = onDone, modifier = Modifier.testTag("$tag.done")) { Text(stringResource(R.string.qualifications_pick_done), fontWeight = FontWeight.SemiBold) }
    }
    GroupTitle(stringResource(R.string.qualifications_title))
    SearchField(filter, stringResource(R.string.qualifications_search), "$tag.search", asTyped = true, onChange = onFilter)
}

/** iOS "Profile not linked", with the rulebook's reason; only the reason while the Operatives list is still coming. */
@Composable
private fun NotLinkedCard(state: QualificationsFormUi.NotLinked, mine: Boolean, tag: String) = when {
    state.loading -> EmptyCard(state.message, "$tag.listLoading")
    mine -> UnavailableNotice(Icons.Rounded.PersonSearch, stringResource(R.string.my_qualifications_not_linked_title), "$tag.notLinked", detail = state.message)
    else -> PPCard(tag = "$tag.notLinked") {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.my_qualifications_not_linked_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
        }
    }
}

private fun LazyListScope.formItems(form: QualificationsForm, mine: Boolean, tag: String, actions: QualificationsFormActions) {
    form.problem?.let { item { QualificationsNote(it, "$tag.problem", PPInk.RedText) } }
    if (form.waiting) item { QualificationsNote(stringResource(R.string.qualifications_edit_waiting), "$tag.waiting", PPInk.AmberText) }
    // RULEBOOK §2: a save is online only; without an answer nothing can be pressed.
    when (val gate = form.gate) {
        ActionGate.Enabled -> Unit
        is ActionGate.Disabled -> item { QualificationsNote(gate.message, "$tag.offline") }
        ActionGate.RulesUnavailable -> item { QualificationsReason(stringResource(R.string.engine_failed), "$tag.gate") }
    }
    // Save waits for a file whose row "Filter list" leaves out: the row's own sign cannot be seen, so it is said here.
    if (form.preparing.any { id -> form.rows.none { it.id == id } }) item { QualificationsNote(stringResource(R.string.hsu_reading), "$tag.reading") }
    item { GroupTitle(stringResource(if (mine) R.string.my_qualifications_section else R.string.person_qualifications_section)) }
    if (form.rows.isEmpty() && form.unread != null && form.filter.isBlank()) item { NotReadCard(form.unread, tag) }
    else if (form.rows.isEmpty()) item {
        EmptyCard(
            stringResource(when {
                form.filter.isNotBlank() -> R.string.qualifications_filter_none
                form.libraryEmpty && form.keepsLibrary -> R.string.qualifications_keeper_no_templates
                !mine && form.libraryEmpty -> R.string.person_qualifications_no_templates
                !mine -> R.string.person_qualifications_empty
                form.libraryEmpty -> R.string.my_qualifications_no_templates
                else -> R.string.my_qualifications_empty
            }),
            "$tag.empty",
        )
    } else item {
        PPCard(tag = "$tag.list") {
            form.rows.forEachIndexed { i, row ->
                QualificationRow(row, form, mine, "$tag.row.${row.id}", actions)
                if (i < form.rows.lastIndex) RowDivider()
            }
        }
    }
    item {
        TextButton(onClick = actions::add, enabled = form.canEdit, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).heightIn(min = 48.dp).testTag("$tag.add")) {
            Icon(Icons.Rounded.AddCircle, null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.qualifications_edit_add), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun QualificationRow(row: QualificationDraftRow, form: QualificationsForm, mine: Boolean, tag: String, actions: QualificationsFormActions) {
    var picking by rememberSaveable(row.id) { mutableStateOf(false) }
    val small = MaterialTheme.typography.bodySmall
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Rounded.School, PPFamily.People)
            Spacer(Modifier.width(12.dp))
            Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            IconButton(onClick = { actions.remove(row.id) }, enabled = form.canEdit, modifier = Modifier.testTag("$tag.remove")) {
                Icon(Icons.Rounded.CheckCircle, stringResource(R.string.qualifications_edit_remove_named, row.name), tint = if (form.canEdit) PPColor.Brand else PPInk.Ink3)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.qualifications_edit_expiry), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
            PPSegmentedControl(
                listOf(PPSegment("$tag.expires.no", form.canEdit), PPSegment("$tag.expires.yes", form.canEdit)),
                selectedIndex = if (row.expiryDayKey == null) 0 else 1,
                // "Yes" on one that has a date keeps the date.
                onSelect = { if ((it == 1) != (row.expiryDayKey != null)) actions.setExpires(row.id, it == 1) },
                modifier = Modifier.width(140.dp),
            ) { index, selected ->
                Text(stringResource(if (index == 0) R.string.qualifications_edit_no else R.string.qualifications_edit_yes), style = small, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = PPInk.Ink)
            }
        }
        row.expiryDayKey?.let { day ->
            Text(
                stringResource(R.string.my_qualifications_expires, QualificationsEditorViewModel.dayText(day)),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (form.canEdit) PPInk.BlueText else PPInk.Ink2,
                modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = form.canEdit, role = Role.Button) { picking = true }.padding(vertical = 13.dp).testTag("$tag.expiry"),
            )
        }
        val preparing = row.id in form.preparing
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { actions.upload(row.id) }, enabled = form.canEdit, modifier = Modifier.testTag("$tag.upload")) { Text(stringResource(R.string.qualifications_edit_upload)) }
            // A large file from a cloud drive takes a while to copy: until it is ready, this says it is coming. One that
            // never comes is let go by picking another, or by "Remove Certificate" below.
            if (preparing) {
                val words = stringResource(R.string.hsu_reading)
                CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = words }.testTag("$tag.preparing"), strokeWidth = 2.dp)
            }
        }
        form.hint?.let { Text(it, style = small, color = PPInk.Ink2) }
        val pending = row.pending
        if (pending != null) {
            Text(stringResource(R.string.qualifications_edit_ready, pending.fileName), style = small, color = PPInk.Ink, modifier = Modifier.padding(top = 4.dp).testTag("$tag.ready"))
            Text(stringResource(R.string.qualifications_edit_ready_note), style = small, color = PPInk.Ink2)
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            val url = row.certificateUrl
            Text(
                stringResource(if (url != null) R.string.my_qualifications_certificate else R.string.my_qualifications_no_certificate),
                style = small, color = if (url != null) PPInk.GreenText else PPInk.Ink2, modifier = Modifier.weight(1f, fill = false).testTag("$tag.certificate"),
            )
            if (url != null) Box {
                // iOS: a long press on a certificate offers "Report a problem with this file", on one's own too (1.187.0,
                // `fileReportAllowed`). One picked but not stored yet has no View, and so nothing to report.
                val menu = rememberFileReportMenu(FileReportTarget(CERTIFICATE_SURFACE, form.operativeId, url), form.certificatePeople)
                Text(
                    stringResource(R.string.qualifications_edit_view), style = small, fontWeight = FontWeight.SemiBold, color = PPInk.GreenText,
                    modifier = Modifier.heightIn(min = 48.dp).reportableClickable(menu) { actions.view(url) }.padding(horizontal = 12.dp).wrapContentHeight().testTag("$tag.view"),
                )
                FileReportMenu(menu, "$tag.view", actions::report)
            }
        }
        if (pending != null || preparing || row.certificateUrl != null) {
            TextButton(onClick = { actions.removeCertificate(row.id) }, enabled = form.canEdit, modifier = Modifier.testTag("$tag.removeCertificate")) {
                Text(stringResource(R.string.qualifications_edit_remove_certificate), color = if (form.canEdit) PPInk.RedText else PPInk.Ink2)
            }
        }
    }
    // The organisation's calendar: day keys go in and come out as they are, never through the phone's zone.
    if (picking) OrganizationDayPickerDialog(
        initialKey = row.expiryDayKey,
        okText = stringResource(R.string.qualifications_edit_ok),
        cancelText = stringResource(R.string.qualifications_edit_cancel),
        onDismiss = { picking = false },
        onPicked = { picking = false; actions.setExpiryDay(row.id, it) },
        okTag = "$tag.day.ok",
        tag = "$tag.day",
    )
}

/** iOS `FileReportTarget(surface: "qualification_certificate", …)`: the rulebook's `FILE_REPORT_SURFACES` code. */
private const val CERTIFICATE_SURFACE = "qualification_certificate"

/**
 * iOS `AssignQualificationsPickerView`: the library less what the person has, plus and check, then Done. Whoever keeps the
 * library has "Add" here too ([LibraryEntryDialog]): the new entry comes into the list, to be picked.
 */
@Composable
internal fun QualificationPickerContent(
    ui: QualificationPickerUi,
    onSearch: (String) -> Unit,
    onChip: (String) -> Unit,
    onToggle: (String) -> Unit,
    onDone: () -> Unit,
    onAdd: () -> Unit = {},
) {
    val tag = "qualificationPicker"
    // Its own window, which Android does not make smaller for the keyboard: the list ends above it (the search is at its top).
    Box(Modifier.imePadding(), propagateMinConstraints = true) {
        PPPage(
            plainBar = true, inlineTitle = true, title = stringResource(R.string.qualifications_edit_add), tag = tag, onBack = null, barStays = true,
            actions = {
                TextButton(onClick = onDone, modifier = Modifier.testTag("$tag.done")) { Text(stringResource(R.string.qualifications_pick_done), color = Color.White, fontWeight = FontWeight.SemiBold) }
                if (ui.keeper.allowed) {
                    // Not before the library is read: the name is checked against it.
                    val canAdd = ui.keeper.enabled && (ui.library as? PageState.Ready)?.let { it.unread == null } == true
                    TextButton(onClick = onAdd, enabled = canAdd, modifier = Modifier.testTag("$tag.add")) {
                        Text(stringResource(R.string.qualifications_add), color = if (canAdd) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
        ) {
            stateItems(ui.library, tag) { lib ->
                ui.keeper.message?.let { item { QualificationsReason(it, "$tag.message", PPInk.RedText) } }
                if (lib.total == 0 || (lib.rows.isEmpty() && !lib.filtered)) {
                    val words = when {
                        lib.total > 0 -> R.string.qualifications_pick_all_held
                        ui.keeper.allowed -> R.string.qualifications_pick_keeper_none
                        else -> R.string.qualifications_pick_none
                    }
                    item { EmptyCard(stringResource(words), "$tag.empty") }
                    return@stateItems
                }
                libraryBrowser(lib, ui.query, tag, onSearch, onChip, hint = { QualificationsNote(stringResource(R.string.qualifications_pick_hint), "$tag.hint") }) { row ->
                    val picked = row.key in ui.picked
                    PPCard(tag = "$tag.card.${row.key}") {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onToggle(row.key) }.semantics { selected = picked }.testTag("$tag.row.${row.key}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LibraryRowText(row, Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp))
                            Icon(
                                if (picked) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircle, null,
                                tint = PPColor.Brand, modifier = Modifier.padding(end = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
