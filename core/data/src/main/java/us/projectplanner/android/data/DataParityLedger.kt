package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import us.projectplanner.android.rulebook.PlannedQuery

/** The query a live listener runs, so the data check counts exactly that query on the server. */
sealed interface ParityQuery {
    /** A rulebook plan under `organizations/{organizationId}` ([PlannedListener.listen]), with its booking date bound. */
    data class Plan(val organizationId: String, val queries: List<PlannedQuery>, val dateFromMs: Long?) : ParityQuery

    /** The organisation's top-level `users` ([PlannedListener.listenUsers]). */
    data class Users(val organizationId: String) : ParityQuery

    /** The plan reads single documents (an operative's jobs): not counted (`documentReads`). */
    val readsDocuments: Boolean get() = this is Plan && queries.any { it is PlannedQuery.Documents }
}

/** What one live listener holds now. iOS: `DataParityListenerLedger.Snapshot`. */
data class HeldList(
    val query: ParityQuery,
    /** The document ids the listener received, as stored (case kept), once each, before any reader. */
    val ids: List<String>,
    /**
     * The ids its rulebook reader kept from those [ids] (projects and small works: the list the screens show, as iOS
     * passes the store's list); null when the reader's answer was not noted for these ids.
     */
    val readerKeptIds: List<String>?,
    /** The last snapshot of some part had this phone's writes the server has not confirmed yet. */
    val pendingWrites: Boolean,
    /** Every part has had a server answer (or failed) since the listener attached. */
    val serverAnswered: Boolean,
)

/**
 * What each live listener of the session received, for the data check ([DataParityMonitor]), and the way to reload one.
 * The twin of iOS `DataParityListenerLedger` plus the stores' re-attach (`DataParityMonitor.heal`). App plumbing only:
 * nothing here decides a rule, and nothing is written anywhere.
 *
 * A list is wrapped once with [track] under its collection name (the `collection` of its `DATA_PARITY_CHECKS` row). While
 * it is collected, the ledger holds its rows; when its last collector goes, it is forgotten (the data check then says
 * `notListening`, as iOS for a list this device does not listen to). Two listeners of the same list may be live at
 * once (two screens): the newest is the one checked. [reload] removes every live listener of a list and attaches it
 * again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataParityLedger {
    private val lock = Any()
    private var nextGeneration = 0L
    /** Live listeners per list, oldest first. */
    private val live = HashMap<String, LinkedHashMap<Long, HeldList>>()
    private val reloads = HashMap<String, MutableStateFlow<Int>>()

    private fun reloadsOf(key: String): MutableStateFlow<Int> = synchronized(lock) { reloads.getOrPut(key) { MutableStateFlow(0) } }

    /**
     * [open]'s rows, recorded under [key] while collected, with [query] as what the server count must match. A [reload]
     * of [key] stops [open]'s listener and starts a fresh one.
     */
    fun track(key: String, query: ParityQuery, open: () -> Flow<PlannedRows>): Flow<PlannedRows> =
        reloadsOf(key).flatMapLatest {
            flow {
                val generation = begin(key, query)
                try {
                    emitAll(open().onEach { record(key, generation, it) })
                } finally {
                    end(key, generation)
                }
            }
        }

    /** Stops and re-attaches every live listener of [key] (iOS self-heal). Nothing happens when none is live. */
    fun reload(key: String) {
        reloadsOf(key).update { it + 1 }
    }

    /**
     * The reader kept [keptIds] of the listener rows [rawIds] (projects and small works). Noted on each live listener of
     * [key] that holds exactly those rows; a newer snapshot clears it until its own rows are read.
     */
    fun noteReader(key: String, rawIds: List<String>, keptIds: List<String>) {
        val raw = rawIds.toSet()
        synchronized(lock) {
            live[key]?.entries?.forEach { entry ->
                if (entry.value.ids.toSet() == raw) entry.setValue(entry.value.copy(readerKeptIds = keptIds))
            }
        }
    }

    /** The newest live listener of [key]; null when none is live. */
    fun snapshot(key: String): HeldList? = synchronized(lock) { live[key]?.values?.lastOrNull() }

    private fun begin(key: String, query: ParityQuery): Long = synchronized(lock) {
        val generation = ++nextGeneration
        live.getOrPut(key) { LinkedHashMap() }[generation] =
            HeldList(query, ids = emptyList(), readerKeptIds = null, pendingWrites = false, serverAnswered = false)
        generation
    }

    private fun record(key: String, generation: Long, rows: PlannedRows): Unit = synchronized(lock) {
        val entries = live[key] ?: return@synchronized
        val held = entries[generation] ?: return@synchronized
        val ids = rows.documents.map { it.id }.distinct()
        entries[generation] = held.copy(
            ids = ids,
            readerKeptIds = held.readerKeptIds.takeIf { held.ids.toSet() == ids.toSet() },
            pendingWrites = rows.pendingWrites,
            serverAnswered = rows.serverAnswered,
        )
    }

    private fun end(key: String, generation: Long): Unit = synchronized(lock) {
        val entries = live[key] ?: return@synchronized
        entries.remove(generation)
        if (entries.isEmpty()) live.remove(key)
    }
}
