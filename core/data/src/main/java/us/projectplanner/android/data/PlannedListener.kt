package us.projectplanner.android.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.util.Date
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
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
    /** The server's rules refused a single document's listener (PERMISSION_DENIED), so its rows are what it held before. */
    val refused: Boolean = false,
    /**
     * Some source had a server answer and its last snapshot is the phone's saved copy again: the signal went. Never a
     * source still waiting for its first answer or being retried, nor this phone's own unconfirmed write
     * ([pendingWrites]), which turns [fromCache] on as well.
     */
    val signalLost: Boolean = false,
    /**
     * What the security rules refused and a list may do without (`PlannedQuery.Where.skipRefused`): the ids, or the field
     * of a read that has none. Empty for every other read, so nothing signed or paid from is ever missing a person quietly
     * (the rulebook's own exceptions, both `bookingQueryPlan`'s, where refused is none: an operative's days from when they were
     * a manager, and a login from before in another company; and a person's own sheets and claims under their other ids).
     */
    val skipped: List<String> = emptyList(),
    /**
     * What each source of the plan has said so far, in the plan's order (one per document for [PlannedQuery.Documents]),
     * for a page that reads several people in one listener and must know whose answer is missing. The single-value reads
     * a refused group is split into ([PlannedSlots]) come after them. Empty from a listener that does not say; [source]
     * then reads the whole answer's flags.
     */
    val sources: List<SourceAnswer> = emptyList(),
    /**
     * Every source has said something since the listener started: its documents, if only this phone's copy of them, that
     * there are none, or that it failed. False: [documents] are the first sources' only, and more may come at any moment.
     */
    val everySourceSpoke: Boolean = true,
) {
    /** [sources] at [index], or what the whole answer says when the listener named no sources. */
    fun source(index: Int): SourceAnswer = sources.getOrNull(index) ?: when {
        failedSources > 0 -> SourceAnswer.Failed
        fromCache -> SourceAnswer.Waiting
        else -> SourceAnswer.Server
    }
}

/** Where one source of a [PlannedListener] stands. */
enum class SourceAnswer {
    /** No server answer yet (nothing, or only what the phone holds). */
    Waiting,
    Server,

    /** Failed. Asked again, except a single document read among others. */
    Failed,

    /** Refused (or a single document that is gone) where that is an answer: not asked again on a timer. */
    Refused,
}

/**
 * Runs a rulebook read plan as live Firestore listeners: one per plan entry (one per document for
 * [PlannedQuery.Documents]), merged by document id. The Android twin of iOS `FirebaseBackend.listenPlannedSources`
 * and web `subscribeOrgPlan`. Plumbing only: which reads run is the plan's answer.
 *
 * - [dateFromMs] adds `date >= that moment` to `bookings` and `managerSiteBookings`, as iOS `bookingReadSources` does.
 *   While Firestore is still building the index for it ("failed precondition"), that source listens without the bound.
 * - [PlannedQuery.Newest] orders newest first and stops at its limit, as web `notificationStore` and iOS
 *   `NotificationService` listen to the inbox. Without its index that source listens to the same rows unordered, as they do.
 * - A failed query source counts as answered (from cache, no rows) and is attached again after 2, 4, 8 … 60 seconds.
 *   A single job document that fails is not listed and not retried (an operative may not read it), as on iOS.
 * - A query marked `skipRefused` that the rules refuse is asked again one value at a time, and only the values refused on
 *   their own are left out ([PlannedRows.skipped]); any other error is a failed source as above ([PlannedSlots]).
 * - With no source at all, one empty server answer.
 * - Each time [reattachNow] emits (the ID token was refreshed with new claims, [AuthClaimsRefreshes], or the app came
 *   back to the foreground, [AppForegrounds]; [listenerReattachTriggers]), every source
 *   waiting to be attached again is attached at once, its wait starting again from 2 seconds: iOS
 *   `reloadOpenOrganizationData(claimsRefreshed: true)` → `PlannerStoreWiring.startOrgLiveListeners`
 *   (`ProjectPlannerRootView.swift` :90–112: a listener already attached is kept, one that failed is attached again,
 *   retries start afresh). A refused job document stays unlisted, as before.
 * - Each Retry and pull to refresh ([ReadRetries]) does the same, and asks for a refused or gone job document again too
 *   (iOS `ProjectStore.loadData()` reads every document of the plan again).
 */
interface PlannedListener {
    /**
     * Said on each Retry and pull to refresh ([ReadRetries.asked]), so a list or page whose rulebook question had no answer
     * can ask it again ([mapLatestAgain]). Null: nobody ever asks through this listener.
     */
    val retryAsks: Flow<Unit>? get() = null

    /** Live rows of a plan's queries under `organizations/{organizationId}`. */
    fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long? = null): Flow<PlannedRows>

    /**
     * [listen] for one query the security rules may refuse to some people whose page works without it: a refusal is an
     * answer with no rows, never counted as failed and never asked again. Any other error counts and is retried.
     */
    fun listenUnlessRefused(organizationId: String, query: PlannedQuery): Flow<PlannedRows> = listen(organizationId, listOf(query))

    /** Live top-level `users` of the organisation. */
    fun listenUsers(organizationId: String): Flow<PlannedRows>

    /**
     * The live `organizations/{organizationId}` document itself (none listed when it is missing or was never read). Once held it
     * stays through a refusal and the phone's own empty copy; only the server says that it is gone.
     */
    fun listenOrganization(organizationId: String): Flow<PlannedRows>

    /**
     * One document by its full path (a path the rulebook gives, such as `myWorksPicksPath`), live. No document is an
     * empty list once the server answered (`fromCache` false); errors retry and count as failed, as the organisation's.
     */
    fun listenDocument(path: String): Flow<PlannedRows>

    /**
     * [listenDocument] for one kept under a login the person had before (`payProfiles/{old id}`). The security rules hide
     * it once that login's users document is gone, whether or not anything is stored, so a refusal means "none here" (as on
     * web and the iPhone) and is not asked again on a timer, only on a re-attach ([FirestorePlannedListener]'s `reattachNow`).
     * Any other failure retries and counts as failed. Never for the person's current login: that refusal is a failed read.
     */
    fun listenOldLoginDocument(path: String): Flow<PlannedRows> = listenDocument(path)
}

/** [PlannedListener] on Firestore. */
class FirestorePlannedListener(
    private val db: FirebaseFirestore,
    /** Attach every failed source again now (see the class comment). */
    private val reattachNow: Flow<Any?> = emptyFlow(),
    /** Retry and pull to refresh: attach every failed source again now and say when each has answered. */
    private val retries: ReadRetries? = null,
) : PlannedListener {
    override val retryAsks: Flow<Unit>? get() = retries?.asked

    override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
        val base = db.collection("organizations").document(organizationId)
        return run(plannedSources(base::collection, queries, dateFromMs))
    }

    override fun listenUnlessRefused(organizationId: String, query: PlannedQuery): Flow<PlannedRows> {
        val base = db.collection("organizations").document(organizationId)
        return run(plannedSources(base::collection, listOf(query), null), refusalAnswers = true)
    }

    /**
     * The organisation's people: top-level `users` where `organizationId ==` the id (iOS `userDocuments(whereOrganizationIdEquals:)`).
     * iOS also lists members whose document stores the organisation as a reference or path; that roster merge comes with
     * the People screen.
     */
    override fun listenUsers(organizationId: String): Flow<PlannedRows> =
        run(listOf(usersSource(db, organizationId)))

    override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
        run(listOf(PlannedSource.Doc(db.collection("organizations").document(organizationId), retry = true, outlivesEmptyCopy = true)))

    override fun listenDocument(path: String): Flow<PlannedRows> =
        run(listOf(PlannedSource.Doc(db.document(path), retry = true)))

    override fun listenOldLoginDocument(path: String): Flow<PlannedRows> =
        run(listOf(PlannedSource.Doc(db.document(path), retry = true, refusedIsMissing = true)))

    /** [refusalAnswers]: see [listenUnlessRefused]. */
    private fun run(sources: List<PlannedSource>, refusalAnswers: Boolean = false): Flow<PlannedRows> = callbackFlow {
        if (sources.isEmpty()) {
            trySend(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
            awaitClose { }
            return@callbackFlow
        }

        val slots = PlannedSlots(sources, { (it as? PlannedSource.Q)?.parts.orEmpty() }, { (it as? PlannedSource.Q)?.skipAs })
        val state = slots.states
        val registrations = arrayOfNulls<ListenerRegistration>(slots.all.size)
        // The pending retry of each failed source (null when it is attached), so a re-attach now can replace it.
        val waits = arrayOfNulls<ScheduledFuture<*>>(slots.all.size)
        // The sources a Retry asked again and still waits for.
        val asks = AskedSources()
        // An old login's document the rules refused: answered, so no retry waits for it, but asked again on a re-attach.
        val refused = BooleanArray(slots.all.size)
        // Every callback, retry and the close run on this one background thread: the state has one owner, and turning a
        // large collection into JSON never blocks the screen.
        val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "planned-listener").apply { isDaemon = true } }
        // What Firestore delivers snapshots through. After the close it may still hand over work (see [dropAfterShutdown]).
        val events = dropAfterShutdown(worker)
        var closed = false

        fun emit() {
            trySend(state.rows())
        }

        // Attaches a slot from its first query. Set below, once both kinds of attach exist.
        lateinit var attachSource: (Int) -> Unit

        fun attach(index: Int, query: Query, fallback: Query?, attempt: Int) {
            waits[index]?.cancel(false)
            waits[index] = null
            registrations[index]?.remove()
            state.attached(index)
            registrations[index] = query.addSnapshotListener(events, MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    if (fallback != null && error.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                        attach(index, fallback, null, attempt)
                        return@addSnapshotListener
                    }
                    val denied = error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    if (denied) {
                        val instead = slots.refused(index)
                        if (instead != null) {
                            // Asked one by one now: nothing is sent until they answer. Left out: that is this source's answer.
                            if (instead.isEmpty()) emit() else instead.forEach(attachSource)
                            asks.answered(index)
                            return@addSnapshotListener
                        }
                    }
                    val retry = state.queryStopped(index, refused = denied, refusalAnswers)
                    emit()
                    asks.answered(index)
                    if (retry) waits[index] = worker.schedule({ if (!closed) attach(index, query, fallback, attempt + 1) }, retryDelayMs(attempt), TimeUnit.MILLISECONDS)
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                state.snapshot(
                    index,
                    snapshot.documents.map { StoredDocument(it.id, FirestoreJson.document(it.data)) },
                    fromCache = snapshot.metadata.isFromCache,
                    pendingWrites = snapshot.metadata.hasPendingWrites(),
                )
                emit()
                if (!snapshot.metadata.isFromCache) asks.answered(index)
            }
        }

        fun attachDocument(index: Int, source: PlannedSource.Doc, attempt: Int) {
            waits[index]?.cancel(false)
            waits[index] = null
            refused[index] = false
            registrations[index]?.remove()
            state.attached(index)
            registrations[index] = source.ref.addSnapshotListener(events, MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    if (source.refusedIsMissing && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        refused[index] = true
                        state.refused(index)
                        emit()
                    } else if (source.retry) {
                        // The organisation document: offline or refused for now; keep what we had and try again.
                        state.failed(index, denied = error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
                        emit()
                        waits[index] = worker.schedule({ if (!closed) attachDocument(index, source, attempt + 1) }, retryDelayMs(attempt), TimeUnit.MILLISECONDS)
                    } else {
                        // A job document: answered (refused or gone), simply not listed.
                        val denied = error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        state.refused(index, if (denied) SourceAnswer.Refused else SourceAnswer.Failed)
                        emit()
                    }
                    asks.answered(index)
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                state.snapshot(
                    index,
                    if (snapshot.exists()) listOf(StoredDocument(snapshot.id, FirestoreJson.document(snapshot.data))) else emptyList(),
                    fromCache = snapshot.metadata.isFromCache,
                    pendingWrites = snapshot.metadata.hasPendingWrites(),
                    // A job document (an operative's read plan) is a row of the jobs list: RULEBOOK §27's cache rule, as
                    // iOS `ProjectStore` merges the whole slice (`liveWorkSliceResult`). The organisation and settings
                    // documents are not lists: each snapshot replaces, as before.
                    liveMerge = !source.retry,
                    outlivesEmptyCopy = source.outlivesEmptyCopy,
                )
                emit()
                if (!snapshot.metadata.isFromCache) asks.answered(index)
            }
        }

        attachSource = { index ->
            when (val source = slots.all[index]) {
                is PlannedSource.Q -> attach(index, source.query, source.withoutDateBound, attempt = 0)
                is PlannedSource.Doc -> attachDocument(index, source, attempt = 0)
            }
        }

        worker.execute { if (!closed) sources.indices.forEach(attachSource) }
        // New claims on the ID token: the sources waiting for a retry are attached again now, from their first query.
        // A query source restarts from its bounded query (attempt 0), not the unbounded fallback it may have been retrying,
        // so while Firestore is still building that index a re-attach can cost one extra FAILED_PRECONDITION before the
        // fallback is attached again. What the rules refused and was left out is asked again too: the new claims may allow it.
        fun waitingToBeAsked(index: Int) = waits[index] != null || refused[index] || state.isSkipped(index)
        launch {
            reattachNow.collect {
                try {
                    worker.execute { if (!closed) slots.all.indices.filter(::waitingToBeAsked).forEach(attachSource) }
                } catch (_: RejectedExecutionException) {
                    // Closed meanwhile: nothing to attach.
                }
            }
        }
        // Retry: the same, and a job document that was refused or gone. One that failed and is being asked already is only
        // waited for.
        val open = ReadRetries.Reads {
            val done = CompletableDeferred<Unit>()
            try {
                worker.execute {
                    if (closed) {
                        done.complete(Unit)
                    } else {
                        val again = slots.all.indices.filter { waitingToBeAsked(it) || (slots.all[it] is PlannedSource.Doc && state.isStopped(it)) }
                        asks.ask((again + slots.all.indices.filter(state::isFailed)).toSet(), done)
                        again.forEach(attachSource)
                    }
                }
            } catch (_: RejectedExecutionException) {
                done.complete(Unit)
            }
            done
        }
        retries?.add(open)
        awaitClose {
            retries?.remove(open)
            worker.execute {
                closed = true
                asks.close()
                registrations.forEach { it?.remove() }
                worker.shutdownNow()
            }
        }
    }.buffer(Channel.CONFLATED) // Each emission is the whole merged list: only the newest matters, none is ever dropped silently.

    companion object {
        /**
         * [worker] for Firestore's snapshot callbacks, dropping what arrives once [worker] is shut down (known issue #130).
         * `ListenerRegistration.remove()` only mutes a listener: Firestore stops it later on its own queue, and until then
         * it still hands each event (a snapshot, the phone going online or offline) to this executor, to be skipped as
         * muted (SDK `AsyncEventListener.onEvent`). Rejecting it there made Firestore panic and crashed the app. A dropped
         * task is one a muted listener would have skipped, so nothing reaches the screen after the close.
         */
        internal fun dropAfterShutdown(worker: Executor): Executor = Executor { task ->
            try {
                worker.execute(task)
            } catch (_: RejectedExecutionException) {
                // Closed: Firestore's listener is muted, so this event would have been skipped anyway.
            }
        }

        /** iOS `plannedListenerRetryDelay`: 2, 4, 8, 16, 32, then 60 seconds. */
        fun retryDelayMs(attempt: Int): Long = minOf(60_000L, 1000L shl (attempt.coerceIn(0, 6) + 1))
    }
}

/**
 * One Firestore read of a plan: a query or a document. A query that needs an index carries the same query without its
 * date bound, or without its newest-first order and limit, for while the index is missing.
 */
internal sealed interface PlannedSource {
    /**
     * [parts]: the same read one value at a time, for when the rules refuse it whole; [skipAs]: what a refusal of this one
     * leaves out ([PlannedSlots]).
     */
    data class Q(val query: Query, val withoutDateBound: Query?, val parts: List<Q> = emptyList(), val skipAs: String? = null) : PlannedSource
    /** [refusedIsMissing]: see [PlannedListener.listenOldLoginDocument]; [outlivesEmptyCopy]: see [PlannedSourceStates.snapshot]. */
    data class Doc(
        val ref: com.google.firebase.firestore.DocumentReference, val retry: Boolean = false, val refusedIsMissing: Boolean = false, val outlivesEmptyCopy: Boolean = false,
    ) : PlannedSource
}

/** The organisation's people as [PlannedListener.listenUsers] reads them (and the data check counts them). */
internal fun usersSource(db: FirebaseFirestore, organizationId: String): PlannedSource.Q =
    PlannedSource.Q(db.collection("users").whereEqualTo("organizationId", organizationId), null)

/** The end of a range of document ids that start the same: U+F8FF, above every character used in an id (web `DOCUMENT_ID_PREFIX_END`, iOS `documentIdPrefixEnd`). */
private const val ID_RANGE_END = "\uF8FF"

/**
 * The Firestore reads of a rulebook plan, exactly as [FirestorePlannedListener] listens to them. The data check
 * ([FirestoreDataParityServer]) counts these same queries, so a count is always of the listener's own query.
 */
internal fun plannedSources(collection: (String) -> CollectionReference, queries: List<PlannedQuery>, dateFromMs: Long?): List<PlannedSource> {
    fun bounded(name: String, query: Query): PlannedSource.Q {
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
                val newest = plan.newest
                fun one(value: String) = bounded(plan.collection, base.whereEqualTo(plan.field, value)).copy(skipAs = value.takeIf { plan.skipRefused })
                when {
                    plan.op == "!=" -> listOf(PlannedSource.Q(base.whereNotEqualTo(plan.field, null), null, skipAs = plan.field.takeIf { plan.skipRefused }))
                    plan.values.isEmpty() -> emptyList()
                    plan.op == PlannedQuery.ID_STARTS_WITH -> plan.values.map { start ->
                        val named = base.whereGreaterThanOrEqualTo(FieldPath.documentId(), start).whereLessThan(FieldPath.documentId(), start + ID_RANGE_END)
                        PlannedSource.Q(named, null, skipAs = start.takeIf { plan.skipRefused })
                    }
                    newest != null -> {
                        val scoped = if (plan.op == "==") base.whereEqualTo(plan.field, plan.values[0]) else base.whereIn(plan.field, plan.values)
                        listOf(PlannedSource.Q(scoped.orderBy(newest.field, Query.Direction.DESCENDING).limit(newest.limit.toLong()), scoped))
                    }
                    plan.op == "==" || plan.skipRefused && plan.values.size == 1 -> listOf(one(plan.values[0]))
                    else -> listOf(bounded(plan.collection, base.whereIn(plan.field, plan.values)).copy(parts = if (plan.skipRefused) plan.values.map(::one) else emptyList()))
                }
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
