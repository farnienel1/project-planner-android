package us.projectplanner.android.ui.works

import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.projectplanner.android.data.MyWorksPicker
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorksListData
import us.projectplanner.android.data.WorksListState
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.myWorksPicksAfterToggle
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.WorksCard
import us.projectplanner.android.rulebook.WorksListUnmatchedWords
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.worksListSearch
import us.projectplanner.android.ui.jobedit.JobEditFlags
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** What a Projects or Small works list shows. */
sealed interface WorksUi {
    data object Loading : WorksUi
    data object RulesUnavailable : WorksUi
    data class Ready(
        /** The tab shown: `mine`, `all`, `active`, `upcoming` or `completed`. */
        val tab: String,
        val hasMine: Boolean,
        val myTabLabel: String,
        val myEmptyTitle: String,
        /** `myWorksEmptyActionLabel`: the empty My list's "Choose projects" button; blank shows none. */
        val myEmptyAction: String = "",
        /** My list's length; null while the saved list is not known yet. */
        val mineCount: Int?,
        val counts: Map<String, Int>,
        /** The tab's jobs the search keeps (`worksListSearch`); null for `mine` while the saved list is not known yet. */
        val rows: List<WorkRow>?,
        /** The search text, as typed. */
        val query: String,
        /** The tab has jobs before the search (an empty [rows] then reads "No projects match your search."). */
        val tabHasJobs: Boolean,
        val showClient: Boolean,
        val offline: Boolean,
        /** The jobs were not read ([NotRead]): the page never says there are none, and its counts are dashes. */
        val unread: NotRead? = null,
        /** What the last ⚙ My list save said, shown under the chips; null for nothing. */
        val pickerNote: PickerNote? = null,
        /** `canCreateJob`: the header's "+" opens Create project / Create small works (A40). */
        val canCreate: Boolean = false,
        /**
         * "Jobs couldn’t be matched to you" (`worksListUnmatchedOperative`, 1.137.0 P330): its words when the rulebook
         * says this operative is not matched to an `operatives` row while jobs of the kind exist; null otherwise.
         */
        val unmatched: WorksListUnmatchedWords? = null,
    ) : WorksUi

    /**
     * The list while a Retry or a pull is [asking] again: one that failed to load and holds no job is loading once more, not
     * "Couldn’t load projects" (iOS `showsBlockingLoader`: `isLoading` with no jobs, and `loadData()` clears the error).
     */
    fun whileAsking(asking: Boolean): WorksUi =
        if (asking && this is Ready && offline && (counts["all"] ?: 0) == 0) Loading else this
}

/**
 * One job card, copied from the rulebook's reader row (`parseJobDocument`) and its [WorksCard] (`jobWorkStatus`,
 * `worksCardProgress`, `worksCardDeadline`, `jobTypeDisplay`, `jobManagerDisplayName`). Display only.
 * [dates] writes the job's organisation day keys as the iPhone does ("1 Dec 2026 – 20 Dec 2026"): no zone, no maths.
 */
data class WorkRow(
    val id: String,
    val jobNumber: String,
    /** `jobTypeDisplay`'s label, in capitals as the iPhone styles it; blank shows no chip. */
    val type: String,
    /** `jobTypeDisplay`'s swatch: `proj`, `blue`, `teal`, `amber`, `violet`, `sw` or `slate`. */
    val swatch: String,
    val siteName: String,
    val client: String?,
    val address: String?,
    /** `jobManagerDisplayName`; null hides the row. */
    val manager: String?,
    val dates: String?,
    /** `active`, `upcoming`, `completed` or `inactive`. */
    val status: String,
    /** `worksCardProgress`, 0–100. */
    val progress: Int,
    /** `worksCardDeadline`'s label (null shows no chip) and tone (`ok`, `soon`, `over`, `done`). */
    val deadline: String?,
    val deadlineTone: String,
) {
    companion object {
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        private fun day(key: String?): String? = key?.takeIf { it.isNotBlank() }?.let {
            runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull()
        }

        /** [address]: the job's `siteAddress` as shown (`tidyUkPostcodesInText`, iOS `displaySiteAddress`); null hides the row. */
        fun from(job: JsonObject, card: WorksCard, address: String?): WorkRow {
            val start = day(job.text("startDayKey"))
            val end = day(job.text("endDayKey"))
            return WorkRow(
                id = job.text("id").orEmpty(),
                jobNumber = job.text("jobNumber").orEmpty(),
                // The rulebook's label; capitals are the iPhone card's styling only.
                type = card.typeLabel.uppercase(Locale.UK),
                swatch = card.typeSwatch,
                siteName = job.text("siteName").orEmpty(),
                client = (job["client"] as? JsonObject)?.text("name")?.takeIf { it.isNotBlank() },
                address = address,
                manager = card.manager.takeIf { it.isNotEmpty() },
                dates = if (start != null && end != null) "$start – $end" else start ?: end,
                status = card.status,
                progress = card.progress,
                deadline = card.deadlineLabel.takeIf { it.isNotEmpty() },
                deadlineTone = card.deadlineTone,
            )
        }
    }
}

/**
 * A Projects (`projects`) or Small works (`smallWorks`) list for the session. Which jobs, which tab, the counts, each
 * job's card, the My list and what the search keeps (`worksListSearch`) are the rulebook's ([WorksListData]); the tab
 * picked and the search text are the person's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorksListViewModel @Inject constructor(
    private val writer: OwnAccountWriter,
    private val gate: OfflineGate,
    private val connectivity: Connectivity,
    private val sync: OfflineSyncControl,
) : ViewModel() {
    private val data = MutableStateFlow<Pair<RulebookEngine, Flow<WorksListState>>?>(null)
    /** The tab the person picked; null = the rulebook's default (`defaultWorksListTab`). */
    private val picked = MutableStateFlow<String?>(null)
    private val query = MutableStateFlow("")
    private val note = MutableStateFlow<PickerNote?>(null)
    private var session: Session? = null
    private var kind: String = ""

    val ui: StateFlow<WorksUi> = data
        .flatMapLatest { opened ->
            if (opened == null) flowOf(WorksUi.Loading)
            else combine(opened.second, picked, query, note) { state, tab, text, said -> Shown(state, tab, text, said) }
                .mapLatest { shown -> present(opened.first, shown.state, shown.tab, shown.text, shown.note) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorksUi.Loading)

    private data class Shown(val state: WorksListState, val tab: String?, val text: String, val note: PickerNote?)

    private val sheetState = MutableStateFlow<PickerSheet?>(null)

    /** The ⚙ My list picker while open (A38); null when closed. */
    val sheet: StateFlow<PickerSheet?> = sheetState.asStateFlow()

    /** The saved list's latest picker inputs (`myWorksPickerRows`, `myWorksIds`); null while not known. */
    private var latestPicker: MyWorksPicker? = null
    private var blocked: String? = null
    private var shownJob: Job? = null
    private val pickLock = Mutex()
    /** The note on the list is a queued save's Pending sync (cleared once the queue has sent it). */
    private var noteIsQueued = false
    /** Bumped by each ⚙ Save: an older save's outcome is not shown over a newer one's (iOS `saveGeneration`). */
    private var saveGeneration = 0

    fun open(session: Session, shared: SessionDataViewModel, kind: String) {
        if (data.value != null) return
        val opened = WorksListData(
            shared.engine, shared.organization(session), shared.listener, session, kind, viewModelScope,
            queuedPicks = writer.queuedMyWorksPicks(session),
        )
        open(session, shared.engine, opened.list, kind, asked = shared.listener.retryAsks)
    }

    /** [open] on a [list] already made (tests give their own). */
    internal fun open(session: Session, engine: RulebookEngine, list: Flow<WorksListState>, kind: String, asked: Flow<Unit>? = null) {
        if (data.value != null) return
        this.session = session
        this.kind = kind
        data.value = engine to list
        viewModelScope.launch {
            list.collect { state -> pickerChanged(engine, (state as? WorksListState.Ready)?.picker) }
        }
        // Try again on the ⚙ sheet's list: a tick without an answer and its rows are asked for again, the other ticks as they are.
        if (asked != null) viewModelScope.launch {
            asked.collect { sheetState.value?.let { if (it.ready && it.shown == null) refreshShown(engine) } }
        }
        viewModelScope.launch {
            // Whether Save works offline is the rulebook's `offlineAvailability("works.my_list")` (allowed offline from
            // 1.124.0, P59); the save then queues it ([OwnAccountWriter.saveMyWorksPicks]).
            connectivity.isOnline.collect { online ->
                blocked = when (val g = gate.gate(OwnAccountWriter.MY_LIST_ACTION, online)) {
                    ActionGate.Enabled -> null
                    is ActionGate.Disabled -> g.message
                    ActionGate.RulesUnavailable -> if (online) null else engine.offlineOnlineOnlyMessage()
                }
                sheetState.update { it?.copy(blocked = blocked) }
            }
        }
        viewModelScope.launch {
            // A queued My list the server refused when it was sent: iOS's red "Your list was not saved." under the list
            // (`MyWorksPicksModel.show(.refused)`, `ProjectsView.myListSaveNote`), not the general refusal alert.
            sync.refused.collect { refused ->
                val mine = writer.refusedMyList(refused, session, kind)
                if (mine.isEmpty()) return@collect
                noteIsQueued = false
                note.value = PickerNote.ReplayRefused(mine.last().message)
                sync.acknowledge(mine.map { it.entry.id }.toSet())
            }
        }
        viewModelScope.launch {
            // A save queued offline shows Pending sync until the phone's queue has sent it (or the sync list dropped
            // it), as iOS clears its note when the save settles (`MyWorksPicksModel.show`).
            writer.queuedMyWorksPicks(session).collect { queued ->
                if (queued == null && noteIsQueued) {
                    noteIsQueued = false
                    note.update { if (it is PickerNote.PendingSync) null else it }
                }
            }
        }
    }

    /** The ⚙ next to My list: opens the picker on the rows as they are now (a snapshot, as iOS takes them). */
    fun openPicker() {
        val engine = data.value?.first ?: return
        note.value = null
        noteIsQueued = false
        val start = PickerSheet(kind = kind, opened = ++openings, blocked = blocked)
        sheetState.value = latestPicker?.let { start.startedFrom(it) } ?: start
        refreshShown(engine)
    }

    /** How often the ⚙ sheet was opened ([PickerSheet.opened]). */
    private var openings = 0

    /** Changes the sheet that was [opened], never one opened since. */
    private fun changeSheet(opened: Int, change: (PickerSheet) -> PickerSheet) =
        sheetState.update { if (it != null && it.opened == opened) change(it) else it }

    fun closePicker() {
        shownJob?.cancel()
        sheetState.value = null
    }

    /** The last tick made: [pickLock] serves them in turn, so once it has ended every tick before it has too. */
    private var lastTick: Job? = null

    /** A tick: the rulebook's `myWorksPicksAfterToggle` gives the new list; the tick is kept to replay later. None once Save was tapped. */
    fun togglePick(jobId: String, picked: Boolean) {
        val engine = data.value?.first ?: return
        val sheet = sheetState.value ?: return
        if (!sheet.ready || sheet.saving) return
        lastTick = viewModelScope.launch {
            // Answered together with one before it that had no answer: the rows come back.
            if (answerTicks(engine, sheet.opened, jobId to picked) && sheetState.value?.shown == null) refreshShown(engine)
        }
    }

    /**
     * Asks the rulebook for the list after each tick it gave no answer to yet, then after [tick]: one at a time, each on the
     * list the one before gave (and never during a replay). False: no answer again, or the sheet that was [opened] has closed.
     * The sheet says so and keeps the ticks ([PickerSheet.waiting]); Save and Try again ask for them once more (known issue #1870).
     */
    private suspend fun answerTicks(engine: RulebookEngine, opened: Int, tick: Pair<String, Boolean>? = null): Boolean = pickLock.withLock {
        fun sheet() = sheetState.value?.takeIf { it.opened == opened }
        val ticks = (sheet() ?: return@withLock false).waiting + listOfNotNull(tick)
        for ((n, asked) in ticks.withIndex()) {
            val ids = sheet()?.ids ?: return@withLock false
            val next = engine.myWorksPicksAfterToggle(ids, asked.first, asked.second)
            if (next == null) {
                changeSheet(opened) { it.copy(shown = null, waiting = ticks.drop(n)) }
                return@withLock false
            }
            changeSheet(opened) { it.copy(ids = next, toggles = it.toggles + asked, waiting = ticks.drop(n + 1)) }
        }
        true
    }

    fun pickerChip(tab: String) {
        val engine = data.value?.first ?: return
        sheetState.update { it?.copy(chip = tab) }
        refreshShown(engine)
    }

    fun pickerSearch(text: String) {
        val engine = data.value?.first ?: return
        sheetState.update { it?.copy(search = text) }
        refreshShown(engine)
    }

    /**
     * iOS `MyWorksPickerSheet.save`: hands the list to [OwnAccountWriter.saveMyWorksPicks] (`myWorksPicksWriteFields`,
     * set-merge on `myWorksPicksPath`). The sheet closes as soon as Firestore or the phone's queue holds the list, and
     * the outcome shows on the list. When nothing could be handed over the sheet stays open with the ticks kept and says
     * why in red (iOS `errorMessage`), with the refused haptic.
     */
    fun savePicker() {
        val s = session ?: return
        val engine = data.value?.first ?: return
        val open = sheetState.value ?: return
        if (!open.ready || open.blocked != null || open.saving) return
        sheetState.update { it?.copy(saving = true, error = null) }
        viewModelScope.launch {
            // A tick the rulebook has not answered yet is part of the list that is saved. Cancelled meanwhile, nothing is.
            lastTick?.join()
            // Nor is anything saved without a tick the rulebook gives no answer to: the sheet stays and says so. Asked also with
            // none waiting: ticks being laid over a list saved elsewhere come first ([pickerChanged]).
            if (!answerTicks(engine, open.opened)) {
                if (sheetState.value?.opened == open.opened) Feedback.saved(FeedbackOutcomes.own(OwnSave.RulesUnavailable))
                changeSheet(open.opened) { it.copy(saving = false) }
                return@launch
            }
            // The sheet this Save was tapped on: one opened since has its own, also when that is being saved too.
            fun stillOpen() = sheetState.value?.takeIf { it.saving && it.opened == open.opened }
            val picked = stillOpen() ?: return@launch
            var generation: Int? = null
            // Online behind a queued My list, this waits for the queue to send it, as iOS waits for Firestore's answer
            // ([OwnAccountWriter.saveMyWorksPicks]); the haptic plays once, when it settles.
            val result = writer.saveMyWorksPicks(s, picked.kind, picked.ids, storedIds = latestPicker?.storedIds) {
                generation = ++saveGeneration
                if (stillOpen() != null) closePicker()
            }
            // iOS `MyWorksPickerSheet`: saved → `saved(true)`, Pending sync → `saved(true, pendingSync: true)`, refused → `saved(false)`.
            // Queued offline is iOS's Pending sync too (Firestore holds the save on the phone; `ProjectsView.myListSaveNote`).
            Feedback.saved(FeedbackOutcomes.own(result))
            if (generation == null && stillOpen() != null) {
                changeSheet(open.opened) { it.copy(saving = false, error = result) }
                // Its ticks have their answer now, so "Couldn't load the rules" goes and the rows come back.
                if (sheetState.value?.shown == null) refreshShown(engine)
                return@launch
            }
            // Only the newest save's outcome is shown (iOS `MyWorksPicksModel.start`'s `saveGeneration`).
            if (generation != null && generation != saveGeneration) return@launch
            // Left unsent by the queue: the queue's refusal is the note ([PickerNote.ReplayRefused]), never overwritten.
            if (result == OwnSave.NotSent) return@launch
            noteIsQueued = result == OwnSave.Queued
            note.value = when (result) {
                OwnSave.Saved, OwnSave.NothingToSave, OwnSave.NotSent -> null
                OwnSave.PendingSync, OwnSave.Queued -> engine.offlinePendingSyncLabel()?.let { PickerNote.PendingSync(it) }
                OwnSave.RulesUnavailable -> PickerNote.RulesUnavailable
                is OwnSave.OnlineOnly -> PickerNote.Failed(result.message)
                is OwnSave.Failed -> PickerNote.Failed(result.message)
                is OwnSave.Invalid -> PickerNote.Refused(result.code)
            }
        }
    }

    /**
     * The saved list changed (first answer from the server, or saved elsewhere). An open sheet that was waiting starts
     * now; one already started keeps its rows and replays the person's ticks on the new stored list (iOS
     * `MyWorksPickerGate.ids`), so Save never writes the pre-fill over a list saved on another device.
     */
    private suspend fun pickerChanged(engine: RulebookEngine, picker: MyWorksPicker?) = pickLock.withLock {
        val previous = latestPicker
        latestPicker = picker
        val open = sheetState.value ?: return@withLock
        if (picker == null) return@withLock
        // Opened before its jobs were read, it has no row and no tick yet: it starts once they come.
        if (!open.ready || open.unread != null) {
            sheetState.update { it?.startedFrom(picker) }
            refreshShown(engine)
            return@withLock
        }
        // Always on the sheet as it is now: a Save handed over while the rulebook answers closes it, and it stays closed.
        sheetState.update { it?.copy(counts = picker.counts, tabIds = picker.tabIds, startsFromPrefill = picker.startsFromPrefill) }
        if (previous?.storedIds == picker.storedIds) {
            refreshShown(engine)
            return@withLock
        }
        var ids: List<String>? = picker.storedIds
        for ((jobId, tick) in open.toggles) {
            ids = ids?.let { engine.myWorksPicksAfterToggle(it, jobId, tick) }
        }
        val replayed = ids
        // No answer: the ticks wait, on the list saved elsewhere, so that Save never puts the older list over it.
        changeSheet(open.opened) {
            if (replayed == null) it.copy(ids = picker.storedIds, toggles = emptyList(), waiting = open.toggles + it.waiting, shown = null)
            else it.copy(ids = replayed)
        }
        refreshShown(engine)
    }

    /** The rows the chip keeps, then `worksListSearch` (iOS `MyWorksPickerFilter.shownJobs`). */
    private fun refreshShown(engine: RulebookEngine) {
        shownJob?.cancel()
        shownJob = viewModelScope.launch {
            // No row shows while a tick waits for its answer: it would look as if nobody had made it.
            val before = sheetState.value ?: return@launch
            if (before.waiting.isNotEmpty() && !answerTicks(engine, before.opened)) return@launch
            val open = sheetState.value ?: return@launch
            val inChip = open.inChip()
            val kept = engine.worksListSearch(inChip.map { it.job }, open.search)
            val shown = kept?.let { jobs ->
                val byId = inChip.associateBy { it.id }
                jobs.mapNotNull { job -> (job["id"] as? JsonPrimitive)?.content?.let(byId::get) }
            }
            sheetState.update { it?.copy(shown = if (it.waiting.isEmpty()) shown else null) }
        }
    }

    private fun PickerSheet.startedFrom(picker: MyWorksPicker): PickerSheet = copy(
        ready = true,
        rows = picker.rows.mapNotNull(PickerRow::from),
        ids = picker.storedIds,
        toggles = emptyList(),
        waiting = emptyList(),
        startsFromPrefill = picker.startsFromPrefill,
        counts = picker.counts,
        tabIds = picker.tabIds,
        unread = picker.unread,
    )

    /** The visit of the tab and the menu picks last shown ([visited]); null before the first. */
    private var visit: Pair<Int, Int>? = null

    /**
     * The screen is on show for the tab's [visit]. A new visit (another tab was open in between) starts on the rulebook's
     * default tab, as iOS builds the screen anew each time; the same one (back from a job page) keeps the tab picked.
     * One more of [menuPicks], the list chosen again from a menu while open, goes back to the default tab too and keeps the
     * search (iOS `selectTab` clears `myListChosen` and the status only).
     * [shownQuery] is the search field's text, which the screen keeps itself.
     */
    fun visited(visit: Int, menuPicks: Int, shownQuery: String) {
        val now = visit to menuPicks
        if (this.visit != now) picked.value = null
        this.visit = now
        query.value = shownQuery
    }

    fun choose(tab: String) {
        picked.value = tab
    }

    fun search(text: String) {
        query.value = text
    }

    private suspend fun present(engine: RulebookEngine, state: WorksListState, chosen: String?, text: String, said: PickerNote?): WorksUi = when (state) {
        WorksListState.Loading -> WorksUi.Loading
        WorksListState.RulesUnavailable -> WorksUi.RulesUnavailable
        is WorksListState.Ready -> {
            val hasMine = state.hasMine
            val tab = (chosen ?: state.defaultTab).takeUnless { it == "mine" && !hasMine } ?: state.defaultTab
            val jobs: List<JsonObject>? = when (tab) {
                "mine" -> state.mine
                "all" -> state.visible
                else -> state.tabs[tab].orEmpty()
            }
            WorksUi.Ready(
                tab = tab,
                hasMine = hasMine,
                myTabLabel = state.myTabLabel,
                myEmptyTitle = state.myEmptyTitle,
                myEmptyAction = state.myEmptyAction,
                mineCount = state.mine?.size.takeIf { state.unread == null },
                counts = state.counts,
                rows = jobs?.let { all ->
                    val kept = engine.worksListSearch(all, text) ?: return WorksUi.RulesUnavailable
                    kept.map { job ->
                        val id = (job["id"] as? JsonPrimitive)?.content.orEmpty()
                        WorkRow.from(job, state.cards[id] ?: return WorksUi.RulesUnavailable, state.addresses[id])
                    }
                },
                query = text,
                tabHasJobs = !jobs.isNullOrEmpty(),
                showClient = !state.operativeMode,
                offline = state.failedSources > 0,
                unread = state.unread,
                pickerNote = said,
                canCreate = state.canCreate && JobEditFlags.ENABLED,
                unmatched = state.unmatched,
            )
        }
    }
}

/** What the last ⚙ My list save said on the list. */
sealed interface PickerNote {
    /** The rulebook's "Pending sync": Firestore or the phone's queue holds the list until the server answers. */
    data class PendingSync(val label: String) : PickerNote

    data object RulesUnavailable : PickerNote

    /** "Your list was not saved. …" (iOS `MyWorksPicksSaveOutcome.refused`) with the rulebook's reason. */
    data class Failed(val message: String) : PickerNote

    /**
     * A queued save the server refused when it was sent: iOS `MyWorksPicksModel.saveFailedMessage` "Your list was not
     * saved.", then [message] when there is one (iOS adds the error's text).
     */
    data class ReplayRefused(val message: String?) : PickerNote

    /** "Could not save your list. Try again.": the rulebook refused it with a reason code; [code] is kept for tests, never shown. */
    data class Refused(val code: String) : PickerNote
}
