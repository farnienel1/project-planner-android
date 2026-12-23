package us.projectplanner.android.ui.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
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
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.MainMenuDetailsData
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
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
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
) : ViewModel() {
    private val _state = MutableStateFlow<MenuState>(MenuState.Loading)
    val state: StateFlow<MenuState> = _state.asStateFlow()
    private var session: Session? = null
    private var asking: Job? = null

    fun open(session: Session) {
        if (this.session == session && _state.value != MenuState.RulesUnavailable) return
        this.session = session
        ask(session)
    }

    /** Asks again after "Couldn't load the rules — try again". */
    fun retry() {
        session?.let(::ask)
    }

    private val detailsSource = MutableStateFlow<MainMenuDetailsData?>(null)
    private val detailsAttempt = MutableStateFlow(0)
    private var detailsSession: Session? = null

    /**
     * The More sheet's row details (`mainMenuRowDetails`, P381; iOS `MainMenuCatalog.subtitle` / `toolBadge`), from the
     * session's own lists. Collected only while the sheet is open, so it adds no listener of its own the rest of the time.
     */
    val details: StateFlow<MenuDetails> = combine(detailsSource, detailsAttempt) { source, _ -> source }
        .flatMapLatest { it?.details ?: flowOf(MenuDetails.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MenuDetails.Loading)

    /** Starts the row details over [shared]'s lists for [session]. */
    fun openDetails(session: Session, shared: SessionDataViewModel) {
        if (detailsSession == session) return
        detailsSession = session
        detailsSource.value = MainMenuDetailsData(shared.engine, shared.organization(session), session)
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
                .map { rows -> creatorOf(rows) }
                .distinctUntilChanged()
                .collectLatest { creator ->
                    if (creator !is Creator.Known) {
                        _state.value = MenuState.Loading
                        return@collectLatest
                    }
                    _state.value = menuStateFor(engine, session, creator.id)
                }
        }
    }

    private sealed interface Creator {
        /** The organisation document has not answered yet. */
        data object Waiting : Creator

        /** The stored `creatorUserId` (null when none is stored, or the document is missing or refused). */
        data class Known(val id: String?) : Creator
    }

    /**
     * The organisation document's stored `creatorUserId` as iOS `OrganizationRulebookContext` takes it from the live
     * listener. No document is known (no creator) once the server answered or a read failed, as
     * `ScheduleSources.organizationDocumentMissing`.
     */
    private fun creatorOf(rows: PlannedRows): Creator {
        val doc = rows.documents.firstOrNull()?.data
            ?: return if (rows.fromCache && rows.failedSources == 0) Creator.Waiting else Creator.Known(null)
        return Creator.Known((doc["creatorUserId"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
    }
}
