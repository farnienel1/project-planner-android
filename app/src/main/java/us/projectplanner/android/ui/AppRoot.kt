package us.projectplanner.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.ui.auth.PasswordResetScreen
import us.projectplanner.android.ui.auth.SignInScreen
import us.projectplanner.android.ui.auth.SignInViewModel
import us.projectplanner.android.ui.gates.AccountUnreadableScreen
import us.projectplanner.android.ui.gates.ForcedUpdateScreen
import us.projectplanner.android.ui.gates.GateScreen
import us.projectplanner.android.ui.gates.OpeningScreen
import us.projectplanner.android.ui.home.HomeScreen
import us.projectplanner.android.ui.legal.LegalTermsScreen
import us.projectplanner.android.ui.session.ForcedUpdateViewModel
import us.projectplanner.android.ui.session.SessionUi
import us.projectplanner.android.ui.session.ClearSessionViewModels
import us.projectplanner.android.ui.session.SessionViewModelScope
import us.projectplanner.android.ui.session.SessionViewModel
import us.projectplanner.android.ui.settings.SettingsScreen
import us.projectplanner.android.ui.startup.EngineFailedScreen
import us.projectplanner.android.ui.startup.StartingScreen
import us.projectplanner.android.ui.startup.StartupViewModel
import us.projectplanner.android.ui.startup.UnsupportedPhoneScreen
import us.projectplanner.android.ui.leave.AnnualLeaveScreen
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.tabs.MainTabs
import us.projectplanner.android.ui.push.DropPushTaps
import us.projectplanner.android.ui.push.NotificationPermissionPrompt
import us.projectplanner.android.ui.push.PushTapRouting
import us.projectplanner.android.ui.offline.LocalSignOutQueue
import us.projectplanner.android.ui.offline.OfflineSyncViewModel
import us.projectplanner.android.ui.offline.OfflineFrame
import us.projectplanner.android.ui.nav.MenuViewModel
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.PageRegistry
import us.projectplanner.android.ui.works.WorksKind
import us.projectplanner.android.ui.works.WorksListScreen

/**
 * The gates, in iOS `ProjectPlannerRootView` order: the rules engine, then the forced update over everything (signed
 * in or out), then sign-in, then deactivated → organisation deleted → subscription lapsed → no organisation → Home.
 *
 * Then the customer terms (`legalPackNeedsAcceptance`, iOS `PolicyAcceptanceView`) before Home.
 *
 * Not here yet (docs/HANDOVER.md): iOS's second-trial block (`rejectTrialBlockedOrganizationIfNeeded`), which is
 * Swift-only and needs a rulebook export first (proposal P13).
 */
@Composable
fun AppRoot(startup: StartupViewModel = hiltViewModel()) {
    val state by startup.engineState.collectAsStateWithLifecycle()
    when (state) {
        EngineState.Starting -> StartingScreen()
        is EngineState.Unsupported -> UnsupportedPhoneScreen()
        is EngineState.Failed -> EngineFailedScreen(onRetry = startup::retry)
        is EngineState.Ready -> Box(Modifier.fillMaxSize()) {
            SessionRoot()
            ForcedUpdateOverlay()
        }
    }
}

@Composable
private fun ForcedUpdateOverlay(viewModel: ForcedUpdateViewModel = hiltViewModel()) {
    val required by viewModel.updateRequired.collectAsStateWithLifecycle()
    if (required) {
        // Back must not reach the screens underneath either.
        BackHandler {}
        ForcedUpdateScreen()
    }
}

@Composable
private fun SessionRoot(viewModel: SessionViewModel = hiltViewModel(), sync: OfflineSyncViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val open = (ui as? SessionUi.SignedIn)?.gate is SessionGate.Open
    if (!open && ui != SessionUi.Checking) ClearSessionViewModels()
    // Every sign-out button counts the changes a sign-out would discard (iOS `SignOutConfirmation`).
    CompositionLocalProvider(LocalSignOutQueue provides sync.signOutQueue) { SessionScreens(ui, viewModel, sync) }
}

@Composable
private fun SessionScreens(ui: SessionUi, viewModel: SessionViewModel, sync: OfflineSyncViewModel) {
    when (val s = ui) {
        SessionUi.Checking -> OpeningScreen()
        SessionUi.SignedOut -> {
            DropPushTaps()
            SignedOutFlow()
        }
        is SessionUi.SignedIn -> when (val gate = s.gate) {
            SessionGate.RulesUnavailable -> EngineFailedScreen(onRetry = viewModel::retry)
            SessionGate.Unreadable -> AccountUnreadableScreen(onRetry = viewModel::retry, onSignOut = viewModel::signOut)
            SessionGate.Deactivated ->
                GateScreen(stringResource(R.string.account_deactivated), null, "accountDeactivated", viewModel::signOut)
            is SessionGate.OrganizationDeleted ->
                GateScreen(gate.organizationName, gate.message, "organizationDeleted", viewModel::signOut)
            is SessionGate.SubscriptionLapsed ->
                GateScreen(gate.message, null, "subscriptionLapsed", viewModel::signOut)
            SessionGate.OrganizationNotFound ->
                GateScreen(stringResource(R.string.org_not_found), null, "organizationNotFound", viewModel::signOut, onRetry = viewModel::retry)
            SessionGate.NoOrganization ->
                GateScreen(stringResource(R.string.no_org_title), stringResource(R.string.no_org_body), "noOrganisation", viewModel::signOut)
            is SessionGate.LegalTerms -> LegalTermsScreen(
                session = gate.session,
                isSuperAdmin = gate.isSuperAdmin,
                onAccepted = viewModel::retry,
                onSignOut = viewModel::signOut,
            )
            is SessionGate.Open -> MainNavigation(gate.session, sync, onSignOut = viewModel::signOut)
        }
    }
}

@Composable
private fun SignedOutFlow(viewModel: SignInViewModel = hiltViewModel()) {
    var resetting by rememberSaveable { mutableStateOf(false) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    if (resetting) {
        PasswordResetScreen(viewModel, initialEmail = ui.email, onClose = { resetting = false })
    } else {
        SignInScreen(viewModel, onForgotPassword = { viewModel.startReset(); resetting = true })
    }
}

@Composable
private fun MainNavigation(session: Session, sync: OfflineSyncViewModel, onSignOut: () -> Unit) {
    // Tab view models belong to this person in this organisation and are cleared when the session ends.
    SessionViewModelScope(key = "${session.uid}/${session.organizationId}") {
        var tab by rememberSaveable { mutableStateOf(MainTab.Home) }
        val menuModel: MenuViewModel = hiltViewModel(key = "menu")
        LaunchedEffect(session) { menuModel.open(session) }
        val menu by menuModel.state.collectAsStateWithLifecycle()
        val syncUi by sync.ui.collectAsStateWithLifecycle()
        val pendingSyncLabel by sync.pendingSyncLabel.collectAsStateWithLifecycle()
        OfflineFrame(
            ui = syncUi,
            pendingSyncLabel = pendingSyncLabel,
            onRetryNow = sync::retryNow,
            onRetry = sync::retry,
            onDiscard = sync::discard,
            onAcknowledge = sync::acknowledge,
        ) {
            PageHost(
                selectTab = { name -> MainTab.entries.firstOrNull { it.name == name }?.let { tab = it } },
                tabs = {
                    MainTabs(selected = tab, onSelect = { tab = it }, menu = menu, onMenuRetry = menuModel::retry) { shown ->
                        when (shown) {
                            MainTab.Home -> HomeScreen(session, hiltViewModel(), hiltViewModel())
                            MainTab.Projects -> WorksListScreen(WorksKind.Projects, session, hiltViewModel(), hiltViewModel(key = "works.projects"))
                            MainTab.SmallWorks -> WorksListScreen(WorksKind.SmallWorks, session, hiltViewModel(), hiltViewModel(key = "works.smallWorks"))
                            MainTab.Settings -> SettingsScreen(session, onSignOut = onSignOut)
                            MainTab.AnnualLeave -> AnnualLeaveScreen(session, hiltViewModel(), hiltViewModel(key = "leave"))
                        }
                    }
                },
                page = { page -> PageRegistry(page, session) },
                always = { PushTapRouting(session) },
            )
            NotificationPermissionPrompt()
        }
    }
}
