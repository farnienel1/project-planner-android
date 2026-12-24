package us.projectplanner.android.data

import us.projectplanner.android.rulebook.StoredDocument

/**
 * What each source of one [FirestorePlannedListener] run holds, and the merged [PlannedRows] it gives. Plumbing only,
 * kept apart from Firestore so the flags the data check reads can be tested on the JVM. One owner thread: not synchronised.
 *
 * - A source that (re)attaches has had no server answer yet: the FAILED_PRECONDITION fallback and a retry after an error
 *   wait for their own server snapshot before [PlannedRows.serverAnswered] counts them again.
 * - A failed source counts as answered with the rows it last had, as iOS `DataParityListenerLedger.snapshot` does
 *   (`part.server || part.failed`): the comparison then uses what the screen shows. Known issue #74.
 * - Each source's snapshot is merged into what that source held by RULEBOOK §27's cache-snapshot rule
 *   ([LiveSnapshotMerge.apply], by stored document id, case kept): a server snapshot replaces; a cache snapshot never
 *   empties the source and a shorter one only adds and updates. Per source, as iOS `DataParityListenerLedger.record`
 *   merges each part (DataParityListenerLedger.swift:73, `merge` :135-143). A retry after an error keeps the rows the
 *   source held, so its first cache snapshot is merged into them too. Known issue #85.
 */
internal class PlannedSourceStates(private val size: Int) {
    private val latest = arrayOfNulls<List<StoredDocument>>(size)
    private val cached = BooleanArray(size) { true }
    private val failed = BooleanArray(size)
    private val pending = BooleanArray(size)
    private val server = BooleanArray(size)
    private val denied = BooleanArray(size)
    private val saved = BooleanArray(size)

    /** A listener is (re)registered for [index]: it has not answered from the server since. */
    fun attached(index: Int) {
        server[index] = false
    }

    /**
     * A snapshot of [index]: its rows and metadata. [fromCache] is the snapshot's own `isFromCache` (iOS passes
     * `snapshot.metadata.isFromCache`, OrgLiveListeners.swift:391). [liveMerge] false replaces the rows whatever the
     * source (a single document that is not a job: the organisation, a settings document; iOS does not merge those).
     */
    fun snapshot(index: Int, documents: List<StoredDocument>, fromCache: Boolean, pendingWrites: Boolean, liveMerge: Boolean = true) {
        failed[index] = false
        denied[index] = false
        val held = latest[index].orEmpty()
        latest[index] = if (liveMerge) LiveSnapshotMerge.apply(held, documents, fromCache, StoredDocument::id) ?: held else documents
        cached[index] = fromCache || pendingWrites
        pending[index] = pendingWrites
        saved[index] = fromCache
        server[index] = server[index] || !fromCache
    }

    /** [index] failed and will be attached again: keep its last rows. [denied]: the server's rules refused it. */
    fun failed(index: Int, denied: Boolean = false) {
        this.denied[index] = denied
        latest[index] = latest[index] ?: emptyList()
        cached[index] = true
        failed[index] = true
    }

    /**
     * The query [index] stopped with an error; true: attach it again later. [refused]: the security rules said no, which
     * is an answer with no rows where the page works without this source ([refusalAnswers],
     * [PlannedListener.listenUnlessRefused]).
     */
    fun queryStopped(index: Int, refused: Boolean, refusalAnswers: Boolean): Boolean {
        val answered = refused && refusalAnswers
        if (answered) refused(index) else failed(index)
        return !answered
    }

    /**
     * Refused, or a single job document (or one kept under an old login) that is refused or gone: answered, simply not
     * listed, never retried.
     */
    fun refused(index: Int) {
        failed[index] = false
        latest[index] = emptyList()
        pending[index] = false
        cached[index] = false
        saved[index] = false
        server[index] = true
    }

    fun rows(): PlannedRows {
        val seen = HashSet<String>()
        val merged = ArrayList<StoredDocument>()
        for (docs in latest) for (doc in docs.orEmpty()) if (seen.add(doc.id)) merged.add(doc)
        val complete = latest.all { it != null } && cached.none { it }
        val answered = (0 until size).all { latest[it] != null && (server[it] || failed[it]) }
        return PlannedRows(
            merged,
            fromCache = !complete,
            failedSources = failed.count { it },
            pendingWrites = pending.any { it },
            serverAnswered = answered,
            refused = denied.any { it },
            signalLost = (0 until size).any { server[it] && saved[it] && !failed[it] },
        )
    }
}
