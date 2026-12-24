package us.projectplanner.android.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.taskAttachmentFields
import us.projectplanner.android.rulebook.taskProofFields

/** A document on a task: its download link and its name (null: none was stored). */
@Serializable
data class TaskDocument(val url: String, val name: String?)

/**
 * What the New / Edit task form leaves attached to the task, its new files already up ([AttachmentUploads]): the stored
 * photos and document still on it, the new ones, and the site audit. The rulebook lays them out (`taskAttachmentFields`).
 */
@Serializable
data class TaskAttachments(
    val imageUrls: List<String> = emptyList(),
    val document: TaskDocument? = null,
    val siteAudit: DeadlineAudit? = null,
    val newImages: List<String> = emptyList(),
    val newDocument: TaskDocument? = null,
)

/** Proof of work added on the complete step, already up: the download links of the photos and the documents. */
data class TaskProof(val images: List<String> = emptyList(), val documents: List<String> = emptyList())

/** The draft's attachment fields for `taskFields`: none when the form left them as they are stored. Null: no rulebook answer. */
internal suspend fun RulebookEngine.attachedFields(draft: TaskDraft): Map<String, JsonElement>? {
    val a = draft.attachments ?: return emptyMap()
    return taskAttachmentFields(
        a.imageUrls, a.document?.let { it.url to it.name }, a.siteAudit?.let { it.id to it.title }, a.newImages, a.newDocument?.let { it.url to it.name.orEmpty() },
    )
}

/** The complete step's fields: the ticks, the notes, and the new proof after what [row] has. Null: no rulebook answer. */
internal suspend fun RulebookEngine.proofFields(row: JsonObject, ticks: List<String>, notes: String, proof: TaskProof): Map<String, JsonElement>? =
    taskProofFields(row, proof.images, proof.documents, notes, ticks)
