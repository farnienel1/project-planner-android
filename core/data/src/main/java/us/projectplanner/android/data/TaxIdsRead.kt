package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.sensitiveProfileDocPath

/**
 * What reading a person's VAT and UTR document (`sensitiveProfileDocPath`) has said so far. A save writes that document
 * whole, so numbers that could not be read must never be shown as blank: typing one of them would erase the other, and
 * [TaxIdsSave] then removes the last copy too (review of #718).
 */
internal sealed interface TaxIdsRead {
    /** The rulebook gave no path. */
    data object RulesUnavailable : TaxIdsRead

    /**
     * Not known: the read [failed], or only this phone answered and it holds no copy (the page opened offline the first
     * time). The pages show no fields, as web's My Profile (`taxIdsState` "failed"); the read goes on, and a server
     * answer opens them.
     */
    data class NotRead(val failed: Boolean) : TaxIdsRead

    /** The document, a copy on this phone included; null when the server says there is none (nothing saved yet). */
    data class Read(val document: JsonObject?) : TaxIdsRead {
        /** The numbers never reach a log. */
        override fun toString(): String = "Read(document=${if (document == null) "none" else "***"})"
    }
}

/** [personId]'s VAT and UTR document, live, for My Profile and Edit user. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun taxIdsRead(engine: RulebookEngine, listener: PlannedListener, personId: String): Flow<TaxIdsRead> =
    flow { emit(engine.sensitiveProfileDocPath(personId)) }
        .flatMapLatest { path -> if (path == null) flowOf(TaxIdsRead.RulesUnavailable) else listener.listenDocument(path).map { readOf(it) } }
        .distinctUntilChanged()

/**
 * [rows] as [TaxIdsRead]. "None" counts once the server has said it while this listener was attached
 * ([PlannedRows.serverAnswered]), so losing the signal afterwards does not close the fields again.
 */
private fun readOf(rows: PlannedRows): TaxIdsRead {
    val document = rows.documents.firstOrNull()?.data
    return when {
        rows.failedSources > 0 -> TaxIdsRead.NotRead(failed = true)
        document == null && !rows.serverAnswered -> TaxIdsRead.NotRead(failed = false)
        else -> TaxIdsRead.Read(document)
    }
}
