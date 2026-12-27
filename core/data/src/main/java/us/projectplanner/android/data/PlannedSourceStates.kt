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
 * - A source that failed and holds nothing is still failed when it is attached again and the phone, with no signal, hands
 *   over its own empty copy: nobody has said that there is nothing.
 */
internal class PlannedSourceStates(private val size: Int) {
    private val latest = arrayOfNulls<List<StoredDocument>>(size)
    private val cached = BooleanArray(size) { true }
    private val failed = BooleanArray(size)
    private val pending = BooleanArray(size)
    private val server = BooleanArray(size)
    /** Not asked again on a timer, and why ([refused]); null: still listening. */
    private val stopped = arrayOfNulls<SourceAnswer>(size)
    private val denied = BooleanArray(size)
    private val saved = BooleanArray(size)
    private val skipped = arrayOfNulls<String>(size)

    /** A listener is (re)registered for [index]: it has not answered from the server since. */
    fun attached(index: Int) {
        server[index] = false
    }

    /**
     * A snapshot of [index]: its rows and metadata. [fromCache] is the snapshot's own `isFromCache` (iOS passes
     * `snapshot.metadata.isFromCache`, OrgLiveListeners.swift:391). [liveMerge] false replaces the rows whatever the
     * source (a single document that is not a job: the organisation, a settings document; iOS does not merge those).
     * [outlivesEmptyCopy], the organisation: what is held stays when the phone's own copy has nothing, as after a refusal and
     * a new try without a signal (web `organizationDocumentStore`), and a failure stays one. Nobody deletes a company on a phone;
     * any other document may have been deleted on this one, and goes at once.
     */
    fun snapshot(
        index: Int, documents: List<StoredDocument>, fromCache: Boolean, pendingWrites: Boolean, liveMerge: Boolean = true, outlivesEmptyCopy: Boolean = false,
    ) {
        val held = latest[index].orEmpty()
        val nothing = fromCache && documents.isEmpty()
        val noAnswer = failed[index] && nothing && (held.isEmpty() || outlivesEmptyCopy)
        failed[index] = noAnswer
        stopped[index] = null
        denied[index] = denied[index] && noAnswer
        skipped[index] = null
        latest[index] = when {
            outlivesEmptyCopy && nothing -> held
            liveMerge -> LiveSnapshotMerge.apply(held, documents, fromCache, StoredDocument::id) ?: held
            else -> documents
        }
        cached[index] = fromCache || pendingWrites
        pending[index] = pendingWrites
        saved[index] = fromCache
        server[index] = server[index] || !fromCache
    }

    /** [index] failed and will be attached again: keep its last rows. [denied]: the server's rules refused it. */
    fun failed(index: Int, denied: Boolean = false) {
        this.denied[index] = denied
        stopped[index] = null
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
     * listed, never retried. [answer] is what [PlannedRows.sources] says of it: [SourceAnswer.Failed] when it was not the
     * rules that stopped it.
     */
    fun refused(index: Int, answer: SourceAnswer = SourceAnswer.Refused) {
        failed[index] = false
        latest[index] = emptyList()
        pending[index] = false
        cached[index] = false
        saved[index] = false
        server[index] = true
        stopped[index] = answer
    }

    /** [index] is asked only from now on (one value of a refused read): nothing of it is known yet. */
    fun waiting(index: Int) {
        latest[index] = null
        cached[index] = true
        server[index] = false
        denied[index] = false
        stopped[index] = null
        saved[index] = false
    }

    /** The rules refused [index], a read that may be left out: answered with nothing, and [value] is named in the rows. */
    fun skipped(index: Int, value: String) {
        refused(index)
        skipped[index] = value
    }

    fun isSkipped(index: Int): Boolean = skipped[index] != null

    /** [index]'s last answer was an error and it is asked again. */
    fun isFailed(index: Int): Boolean = failed[index]

    /** [index] is not asked again on a timer ([refused]). */
    fun isStopped(index: Int): Boolean = stopped[index] != null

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
            sources = List(size) { i ->
                stopped[i] ?: when {
                    failed[i] -> SourceAnswer.Failed
                    server[i] && latest[i] != null -> SourceAnswer.Server
                    else -> SourceAnswer.Waiting
                }
            },
            refused = denied.any { it },
            signalLost = (0 until size).any { server[it] && saved[it] && !failed[it] },
            skipped = skipped.filterNotNull(),
            everySourceSpoke = latest.all { it != null },
        )
    }
}

/**
 * The [sources] of one [FirestorePlannedListener] run, with room behind them for the single-value reads a refused group is
 * split into ([us.projectplanner.android.rulebook.PlannedQuery.Where.skipRefused]; web `queryIdsSkippingRefused`, iOS
 * `FirebaseBackend.listTimesheetStates(organizationId:userIds:)`). The room stays answered and empty until it is needed.
 * [partsOf] gives a source's single-value reads (none: it is never split); [skipAs] the value a refused source is left
 * out as (null: a refusal is a failure like any other, retried).
 */
internal class PlannedSlots<S>(sources: List<S>, partsOf: (S) -> List<S>, private val skipAs: (S) -> String?) {
    /** How many are attached at the start. */
    val first: Int = sources.size
    private val parts = HashMap<Int, IntRange>()

    /** Every slot: the sources, then the parts. */
    val all: List<S> = buildList {
        addAll(sources)
        sources.forEachIndexed { i, source ->
            val own = partsOf(source)
            if (own.isNotEmpty()) { parts[i] = size until size + own.size; addAll(own) }
        }
    }
    val states = PlannedSourceStates(all.size).also { states -> (first until all.size).forEach(states::refused) }

    /**
     * The security rules refused slot [index] (never any other error). The slots to ask instead, one value each; empty
     * when it is left out; null when it may not be, so it is a failed source and is tried again.
     */
    fun refused(index: Int): List<Int>? {
        parts[index]?.let { range ->
            states.refused(index)
            range.forEach(states::waiting)
            return range.toList()
        }
        states.skipped(index, skipAs(all[index]) ?: return null)
        return emptyList()
    }
}
