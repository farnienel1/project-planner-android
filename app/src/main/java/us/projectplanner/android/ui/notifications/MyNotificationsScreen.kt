package us.projectplanner.android.ui.notifications

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import java.util.UUID
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.push.PushRegistrationStatus
import us.projectplanner.android.data.push.PushTestResult
import us.projectplanner.android.data.push.PushTestSender
import us.projectplanner.android.data.push.PushTokenRegistrar
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.feedback.FeedbackSettingsActions
import us.projectplanner.android.ui.feedback.FeedbackSettingsCard
import us.projectplanner.android.ui.feedback.FeedbackSettingsUi
import us.projectplanner.android.ui.feedback.FeedbackSettingsViewModel
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.ui.settings.asPageState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.ui.settings.SaveNoteLine
import us.projectplanner.android.ui.settings.StickySaveBar
import us.projectplanner.android.ui.settings.UnsavedLeaveGuard
import us.projectplanner.android.ui.settings.WithSaveBar
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/**
 * My notifications (A19): each switch the rulebook shows this person, editable since wave 3 slice 1. Save writes the
 * changed switches with the rulebook's `userNotificationPreferenceFieldPatch` (iOS
 * `CanonicalBusinessEngine.userNotificationPreferenceFieldPatch`) through [OwnAccountWriter]; it may be used offline
 * (`notifications.own_toggles`) and is queued until the phone is back online.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyNotificationsViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val writer: OwnAccountWriter,
    private val pushTokens: PushTokenRegistrar,
    private val pushTest: PushTestSender,
    private val sync: OfflineSyncControl,
) : ViewModel() {
    private val pushChecking = MutableStateFlow(false)
    private val pushSaved = MutableStateFlow<Boolean?>(null)
    private val pushSending = MutableStateFlow(false)
    private val pushTestResult = MutableStateFlow<PushTestResult?>(null)

    /** When this phone's token was last saved, worded by the rulebook in the organisation's zone. */
    private val lastSaved = MutableStateFlow<LastSavedText?>(null)

    /**
     * The Notifications check's push rows (iOS `NotificationsCheckCard` with `PushRegistrationStatus`): this phone's
     * token, whether it is on the account (read from the server), whether a check or a test is running, and the last
     * test's result.
     */
    val pushCheck: StateFlow<PushCheckUi> = combine(
        combine(pushTokens.status.state, lastSaved, ::Pair), pushSaved, pushChecking, pushSending, pushTestResult,
    ) { (status, last), saved, checking, sending, result ->
        PushCheckUi(
            tokenSuffix = status.latestToken?.let(PushRegistrationStatus::tokenSuffix),
            savedOnAccount = saved,
            saveError = status.lastSaveError,
            lastSaved = last,
            checking = checking,
            sending = sending,
            testResult = result,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PushCheckUi())

    /**
     * iOS `NotificationsCheckCard.sendTest`: one `push_test` row to the signed-in user ([PushTestSender]), then reads
     * again whether this phone's token is on the account. One at a time.
     */
    fun sendPushTest() {
        if (!pushSending.compareAndSet(expect = false, update = true)) return
        val s = session
        viewModelScope.launch {
            try {
                pushTestResult.value = pushTest.send(s?.organizationId, s?.uid)
                pushSaved.value = pushTokens.savedOnOwnAccount()
            } finally {
                pushSending.value = false
            }
        }
    }

    /**
     * iOS `NotificationsCheckCard.refresh(forceToken:)`: saves this phone's token again ([force]: asks Firebase for it
     * afresh first, "Check again"), then reads whether it is on the account. One at a time.
     */
    fun checkPush(force: Boolean) {
        if (!pushChecking.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                if (force) pushTokens.refreshAndRegister() else pushTokens.reregisterIfAvailable()
                pushSaved.value = pushTokens.savedOnOwnAccount()
            } finally {
                pushChecking.value = false
            }
        }
    }

    private val data = MutableStateFlow<AccountData?>(null)
    private var session: Session? = null
    private var engine: RulebookEngine? = null
    /** The person's own document as last heard: what a switch queued without a signal was changed from. */
    private var storedUser: JsonObject? = null

    val toggles: StateFlow<AccountLoad<List<NotificationToggle>>> = data
        .flatMapLatest { it?.notificationToggles ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    private val editState = MutableStateFlow(NotificationsEdit())
    val edit: StateFlow<NotificationsEdit> = editState.asStateFlow()

    /** A switch flipped and not saved, as it is now, the page drawn or not. */
    val unsaved: Boolean get() = (toggles.value as? AccountLoad.Ready)?.value?.let(editState.value::dirty) == true

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        this.session = session
        engine = shared.engine
        val account = accountData(session, shared, config, viewModelScope)
        data.value = account
        viewModelScope.launch { account.storedUser.collect { storedUser = it } }
        viewModelScope.launch {
            // The rulebook is asked again when it is ready after a failure, so the row does not stay without an answer.
            combine(pushTokens.status.state.map { it.lastSavedAtMs }.distinctUntilChanged(), shared.engine.state, ::Pair)
                .collectLatest { (at, _) -> lastSaved.value = shared.engine.lastSavedText(at, session.timeZone) }
        }
        viewModelScope.launch {
            toggles.collect { load -> (load as? AccountLoad.Ready)?.let { ready -> editState.update { it.settled(ready.value) } } }
        }
        viewModelScope.launch { editState.followQueue(sync.entries) }
    }

    private var visit: String? = null

    /** Bumped by [discard]: a save that ends after it keeps what it queued but brings back no draft and no note. */
    private var discards = 0

    /**
     * The page was entered for [visit] (a token the page keeps with `rememberSaveable`, forgotten when it closes). The
     * view model outlives the page, so a new visit starts clean even when the last one was left by system back or by a
     * tab switch, which do not pass through the page's Back; rotation keeps the visit and its drafts.
     */
    fun enter(visit: String) {
        if (this.visit == visit) return
        if (this.visit != null) discard()
        this.visit = visit
        // iOS keeps the test's result in the card's own state: a new visit starts without one.
        pushTestResult.value = null
    }

    /** Continue on "Unsaved changes" (iOS `settingsUnsavedLeave`): the flipped switches and the notes go. */
    fun discard() {
        discards++
        editState.update { it.discarded() }
    }

    fun flip(row: NotificationToggle, on: Boolean) = editState.update { it.flipped(row, on) }

    fun dismissAlert() = editState.update { it.copy(alert = null, rulesUnavailable = false) }

    fun save() {
        val s = session ?: return
        val e = engine ?: return
        val rows = (toggles.value as? AccountLoad.Ready)?.value ?: return
        val start = editState.value
        if (start.saving || !start.dirty(rows)) return
        val changed = start.changes(rows)
        editState.update { it.copy(saving = true, alert = null, rulesUnavailable = false, pendingLabel = null, savedOffline = false) }
        val generation = discards
        viewModelScope.launch {
            var next = editState.value
            try {
                val result = writer.saveNotificationToggles(s, changed, storedUser)
                // iOS `SettingsNotificationsHubView.save`: `Feedback.saved(true)` / `saved(false)`.
                Feedback.saved(FeedbackOutcomes.own(result))
                next = when (result) {
                    OwnSave.Saved, OwnSave.NothingToSave -> next.copy(draft = emptyMap())
                    OwnSave.PendingSync -> next.copy(draft = emptyMap(), pendingLabel = e.offlinePendingSyncLabel())
                    OwnSave.Queued -> next.copy(draft = emptyMap(), queued = next.queued + changed, savedOffline = true)
                    OwnSave.RulesUnavailable -> next.copy(rulesUnavailable = true)
                    is OwnSave.OnlineOnly -> next.copy(alert = result.message)
                    is OwnSave.Failed -> next.copy(alert = result.message)
                    // A rulebook reason code has no wording here: the alert says only "not saved".
                    is OwnSave.Invalid -> next.copy(alert = "")
                    // It joined an older change of the switches in the queue, which let it go unsent: "not saved" too.
                    OwnSave.NotSent -> next.copy(alert = "")
                }
            } finally {
                val done = next
                if (generation != discards) {
                    // The person left with Continue while this was saving: keep only what was queued.
                    editState.update { it.copy(saving = false, queued = done.queued) }
                } else {
                    editState.update { done.copy(saving = false) }
                }
            }
        }
    }
}

/** What the switches and Save call. No-ops by default (a page drawn for a test that does not edit). */
data class NotificationActions(
    val onFlip: (NotificationToggle, Boolean) -> Unit = { _, _ -> },
    val onSave: () -> Unit = {},
    val onDismissAlert: () -> Unit = {},
)

@Composable
fun MyNotificationsScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: MyNotificationsViewModel,
    onBack: () -> Unit,
    feedback: FeedbackSettingsViewModel = hiltViewModel(),
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(visit) { viewModel.enter(visit) }
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val toggles by viewModel.toggles.collectAsStateWithLifecycle()
    val edit by viewModel.edit.collectAsStateWithLifecycle()
    // Notifications check (iOS `NotificationsCheckCard`): read again each time the page comes back, so a change made in
    // Android's Settings shows at once.
    val context = LocalContext.current
    var permission by remember { mutableStateOf<NotificationPermission?>(null) }
    LifecycleResumeEffect(Unit) {
        permission = readNotificationPermission(context)
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) { viewModel.checkPush(force = false) }
    val push by viewModel.pushCheck.collectAsStateWithLifecycle()
    val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
    // Continue on "Unsaved changes" (and a clean Back) throws the drafts away before leaving.
    MyNotificationsContent(
        toggles, { viewModel.discard(); onBack() }, edit,
        NotificationActions(onFlip = viewModel::flip, onSave = viewModel::save, onDismissAlert = viewModel::dismissAlert),
        check = NotificationsCheckUi(
            permission,
            onOpenSettings = { openNotificationSettings(context) },
            push = push,
            onCheckAgain = { viewModel.checkPush(force = true) },
            onSendTest = viewModel::sendPushTest,
        ),
        feedback = feedbackUi to feedback.actions,
        stillUnsaved = { viewModel.unsaved },
    )
}

/**
 * iOS `SettingsNotificationsHubView` for one state (tests). With the default [actions] the switches still draw the
 * stored values; Save stays grey until one is flipped.
 */
@Composable
internal fun MyNotificationsContent(
    toggles: AccountLoad<List<NotificationToggle>>,
    onBack: () -> Unit,
    edit: NotificationsEdit = NotificationsEdit(),
    actions: NotificationActions = NotificationActions(),
    /** The Notifications check card (A19); null leaves it out (a test of the switches alone). */
    check: NotificationsCheckUi? = null,
    /** The Sounds & haptics card (A78, iOS `FeedbackSettingsCard`); null leaves it out. */
    feedback: Pair<FeedbackSettingsUi, FeedbackSettingsActions>? = null,
    stillUnsaved: () -> Boolean = { true },
) {
    val rows = (toggles as? AccountLoad.Ready)?.value
    // iOS `.settingsUnsavedLeave(isDirty:)`: Back asks first while a switch is flipped and not saved.
    UnsavedLeaveGuard(dirty = !rows.isNullOrEmpty() && edit.dirty(rows), onLeave = onBack, stillUnsaved = stillUnsaved) { back ->
        WithSaveBar(
            bar = {
                if (!rows.isNullOrEmpty()) {
                    StickySaveBar(dirty = edit.dirty(rows), saving = edit.saving, onSave = actions.onSave, tag = "settingsNotificationsHub.save")
                }
            },
        ) {
            // iOS `.navigationBarTitleDisplayMode(.inline)` on `.ppNavyNavigationBar()`.
            PPPage(plainBar = true, title = stringResource(R.string.account_my_notifications), tag = "settingsNotificationsHub", onBack = back, inlineTitle = true) {
                stateItems(toggles.asPageState(), "settingsNotificationsHub") { list ->
                    item { GroupTitle(stringResource(R.string.my_notifications_section)) }
                    if (list.isEmpty()) {
                        item {
                            SettingsCard(tag = "settingsNotificationsHub.empty") {
                                Text(stringResource(R.string.my_notifications_empty), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp))
                            }
                        }
                    } else {
                        item {
                            SettingsCard {
                                list.forEachIndexed { index, row ->
                                    if (index > 0) CardDivider()
                                    EditableSwitchRow(
                                        title = row.label,
                                        subtitle = row.description,
                                        on = edit.shown(row),
                                        enabled = !edit.saving,
                                        tag = "settingsNotificationsHub.row.${row.key}.toggle",
                                        onChange = { actions.onFlip(row, it) },
                                    )
                                }
                            }
                        }
                        edit.pendingLabel?.let { label ->
                            item { SaveNoteLine(label, ok = true, tag = "settingsNotificationsHub.message") }
                        }
                        if (edit.savedOffline) {
                            item { SaveNoteLine(stringResource(R.string.profile_saved_offline), ok = true, tag = "settingsNotificationsHub.message") }
                        }
                        item { SettingsFooter(stringResource(R.string.my_notifications_footer)) }
                    }
                }
                // iOS draws the card under the switches whatever state they are in (`SettingsHubSupportViews.swift` :686).
                check?.let { item { NotificationsCheckCard(it) } }
                // Then Sounds & haptics (iOS `SettingsHubSupportViews.swift` :688), device only, outside the Save.
                feedback?.let { (ui, act) -> item { FeedbackSettingsCard(ui, act) } }
            }
        }
    }
    val reason = if (edit.rulesUnavailable) stringResource(R.string.engine_failed) else edit.alert
    // Waits while the app lock is over the app (a save's answer can arrive then).
    if (reason != null && !LocalAppLockCovering.current) {
        AlertDialog(
            onDismissRequest = actions.onDismissAlert,
            title = { Text(stringResource(R.string.my_notifications_not_saved_title)) },
            text = { Text(stringResource(R.string.my_notifications_not_saved, reason)) },
            confirmButton = { TextButton(onClick = actions.onDismissAlert) { Text(stringResource(R.string.own_ok)) } },
            modifier = Modifier.testTag("settingsNotificationsHub.notSaved"),
        )
    }
}

/** A title, an optional subtitle, and a switch the person can flip (iOS `Toggle` in `SettingsNotificationsHubView`). */
@Composable
private fun EditableSwitchRow(title: String, subtitle: String?, on: Boolean, enabled: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    // One switch named by its title and subtitle (iOS `Toggle { … }`); the whole row is the tap target, 48 dp at least.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = SettingsCardInset, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = on,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = PPColor.Brand, checkedThumbColor = Color.White, disabledCheckedThumbColor = Color.White),
        )
    }
}
