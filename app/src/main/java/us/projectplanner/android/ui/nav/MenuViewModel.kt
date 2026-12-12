package us.projectplanner.android.ui.nav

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
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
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
