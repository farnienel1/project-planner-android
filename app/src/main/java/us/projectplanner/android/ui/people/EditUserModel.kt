package us.projectplanner.android.ui.people

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.EditUserData
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.UserDeleter
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.data.offline.Connectivity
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
    private val adder: UserAdder,
    private val auth: AuthRepository,
    private val connectivity: Connectivity,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val controller = MutableStateFlow<EditUserController?>(null)

    val ui: StateFlow<PageState<EditUserUi>?> = controller
        .flatMapLatest { it?.ui ?: flowOf<PageState<EditUserUi>?>(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    val closed: StateFlow<Boolean> = controller
        .flatMapLatest { it?.closed ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val actions: EditUserController? get() = controller.value

    private val accountController = MutableStateFlow<AccountActionsController?>(null)

    /** Password reset, app access and the leave report ([AccountActionsController]). */
    val account: StateFlow<AccountActionsUi> = accountController
        .flatMapLatest { it?.ui ?: flowOf(AccountActionsUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountActionsUi())
    val accountActions: AccountActions get() = accountController.value ?: NoAccountActions

    fun open(session: Session, shared: SessionDataViewModel, id: String) {
        if (controller.value != null) return
        val people = peopleData(session, shared, config, this)
        val data = EditUserData(shared.engine, shared.listener, session, people, shared.organization(session))
        val state = data.state(id).shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1)
        controller.value = EditUserController(viewModelScope, session, editor, EngineEditUserRules(shared.engine), state, deleter, deleteNotices)
        accountController.value = AccountActionsController(
            viewModelScope, session, shared.engine, state, adder, auth::sendPasswordReset, connectivity.isOnline, ResourceAccountActionWords(context.resources),
        )
    }
}
