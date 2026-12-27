package us.projectplanner.android.ui.people

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.AddUserData
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.whileOpen
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** The Add user wizard (parity A57). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddUserViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val adder: UserAdder,
    private val lateInvitations: LateInvitations,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val controller = MutableStateFlow<AddUserController?>(null)

    val ui: StateFlow<PageState<AddUserUi>> = controller
        .flatMapLatest { it?.ui ?: flowOf(PageState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    val actions: AddUserActions get() = controller.value ?: NoAddUserActions

    /** What the page kept when Android closed the app, given back before the form is there ([open]). */
    private var kept: String? = null

    /** [AddUserController.filled], for `KeepFilledForm`. */
    fun filled(): String? = controller.value.let { if (it == null) kept else it.filled() }

    /** A form that is open stays: the phone was only turned. */
    fun reopen(filled: String) {
        if (controller.value == null) kept = filled
    }

    /** [pageOpen]: false once the page has closed; from then nothing is read or asked for it, but adding goes on to its end. */
    fun open(session: Session, shared: SessionDataViewModel, operativeOnly: Boolean, startAsGhost: Boolean, pageOpen: Flow<Boolean> = flowOf(true)) {
        if (controller.value != null) return
        // `platformConfig/app` for `ghostAccountsEnabled` and `privatePay` (iOS `SecuritySwitchContext`).
        val platformConfig: Flow<JsonObject?> = flow { emit(shared.engine.platformConfigAppPath()) }
            .flatMapLatest { path -> if (path.isNullOrBlank()) flowOf(null) else config.configSnapshots(path).map { it.config } }
        val data = AddUserData(shared.engine, shared.listener, session, shared.organization(session), platformConfig)
        val stillOpen = pageOpen.stateIn(viewModelScope, SharingStarted.Eagerly, true)
        controller.value = AddUserController(
            viewModelScope, session, shared.engine, adder, data.context(), operativeOnly, startAsGhost, sharing = whileOpen(pageOpen),
            pageOpen = { stillOpen.value }, late = { why -> shared.lateRefusals.refusedFor(session, why) }, kept = kept,
            lateEmail = { person, why, unsent -> lateInvitations.failed(session, person, ResourceAccountActionWords(context.resources).emailNotSent(why), unsent) },
        )
    }
}
