package us.projectplanner.android.ui.qualifications

import kotlinx.serialization.Serializable
import us.projectplanner.android.data.QualificationsDraft
import us.projectplanner.android.ui.files.FilledFile

/** The unsaved presses and picked certificates as the page keeps them for when Android closes the app (known issue #810). */
@Serializable
internal data class FilledQualifications(val draft: QualificationsDraft, val files: Map<String, FilledFile>) {
    /** A certificate's copy is gone from the phone. */
    val someGone: Boolean get() = files.values.any { it.source() == null }

    /** As it was; a certificate whose copy is gone from the phone is left out. */
    fun back(): QualificationsDraft = files.entries.fold(draft) { all, (id, file) -> file.source()?.let { all.attach(id, it) } ?: all }

    companion object {
        fun of(draft: QualificationsDraft) = FilledQualifications(draft, draft.pending.mapValues { (_, source) -> FilledFile.of(source) })
    }
}
