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
 */
internal class PlannedSourceStates(private val size: Int) {
    private val latest = arrayOfNulls<List<StoredDocument>>(size)
    private val cached = BooleanArray(size) { true }
    private val failed = BooleanArray(size)
    private val pending = BooleanArray(size)
    private val server = BooleanArray(size)

    /** A listener is (re)registered for [index]: it has not answered from the server since. */
    fun attached(index: Int) {
        server[index] = false
    }

    /** A snapshot of [index]: its rows and metadata. */
    fun snapshot(index: Int, documents: List<StoredDocument>, fromCache: Boolean, pendingWrites: Boolean) {
        failed[index] = false
        latest[index] = documents
        cached[index] = fromCache || pendingWrites
        pending[index] = pendingWrites
        server[index] = server[index] || !fromCache
    }

    /** [index] failed and will be attached again: keep its last rows. */
    fun failed(index: Int) {
        latest[index] = latest[index] ?: emptyList()
        cached[index] = true
        failed[index] = true
    }

    /** A single job document was refused or is gone: answered, simply not listed, never retried. */
    fun refused(index: Int) {
        latest[index] = emptyList()
        cached[index] = false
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
        )
    }
}
