package us.projectplanner.android.ui.qualifications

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.MyQualifications
import us.projectplanner.android.data.MyQualificationsData
import us.projectplanner.android.data.QualificationChip
import us.projectplanner.android.data.QualificationRecord
import us.projectplanner.android.data.QualificationLibraryData
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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

/** A library row keyed by its document id (list keys and test tags), never its position. */
internal fun libraryRow(row: QualificationRecord): LibraryRowUi {
    val r = row.record
    val subtitle = listOfNotNull(r.text("awardingBody"), r.text("code")).map(String::trim).filter(String::isNotEmpty)
    return LibraryRowUi(row.id, r.text("name").orEmpty(), subtitle.joinToString(" · ").ifEmpty { null })
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QualificationLibraryViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<QualificationLibraryData?>(null)
    val query = MutableStateFlow("")
    private val section = MutableStateFlow<String?>(null)

    val ui: StateFlow<PageState<LibraryUi>> = combine(data, query, section) { d, q, s -> Triple(d, q, s) }
        .flatMapLatest { (d, q, s) -> d?.state(q, s)?.map { present(it, q) } ?: flowOf(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = QualificationLibraryData(shared.engine, shared.listener, session, viewModelScope)
    }

    fun search(text: String) {
        query.value = text
    }

    fun choose(key: String) {
        section.value = key
    }

    private fun present(state: ReadState<us.projectplanner.android.data.QualificationLibrary>, q: String): PageState<LibraryUi> = when (state) {
        ReadState.Loading -> PageState.Loading
        ReadState.RulesUnavailable -> PageState.RulesUnavailable
        is ReadState.Ready -> {
            val lib = state.value
            PageState.Ready(
                LibraryUi(
                    total = lib.total,
                    chips = lib.chips,
                    section = lib.section,
                    filtered = q.isNotBlank() || lib.section != lib.chips.firstOrNull()?.key,
                    rows = lib.rows.map(::libraryRow),
                ),
                offline = state.failedSources > 0,
            )
        }
    }
}

@Composable
fun QualificationLibraryScreen(session: Session, shared: SessionDataViewModel, viewModel: QualificationLibraryViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    QualificationLibraryContent(ui, query, onBack, viewModel::search, viewModel::choose)
}

/**
 * iOS `QualificationsManagementView` organisation mode with `QualificationLibraryBrowser`, read only: Add, "Create New
 * Qualification", rename and delete come with the write layer, so rows don't open anything.
 */
@Composable
internal fun QualificationLibraryContent(ui: PageState<LibraryUi>, query: String, onBack: () -> Unit, onSearch: (String) -> Unit, onChip: (String) -> Unit) {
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
        },
    ) {
        stateItems(ui, "qualifications") { lib ->
            if (lib.total == 0) {
                item {
                    PPCard(tag = "qualifications.empty") {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconTile(Icons.Rounded.School, PPFamily.People, size = 52.dp)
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
            item { SearchField(query, stringResource(R.string.qualifications_search), "qualifications.search", onSearch) }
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
                                    .testTag("qualifications.chip.${chip.key}"),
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
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp).testTag("qualifications.noMatch"),
                    )
                }
            } else {
                item { Spacer(Modifier.height(6.dp)) }
                items(lib.rows, key = { it.key }) { row ->
                    PPCard(tag = "qualifications.row.${row.key}") {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                            row.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - My qualifications

data class MyQualificationUi(val id: String, val name: String, val expires: String?, val hasCertificate: Boolean)

sealed interface MyQualificationsUi {
    data object NotLinked : MyQualificationsUi
    data class Listed(val items: List<MyQualificationUi>) : MyQualificationsUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyQualificationsViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<MyQualificationsData?>(null)

    val ui: StateFlow<PageState<MyQualificationsUi>> = data
        .flatMapLatest { d -> d?.state ?: flowOf(ReadState.Loading) }
        .map { state ->
            when (state) {
                ReadState.Loading -> PageState.Loading
                ReadState.RulesUnavailable -> PageState.RulesUnavailable
                is ReadState.Ready -> PageState.Ready(
                    when (val v = state.value) {
                        MyQualifications.NotLinked -> MyQualificationsUi.NotLinked
                        is MyQualifications.Listed -> MyQualificationsUi.Listed(
                            // Display order: by name, as the iPhone's `sortedSelectedQualifications`.
                            v.items.map { q ->
                                MyQualificationUi(
                                    id = q.row.text("id").orEmpty(),
                                    name = q.row.text("name").orEmpty(),
                                    expires = q.expiryDayKey?.let { key -> runCatching { LocalDate.parse(key).format(dayFormat) }.getOrNull() },
                                    hasCertificate = !q.row.text("certificateUrl").isNullOrBlank(),
                                )
                            }.sortedBy { it.name },
                        )
                    },
                    offline = state.failedSources > 0,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = MyQualificationsData(shared.engine, shared.organization(session), session)
    }

    private companion object {
        val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    }
}

@Composable
fun MyQualificationsScreen(session: Session, shared: SessionDataViewModel, viewModel: MyQualificationsViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    MyQualificationsContent(ui, onBack)
}

/**
 * iOS My Qualifications (`OperativeQualificationsEditorView`, `.myQualifications`), read only: adding, the expiry
 * switch and date, certificate upload, view and remove, and Save come with the write layer.
 */
@Composable
internal fun MyQualificationsContent(ui: PageState<MyQualificationsUi>, onBack: () -> Unit) {
    PPPage(plainBar = true, title = stringResource(R.string.my_qualifications_title), tag = "myQualifications", onBack = onBack, subtitle = stringResource(R.string.qualifications_title)) {
        stateItems(ui, "myQualifications") { mine ->
            when (mine) {
                MyQualificationsUi.NotLinked -> item {
                    PPCard(tag = "myQualifications.notLinked") {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.my_qualifications_not_linked_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.my_qualifications_not_linked_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                        }
                    }
                }
                is MyQualificationsUi.Listed -> {
                    item { GroupTitle(stringResource(R.string.my_qualifications_section)) }
                    if (mine.items.isEmpty()) {
                        item { EmptyCard(stringResource(R.string.my_qualifications_empty), "myQualifications.empty") }
                    } else {
                        item {
                            PPCard(tag = "myQualifications.list") {
                                mine.items.forEachIndexed { i, q ->
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("myQualifications.row.${q.id}"), verticalAlignment = Alignment.CenterVertically) {
                                        IconTile(Icons.Rounded.School, PPFamily.People)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(q.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                                            Text(
                                                q.expires?.let { stringResource(R.string.my_qualifications_expires, it) } ?: stringResource(R.string.my_qualifications_no_expiry),
                                                style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("myQualifications.row.${q.id}.expiry"),
                                            )
                                            Text(
                                                stringResource(if (q.hasCertificate) R.string.my_qualifications_certificate else R.string.my_qualifications_no_certificate),
                                                style = MaterialTheme.typography.bodySmall, color = if (q.hasCertificate) PPInk.GreenText else PPInk.Ink2,
                                                modifier = Modifier.testTag("myQualifications.row.${q.id}.certificate"),
                                            )
                                        }
                                    }
                                    if (i < mine.items.lastIndex) RowDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
