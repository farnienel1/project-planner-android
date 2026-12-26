package us.projectplanner.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payProfilePath

/** Which stored pay profile answers for one person ([payProfileAnswer]). */
internal sealed interface PayProfileAnswer {
    /** Only this phone's copy so far: a cache miss is never "no pay profile". */
    data object Waiting : PayProfileAnswer

    /** One that comes first could not be read (refused under their current login, or no connection): their pay is not known. */
    data object Unread : PayProfileAnswer

    /** The first that is stored; null: none is. */
    data class Answered(val document: StoredDocument?) : PayProfileAnswer
}

/**
 * One person's pay profile documents, live: [paths] is their current login's, then each login they had before. A refusal
 * under an old login means none is stored there ([PlannedListener.listenOldLoginDocument]); under the current one it is
 * a failed read.
 */
internal fun PlannedListener.listenPayProfiles(paths: List<String>): Flow<List<PlannedRows>> =
    combine(paths.mapIndexed { i, path -> if (i == 0) listenDocument(path) else listenOldLoginDocument(path) }) { it.toList() }

/** [reads] ([listenPayProfiles]) in order. An older profile never stands in for one that comes first and was not read. */
internal fun payProfileAnswer(reads: List<PlannedRows>): PayProfileAnswer {
    for (read in reads) {
        if (read.failedSources > 0) return PayProfileAnswer.Unread
        if (read.fromCache) return PayProfileAnswer.Waiting
        read.documents.firstOrNull()?.let { return PayProfileAnswer.Answered(it) }
    }
    return PayProfileAnswer.Answered(null)
}

/** One person's pay profile as their page and My Profile show it ([payProfileRead]). */
internal sealed interface PayProfileRead {
    /** Not asked for: their pay is on their account, or it is not the viewer's to see. */
    data object NotRead : PayProfileRead
    data object Loading : PayProfileRead
    data object RulesUnavailable : PayProfileRead

    /**
     * The server refused it or could not be reached; [offline]: it had not answered when the wait ran out; [refused]: of
     * somebody whose own company is another one, the security rules refused this company's profile of them.
     */
    data class NotLoaded(val offline: Boolean, val refused: Boolean = false) : PayProfileRead

    /** [profile] the parsed pay profile, null when the server has none: the stored document then shows. */
    data class Read(val profile: JsonObject?) : PayProfileRead
}

/**
 * `payProfiles/{id}`, else of a `formerUserIds` id (iOS `payEditorRecord`; [ids] in that order), live ([listenPayProfiles]: a
 * refusal under an old login means none is stored there). In order, the first document found, the phone's copy of it included.
 * An id with no document that failed, or that the server has not answered for within [waitMs], is [PayProfileRead.NotLoaded]:
 * an older profile never stands in for it (as [payProfileAnswer]). The listener stays open, so the pay shows once the server
 * answers.
 *
 * [visitor]: their own company is another one. Refused under their current login is then that this viewer may not see their
 * pay here, a copy the phone still holds included, and not a read that failed (1.189.0).
 */
internal fun payProfileRead(
    engine: RulebookEngine, listener: PlannedListener, organizationId: String, ids: List<String>, visitor: Boolean, waitMs: Long,
): Flow<PayProfileRead> = flow {
    val paths = ids.map { id -> engine.payProfilePath(organizationId, id) ?: run { emit(PayProfileRead.RulesUnavailable); return@flow } }
    if (paths.isEmpty()) { emit(PayProfileRead.Read(null)); return@flow }
    emit(PayProfileRead.Loading)
    val reads = listener.listenPayProfiles(paths).let { if (visitor) it.refusedUntilAnswered() else it }
    val waited = flow { emit(false); delay(waitMs); emit(true) }
    combine(reads, waited) { answers, over -> answers to over }.collect { (answers, over) ->
        for ((index, rows) in answers.withIndex()) {
            if (visitor && index == 0 && rows.refused) { emit(PayProfileRead.NotLoaded(offline = false, refused = true)); return@collect }
            val doc = rows.documents.firstOrNull()
            if (doc != null) {
                emit(engine.parsePayProfileDocument(ids[index], doc.data)?.let { PayProfileRead.Read(it) } ?: PayProfileRead.RulesUnavailable)
                return@collect
            }
            // A failure is asked first: the listener reports it as "from the phone's copy" too.
            if (rows.failedSources > 0) { emit(PayProfileRead.NotLoaded(offline = false)); return@collect }
            if (rows.fromCache) { emit(if (over) PayProfileRead.NotLoaded(offline = true) else PayProfileRead.Loading); return@collect }
        }
        emit(PayProfileRead.Read(null))
    }
}

/**
 * The read under the current login (the first), once refused, stays refused until the server has answered it. Each time it is
 * tried again the phone first hands over the copy it still holds, which would show the old pay until the server says no again.
 */
private fun Flow<List<PlannedRows>>.refusedUntilAnswered(): Flow<List<PlannedRows>> = flow {
    var refused = false
    collect { reads ->
        val own = reads.first()
        refused = own.refused || (refused && !(own.serverAnswered && own.failedSources == 0))
        emit(if (refused) listOf(own.copy(refused = true)) + reads.drop(1) else reads)
    }
}
