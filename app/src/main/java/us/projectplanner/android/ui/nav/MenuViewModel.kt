package us.projectplanner.android.ui.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import us.projectplanner.android.data.MainMenuDetailsData
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.Session
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * The signed-in person's main pages, from the rulebook (`navigationPages(user, { profileLoading })`, RULEBOOK §35). iOS:
 * `CanonicalBusinessEngine.navigationPages` behind `UserStore.canViewOperatives` and the other page checks. The user is
 * the stored users document with `organizationSuperAdmin` added from `isOrganizationSuperAdmin(viewer, org)`, as iOS
 * `AppUser.permissionSubject` passes it (the organisation's creator is its Super Admin even with no stored flag). The
 * sheet stays loading until the organisation document has answered: the pages are never asked without that flag. The
 * session exists only once the users document was read, so the profile is never "loading" here. The answer is
 * [menuStateFor].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MenuViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val listener: PlannedListener,
) : ViewModel() {
    private val _state = MutableStateFlow<MenuState>(MenuState.Loading)
    val state: StateFlow<MenuState> = _state.asStateFlow()
    private var session: Session? = null
    private var asking: Job? = null

    init {
        // Try again on any page, or on the rules' own page over the app: the menu is asked for once, so it listens itself.
        listener.retryAsks?.let { asked -> viewModelScope.launch { asked.collect { if (_state.value == MenuState.RulesUnavailable) retry() } } }
    }

    fun open(session: Session) {
        if (this.session == session && _state.value != MenuState.RulesUnavailable) return
        this.session = session
        ask(session)
    }

    /** Asks again after "Couldn't load the rules — try again". */
    fun retry() {
        session?.let(::ask)
    }

    private val detailsSource = MutableStateFlow<Flow<MenuDetails>?>(null)
    private val detailsAttempt = MutableStateFlow(0)
    private var detailsSession: Session? = null
    private var readingAhead: Job? = null

    /**
     * The menu rows' details (`mainMenuRowDetails`, P381; iOS `MainMenuCatalog.subtitle` / `toolBadge`), from the
     * session's own lists. Collected while the sheet is open, and once before it ([readAhead]); the last answer stays for
     * the next opening. This view model belongs to one person in one company, so an answer is never another's.
     */
    val details: StateFlow<MenuDetails> = combine(detailsSource, detailsAttempt) { source, _ -> source }
        .flatMapLatest { it ?: flowOf(MenuDetails.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MenuDetails.Loading)

    /** Starts the row details over [shared]'s lists for [session]. */
    fun openDetails(session: Session, shared: SessionDataViewModel) =
        openDetails(session) { MainMenuDetailsData(shared.engine, shared.organization(session), session).details }

    internal fun openDetails(session: Session, source: () -> Flow<MenuDetails>) {
        if (detailsSession == session) return
        detailsSession = session
        detailsSource.value = source()
        readAhead()
    }

    /**
     * Reads the details once before the sheet is first opened, so More opens with its counts as on the iPhone, whose
     * stores hold the clients from sign-in (known issue #430). Only for somebody whose menu has such a row, and after
     * [DETAILS_AHEAD_MS], so the first page's own questions go first. Nothing is listened to afterwards.
     */
    private fun readAhead() {
        readingAhead?.cancel()
        readingAhead = viewModelScope.launch {
            val menu = _state.filterIsInstance<MenuState.Ready>().first()
            if (MenuCatalog.sectionsFor(menu).none { section -> section.entries.any { it.detailId != null } }) return@launch
            delay(DETAILS_AHEAD_MS)
            details.first { it != MenuDetails.Loading }
        }
    }

    /** Asks the rulebook again after the details' "Couldn't load the rules — try again". */
    fun retryDetails() {
        detailsAttempt.update { it + 1 }
    }

    private fun ask(session: Session) {
        asking?.cancel()
        _state.value = MenuState.Loading
        asking = viewModelScope.launch {
            listener.listenOrganization(session.organizationId)
                .map(::organizationCreator)
                .distinctUntilChanged()
                .collectLatest { creator ->
                    if (creator !is OrganizationCreator.Known) {
                        _state.value = MenuState.Loading
                        return@collectLatest
                    }
                    _state.value = menuStateFor(engine, session, creator.id)
                }
        }
    }

    private companion object {
        /** How long after the menu is known its details are read ahead. */
        const val DETAILS_AHEAD_MS = 2_000L
    }
}
