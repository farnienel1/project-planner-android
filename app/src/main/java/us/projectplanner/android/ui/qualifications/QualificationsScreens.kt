package us.projectplanner.android.ui.qualifications

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.QUALIFICATIONS_LIBRARY_ACTION
import us.projectplanner.android.data.QualificationChip
import us.projectplanner.android.data.QualificationLibrary
import us.projectplanner.android.data.QualificationOutcome
import us.projectplanner.android.data.QualificationsEditor
import us.projectplanner.android.data.QualificationRecord
import us.projectplanner.android.data.QualificationLibraryData
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.canManageOrganisationQualifications
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import javax.inject.Inject

// MARK: - Organisation library

/** One library row: the name and iOS `librarySubtitle` (awarding body · code). */
data class LibraryRowUi(val key: String, val name: String, val subtitle: String?)

data class LibraryUi(
    val total: Int,
    val chips: List<QualificationChip>,
    val section: String,
    /** The "All" chip is chosen and there is no search: the empty text is "No qualifications in this list." */
    val filtered: Boolean,
    val rows: List<LibraryRowUi>,
)

/** Deleting from the library ([QualificationsEditor.deleteLibraryEntry]), for whom `canManageOrganisationQualifications` allows. */
data class LibraryDeleteUi(
    val allowed: Boolean = false,
    /** Off while one is being deleted and when the rulebook says not now. */
    val enabled: Boolean = false,
    /** The entry the question is about. */
    val asking: LibraryRowUi? = null,
    /** Why it can't be done now, or why the last one was not. */
    val message: String? = null,
)

/** The library as a page: the "No qualifications match" and "in this list" texts tell a search from an empty list. */
internal fun libraryPage(state: ReadState<QualificationLibrary>, query: String): PageState<LibraryUi> = when (state) {
    ReadState.Loading -> PageState.Loading
    ReadState.RulesUnavailable -> PageState.RulesUnavailable
    is ReadState.Ready -> {
        val lib = state.value
        PageState.Ready(
            LibraryUi(
                total = lib.total,
                chips = lib.chips,
                section = lib.section,
                filtered = query.isNotBlank() || lib.section != lib.chips.firstOrNull()?.key,
                rows = lib.rows.map(::libraryRow),
            ),
            offline = state.failedSources > 0,
        )
    }
}

/** A library row keyed by its document id (list keys and test tags), never its position. */
internal fun libraryRow(row: QualificationRecord): LibraryRowUi {
    val r = row.record
    val subtitle = listOfNotNull(r.text("awardingBody"), r.text("code")).map(String::trim).filter(String::isNotEmpty)
    return LibraryRowUi(row.id, r.text("name").orEmpty(), subtitle.joinToString(" · ").ifEmpty { null })
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QualificationLibraryViewModel @Inject constructor(
    private val editor: QualificationsEditor,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain {
    private val data = MutableStateFlow<QualificationLibraryData?>(null)
    val query = MutableStateFlow("")
    private val section = MutableStateFlow<String?>(null)

    val ui: StateFlow<PageState<LibraryUi>> = combine(data, query, section) { d, q, s -> Triple(d, q, s) }
        .flatMapLatest { (d, q, s) -> d?.state(q, s)?.map { libraryPage(it, q) } ?: flowOf(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        this.session = session
        data.value = QualificationLibraryData(shared.engine, shared.listener, session, viewModelScope)
        viewModelScope.launch {
            val allowed = shared.engine.canManageOrganisationQualifications(session.userDocument)
            keeper.value = if (allowed == null) PageState.RulesUnavailable else PageState.Ready(allowed)
            if (allowed != true) return@launch
            editor.online.collect {
                val gate = editor.gate(QUALIFICATIONS_LIBRARY_ACTION)
                delete.update { now -> now.copy(allowed = gate != ActionGate.RulesUnavailable, enabled = gate == ActionGate.Enabled, message = (gate as? ActionGate.Disabled)?.message) }
            }
        }
    }

    /** Whether this person keeps the library (`canManageOrganisationQualifications`): the page's tabs, or only their own. */
    private val keeper = MutableStateFlow<PageState<Boolean>>(PageState.Loading)
    val hub: StateFlow<PageState<Boolean>> = keeper.asStateFlow()

    private var session: Session? = null
    private val delete = MutableStateFlow(LibraryDeleteUi())
    val deleting: StateFlow<LibraryDeleteUi> = delete.asStateFlow()

    /** The bin on a row, and (null) Cancel on its question. */
    fun askDelete(row: LibraryRowUi?) = delete.update { it.copy(asking = row) }

    fun confirmDelete() {
        val session = session ?: return
        val row = delete.value.asking ?: return
        delete.update { it.copy(asking = null, enabled = false, message = null) }
        viewModelScope.launch {
            val message = when (val outcome = editor.deleteLibraryEntry(session, row.key)) {
                QualificationOutcome.Saved, is QualificationOutcome.SavedExcept, is QualificationOutcome.Waiting -> null
                is QualificationOutcome.Offline -> outcome.message
                is QualificationOutcome.Refused -> outcome.message
                QualificationOutcome.RulesUnavailable -> context.getString(R.string.engine_failed)
                is QualificationOutcome.Failed -> outcome.message ?: context.getString(R.string.qualifications_edit_try_again)
            }
            Feedback.saved(message == null)
            val gate = editor.gate(QUALIFICATIONS_LIBRARY_ACTION)
            delete.update { it.copy(enabled = gate == ActionGate.Enabled, message = message) }
        }
    }

    fun search(text: String) {
        query.value = text
    }

    fun choose(key: String) {
        section.value = key
    }

    /** iOS `QualificationLibraryBrowser`: `query` and `section` (All) are the view's own, as is the delete question. */
    override fun startAgain() {
        query.value = ""
        section.value = null
        askDelete(null)
    }
}

/** The organisation's list on the Qualifications page ([QualificationsHubScreen], which opens [viewModel]). */
@Composable
internal fun QualificationLibraryScreen(viewModel: QualificationLibraryViewModel, onBack: () -> Unit, switcher: @Composable () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val delete by viewModel.deleting.collectAsStateWithLifecycle()
    QualificationLibraryContent(ui, query, onBack, viewModel::search, viewModel::choose, delete, viewModel::askDelete, viewModel::confirmDelete, switcher)
}

/**
 * iOS `QualificationsManagementView` organisation mode with `QualificationLibraryBrowser`. Whoever keeps the library can
 * delete an entry (iOS: in its edit form). Add, "Create New Qualification" and rename are left out: the rulebook has no
 * function for what they store (known issue #657, web proposal P673).
 */
@Composable
internal fun QualificationLibraryContent(
    ui: PageState<LibraryUi>,
    query: String,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onChip: (String) -> Unit,
    delete: LibraryDeleteUi = LibraryDeleteUi(),
    onAskDelete: (LibraryRowUi?) -> Unit = {},
    onDelete: () -> Unit = {},
    switcher: @Composable () -> Unit = {},
) {
    val ready = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.qualifications_title),
        tag = "qualifications",
        onBack = onBack,
        header = {
            if (ready != null) {
                Spacer(Modifier.height(14.dp))
                Text(stringResource(R.string.qualifications_org_eyebrow).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${ready.total}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("qualifications.count"))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(if (ready.total == 1) R.string.qualifications_template else R.string.qualifications_templates),
                        style = MaterialTheme.typography.bodyLarge, color = PPColor.OnNavySecondary, modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
            switcher()
        },
    ) {
        stateItems(ui, "qualifications") { lib ->
            if (lib.total == 0) {
                item {
                    PPCard(tag = "qualifications.empty") {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconTile(Icons.Rounded.School, PPFamily.People, size = 58.dp, lifted = true)
                            Spacer(Modifier.height(16.dp))
                            // iOS: `.title2` rounded bold (QualificationsManagementView.swift:148–150).
                            Text(stringResource(R.string.qualifications_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.qualifications_empty_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                        }
                    }
                }
                return@stateItems
            }
            delete.message?.let { item { QualificationsNote(it, "qualifications.message", PPInk.RedText) } }
            libraryBrowser(lib, query, "qualifications", onSearch, onChip) { row ->
                PPCard(tag = "qualifications.row.${row.key}") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LibraryRowText(row, Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp))
                        if (delete.allowed) {
                            IconButton(onClick = { onAskDelete(row) }, enabled = delete.enabled, modifier = Modifier.testTag("qualifications.row.${row.key}.delete")) {
                                Icon(Icons.Rounded.Delete, stringResource(R.string.qualifications_edit_remove_named, row.name), tint = if (delete.enabled) PPInk.RedText else PPInk.Ink3)
                            }
                        }
                    }
                }
            }
        }
    }
    delete.asking?.let { row ->
        AlertDialog(
            onDismissRequest = { onAskDelete(null) },
            modifier = Modifier.testTag("qualifications.delete"),
            title = { Text(stringResource(R.string.qualifications_delete_title, row.name)) },
            text = { Text(stringResource(R.string.qualifications_delete_note) + "\n\n" + stringResource(R.string.qualifications_delete_message)) },
            confirmButton = {
                TextButton(onClick = onDelete, modifier = Modifier.testTag("qualifications.delete.confirm")) { Text(stringResource(R.string.qualifications_delete_confirm), color = PPInk.RedText) }
            },
            dismissButton = {
                TextButton(onClick = { onAskDelete(null) }, modifier = Modifier.testTag("qualifications.delete.cancel")) { Text(stringResource(R.string.qualifications_edit_cancel)) }
            },
        )
    }
}

@Composable
internal fun LibraryRowText(row: LibraryRowUi, modifier: Modifier) {
    Column(modifier) {
        Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        row.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
    }
}

@Composable
internal fun QualificationsNote(text: String, tag: String, color: Color = PPInk.Ink2) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag(tag))
}

/** iOS `QualificationLibraryBrowser`: the search, the section chips and the rows, for the library page and the picker. */
internal fun LazyListScope.libraryBrowser(
    lib: LibraryUi,
    query: String,
    tag: String,
    onSearch: (String) -> Unit,
    onChip: (String) -> Unit,
    row: @Composable (LibraryRowUi) -> Unit,
) {
    item { SearchField(query, stringResource(R.string.qualifications_search), "$tag.search", onSearch) }
    if (lib.chips.size > 1) {
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lib.chips.forEach { chip ->
                    val selected = chip.key == lib.section
                    Text(
                        stringResource(R.string.qualifications_chip, chip.label, chip.count),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                        color = if (selected) Color.White else PPInk.Ink,
                        modifier = Modifier.clip(CircleShape).background(if (selected) PPInk.BlueFill else PPInk.SlateTint)
                            .clickable(role = Role.Tab) { onChip(chip.key) }.padding(horizontal = 12.dp, vertical = 7.dp)
                            .testTag("$tag.chip.${chip.key}"),
                    )
                }
            }
        }
    }
    if (lib.rows.isEmpty()) {
        item {
            Text(
                stringResource(if (lib.filtered) R.string.qualifications_no_match else R.string.qualifications_none_in_list),
                style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp).testTag("$tag.noMatch"),
            )
        }
    } else {
        item { Spacer(Modifier.height(6.dp)) }
        items(lib.rows, key = { it.key }) { row(it) }
    }
}
