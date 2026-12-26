package us.projectplanner.android.ui.files

import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult
import java.io.File

/** What a photo picked in these tests holds beside its picture: the place it was taken. Never to be found in an upload. */
internal const val PLACE = "GPS 51.5007 -0.1246"

internal fun photoWithPlace(name: String, type: String? = null) =
    UploadSource(File.createTempFile("picked", ".bin").apply { deleteOnExit(); writeText("$PLACE $name") }, name, type, photo = true)

/** The phone's redraw: a new file as long as the picked one and with nothing of it. [unreadable]: the phone cannot draw it. */
internal class FakeRedraw(var unreadable: (File) -> Boolean = { false }) : LogoRedraw {
    /** The type each was asked to be drawn as. */
    val asked = mutableListOf<String?>()
    private val made = mutableMapOf<File, File>()

    /** What [picked] became. */
    fun of(picked: UploadSource): File = made.getValue(picked.file)

    /** Whether the phone still has [picked], as it was picked or drawn again. */
    fun left(picked: UploadSource) = picked.file.exists() || made[picked.file]?.exists() == true

    override suspend fun redraw(source: File, sourceType: String?, maxBytes: Long): LogoRedrawResult {
        asked += sourceType
        if (unreadable(source)) return LogoRedrawResult.Failed
        val out = File.createTempFile("drawn", ".bin").apply { deleteOnExit(); writeText("R".repeat(source.length().toInt())) }
        made[source] = out
        return LogoRedrawResult.Ready(UploadSource(out, "logo.jpg", sourceType, photo = true))
    }
}

/** [PickChecks] that say what [check] says of the file as picked and as it goes up: a photo is redrawn, with a cap of [maxBytes]. */
internal fun pickChecks(maxBytes: Long = 10_485_760, check: suspend (UploadSource) -> UploadCheckResult) = object : PickChecks {
    override suspend fun photo(picked: UploadSource): LogoPhotoCheck? = when (val checked = check(picked)) {
        is UploadCheckResult.Allowed -> LogoPhotoCheck.Ready(checked.contentType, maxBytes).takeIf { checked.contentType.startsWith("image/") }
        is UploadCheckResult.Refused -> LogoPhotoCheck.Refused(checked.message)
        UploadCheckResult.RulesUnavailable -> LogoPhotoCheck.RulesUnavailable
    }
    override suspend fun tooLarge(): String? = "Too large."
    override suspend fun asUploaded(source: UploadSource) = check(source)
}
