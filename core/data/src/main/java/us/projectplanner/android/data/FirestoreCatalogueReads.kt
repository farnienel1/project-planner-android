package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeoutException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [CatalogueServerReads] on Firestore: one `get(Source.SERVER)` of the organisation's whole `materialCatalogue` (iOS
 * `writeMaterialCatalogue`: `collection.getDocuments(source: .server)`). A server query answers whole or fails, so a
 * partial list is never returned; an answer marked as from the cache is refused too. [limit] bounds the wait (iOS has
 * none; a catalogue of 5,000 items is read in a few seconds on a working connection).
 */
class FirestoreCatalogueReads(
    private val db: FirebaseFirestore,
    private val limit: Duration = 60.seconds,
) : CatalogueServerReads {
    override suspend fun readAll(organizationId: String): CatalogueRead = try {
        val snapshot = withTimeoutOrNull(limit) {
            db.collection("organizations").document(organizationId).collection("materialCatalogue").get(Source.SERVER).await()
        }
        when {
            snapshot == null -> CatalogueRead.Failed(TimeoutException("took longer than $limit"))
            snapshot.metadata.isFromCache -> CatalogueRead.FromCache
            else -> CatalogueRead.Found(snapshot.documents.map { it.id to it.data.orEmpty() })
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CatalogueRead.Failed(e)
    }
}
