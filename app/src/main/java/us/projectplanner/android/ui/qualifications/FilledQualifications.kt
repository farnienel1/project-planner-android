package us.projectplanner.android.ui.qualifications

import kotlinx.serialization.Serializable
import us.projectplanner.android.data.QualificationsDraft
import us.projectplanner.android.ui.files.FilledFile

/** The unsaved presses and picked certificates as the page keeps them for when Android closes the app (known issue #810). */
@Serializable
internal data class FilledQualifications(val draft: QualificationsDraft, val files: Map<String, FilledFile>) {
    /** What to say when a certificate's copy is gone from the phone; null: none is. */
    val gone: Gone? get() = files.values.filter { it.source() == null }.let { gone -> if (gone.isEmpty()) null else if (gone.all { it.isPhoto }) Gone.Photo else Gone.File }

    enum class Gone { Photo, File }

    /** Picked from Files, a photo is known by its type. */
    private val FilledFile.isPhoto: Boolean get() = photo || type?.startsWith("image/") == true

    /** As it was; a certificate whose copy is gone from the phone is left out. */
    fun back(): QualificationsDraft = files.entries.fold(draft) { all, (id, file) -> file.source()?.let { all.attach(id, it) } ?: all }

    companion object {
        fun of(draft: QualificationsDraft) = FilledQualifications(draft, draft.pending.mapValues { (_, source) -> FilledFile.of(source) })
    }
}
