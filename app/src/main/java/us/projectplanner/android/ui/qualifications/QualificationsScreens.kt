package us.projectplanner.android.ui.qualifications

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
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
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.canManageOrganisationQualifications
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.OverviewTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.components.keepsMoreThanTheBar
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPFamily
import javax.inject.Inject

// MARK: - Organisation library

/** One library row: the name, iOS `librarySubtitle` (awarding body · code), and the edit form's line (section · awarding body · code). */
data class LibraryRowUi(val key: String, val name: String, val subtitle: String?, val detail: String? = null)

data class LibraryUi(
    val total: Int,
    val chips: List<QualificationChip>,
    val section: String,
    /** The "All" chip is chosen and there is no search: the empty text is "No qualifications in this list." */
    val filtered: Boolean,
    val rows: List<LibraryRowUi>,
)

/** Adding to and changing the library, for whom `canManageOrganisationQualifications` allows. */
data class LibraryKeeperUi(
    val allowed: Boolean = false,
    /** Off when the rulebook says not now. */
    val enabled: Boolean = false,
    /** Why it can't be done now. */
    val message: String? = null,
)

/** [gate] on changing the library now, for somebody `canManageOrganisationQualifications` allows; [rules]: "Couldn't load the rules…". */
internal fun libraryKeeper(gate: ActionGate, rules: String): LibraryKeeperUi = when (gate) {
    ActionGate.Enabled -> LibraryKeeperUi(allowed = true, enabled = true)
    is ActionGate.Disabled -> LibraryKeeperUi(allowed = true, message = gate.message)
    ActionGate.RulesUnavailable -> LibraryKeeperUi(allowed = true, message = rules)
}

/**
 * The library's add and edit form over [editor], for the library page and the picker. A name is checked against the whole
 * library as this phone holds it (iOS too).
 */
internal fun libraryEntryController(
    scope: CoroutineScope,
    editor: QualificationsEditor,
    context: Context,
    session: () -> Session?,
    library: () -> QualificationLibraryData?,
): LibraryEntryController {
    suspend fun entries() = library()?.entries?.first()
    return LibraryEntryController(
        scope,
        LibraryEntryWords(rules = context.getString(R.string.engine_failed), tryAgain = context.getString(R.string.qualifications_edit_try_again)),
        nameCheck = { name, id -> entries()?.let { editor.libraryNameCheck(name, it, id) } },
        saveEntry = { id, name ->
            val (who, all) = session() to entries()
            if (who == null || all == null) QualificationOutcome.RulesUnavailable else editor.saveLibraryEntry(who, id, name, all)
        },
        deleteEntry = { id -> session()?.let { editor.deleteLibraryEntry(it, id) } ?: QualificationOutcome.RulesUnavailable },
        refusalTitle = editor::refusalTitle,
    )
}

/** The server holds no entry at all: nothing in it, not nothing found, and not the phone's own copy. */
internal fun libraryEmpty(state: ReadState<QualificationLibrary>): Boolean = state is ReadState.Ready && state.value.total == 0 && state.failedSources == 0 && !state.fromCache

/**
 * The library as a page: the "No qualifications match" and "in this list" texts tell a search from an empty list. [filling]
 * ([StarterLibrary.filling]): an empty library is still loading until the ready-made entries are in.
 */
internal fun libraryPage(state: ReadState<QualificationLibrary>, query: String, filling: Boolean = false): PageState<LibraryUi> = when (state) {
    ReadState.Loading -> PageState.Loading
    ReadState.RulesUnavailable -> PageState.RulesUnavailable
    is ReadState.Ready -> if (filling && libraryEmpty(state)) PageState.Loading else {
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
            unread = state.unread,
        )
    }
}

/** A library row keyed by its document id (list keys and test tags), never its position. */
internal fun libraryRow(row: QualificationRecord): LibraryRowUi {
    val r = row.record
    fun line(vararg fields: String) = fields.mapNotNull { r.text(it)?.trim()?.ifEmpty { null } }.joinToString(" · ").ifEmpty { null }
    return LibraryRowUi(row.id, r.text("name").orEmpty(), line("awardingBody", "code"), line("section", "awardingBody", "code"))
}

/** How long an empty library may stay on its loading state for [StarterLibrary]: a slow fill goes on behind the empty page. */
internal const val STARTER_LOADING_MS = 10_000L

/**
 * The company's ready-made qualifications (P751), for the library page and the picker: [fill] each time the page is opened, by
 * somebody who keeps the library and nobody else, and only while it is open: what is left is for the next opening. Whether it
 * could be filled is never said (web and the iPhone too).
 */
internal class StarterLibrary(private val scope: CoroutineScope, private val fill: suspend () -> Unit) {
    private val mutableFilling = MutableStateFlow(true)

    /** Until the fill has ended or has taken [STARTER_LOADING_MS], or it is known that this person fills nothing. */
    val filling: StateFlow<Boolean> = mutableFilling.asStateFlow()
    private var open = false
    private var keeps = false
    private var running: Job? = null

    /** The page is opened, the first time or again. */
    fun opened() {
        open = true
        start()
    }

    /** `canManageOrganisationQualifications` has answered [allowed] (null: no answer), perhaps after the page has closed. */
    fun answered(allowed: Boolean?) {
        keeps = allowed == true
        if (!keeps) mutableFilling.value = false
        start()
    }

    private fun start() {
        if (!open || !keeps || running?.isActive == true) return
        mutableFilling.value = true
        running = scope.launch {
            val limit = launch {
                delay(STARTER_LOADING_MS)
                mutableFilling.value = false
            }
            fill()
            limit.cancel()
            mutableFilling.value = false
        }
    }

    fun closed() {
        open = false
        running?.cancel()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QualificationLibraryViewModel @Inject constructor(
    private val editor: QualificationsEditor,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<QualificationLibraryData?>(null)
    val query = MutableStateFlow("")
    private val section = MutableStateFlow<String?>(null)
    private var session: Session? = null
    private val starter = StarterLibrary(viewModelScope) { editor.fillStarterLibrary(session ?: return@StarterLibrary, data.value?.serverIds ?: return@StarterLibrary) }

    val ui: StateFlow<PageState<LibraryUi>> = combine(data, query, section) { d, q, s -> Triple(d, q, s) }
        .flatMapLatest { (d, q, s) -> d?.state(q, s)?.combine(starter.filling) { state, filling -> libraryPage(state, q, filling) } ?: flowOf(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        starter.opened()
        if (data.value != null) return
        this.session = session
        data.value = QualificationLibraryData(shared.engine, shared.listener, session, viewModelScope)
        val asked = shared.listener.retryAsks
        viewModelScope.launch {
            flow { emit(shared.engine.canManageOrganisationQualifications(session.userDocument)) }.startedAgain(asked) { it == null }.collectLatest { allowed ->
                keeper.value = if (allowed == null) PageState.RulesUnavailable else PageState.Ready(allowed)
                starter.answered(allowed)
                if (allowed == true) editor.gates(QUALIFICATIONS_LIBRARY_ACTION, asked).collect { keeping.value = libraryKeeper(it, context.getString(R.string.engine_failed)) }
            }
        }
    }

    /** Whether this person keeps the library (`canManageOrganisationQualifications`): the page's tabs, or only their own. */
    private val keeper = MutableStateFlow<PageState<Boolean>>(PageState.Loading)
    val hub: StateFlow<PageState<Boolean>> = keeper.asStateFlow()

    private val keeping = MutableStateFlow(LibraryKeeperUi())
    internal val library: StateFlow<LibraryKeeperUi> = keeping.asStateFlow()

    /** "Add Qualification" and "Edit Qualification". */
    internal val entry = libraryEntryController(viewModelScope, editor, context, session = { session }, library = { data.value })

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?>
        get() = entry.notSaved.map { late -> late?.let { LateReason.Words(it.message, it.name) } }

    override fun failedTold() = entry.dismissNotSaved()

    fun search(text: String) {
        query.value = text
    }

    fun choose(key: String) {
        section.value = key
    }

    /** iOS `QualificationLibraryBrowser`: `query` and `section` (All) are the view's own, as is the add or edit form. */
    override fun startAgain() {
        query.value = ""
        section.value = null
        entry.close()
        starter.closed()
    }
}

/** The organisation's list on the Qualifications page ([QualificationsHubScreen], which opens [viewModel]). */
@Composable
internal fun QualificationLibraryScreen(viewModel: QualificationLibraryViewModel, onBack: () -> Unit, switcher: @Composable () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val keeper by viewModel.library.collectAsStateWithLifecycle()
    val entry by viewModel.entry.ui.collectAsStateWithLifecycle()
    QualificationLibraryContent(ui, query, onBack, viewModel::search, viewModel::choose, keeper, viewModel.entry::add, viewModel.entry::edit, switcher)
    LibraryEntryDialog(entry, viewModel.entry)
    val notSaved by viewModel.entry.notSaved.collectAsStateWithLifecycle()
    LibraryEntryNotSaved(notSaved, viewModel.entry::dismissNotSaved)
}

/**
 * iOS `QualificationsManagementView` organisation mode with `QualificationLibraryBrowser`. Whoever keeps the library adds an
 * entry ("Add", and "Create New Qualification" while it is empty) and taps a row to rename or delete it ([LibraryEntryDialog]).
 */
@Composable
internal fun QualificationLibraryContent(
    ui: PageState<LibraryUi>,
    query: String,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onChip: (String) -> Unit,
    keeper: LibraryKeeperUi = LibraryKeeperUi(),
    onAdd: () -> Unit = {},
    onEdit: (LibraryRowUi) -> Unit = {},
    switcher: @Composable () -> Unit = {},
) {
    val ready = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.qualifications_title),
        tag = "qualifications",
        onBack = onBack,
        // As the other tab: "Add" in the bar, the count and the two tabs under it stay over the list.
        barStays = true,
        headerStays = keepsMoreThanTheBar(),
        actions = {
            if (keeper.allowed) {
                // Not before the library is read: the name is checked against it.
                val canAdd = keeper.enabled && (ui as? PageState.Ready)?.let { it.unread == null } == true
                TextButton(onClick = onAdd, enabled = canAdd, modifier = Modifier.testTag("qualifications.add")) {
                    Text(stringResource(R.string.qualifications_add), color = if (canAdd) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        header = {
            if (ready != null) {
                OverviewTitle(
                    stringResource(R.string.qualifications_org_eyebrow), figure("${ready.total}", (ui as? PageState.Ready)?.unread),
                    stringResource(if (ready.total == 1) R.string.qualifications_template else R.string.qualifications_templates), "qualifications", Modifier.padding(top = 14.dp),
                )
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
                            Text(stringResource(R.string.qualifications_empty_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.qualifications_empty_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                            if (keeper.allowed) {
                                Spacer(Modifier.height(18.dp))
                                Button(
                                    onClick = onAdd, enabled = keeper.enabled, shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
                                    modifier = Modifier.testTag("qualifications.createNew"),
                                ) { Text(stringResource(R.string.qualifications_create_new), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
                            }
                        }
                    }
                }
                keeper.message?.let { item { QualificationsReason(it, "qualifications.message", PPInk.RedText) } }
                return@stateItems
            }
            keeper.message?.let { item { QualificationsReason(it, "qualifications.message", PPInk.RedText) } }
            libraryBrowser(lib, query, "qualifications", onSearch, onChip) { row ->
                PPCard(tag = "qualifications.card.${row.key}") {
                    Row(
                        Modifier.fillMaxWidth().then(if (keeper.allowed) Modifier.clickable(enabled = keeper.enabled, role = Role.Button) { onEdit(row) } else Modifier)
                            .testTag("qualifications.row.${row.key}").padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LibraryRowText(row, Modifier.weight(1f))
                        // iOS `QualificationLibraryBrowser.row`: a chevron, as the row opens the entry's form.
                        if (keeper.allowed) Box(Modifier.padding(start = 10.dp).testTag("qualifications.row.${row.key}.chevron")) { IosRowChevron() }
                    }
                }
            }
        }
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

/** [QualificationsNote] for why nothing can be pressed now: with no answer from the rulebook it has a Try again. */
@Composable
internal fun QualificationsReason(text: String, tag: String, color: Color = PPInk.Ink2) =
    ReasonOrRetry(text, tag, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), color, MaterialTheme.typography.bodySmall)

/** iOS `QualificationLibraryBrowser`: the search, the section chips and the rows, for the library page and the picker. */
internal fun LazyListScope.libraryBrowser(
    lib: LibraryUi,
    query: String,
    tag: String,
    onSearch: (String) -> Unit,
    onChip: (String) -> Unit,
    /** A line between the chips and the rows (iOS `AssignQualificationsPickerView`'s hint). */
    hint: (@Composable () -> Unit)? = null,
    row: @Composable (LibraryRowUi) -> Unit,
) {
    item { SearchField(query, stringResource(R.string.qualifications_search), "$tag.search", asTyped = true, onChange = onSearch) }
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
                            .selectable(selected, role = Role.Tab) { onChip(chip.key) }.padding(horizontal = 12.dp, vertical = 7.dp)
                            .testTag("$tag.chip.${chip.key}"),
                    )
                }
            }
        }
    }
    hint?.let { item { it() } }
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
