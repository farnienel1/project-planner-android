package us.projectplanner.android.data.write

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Documents with a write Firestore holds but the server has not confirmed (its bounded wait ran out), so a row can
 * show "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`) until it lands. The twin of iOS `SDKPendingWrites`
 * (Core/FirestoreWriteAck.swift). In memory only: after an app kill Firestore still sends the write, and the live
 * listener shows the document from its cache.
 *
 * Paths are compared without case, as iOS does.
 */
class PendingWrites {
    private val counts = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** The lower-cased paths still waiting for the server. */
    val paths: StateFlow<Map<String, Int>> = counts.asStateFlow()

    fun isPending(path: String): Boolean = (counts.value[key(path)] ?: 0) > 0

    /** A write to [path] is now held by Firestore. */
    fun mark(path: String) {
        counts.update { it + (key(path) to ((it[key(path)] ?: 0) + 1)) }
    }

    /** That write finished (confirmed or refused). */
    fun settle(path: String) {
        counts.update {
            val left = (it[key(path)] ?: 0) - 1
            if (left > 0) it + (key(path) to left) else it - key(path)
        }
    }

    private fun key(path: String) = path.trim().lowercase()
}
