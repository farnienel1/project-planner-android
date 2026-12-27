package us.projectplanner.android.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.homeQuickActionChoices
import us.projectplanner.android.rulebook.homeQuickActionHintStorageKey
import us.projectplanner.android.rulebook.homeQuickActionLayout
import us.projectplanner.android.rulebook.homeQuickActionOptions
import us.projectplanner.android.rulebook.homeQuickActionOrderStorageKey
import us.projectplanner.android.rulebook.homeQuickActionRemovable
import us.projectplanner.android.rulebook.homeQuickActionTitles
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin
import javax.inject.Inject

/** One quick-action tile as Home draws it: the stored id and the rulebook's words (`HOME_QUICK_ACTION_TILES`). */
data class HomeQuickTile(val id: String, val title: String)

/** Home's Quick actions (RULEBOOK §38, P207). */
sealed interface HomeQuickActionsState {
    data object Loading : HomeQuickActionsState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guessed grid. */
    data object RulesUnavailable : HomeQuickActionsState

    data class Ready(
        /** `homeQuickActionLayout`, in order. */
        val tiles: List<HomeQuickTile>,
        /** Customise's "+" sheet: `homeQuickActionChoices` not shown yet, sorted as the rulebook sorts them. */
        val addable: List<HomeQuickTile>,
        /** The shown tiles Customise may remove (`homeQuickActionRemovable`). */
        val removable: Set<String>,
    ) : HomeQuickActionsState
}

/**
 * Home's Quick actions grid and Customise (iOS `HomeView.quickActionsHeaderRow`, `quickActionsIconGrid`,
 * `quickActionCustomizeTile`, `HomeQuickActionAddSheet`). Which tiles show, the defaults, what "+" offers and what may be
 * removed are the rulebook's (§38): `homeQuickActionLayout(saved, user, options)`, `homeQuickActionChoices`,
 * `homeQuickActionRemovable`, the words `HOME_QUICK_ACTION_TILES`. The user is the users document with
 * `organizationSuperAdmin` from `isOrganizationSuperAdmin` (the organisation's stored `creatorUserId`), as the menu asks
 * `navigationPages` ([us.projectplanner.android.ui.nav.MenuViewModel]). As iOS, the grid does not wait for the
 * organisation document: it is drawn with no creator yet and asked again once the document answers.
 * The order is kept on this phone only ([HomeQuickActionStore], iOS `LocalLayoutPreferences`), under the rulebook's keys
 * (`homeQuickActionOrderStorageKey`, `homeQuickActionHintStorageKey`, 1.141.0 P301; asked once per session, and no answer
 * is "Couldn't load the rules"). Kotlin only moves the ids
 * the person moved; a saved id the person may not have now is kept at the end of what is saved, as iOS keeps it
 * ("permission blips at launch cannot rewrite the user's layout").
 */
@HiltViewModel
class HomeQuickActionsViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val store: HomeQuickActionStore,
) : ViewModel() {
    private val _state = MutableStateFlow<HomeQuickActionsState>(HomeQuickActionsState.Loading)
    val state: StateFlow<HomeQuickActionsState> = _state.asStateFlow()

    private val _customising = MutableStateFlow(false)

    /** iOS `isCustomisingQuickActions`: remove badges on, drag to reorder, "+" in the header. */
    val customising: StateFlow<Boolean> = _customising.asStateFlow()

    private val _hint = MutableStateFlow(false)

    /** iOS's first-time "Quick actions" alert ("Drag the icons to your desired layout."). */
    val hint: StateFlow<Boolean> = _hint.asStateFlow()

    private val _adding = MutableStateFlow(false)

    /** iOS `showingAddQuickActionPicker`: the "+" sheet is open. */
    val adding: StateFlow<Boolean> = _adding.asStateFlow()

    private var session: Session? = null
    private var user: JsonObject? = null

    /** The rulebook's device keys for this session's person (null until asked, or when the engine had no answer). */
    private var keys: Keys? = null

    private data class Keys(val order: String, val hint: String)

    /**
     * The organisation document has answered (its creator is known). Until then the grid is drawn without the
     * creator's tiles, so Customise stays off and nothing is saved: a saved order must never drop tiles the person has.
     */
    @Volatile private var creatorKnown = false
    private var asking: Job? = null

    init {
        // As the menu's: Try again anywhere asks for a grid that had no answer too.
        listener.retryAsks?.let { asked -> viewModelScope.launch { asked.collect { if (_state.value == HomeQuickActionsState.RulesUnavailable) retry() } } }
    }

    fun open(session: Session) {
        if (this.session == session && _state.value != HomeQuickActionsState.RulesUnavailable) return
        this.session = session
        listen(session)
    }

    /** "Try again" under "Couldn't load the rules". */
    fun retry() {
        session?.let(::listen)
    }

    private fun listen(session: Session) {
        asking?.cancel()
        creatorKnown = false
        _state.value = HomeQuickActionsState.Loading
        keys = null
        asking = viewModelScope.launch {
            val order = engine.homeQuickActionOrderStorageKey(session.uid)
            val hint = engine.homeQuickActionHintStorageKey(session.uid)
            if (order == null || hint == null) {
                _state.value = HomeQuickActionsState.RulesUnavailable
                return@launch
            }
            keys = Keys(order, hint)
            listener.listenOrganization(session.organizationId)
                .map { rows -> creatorOf(rows) }
                // Never blank while the organisation document is slow or missing: iOS draws the grid from the profile
                // it has (`HomeView.quickActionsIconGrid` does not wait for the organisation), so the grid is asked
                // for at once with no creator yet, and again once the document answers.
                .onStart { emit(Creator.Waiting) }
                .distinctUntilChanged()
                .collectLatest { creator ->
                    creatorKnown = creator is Creator.Known
                    if (!creatorKnown) {
                        _customising.value = false
                        _adding.value = false
                    }
                    val superAdmin = engine.isOrganizationSuperAdmin(
                        viewerId = session.uid,
                        viewerIsSuperAdmin = (session.user["isSuperAdmin"] as? JsonPrimitive)?.booleanOrNull == true,
                        viewerOrganizationId = (session.user["organizationId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                        organizationId = session.organizationId,
                        creatorUserId = (creator as? Creator.Known)?.id,
                    )
                    if (superAdmin == null) {
                        _state.value = HomeQuickActionsState.RulesUnavailable
                        return@collectLatest
                    }
                    turns.withLock {
                        user = withOrganizationSuperAdmin(session.userDocument, superAdmin)
                        rebuild()
                    }
                }
        }
    }

    /** The grid from the rulebook, for what this phone saved now. */
    private suspend fun rebuild() {
        val session = session ?: return
        val user = user ?: return
        val keys = keys ?: return
        _state.value = build(engine, user, homeQuickActionOptions(profileLoading = false, organizationId = session.organizationId), store.order(keys.order))
    }

    /** Customise / Done (iOS `home.done2`). The first Customise on this phone shows the hint. */
    fun toggleCustomise() {
        val keys = keys ?: return
        if (!creatorKnown) return
        if (_customising.value) {
            _customising.value = false
            _adding.value = false
            return
        }
        _customising.value = true
        if (!store.hintShown(keys.hint)) _hint.value = true
    }

    /** The hint's OK: never shown again for this person on this phone. */
    fun dismissHint() {
        keys?.hint?.let(store::markHintShown)
        _hint.value = false
    }

    fun openAdd() {
        if (_customising.value) _adding.value = true
    }

    fun closeAdd() {
        _adding.value = false
    }

    /** "+" sheet: the tile goes at the end (iOS `appendQuickAction`). */
    fun add(id: String) {
        _adding.value = false
        save { shown -> if (id in shown) shown else shown + id }
    }

    /** The remove badge (iOS `removeQuickAction`); only on tiles `homeQuickActionRemovable` allows. */
    fun remove(id: String) {
        val ready = _state.value as? HomeQuickActionsState.Ready ?: return
        if (id !in ready.removable) return
        save { shown -> shown - id }
    }

    /** One change at a time: each starts from the tiles as the one before left them, so two quick removes take two away. */
    private val turns = Mutex()

    /** A tile dropped on another (iOS `reorderQuickAction(fromId:toId:)`). */
    fun move(fromId: String, toId: String) = save { shown -> reordered(shown, fromId, toId) }

    /**
     * Saves the shown order after [change], then the saved ids the person may not have now (kept, as iOS keeps them),
     * and asks the rulebook again.
     */
    private fun save(change: (List<String>) -> List<String>) {
        viewModelScope.launch {
            turns.withLock {
                if (!creatorKnown) return@withLock
                val keys = keys ?: return@withLock
                val ready = _state.value as? HomeQuickActionsState.Ready ?: return@withLock
                val shown = ready.tiles.map { it.id }
                val next = change(shown)
                if (next == shown) return@withLock
                val kept = store.order(keys.order).orEmpty().filter { it !in shown && it !in next }
                store.setOrder(keys.order, next + kept)
                rebuild()
            }
        }
    }

    /** Waiting: the organisation document has not answered yet (the grid is still drawn, as iOS). */
    private sealed interface Creator {
        data object Waiting : Creator
        data class Known(val id: String?) : Creator
    }

    /** The organisation's stored `creatorUserId`, as [us.projectplanner.android.ui.nav.MenuViewModel] reads it. */
    private fun creatorOf(rows: PlannedRows): Creator {
        val doc = rows.documents.firstOrNull()?.data
            ?: return if (rows.fromCache && rows.failedSources == 0) Creator.Waiting else Creator.Known(null)
        return Creator.Known((doc["creatorUserId"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
    }

    companion object {
        /**
         * The grid for [saved] (null: nothing saved) from the rulebook: the layout, the choices, the removable tiles and
         * each tile's words for this person (`homeQuickActionTitle`). Null answers are [HomeQuickActionsState.RulesUnavailable].
         */
        suspend fun build(engine: RulebookEngine, user: JsonObject, options: JsonObject, saved: List<String>?): HomeQuickActionsState {
            val no = HomeQuickActionsState.RulesUnavailable
            val layout = engine.homeQuickActionLayout(saved, user, options) ?: return no
            val choices = engine.homeQuickActionChoices(user, options) ?: return no
            val removable = layout.filter { id -> engine.homeQuickActionRemovable(id, user, options) ?: return no }.toSet()
            val words = engine.homeQuickActionTitles(layout + choices, user) ?: return no
            fun tile(id: String): HomeQuickTile? = words[id]?.let { HomeQuickTile(id, it) }
            return HomeQuickActionsState.Ready(
                tiles = layout.map { tile(it) ?: return no },
                addable = choices.filter { it !in layout }.map { tile(it) ?: return no },
                removable = removable,
            )
        }

        /**
         * iOS `reorderQuickAction(fromId:toId:)`: the dragged tile is taken out, then put back just before the tile it
         * was dropped on.
         */
        fun reordered(ids: List<String>, fromId: String, toId: String): List<String> {
            val from = ids.indexOf(fromId)
            val to = ids.indexOf(toId)
            if (from < 0 || to < 0 || from == to) return ids
            val out = ids.toMutableList()
            val item = out.removeAt(from)
            out.add(if (from < to) to - 1 else to, item)
            return out
        }
    }
}
