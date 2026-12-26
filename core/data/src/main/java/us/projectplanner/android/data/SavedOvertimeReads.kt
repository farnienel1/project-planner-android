package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.rulebook.StoredDocument
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** One person's saved overtime reports as the server has them now, asked right before another one is made ([OvertimeActions.generateReport]). */
fun interface SavedOvertimeReads {
    /** Null: the server did not answer, or refused. */
    suspend fun reports(organizationId: String, userId: String): List<StoredDocument>?

    companion object {
        /** Nobody to ask: no report is made. */
        val None = SavedOvertimeReads { _, _ -> null }
    }
}

/** [SavedOvertimeReads] on Firestore: the query the page listens to (`overtimeReports` where `userId ==`), from the server only. Read only. */
class FirestoreSavedOvertimeReads(
    private val db: FirebaseFirestore,
    private val limit: Duration = REPORT_READS_WAIT_MS.milliseconds,
) : SavedOvertimeReads {
    override suspend fun reports(organizationId: String, userId: String): List<StoredDocument>? = try {
        withTimeoutOrNull(limit) {
            db.collection("organizations/$organizationId/overtimeReports").whereEqualTo("userId", userId).get(Source.SERVER).await()
        }?.documents?.map { StoredDocument(it.id, FirestoreJson.document(it.data.orEmpty())) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
