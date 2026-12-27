package us.projectplanner.android.ui.people

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.EditUserData
import us.projectplanner.android.data.InvitationDetails
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.OwnEmailChange
import us.projectplanner.android.data.PersonLeaveData
import us.projectplanner.android.data.PhotoOwner
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.ProfilePhotoSaver
import us.projectplanner.android.data.SentInvitations
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignUpEmailResender
import us.projectplanner.android.data.StaffPasswordResetSender
import us.projectplanner.android.data.SuperAdminTransfer
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.UserDeleteReads
import us.projectplanner.android.data.UserDeleter
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.whileOpen
import us.projectplanner.android.ui.profile.PhotoTarget
import us.projectplanner.android.ui.profile.ProfilePhotoChange
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * What Edit user kept when Android closed the app (known issue #810). The page gives it back as soon as it is drawn, which can be
 * before the person is opened: it then waits for the [controller] to be made.
 */
internal class EditUserKept(private val controller: () -> EditUserController?) {
    private var waiting: String? = null

    fun filled(): String? = controller().let { if (it == null) waiting else it.filled() }

    fun reopen(filled: String) {
        val open = controller()
        if (open == null) waiting = filled else open.reopen(filled)
    }

    fun made(controller: EditUserController) {
        waiting?.let(controller::reopen)
        waiting = null
    }
}

/** How long a photo waits for the page's person; then it says "Couldn't load the rules — try again" ([ProfilePhotoChange]). */
private const val PAGE_WAIT_MILLIS = 15_000L

/** Edit user for one person, live. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EditUserViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val editor: UserEditor,
    private val deleter: UserDeleter,
    private val deleteNotices: UserDeleteNotices,
    private val adder: UserAdder,
    private val passwordResets: StaffPasswordResetSender,
    private val connectivity: Connectivity,
    photos: ProfilePhotoSaver,
    private val serverReads: UserDeleteReads,
    private val superAdmins: SuperAdminTransfer,
    private val lateInvitations: LateInvitations,
    private val signUpEmails: SignUpEmailResender,
    private val ownEmail: OwnEmailChange,
    private val sends: PageSends,
    @ApplicationContext private val context: Context,
) : ViewModel(), SaysWhatFailed {
    private val controller = MutableStateFlow<EditUserController?>(null)

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]): the person's photo, else their details. */
    override val failed: Flow<LateReason?>
        get() = combine(photoFailed, controller.flatMapLatest { it?.failed ?: flowOf(null) }) { photo, details -> photo ?: details }

    override fun failedTold() {
        if (!photoChange.failedTold()) controller.value?.failedTold()
    }

    /** The photo's alert, until its OK; else "Check your email", until its own. */
    override val unread: Flow<LateReason?>
        get() = combine(photoFailed, controller.flatMapLatest { it?.unread ?: flowOf(null) }) { photo, link -> photo ?: link }

    private val photoFailed: Flow<LateReason?>
        get() = photoChange.failed.map { why ->
            val person = controller.value?.personName()
            when (why) {
                is LateReason.Words -> why.copy(about = person)
                is LateReason.Own -> why.copy(about = person)
                is LateReason.NoRules -> why.copy(about = person)
                else -> why
            }
        }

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

    private val kept = EditUserKept { controller.value }

    /** [EditUserController.filled], for `KeepFilledForm`. */
    fun filled(): String? = kept.filled()

    fun reopen(filled: String) = kept.reopen(filled)

    private val accountController = MutableStateFlow<AccountActionsController?>(null)

    /** Password reset, app access and the leave report ([AccountActionsController]). */
    val account: StateFlow<AccountActionsUi> = accountController
        .flatMapLatest { it?.ui ?: flowOf(AccountActionsUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountActionsUi())
    val accountActions: AccountActions get() = accountController.value ?: NoAccountActions

    private var photoTarget: PhotoTarget? = null

    /** The person as the page has them; a photo that came back with the page ([ProfilePhotoChange.reopen]) waits for it to load. */
    private suspend fun photoOwner(): PhotoOwner? =
        (withTimeoutOrNull(PAGE_WAIT_MILLIS) { ui.first { it != PageState.Loading } } as? PageState.Ready)?.let { PhotoOwner.of(it.value.loaded) }

    /**
     * The camera on the person's photo (iOS `uploadPickedProfilePhoto`). An upload goes on when the page is left, as the
     * iPhone's does.
     */
    internal val photoChange = ProfilePhotoChange(viewModelScope, photos, sendScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { photoTarget }

    override fun onCleared() = photoChange.close()

    /** [pageOpen]: false once the page has closed; from then nothing is read or asked for it, but a save goes on to its end. */
    fun open(session: Session, shared: SessionDataViewModel, id: String, pageOpen: Flow<Boolean> = flowOf(true)) {
        if (controller.value != null) return
        val sharing = whileOpen(pageOpen)
        photoTarget = PhotoTarget(session, shared.engine) { photoOwner() }
        val people = peopleData(session, shared, config, this)
        val data = EditUserData(
            shared.engine, shared.listener, session, people, shared.organization(session),
            invitations = SentInvitations(shared.engine, serverReads),
        )
        val state = data.state(id).shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1)
        val stillOpen = pageOpen.stateIn(viewModelScope, SharingStarted.Eagerly, true)
        controller.value = EditUserController(viewModelScope, session, editor, EngineEditUserRules(shared.engine), state, deleter, deleteNotices, sharing, asked = shared.listener.retryAsks, ownEmail = ownEmail, pageOpen = { stillOpen.value }, invitations = InvitationDetails(shared.engine, serverReads), sends = sends.turn(session, "editUser/$id"))
            .also(kept::made)
        viewModelScope.launch { stillOpen.collect { if (!it) photoChange.leave() } }
        accountController.value = AccountActionsController(
            viewModelScope, session, shared.engine, state, adder, { passwordResets.send(session.organizationId, it) }, connectivity.isOnline, ResourceAccountActionWords(context.resources), sharing, superAdmins,
            pageOpen = { stillOpen.value }, late = { person, why, unsent, passwordReset -> lateInvitations.failed(session, person, why, unsent, passwordReset) },
            signUp = signUpEmails,
        )
        leave.value = PersonLeaveData(
            shared.engine, shared.organization(session), shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope, beyondTeam = true,
        ).state(id, monthOffset = 0).mapLatest { LeaveRemaining.of(shared.engine, it) }.startedAgain(shared.listener.retryAsks) { it == LeaveRemaining.RulesUnavailable }
    }
}
