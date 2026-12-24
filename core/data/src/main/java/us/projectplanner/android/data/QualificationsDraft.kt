package us.projectplanner.android.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.qualificationFilterAll
import us.projectplanner.android.rulebook.rankQualificationRecords
import us.projectplanner.android.rulebook.text

/** One qualification as the form shows it: what is stored with what the person pressed laid over it. */
data class QualificationDraftRow(
    val id: String,
    val name: String,
    /** `YYYY-MM-DD`, or null for no expiry date. */
    val expiryDayKey: String?,
    /** The stored certificate's link, unless it was taken off. */
    val certificateUrl: String?,
    /** A certificate picked and not saved yet. */
    val pending: UploadSource?,
)

/**
 * The qualifications form's unsaved presses (iOS `OperativeQualificationsEditorView`'s state). Only what was pressed is
 * kept, never a copy of the row, so the form always shows the newest stored row and a save sends nothing else
 * ([QualificationChanges]). Form plumbing: what is stored is the rulebook's ([QualificationsEditor]). As text it is the
 * presses alone: the picked files are the page's to keep.
 */
@Serializable
data class QualificationsDraft(
    private val added: List<QualificationRecord> = emptyList(),
    private val removed: Set<String> = emptySet(),
    private val expiry: Map<String, String?> = emptyMap(),
    private val removedCertificates: Set<String> = emptySet(),
    /** Certificates picked, by qualification id: uploaded after the rest of the save. */
    @Transient val pending: Map<String, UploadSource> = emptyMap(),
) {
    val hasChanges: Boolean get() = !changes.isEmpty || pending.isNotEmpty()

    val changes: QualificationChanges
        get() = QualificationChanges(added.map { StoredDocument(it.id, it.stored) }, removed, expiry, removedCertificates)

    /** The picker's plus and check: added, or taken out again. */
    fun toggle(record: QualificationRecord): QualificationsDraft =
        if (added.any { it.id == record.id }) remove(record.id) else copy(added = added + record)

    /** Takes [id] off with its expiry date, certificate and picked file, as iOS. One only just added is simply forgotten. */
    fun remove(id: String): QualificationsDraft {
        val justAdded = added.any { it.id == id }
        return copy(
            added = added.filterNot { it.id == id },
            removed = if (justAdded) removed else removed + id,
            expiry = expiry - id,
            removedCertificates = removedCertificates - id,
            pending = pending - id,
        )
    }

    /** Sets (or, with null, clears) [id]'s expiry day. Back at the [stored] day there is nothing to save. */
    fun setExpiry(id: String, day: String?, stored: String?): QualificationsDraft {
        val kept = if (id in removed) null else stored
        return copy(expiry = if (day == kept) expiry - id else expiry + (id to day))
    }

    fun attach(id: String, file: UploadSource): QualificationsDraft = copy(pending = pending + (id to file))

    /** "Remove Certificate": the picked file and, when [stored], the saved link. */
    fun removeCertificate(id: String, stored: Boolean): QualificationsDraft =
        copy(pending = pending - id, removedCertificates = if (stored) removedCertificates + id else removedCertificates)

    /** What is left once the list and dates are saved: the files still to upload. */
    fun saved(): QualificationsDraft = QualificationsDraft(pending = pending)

    fun uploaded(id: String): QualificationsDraft = copy(pending = pending - id)

    /** The form's rows, by name as iOS, over the stored [items]. */
    fun rows(items: List<MyQualification>): List<QualificationDraftRow> {
        val addedIds = added.map { it.id }.toSet()
        // One taken off and added again starts empty: its added row stands for it.
        val stored = items.filter { it.row.text("id").orEmpty().let { id -> id !in removed && id !in addedIds } }.map { item ->
            val id = item.row.text("id").orEmpty()
            QualificationDraftRow(
                id, item.row.text("name").orEmpty(),
                expiryDayKey = if (id in expiry) expiry[id] else item.expiryDayKey,
                certificateUrl = item.row.text("certificateUrl")?.takeIf { it.isNotBlank() && id !in removedCertificates },
                pending = pending[id],
            )
        }
        return (stored + added.map { QualificationDraftRow(it.id, it.record.text("name").orEmpty(), expiry[it.id], null, pending[it.id]) }).sortedBy { it.name }
    }
}

/**
 * The [rows] whose name the form's "Filter list" finds, still in their order (iOS `filteredSelectedQualifications`: by
 * name only). What matches is the library's own search, `rankQualificationRecords`. Null: no answer.
 */
suspend fun RulebookEngine.qualificationsFiltered(rows: List<QualificationDraftRow>, query: String): List<QualificationDraftRow>? {
    if (query.isBlank() || rows.isEmpty()) return rows
    val all = qualificationFilterAll() ?: return null
    val names = rows.map { JsonObject(mapOf("name" to JsonPrimitive(it.name))) }
    return rankQualificationRecords(query, names, all)?.sorted()?.mapNotNull(rows::getOrNull)
}
