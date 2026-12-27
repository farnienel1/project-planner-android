package us.projectplanner.android.ui.materials

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueItem
import us.projectplanner.android.data.CatalogueEditing
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.CatalogueUploadRunner
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MaterialCatalogueCsv
import us.projectplanner.android.data.MaterialCatalogueEditor
import us.projectplanner.android.data.JobMaterialHistoryData
import us.projectplanner.android.data.MaterialDayPlace
import us.projectplanner.android.data.MaterialHistory
import us.projectplanner.android.data.JobMaterials
import us.projectplanner.android.data.JobMaterialsData
import us.projectplanner.android.data.MaterialCatalogueData
import us.projectplanner.android.data.MaterialLine
import us.projectplanner.android.data.MaterialSend
import us.projectplanner.android.data.MaterialCatalogue
import us.projectplanner.android.data.MaterialLineEditor
import us.projectplanner.android.data.MaterialSuggestionPool
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.fromServer
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.MaterialCatalogueCounts
import us.projectplanner.android.rulebook.materialOrderUnitDetails
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerEditing
import us.projectplanner.android.data.WholesalerEditor
import us.projectplanner.android.data.WholesalersData
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.clients.CataloguePage
import us.projectplanner.android.ui.clients.mayOpen
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import us.projectplanner.android.data.WholesalerActivityData
import us.projectplanner.android.data.WholesalerHistoryFilter
import us.projectplanner.android.data.WholesalerListed
import us.projectplanner.android.data.WholesalerShown
import us.projectplanner.android.ui.dates.OrganizationCalendar

/** Display-only formatting of day keys and moments. The day itself always comes from the rulebook. */
internal object MaterialsFormat {
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
    private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val weekday = DateTimeFormatter.ofPattern("EEE", Locale.UK)
    private val sentAt = DateTimeFormatter.ofPattern("d MMM yyyy 'at' HH:mm", Locale.UK)

    private fun date(key: String): LocalDate? = runCatching { LocalDate.parse(key) }.getOrNull()

    fun dayMonth(key: String) = date(key)?.format(dayMonth) ?: key
    fun medium(key: String) = date(key)?.format(dayMonthYear) ?: key
    fun weekday(key: String) = date(key)?.format(weekday) ?: ""
    fun dayNumber(key: String) = date(key)?.dayOfMonth?.toString() ?: ""

    /** iOS `weekRangeString`: "7 – 13 Dec 2026". */
    fun weekRange(days: List<String>): String = if (days.isEmpty()) "" else "${dayNumber(days.first())} – ${medium(days.last())}"

    /** A stored moment shown in the organisation's zone (never the phone's). */
    fun moment(ms: Double, timeZone: String): String =
        runCatching { Instant.ofEpochMilli(ms.toLong()).atZone(ZoneId.of(timeZone)).format(sentAt) }.getOrDefault("")

    fun number(row: JsonObject, name: String): Double? = (row[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

    /**
     * When a line was last sent, for its meta line. [daysAgo] (`calendarDaysBetween`) and [dayKey] (the organisation's
     * day of the send) come from the rulebook; only the wording is chosen here: on the organisation's today the time
     * since (minutes, then hours), 1 "Yesterday", 2–6 "N days ago", older the day itself ("3 Dec 2026").
     */
    fun sentAgo(sentMs: Long, nowMs: Long, dayKey: String, daysAgo: Int): SentAgo = when {
        daysAgo <= 0 -> {
            val minutes = ((nowMs - sentMs) / 60_000L).coerceAtLeast(0)
            if (minutes < 60) SentAgo.Minutes(minutes.toInt()) else SentAgo.Hours((minutes / 60).toInt())
        }
        daysAgo == 1 -> SentAgo.Yesterday
        daysAgo < 7 -> SentAgo.Days(daysAgo)
        else -> SentAgo.On(medium(dayKey))
    }
}

/** How long ago a line was last sent; the screen words it (`strings_materials.xml`). */
sealed interface SentAgo {
    data class Minutes(val count: Int) : SentAgo
    data class Hours(val count: Int) : SentAgo
    data object Yesterday : SentAgo
    data class Days(val count: Int) : SentAgo
    /** The medium date of the organisation's day it was sent ("3 Dec 2026"). */
    data class On(val date: String) : SentAgo
}

// MARK: - A job's materials

/** One day button of the strip. */
data class MaterialsDayChip(val dayKey: String, val weekday: String, val day: String, val selected: Boolean, val hasLines: Boolean)

/** One material line card (iOS `MaterialsLineCard`). */
data class MaterialLineUi(
    val id: String,
    val name: String,
    /** iOS `subtitleLine` parts, in its order: brand, product code, size (`materialSizeText`), category. */
    val brand: String,
    val code: String,
    val size: String,
    val category: String,
    /** When no part is set: a product link is attached / there is no catalogue match. */
    val hasLink: Boolean,
    val fromCatalogue: Boolean,
    /** `quantityText` (`materialLineText`). */
    val quantity: String,
    /** The reader's `status`: `draft`, `sentForQuote` or `ordered`. */
    val status: String,
    /** What that status is called (`MATERIAL_STATUS_LABELS`). */
    val statusLabel: String,
    /** Who last edited or added it, and when it was last sent, for the meta line of a sent line. */
    val who: String,
    val sent: SentAgo?,
    /** `canManageMaterialLine`: whether this person may edit or delete it (an operative only their own). */
    val mayManage: Boolean = false,
    /** The line as Edit material opens it ([materialLineOpened]); null in tests that do not edit. */
    val opened: MaterialLineOpened? = null,
)

data class JobMaterialsUi(
    val weekTitle: String,
    val weekCount: Int,
    val days: List<MaterialsDayChip>,
    val selectedDayMonth: String,
    val selectedMedium: String,
    val lines: List<MaterialLineUi>,
    val canViewHistory: Boolean,
    val operativeMode: Boolean,
    /** The lines with no day at all, under [noDateText] ("No date") below the day; none: no heading ([JobMaterials.noDateLines]). */
    val noDateLines: List<MaterialLineUi> = emptyList(),
    val noDateText: String = "",
    /** The day "Draft ready to send" goes to, whose Send list it opens; null for no banner ([JobMaterials.draftDay]). */
    val draftDay: String? = null,
    /** The only lines ticked in that Send list ([JobMaterials.draftLineIds]). */
    val draftLineIds: List<String> = emptyList(),
    /** "16:00", for the banner's "Cut-off 16:00 today". */
    val cutOff: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobMaterialsViewModel @Inject constructor(private val editing: MaterialLineEditor) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<JobMaterialsData?>(null)
    private val weekOffset = MutableStateFlow(0)
    private val dayIndex = MutableStateFlow<Int?>(null)
    private var selectedIndex: Int? = null
    private var shownDay: String? = null

    /** This visit has been taken to its first day ([openOnNearestDay]). */
    private var placed = false

    private val _controller = MutableStateFlow<MaterialLineEditorController?>(null)
    /** Add material, Edit material and Delete, once the page is open. */
    val controller: StateFlow<MaterialLineEditorController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.unread ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.dismissAlert()
    }

    val ui: StateFlow<PageState<JobMaterialsUi>> = combine(data, weekOffset, dayIndex) { d, w, i -> Triple(d, w, i) }
        .flatMapLatest { (d, w, i) -> d?.state(w, i) ?: flowOf(ReadState.Loading) }
        .map { state -> present(state) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** [kind]: the job's collection, `projects` or `smallWorks`. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String? = null) {
        if (data.value != null) return openOnNearestDay()
        val lines = JobMaterialsData(shared.engine, shared.organization(session), shared.listener, session, jobId, viewModelScope)
        data.value = lines
        val suggestions = MaterialSuggestions(shared.engine)
        val controller = MaterialLineEditorController(shared.engine, editing, suggestions, viewModelScope, session, jobId, onSaved = ::show, jobKind = kind, asked = shared.listener.retryAsks)
        _controller.value = controller
        openOnNearestDay()
        // The predictions (iOS reads the catalogue and the job's lines when the sheet opens): read only while the sheet
        // is open, then given to the sheet each time the catalogue or the lines change.
        val catalogue = MaterialCatalogueData(shared.engine, shared.listener, session, viewModelScope)
        viewModelScope.launch {
            controller.editor.map { it != null }.distinctUntilChanged().flatMapLatest { open ->
                if (!open) flowOf<Triple<MaterialSuggestionPool?, NotRead?, Boolean>>(Triple(null, null, false))
                else combine(catalogue.state(""), lines.allLines) { c, l -> c to l }.mapLatest { (c, l) -> pool(shared, suggestions, c, l) to if (c == ReadState.Loading) NotRead.WAITING else (c as? ReadState.Ready)?.unread }
                    .startedAgain(shared.listener.retryAsks) { it.first == null }.map { (pool, unread) -> Triple(pool, unread, true) }
            }.collect { (pool, unread, open) -> if (open) controller.setPool(pool, unread) }
        }
        // The catalogue a typed material is checked against and joins, and the categories to suggest (iOS: the
        // catalogue's and the job's past lines').
        viewModelScope.launch {
            controller.editor.map { it != null }.distinctUntilChanged().flatMapLatest { open ->
                if (!open) emptyFlow() else combine(catalogue.rows, lines.allLines) { c, l -> c to l }
            }.collect { (c, l) ->
                val past = (l as? ReadState.Ready)?.value.orEmpty().map { it.row }
                controller.setCatalogue(c, ((c as? ReadState.Ready)?.value.orEmpty() + past).mapNotNull { it.text("category") })
            }
        }
    }

    /** Each visit opens on the nearest day that has a line (iOS `loadMaterials(isInitial: true)`), unless the person has picked a day meanwhile. */
    private fun openOnNearestDay() {
        val lines = data.value ?: return
        if (placed) return
        placed = true
        viewModelScope.launch {
            lines.nearestDay(null)?.let { if (weekOffset.value == 0 && dayIndex.value == null) show(it) }
        }
    }

    /** iOS `MaterialsView`: `selectedDate` and `currentWeek` are the view's own, today, then the nearest day with a line; its sheets too. */
    override fun startAgain() {
        weekOffset.value = 0
        dayIndex.value = null
        selectedIndex = null
        shownDay = null
        placed = false
        _controller.value?.cancel()
    }

    private fun show(place: MaterialDayPlace) {
        weekOffset.value = place.weekOffset
        dayIndex.value = place.dayIndex
    }

    /** iOS "reloadMaterials": the page goes to the day of the line just saved, and to the drafts' with "Draft ready to send". */
    fun show(dayKey: String) {
        viewModelScope.launch { data.value?.place(dayKey)?.let(::show) }
    }

    /** The predictions' pool; empty while either is still loading, null without a rulebook answer. */
    private suspend fun pool(
        shared: SessionDataViewModel,
        suggestions: MaterialSuggestions,
        catalogue: ReadState<MaterialCatalogue>,
        lines: ReadState<List<MaterialLine>>,
    ): MaterialSuggestionPool? {
        if (catalogue is ReadState.RulesUnavailable || lines is ReadState.RulesUnavailable) return null
        if (catalogue !is ReadState.Ready || lines !is ReadState.Ready) return MaterialSuggestionPool.Empty
        val units = shared.engine.materialOrderUnitDetails() ?: return null
        return suggestions.pool(catalogue.value.items, lines.value, units)
    }

    /** iOS `MaterialsWeekNavigation.applyWeekDelta`: the same weekday in the next or previous week. */
    fun moveWeek(by: Int) {
        dayIndex.value = selectedIndex
        weekOffset.value += by
    }

    fun select(index: Int) {
        dayIndex.value = index
    }

    /**
     * Pull to refresh's own step (iOS `MaterialsView` `.refreshable { await loadMaterials(isInitial: false) }`): the
     * lines are read again through the rulebook over what the kept listener holds ([JobMaterialsData.refresh]), and a
     * day with no line gives way to the nearest one that has (`materialsNearestDayWithLines`), unless the person moves.
     */
    fun refresh() {
        val lines = data.value ?: return
        lines.refresh()
        val at = weekOffset.value to dayIndex.value
        viewModelScope.launch {
            lines.nearestDay(shownDay)?.let { if (at == weekOffset.value to dayIndex.value) show(it) }
        }
    }

    private fun present(state: ReadState<JobMaterials>): PageState<JobMaterialsUi> = when (state) {
        ReadState.Loading -> PageState.Loading
        ReadState.RulesUnavailable -> PageState.RulesUnavailable
        is ReadState.Ready -> {
            val m = state.value
            selectedIndex = m.weekDays.indexOf(m.selectedDay).takeIf { it >= 0 }
            shownDay = m.selectedDay
            val now = System.currentTimeMillis()
            PageState.Ready(
                JobMaterialsUi(
                    weekTitle = MaterialsFormat.weekRange(m.weekDays),
                    weekCount = m.weekCount,
                    days = m.weekDays.map { key ->
                        MaterialsDayChip(key, MaterialsFormat.weekday(key), MaterialsFormat.dayNumber(key), key == m.selectedDay, key in m.daysWithLines)
                    },
                    selectedDayMonth = MaterialsFormat.dayMonth(m.selectedDay),
                    selectedMedium = MaterialsFormat.medium(m.selectedDay),
                    lines = m.dayLines.map { line(it, m.statusLabels, now) },
                    canViewHistory = m.canViewHistory,
                    operativeMode = m.operativeMode,
                    noDateLines = m.noDateLines.map { line(it, m.statusLabels, now) },
                    noDateText = m.noDateText,
                    draftDay = m.draftDay,
                    draftLineIds = m.draftLineIds,
                    cutOff = m.cutOff,
                ),
                offline = state.failedSources > 0,
                unread = state.unread,
            )
        }
    }

    private fun line(line: MaterialLine, statusLabels: Map<String, String>, now: Long): MaterialLineUi {
        val row = line.row
        fun t(name: String) = row.text(name)?.trim().orEmpty()
        val sentMs = MaterialsFormat.number(row, "lastSentAtMs")?.toLong()
        val sentDay = line.sentDayKey
        val daysAgo = line.sentDaysAgo
        return MaterialLineUi(
            id = t("id"),
            name = t("material"),
            brand = t("brand"),
            code = t("productCode"),
            size = line.texts.size.trim(),
            category = t("category"),
            hasLink = t("websiteURL").isNotEmpty(),
            fromCatalogue = t("catalogueItemId").isNotEmpty(),
            quantity = t("quantityText"),
            status = t("status"),
            statusLabel = statusLabels[t("status")].orEmpty(),
            who = t("editedBy").ifEmpty { t("addedBy") },
            sent = if (sentMs != null && sentDay != null && daysAgo != null) MaterialsFormat.sentAgo(sentMs, now, sentDay, daysAgo) else null,
            mayManage = line.mayManage,
            opened = materialLineOpened(row),
        )
    }
}

// MARK: - A job's quote & order history

data class RecipientUi(val name: String, val email: String, val firm: String?)

data class SendLineUi(val name: String, val text: String)

data class MaterialSendUi(
    val id: String,
    val isQuote: Boolean,
    val sentAt: String,
    val itemCount: Int,
    val sentBy: String,
    val recipients: List<RecipientUi>,
    val lines: List<SendLineUi>,
    /** An order's delivery ("Monday 14 December at 08:00"), '' for none. */
    val delivery: String = "",
)

/** The history page: [allowed] false is `canViewMaterialOrderHistory` saying no (a plain "not available" message). */
data class MaterialHistoryUi(val allowed: Boolean, val sends: List<MaterialSendUi>)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobMaterialHistoryViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<Pair<JobMaterialHistoryData, String>?>(null)

    val ui: StateFlow<PageState<MaterialHistoryUi>> = data
        .flatMapLatest { pair -> pair?.first?.state?.map { materialHistoryUi(it, pair.second) } ?: flowOf(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String) {
        if (data.value != null) return
        data.value = JobMaterialHistoryData(shared.engine, shared.organization(session).viewer, shared.listener, session, jobId) to session.timeZone
    }
}

/**
 * The page of a read: `offline` with no sends when the server never answered (no signal and nothing stored, or refused), so
 * the page doesn't say that nothing was sent (iOS asks the server only: `getDocuments(source: .server)`).
 */
internal fun materialHistoryUi(state: ReadState<MaterialHistory>, zone: String): PageState<MaterialHistoryUi> = when (state) {
    ReadState.Loading -> PageState.Loading
    ReadState.RulesUnavailable -> PageState.RulesUnavailable
    is ReadState.Ready -> when (val history = state.value) {
        MaterialHistory.NotAllowed -> PageState.Ready(MaterialHistoryUi(allowed = false, sends = emptyList()))
        is MaterialHistory.Sends -> PageState.Ready(
            MaterialHistoryUi(allowed = true, sends = history.sends.map { materialSendUi(it, zone) }),
            offline = state.failedSources > 0 || state.fromCache && history.sends.isEmpty(),
        )
    }
}

private fun materialSendUi(send: MaterialSend, zone: String): MaterialSendUi {
    val r = send.record
    val lines = (r["lines"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    return MaterialSendUi(
        id = r.text("id").orEmpty(),
        // The reader's `requestType` is `quote` or `order`.
        isQuote = r.text("requestType") == "quote",
        sentAt = MaterialsFormat.number(r, "sentAtMs")?.let { MaterialsFormat.moment(it, zone) }.orEmpty(),
        itemCount = lines.size,
        sentBy = r.text("sentBy").orEmpty(),
        recipients = (r["recipients"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().map {
            RecipientUi(it.text("name").orEmpty(), it.text("email").orEmpty(), it.text("wholesalerName")?.takeIf(String::isNotBlank))
        },
        lines = lines.zip(send.lineTexts) { line, text -> SendLineUi(line.text("name").orEmpty(), text) },
        delivery = send.delivery,
    )
}

// MARK: - Material catalogue

data class CatalogueRowUi(
    val id: String,
    val name: String,
    /** `materialBrandText` ("N/A" when none). */
    val brand: String,
    val code: String?,
    val unitLabel: String,
    /** `materialContentText` ("50m"), empty when nothing is in one. */
    val content: String,
    /** `materialSizeText`. */
    val size: String,
    val category: String,
    val added: String?,
    val addedBy: String,
    /** The item's fields for the editor sheet (Edit), as iOS fills it. */
    val input: CatalogueItemInput = CatalogueItemInput(),
)

data class CatalogueGroupUi(val category: String, val rows: List<CatalogueRowUi>)

data class CatalogueUi(
    val total: Int,
    val groups: List<CatalogueGroupUi>,
    val matches: List<CatalogueRowUi>?,
    /** The header's figures, of the whole catalogue. [Answered] with null: the rules had no answer for them. */
    val counts: Answered<MaterialCatalogueCounts>? = null,
)

internal fun catalogueRow(item: CatalogueItem): CatalogueRowUi = CatalogueRowUi(
    id = item.row.text("id").orEmpty(),
    name = item.row.text("name").orEmpty(),
    brand = item.texts.brand,
    code = item.row.text("productCode")?.takeIf(String::isNotBlank),
    unitLabel = item.unitLabel,
    content = item.texts.content,
    size = item.texts.size.trim(),
    category = item.row.text("category").orEmpty(),
    added = item.addedDayKey?.let(MaterialsFormat::medium),
    addedBy = item.row.text("createdByName").orEmpty(),
    input = catalogueItemInput(item.row),
)

/** Whether the catalogue offers Add item, Upload / Download, Edit and Remove (`canManageMaterialCatalogue`). */
sealed interface CatalogueManage {
    data object Loading : CatalogueManage
    /** No rulebook answer: "Couldn't load the rules — try again" where the buttons would be, with Try again. */
    data object RulesUnavailable : CatalogueManage
    /** Not an admin (or in operative mode): the catalogue is read only, as before. */
    data object ReadOnly : CatalogueManage
    /** An admin. [blocked]: offline, the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`; the writing buttons are greyed out. */
    data class Allowed(val blocked: String?) : CatalogueManage
}

/** [CatalogueManage] for the signed-in person, asked again when the connection changes or [retries] ticks. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun catalogueManage(editing: CatalogueEditing, session: Session, retries: Flow<Int>): Flow<CatalogueManage> =
    combine(editing.connection, retries) { online, _ -> online }.mapLatest {
        when (editing.mayManage(session)) {
            null -> CatalogueManage.RulesUnavailable
            false -> CatalogueManage.ReadOnly
            true -> when (val blocked = editing.blocked()) {
                null -> CatalogueManage.Allowed(null)
                is CatalogueSave.OnlineOnly -> CatalogueManage.Allowed(blocked.message)
                else -> CatalogueManage.RulesUnavailable
            }
        }
    }

/** While the editor sheet is open, it is given the catalogue each time it changes. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun ViewModel.catalogueFor(controller: CatalogueEditorController, catalogue: MaterialCatalogueData) {
    viewModelScope.launch {
        controller.editor.map { it != null }.distinctUntilChanged()
            .flatMapLatest { open -> if (open) catalogue.rows else emptyFlow() }
            .collect(controller::setCatalogue)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MaterialCatalogueViewModel @Inject constructor(private val editing: MaterialCatalogueEditor) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<MaterialCatalogueData?>(null)
    val query = MutableStateFlow("")
    private val session = MutableStateFlow<Session?>(null)
    private val retries = MutableStateFlow(0)

    private val _controller = MutableStateFlow<CatalogueEditorController?>(null)
    /** The editor sheet (Add item), once the page is open. */
    val controller: StateFlow<CatalogueEditorController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.unread ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }

    val manage: StateFlow<CatalogueManage> = session
        .flatMapLatest { s -> s?.let { catalogueManage(editing, it, retries) } ?: flowOf(CatalogueManage.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogueManage.Loading)

    /** Whether the catalogue as the server holds it is here: until then "Add item" stays off (nothing to check a new one against). */
    val loaded: StateFlow<Boolean> = data
        .flatMapLatest { d -> d?.rows?.map { it.fromServer() != null } ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val ui: StateFlow<PageState<CatalogueUi>> = combine(data, query) { d, q -> d to q }
        .flatMapLatest { (d, q) -> d?.state(q) ?: flowOf(ReadState.Loading) }
        .map { state ->
            when (state) {
                ReadState.Loading -> PageState.Loading
                ReadState.RulesUnavailable -> PageState.RulesUnavailable
                is ReadState.Ready -> PageState.Ready(
                    CatalogueUi(
                        total = state.value.items.size,
                        groups = state.value.groups.map { g -> CatalogueGroupUi(g.category, g.items.map(::catalogueRow)) },
                        matches = state.value.matches?.map(::catalogueRow),
                        counts = state.value.counts,
                    ),
                    offline = state.failedSources > 0,
                    unread = state.unread,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** iOS `MaterialCatalogueRootView`: `searchText` and "Add item" are the view's own. */
    override fun startAgain() {
        query.value = ""
        _controller.value?.cancel()
    }

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val catalogue = MaterialCatalogueData(shared.engine, shared.listener, session, viewModelScope, withCounts = true)
        data.value = catalogue
        _controller.value = CatalogueEditorController(shared.engine, editing, viewModelScope, session).also { catalogueFor(it, catalogue) }
        this.session.value = session
    }

    fun search(text: String) {
        query.value = text
    }

    /** Try again on the buttons' "Couldn't load the rules — try again". */
    fun retryManage() {
        retries.value += 1
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CatalogueItemViewModel @Inject constructor(private val editing: MaterialCatalogueEditor) : ViewModel(), SaysWhatFailed {
    private val data = MutableStateFlow<Pair<MaterialCatalogueData, String>?>(null)
    private val session = MutableStateFlow<Session?>(null)
    private val retries = MutableStateFlow(0)

    private val _controller = MutableStateFlow<CatalogueEditorController?>(null)
    /** Edit and Remove, once the page is open. */
    val controller: StateFlow<CatalogueEditorController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.unread ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }

    val manage: StateFlow<CatalogueManage> = session
        .flatMapLatest { s -> s?.let { catalogueManage(editing, it, retries) } ?: flowOf(CatalogueManage.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogueManage.Loading)

    /** Ready with null: the item is not (or no longer) in the catalogue. */
    val ui: StateFlow<PageState<CatalogueRowUi?>> = data
        .flatMapLatest { pair -> pair?.let { (d, id) -> d.item(id) } ?: flowOf(ReadState.Loading) }
        .map { state ->
            when (state) {
                ReadState.Loading -> PageState.Loading
                ReadState.RulesUnavailable -> PageState.RulesUnavailable
                is ReadState.Ready -> PageState.Ready(state.value?.let(::catalogueRow), offline = state.failedSources > 0, missing = state.missing)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, id: String) {
        if (data.value != null) return
        val catalogue = MaterialCatalogueData(shared.engine, shared.listener, session, viewModelScope)
        data.value = catalogue to id
        _controller.value = CatalogueEditorController(shared.engine, editing, viewModelScope, session, record = id).also { catalogueFor(it, catalogue) }
        this.session.value = session
    }

    fun retryManage() {
        retries.value += 1
    }
}

/**
 * The "Catalogue CSV" page (iOS `MaterialCatalogueBulkImportView`): download, and saving an upload (Update or Replace)
 * through the app's [CatalogueUploadRunner], admins only and online only ([manage]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CatalogueCsvViewModel @Inject constructor(
    private val csv: MaterialCatalogueCsv,
    private val editing: MaterialCatalogueEditor,
    runner: CatalogueUploadRunner,
    @ApplicationContext private val app: Context,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<MaterialCatalogueData?>(null)
    private val session = MutableStateFlow<Session?>(null)
    private val retries = MutableStateFlow(0)

    /** The catalogue as read now (`parseMaterialCatalogueDocument` rows); null while loading or without rules. For the download only. */
    val catalogue: StateFlow<List<JsonObject>?> = data
        .flatMapLatest { d -> d?.state("") ?: flowOf(ReadState.Loading) }
        .map { state -> (state as? ReadState.Ready)?.value?.items?.map { it.row } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Whether Upload and Replace may be used now (`canManageMaterialCatalogue`, online only), as the catalogue's buttons. */
    val manage: StateFlow<CatalogueManage> = session
        .flatMapLatest { s -> s?.let { catalogueManage(editing, it, retries) } ?: flowOf(CatalogueManage.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogueManage.Loading)

    /** The limit line under each upload (`MATERIAL_CATALOGUE_CSV_LIMIT_TEXT`), asked again with [retryManage]. */
    val limit: StateFlow<CsvLimit> = retries
        .mapLatest { csv.limitText()?.let { CsvLimit.Text(it) } ?: CsvLimit.RulesUnavailable }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CsvLimit.Loading)

    /** The page's state, once it is open. */
    val controller = CatalogueCsvController(
        csv, viewModelScope, Dispatchers.IO, CatalogueFiles(app), runner, session = { session.value }, items = { catalogue.value },
    )

    /** An upload of theirs that stopped, said over the app when that comes, or was not read, once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?>
        get() = outcomeFor(session, controller.upload).map { outcome -> outcome?.lateReason(app.getString(R.string.catalogue_csv_title)) { id, args -> app.getString(id, *args) } }

    override val unread: Flow<LateReason?> get() = failed

    override fun failedTold() = controller.closeResult()

    /** [CatalogueUploadRunner] has it until it is told. */
    override val keptByTheApp get() = true

    /** iOS `MaterialCatalogueBulkImportView`: a question left open goes with the page. An upload runs in the app and goes on. */
    override fun startAgain() = controller.dropQuestion()

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = MaterialCatalogueData(shared.engine, shared.listener, session, viewModelScope)
        this.session.value = session
    }

    /** Try again on the upload buttons' (or their limit line's) "Couldn't load the rules — try again". */
    fun retryManage() {
        retries.value += 1
    }
}

// MARK: - Wholesalers

data class ContactUi(val id: String, val name: String, val email: String, val primary: Boolean)

data class WholesalerUi(
    val id: String,
    val name: String,
    val trade: String?,
    val address: String?,
    val accountNumber: String?,
    val contacts: List<ContactUi>,
    /** `parseWholesalerDocument`'s row as it came, so the editor starts from the reader's values, not these display ones. */
    val row: JsonObject? = null,
    /** `wholesalerCity` of the address, '' for none. */
    val city: String = "",
)

/** The Wholesalers page's header counts: every wholesaler, whatever is searched for. */
data class WholesalerTotals(val wholesalers: Int, val contacts: Int)

internal fun wholesaler(shown: WholesalerShown): WholesalerUi = wholesaler(shown.row).copy(
    // `tidyUkPostcodesInText`: the address as the iPhone shows it.
    address = shown.place.address.trim().takeIf(String::isNotEmpty),
    city = shown.place.city.trim(),
)

internal fun wholesaler(row: JsonObject): WholesalerUi = WholesalerUi(
    row = row,
    id = row.text("id").orEmpty(),
    name = row.text("name").orEmpty(),
    trade = row.text("trade")?.trim()?.takeIf(String::isNotEmpty),
    address = row.text("address")?.trim()?.takeIf(String::isNotEmpty),
    accountNumber = row.text("accountNumber")?.trim()?.takeIf(String::isNotEmpty),
    contacts = (row["contacts"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().map { c ->
        ContactUi(c.text("id").orEmpty(), c.text("name").orEmpty(), c.text("email")?.trim().orEmpty(), (c["isPrimary"] as? JsonPrimitive)?.content == "true")
    },
)

/** Whether the wholesaler pages offer "+", Add wholesaler, Edit and Delete (`canManageWholesalers`, 1.128.0, P256). */
sealed interface WholesalerManage {
    data object Loading : WholesalerManage
    /** No rulebook answer: "Couldn't load the rules — try again" where the buttons would be, with Try again. */
    data object RulesUnavailable : WholesalerManage
    /** Not an admin or a manager (or in operative mode): the pages are read only, as before. */
    data object ReadOnly : WholesalerManage
    data object Allowed : WholesalerManage
}

/** [WholesalerManage] for the signed-in person, asked again when [retries] ticks. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun wholesalerManage(editing: WholesalerEditing, session: Session, retries: Flow<Int>): Flow<WholesalerManage> =
    retries.mapLatest {
        when (editing.mayManage(session)) {
            null -> WholesalerManage.RulesUnavailable
            false -> WholesalerManage.ReadOnly
            true -> WholesalerManage.Allowed
        }
    }

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WholesalersViewModel @Inject constructor(private val editing: WholesalerEditor) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<WholesalersData?>(null)
    private val session = MutableStateFlow<Session?>(null)
    private val retries = MutableStateFlow(0)

    private val _controller = MutableStateFlow<WholesalerEditorController?>(null)
    /** "+" (Add Wholesaler), once the page is open. */
    val controller: StateFlow<WholesalerEditorController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.dismissAlert()
    }

    val manage: StateFlow<WholesalerManage> = session
        .flatMapLatest { s -> s?.let { wholesalerManage(editing, it, retries) } ?: flowOf(WholesalerManage.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WholesalerManage.Loading)

    /** Try again on the buttons' "Couldn't load the rules — try again". */
    fun retryManage() {
        retries.value += 1
    }

    private val _locked = MutableStateFlow(false)
    /**
     * The rulebook keeps this page from the person ([CataloguePage.Wholesalers]), as the menu and Home do: it closes. An old
     * notice of a material order leads here (known issue #1351). No answer leaves it open: anybody in the company may read it.
     */
    val locked: StateFlow<Boolean> = _locked

    val query = MutableStateFlow("")

    fun search(text: String) {
        query.value = text
    }

    private val listed: StateFlow<ReadState<WholesalerListed>> = combine(data, query) { d, q -> d to q }
        .flatMapLatest { (d, q) -> d?.search(q) ?: flowOf(ReadState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    /** The header's counts, null until the list is read. */
    val totals: StateFlow<WholesalerTotals?> = listed
        .map { state -> (state as? ReadState.Ready)?.takeIf { it.unread == null }?.value?.all?.map { wholesaler(it) }?.let { all -> WholesalerTotals(all.size, all.sumOf { it.contacts.size }) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The wholesalers that match the search. */
    val ui: StateFlow<PageState<List<WholesalerUi>>> = listed
        .map { state ->
            when (state) {
                ReadState.Loading -> PageState.Loading
                ReadState.RulesUnavailable -> PageState.RulesUnavailable
                is ReadState.Ready -> PageState.Ready(state.value.matches.map { wholesaler(it) }, offline = state.failedSources > 0, unread = state.unread)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** iOS `WholesalersListContent`: `searchText` and "Add Wholesaler" are the view's own. */
    override fun startAgain() {
        search("")
        _controller.value?.cancel()
    }

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = WholesalersData(shared.engine, shared.listener, session, viewModelScope)
        _controller.value = WholesalerEditorController(editing, viewModelScope, session)
        this.session.value = session
        viewModelScope.launch { _locked.value = mayOpen(shared.engine, shared.listener, session, CataloguePage.Wholesalers) == false }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WholesalerViewModel @Inject constructor(private val editing: WholesalerEditor) : ViewModel(), SaysWhatFailed {
    private val data = MutableStateFlow<Pair<WholesalersData, String>?>(null)
    private val session = MutableStateFlow<Session?>(null)
    private val retries = MutableStateFlow(0)

    private val _controller = MutableStateFlow<WholesalerEditorController?>(null)
    /** Edit and Delete Wholesaler, once the page is open. */
    val controller: StateFlow<WholesalerEditorController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.dismissAlert()
    }

    val manage: StateFlow<WholesalerManage> = session
        .flatMapLatest { s -> s?.let { wholesalerManage(editing, it, retries) } ?: flowOf(WholesalerManage.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WholesalerManage.Loading)

    fun retryManage() {
        retries.value += 1
    }

    /** Ready with null: the wholesaler is not (or no longer) stored. */
    val ui: StateFlow<PageState<WholesalerUi?>> = data
        .flatMapLatest { pair -> pair?.let { (d, id) -> d.shown(id) } ?: flowOf(ReadState.Loading) }
        .map { state ->
            when (state) {
                ReadState.Loading -> PageState.Loading
                ReadState.RulesUnavailable -> PageState.RulesUnavailable
                is ReadState.Ready -> PageState.Ready(state.value?.let { wholesaler(it) }, offline = state.failedSources > 0, missing = state.missing)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    private val sends = MutableStateFlow<WholesalerActivityData?>(null)

    /** Total orders, Last order, Recent activity and whether there is a history (`wholesalerActivity`). */
    val activity: StateFlow<WholesalerActivityUi> = combine(sends, session) { d, s -> d to s }
        .flatMapLatest { (d, s) ->
            if (d == null || s == null) flowOf(WholesalerActivityUi.Loading)
            else d.state.map { wholesalerActivityUi(it, s.timeZone, System.currentTimeMillis()) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WholesalerActivityUi.Loading)

    /** "Try again" where the figures would be. */
    fun retryActivity() {
        sends.value?.retry()
    }

    private val filter = MutableStateFlow(WholesalerHistoryFilter())

    /** The quote and order history through its filters; read only while the page shows it. */
    val history: StateFlow<WholesalerHistoryUi> = combine(sends, session, filter) { d, s, f -> Triple(d, s, f) }
        .flatMapLatest { (d, s, f) ->
            if (d == null || s == null) flowOf(WholesalerHistoryUi(f, PageState.Loading))
            else d.history(f).map { state ->
                WholesalerHistoryUi(
                    f,
                    when (state) {
                        ReadState.Loading -> PageState.Loading
                        ReadState.RulesUnavailable -> PageState.RulesUnavailable
                        is ReadState.Ready -> PageState.Ready(
                            state.value.map { wholesalerSend(it, s.timeZone, System.currentTimeMillis()) }, offline = state.failedSources > 0, unread = state.unread,
                        )
                    },
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WholesalerHistoryUi(WholesalerHistoryFilter(), PageState.Loading))

    fun filterHistory(filter: WholesalerHistoryFilter) {
        this.filter.value = filter
    }

    private val _today = MutableStateFlow<String?>(null)
    /** The organisation's today, the day "Filter by materials day" starts on. */
    val today: StateFlow<String?> = _today

    /** The history opens afresh each time, as iOS's sheet does. */
    fun openHistory() {
        filter.value = WholesalerHistoryFilter()
        val calendar = calendar ?: return
        viewModelScope.launch { _today.value = calendar.today() }
    }

    private var calendar: OrganizationCalendar? = null

    fun open(session: Session, shared: SessionDataViewModel, id: String) {
        if (data.value != null) return
        val wholesalers = WholesalersData(shared.engine, shared.listener, session, viewModelScope)
        data.value = wholesalers to id
        val org = shared.organization(session)
        sends.value = WholesalerActivityData(shared.engine, org.viewer, org.jobs, org.users, shared.listener, session, wholesalers.wholesaler(id), viewModelScope)
        calendar = OrganizationCalendar(shared.engine, session.timeZone)
        _controller.value = WholesalerEditorController(editing, viewModelScope, session, record = id)
        this.session.value = session
    }
}
