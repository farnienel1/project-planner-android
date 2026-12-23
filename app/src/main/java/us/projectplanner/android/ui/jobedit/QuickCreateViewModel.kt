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
 * The Main Menu's "Quick create" tiles (iOS `MainMenuMoreSheet.moreQuickCreateCard`, in its order): **Project** and
 * **Small work** when `canCreateJob(viewer, kind)` says so (`MainMenuCatalog.canCreateProject` / `canCreateSmallWorks`)
 * and the job forms are on ([JobEditFlags]); **Task** for everyone (iOS shows it unconditionally). Empty while the viewer
 * or the rules have not answered (no tile is guessed); a rule with no answer leaves its tile out.
 *
 * **User** is not here: the menu puts it before Task when the rulebook lets this person open Add user, the answer the
 * menu's "Add user" row and Home's tile take too (`quickCreateTiles` in `MenuSheets.kt`; known issue #530).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QuickCreateViewModel @Inject constructor() : ViewModel() {
    private val opened = MutableStateFlow<Pair<RulebookEngine, OrganizationData>?>(null)

    val kinds: StateFlow<List<String>> = opened
        .flatMapLatest { open ->
            val (engine, org) = open ?: return@flatMapLatest flowOf(emptyList())
            org.viewer.mapLatest { viewer -> if (viewer is ViewerState.Ready) creatable(engine, viewer) else emptyList() }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun open(session: Session, shared: SessionDataViewModel) {
        opened.value = shared.engine to shared.organization(session)
    }

    companion object {
        const val PROJECTS = "projects"
        const val SMALL_WORKS = "smallWorks"
        const val USER = "user"
        const val TASK = "task"

        internal suspend fun creatable(engine: RulebookEngine, viewer: ViewerState.Ready): List<String> {
            val jobs = if (!JobEditFlags.ENABLED) emptyList() else {
                listOf(PROJECTS, SMALL_WORKS).filter { kind -> engine.canCreateJob(viewer.viewer.viewer, kind) == true }
            }
            return jobs + TASK
        }
    }
}
