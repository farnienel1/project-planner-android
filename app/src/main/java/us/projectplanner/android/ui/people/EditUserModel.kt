package us.projectplanner.android.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.EditUserData
import us.projectplanner.android.data.PersonLeaveData
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserDeleter
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** Edit user for one person, live. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EditUserViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val editor: UserEditor,
    private val deleter: UserDeleter,
    private val deleteNotices: UserDeleteNotices,
) : ViewModel() {
    private val controller = MutableStateFlow<EditUserController?>(null)

    val ui: StateFlow<PageState<EditUserUi>?> = controller
        .flatMapLatest { it?.ui ?: flowOf<PageState<EditUserUi>?>(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    val closed: StateFlow<Boolean> = controller
        .flatMapLatest { it?.closed ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val leave = MutableStateFlow<Flow<LeaveRemaining>?>(null)

    /**
     * "Remaining this leave year" (iOS `remainingLeaveLine`): the balance the person's own leave page shows
     * ([PersonLeaveData]), read only while the entitlement editor is on the page.
     */
    val remaining: StateFlow<LeaveRemaining> = combine(leave, ui.map { (it as? PageState.Ready)?.value?.entitlement != null }.distinctUntilChanged()) { source, shown -> source.takeIf { shown } }
        .flatMapLatest { it ?: flowOf(LeaveRemaining.Counting) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LeaveRemaining.Counting)

    val actions: EditUserController? get() = controller.value

    fun open(session: Session, shared: SessionDataViewModel, id: String) {
        if (controller.value != null) return
        val people = peopleData(session, shared, config, this)
        val data = EditUserData(shared.engine, shared.listener, session, people, shared.organization(session))
        controller.value = EditUserController(viewModelScope, session, editor, EngineEditUserRules(shared.engine), data.state(id), deleter, deleteNotices)
        leave.value = PersonLeaveData(
            shared.engine, shared.organization(session), shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope, beyondTeam = true,
        ).state(id, monthOffset = 0).mapLatest { LeaveRemaining.of(shared.engine, it) }
    }
}
