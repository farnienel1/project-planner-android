package us.projectplanner.android.ui.profile

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.PROFILE_PHOTO_UPLOAD_KIND
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.PhotoOwner
import us.projectplanner.android.data.ProfilePhotoOutcome
import us.projectplanner.android.data.ProfilePhotoSaving
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.PhotoRedraw
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.profilePhotoProcessFailedMessage
import us.projectplanner.android.rulebook.profilePhotoRedraw
import us.projectplanner.android.rulebook.profilePhotoTooLargeMessage
import us.projectplanner.android.rulebook.uploadMaxBytes
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.clearDayOld
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.keepForPage
import us.projectplanner.android.ui.files.rememberPhonePicker
import java.io.File
import java.util.UUID

// Changing a profile photo: My Profile's own (parity A18; iOS `SettingsProfileDetailView`) and Edit user's, somebody
// else's (parity A56; iOS `EditUserView`). The iPhone's two pages have the same dialog, picker, upload and alert, so
// both use this one.

/** What the "Profile photo" alert says (iOS `profilePhotoUploadMessage`). */
sealed interface PhotoAlert {
    /** "Profile photo updated." */
    data object Updated : PhotoAlert

    /** The rulebook's words alone: a pick refusal (`photoPrepareRefusal`), `OFFLINE_ONLINE_ONLY_MESSAGE`, Pending sync. */
    data class Message(val text: String) : PhotoAlert

    /** "Could not upload profile photo: [detail]" ([detail] null: "Could not upload profile photo."). */
    data class CouldNotUpload(val detail: String?) : PhotoAlert

    /** The photo whose square was being chosen when Android closed the app is gone from the phone ([ProfilePhotoChange.reopen]). */
    data object Gone : PhotoAlert

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : PhotoAlert
}

/** The photo's state: the source dialog is open ([choosing]), a photo is being prepared and sent ([uploading]), the alert. */
data class ProfilePhotoUi(
    val choosing: Boolean = false,
    val uploading: Boolean = false,
    val alert: PhotoAlert? = null,
    /** The picked photo whose square is being chosen ([ProfilePhotoCropDialog]). */
    val cropping: File? = null,
)

/** Who changes the photo, and whose it is ([owner]; null: the page has not got them, and nothing is sent). */
internal class PhotoTarget(val session: Session, val engine: RulebookEngine, val owner: suspend () -> PhotoOwner?)

/**
 * One page's photo change. [sendScope] runs the upload: a page that goes away on Back gives one that outlives it, as the
 * iPhone's upload carries on. [target] is null until the page is open.
 */
internal class ProfilePhotoChange(
    private val scope: CoroutineScope,
    private val photos: ProfilePhotoSaving,
    private val sendScope: CoroutineScope = scope,
    private val files: CoroutineDispatcher = Dispatchers.IO,
    private val prepare: suspend (File, Long, PhotoRedraw, PhotoSquare?) -> ProfilePhotoFit.Result = { file, maxBytes, numbers, square ->
        withContext(Dispatchers.Default) { ProfilePhotoJpeg.prepare(file, maxBytes, numbers, square) }
    },
    /** Photos that would replace each other are sent one after the other, so the one chosen last is the one that stays ([OwnSaveTurns]). */
    private val turn: Mutex = Mutex(),
    private val target: () -> PhotoTarget?,
) {
    private val state = MutableStateFlow(ProfilePhotoUi())
    val ui: StateFlow<ProfilePhotoUi> = state.asStateFlow()

    private val _failed = MutableStateFlow<LateReason?>(null)

    /**
     * A photo that was sent and not kept, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]),
     * in the alert's words and until its OK. Not what stops one before it is sent: nothing was being saved yet.
     */
    val failed: StateFlow<LateReason?> = _failed.asStateFlow()

    /** [failed] is said over the app instead. False: there was none. */
    fun failedTold(): Boolean {
        if (_failed.value == null) return false
        dismissAlert()
        return true
    }

    private fun PhotoAlert.late(): LateReason? = when (this) {
        is PhotoAlert.Message -> LateReason.Words(text)
        is PhotoAlert.CouldNotUpload ->
            detail?.takeIf { it.isNotBlank() }?.let { LateReason.Own(R.string.profile_photo_upload_failed, detail = it) } ?: LateReason.Own(R.string.profile_photo_upload_failed_plain)
        PhotoAlert.RulesUnavailable -> LateReason.NoRules()
        PhotoAlert.Updated, PhotoAlert.Gone -> null
    }

    /** The library's photo on its way ([libraryPhoto]). */
    private var coming: Job? = null

    /**
     * Change (or the camera on the photo) was tapped: the source dialog opens when the rulebook allows the change now
     * (`offlineAvailability`, online only); offline the alert says `OFFLINE_ONLINE_ONLY_MESSAGE` instead. iOS opens the
     * dialog at once (it has no offline check; the upload would fail later).
     */
    fun start() {
        if (state.value.uploading) return
        scope.launch {
            when (val gate = photos.gate()) {
                ActionGate.Enabled -> state.update { it.copy(choosing = true) }
                is ActionGate.Disabled -> state.update { it.copy(alert = PhotoAlert.Message(gate.message)) }
                ActionGate.RulesUnavailable -> state.update { it.copy(alert = PhotoAlert.RulesUnavailable) }
            }
        }
    }

    /** The source dialog closed (a source was chosen, or Cancel). */
    fun closeChoice() = state.update { it.copy(choosing = false) }

    /** The "Profile photo" alert with [text] alone (no camera app). */
    fun showMessage(text: String) = state.update { it.copy(alert = PhotoAlert.Message(text)) }

    /** A picked photo could not be read: "Could not upload profile photo: " + `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`. */
    fun photoUnreadable() {
        scope.launch {
            val message = target()?.engine?.profilePhotoProcessFailedMessage()
            state.update { it.copy(alert = message?.let { m -> PhotoAlert.CouldNotUpload(m) } ?: PhotoAlert.RulesUnavailable) }
        }
    }

    /**
     * A photo was picked from the library: [copy] copies it to the app (null: it could not be read), then its square is chosen.
     * Here and not on the page: Android makes the page again when the phone is turned, and a photo on its way was lost then.
     * One picked or taken meanwhile takes its place ([copy], cancelled, leaves no file behind).
     */
    fun libraryPhoto(copy: suspend () -> File?) {
        coming?.cancel()
        coming = scope.launch {
            val file = copy()
            if (file != null) chooseSquare(file) else photoUnreadable()
        }
    }

    /** A photo was taken: its square is chosen first (iOS `allowsEditing = true`). */
    fun crop(file: File) {
        coming?.cancel()
        chooseSquare(file)
    }

    private fun chooseSquare(file: File) {
        state.value.cropping?.delete()
        state.update { it.copy(cropping = file) }
    }

    /** The photo whose square is being chosen, for `KeepFilledForm`: Android may close the app over it (known issue #810). */
    fun filled(): String? {
        keptForPage = state.value.cropping?.keepForPage()
        return keptForPage?.path
    }

    /** What [filled] handed to the page: it may come back for it ([reopen]). */
    private var keptForPage: File? = null

    /** [filled] back, unless another photo is on its way; one gone from the phone is said, or it would only not be there. */
    fun reopen(filled: String) {
        val file = File(filled).takeIf { it.length() > 0 }
        state.update {
            when {
                it.cropping != null || it.uploading -> it
                file != null -> it.copy(cropping = file)
                else -> it.copy(alert = PhotoAlert.Gone)
            }
        }
    }

    /** "Choose" on the square: the photo is prepared and sent. */
    fun cropped(square: PhotoSquare) {
        val file = state.value.cropping ?: return
        state.update { it.copy(cropping = null) }
        send(file, square)
    }

    /** "Cancel" on the square (or a photo that cannot be shown): nothing is sent and the copy is deleted. */
    fun cancelCrop(unreadable: Boolean = false) {
        state.value.cropping?.delete()
        state.update { it.copy(cropping = null) }
        if (unreadable) photoUnreadable()
    }

    /** The "Profile photo" alert's OK. */
    fun dismissAlert() {
        _failed.value = null
        state.update { it.copy(alert = null) }
    }

    /**
     * A photo was picked or taken and copied to [file] (deleted here when done). iOS `uploadPickedProfilePhoto` and
     * `UserStore.updateUserProfilePhoto`: the 40 MB / 50 MP check on the picked photo (`photoPrepareRefusal`, its words
     * alone, iOS `onRefused`), the redraw as JPEG under `UPLOAD_ALLOWED_TYPES.profile_photo.maxBytes` with the numbers of
     * `PROFILE_PHOTO_PHONE_REDRAW` ([ProfilePhotoJpeg], the rulebook's `PROFILE_PHOTO_TOO_LARGE_MESSAGE` / `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`),
     * then [ProfilePhotoSaving.save] (upload, then the person's `users` document). The alert then says "Profile photo
     * updated." or "Could not upload profile photo: …", as iOS.
     */
    fun send(file: File, square: PhotoSquare? = null) {
        val whose = target()
        if (whose == null || state.value.uploading) {
            file.delete()
            return
        }
        val e = whose.engine
        _failed.value = null
        state.update { it.copy(uploading = true, alert = null) }
        sendScope.launch {
            var prepared: File? = null
            var alert: PhotoAlert = PhotoAlert.RulesUnavailable
            var kept = false
            try {
                alert = turn.withLock {
                    when (val refused = photos.checkPicked(file)) {
                        null -> Unit
                        is ProfilePhotoOutcome.Refused -> return@withLock PhotoAlert.Message(refused.message)
                        else -> return@withLock PhotoAlert.RulesUnavailable
                    }
                    val maxBytes = e.uploadMaxBytes(PROFILE_PHOTO_UPLOAD_KIND) ?: return@withLock PhotoAlert.RulesUnavailable
                    val tooLarge = e.profilePhotoTooLargeMessage() ?: return@withLock PhotoAlert.RulesUnavailable
                    val failed = e.profilePhotoProcessFailedMessage() ?: return@withLock PhotoAlert.RulesUnavailable
                    val numbers = e.profilePhotoRedraw() ?: return@withLock PhotoAlert.RulesUnavailable
                    val bytes = when (val fit = prepare(file, maxBytes, numbers, square)) {
                        is ProfilePhotoFit.Result.Fits -> fit.bytes
                        ProfilePhotoFit.Result.TooLarge -> return@withLock PhotoAlert.CouldNotUpload(tooLarge)
                        ProfilePhotoFit.Result.EncodeFailed -> return@withLock PhotoAlert.CouldNotUpload(failed)
                    }
                    val out = File(file.parentFile, "profile-upload-${UUID.randomUUID()}.jpg")
                    prepared = out
                    val written = withContext(files) { runCatching { out.writeBytes(bytes) }.isSuccess }
                    if (!written) return@withLock PhotoAlert.CouldNotUpload(failed)
                    val outcome = photos.save(whose.session, out, whose.owner() ?: return@withLock PhotoAlert.RulesUnavailable)
                    kept = outcome == ProfilePhotoOutcome.Saved || outcome == ProfilePhotoOutcome.PendingSync
                    alertFor(e, outcome)
                }
                Feedback.saved(alert == PhotoAlert.Updated)
            } finally {
                val done = alert
                state.update { it.copy(uploading = false, alert = done) }
                if (!kept) _failed.value = done.late()
                val left = prepared
                withContext(NonCancellable + files) {
                    file.delete()
                    left?.delete()
                }
            }
        }
    }

    /**
     * The page was left and may be opened again: a photo still on its way, or whose square was not chosen, does not open its
     * square there. A photo being sent goes on: "Profile photo updated." is said at the next visit, and one that did not go
     * through over the app ([failed]).
     */
    fun leave() {
        coming?.cancel()
        closeChoice()
        cancelCrop()
    }

    /**
     * The page is gone: a photo whose square was still being chosen is let go. Not one the page keeps ([filled]): Android closes a
     * page behind another app this way too, and it comes back with it. The clean-ups of old picks and sign-out delete that one.
     */
    fun close() {
        state.value.cropping?.takeIf { it != keptForPage }?.delete()
    }

    private suspend fun alertFor(engine: RulebookEngine, outcome: ProfilePhotoOutcome): PhotoAlert = when (outcome) {
        ProfilePhotoOutcome.Saved -> PhotoAlert.Updated
        ProfilePhotoOutcome.PendingSync -> engine.offlinePendingSyncLabel()?.let { PhotoAlert.Message(it) } ?: PhotoAlert.RulesUnavailable
        is ProfilePhotoOutcome.Offline -> PhotoAlert.Message(outcome.message)
        ProfilePhotoOutcome.RulesUnavailable -> PhotoAlert.RulesUnavailable
        is ProfilePhotoOutcome.Refused -> PhotoAlert.CouldNotUpload(outcome.message)
        is ProfilePhotoOutcome.Failed -> PhotoAlert.CouldNotUpload(outcome.message)
    }
}

/** What the source dialog's two rows open: the phone's camera ([takePhoto] null: the phone has none) and its photos. */
internal class ProfilePhotoSource(val takePhoto: (() -> Unit)?, val library: () -> Unit)

/** The camera and the photo picker for [change]; what comes back goes to its square ([ProfilePhotoCropping]). */
@Composable
internal fun rememberProfilePhotoSource(change: ProfilePhotoChange): ProfilePhotoSource {
    val context = LocalContext.current
    val noCamera = stringResource(R.string.profile_photo_no_camera)
    KeepFilledForm(now = change::filled, reopen = change::reopen)
    LaunchedEffect(Unit) { clearDayOld { File(context.cacheDir, PHOTO_FOLDER) } }
    // The camera's file is kept across the activity being recreated while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        cameraPath = null
        if (shot == null) return@rememberLauncherForActivityResult
        if (taken && shot.length() > 0) change.crop(shot) else shot.delete()
    }
    val library = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri ?: return@rememberPhonePicker
        // The copy may outlast this page.
        val app = context.applicationContext
        change.libraryPhoto { copyPicked(app, uri, { File(app.cacheDir, PHOTO_FOLDER).apply { mkdirs() } }, "profile", "") }
    }
    // iOS offers "Take Photo" only when `UIImagePickerController.isSourceTypeAvailable(.camera)`.
    val hasCamera = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    val takePhoto: () -> Unit = {
        change.closeChoice()
        // The camera writes into the viewers' folder (their FileProvider); the file is deleted once sent.
        val file = File(File(context.cacheDir, "viewer").apply { mkdirs() }, "profile-photo-${UUID.randomUUID()}.jpg")
        cameraPath = file.path
        try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file))
        } catch (e: ActivityNotFoundException) {
            cameraPath = null
            file.delete()
            change.showMessage(noCamera)
        }
    }
    return ProfilePhotoSource(takePhoto.takeIf { hasCamera }) {
        change.closeChoice()
        library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

/** The square of the photo just picked or taken, while it is being chosen. */
@Composable
internal fun ProfilePhotoCropping(photo: ProfilePhotoUi, change: ProfilePhotoChange) {
    photo.cropping?.let { file ->
        ProfilePhotoCropDialog(file, onCancel = change::cancelCrop, onUnreadable = { change.cancelCrop(unreadable = true) }, onChoose = change::cropped)
    }
}

/** The source dialog and the alert, whichever [photo] has open; [tag] names their buttons. */
@Composable
internal fun ProfilePhotoDialogs(photo: ProfilePhotoUi, onTakePhoto: (() -> Unit)?, onPhotoLibrary: () -> Unit, onCloseChoice: () -> Unit, onDismissAlert: () -> Unit, tag: String) {
    if (photo.choosing) PhotoSourceDialog(onTakePhoto, onPhotoLibrary, onCloseChoice, tag)
    photo.alert?.let { PhotoAlertDialog(it, onDismissAlert, tag) }
}

/** iOS `confirmationDialog("Profile photo")`: "Take Photo" (only with a camera), "Photo Library", Cancel. */
@Composable
private fun PhotoSourceDialog(onTakePhoto: (() -> Unit)?, onPhotoLibrary: () -> Unit, onClose: () -> Unit, tag: String) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.profile_photo), modifier = Modifier.testTag("$tag.title")) },
        text = {
            Column {
                onTakePhoto?.let { take ->
                    TextButton(onClick = take, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$tag.takePhoto")) {
                        Text(stringResource(R.string.profile_photo_take))
                    }
                }
                TextButton(
                    onClick = onPhotoLibrary,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$tag.photoLibrary"),
                ) { Text(stringResource(R.string.profile_photo_library)) }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("$tag.cancel")) {
                Text(stringResource(R.string.profile_photo_cancel))
            }
        },
    )
}

/** iOS `.alert("Profile photo")` with OK and the message. */
@Composable
private fun PhotoAlertDialog(alert: PhotoAlert, onDismiss: () -> Unit, tag: String) {
    if (LocalAppLockCovering.current) return
    val message = when (alert) {
        PhotoAlert.Updated -> stringResource(R.string.profile_photo_updated)
        is PhotoAlert.Message -> alert.text
        is PhotoAlert.CouldNotUpload -> alert.detail?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.profile_photo_upload_failed, it) }
            ?: stringResource(R.string.profile_photo_upload_failed_plain)
        PhotoAlert.Gone -> stringResource(R.string.profile_photo_gone)
        PhotoAlert.RulesUnavailable -> stringResource(R.string.engine_failed)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_photo)) },
        text = { Text(message, modifier = Modifier.testTag("$tag.message")) },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("$tag.ok")) {
                Text(stringResource(R.string.profile_photo_ok))
            }
        },
    )
}

/** The cache folder a picked profile photo is copied into before it is redrawn (deleted once sent). */
private const val PHOTO_FOLDER = "profile-photo"
