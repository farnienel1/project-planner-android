package us.projectplanner.android.ui.profile

import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.MyProfileFiguresData
import us.projectplanner.android.data.MyProfileFiguresLists
import us.projectplanner.android.data.MyProfileFiguresState
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.InitialsAvatar
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.settings.SettingsCard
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
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.PROFILE_PHOTO_UPLOAD_KIND
import us.projectplanner.android.data.ProfilePhotoOutcome
import us.projectplanner.android.data.ProfilePhotoSaver
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.profilePhotoProcessFailedMessage
import us.projectplanner.android.rulebook.profilePhotoTooLargeMessage
import us.projectplanner.android.rulebook.uploadMaxBytes
import us.projectplanner.android.ui.files.copyPicked
import java.io.File
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

/**
 * My Profile (A18): what [AccountData.profile] shows, and the mobile number and billing details editors (wave 3
 * slice 1). The writes are [OwnAccountWriter]'s, each through a rulebook write builder.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyProfileViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val writer: OwnAccountWriter,
    private val rowCopier: LinkedRowCopier,
    private val photos: ProfilePhotoSaver,
) : ViewModel() {
    private val data = MutableStateFlow<AccountData?>(null)
    private var session: Session? = null
    private var engine: RulebookEngine? = null

    val profile: StateFlow<AccountLoad<MyProfile>> = data
        .flatMapLatest { it?.profile ?: flowOf(AccountLoad.Loading) }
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

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        this.session = session
        engine = shared.engine
        data.value = accountData(session, shared, config, viewModelScope)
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
        viewModelScope.launch {
            val max = shared.engine.sensitiveValueMax()
            editState.update { it.copy(maxLength = max) }
        }
    }

    private val photoState = MutableStateFlow(ProfilePhotoUi())

    /** The photo's Change: the source dialog, "uploading" and the "Profile photo" alert (iOS `SettingsProfileDetailView`). */
    val photo: StateFlow<ProfilePhotoUi> = photoState.asStateFlow()

    /**
     * Change was tapped: the source dialog opens when the rulebook allows the change now (`offlineAvailability`, online
     * only); offline the alert says `OFFLINE_ONLINE_ONLY_MESSAGE` instead. iOS opens the dialog at once (it has no offline
     * check; the upload would fail later).
     */
    fun changePhoto() {
        if (photoState.value.uploading) return
        viewModelScope.launch {
            when (val gate = photos.gate()) {
                ActionGate.Enabled -> photoState.update { it.copy(choosing = true) }
                is ActionGate.Disabled -> photoState.update { it.copy(alert = PhotoAlert.Message(gate.message)) }
                ActionGate.RulesUnavailable -> photoState.update { it.copy(alert = PhotoAlert.RulesUnavailable) }
            }
        }
    }

    /** The source dialog closed (a source was chosen, or Cancel). */
    fun closePhotoChoice() = photoState.update { it.copy(choosing = false) }

    /** The "Profile photo" alert with [text] alone (no camera app). */
    fun showPhotoMessage(text: String) = photoState.update { it.copy(alert = PhotoAlert.Message(text)) }

    /** A picked photo could not be read: "Could not upload profile photo: " + `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`. */
    fun photoUnreadable() {
        viewModelScope.launch {
            val message = engine?.profilePhotoProcessFailedMessage()
            photoState.update { it.copy(alert = message?.let { m -> PhotoAlert.CouldNotUpload(m) } ?: PhotoAlert.RulesUnavailable) }
        }
    }

    /** A photo was picked or taken and copied to [file]: its square is chosen first (iOS `allowsEditing = true`). */
    fun cropPhoto(file: File) {
        photoState.value.cropping?.delete()
        photoState.update { it.copy(cropping = file) }
    }

    /** "Choose" on the square: the photo is prepared and sent. */
    internal fun photoCropped(square: PhotoSquare) {
        val file = photoState.value.cropping ?: return
        photoState.update { it.copy(cropping = null) }
        photoPicked(file, square)
    }

    /** "Cancel" on the square (or a photo that cannot be shown): nothing is sent and the copy is deleted. */
    fun cancelCrop(unreadable: Boolean = false) {
        photoState.value.cropping?.delete()
        photoState.update { it.copy(cropping = null) }
        if (unreadable) photoUnreadable()
    }

    /** The "Profile photo" alert's OK. */
    fun dismissPhotoAlert() = photoState.update { it.copy(alert = null) }

    /**
     * A photo was picked or taken and copied to [file] (deleted here when done). iOS `uploadPickedProfilePhoto` and
     * `UserStore.updateUserProfilePhoto`: the 40 MB / 50 MP check on the picked photo (`photoPrepareRefusal`, its words
     * alone, iOS `onRefused`), the redraw as JPEG under `UPLOAD_ALLOWED_TYPES.profile_photo.maxBytes`
     * ([ProfilePhotoJpeg], the rulebook's `PROFILE_PHOTO_TOO_LARGE_MESSAGE` / `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`),
     * then [ProfilePhotoSaver.save] (upload, then `users/{uid}`). The alert then says "Profile photo updated." or "Could
     * not upload profile photo: …", as iOS.
     */
    internal fun photoPicked(file: File, square: PhotoSquare? = null) {
        val s = session
        val e = engine
        if (s == null || e == null || photoState.value.uploading) {
            file.delete()
            return
        }
        photoState.update { it.copy(uploading = true, alert = null) }
        viewModelScope.launch {
            var prepared: File? = null
            var alert: PhotoAlert = PhotoAlert.RulesUnavailable
            try {
                alert = run {
                    when (val refused = photos.checkPicked(file)) {
                        null -> Unit
                        is ProfilePhotoOutcome.Refused -> return@run PhotoAlert.Message(refused.message)
                        else -> return@run PhotoAlert.RulesUnavailable
                    }
                    val maxBytes = e.uploadMaxBytes(PROFILE_PHOTO_UPLOAD_KIND) ?: return@run PhotoAlert.RulesUnavailable
                    val tooLarge = e.profilePhotoTooLargeMessage() ?: return@run PhotoAlert.RulesUnavailable
                    val failed = e.profilePhotoProcessFailedMessage() ?: return@run PhotoAlert.RulesUnavailable
                    val bytes = when (val fit = withContext(Dispatchers.Default) { ProfilePhotoJpeg.prepare(file, maxBytes, square) }) {
                        is ProfilePhotoFit.Result.Fits -> fit.bytes
                        ProfilePhotoFit.Result.TooLarge -> return@run PhotoAlert.CouldNotUpload(tooLarge)
                        ProfilePhotoFit.Result.EncodeFailed -> return@run PhotoAlert.CouldNotUpload(failed)
                    }
                    val out = File(file.parentFile, "profile-upload-${UUID.randomUUID()}.jpg")
                    prepared = out
                    val written = withContext(Dispatchers.IO) { runCatching { out.writeBytes(bytes) }.isSuccess }
                    if (!written) return@run PhotoAlert.CouldNotUpload(failed)
                    photoAlert(e, photos.save(s, out))
                }
                Feedback.saved(alert == PhotoAlert.Updated)
            } finally {
                val done = alert
                photoState.update { it.copy(uploading = false, alert = done) }
                val left = prepared
                withContext(NonCancellable + Dispatchers.IO) {
                    file.delete()
                    left?.delete()
                }
            }
        }
    }

    private suspend fun photoAlert(engine: RulebookEngine, outcome: ProfilePhotoOutcome): PhotoAlert = when (outcome) {
        ProfilePhotoOutcome.Saved -> PhotoAlert.Updated
        ProfilePhotoOutcome.PendingSync -> engine.offlinePendingSyncLabel()?.let { PhotoAlert.Message(it) } ?: PhotoAlert.RulesUnavailable
        is ProfilePhotoOutcome.Offline -> PhotoAlert.Message(outcome.message)
        ProfilePhotoOutcome.RulesUnavailable -> PhotoAlert.RulesUnavailable
        is ProfilePhotoOutcome.Refused -> PhotoAlert.CouldNotUpload(outcome.message)
        is ProfilePhotoOutcome.Failed -> PhotoAlert.CouldNotUpload(outcome.message)
    }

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
        if (this.visit != null) discard()
        this.visit = visit
    }

    /** iOS `ProfileLeaveGuard.onLeave`: Continue on "Unsaved changes" throws the drafts and notes away. */
    fun discard() {
        discards++
        editState.update { it.discarded() }
    }

    fun mobileChanged(text: String) = editState.update { it.copy(mobile = text, mobileNote = null) }

    fun vatChanged(text: String) = editState.update { it.copy(vat = it.typed(it.vat, text), billingNote = null) }

    fun utrChanged(text: String) = editState.update { it.copy(utr = it.typed(it.utr, text), billingNote = null) }

    fun vatRemoved(removed: Boolean) = editState.update { it.copy(vat = SensitiveDraft(removed = removed), billingNote = null) }

    fun utrRemoved(removed: Boolean) = editState.update { it.copy(utr = SensitiveDraft(removed = removed), billingNote = null) }

    /**
     * iOS `saveProfile`: the mobile number (when changed), then the billing details (when changed). Each is one rulebook
     * write ([OwnAccountWriter]); a refused one keeps its draft and says why.
     */
    fun save() {
        val s = session ?: return
        val e = engine ?: return
        val p = (profile.value as? AccountLoad.Ready)?.value ?: return
        val start = editState.value
        if (start.saving || !start.dirty(p)) return
        editState.update { it.copy(saving = true, mobileNote = null, billingNote = null) }
        val generation = discards
        viewModelScope.launch {
            var mobileDraft = start.mobile
            var vat = start.vat
            var utr = start.utr
            var queued = start.queued
            var mobileNote: ProfileNote? = null
            var billingNote: ProfileNote? = null
            val results = mutableListOf<OwnSave>()
            try {
                if (start.mobileDirty(p)) {
                    val next = start.mobileShown(p).trim()
                    val result = writer.saveMobileNumber(s, p.storedUser, next, queuedMobile = start.queued.mobile) {
                        // Pending sync, and the server confirms it later: the same copy then (known issue #47).
                        val row = p.linkedRow ?: return@saveMobileNumber
                        lateCopies.launch {
                            val note = rowCopier.copyOwnMobile(s, row, next).rowCopyNote() ?: return@launch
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
                        val copy = p.linkedRow?.let { rowCopier.copyOwnMobile(s, it, next) } ?: LinkedRowCopyResult.RulesUnavailable
                        copy.rowCopyNote()?.let { mobileNote = it }
                    }
                    if (result.kept()) {
                        mobileDraft = null
                        if (result == OwnSave.Queued) queued = queued.copy(mobile = next)
                    }
                }
                if (start.billingDirty(p)) {
                    val vatValue = start.vat.valueToSave(start.vatSaved(p))
                    val utrValue = start.utr.valueToSave(start.utrSaved(p))
                    val result = writer.saveBillingDetails(s, vatNumber = vatValue, utrNumber = utrValue)
                    results += result
                    billingNote = note(e, result)
                    if (result.kept()) {
                        vat = SensitiveDraft()
                        utr = SensitiveDraft()
                        if (result == OwnSave.Queued) {
                            queued = queued.copy(
                                vat = vatValue,
                                vatMasked = if (vatValue.isEmpty()) "" else e.maskSensitiveValue(vatValue).orEmpty(),
                                utr = utrValue,
                                utrMasked = if (utrValue.isEmpty()) "" else e.maskSensitiveValue(utrValue).orEmpty(),
                            )
                        }
                    }
                }
                // One feedback for the whole Save (iOS `saveProfile`).
                Feedback.saved(FeedbackOutcomes.own(results))
            } finally {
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
                    editState.update { it.copy(saving = false, mobile = m, vat = v, utr = u, queued = q, mobileNote = mn, billingNote = bn) }
                }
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

/** What the "Profile photo" alert says (iOS `profilePhotoUploadMessage`). */
sealed interface PhotoAlert {
    /** "Profile photo updated." */
    data object Updated : PhotoAlert

    /** The rulebook's words alone: a pick refusal (`photoPrepareRefusal`), `OFFLINE_ONLINE_ONLY_MESSAGE`, Pending sync. */
    data class Message(val text: String) : PhotoAlert

    /** "Could not upload profile photo: [detail]" ([detail] null: "Could not upload profile photo."). */
    data class CouldNotUpload(val detail: String?) : PhotoAlert

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : PhotoAlert
}

/** The photo row's state: the source dialog is open ([choosing]), a photo is being prepared and sent ([uploading]), the alert. */
data class ProfilePhotoUi(
    val choosing: Boolean = false,
    val uploading: Boolean = false,
    val alert: PhotoAlert? = null,
    /** The picked photo whose square is being chosen ([ProfilePhotoCropDialog]). */
    val cropping: File? = null,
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
    val photo by viewModel.photo.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noCamera = stringResource(R.string.profile_photo_no_camera)
    // The camera's file is kept across the activity being recreated while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        cameraPath = null
        if (shot == null) return@rememberLauncherForActivityResult
        if (taken && shot.length() > 0) viewModel.cropPhoto(shot) else shot.delete()
    }
    val library = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri ?: return@rememberPhonePicker
        scope.launch {
            val copied = copyPicked(context, uri, { File(context.cacheDir, PHOTO_FOLDER).apply { mkdirs() } }, "profile", "")
            if (copied != null) viewModel.cropPhoto(copied) else viewModel.photoUnreadable()
        }
    }
    // iOS offers "Take Photo" only when `UIImagePickerController.isSourceTypeAvailable(.camera)`.
    val hasCamera = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    val takePhoto: () -> Unit = {
        viewModel.closePhotoChoice()
        // The camera writes into the viewers' folder (their FileProvider); the file is deleted once sent.
        val file = File(File(context.cacheDir, "viewer").apply { mkdirs() }, "profile-photo-${UUID.randomUUID()}.jpg")
        cameraPath = file.path
        try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file))
        } catch (e: ActivityNotFoundException) {
            cameraPath = null
            file.delete()
            viewModel.showPhotoMessage(noCamera)
        }
    }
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
            onChangePhoto = viewModel::changePhoto,
            onTakePhoto = takePhoto.takeIf { hasCamera },
            onPhotoLibrary = {
                viewModel.closePhotoChoice()
                library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onClosePhotoChoice = viewModel::closePhotoChoice,
            onDismissPhotoAlert = viewModel::dismissPhotoAlert,
        ),
        figures,
        photo,
    )
    photo.cropping?.let { file ->
        ProfilePhotoCropDialog(file, onCancel = viewModel::cancelCrop, onUnreadable = { viewModel.cancelCrop(unreadable = true) }, onChoose = viewModel::photoCropped)
    }
}

/** The cache folder a picked profile photo is copied into before it is redrawn (deleted once sent). */
private const val PHOTO_FOLDER = "profile-photo"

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
) {
    val ready = (profile as? AccountLoad.Ready)?.value
    // iOS `ProfileLeaveGuard`: Back asks first while the mobile number or a billing field is unsaved.
    UnsavedLeaveGuard(dirty = ready != null && edit.dirty(ready), onLeave = onBack) { back ->
        WithSaveBar(
            bar = {
                if (ready != null) StickySaveBar(dirty = edit.dirty(ready), saving = edit.saving, onSave = actions.onSave, tag = "settingsProfileDetail.save")
            },
        ) {
            ProfilePage(profile, back, onSettings, edit, actions, figures, photo)
        }
    }
    if (photo.choosing) PhotoSourceDialog(actions)
    photo.alert?.let { PhotoAlertDialog(it, actions.onDismissPhotoAlert) }
}

/**
 * iOS `confirmationDialog("Profile photo")`: "Take Photo" (only with a camera), "Photo Library", Cancel. Android's
 * photo picker has no square crop as iOS's `allowsEditing` does (known issue #172).
 */
@Composable
private fun PhotoSourceDialog(actions: ProfileActions) {
    AlertDialog(
        onDismissRequest = actions.onClosePhotoChoice,
        title = { Text(stringResource(R.string.profile_photo), modifier = Modifier.testTag("settingsProfileSheetsModifier.title")) },
        text = {
            Column {
                actions.onTakePhoto?.let { take ->
                    TextButton(onClick = take, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settingsProfileSheetsModifier.takePhoto")) {
                        Text(stringResource(R.string.profile_photo_take))
                    }
                }
                TextButton(
                    onClick = actions.onPhotoLibrary,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settingsProfileSheetsModifier.photoLibrary"),
                ) { Text(stringResource(R.string.profile_photo_library)) }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onClosePhotoChoice, modifier = Modifier.testTag("settingsProfileSheetsModifier.cancel")) {
                Text(stringResource(R.string.profile_photo_cancel))
            }
        },
    )
}

/** iOS `.alert("Profile photo")` with OK and the message. */
@Composable
private fun PhotoAlertDialog(alert: PhotoAlert, onDismiss: () -> Unit) {
    val message = when (alert) {
        PhotoAlert.Updated -> stringResource(R.string.profile_photo_updated)
        is PhotoAlert.Message -> alert.text
        is PhotoAlert.CouldNotUpload -> alert.detail?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.profile_photo_upload_failed, it) }
            ?: stringResource(R.string.profile_photo_upload_failed_plain)
        PhotoAlert.RulesUnavailable -> stringResource(R.string.engine_failed)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_photo)) },
        text = { Text(message, modifier = Modifier.testTag("settingsProfileSheetsModifier.message")) },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("settingsProfileSheetsModifier.ok")) {
                Text(stringResource(R.string.profile_photo_ok))
            }
        },
    )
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
                Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onSettings)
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
            item { GroupTitle(stringResource(R.string.profile_section_image)) }
            item {
                SettingsCard {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        RemotePhoto(p.photoUrl, 52.dp, Modifier.testTag("settingsProfileDetail.photo")) { InitialsAvatar(name, 52.dp) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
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
                    MobileRow(edit.mobileShown(p), enabled = !edit.saving, onChange = actions.onMobile)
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
                    p.employment?.let {
                        CardDivider()
                        ValueRow(stringResource(R.string.profile_employment_type), it, "settingsProfileDetail.employmentType")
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
                item { GroupTitle(stringResource(R.string.profile_section_billing)) }
                item {
                    SettingsCard {
                        // Web My Profile's words and rule: not read is not "none saved", so there is nothing to type over.
                        if (!p.billingLoaded) {
                            Text(
                                stringResource(R.string.profile_billing_not_loaded),
                                style = SettingsText.Caption,
                                color = PPInk.Ink2,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("settingsProfileDetail.billingNotLoaded"),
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
                                onType = actions.onUtr,
                                onRemoved = actions.onUtrRemoved,
                            )
                        }
                        edit.billingNote?.let { NoteLine(it, mobile = false, tag = "settingsProfileDetail.billingMessage") }
                    }
                }
                item { SettingsFooter(stringResource(R.string.profile_billing_footer, p.exportOptionLabel)) }
            }
        }
    }
}

/** iOS `mobileRow`: "Mobile number" with the number editable at the end of the row. */
@Composable
private fun MobileRow(value: String, enabled: Boolean, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.profile_mobile), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (value.isEmpty()) {
                Text(stringResource(R.string.profile_mobile_hint), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.End)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = PPInk.Ink2, textAlign = TextAlign.End),
                modifier = Modifier.fillMaxWidth().testTag("settingsProfileDetail.mobileNumber"),
            )
        }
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
    onType: (String) -> Unit,
    onRemoved: (Boolean) -> Unit,
) {
    var revealed by rememberSaveable(tag) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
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
            if (draft.typed.isEmpty()) {
                val hint = if (saved.isNotEmpty() && !draft.removed && masked.isNotEmpty()) {
                    stringResource(R.string.profile_sensitive_saved_hint, masked)
                } else placeholder
                Text(hint, style = SettingsText.Footnote, color = PPInk.Ink2)
            }
            BasicTextField(
                value = draft.typed,
                onValueChange = onType,
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                textStyle = SettingsText.Footnote.copy(color = PPInk.Ink, fontWeight = FontWeight.Medium),
                modifier = Modifier.fillMaxWidth().testTag("sensitiveField.$tag.input"),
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
        ProfileNote.Saved -> SaveNoteLine(stringResource(if (mobile) R.string.profile_mobile_saved else R.string.profile_billing_saved), ok = true, tag = tag)
        is ProfileNote.PendingSync -> SaveNoteLine(note.label, ok = true, tag = tag)
        ProfileNote.SavedOffline -> SaveNoteLine(stringResource(R.string.profile_saved_offline), ok = true, tag = tag)
        is ProfileNote.TooLong -> SaveNoteLine(stringResource(R.string.profile_billing_too_long, note.max), ok = false, tag = tag)
        ProfileNote.RulesUnavailable -> SaveNoteLine(stringResource(R.string.engine_failed), ok = false, tag = tag)
        is ProfileNote.RowCopyFailed -> SaveNoteLine(
            stringResource(R.string.profile_row_copy_failed, note.reason ?: stringResource(R.string.profile_row_copy_no_rules)),
            ok = false,
            tag = tag,
        )
        is ProfileNote.Failed -> SaveNoteLine(
            stringResource(if (mobile) R.string.profile_mobile_not_saved else R.string.profile_billing_not_saved, note.message),
            ok = false,
            tag = tag,
        )
        is ProfileNote.Refused -> SaveNoteLine(
            stringResource(if (mobile) R.string.profile_mobile_not_saved_plain else R.string.profile_billing_not_saved_plain),
            ok = false,
            tag = tag,
        )
    }
}
