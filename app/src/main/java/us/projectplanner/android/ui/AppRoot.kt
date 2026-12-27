package us.projectplanner.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import us.projectplanner.android.ui.components.LocalAskingAgain
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.clearOfTheSides
import us.projectplanner.android.ui.jobedit.QuickCreateViewModel
import us.projectplanner.android.ui.leave.AnnualLeaveViewModel
import us.projectplanner.android.ui.leave.LeaveDecisionsViewModel
import us.projectplanner.android.ui.materials.WholesalersViewModel
import us.projectplanner.android.ui.nav.startsAgainOnTab
import us.projectplanner.android.ui.shell.BookingToastHost
import us.projectplanner.android.ui.dates.LocalOrganizationCalendar
import us.projectplanner.android.ui.dates.organizationCalendar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.booking.ReplaceQuestionHost
import us.projectplanner.android.ui.offline.LateRefusalAlertHost
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.ui.applock.AppLockMainWindowCover
import us.projectplanner.android.ui.applock.AppLockOverlayHost
import us.projectplanner.android.ui.applock.AppLockViewModel
import us.projectplanner.android.ui.applock.HeldUntilFirstUnlock
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.AppLockSignInOfferHost
import us.projectplanner.android.ui.auth.PasswordResetScreen
import us.projectplanner.android.ui.auth.SignInScreen
import us.projectplanner.android.ui.auth.SignInViewModel
import us.projectplanner.android.data.SignedInUser
import us.projectplanner.android.ui.gates.AccountDeactivatedGate
import us.projectplanner.android.ui.gates.AccountUnreadableScreen
import us.projectplanner.android.ui.gates.CompanyClosedGate
import us.projectplanner.android.ui.gates.NoOrganisationGate
import us.projectplanner.android.ui.gates.OrganizationDeletedGate
import us.projectplanner.android.ui.gates.SubscriptionLapsedGate
import us.projectplanner.android.ui.subcontractors.SubcontractorsViewModel
import us.projectplanner.android.ui.switchorg.OtherOrganisationsViewModel
import us.projectplanner.android.ui.switchorg.SwitchOrganisationScreen
import us.projectplanner.android.ui.switchorg.SwitchOrganisationViewModel
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusalHost
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusalViewModel
import us.projectplanner.android.ui.gates.ForcedUpdateScreen
import us.projectplanner.android.ui.gates.OpeningScreen
import us.projectplanner.android.ui.gates.OrganizationNotFoundScreen
import us.projectplanner.android.ui.gates.SigningOutCover
import us.projectplanner.android.ui.gates.SigningOutScreen
import us.projectplanner.android.ui.home.HomeCardsViewModel
import us.projectplanner.android.ui.home.HomeScreen
import us.projectplanner.android.ui.legal.LegalTermsScreen
import us.projectplanner.android.ui.session.ForcedUpdateViewModel
import us.projectplanner.android.ui.session.SessionUi
import us.projectplanner.android.ui.session.ClearSessionViewModels
import us.projectplanner.android.ui.session.ReturnToPlace
import us.projectplanner.android.ui.session.rememberOpenPlace
import us.projectplanner.android.ui.session.SessionViewModelScope
import us.projectplanner.android.ui.session.sessionScopeKey
import us.projectplanner.android.ui.session.SessionViewModel
import us.projectplanner.android.ui.settings.GateDeleteMyAccountScreen
import us.projectplanner.android.ui.settings.SettingsScreen
import us.projectplanner.android.ui.startup.EngineFailedScreen
import us.projectplanner.android.ui.startup.CheckingScreen
import us.projectplanner.android.ui.startup.StartingScreen
import us.projectplanner.android.ui.startup.StartupViewModel
import us.projectplanner.android.ui.startup.UnsupportedPhoneScreen
import us.projectplanner.android.ui.leave.AnnualLeaveScreen
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.tabs.MainTabs
import us.projectplanner.android.ui.push.AppIconNumberHost
import us.projectplanner.android.ui.push.DropPushTaps
import us.projectplanner.android.ui.push.NotificationPermissionPrompt
import us.projectplanner.android.ui.push.PushTapRouting
import us.projectplanner.android.ui.reminders.LocalRemindersHost
import us.projectplanner.android.ui.offline.LocalSignOutQueue
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.offline.OfflineSyncViewModel
import us.projectplanner.android.ui.offline.OfflineFrame
import us.projectplanner.android.ui.offline.NotSyncedHost
import us.projectplanner.android.ui.nav.MenuViewModel
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.help.HelpScreen
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.materials.WholesalersScreen
import us.projectplanner.android.ui.people.LateInvitationAlertHost
import us.projectplanner.android.ui.people.RosterScreen
import us.projectplanner.android.ui.people.RosterViewModel
import us.projectplanner.android.ui.people.UserDeleteNoticeHost
import us.projectplanner.android.ui.subcontractors.SubcontractorsScreen
import us.projectplanner.android.ui.tabs.TabBarViewModel
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.PageRegistry
import us.projectplanner.android.ui.works.WorksKind
import us.projectplanner.android.ui.works.WorksListScreen
import us.projectplanner.android.ui.components.LocalAskAgain
import java.util.UUID
import us.projectplanner.android.data.LateReason
import androidx.compose.runtime.snapshotFlow
import us.projectplanner.android.ui.nav.saysWhatFailedOnTab

/**
 * The gates, in iOS `ProjectPlannerRootView` order: the rules engine, then the forced update over everything (signed
 * in or out), then sign-in, then deactivated → organisation deleted → subscription lapsed → no organisation → Home.
 *
 * Then the customer terms (`legalPackNeedsAcceptance`, iOS `PolicyAcceptanceView`) before Home.
 *
 * Each gate's Switch organisation opens the switcher (parity A8); a switch reopens the session, so every gate runs again.
 *
 * A locked company, or the person's second trial (`trialLoginBlockMessage`, P13), comes before them all: it signs the
 * person out and the sign-in page says why, as iOS `rejectTrialBlockedOrganizationIfNeeded`. Somebody who belongs to another
 * company too stays signed in and gets the sentence with Switch organisation ([CompanyClosedGate]).
 */
@Composable
fun AppRoot(startup: StartupViewModel = hiltViewModel()) {
    val state by startup.engineState.collectAsStateWithLifecycle()
    when (state) {
        EngineState.Starting -> StartingScreen()
        is EngineState.Unsupported -> UnsupportedPhoneScreen(onRetry = startup::retry)
        is EngineState.Failed -> EngineFailedScreen(onRetry = startup::retry)
        is EngineState.Ready -> Box(Modifier.fillMaxSize()) {
            val session: SessionViewModel = hiltViewModel()
            val appLock: AppLockViewModel = hiltViewModel()
            val lock by appLock.state.collectAsStateWithLifecycle()
            // While the lock or the privacy cover is up, the app's own dialogs and sheets that can open by themselves
            // wait (`LocalAppLockCovering`), so none is added above the lock's window.
            // The main window itself is also covered then, so nothing shows through while the lock's window is replaced.
            CompositionLocalProvider(LocalAppLockCovering provides lock.covering) {
                AppLockMainWindowCover(lock.covering) {
                    // On its side the phone's camera and Android's three buttons stand beside the pages, never over them.
                    Box(Modifier.fillMaxSize().background(PPInk.Page).clearOfTheSides()) {
                        SessionRoot(session, lockFor = lock.uid)
                        ForcedUpdateOverlay()
                        // A booking write refused after its wait ran out (iOS's app-wide "Change not saved").
                        LateRefusalAlertHost()
                        ReplaceQuestionHost()
                    }
                }
            }
            // Over the app while someone is signed in, gates and the forced update included (iOS's lock window sits at
            // alert + 1, above the root view's whole ZStack).
            val signingOut by session.signingOut.collectAsStateWithLifecycle()
            AppLockOverlayHost(onSignOut = session::signOut, signingOut = signingOut, viewModel = appLock)
        }
    }
}

@Composable
private fun ForcedUpdateOverlay(viewModel: ForcedUpdateViewModel = hiltViewModel()) {
    val update by viewModel.update.collectAsStateWithLifecycle()
    update?.let {
        // Back must not reach the screens underneath either.
        BackHandler {}
        ForcedUpdateScreen(it.words)
    }
}

@Composable
private fun SessionRoot(viewModel: SessionViewModel, lockFor: String?, sync: OfflineSyncViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val open = (ui as? SessionUi.SignedIn)?.gate is SessionGate.Open
    // A switch clears the old organisation's view models too (iOS discards every store before it bootstraps again).
    // The gate on screen keeps its own scope (its view models are made before this clears).
    val gateScope = (ui as? SessionUi.SignedIn)?.let { gateScopeKey(it.user.uid, it.gate) }
    if (!open && ui != SessionUi.Checking) ClearSessionViewModels(keep = gateScope)
    // Every sign-out button counts the changes a sign-out would discard (iOS `SignOutConfirmation`).
    CompositionLocalProvider(LocalSignOutQueue provides sync.signOutQueue) { SessionScreens(ui, lockFor, viewModel, sync) }
}

/**
 * [SessionUi.Checking]: somebody's account is being opened. As the app opens, or after sign-in, on the dark ground of the page
 * before it ([CheckingScreen]). Opened again over a page of somebody signed in (the terms accepted, "Try again"), which is pale,
 * on a pale one ([OpeningScreen]), so nothing flashes dark. Composed whatever [ui] is, to know what was up; it draws only then.
 * What was up is kept when the phone turns, but not into the next [run]: opened again after Android closed it, the app starts dark.
 */
@Composable
internal fun OpeningAccount(ui: SessionUi, run: String = ThisRun) {
    var signedInDuring by rememberSaveable { mutableStateOf<String?>(null) }
    SideEffect {
        when (ui) {
            is SessionUi.SignedIn -> signedInDuring = run
            SessionUi.SignedOut -> signedInDuring = null
            SessionUi.Checking, SessionUi.Switching -> Unit
        }
    }
    if (ui == SessionUi.Checking) {
        if (signedInDuring == run) OpeningScreen() else CheckingScreen()
    }
}

/** This run of the app, for what is kept over a turned phone and not over the app being closed. */
private val ThisRun = UUID.randomUUID().toString()

@Composable
private fun SessionScreens(ui: SessionUi, lockFor: String?, viewModel: SessionViewModel, sync: OfflineSyncViewModel) {
    OpeningAccount(ui)
    when (val s = ui) {
        SessionUi.Checking -> Unit
        SessionUi.Switching -> OpeningScreen(switching = true)
        SessionUi.SignedOut -> {
            DropPushTaps()
            SignedOutFlow()
        }
        is SessionUi.SignedIn -> {
            val signingOut by viewModel.signingOut.collectAsStateWithLifecycle()
            SignedInApp(s.user.uid, lockIsTheirs = lockFor == s.user.uid, signingOut) { SignedInScreens(s, viewModel, sync) }
        }
    }
}

/**
 * [screens], all that [uid] has open, with what is said over every page and gate of it. Nothing of the company is drawn before
 * the first unlock, the gates' own pages and questions included, nor while somebody signs out: the lock lets go a moment before
 * the session says so.
 */
@Composable
internal fun SignedInApp(
    uid: String, lockIsTheirs: Boolean, signingOut: Boolean, refusals: UnreadSwitchRefusalViewModel = hiltViewModel(key = "switch.refusal"), screens: @Composable () -> Unit,
) = HeldUntilFirstUnlock(lockIsTheirs, signingOut = { SigningOutScreen() }) {
    screens()
    UnreadSwitchRefusalHost(uid, refusals)
    if (signingOut) SigningOutCover()
}

@Composable
private fun SignedInScreens(s: SessionUi.SignedIn, viewModel: SessionViewModel, sync: OfflineSyncViewModel) {
    when (val gate = s.gate) {
        SessionGate.RulesUnavailable -> EngineFailedScreen(onRetry = viewModel::retry)
        is SessionGate.Unreadable -> when (val company = gate.organizationId) {
            null -> AccountUnreadableScreen(onRetry = viewModel::retry, onSignOut = viewModel::signOut)
            // The company could not be read, or refuses them: another of theirs can be opened instead.
            else -> GateWithSwitch(s.user, gate, company) { switch, _ ->
                AccountUnreadableScreen(onRetry = viewModel::retry, onSignOut = viewModel::signOut, onSwitch = switch.takeIf { belongsElsewhere(s.user.uid, company) == true })
            }
        }
        // RULEBOOK §14 (P265): the rulebook's words when another company may not be opened, with Try again, and
        // Switch organisation so a person offline with a remembered other company can go back to another one; Delete my
        // account under Sign Out, as iOS `CompanyOpeningView`.
        is SessionGate.OrganizationRefused -> GateWithSwitch(s.user, gate, gate.organizationId) { switch, delete ->
            AccountUnreadableScreen(onRetry = viewModel::retry, onSignOut = viewModel::signOut, message = gate.message, onSwitch = switch, onDelete = delete)
        }
        // iOS shows the deactivated company's list without that company (`excludedOrganizationId`).
        is SessionGate.Deactivated -> GateWithSwitch(s.user, gate, gate.organizationId, excludedId = gate.organizationId) { switch, delete ->
            AccountDeactivatedGate(belongsElsewhere(s.user.uid, gate.organizationId), onSwitch = switch, onSignOut = viewModel::signOut, onDelete = delete)
        }
        // RULEBOOK §20: Sign out, and Switch organisation, only; never Delete my account (iOS `showsDeleteAccount: false`).
        is SessionGate.OrganizationDeleted -> GateWithSwitch(s.user, gate, gate.organizationId, activeName = gate.organizationName) { switch, _ ->
            OrganizationDeletedGate(
                gate.organizationName, gate.message, belongsElsewhere(s.user.uid, gate.organizationId), onSwitch = switch, onSignOut = viewModel::signOut,
            )
        }
        is SessionGate.SubscriptionLapsed -> GateWithSwitch(s.user, gate, gate.organizationId) { switch, delete ->
            SubscriptionLapsedGate(gate.message, onSwitch = switch, onSignOut = viewModel::signOut, onDelete = delete)
        }
        // Only for somebody with another company: anybody else is signed out and told why there (`SessionViewModel`).
        is SessionGate.TrialBlocked -> GateWithSwitch(s.user, gate, gate.organizationId) { switch, _ ->
            CompanyClosedGate(gate.message, onSwitch = switch, onSignOut = viewModel::signOut)
        }
        // The company that is not there is left off the list, as the deactivated one is.
        is SessionGate.OrganizationNotFound -> GateWithSwitch(s.user, gate, gate.organizationId, excludedId = gate.organizationId) { switch, _ ->
            OrganizationNotFoundScreen(
                onRetry = viewModel::retry, onSignOut = viewModel::signOut, onSwitch = switch.takeIf { belongsElsewhere(s.user.uid, gate.organizationId) == true },
            )
        }
        SessionGate.NoOrganization -> GateWithSwitch(s.user, gate, null) { switch, delete ->
            NoOrganisationGate(onSwitch = switch, onSignOut = viewModel::signOut, onDelete = delete)
        }
        is SessionGate.LegalTerms -> GateWithDelete(s.user, gate) { delete, switch ->
            LegalTermsScreen(
                session = gate.session,
                isSuperAdmin = gate.isSuperAdmin,
                onAccepted = viewModel::retry,
                onSignOut = viewModel::signOut,
                onDeleteAccount = delete,
                onSwitchOrganisation = switch,
            )
        }
        is SessionGate.Open -> MainNavigation(gate.session, s.access, sync, onSignOut = viewModel::signOut)
    }
}

/**
 * Whether the person belongs to a company other than the gate's, [organizationId] ([OtherOrganisationsViewModel]); null while
 * that is read. Inside a [GateWithSwitch], whose scope its view model lives in.
 */
@Composable
private fun belongsElsewhere(uid: String, organizationId: String): Boolean? {
    val others: OtherOrganisationsViewModel = hiltViewModel(key = "gate.others")
    LaunchedEffect(others) { others.load(uid, organizationId) }
    val hasOther by others.hasOther.collectAsStateWithLifecycle()
    return hasOther
}

/**
 * The view-model scope of a gate that offers Switch organisation ([GateWithSwitch]): the person, the gate and its
 * organisation. Null for any other screen.
 */
private fun gateScopeKey(uid: String, gate: SessionGate): String? = when (gate) {
    is SessionGate.Deactivated -> "deactivated/${gate.organizationId}"
    is SessionGate.OrganizationDeleted -> "deleted/${gate.organizationId}"
    is SessionGate.SubscriptionLapsed -> "lapsed/${gate.organizationId}"
    is SessionGate.OrganizationRefused -> "refused/${gate.organizationId}"
    is SessionGate.TrialBlocked -> "closed/${gate.organizationId}"
    is SessionGate.OrganizationNotFound -> "notFound/${gate.organizationId}"
    is SessionGate.Unreadable -> gate.organizationId?.let { "unreadable/$it" }
    SessionGate.NoOrganization -> "noOrganisation/"
    is SessionGate.LegalTerms -> "legalTerms/${gate.session.organizationId}"
    else -> null
}?.let { "gate/$uid/$it" }

/**
 * A gate with iOS's Switch organisation sheet ("Close" on the leading side) and its Delete my account sheet (parity
 * A22): [content] gets the actions that open them.
 * Its view models (the sheet's, the gate's "another organisation" check) live in the gate's own [SessionViewModelScope]
 * ([gateScopeKey]), so they are cleared when the gate leaves the screen; a chosen company reopens the session through
 * [us.projectplanner.android.data.OrganizationSwitcher], so every gate runs again for it.
 */
@Composable
private fun GateWithSwitch(
    user: SignedInUser,
    gate: SessionGate,
    organizationId: String?,
    activeName: String? = null,
    excludedId: String? = null,
    content: @Composable (openSwitch: () -> Unit, openDelete: () -> Unit) -> Unit,
) {
    val scope = checkNotNull(gateScopeKey(user.uid, gate)) { "Not a gate with Switch organisation" }
    SessionViewModelScope(key = scope) {
        var showing by rememberSaveable { mutableStateOf(false) }
        var deleting by rememberSaveable { mutableStateOf(false) }
        if (deleting) {
            BackHandler { deleting = false }
            GateDeleteMyAccountScreen(user.uid, hiltViewModel(key = "gate.delete"), onClose = { deleting = false })
        } else if (showing) {
            BackHandler { showing = false }
            val vm: SwitchOrganisationViewModel = hiltViewModel(key = "gate.switch")
            // On the deactivated gate the company is left off; elsewhere it is the open ("Active") one.
            val active = organizationId?.takeIf { excludedId == null }
            SwitchOrganisationScreen(vm, user.uid, active, activeName, excludedId, onClose = { showing = false })
        }
        // iOS opens both as sheets: the gate's page under them stays as it was left.
        PageUnderSheet(covered = deleting || showing) { content({ showing = true }, { deleting = true }) }
    }
}

/**
 * The customer terms gate's Delete my account and Switch organisation (iOS `PolicyAcceptanceView` →
 * `GateAccountActions(idPrefix: "policyAcceptance")` with its defaults): [content] gets the actions that open them.
 * Switch organisation opens the same page as [GateWithSwitch]'s, with the terms gate's company as the open ("Active")
 * one (iOS's `SwitchOrganisationView` marks the session's company). Their view models live in the gate's own
 * [SessionViewModelScope] ([gateScopeKey]) for as long as the gate shows, as in [GateWithSwitch], so leaving the page
 * and coming back finds the same page (and a press still being sent).
 */
@Composable
private fun GateWithDelete(
    user: SignedInUser,
    gate: SessionGate.LegalTerms,
    content: @Composable (openDelete: () -> Unit, openSwitch: () -> Unit) -> Unit,
) {
    val scope = checkNotNull(gateScopeKey(user.uid, gate)) { "Not a gate with Delete my account" }
    // The terms page keeps the view model it had before (the screen's own owner); only the delete and switch pages' are the gate's.
    val outer = checkNotNull(LocalViewModelStoreOwner.current) { "No ViewModelStoreOwner" }
    SessionViewModelScope(key = scope) {
        var deleting by rememberSaveable { mutableStateOf(false) }
        var switching by rememberSaveable { mutableStateOf(false) }
        if (deleting) {
            BackHandler { deleting = false }
            GateDeleteMyAccountScreen(user.uid, hiltViewModel(key = "gate.delete"), onClose = { deleting = false })
        } else if (switching) {
            BackHandler { switching = false }
            val vm: SwitchOrganisationViewModel = hiltViewModel(key = "gate.switch")
            SwitchOrganisationScreen(vm, user.uid, gate.session.organizationId, gate.session.organizationName, onClose = { switching = false })
        }
        PageUnderSheet(covered = deleting || switching) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides outer) { content({ deleting = true }, { switching = true }) }
        }
    }
}

@Composable
private fun SignedOutFlow(viewModel: SignInViewModel = hiltViewModel()) {
    var resetting by rememberSaveable { mutableStateOf(false) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    if (resetting) {
        PasswordResetScreen(viewModel, initialEmail = ui.email, onClose = { resetting = false })
    }
    PageUnderSheet(covered = resetting) {
        SignInScreen(viewModel, onForgotPassword = { viewModel.startReset(); resetting = true })
    }
}

@Composable
private fun MainNavigation(session: Session, access: Int, sync: OfflineSyncViewModel, onSignOut: () -> Unit) {
    // Every day picker under here draws the organisation's calendar in its zone (known issue #135), never the phone's.
    val context = LocalContext.current
    val orgCalendar = remember(session.timeZone) { organizationCalendar(context, session.timeZone) }
    // The tab and the open pages come back after a change of access that took nothing away (iOS `ContentView.selectedTab`).
    val place = rememberOpenPlace(session, access)
    // "Couldn't load the rules — try again" on any page or sheet under here has this to tap.
    val askAgain: ConnectionRefreshViewModel = hiltViewModel(key = "page.askAgain")
    val askNow = remember(askAgain) { { askAgain.refresh() } }
    CompositionLocalProvider(LocalOrganizationCalendar provides orgCalendar, LocalAskAgain provides askNow, LocalAskingAgain provides askAgain.refreshing) {
        // Tab view models belong to this person in this organisation and are cleared when the session ends.
        SessionViewModelScope(key = sessionScopeKey(session, access)) {
            var tab by place::tab
            val menuModel: MenuViewModel = hiltViewModel(key = "menu")
            LaunchedEffect(session) { menuModel.open(session) }
            val menu by menuModel.state.collectAsStateWithLifecycle()
            // The bar's order on this phone for this account (iOS `syncMovableTabOrderWithCurrentPermissions`): merged
            // with the rulebook's pages each time they answer, never wiped while they haven't.
            val tabBar: TabBarViewModel = hiltViewModel(key = "tabBar")
            val pages = (menu as? MenuState.Ready)?.pages
            LaunchedEffect(session.uid, pages) { pages?.let { tabBar.sync(session.uid, it) } }
            val tabOrder by tabBar.order.collectAsStateWithLifecycle()
            val resetOutcome by tabBar.reset.collectAsStateWithLifecycle()
            // The Main Menu's "Quick create" Project / Small work tiles (`canCreateJob`, A40).
            val quickCreateModel: QuickCreateViewModel = hiltViewModel(key = "quickCreate")
            val sessionData: SessionDataViewModel = hiltViewModel()
            LaunchedEffect(session) { quickCreateModel.open(session, sessionData) }
            // Which tab is open: what a tab that was left could not save is said over the app.
            LaunchedEffect(sessionData, place) { snapshotFlow { place.tab }.collect { sessionData.openPages.nowOnTab(it.name) } }
            // The More rows' details (`mainMenuRowDetails`) from the session's own lists.
            LaunchedEffect(session) { menuModel.openDetails(session, sessionData) }
            val menuRefresher: ConnectionRefreshViewModel = hiltViewModel(key = "menu.refresh")
            val quickCreate by quickCreateModel.kinds.collectAsStateWithLifecycle()
            val syncUi by sync.ui.collectAsStateWithLifecycle()
            val pendingSyncLabel by sync.pendingSyncLabel.collectAsStateWithLifecycle()
            val lastUpdated by sync.lastUpdated.collectAsStateWithLifecycle()
            // "Not synced" shows this account's records, its days in the organisation's zone.
            LaunchedEffect(session.uid, session.timeZone, session.organizationId) { sync.showAccount(session.uid, session.timeZone, session.organizationId) }
            OfflineFrame(
                ui = syncUi,
                pendingSyncLabel = pendingSyncLabel,
                onRetryNow = sync::retryNow,
                onRetry = sync::retry,
                onDiscard = sync::discard,
                onAcknowledge = sync::acknowledge,
                onUndo = sync::undo,
                onOpenNotSynced = sync::openNotSynced,
                lastUpdated = lastUpdated,
                onlineOnly = sync::onlineOnly,
            ) {
                PageHost(
                    selectTab = { name -> MainTab.entries.firstOrNull { it.name == name }?.let { tab = it } },
                    // iOS keeps the bar under a page pushed inside the open tab (Settings' pages); any other page covers it.
                    insideTab = { pages -> pages.all(tab::pushes) },
                    onPages = { pages -> place.at(session, access, pages); sessionData.openPages.now(pages()) },
                    tabs = { insidePage ->
                        val nav = LocalNavigator.current
                        val home = { tab = MainTab.Home }
                        val visit = tabVisits(tab)
                        var menuPicks by rememberSaveable { mutableIntStateOf(0) }
                        // Annual leave, Wholesalers and Sub contractors are built anew when chosen again while open too (iOS
                        // `tabRebuildsAtRootWhenReselected`); Operatives and Managers only close their pages.
                        var barPicks by rememberSaveable { mutableIntStateOf(0) }
                        val rebuilt = "$visit.$menuPicks.$barPicks"
                        MainTabs(
                            selected = tab,
                            // iOS `selectTab`: closes the tab's open pages, asking first when one has an unsaved draft.
                            onSelect = { chosen ->
                                if (chosen == tab) barPicks++
                                nav.showTab(chosen.name)
                            },
                            onMenuSelect = { chosen ->
                                if (chosen == tab) menuPicks++
                                nav.showTab(chosen.name)
                            },
                            menu = menu,
                            onMenuRetry = menuModel::retry,
                            order = tabOrder,
                            onSwap = { source, destination -> pages?.let { tabBar.swap(session.uid, it, source, destination) } },
                            resetOutcome = resetOutcome,
                            onResetPassword = { tabBar.resetPassword(session.email) },
                            onDismissReset = tabBar::dismissReset,
                            onSignOut = onSignOut,
                            quickCreate = quickCreate,
                            details = menuModel.details,
                            onDetailsRetry = { menuRefresher.refresh(menuModel::retryDetails) },
                            insidePage = insidePage,
                        ) { shown ->
                            val late = { why: LateReason -> sessionData.lateRefusals.refusedFor(session, why) }
                            // A role tab's back arrow goes Home, as iOS's tab pages post `goBackToPreviousTab`.
                            when (shown) {
                                MainTab.Home -> HomeScreen(session, hiltViewModel(), extras = hiltViewModel<HomeCardsViewModel>().saysWhatFailedOnTab(shown.name, sessionData.openPages, late))
                                MainTab.Projects ->
                                    WorksListScreen(WorksKind.Projects, session, hiltViewModel(), hiltViewModel(key = "works.projects"), onBack = home, visit = visit, menuPicks = menuPicks)
                                MainTab.SmallWorks ->
                                    WorksListScreen(WorksKind.SmallWorks, session, hiltViewModel(), hiltViewModel(key = "works.smallWorks"), onBack = home, visit = visit, menuPicks = menuPicks)
                                MainTab.Operatives, MainTab.Managers -> {
                                    val kind = if (shown == MainTab.Managers) "managers" else "operatives"
                                    RosterScreen(
                                        session, hiltViewModel(), hiltViewModel<RosterViewModel>(key = "tab.$kind").startsAgainOnTab(sessionData.openPages, "$visit"), kind, onBack = home,
                                        onPerson = { nav.open(Routes.PERSON, "id" to it) },
                                        // iOS `OperativesView`'s "+" (`AddUserView(mode: .managerAddingOperative)`); `ManagersView` has none.
                                        onAdd = if (shown == MainTab.Operatives) ({ nav.open(Routes.ADD_USER, "mode" to "operative") }) else null,
                                    )
                                }
                                MainTab.AnnualLeave -> AnnualLeaveScreen(
                                    session, hiltViewModel(),
                                    hiltViewModel<AnnualLeaveViewModel>(key = "leave").startsAgainOnTab(sessionData.openPages, rebuilt).saysWhatFailedOnTab(shown.name, sessionData.openPages, late),
                                    decisionsViewModel = hiltViewModel<LeaveDecisionsViewModel>(key = "leave.decisions").startsAgainOnTab(sessionData.openPages, rebuilt)
                                        .saysWhatFailedOnTab(shown.name, sessionData.openPages, late),
                                    onBack = home,
                                )
                                MainTab.Wholesalers -> WholesalersScreen(
                                    session, hiltViewModel(),
                                    hiltViewModel<WholesalersViewModel>(key = "tab.wholesalers").startsAgainOnTab(sessionData.openPages, rebuilt).saysWhatFailedOnTab(shown.name, sessionData.openPages, late),
                                    onBack = home,
                                    onWholesaler = { nav.open(Routes.WHOLESALER, "id" to it) },
                                )
                                MainTab.SubContractors -> SubcontractorsScreen(
                                    session, hiltViewModel(),
                                    hiltViewModel<SubcontractorsViewModel>(key = "tab.subcontractors").startsAgainOnTab(sessionData.openPages, rebuilt).saysWhatFailedOnTab(shown.name, sessionData.openPages, late),
                                    onBack = home,
                                    onFirm = { nav.open(Routes.SUBCONTRACTOR, "id" to it) },
                                )
                                MainTab.Settings -> SettingsScreen(session, onSignOut = onSignOut)
                                MainTab.Help -> HelpScreen(onBack = home, glassBack = true)
                            }
                        }
                    },
                    page = { page -> PageRegistry(page, session, onSignOut) },
                    always = {
                        ReturnToPlace(place, session, sessionData.engine)
                        DataCheckHost(session)
                        PushTapRouting(session)
                        AppIconNumberHost(session)
                        LocalRemindersHost(session)
                        NotSyncedHost(sync)
                        LateInvitationAlertHost(session)
                        UserDeleteNoticeHost(session)
                    },
                )
                NotificationPermissionPrompt()
                // Once per person on this phone, after a password sign-in (iOS's sheet on `ContentView`, parity A6).
                AppLockSignInOfferHost()
                // An operative's green "booked" toast over every tab and page (iOS `ContentView`'s top overlay, parity A9).
                BookingToastHost(session)
            }
        }
    }
}

/**
 * How many times the open tab has changed. The iPhone builds a tab's screen anew each time the tab is chosen
 * (`ContentView.mainTabContent` is a `switch`); a page opened over the tab and closed again is the same visit.
 */
@Composable
internal fun tabVisits(tab: MainTab): Int {
    var visits by rememberSaveable { mutableIntStateOf(0) }
    var counted by rememberSaveable { mutableStateOf(tab) }
    if (counted != tab) {
        counted = tab
        visits++
    }
    return visits
}

/**
 * Starts the session's silent data check (RULEBOOK §27, parity A25; iOS `DataParityMonitor.listenersAttached` and
 * `appBecameActive`): the "open" check once the listeners have had time to load, the timer, and the "foreground" check
 * when the app comes back (started again after it was stopped). Draws nothing.
 */
@Composable
private fun DataCheckHost(session: Session) {
    val shared: SessionDataViewModel = hiltViewModel()
    val monitor = remember(session) { shared.dataCheck(session) }
    LaunchedEffect(monitor) { monitor.start() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, monitor) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> monitor.foregroundChanged(true)
                Lifecycle.Event.ON_STOP -> monitor.foregroundChanged(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}
