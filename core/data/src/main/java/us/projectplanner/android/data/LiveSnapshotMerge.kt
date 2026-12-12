package us.projectplanner.android.data

import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.isLegacyPlaceholderDocumentIds

/**
 * RULEBOOK §27 "Cache snapshots": how a listener snapshot changes the list the app already holds. A server snapshot is
 * the whole collection and replaces the list (a row deleted elsewhere leaves this phone too, even when that empties it).
 * A cache snapshot never empties a list already held, and a shorter one only adds and updates rows. Known issue #85.
 *
 * §27 puts this merge in each app's own store code, not in the rulebook ("Each app feeds every event through its
 * **own** store and merge code"): web `mergeOrgCollectionSnapshot` / `retainLoadedRows`, iOS `LiveSnapshotMerge`
 * (`Project Planner/Core/OrgLiveListeners.swift`) and `DataParityListenerLedger.merge`. `canonical-manifest.json` exports
 * no snapshot-merge function (owner question Q137, built on the recommended answer (b); owner to confirm). This is a
 * line-for-line twin of iOS `LiveSnapshotMerge`; each branch names the Swift line it mirrors. Plumbing only: it decides
 * which rows the listener holds, never what a row means.
 *
 * Not mirrored: iOS records each refusal in `ReaderDiagnostics` (an NSLog line and the Settings diagnostic report,
 * OrgLiveListeners.swift:183-189). Android has no such report; the refusal itself is the same.
 */
internal object LiveSnapshotMerge {
    /**
     * The list to hold after a snapshot, or null when the snapshot must not change what is held. iOS
     * `LiveSnapshotMerge.apply` (OrgLiveListeners.swift:140-168). [id] is the identity the list is keyed by (Swift
     * `Identifiable.id`): the stored document id, case kept, for a listener's documents (as `DataParityListenerLedger.merge`).
     *
     * @param rowCount how many readable documents the snapshot held ([readableRowCount]); given only by a caller whose
     *   [incoming] is a reader's output. Null skips the reader check, as Swift's `rowCount: Int? = nil`.
     */
    fun <T> apply(
        existing: List<T>,
        incoming: List<T>,
        fromCache: Boolean,
        id: (T) -> String,
        rowCount: Int? = null,
    ): List<T>? {
        // :147-155: documents arrived, the reader made none into a record, and a list is held: keep it.
        if (rowCount != null && refusesUnreadSnapshot(rowCount = rowCount, parsedCount = incoming.size, existingCount = existing.size)) {
            return null
        }
        // :156: a server snapshot is the collection.
        if (!fromCache) return incoming
        // :157: a cache snapshot never empties a list already held.
        if (incoming.isEmpty() && existing.isNotEmpty()) return null
        // :158: a cache snapshot as long as the list, or longer, replaces it.
        if (incoming.size >= existing.size) return incoming
        // :159-167: a shorter cache snapshot only adds and updates: the held rows in their order (each the first held
        // copy of its id, replaced by the snapshot's copy when it has one), then the ids only the snapshot has.
        val byId = HashMap<String, T>()
        for (item in existing) byId.putIfAbsent(id(item), item)
        val order = ArrayList<String>()
        val seen = HashSet<String>()
        for (item in existing) if (seen.add(id(item))) order.add(id(item))
        for (item in incoming) {
            if (seen.add(id(item))) order.add(id(item))
            byId[id(item)] = item
        }
        return order.mapNotNull { byId[it] }
    }

    /**
     * True when [rowCount] documents arrived, the reader made none of them into a record ([parsedCount] 0), and a list
     * is already held ([existingCount] above 0): that list must stay. iOS `LiveSnapshotMerge.refusesUnreadSnapshot`
     * (OrgLiveListeners.swift:174-191; :181 and :190). A collection that is really empty has [rowCount] 0 and still
     * empties the list.
     */
    fun refusesUnreadSnapshot(rowCount: Int, parsedCount: Int, existingCount: Int): Boolean {
        if (rowCount <= 0 || parsedCount != 0) return false
        return existingCount > 0
    }

    /**
     * Documents a reader could make into a record: every document except the legacy `INITIAL-PLACEHOLDER` job document
     * the job readers drop. When the rulebook does not answer, every document counts (that is the failure this count
     * guards against). iOS `LiveSnapshotMerge.readableRowCount(ids:)` (OrgLiveListeners.swift:216-220), which asks the
     * rulebook's `workDocuments`; Android asks the rulebook's `isLegacyPlaceholderDocumentId` through the existing
     * wrapper [isLegacyPlaceholderDocumentIds] (the data check's `readerDroppedCount`). The two counts can differ only
     * by ids that differ in case alone (`workDocuments` keeps one of them); the only use of the count is "above 0"
     * ([refusesUnreadSnapshot]), where they always agree.
     */
    suspend fun readableRowCount(engine: RulebookEngine, ids: List<String>): Int {
        if (ids.isEmpty()) return 0
        val placeholders = engine.isLegacyPlaceholderDocumentIds(ids) ?: return ids.size
        return placeholders.count { !it }
    }
}
