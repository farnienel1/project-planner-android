package us.projectplanner.android.data

import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/**
 * [DataParityServer] on Firestore (iOS `DataParityMonitor.countPlan` / `serverCount` / `pendingWritesSettled`).
 *
 * Each count is a server `count()` aggregation (`AggregateSource.SERVER`, never the cache) of the very queries
 * [FirestorePlannedListener] listens with ([plannedSources], [usersSource]), so the security rules never refuse a count
 * the listener was allowed. A booking count whose date-bounded index is still building ("failed precondition") counts
 * the same query without the bound, as the listener then listens without it. A count that fails or takes longer than
 * [countLimitMs] is null (the rulebook skips the list as `serverCountUnavailable`). Read only (owner Q51).
 */
class FirestoreDataParityServer(
    private val db: FirebaseFirestore,
    private val countLimitMs: Long = 10_000,
) : DataParityServer {
    override suspend fun counts(query: ParityQuery): List<Long?> {
        val sources = when (query) {
            is ParityQuery.Users -> listOf(usersSource(db, query.organizationId))
            is ParityQuery.Plan -> {
                val base = db.collection("organizations").document(query.organizationId)
                plannedSources(base::collection, query.queries, query.dateFromMs)
            }
        }
        return sources.map { source ->
            when (source) {
                is PlannedSource.Q -> count(source.query, source.withoutDateBound)
                // Never asked (`documentReads` is skipped first); a document is not a count.
                is PlannedSource.Doc -> null
            }
        }
    }

    private suspend fun count(query: Query, withoutDateBound: Query?): Long? = try {
        withTimeoutOrNull(countLimitMs) { query.count().get(AggregateSource.SERVER).await().count }
    } catch (e: CancellationException) {
        throw e
    } catch (e: FirebaseFirestoreException) {
        if (withoutDateBound != null && e.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) count(withoutDateBound, null) else null
    } catch (e: Exception) {
        null
    }

    override suspend fun pendingWritesSettled(timeoutMs: Long): Boolean = try {
        withTimeoutOrNull(timeoutMs) { db.waitForPendingWrites().await(); true } ?: false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
