package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import us.projectplanner.android.rulebook.StoredDocument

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
