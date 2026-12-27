package us.projectplanner.android.data

import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.healthSafetyPageFullMessage

/** What came of reading a signature's picture that is a document of its own. */
sealed interface SignaturePictureRead {
    /** The picture (base64 PNG); null: the document is not there or holds none, so they signed without a picture. */
    data class Read(val base64: String?) : SignaturePictureRead

    /** It could not be read, so nothing may be shown or printed as if they had none. */
    data object NotLoaded : SignaturePictureRead
}

/**
 * Reads the pictures `healthSafetySignaturePicture` says are elsewhere (RULEBOOK §1, 1.198.0), always in the open company:
 * [organizationId] is the session's, and the rulebook's path is under it.
 */
class SignaturePictures(private val reader: DocumentReader, private val organizationId: String) {
    suspend fun read(path: String): SignaturePictureRead {
        // The rulebook's paths are one document of one collection; anything else is not read.
        val (collection, id) = path.split('/').takeIf { parts -> parts.size == 2 && parts.none { it.isBlank() } } ?: return SignaturePictureRead.NotLoaded
        if (organizationId.isBlank()) return SignaturePictureRead.NotLoaded
        return when (val read = reader.serverThenCache(siteDocumentPath(organizationId, collection, id))) {
            is DocumentRead.Found -> SignaturePictureRead.Read((read.data[PICTURE_FIELD] as? String)?.ifBlank { null })
            DocumentRead.Missing -> SignaturePictureRead.Read(null)
            is DocumentRead.Failed -> SignaturePictureRead.NotLoaded
        }
    }

    private companion object {
        const val PICTURE_FIELD = "signatureImageBase64"
    }
}

/**
 * `HEALTH_SAFETY_PAGE_FULL_MESSAGE` when a save of a job's Health & Safety document was refused because it would be over
 * Firestore's limit (RULEBOOK §1): it is shown alone, never Firestore's words. The code alone does not say it, as a field
 * Firestore cannot store has the same one, so its own words ([serverWords]) have to name the bytes. Null for any other refusal.
 */
internal suspend fun healthSafetyPageFull(engine: RulebookEngine, code: String?, serverWords: String?): String? =
    if (code == "invalid-argument" && serverWords != null && BYTES.containsMatchIn(serverWords)) engine.healthSafetyPageFullMessage() else null

private val BYTES = Regex("\\bbytes\\b")
