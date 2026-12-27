package us.projectplanner.android.ui.profile

import androidx.compose.ui.focus.onFocusChanged
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.rememberFollowingText
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import java.util.UUID
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.MyProfileFiguresData
import us.projectplanner.android.data.MyProfileFiguresLists
import us.projectplanner.android.data.MyProfileFiguresState
import us.projectplanner.android.data.PhotoOwner
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.InitialsAvatar
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsSectionTitle
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.ValueRow
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.ui.settings.asPageState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.LinkedRowCopier
import us.projectplanner.android.data.LinkedRowCopyResult
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.maskSensitiveValue
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.sensitiveValueMax
import us.projectplanner.android.ui.settings.SaveNoteLine
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.settings.StickySaveBar
import us.projectplanner.android.ui.settings.UnsavedLeaveGuard
import us.projectplanner.android.ui.settings.WithSaveBar
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import us.projectplanner.android.data.ProfilePhotoSaver
import us.projectplanner.android.data.ProfilePhotoSaving
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

/**
 * My Profile (A18): what [AccountData.profile] shows, and the mobile number and billing details editors (wave 3
 * slice 1). The writes are [OwnAccountWriter]'s, each through a rulebook write builder.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyProfileViewModel internal constructor(
    /** [accountData] with the platform's settings. */
    private val account: (Session, SessionDataViewModel, CoroutineScope) -> AccountData,
    private val writer: OwnAccountWriter,
    private val rowCopier: LinkedRowCopier,
    photos: ProfilePhotoSaving,
    /** The person's changes waiting on the phone ([OfflineSyncControl.entries]). */
    private val waiting: StateFlow<List<OutboxEntry>>,
    /** Save and a photo being sent go on to their end when the page, or its company, is left meanwhile, as the iPhone's do. */
    private val sends: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val turns: OwnSaveTurns = OwnSaveTurns(),
) : ViewModel(), SaysWhatFailed {
    @Inject constructor(
        config: PlatformConfigRepository, writer: OwnAccountWriter, rowCopier: LinkedRowCopier, photos: ProfilePhotoSaver, sync: OfflineSyncControl, turns: OwnSaveTurns,
    ) : this({ session, shared, scope -> accountData(session, shared, config, scope) }, writer, rowCopier, photos, sync.entries, turns = turns)

    private val data = MutableStateFlow<Flow<AccountLoad<MyProfile>>?>(null)
    private var session: Session? = null
    private var engine: RulebookEngine? = null

    val profile: StateFlow<AccountLoad<MyProfile>> = data
        .flatMapLatest { it ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    private val figuresData = MutableStateFlow<MyProfileFiguresData?>(null)

    /** "Your figures" (iOS `MyProfileFiguresCard`): the rulebook's `myProfileSummary` for the signed-in person. */
    val figures: StateFlow<MyProfileFiguresState> = figuresData
        .flatMapLatest { it?.state ?: flowOf(MyProfileFiguresState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MyProfileFiguresState.Loading)

    /** "Couldn't load the rules — try again" on the figures card: asks the rulebook again. */
    fun retryFigures() {
        figuresData.value?.retry()
    }

    private val editState = MutableStateFlow(ProfileEdit())
    val edit: StateFlow<ProfileEdit> = editState.asStateFlow()

    /** The number or a billing field typed and not saved, as it is now, the page drawn or not. */
    val hasDraft: Boolean get() = (profile.value as? AccountLoad.Ready)?.value?.let(editState.value::dirty) == true

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        open(session, shared.engine, account(session, shared, viewModelScope).profile)
        figuresData.value = MyProfileFiguresData(
            engine = shared.engine,
            lists = MyProfileFiguresLists.of(shared.organization(session)),
            listener = shared.listener,
            session = session,
            watchHolidays = { organization, years -> shared.bankHolidays.watch(organization, years) },
            platformConfig = shared.platformConfigSnapshots,
            // iOS's launch download starts at this week's Monday; Android's starts today, so the card asks for the week.
            need = { days -> shared.need("myProfileFigures", days) },
            scope = viewModelScope,
            // "Try again" also asks where the booking download starts, when that had no answer (known issue #97 a).
            retryDownload = { shared.organization(session).retryDownloadStart() },
        )
    }

    /** What the editors and the photo need. */
    internal fun open(session: Session, engine: RulebookEngine, profile: Flow<AccountLoad<MyProfile>>) {
        this.session = session
        this.engine = engine
        data.value = profile
        viewModelScope.launch {
            val max = engine.sensitiveValueMax()
            editState.update { it.copy(maxLength = max) }
        }
        viewModelScope.launch { editState.followQueue(waiting, session.uid) }
    }

    /** The photo's Change (iOS `SettingsProfileDetailView`): the person's own photo. */
    internal val photoChange = ProfilePhotoChange(viewModelScope, photos, sendScope = sends, turn = turns.photo) {
        val s = session
        val e = engine
        if (s == null || e == null) null else PhotoTarget(s, e) { PhotoOwner.self(s) }
    }

    /** What the last Save could not keep, as the page's lines say it: a page left meanwhile throws those away. */
    private val unsaved = MutableStateFlow<List<LateReason>>(emptyList())

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]): the photo, else the number and the billing details. */
    override val failed: Flow<LateReason?> get() = combine(photoChange.failed, unsaved) { photo, lines -> photo ?: lines.firstOrNull() }

    override fun failedTold() {
        // The number and the billing details can have the same words: said once.
        if (!photoChange.failedTold()) unsaved.update { lines -> lines.filter { it != lines.first() } }
    }

    /** The photo's alert, until its OK. */
    override val unread: Flow<LateReason?> get() = photoChange.failed

    override fun onCleared() = photoChange.close()

    /** The Operatives row's copy after a late confirmation: it finishes even when the page has gone, as iOS's does. */
    private val lateCopies = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
        if (this.visit != null) {
            discard()
            photoChange.leave()
        }
        this.visit = visit
    }

    /** iOS `ProfileLeaveGuard.onLeave`: Continue on "Unsaved changes" throws the drafts and notes away. */
    fun discard() {
        discards++
        editState.update { it.discarded() }
    }

    fun mobileChanged(text: String) = editState.update { it.withMobile(text, (profile.value as? AccountLoad.Ready)?.value) }

    /** What is typed and not saved, for `KeepFilledForm`; never the VAT and UTR numbers ([FilledProfile]). */
    fun filled(): String? = editState.value.takeIf { !it.saving }?.filled()?.asFilled()

    /** [filled] back. A number typed since stays. */
    fun reopen(filled: String) {
        val before = readFilled<FilledProfile>(filled) ?: return
        editState.update { if (it.saving) it else it.back(before) }
    }

    fun vatChanged(text: String) = editState.update { it.withVat(it.typed(it.vat, text)) }

    fun utrChanged(text: String) = editState.update { it.withUtr(it.typed(it.utr, text)) }

    fun vatRemoved(removed: Boolean) = editState.update { it.withVat(SensitiveDraft(removed = removed)) }

    fun utrRemoved(removed: Boolean) = editState.update { it.withUtr(SensitiveDraft(removed = removed)) }

    /**
     * iOS `saveProfile`: the mobile number (when changed), then the billing details (when changed). Each is one rulebook
     * write ([OwnAccountWriter]); a refused one keeps its draft and says why. It runs in [sends]: another company
     * opened meanwhile would else leave the billing details unsent, with nothing said. One made there waits for this one's end
     * ([OwnSaveTurns]), so the details typed last are the ones that stay.
     */
    fun save() {
        val s = session ?: return
        val e = engine ?: return
        val shown = (profile.value as? AccountLoad.Ready)?.value ?: return
        val start = editState.value
        if (start.saving || !start.dirty(shown)) return
        editState.update { it.copy(saving = true, mobileNote = null, billingNote = null) }
        unsaved.value = emptyList()
        val generation = discards
        sends.launch {
            var turn = false
            var mobileDraft = start.mobile
            var vat = start.vat
            var utr = start.utr
            var queued = start.queued
            var mobileNote: ProfileNote? = null
            var billingNote: ProfileNote? = null
            val results = mutableListOf<OwnSave>()
            try {
                turns.details.lock()
                turn = true
                // What an older save has stored meanwhile: the number not typed here is sent as it is now, not as it was.
                val p = (profile.value as? AccountLoad.Ready)?.value ?: shown
                if (start.mobileDirty(p)) {
                    val next = start.mobileShown(p).trim()
                    val result = writer.saveMobileNumber(s, p.storedUser, next, queuedMobile = start.queued.mobile, shownMobile = p.mobileSaved) {
                        // Pending sync, and the server confirms it later: the same copy then (known issue #47).
                        val row = p.linkedRow ?: return@saveMobileNumber
                        lateCopies.launch {
                            val note = rowCopier.copyOwnMobile(s, row, next, previousMobile = p.mobileSaved).rowCopyNote() ?: return@launch
                            if (generation == discards) editState.update { it.copy(mobileNote = note) }
                        }
                    }
                    results += result
                    mobileNote = note(e, result)
                    // iOS `saveOwnProfileThenCopy` / web My Profile: once the server has the number, the copy onto the
                    // person's own Operatives row (`UserStore.linkedRowCopy`). Never undoes the save; a failed copy
                    // replaces "Mobile number saved." with iOS's "Saved. Updating your Operatives record failed: …".
                    if (result == OwnSave.Saved) {
                        // A Ready profile has always read the organisation's users (`AccountData.profile` waits for
                        // them), so `linkedRow` is null only when the rulebook could not parse them: no copy is made and
                        // the line says the rules could not be read. "No row of theirs" is the copier's own outcome.
                        val copy = p.linkedRow?.let { rowCopier.copyOwnMobile(s, it, next, previousMobile = p.mobileSaved) } ?: LinkedRowCopyResult.RulesUnavailable
                        copy.rowCopyNote()?.let { mobileNote = it }
                    }
                    if (result.kept()) {
                        mobileDraft = null
                        if (result == OwnSave.Queued) queued = queued.copy(mobile = next)
                    }
                }
                if (start.billingDirty(p)) {
                    val vatValue = start.vat.change(start.vatSaved(p))
                    val utrValue = start.utr.change(start.utrSaved(p))
                    val result = writer.saveBillingDetails(s, vatNumber = vatValue, utrNumber = utrValue, shownVat = start.vatSaved(p), shownUtr = start.utrSaved(p))
                    results += result
                    billingNote = note(e, result)
                    if (result.kept()) {
                        vat = SensitiveDraft()
                        utr = SensitiveDraft()
                        if (result == OwnSave.Queued) {
                            if (vatValue != null) queued = queued.copy(vat = vatValue, vatMasked = if (vatValue.isEmpty()) "" else e.maskSensitiveValue(vatValue).orEmpty())
                            if (utrValue != null) queued = queued.copy(utr = utrValue, utrMasked = if (utrValue.isEmpty()) "" else e.maskSensitiveValue(utrValue).orEmpty())
                        }
                    }
                }
                // One feedback for the whole Save (iOS `saveProfile`).
                Feedback.saved(FeedbackOutcomes.own(results))
            } finally {
                if (turn) turns.details.unlock()
                val m = mobileDraft
                val v = vat
                val u = utr
                val q = queued
                val mn = mobileNote
                val bn = billingNote
                if (generation != discards) {
                    // The person left with Continue while this was saving: keep only what was queued.
                    editState.update { it.copy(saving = false, queued = q) }
                } else {
                    editState.update { it.copy(saving = false, mobile = m, mobileOpened = it.mobileOpened.takeIf { m != null }, vat = v, utr = u, queued = q, mobileNote = mn, billingNote = bn) }
                }
                unsaved.value = listOfNotNull(mn?.lateReason(mobile = true), bn?.lateReason(mobile = false))
            }
        }
    }

    /** The change is kept (saved, held by Firestore, or queued): the draft is cleared. */
    private fun OwnSave.kept(): Boolean =
        this == OwnSave.Saved || this == OwnSave.NothingToSave || this == OwnSave.PendingSync || this == OwnSave.Queued

    private suspend fun note(engine: RulebookEngine, result: OwnSave): ProfileNote = when (result) {
        OwnSave.Saved, OwnSave.NothingToSave -> ProfileNote.Saved
        OwnSave.PendingSync -> engine.offlinePendingSyncLabel()?.let { ProfileNote.PendingSync(it) } ?: ProfileNote.Saved
        OwnSave.Queued -> ProfileNote.SavedOffline
        OwnSave.RulesUnavailable -> ProfileNote.RulesUnavailable
        is OwnSave.OnlineOnly -> ProfileNote.Failed(result.message)
        is OwnSave.Failed -> ProfileNote.Failed(result.message)
        // It joined an older change of the same details in the queue, which let it go unsent: "not saved".
        OwnSave.NotSent -> ProfileNote.Refused(NOT_SENT)
        is OwnSave.Invalid -> if (result.code == TOO_LONG) {
            engine.sensitiveValueMax()?.let { ProfileNote.TooLong(it) } ?: ProfileNote.RulesUnavailable
        } else ProfileNote.Refused(result.code)
    }

    private companion object {
        /** `sensitiveProfileWriteFields`'s reason code for a value over `SENSITIVE_VALUE_MAX`. */
        const val TOO_LONG = "too_long"

        /** [OwnSave.NotSent]'s stand-in reason code, kept for tests, never shown. */
        const val NOT_SENT = "not_sent"
    }
}

/** What the page's editors call. No-ops by default (a page drawn for a test that does not edit). */
data class ProfileActions(
    val onMobile: (String) -> Unit = {},
    val onVat: (String) -> Unit = {},
    val onUtr: (String) -> Unit = {},
    val onVatRemoved: (Boolean) -> Unit = {},
    val onUtrRemoved: (Boolean) -> Unit = {},
    val onSave: () -> Unit = {},
    /** A "Your figures" row was tapped. */
    val onFigure: (FigureDestination) -> Unit = {},
    /** "Couldn't load the rules — try again" on the figures card was tapped. */
    val onRetryFigures: () -> Unit = {},
    /** Retry beside the pay that could not be read ([MyProfile.payNotRead]). */
    val onRetryPay: () -> Unit = {},
    /** The photo's Change was tapped. */
    val onChangePhoto: () -> Unit = {},
    /** "Take Photo" in the source dialog (offered only when the phone has a camera). */
    val onTakePhoto: (() -> Unit)? = null,
    /** "Photo Library" in the source dialog. */
    val onPhotoLibrary: () -> Unit = {},
    /** The source dialog's Cancel, or it was dismissed. */
    val onClosePhotoChoice: () -> Unit = {},
    /** OK on the "Profile photo" alert. */
    val onDismissPhotoAlert: () -> Unit = {},
)

@Composable
fun MyProfileScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: MyProfileViewModel,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "myProfile.refresh"),
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(visit) { viewModel.enter(visit) }
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val edit by viewModel.edit.collectAsStateWithLifecycle()
    val figures by viewModel.figures.collectAsStateWithLifecycle()
    val photo by viewModel.photoChange.ui.collectAsStateWithLifecycle()
    KeepFilledForm(now = viewModel::filled, reopen = viewModel::reopen)
    val photoSource = rememberProfilePhotoSource(viewModel.photoChange)
    val nav = LocalNavigator.current
    // iOS `ProfileLeaveGuard.onLeave`: Continue on "Unsaved changes" (and a clean Back) throws the drafts away first.
    MyProfileContent(
        profile, { viewModel.discard(); onBack() }, onSettings, edit,
        ProfileActions(
            onMobile = viewModel::mobileChanged,
            onVat = viewModel::vatChanged,
            onUtr = viewModel::utrChanged,
            onVatRemoved = viewModel::vatRemoved,
            onUtrRemoved = viewModel::utrRemoved,
            onSave = viewModel::save,
            // Web `MyProfileFigures.tsx` links each figure to its page; iOS opens it as a sheet. Annual leave is a tab
            // on Android, so it is shown as the tab (known issue #97).
            onFigure = { destination ->
                when (destination) {
                    FigureDestination.AnnualLeave -> nav.showTab(MainTab.AnnualLeave.name)
                    FigureDestination.MySchedule -> nav.open(Routes.MY_SCHEDULE)
                    FigureDestination.Tasks -> nav.open(Routes.TASKS)
                    FigureDestination.Qualifications -> nav.open(Routes.MY_QUALIFICATIONS)
                }
            },
            onRetryFigures = { refresher.refresh(viewModel::retryFigures) },
            onRetryPay = { refresher.refresh() },
            onChangePhoto = viewModel.photoChange::start,
            onTakePhoto = photoSource.takePhoto,
            onPhotoLibrary = photoSource.library,
            onClosePhotoChoice = viewModel.photoChange::closeChoice,
            onDismissPhotoAlert = viewModel.photoChange::dismissAlert,
        ),
        figures,
        photo,
        stillUnsaved = { viewModel.hasDraft },
    )
    ProfilePhotoCropping(photo, viewModel.photoChange)
}

/**
 * iOS `SettingsProfileDetailView`: the photo with its Change button (rulebook P58), the person's
 * details with the mobile number editable, the billing details editors (only when `canViewSensitiveProfile`), and the
 * sticky Save. With [onSettings] it is the Home profile page (iOS `HomeProfileCardSheet`, `isSheetRoot`): a gear opens
 * Settings.
 */
@Composable
internal fun MyProfileContent(
    profile: AccountLoad<MyProfile>,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
    edit: ProfileEdit = ProfileEdit(),
    actions: ProfileActions = ProfileActions(),
    figures: MyProfileFiguresState = MyProfileFiguresState.Loading,
    photo: ProfilePhotoUi = ProfilePhotoUi(),
    stillUnsaved: () -> Boolean = { true },
) {
    val ready = (profile as? AccountLoad.Ready)?.value
    // iOS `ProfileLeaveGuard`: Back asks first while the mobile number or a billing field is unsaved.
    UnsavedLeaveGuard(dirty = ready != null && edit.dirty(ready), onLeave = onBack, stillUnsaved = stillUnsaved) { back ->
        WithSaveBar(
            bar = {
                if (ready != null) StickySaveBar(dirty = edit.dirty(ready), saving = edit.saving, onSave = actions.onSave, tag = "settingsProfileDetail.save")
            },
        ) {
            ProfilePage(profile, back, onSettings, edit, actions, figures, photo)
        }
    }
    ProfilePhotoDialogs(photo, actions.onTakePhoto, actions.onPhotoLibrary, actions.onClosePhotoChoice, actions.onDismissPhotoAlert, "settingsProfileSheetsModifier")
}

@Composable
private fun ProfilePage(
    profile: AccountLoad<MyProfile>,
    onBack: () -> Unit,
    onSettings: (() -> Unit)?,
    edit: ProfileEdit,
    actions: ProfileActions,
    figures: MyProfileFiguresState,
    photo: ProfilePhotoUi,
) {
    PPPage(
        plainBar = true,
        // iOS `.navigationBarTitleDisplayMode(.inline)` on `.ppNavyNavigationBar()`.
        inlineTitle = true,
        title = stringResource(R.string.account_my_profile),
        tag = "settingsProfileDetail",
        onBack = if (onSettings == null) onBack else null,
        // iOS `HomeProfileCardSheet`: the gear at the start of the bar and "Done" at its end, in place of the back chevron.
        leading = if (onSettings == null) null else ({
            val label = stringResource(R.string.home_profile_settings)
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onSettings)
                    .semantics { contentDescription = label }.testTag("homeProfileCard.settings"),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
        }),
        actions = {
            if (onSettings != null) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("homeProfileCard.done")) {
                    Text(stringResource(R.string.inbox_done), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = barButtonFontSize())
                }
            }
        },
    ) {
        stateItems(profile.asPageState(), "settingsProfileDetail") { p ->
            val name = p.displayName ?: p.email?.substringBefore('@')?.replaceFirstChar { it.uppercase() } ?: ""
            item { SettingsSectionTitle(stringResource(R.string.profile_section_image), top = 30.dp) }
            item {
                SettingsCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RemotePhoto(p.photoUrl, 52.dp, Modifier.testTag("settingsProfileDetail.photo")) { InitialsAvatar(name, 52.dp) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.profile_photo), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                            Text(stringResource(R.string.profile_photo_caption), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        }
                        // iOS: a spinner while uploading, otherwise "Change" in the brand colour.
                        if (photo.uploading) {
                            val uploading = stringResource(R.string.profile_photo_uploading)
                            CircularProgressIndicator(
                                Modifier.size(24.dp).semantics { contentDescription = uploading }.testTag("settingsProfileDetail.photoUploading"),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            TextButton(onClick = actions.onChangePhoto, modifier = Modifier.heightIn(min = 48.dp).testTag("settingsProfileDetail.change")) {
                                Text(
                                    stringResource(R.string.profile_photo_change),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PPInk.textFor(PPColor.Brand),
                                )
                            }
                        }
                    }
                }
            }
            item {
                SettingsCard {
                    ValueRow(stringResource(R.string.profile_name), name, "settingsProfileDetail.name")
                    p.email?.let {
                        CardDivider()
                        ValueRow(stringResource(R.string.profile_email), it, "settingsProfileDetail.email")
                    }
                    CardDivider()
                    // In a company that is not their own, its number of them (1.195.0): nothing is typed over one not read.
                    MobileRow(edit.mobileShown(p), enabled = !edit.saving && p.detailsRead, none = p.mobileNoneText, onChange = actions.onMobile)
                    edit.mobileNote?.let { NoteLine(it, mobile = true, tag = "settingsProfileDetail.mobileNumberMessage") }
                    CardDivider()
                    if (p.organizationName != null) {
                        ValueRow(stringResource(R.string.profile_organisation), p.organizationName, "settingsProfileDetail.organisation")
                    } else {
                        ValueRow(stringResource(R.string.profile_organisation), stringResource(R.string.profile_not_linked), "settingsProfileDetail.organisation", PPInk.RedText)
                    }
                    if (p.rate != null) {
                        CardDivider()
                        val label = if (p.rateBasis == "hourly") R.string.profile_hourly_rate else R.string.profile_day_rate
                        ValueRow(stringResource(label), p.rate, "settingsProfileDetail.rate")
                    }
                    // 1.189.0, in a company that is not their own: its rate and type, else "Rate not set" and "Not set".
                    p.rateNotSet?.let {
                        CardDivider()
                        ValueRow(stringResource(R.string.person_pay_rate), it, "settingsProfileDetail.rate")
                    }
                    p.employment?.let {
                        CardDivider()
                        ValueRow(stringResource(R.string.profile_employment_type), it, "settingsProfileDetail.employmentType")
                    }
                    p.payNotRead?.let {
                        CardDivider()
                        PayNotRead(it, actions.onRetryPay)
                    }
                    CardDivider()
                    ValueRow(
                        stringResource(R.string.profile_qualifications),
                        p.qualifications.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: stringResource(R.string.profile_qualifications_none),
                        "settingsProfileDetail.qualifications",
                    )
                }
            }
            // iOS `SettingsProfileDetailView`: "Your figures" after the details, before the billing details.
            item { MyProfileFiguresCard(figures, actions.onFigure, actions.onRetryFigures) }
            if (p.billingVisible) {
                item { SettingsSectionTitle(stringResource(R.string.profile_section_billing)) }
                item {
                    SettingsCard {
                        // Web My Profile's words and rule: not read is not "none saved", so there is nothing to type over.
                        if (!p.billingLoaded) {
                            Text(
                                stringResource(R.string.profile_billing_not_loaded),
                                style = SettingsText.Caption,
                                color = PPInk.Ink2,
                                modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag("settingsProfileDetail.billingNotLoaded"),
                            )
                        } else {
                            SensitiveEditor(
                                label = stringResource(R.string.profile_vat),
                                placeholder = stringResource(R.string.profile_vat_hint),
                                saved = edit.vatSaved(p),
                                masked = edit.vatMasked(p),
                                draft = edit.vat,
                                enabled = !edit.saving,
                                tag = "settingsProfileDetail.vatNumber",
                                maxLength = edit.maxLength,
                                onType = actions.onVat,
                                onRemoved = actions.onVatRemoved,
                            )
                            CardDivider()
                            SensitiveEditor(
                                label = stringResource(R.string.profile_utr),
                                placeholder = stringResource(R.string.profile_utr_hint),
                                saved = edit.utrSaved(p),
                                masked = edit.utrMasked(p),
                                draft = edit.utr,
                                enabled = !edit.saving,
                                tag = "settingsProfileDetail.utrNumber",
                                maxLength = edit.maxLength,
                                onType = actions.onUtr,
                                onRemoved = actions.onUtrRemoved,
                            )
                        }
                        edit.notKept?.let { NoteLine(it, mobile = false, tag = "settingsProfileDetail.billingNotKept") }
                        edit.billingNote?.let { NoteLine(it, mobile = false, tag = "settingsProfileDetail.billingMessage") }
                    }
                }
                item { SettingsFooter(stringResource(R.string.profile_billing_footer, p.exportOptionLabel)) }
            }
        }
    }
}

/** In place of the rate and the employment type, in the words Edit user has for it: neither is known. */
@Composable
private fun PayNotRead(message: String, onRetry: () -> Unit) {
    // Retry goes under the words, as on Edit user: beside them, the largest text on a small phone would split a word.
    Column(Modifier.fillMaxWidth().padding(start = SettingsCardInset, end = SettingsCardInset, top = 12.dp)) {
        Text(message, style = SettingsText.Caption, color = PPInk.Ink2, modifier = Modifier.testTag("settingsProfileDetail.payNotRead"))
        TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag("settingsProfileDetail.payNotRead.retry")) {
            Text(stringResource(R.string.pay_retry))
        }
    }
}

/** iOS `mobileRow`: "Mobile number" with the number editable at the end of the row. */
@Composable
private fun MobileRow(value: String, enabled: Boolean, none: String?, onChange: (String) -> Unit) {
    val label = @Composable { Text(stringResource(R.string.profile_mobile), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink) }
    val typed = rememberFollowingText(value, enabled)
    val number = @Composable { modifier: Modifier ->
        Box(modifier, contentAlignment = Alignment.CenterEnd) {
            if (typed.text.isEmpty()) {
                Text(none ?: stringResource(R.string.profile_mobile_hint), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.End)
            }
            BasicTextField(
                value = typed.text,
                onValueChange = { typed.type(it); onChange(it) },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = PPInk.Ink2, textAlign = TextAlign.End),
                // The field's own cursor is black, so it could not be seen on a dark card.
                cursorBrush = SolidColor(PPInk.Blue),
                modifier = Modifier.fillMaxWidth().onFocusChanged { typed.focused(it.isFocused) }.spokenField(stringResource(R.string.profile_mobile), typed.text).testTag("settingsProfileDetail.mobileNumber"),
            )
        }
    }
    // "Not loaded" beside the label would be split in the middle of a word with the largest text on a small phone.
    if (none != null && LocalDensity.current.fontScale > 1.3f) Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp)) {
        label()
        number(Modifier.fillMaxWidth())
    } else Row(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        label()
        Spacer(Modifier.width(12.dp))
        number(Modifier.weight(1f))
    }
}

/**
 * iOS `SensitiveFieldEditor`: the saved value masked (`maskSensitiveValue`) with Show / Hide and Remove, or "Will be
 * removed" with Undo, and a field that replaces it ("Saved: •••• 1234 — type to replace").
 */
@Composable
internal fun SensitiveEditor(
    label: String,
    placeholder: String,
    saved: String,
    masked: String,
    draft: SensitiveDraft,
    enabled: Boolean,
    tag: String,
    /** The most letters it takes; null: no limit known. */
    maxLength: Int? = null,
    onType: (String) -> Unit,
    onRemoved: (Boolean) -> Unit,
) {
    var revealed by rememberSaveable(tag) { mutableStateOf(false) }
    val typed = rememberTypedText(draft.typed)
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = SettingsText.Caption2, color = PPInk.Ink2, modifier = Modifier.weight(1f))
            if (saved.isNotEmpty() && !draft.removed) {
                Text(if (revealed) saved else masked, style = SettingsText.Footnote, color = PPInk.Ink, modifier = Modifier.testTag("sensitiveField.$tag.value"))
                Spacer(Modifier.width(8.dp))
                SmallLink(stringResource(if (revealed) R.string.profile_sensitive_hide else R.string.profile_sensitive_show), PPColor.Brand, "sensitiveField.$tag.toggle") { revealed = !revealed }
                Spacer(Modifier.width(8.dp))
                SmallLink(stringResource(R.string.profile_sensitive_remove), PPInk.Red, "sensitiveField.$tag.remove", enabled) {
                    // As the iPhone: a number taken back with Undo is masked again.
                    revealed = false
                    onRemoved(true)
                }
            } else if (draft.removed && saved.isNotEmpty()) {
                Text(stringResource(R.string.profile_sensitive_will_remove), style = SettingsText.Footnote, color = PPInk.Ink2)
                Spacer(Modifier.width(8.dp))
                SmallLink(stringResource(R.string.profile_sensitive_undo), PPColor.Brand, "sensitiveField.$tag.undo", enabled) { onRemoved(false) }
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            if (typed.text.isEmpty()) {
                val hint = if (saved.isNotEmpty() && !draft.removed && masked.isNotEmpty()) {
                    stringResource(R.string.profile_sensitive_saved_hint, masked)
                } else placeholder
                Text(hint, style = SettingsText.Footnote, color = PPInk.Ink2)
            }
            BasicTextField(
                value = typed.text,
                onValueChange = {
                    val kept = maxLength?.let { max -> it.take(max) } ?: it
                    typed.type(kept)
                    onType(kept)
                },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                textStyle = SettingsText.Footnote.copy(color = PPInk.Ink, fontWeight = FontWeight.Medium),
                cursorBrush = SolidColor(PPInk.Blue),
                modifier = Modifier.fillMaxWidth().spokenField(label, typed.text).testTag("sensitiveField.$tag.input"),
            )
        }
    }
}

@Composable
private fun SmallLink(text: String, colour: Color, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text,
        style = SettingsText.Caption,
        fontWeight = FontWeight.SemiBold,
        color = if (enabled) PPInk.textFor(colour) else PPInk.Ink2,
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag),
    )
}

/** The line under the mobile number or the billing details after a save. */
@Composable
private fun NoteLine(note: ProfileNote, mobile: Boolean, tag: String) {
    when (note) {
        ProfileNote.Saved -> SaveNoteLine(stringResource(if (mobile) R.string.profile_mobile_saved else R.string.profile_billing_saved), ok = true, tag = tag, side = SettingsCardInset)
        is ProfileNote.PendingSync -> SaveNoteLine(note.label, ok = true, tag = tag, side = SettingsCardInset)
        ProfileNote.SavedOffline -> SaveNoteLine(stringResource(R.string.profile_saved_offline), ok = true, tag = tag, side = SettingsCardInset)
        is ProfileNote.TooLong -> SaveNoteLine(stringResource(R.string.profile_billing_too_long, note.max), ok = false, tag = tag, side = SettingsCardInset)
        ProfileNote.RulesUnavailable -> SaveNoteLine(stringResource(R.string.engine_failed), ok = false, tag = tag, side = SettingsCardInset)
        is ProfileNote.NotKept -> SaveNoteLine(
            stringResource(if (note.vat && note.utr) R.string.profile_billing_not_kept_both else if (note.vat) R.string.profile_billing_not_kept_vat else R.string.profile_billing_not_kept_utr),
            ok = false,
            tag = tag, side = SettingsCardInset,
        )
        is ProfileNote.RowCopyFailed -> SaveNoteLine(
            stringResource(R.string.profile_row_copy_failed, note.reason ?: stringResource(R.string.profile_row_copy_no_rules)),
            ok = false,
            tag = tag, side = SettingsCardInset,
        )
        is ProfileNote.Failed -> SaveNoteLine(
            stringResource(if (mobile) R.string.profile_mobile_not_saved else R.string.profile_billing_not_saved, note.message),
            ok = false,
            tag = tag, side = SettingsCardInset,
        )
        is ProfileNote.Refused -> SaveNoteLine(
            stringResource(if (mobile) R.string.profile_mobile_not_saved_plain else R.string.profile_billing_not_saved_plain),
            ok = false,
            tag = tag, side = SettingsCardInset,
        )
    }
}
