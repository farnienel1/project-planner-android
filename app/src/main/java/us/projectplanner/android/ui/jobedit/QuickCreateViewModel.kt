package us.projectplanner.android.ui.jobedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canCreateJob
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * The Main Menu's "Quick create" Project and Small work tiles (iOS `MainMenuMoreSheet.moreQuickCreateCard`,
 * `MainMenuCatalog.canCreateProject` / `canCreateSmallWorks` = `canCreateJob(viewer, kind)`). The kinds this person may
 * create, in the iPhone's order; empty while the viewer or the rules have not answered (no tile is guessed).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QuickCreateViewModel @Inject constructor() : ViewModel() {
    private val opened = MutableStateFlow<Pair<RulebookEngine, OrganizationData>?>(null)

    val kinds: StateFlow<List<String>> = opened
        .flatMapLatest { open ->
            // Off until web proposal P222 ([JobEditFlags]): no tile.
            if (!JobEditFlags.ENABLED) return@flatMapLatest flowOf(emptyList())
            val (engine, org) = open ?: return@flatMapLatest flowOf(emptyList())
            org.viewer.mapLatest { viewer -> if (viewer is ViewerState.Ready) creatable(engine, viewer) else emptyList() }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun open(session: Session, shared: SessionDataViewModel) {
        opened.value = shared.engine to shared.organization(session)
    }

    companion object {
        internal suspend fun creatable(engine: RulebookEngine, viewer: ViewerState.Ready): List<String> =
            listOf("projects", "smallWorks").filter { kind -> engine.canCreateJob(viewer.viewer.viewer, kind) == true }
    }
}
