package us.projectplanner.android.ui.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.PhoneLogoRedraw
import java.io.File
import java.util.UUID

/*
 * Picking a file or photo for a deadline, a task or a variation (parity A42, A43, A52): the camera, the photo library and the phone's files,
 * each copied into the app's own folder, checked by the rulebook (`uploadAllowed`, `photoPrepareRefusal`) and, for a photo,
 * drawn again, so where it was taken does not go up with it ([preparePick]). Nothing is uploaded here.
 */

/** A picked file, checked and ready to upload: [source] is the app's own copy (of a photo: its redraw), [contentType] what the rulebook read from it. */
data class PickedFile(val source: UploadSource, val contentType: String) {
    val name: String get() = source.fileName
    val isImage: Boolean get() = contentType.startsWith("image/")
}

/** What picking a file came to. */
sealed interface PickResult {
    data class Ready(val file: PickedFile) : PickResult

    /** The rulebook's words, or that a photo could not be read. The copy is gone. */
    data class Refused(val message: String) : PickResult

    /** "Couldn't load the rules — try again". The copy is kept, to try again with. */
    data object RulesUnavailable : PickResult
}

/** The checks of a picked file of one upload [kind]. */
class AttachmentIntake(
    private val uploads: AttachmentUploads,
    private val kind: String,
    /** [PhoneLogoRedraw] in the app; a fake in tests. */
    private val redraw: LogoRedraw,
    /** What is said of a photo that can't be redrawn (`upload_photo_unreadable`). */
    private val unreadable: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Every photo becomes a JPEG, a PNG too (a variation's, as on the iPhone). */
    private val jpegOnly: Boolean = false,
) {
    /** Why a file of this size and type is not even copied; null: go on. */
    suspend fun before(name: String, type: String?, sizeBytes: Long): PickResult? = when (val checked = uploads.checkBeforeCopy(kind, name, type, sizeBytes)) {
        null, is UploadCheckResult.Allowed -> null
        is UploadCheckResult.Refused -> PickResult.Refused(checked.message)
        UploadCheckResult.RulesUnavailable -> PickResult.RulesUnavailable
    }

    /** [source] made ready ([preparePick]). A photo's own copy is then gone, and the answer holds its redraw. */
    suspend fun take(source: UploadSource): PickResult = when (val made = preparePick(source, uploads.picks(kind), redraw, jpegOnly, keepUnanswered = true)) {
        is PreparedPick.Ready -> PickResult.Ready(PickedFile(made.source, made.contentType))
        is PreparedPick.Refused -> PickResult.Refused(made.message)
        PreparedPick.Unreadable -> PickResult.Refused(unreadable)
        PreparedPick.RulesUnavailable -> PickResult.RulesUnavailable
    }

    /** Deletes the app's copy of a file no longer wanted. */
    suspend fun drop(source: UploadSource) {
        withContext(io) { source.file.delete() }
    }

    /** [drop] of [source] once [take] answered [taken]: its redraw too. */
    suspend fun drop(source: UploadSource, taken: PickResult) {
        drop(source)
        if (taken is PickResult.Ready) drop(taken.file.source)
    }

    companion object {
        fun forApp(context: Context, uploads: AttachmentUploads, kind: String, jpegOnly: Boolean = false): AttachmentIntake {
            // The page's own context would be kept by what runs on after it.
            val app = context.applicationContext
            return AttachmentIntake(uploads, kind, PhoneLogoRedraw({ pickedFolder(app) }, shrinkPng = false), context.getString(R.string.upload_photo_unreadable), jpegOnly = jpegOnly)
        }
    }
}

/**
 * The files on their way to a form: moved from the camera or copied from the phone, then checked. All of it runs in the form's own
 * [scope] and not in the page's: Android makes the page again when the phone is turned, and a photo on its way was lost
 * then. [changed] says how many there are: Save waits for them, or it would go without them.
 */
class ComingFiles(private val scope: CoroutineScope, private val changed: (Int) -> Unit) {
    private var form = 0
    private var count = 0

    /** [work] can ask whether its file is still wanted: once the form has closed, the file is deleted and nothing is said of it. */
    fun bring(work: suspend (wanted: () -> Boolean) -> Unit) {
        val mine = form
        changed(++count)
        scope.launch {
            try {
                work { form == mine }
            } finally {
                if (form == mine) changed(--count)
            }
        }
    }

    /** As [bring], in the place of what is on its way: for a form that takes one file, where the one picked last is the one meant. */
    fun bringInstead(work: suspend (wanted: () -> Boolean) -> Unit) {
        formClosed()
        bring(work)
    }

    /** The form closed: the next one waits for none of these. */
    fun formClosed() {
        form++
        count = 0
        changed(0)
    }

    /** "Stop waiting": the form goes on without what is on its way, which is given up. */
    fun stopWaiting() = formClosed()
}

/** [work]'s answer, or null and [work] stopped as soon as its file is no longer [wanted]: it would hold a slow line beside the next one. */
internal suspend fun <T : Any> whileWanted(wanted: () -> Boolean, work: suspend () -> T?): T? = coroutineScope {
    val made = async { work() }
    while (made.isActive && wanted()) withTimeoutOrNull(WANTED_LOOK_MS) { made.join() }
    if (made.isActive) null.also { made.cancel() } else made.await()
}

private const val WANTED_LOOK_MS = 250L

/**
 * One picked file for the form it was picked for: its [facts], [before] asked of them, then its [copy], given with [give]. As
 * soon as the file is no longer [wanted] either is stopped, and nothing is said; [failed] when it could not be read.
 */
internal suspend fun takePicked(
    wanted: () -> Boolean,
    facts: suspend () -> PickedFacts?,
    before: suspend (name: String, type: String?, size: Long) -> Boolean,
    copy: suspend (name: String) -> File?,
    give: suspend (UploadSource) -> Unit,
    failed: () -> Unit,
) {
    fun unread() { if (wanted()) failed() }
    val picked = whileWanted(wanted, facts) ?: return unread()
    if (!wanted() || (picked.size != null && !before(picked.name, picked.type, picked.size))) return
    val file = whileWanted(wanted) { copy(picked.name) } ?: return unread()
    give(UploadSource(file, picked.name.ifEmpty { file.name }, picked.type, photo = picked.type?.startsWith("image/") == true))
}

/** Opens the camera, the photo library or the phone's files. */
class AttachmentPicker(val camera: () -> Unit, val library: () -> Unit, val files: () -> Unit)

/** Picked copies wait here until they are uploaded or dropped; the ones a killed app left go after a day. */
internal fun pickedFolder(context: Context) = File(context.cacheDir, "attachments").apply { mkdirs() }

/**
 * The three ways to pick a file. [before] is asked before a file is copied (its name, type and size; false: it was refused
 * and said so), [onPicked] has the app's copy, [onFailed] a file that could not be read, or a phone with no camera app.
 */
@Composable
fun rememberAttachmentPicker(
    /** The form's [ComingFiles.bring]: the file is moved or copied there, where turning the phone does not lose it and Save waits for it. */
    bring: (suspend (wanted: () -> Boolean) -> Unit) -> Unit,
    before: suspend (String, String?, Long) -> Boolean,
    onPicked: (UploadSource) -> Unit,
    onFailed: (String) -> Unit,
    /** Not null: several can be picked at once. Told how many were, it answers how many are taken. */
    several: ((Int) -> Int)? = null,
): AttachmentPicker {
    val context = LocalContext.current
    // What is copied outlives this page, so it never holds on to it.
    val app = context.applicationContext
    val brings by rememberUpdatedState(bring)
    val asks by rememberUpdatedState(before)
    val gives by rememberUpdatedState(onPicked)
    val fails by rememberUpdatedState(onFailed)
    val room by rememberUpdatedState(several)
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    val noCamera = stringResource(R.string.pay_claims_no_camera)
    val cameraName = stringResource(R.string.attach_camera_name)
    // Kept across the activity being made again while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { clearDayOld { pickedFolder(context) } }

    /** [source] for the form it was picked for; closed since, the copy goes. */
    suspend fun give(source: UploadSource, wanted: () -> Boolean) {
        if (wanted()) gives(source) else withContext(Dispatchers.IO) { source.file.delete() }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        val takenAt = System.currentTimeMillis()
        cameraPath = null
        if (shot != null) brings { wanted ->
            // Out of the viewer's folder, which is emptied by the hour, into this form's own.
            val file = withContext(Dispatchers.IO) {
                if (!taken || shot.length() <= 0) null.also { shot.delete() }
                else File(pickedFolder(app), shot.name).takeIf { shot.renameTo(it) || runCatching { shot.copyTo(it, overwrite = true); shot.delete() }.isSuccess }
            }
            if (file != null) give(UploadSource(file, cameraName, null, photo = true, takenAtMs = takenAt), wanted) else if (taken && wanted()) fails(unreadable)
        }
    }
    suspend fun take(uri: Uri, wanted: () -> Boolean) = takePicked(
        wanted, facts = { pickedFacts(app, uri) }, before = { name, type, size -> asks(name, type, size) },
        copy = { name -> copyPicked(app, uri, { pickedFolder(app) }, "attachment", name) }, give = { give(it, wanted) }, failed = { fails(unreadable) },
    )
    fun adopt(uris: List<Uri>) {
        val taken = uris.take(room?.takeIf { uris.isNotEmpty() }?.invoke(uris.size) ?: 1)
        if (taken.isEmpty()) return
        brings { wanted -> for (uri in taken) if (wanted()) take(uri, wanted) }
    }
    val library = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { adopt(listOfNotNull(it)) }
    val files = rememberPhonePicker(ActivityResultContracts.OpenDocument()) { adopt(listOfNotNull(it)) }
    val libraryOfSeveral = rememberPhonePicker(ActivityResultContracts.PickMultipleVisualMedia()) { adopt(it) }
    val severalFiles = rememberPhonePicker(ActivityResultContracts.OpenMultipleDocuments()) { adopt(it) }
    val many = several != null

    return remember(camera, library, files, libraryOfSeveral, severalFiles, many) {
        AttachmentPicker(
            camera = {
                try {
                    val file = File(File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER).apply { mkdirs() }, "photo-${UUID.randomUUID()}.jpg")
                    cameraPath = file.path
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file))
                } catch (_: ActivityNotFoundException) {
                    cameraPath = null
                    fails(noCamera)
                }
            },
            library = { (if (many) libraryOfSeveral else library).launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            files = { (if (many) severalFiles else files).launch(arrayOf("image/*", "application/pdf")) },
        )
    }
}
