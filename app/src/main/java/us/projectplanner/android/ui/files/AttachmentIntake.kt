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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.pay.claims.LocationStrip
import us.projectplanner.android.ui.pay.claims.stripPhotoLocation
import java.io.File
import java.util.UUID

/*
 * Picking a file or photo for a deadline, a task or a variation (parity A42, A43, A52): the camera, the photo library and the phone's files,
 * each copied into the app's own folder, checked by the rulebook (`uploadAllowed`, `photoPrepareRefusal`) and, for a photo,
 * with where it was taken removed. Nothing is uploaded here.
 */

/** A picked file, checked and ready to upload: [source] is the app's own copy, [contentType] what the rulebook read from it. */
data class PickedFile(val source: UploadSource, val contentType: String) {
    val name: String get() = source.fileName
    val isImage: Boolean get() = contentType.startsWith("image/")
}

/** What picking a file came to. */
sealed interface PickResult {
    data class Ready(val file: PickedFile) : PickResult

    /** The rulebook's words, or that a photo's location could not be removed. The copy is gone. */
    data class Refused(val message: String) : PickResult

    /** "Couldn't load the rules — try again". The copy is kept, to try again with. */
    data object RulesUnavailable : PickResult
}

/** The checks of a picked file of one upload [kind]. */
class AttachmentIntake(
    private val uploads: AttachmentUploads,
    private val kind: String,
    /** [stripPhotoLocation] in the app; a fake in tests. */
    private val strip: (File, String) -> LocationStrip,
    /** What is said of a photo whose location can't be removed (`pay_claims_location_not_removed`). */
    private val locationRefused: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Why a file of this size and type is not even copied; null: go on. */
    suspend fun before(name: String, type: String?, sizeBytes: Long): PickResult? = when (val checked = uploads.checkBeforeCopy(kind, name, type, sizeBytes)) {
        null, is UploadCheckResult.Allowed -> null
        is UploadCheckResult.Refused -> PickResult.Refused(checked.message)
        UploadCheckResult.RulesUnavailable -> PickResult.RulesUnavailable
    }

    suspend fun take(source: UploadSource): PickResult = when (val checked = uploads.check(kind, source)) {
        is UploadCheckResult.Allowed ->
            if (withContext(io) { strip(source.file, checked.contentType) } != LocationStrip.Failed) PickResult.Ready(PickedFile(source, checked.contentType))
            else refused(source, locationRefused)
        is UploadCheckResult.Refused -> refused(source, checked.message)
        UploadCheckResult.RulesUnavailable -> PickResult.RulesUnavailable
    }

    private suspend fun refused(source: UploadSource, message: String): PickResult {
        drop(source)
        return PickResult.Refused(message)
    }

    /** Deletes the app's copy of a file no longer wanted. */
    suspend fun drop(source: UploadSource) {
        withContext(io) { source.file.delete() }
    }

    companion object {
        fun forApp(context: Context, uploads: AttachmentUploads, kind: String) =
            AttachmentIntake(uploads, kind, { file, type -> stripPhotoLocation(file, type) }, context.getString(R.string.pay_claims_location_not_removed))
    }
}

/** Opens the camera, the photo library or the phone's files. */
class AttachmentPicker(val camera: () -> Unit, val library: () -> Unit, val files: () -> Unit)

/** Picked copies wait here until they are uploaded or dropped; the ones a killed app left go after a day. */
private fun pickedFolder(context: Context) = File(context.cacheDir, "attachments").apply { mkdirs() }

/**
 * The three ways to pick a file. [before] is asked before a file is copied (its name, type and size; false: it was refused
 * and said so), [onPicked] has the app's copy, [onFailed] a file that could not be read, or a phone with no camera app.
 */
@Composable
fun rememberAttachmentPicker(
    before: suspend (String, String?, Long) -> Boolean,
    onPicked: (UploadSource) -> Unit,
    onFailed: (String) -> Unit,
    /** Not null: several can be picked at once. Told how many were, it answers how many are taken. */
    several: ((Int) -> Int)? = null,
    /** Files are being copied (true) and are done (false), once each per pick. */
    onCopying: (Boolean) -> Unit = {},
): AttachmentPicker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val asks by rememberUpdatedState(before)
    val gives by rememberUpdatedState(onPicked)
    val fails by rememberUpdatedState(onFailed)
    val room by rememberUpdatedState(several)
    val copying by rememberUpdatedState(onCopying)
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    val noCamera = stringResource(R.string.pay_claims_no_camera)
    val cameraName = stringResource(R.string.attach_camera_name)
    // Kept across the activity being made again while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            pickedFolder(context).listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        cameraPath = null
        if (shot != null) scope.launch {
            // Out of the viewer's folder, which is emptied by the hour, into this form's own.
            val file = withContext(Dispatchers.IO) {
                if (!taken || shot.length() <= 0) null.also { shot.delete() }
                else File(pickedFolder(context), shot.name).takeIf { shot.renameTo(it) || runCatching { shot.copyTo(it, overwrite = true); shot.delete() }.isSuccess }
            }
            if (file != null) gives(UploadSource(file, cameraName, null, photo = true)) else if (taken) fails(unreadable)
        }
    }
    suspend fun take(uri: Uri) {
        val picked = pickedFacts(context, uri) ?: return fails(unreadable)
        if (picked.size != null && !asks(picked.name, picked.type, picked.size)) return
        val copy = copyPicked(context, uri, { pickedFolder(context) }, "attachment", picked.name) ?: return fails(unreadable)
        gives(UploadSource(copy, picked.name.ifEmpty { copy.name }, picked.type, photo = picked.type?.startsWith("image/") == true))
    }
    fun adopt(uris: List<Uri>) {
        val taken = uris.take(room?.takeIf { uris.isNotEmpty() }?.invoke(uris.size) ?: 1)
        if (taken.isEmpty()) return
        copying(true)
        scope.launch {
            try {
                taken.forEach { take(it) }
            } finally {
                copying(false)
            }
        }
    }
    val library = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { adopt(listOfNotNull(it)) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { adopt(listOfNotNull(it)) }
    val libraryOfSeveral = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { adopt(it) }
    val severalFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { adopt(it) }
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
