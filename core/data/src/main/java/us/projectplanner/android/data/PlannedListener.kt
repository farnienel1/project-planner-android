package us.projectplanner.android.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Every document a plan's listeners hold now, merged by document id, first source first. */
data class PlannedRows(
    val documents: List<StoredDocument>,
    /** True until every source has answered from the server (the list may then only grow). */
    val fromCache: Boolean,
    /** Sources that failed and are being retried. The screen shows its offline "Last updated" state. */
    val failedSources: Int,
    /** The last snapshot of some source carried this phone's writes the server has not confirmed yet (the data check's `pendingWrites`). */
    val pendingWrites: Boolean = false,
    /**
     * Every source has had a server answer since it attached, or failed (its last rows are what the app shows). False:
     * the data check's `awaitingServerSnapshot`. Unlike [fromCache], a later snapshot with this phone's own unconfirmed
     * write does not turn it back off (that is [pendingWrites]). iOS: `DataParityListenerLedger.Snapshot.serverSnapshot`.
     */
    val serverAnswered: Boolean = !fromCache,
)

/**
 * Runs a rulebook read plan as live Firestore listeners: one per plan entry (one per document for
 * [PlannedQuery.Documents]), merged by document id. The Android twin of iOS `FirebaseBackend.listenPlannedSources`
 * and web `subscribeOrgPlan`. Plumbing only: which reads run is the plan's answer.
 *
 * - [dateFromMs] adds `date >= that moment` to `bookings` and `managerSiteBookings`, as iOS `bookingReadSources` does.
 *   While Firestore is still building the index for it ("failed precondition"), that source listens without the bound.
 * - A failed query source counts as answered (from cache, no rows) and is attached again after 2, 4, 8 … 60 seconds.
 *   A single job document that fails is not listed and not retried (an operative may not read it), as on iOS.
 * - With no source at all, one empty server answer.
 */
interface PlannedListener {
    /** Live rows of a plan's queries under `organizations/{organizationId}`. */
    fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long? = null): Flow<PlannedRows>

    /** Live top-level `users` of the organisation. */
    fun listenUsers(organizationId: String): Flow<PlannedRows>

    /** The live `organizations/{organizationId}` document itself (none listed when it is missing or refused). */
    fun listenOrganization(organizationId: String): Flow<PlannedRows>

    /**
     * One document by its full path (a path the rulebook gives, such as `myWorksPicksPath`), live. No document is an
     * empty list once the server answered (`fromCache` false); errors retry and count as failed, as the organisation's.
     */
    fun listenDocument(path: String): Flow<PlannedRows>
}

/** [PlannedListener] on Firestore. */
class FirestorePlannedListener(private val db: FirebaseFirestore) : PlannedListener {

    override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
        val base = db.collection("organizations").document(organizationId)
        return run(plannedSources(base::collection, queries, dateFromMs))
    }

    /**
     * The organisation's people: top-level `users` where `organizationId ==` the id (iOS `userDocuments(whereOrganizationIdEquals:)`).
     * iOS also lists members whose document stores the organisation as a reference or path; that roster merge comes with
     * the People screen.
     */
    override fun listenUsers(organizationId: String): Flow<PlannedRows> =
        run(listOf(usersSource(db, organizationId)))

    override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
        run(listOf(PlannedSource.Doc(db.collection("organizations").document(organizationId), retry = true)))

    override fun listenDocument(path: String): Flow<PlannedRows> =
        run(listOf(PlannedSource.Doc(db.document(path), retry = true)))

    private fun run(sources: List<PlannedSource>): Flow<PlannedRows> = callbackFlow {
        if (sources.isEmpty()) {
            trySend(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
            awaitClose { }
            return@callbackFlow
        }

        val latest = arrayOfNulls<List<StoredDocument>>(sources.size)
        val cached = BooleanArray(sources.size) { true }
        val failed = BooleanArray(sources.size)
        // For the data check: a source's last snapshot had this phone's unconfirmed writes; it has had a server answer.
        val pending = BooleanArray(sources.size)
        val server = BooleanArray(sources.size)
        val registrations = arrayOfNulls<ListenerRegistration>(sources.size)
        // Every callback, retry and the close run on this one background thread: the arrays have one owner, and turning a
        // large collection into JSON never blocks the screen.
        val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "planned-listener").apply { isDaemon = true } }
        var closed = false

        fun emit() {
            val seen = HashSet<String>()
            val merged = ArrayList<StoredDocument>()
            for (docs in latest) for (doc in docs.orEmpty()) if (seen.add(doc.id)) merged.add(doc)
            val complete = latest.all { it != null } && cached.none { it }
            val answered = latest.indices.all { latest[it] != null && (server[it] || failed[it]) }
            trySend(PlannedRows(
                merged,
                fromCache = !complete,
                failedSources = failed.count { it },
                pendingWrites = pending.any { it },
                serverAnswered = answered,
            ))
        }

        fun attach(index: Int, query: Query, fallback: Query?, attempt: Int) {
            registrations[index]?.remove()
            registrations[index] = query.addSnapshotListener(worker, MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    if (fallback != null && error.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                        attach(index, fallback, null, attempt)
                        return@addSnapshotListener
                    }
                    latest[index] = latest[index] ?: emptyList()
                    cached[index] = true
                    failed[index] = true
                    emit()
                    worker.schedule({ if (!closed) attach(index, query, null, attempt + 1) }, retryDelayMs(attempt), TimeUnit.MILLISECONDS)
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                failed[index] = false
                latest[index] = snapshot.documents.map { StoredDocument(it.id, FirestoreJson.document(it.data)) }
                cached[index] = snapshot.metadata.isFromCache || snapshot.metadata.hasPendingWrites()
                pending[index] = snapshot.metadata.hasPendingWrites()
                server[index] = server[index] || !snapshot.metadata.isFromCache
                emit()
            }
        }

        fun attachDocument(index: Int, source: PlannedSource.Doc, attempt: Int) {
            registrations[index]?.remove()
            registrations[index] = source.ref.addSnapshotListener(worker, MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    latest[index] = latest[index] ?: emptyList()
                    if (source.retry) {
                        // The organisation document: offline or refused for now; keep what we had and try again.
                        cached[index] = true
                        failed[index] = true
                        emit()
                        worker.schedule({ if (!closed) attachDocument(index, source, attempt + 1) }, retryDelayMs(attempt), TimeUnit.MILLISECONDS)
                    } else {
                        // A job document: answered (refused or gone), simply not listed.
                        latest[index] = emptyList()
                        cached[index] = false
                        server[index] = true
                        emit()
                    }
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                failed[index] = false
                latest[index] = if (snapshot.exists()) listOf(StoredDocument(snapshot.id, FirestoreJson.document(snapshot.data))) else emptyList()
                cached[index] = snapshot.metadata.isFromCache || snapshot.metadata.hasPendingWrites()
                pending[index] = snapshot.metadata.hasPendingWrites()
                server[index] = server[index] || !snapshot.metadata.isFromCache
                emit()
            }
        }

        worker.execute { if (!closed) sources.forEachIndexed { index, source ->
            when (source) {
                is PlannedSource.Q -> attach(index, source.query, source.withoutDateBound, attempt = 0)
                is PlannedSource.Doc -> attachDocument(index, source, attempt = 0)
            }
        } }
        awaitClose {
            worker.execute {
                closed = true
                registrations.forEach { it?.remove() }
                worker.shutdownNow()
            }
        }
    }.buffer(Channel.CONFLATED) // Each emission is the whole merged list: only the newest matters, none is ever dropped silently.

    companion object {
        /** iOS `plannedListenerRetryDelay`: 2, 4, 8, 16, 32, then 60 seconds. */
        fun retryDelayMs(attempt: Int): Long = minOf(60_000L, 1000L shl (attempt.coerceIn(0, 6) + 1))
    }
}

/** One Firestore read of a plan: a query (with the same query without its date bound, while the index builds) or a document. */
internal sealed interface PlannedSource {
    data class Q(val query: Query, val withoutDateBound: Query?) : PlannedSource
    data class Doc(val ref: com.google.firebase.firestore.DocumentReference, val retry: Boolean = false) : PlannedSource
}

/** The organisation's people as [PlannedListener.listenUsers] reads them (and the data check counts them). */
internal fun usersSource(db: FirebaseFirestore, organizationId: String): PlannedSource.Q =
    PlannedSource.Q(db.collection("users").whereEqualTo("organizationId", organizationId), null)

/**
 * The Firestore reads of a rulebook plan, exactly as [FirestorePlannedListener] listens to them. The data check
 * ([FirestoreDataParityServer]) counts these same queries, so a count is always of the listener's own query.
 */
internal fun plannedSources(collection: (String) -> CollectionReference, queries: List<PlannedQuery>, dateFromMs: Long?): List<PlannedSource> {
    fun bounded(name: String, query: Query): PlannedSource {
        val dated = name == "bookings" || name == "managerSiteBookings"
        if (!dated || dateFromMs == null) return PlannedSource.Q(query, null)
        return PlannedSource.Q(query.whereGreaterThanOrEqualTo("date", Timestamp(Date(dateFromMs))), query)
    }
    return queries.flatMap { plan ->
        val base = collection(plan.collection)
        when (plan) {
            is PlannedQuery.All -> listOf(bounded(plan.collection, base))
            is PlannedQuery.Documents -> plan.ids.filter { it.isNotEmpty() && !it.contains('/') }.map { PlannedSource.Doc(base.document(it)) }
            is PlannedQuery.Where -> {
                if (plan.values.isEmpty()) emptyList()
                else listOf(bounded(
                    plan.collection,
                    if (plan.op == "==") base.whereEqualTo(plan.field, plan.values[0]) else base.whereIn(plan.field, plan.values),
                ))
            }
            is PlannedQuery.AnyOf -> {
                // iOS `ownLeaveQuery`: a part with no values is left out (Firestore refuses an empty `in`).
                val filters = plan.parts.filter { it.second.isNotEmpty() }.map { (field, values) -> Filter.inArray(field, values) }
                when (filters.size) {
                    0 -> emptyList()
                    1 -> listOf(PlannedSource.Q(base.where(filters[0]), null))
                    else -> listOf(PlannedSource.Q(base.where(Filter.or(*filters.toTypedArray())), null))
                }
            }
        }
    }
}
