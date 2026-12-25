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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountTypeSyncNotice
import us.projectplanner.android.data.AddUserData
import us.projectplanner.android.data.EditUserData
import us.projectplanner.android.data.PayRateNotice
import us.projectplanner.android.data.PeopleAnswer
import us.projectplanner.android.data.PeopleData
import us.projectplanner.android.data.PeopleState
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.PlatformConfigSnapshot
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.ProfileQualification
import us.projectplanner.android.data.RosterRow
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignUpEmailResender
import us.projectplanner.android.data.StaffPasswordResetSender
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.UserDeleter
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canCreateGhost
import us.projectplanner.android.rulebook.deleteUserQuestion
import us.projectplanner.android.rulebook.ghostAccountsEnabled
import us.projectplanner.android.rulebook.ghostToggleVisible
import us.projectplanner.android.rulebook.homeQuickActionEligible
import us.projectplanner.android.rulebook.homeQuickActionOptions
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.MenuCatalog
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** iOS `UserRosterSegment`, in its order. The value is the rulebook's `rosterSegment` answer. */
enum class RosterSegment(val key: String) { Active("active"), Inactive("inactive"), Pending("pending") }

/** iOS Manage Users role tabs: the rulebook's `rosterListFor` kinds. */
enum class RoleTab(val kind: String) { Admins("admins"), Managers("managers"), Operatives("operatives") }

/** One person row, display only. */
data class PersonRowUi(
    val id: String,
    val name: String,
    val initials: String,
    val email: String,
    /** `ghostBadgeLabel` ("" for anyone who is not a ghost). */
    val ghostBadge: String,
    val segment: RosterSegment,
    val trade: String?,
    val mobile: String?,
    /** The reader's `isActive`: a purple avatar, else a grey one (iOS `user.isActive ? .people : .system`). */
    val isActive: Boolean = true,
    /** The reader's `passwordSet` (Manage Users' "Verified"). */
    val passwordSet: Boolean = false,
)

/** A Managers or Operatives page (iOS tabs 3 and 4). */
data class RosterUi(
    val counts: Map<RosterSegment, Int>,
    val segment: RosterSegment,
    val rows: List<PersonRowUi>,
    /** Nobody on this list in any segment (iOS "No Managers Added Yet"). */
    val listEmpty: Boolean,
    /** What the search and the filter came to; [rows] are what they left. */
    val find: PeopleFindUi = PeopleFindUi(),
)

/**
 * The Manage Users notice of people whose user type was only partly saved (iOS `accountTypeOutOfSyncNotice`; rulebook
 * `accountTypeSyncState`, `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`).
 */
sealed interface AccountTypeSyncUi {
    /** Waiting for the organisation's `members` map: nothing shows, as iOS. */
    data object Loading : AccountTypeSyncUi

    /** "Couldn't load the rules — try again" in the notice. */
    data object RulesUnavailable : AccountTypeSyncUi

    data object Hidden : AccountTypeSyncUi

    /** [message] the rulebook's words; [people] each person, named or else by email (iOS). */
    data class Shown(val message: String, val people: List<NoticePerson>) : AccountTypeSyncUi
}

/**
 * The Manage Users notice of self-employed people with no pay rate (iOS `usersMissingPayRateNotice`; rulebook
 * `usersMissingPayRate`, `PAY_RATE_REQUIRED_MESSAGE`).
 */
sealed interface PayRateUi {
    /** Waiting for the `privatePay` switch or the pay profiles: nothing shows, as iOS. */
    data object Loading : PayRateUi

    /** "Couldn't load the rules — try again" in the notice. */
    data object RulesUnavailable : PayRateUi

    data object Hidden : PayRateUi

    /** [message] `PAY_RATE_REQUIRED_MESSAGE`; [people] each person, named or else by email (iOS). */
    data class Shown(val message: String, val people: List<NoticePerson>) : PayRateUi
}

/**
 * One person listed on a Manage Users notice: their users document [id] (Edit user opens it, iOS `directEditUser`) and
 * [name], their name or else their email (iOS `fullName.isEmpty ? email : fullName`).
 */
data class NoticePerson(val id: String, val name: String)

/** Manage Users (iOS `ManageUsersView`), read only. */
sealed interface ManageUsersUi {
    data object AccessDenied : ManageUsersUi
    data object NoUsers : ManageUsersUi

    data class Ready(
        /** True: the full page (admins). False: Manage Operatives mode (`canManageOperatives`). */
        val admin: Boolean,
        val tab: RoleTab,
        val segment: RosterSegment,
        val counts: Map<RosterSegment, Int>,
        val rows: List<PersonRowUi>,
        val missingLineManager: List<NoticePerson>,
        val missingLevel: List<NoticePerson>,
        val missingLevelMessage: String,
        val accountTypeSync: AccountTypeSyncUi = AccountTypeSyncUi.Hidden,
        val payRate: PayRateUi = PayRateUi.Hidden,
        /** What the search came to; [rows] are what it left. */
        val find: PeopleFindUi = PeopleFindUi(),
    ) : ManageUsersUi
}

/** The profile summary (iOS `UserProfileSummaryView`). */
sealed interface PersonUi {
    data object NotFound : PersonUi

    data class Ready(
        val name: String,
        val initials: String,
        /** `userLevelLabel`, the ghost badge or Verified / Pending, and the segment (when not already shown). */
        val levelLabel: String,
        val ghostBadge: String,
        val passwordSet: Boolean,
        val segment: RosterSegment,
        val ghost: Boolean,
        val email: String,
        val mobile: String,
        val lastActive: String?,
        val trade: String?,
        val pay: ProfilePay,
        val lineManager: String,
        val qualifications: List<QualificationUi>?,
        /** The photo link (`safeExternalUrl`), null for the initials (iOS `ProfilePhotoAvatar`). */
        val photoUrl: String? = null,
    ) : PersonUi
}

data class QualificationUi(val id: String, val name: String, val expiry: String?, val tone: String?, val certificateUrl: String?)

/**
 * Builds the session's [PeopleData] once per view model, with the `platformConfig/app` document and where each answer
 * came from ([PlatformConfigRepository.configSnapshots]) for `privatePay`: a cache-only miss waits for the server.
 */
internal fun peopleData(session: Session, shared: SessionDataViewModel, config: PlatformConfigRepository, vm: ViewModel): PeopleData =
    PeopleData(shared.engine, shared.organization(session), shared.listener, session, platformConfigSnapshots(shared, config), vm.viewModelScope)

@OptIn(ExperimentalCoroutinesApi::class)
private fun platformConfigSnapshots(shared: SessionDataViewModel, config: PlatformConfigRepository): Flow<PlatformConfigSnapshot> =
    flow { emit(shared.engine.platformConfigAppPath()) }
        .flatMapLatest { path ->
            // No path from the rules: no config to read (the switch reads as off after the wait), as the leave report.
            if (path.isNullOrBlank()) flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = false)) else config.configSnapshots(path)
        }

/**
 * Whether the person may add people here: the rulebook's answer for "Add user" in the menu and on Home (`canAddPeople` behind
 * `staff-add-user`), so "+" never opens a form whose invitation the security rules refuse: they take an Operatives manager's
 * only in their own company, with the permission stored on their account (known issue #1350). iOS shows "+" to whoever may see
 * the page (`canViewOperatives`). Null without an answer.
 */
internal suspend fun mayAddPeople(engine: RulebookEngine, session: Session): Boolean? = engine.homeQuickActionEligible(
    MenuCatalog.ADD_USER_TILE, session.userDocument, homeQuickActionOptions(profileLoading = false, organizationId = session.organizationId),
)

/**
 * Whether the Add entry shows (Manage Users "Add", Operatives "+"), from the rulebook. Invites are on
 * ([UserAdder.INVITES_ON], since 1.128.0, web P229): an admin, or whoever has "Add user" in the menu ([mayAddPeople]).
 * Were they switched off, only a ghost could be added, so it would be `ghostToggleVisible(canCreateGhost(viewer),
 * ghostAccountsEnabled(platformConfig, org))`, iOS `canShowGhostToggle`. No answer: no entry.
 */
internal fun addEntryAvailable(session: Session, shared: SessionDataViewModel, config: PlatformConfigRepository): Flow<Boolean> {
    val engine = shared.engine
    if (UserAdder.INVITES_ON) {
        return flow { emit(session.permissionLevel == AddUserData.ADMIN || mayAddPeople(engine, session) == true) }
    }
    val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
    return platformConfigSnapshots(shared, config).map { snapshot ->
        val canCreate = engine.canCreateGhost(viewer) ?: return@map false
        val switchOn = engine.ghostAccountsEnabled(snapshot.config, session.organizationId) ?: return@map false
        engine.ghostToggleVisible(canCreate, switchOn) ?: false
    }
}

private fun <T> PeopleState.page(offline: (PeopleState.Ready) -> Boolean = { it.failedSources > 0 }, ready: (PeopleState.Ready) -> T): PageState<T> = when (this) {
    PeopleState.Loading -> PageState.Loading
    PeopleState.RulesUnavailable -> PageState.RulesUnavailable
    is PeopleState.Ready -> PageState.Ready(ready(this), offline(this))
}

/** A page's state from what its search and filter found; offline too when the filter had only the phone's copy to look at. */
private fun <T> PeopleAnswer.page(ready: (PeopleState.Ready) -> T): PageState<T> = people.page({ it.failedSources > 0 || foundOffline(this) }, ready)

/**
 * Managers or Operatives (`kind` "managers" / "operatives"), read only. Reads [PeopleData.roster]: these pages show
 * no Manage Users notice (as iOS `ManagersView` / `OperativesView`), so no notice is worked out for them (known issue #107).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RosterViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    connectivity: Connectivity,
    private val deleteNotices: UserDeleteNotices,
    private val deleter: UserDeleter,
) : ViewModel(), StartsAgain {
    private val data = MutableStateFlow<PeopleData?>(null)

    /** The Operatives row Delete (iOS `OperativesView` `.swipeActions`): online only, and by Manage users' own delete (RULEBOOK §11, [ManageUsersDeleteController]). */
    val online: StateFlow<Boolean> = connectivity.isOnline
    private val rowDelete = MutableStateFlow<ManageUsersDeleteController?>(null)
    val deleteUi: StateFlow<RowDeleteUi> = rowDelete.flatMapLatest { it?.ui ?: flowOf(RowDeleteUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RowDeleteUi())

    /** The row Delete's actions; null on Managers, which has none, and until [open]. */
    val deleteActions: ManageUsersDeleteController? get() = rowDelete.value

    /** What a delete could not keep (iOS `operativeStore.deleteNotice`), for the page that has the row Delete. */
    private val organizationId = MutableStateFlow<String?>(null)
    val deleteNotice: StateFlow<String?> = organizationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else deleteNotices.noticeFor(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun deleteNoticeShown() = deleteNotices.shown()
    private val addEntry = MutableStateFlow<Flow<Boolean>?>(null)

    /** The Operatives "+" shows ([addEntryAvailable]). */
    val canAdd: StateFlow<Boolean> = addEntry.flatMapLatest { it ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The tab, the search box (Operatives) and the filter sheet. */
    val find = PeopleFindState()

    val ui: StateFlow<PageState<RosterUi>> = data
        .flatMapLatest { it?.roster(find.ask) ?: flowOf(null) }
        .map { answer -> answer?.page { rosterUi(answer, it) } ?: PageState.Loading }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, kind: String) {
        if (data.value != null) return
        // iOS: Operatives has the search box and a filter, Managers its filter alone.
        val operatives = kind == RoleTab.Operatives.kind
        find.open(kind, searches = operatives)
        val people = peopleData(session, shared, config, this)
        if (operatives) {
            val editData = EditUserData(shared.engine, shared.listener, session, people, shared.organization(session))
            rowDelete.value = ManageUsersDeleteController(viewModelScope, session, { editData.state(it, payHistory = false) }, shared.engine::deleteUserQuestion, deleter, deleteNotices, online)
            organizationId.value = session.organizationId
        }
        data.value = people
        addEntry.value = addEntryAvailable(session, shared, config)
    }

    fun show(next: RosterSegment) = find.showSegment(next)

    /** iOS `OperativesView` and `ManagersView`: `rosterSegment` (Active), the search, the filter and the delete question are the view's own. */
    override fun startAgain() {
        find.startAgain()
        rowDelete.value?.close()
    }
}

/** Display only: a Managers or Operatives page for the people found. The counts are the whole list's, whatever is searched for. */
internal fun rosterUi(answer: PeopleAnswer, ready: PeopleState.Ready): RosterUi {
    val all = ready.lists[answer.kind].orEmpty()
    return RosterUi(
        counts = segmentCounts(all),
        segment = segmentOf(answer.ask.segment),
        rows = foundRows(answer),
        listEmpty = all.isEmpty(),
        find = findUi(answer),
    )
}

private fun segmentCounts(all: List<RosterRow>): Map<RosterSegment, Int> = RosterSegment.entries.associateWith { s -> all.count { it.segment == s.key } }

/** Manage Users, read only. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ManageUsersViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    connectivity: Connectivity,
    private val deleteNotices: UserDeleteNotices,
    private val deleter: UserDeleter,
    private val passwordResets: StaffPasswordResetSender,
    private val signUpEmails: SignUpEmailResender,
    private val lateInvitations: LateInvitations,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain {
    /** The organisation this page was opened for ([open]); a delete's notice is read only for it. */
    private val organizationId = MutableStateFlow<String?>(null)

    /**
     * A delete's notice from Edit user (iOS `userStore.deleteNotice`: `FORMER_PERSON_RECORD_SKIPPED_MESSAGE`), only one
     * posted in this page's organisation.
     */
    val deleteNotice: StateFlow<String?> = organizationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else deleteNotices.noticeFor(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun deleteNoticeShown() = deleteNotices.shown()

    /** iOS `ManageUsersView`: "Add" is disabled offline (RULEBOOK §2: invites are online only). */
    val online: StateFlow<Boolean> = connectivity.isOnline
    private val rules = MutableStateFlow<RulebookEngine?>(null)

    /** Somebody pressed Try again (`PlannedListener.retryAsks`), from [open]. */
    private val retryAsks = MutableStateFlow<Flow<Unit>?>(null)

    /**
     * Offline: the rulebook's online-only line at the top of the list (iOS `OfflinePolicy.onlineOnlyMessage`); empty when
     * the rules gave no answer, and a Try again asks for it again. Null while online.
     */
    val offlineMessage: StateFlow<String?> = combine(rules, online) { engine, isOnline ->
        if (isOnline || engine == null) null else engine.offlineOnlineOnlyMessage().orEmpty()
    }.startedAgain(retryAsks.flatMapLatest { it ?: emptyFlow() }) { it == "" }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val data = MutableStateFlow<PeopleData?>(null)
    private val addEntry = MutableStateFlow<Flow<Boolean>?>(null)

    /** A row's long-press Delete (iOS `ManageUsersView` `.contextMenu` "Delete"), set up in [open]. */
    private val rowDelete = MutableStateFlow<ManageUsersDeleteController?>(null)

    /** The row Delete's menu, alert and "Could not delete" ([ManageUsersDeleteController]). */
    val deleteUi: StateFlow<RowDeleteUi> = rowDelete.flatMapLatest { it?.ui ?: flowOf(RowDeleteUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RowDeleteUi())

    /** The row Delete's actions; null until [open]. */
    val deleteActions: ManageUsersDeleteController? get() = rowDelete.value

    /** A row's key, "Send password reset email", set up in [open]. */
    private val rowReset = MutableStateFlow<ManageUsersResetController?>(null)
    val resetUi: StateFlow<RowResetUi> = rowReset.flatMapLatest { it?.ui ?: flowOf(RowResetUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RowResetUi())

    /** The key's actions; null until [open]. */
    val resetActions: ManageUsersResetController? get() = rowReset.value

    /** "Add" shows ([addEntryAvailable]). */
    val canAdd: StateFlow<Boolean> = addEntry.flatMapLatest { it ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The role tab, the Active / Inactive / Pending tab and the search box. */
    val find = PeopleFindState().apply { open(RoleTab.Admins.kind, searches = true) }

    val ui: StateFlow<PageState<ManageUsersUi>> = data
        .flatMapLatest { it?.manageUsers(find.ask) ?: flowOf(null) }
        .map { answer -> answer?.page { manageUsersUi(answer, it) } ?: PageState.Loading }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** [pageOpen]: false once the page has closed. This view model is found again at the next visit ([StartsAgain]). */
    fun open(session: Session, shared: SessionDataViewModel, pageOpen: Flow<Boolean> = flowOf(true)) {
        if (data.value != null) return
        organizationId.value = session.organizationId
        retryAsks.value = shared.listener.retryAsks
        rules.value = shared.engine
        val people = peopleData(session, shared, config, this)
        data.value = people
        addEntry.value = addEntryAvailable(session, shared, config)
        val editData = EditUserData(shared.engine, shared.listener, session, people, shared.organization(session))
        rowDelete.value = ManageUsersDeleteController(viewModelScope, session, { editData.state(it, payHistory = false) }, shared.engine::deleteUserQuestion, deleter, deleteNotices, online)
        val stillOpen = pageOpen.stateIn(viewModelScope, SharingStarted.Eagerly, true)
        rowReset.value = ManageUsersResetController(
            viewModelScope, people.passwordResettable, { passwordResets.send(session.organizationId, it) }, people.signUpResendable,
            { email, passedOn -> signUpEmails.resendSignUpEmail(session, email, passedOn) }, online, rowEmailWords(shared.engine),
            pageOpen = { stillOpen.value },
            late = { person, why, passwordReset -> lateInvitations.failed(session, person, why, unsent = null, passwordReset = passwordReset) },
        )
    }

    private fun rowEmailWords(engine: RulebookEngine) = object : RowResetWords {
        override fun sent(email: String) = context.getString(R.string.manage_users_reset_sent, email)
        override fun notSent(why: String) = context.getString(R.string.account_actions_reset_not_sent, why)
        override fun signUpSent(email: String) = context.getString(R.string.manage_users_sign_up_sent, email)
        override fun signUpNotSent(why: String) = context.getString(R.string.account_actions_sign_up_not_sent, why)
        override val signUpUnconfirmed get() = context.getString(R.string.account_actions_sign_up_unconfirmed)
        override val rules get() = context.getString(R.string.engine_failed)
        override suspend fun offline() = engine.offlineOnlineOnlyMessage() ?: rules
    }

    /** iOS: changing tab resets the segment to Active and empties the search. */
    fun showTab(next: RoleTab) = find.showList(next.kind)

    fun showSegment(next: RosterSegment) = find.showSegment(next)

    /** iOS `ManageUsersView`: `selectedTab` (Admins), `rosterSegment` (Active), the search and the delete question are the view's own. */
    override fun startAgain() {
        find.showList(RoleTab.Admins.kind)
        find.startAgain()
        rowDelete.value?.close()
    }
}

/** Display only: Manage Users for the people found. The counts are the whole list's, whatever is searched for (iOS). */
internal fun manageUsersUi(answer: PeopleAnswer, ready: PeopleState.Ready): ManageUsersUi {
    if (!ready.viewerIsAdmin && !ready.viewerManagesOperatives) return ManageUsersUi.AccessDenied
    if (ready.viewerIsAdmin && ready.organizationHasNoUsers) return ManageUsersUi.NoUsers
    return ManageUsersUi.Ready(
        admin = ready.viewerIsAdmin,
        // Manage Operatives mode always lists operatives ([PeopleData.manageUsers]).
        tab = RoleTab.entries.firstOrNull { it.kind == answer.kind } ?: RoleTab.Operatives,
        segment = segmentOf(answer.ask.segment),
        counts = segmentCounts(ready.lists[answer.kind].orEmpty()),
        rows = foundRows(answer),
        missingLineManager = if (ready.viewerIsAdmin) ready.missingLineManager.map(::noticePersonOf) else emptyList(),
        missingLevel = if (ready.viewerIsAdmin) ready.missingLevel.map(::noticePersonOf) else emptyList(),
        missingLevelMessage = ready.missingLevelMessage,
        accountTypeSync = if (ready.viewerIsAdmin) accountTypeSyncUi(ready.accountTypeSync) else AccountTypeSyncUi.Hidden,
        payRate = if (ready.viewerIsAdmin) payRateUi(ready.payRate) else PayRateUi.Hidden,
        find = findUi(answer),
    )
}

/** Display only: the data layer's [AccountTypeSyncNotice] with each person's name. */
internal fun accountTypeSyncUi(notice: AccountTypeSyncNotice): AccountTypeSyncUi = when (notice) {
    AccountTypeSyncNotice.Loading -> AccountTypeSyncUi.Loading
    AccountTypeSyncNotice.RulesUnavailable -> AccountTypeSyncUi.RulesUnavailable
    AccountTypeSyncNotice.Hidden -> AccountTypeSyncUi.Hidden
    is AccountTypeSyncNotice.Shown -> AccountTypeSyncUi.Shown(notice.message, notice.people.map(::noticePersonOf))
}

/** Display only: the data layer's [PayRateNotice] with each person's name. */
internal fun payRateUi(notice: PayRateNotice): PayRateUi = when (notice) {
    PayRateNotice.Loading -> PayRateUi.Loading
    PayRateNotice.RulesUnavailable -> PayRateUi.RulesUnavailable
    PayRateNotice.Hidden -> PayRateUi.Hidden
    is PayRateNotice.Shown -> PayRateUi.Shown(notice.message, notice.people.map(::noticePersonOf))
}

/** One person's profile summary, read only. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PersonViewModel @Inject constructor(private val config: PlatformConfigRepository) : ViewModel() {
    private val source = MutableStateFlow<Pair<Flow<PersonState>, String>?>(null)

    val ui: StateFlow<PageState<PersonUi>> = source
        .flatMapLatest { s -> s?.first?.map { it to s.second } ?: flowOf(null) }
        .map { pair ->
            val (state, zone) = pair ?: return@map PageState.Loading
            when (state) {
                PersonState.Loading -> PageState.Loading
                PersonState.RulesUnavailable -> PageState.RulesUnavailable
                is PersonState.NotFound -> PageState.Ready(PersonUi.NotFound, state.offline)
                is PersonState.Ready -> PageState.Ready(present(state, zone), state.offline)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    private val gate = MutableStateFlow<Flow<Boolean?>?>(null)

    /**
     * "Edit profile" (true) or "View full profile" with "View only" (false); null until known (iOS `editButton`,
     * `canOpenEditProfile`; known issue #150, P226).
     */
    val canEdit: StateFlow<Boolean?> = gate
        .flatMapLatest { it ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(session: Session, shared: SessionDataViewModel, id: String) {
        if (source.value != null) return
        val people = peopleData(session, shared, config, this)
        source.value = people.person(id) to session.timeZone
        gate.value = editGate(EditUserData(shared.engine, shared.listener, session, people, shared.organization(session)).state(id, payHistory = false))
    }

    private fun present(state: PersonState.Ready, zone: String): PersonUi.Ready {
        val p = state.person
        return PersonUi.Ready(
            name = nameOf(p),
            initials = initialsOf(p),
            levelLabel = state.levelLabel,
            ghostBadge = state.ghostBadge,
            passwordSet = (p["passwordSet"] as? JsonPrimitive)?.content == "true",
            segment = segmentOf(state.segment),
            ghost = (p["ghost"] as? JsonPrimitive)?.content == "true",
            email = p.text("email").orEmpty(),
            mobile = p.text("mobileNumber")?.trim().orEmpty(),
            lastActive = (p["lastSeenAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { lastActive(it.toLong(), zone) },
            trade = state.trade,
            pay = state.pay,
            lineManager = state.lineManager,
            qualifications = state.qualifications?.map(::qualificationUi)?.sortedBy { it.name.lowercase(Locale.UK) },
            photoUrl = state.photoUrl,
        )
    }

    companion object {
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

        /** iOS `LastActiveText`: "24 Nov 2026 at 14:05" in the organisation's zone, never the phone's. */
        internal fun lastActive(ms: Long, zone: String): String? = runCatching {
            val at = Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone))
            "${at.format(dayFormat)} at ${at.format(timeFormat)}"
        }.getOrNull()

        internal fun qualificationUi(q: ProfileQualification) = QualificationUi(
            id = q.id,
            name = q.name,
            expiry = q.expiryDayKey?.let { runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull() },
            tone = q.tone,
            certificateUrl = q.certificateUrl,
        )
    }
}

internal fun segmentOf(key: String): RosterSegment = RosterSegment.entries.firstOrNull { it.key == key } ?: RosterSegment.Pending

internal fun rowUi(row: RosterRow): PersonRowUi {
    val p = row.person
    return PersonRowUi(
        id = p.text("id").orEmpty(),
        name = nameOf(p),
        initials = initialsOf(p),
        email = p.text("email").orEmpty(),
        ghostBadge = row.ghostBadge,
        segment = segmentOf(row.segment),
        // As iOS rows (`if displayTradeType != "—"`): the rulebook's "no trade" is not shown on a list row.
        trade = row.trade.takeUnless { it == NO_TRADE },
        mobile = p.text("mobileNumber")?.trim()?.ifEmpty { null },
        isActive = (p["isActive"] as? JsonPrimitive)?.content != "false",
        passwordSet = (p["passwordSet"] as? JsonPrimitive)?.content == "true",
    )
}

/** A notice's person: the parsed row's `id` and [nameOf]. */
internal fun noticePersonOf(p: JsonObject): NoticePerson = NoticePerson(p.text("id")?.trim().orEmpty(), nameOf(p))

/** The reader's display name, else the email (iOS `fullName` / email fallback). Display only. */
internal fun nameOf(p: JsonObject): String =
    p.text("displayName")?.trim()?.ifEmpty { null } ?: p.text("email")?.trim()?.ifEmpty { null } ?: "—"

/** First letters of first name and surname; the email's first letter when there is no name (iOS row avatars). */
internal fun initialsOf(p: JsonObject): String {
    val letters = listOfNotNull(p.text("firstName")?.trim()?.firstOrNull(), p.text("surname")?.trim()?.firstOrNull())
    if (letters.isNotEmpty()) return letters.joinToString("").uppercase()
    return p.text("email")?.trim()?.firstOrNull()?.uppercase() ?: "?"
}

/** `staffTradeLabel`'s answer for a person with no trade (iOS rows compare with the same "—"). */
private const val NO_TRADE = "\u2014"
