package us.projectplanner.android.data

import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/**
 * [DataParityServer] on Firestore (iOS `DataParityMonitor.countPlan` / `serverCount` / `pendingWritesSettled`).
 *
 * Each count is a server `count()` aggregation (`AggregateSource.SERVER`, never the cache) of the very queries
 * [FirestorePlannedListener] listens with ([plannedSources], [usersSource]), so the security rules never refuse a count
 * the listener was allowed. A booking count whose date-bounded index is still building ("failed precondition") counts
 * the same query without the bound, as the listener then listens without it. What the rules refuse where the listener does
 * without it ([PlannedSource.Q.skipAs]) is no rows, as the website counts it. Any other count that fails or takes longer than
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
                is PlannedSource.Q -> count(source)
                // Never asked (`documentReads` is skipped first); a document is not a count.
                is PlannedSource.Doc -> null
            }
        }
    }

    private suspend fun count(source: PlannedSource.Q): Long? = try {
        withTimeoutOrNull(countLimitMs) { source.query.count().get(AggregateSource.SERVER).await().count }
    } catch (e: CancellationException) {
        throw e
    } catch (e: FirebaseFirestoreException) {
        when (e.code) {
            FirebaseFirestoreException.Code.FAILED_PRECONDITION -> source.withoutDateBound?.let { count(source.copy(query = it, withoutDateBound = null)) }
            // As [PlannedSlots]: refused whole, the same read one value at a time; one refused on its own is none.
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> when {
                source.parts.isNotEmpty() -> source.parts.fold(0L as Long?) { sum, part -> sum?.let { s -> count(part)?.let { s + it } } }
                source.skipAs != null -> 0L
                else -> null
            }
            else -> null
        }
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
