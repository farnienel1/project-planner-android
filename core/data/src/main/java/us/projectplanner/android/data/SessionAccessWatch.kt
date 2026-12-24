package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.runningFold
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.FirestoreValues
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.navigationPages
import us.projectplanner.android.rulebook.taskViewerRole

/**
 * Follows what decides a signed-in person's access while the app is open, so a person who is deactivated, demoted or
 * promoted, or whose company is deleted or lapses, sees it at once and not after a restart. Known issue #93.
 *
 * It listens to the three documents the session was opened from: `users/{uid}`, the open company's
 * `organizations/{org}`, and `users/{uid}/orgMemberships/{org}` (in a company that is not the person's home one, being
 * deactivated or given another level is written only there). iOS: `UserStore.startCurrentUserListener`,
 * `FirebaseBackend.attachOrganizationDocumentListener` (`applyOrganizationDocumentBilling`) and
 * `applyDeviceSessionIfNeeded`, whose answers `ProjectPlannerRootView.authenticatedShell` reads again on each change.
 * Web: `authStore.watchCurrentUserDocument` and `app/dashboard/layout.tsx`.
 *
 * - Only the server's copies count. An answer from this phone's cache, a write the server has not confirmed, a lost
 *   signal or a refused read leaves the session as it is, and the last server copy is kept. Nothing is worked out until
 *   the server has answered for every one of these documents. A missing `users/{uid}` changes nothing (as web and iOS).
 * - The gate is worked out by [SessionRepository.reopen]: the same steps and the same rulebook answers as when the
 *   session opened, from the copies held here, for the company already open.
 * - The session is replaced only when the answer gives other access ([sameAccess]). Everything else in those documents
 *   (the heartbeat's `lastSeenAt`, push tokens, a changed phone number) leaves the open session, its pages and typed
 *   text alone.
 *
 * The listeners are the app's own ([PlannedListener.listenDocument]): a refused one is attached again when the ID token
 * was refreshed for newer claims ([AuthClaimsRefreshes]) and when the app comes back to the front.
 */
class SessionAccessWatch(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    /** For a document that is not followed here (another company the person now belongs to): its server copy. */
    private val reader: DocumentReader,
    /** [SessionRepository.reopen]. */
    private val reopen: suspend (user: SignedInUser, organizationId: String?, documents: DocumentReader) -> SessionGate,
) {
    /** The gate [open] gives, then a new one each time the server's documents give [user] other access. */
    fun gates(user: SignedInUser, open: suspend () -> SessionGate): Flow<SessionGate> = flow {
        var shown: SessionGate? = open()
        while (shown != null) {
            emit(shown)
            // The company followed can change with the gate, so each gate gets its own listeners.
            shown = nextAccess(user, shown)
        }
    }

    /** The company a gate is about; null for a person with none. */
    private class Followed(val organizationId: String?)

    /**
     * What to follow behind [gate], or null for a gate that waits for its own Try again: the rules or the account could
     * not be read, or the chosen company does not exist (iOS keeps that company; it never opens another by itself).
     */
    private fun followed(gate: SessionGate): Followed? = when (gate) {
        is SessionGate.Open -> Followed(gate.session.organizationId)
        is SessionGate.LegalTerms -> Followed(gate.session.organizationId)
        is SessionGate.Deactivated -> Followed(gate.organizationId.ifEmpty { null })
        is SessionGate.OrganizationDeleted -> Followed(gate.organizationId.ifEmpty { null })
        is SessionGate.SubscriptionLapsed -> Followed(gate.organizationId.ifEmpty { null })
        is SessionGate.OrganizationRefused -> Followed(gate.organizationId.ifEmpty { null })
        SessionGate.NoOrganization -> Followed(null)
        else -> null
    }

    /** Waits for the first gate that gives other access than [shown]. Null: [shown] is not followed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun nextAccess(user: SignedInUser, shown: SessionGate): SessionGate? {
        val organizationId = (followed(shown) ?: return null).organizationId
        val account = "users/${user.uid}"
        val paths = listOfNotNull(
            account,
            organizationId?.let { "organizations/$it" },
            organizationId?.let { "$account/orgMemberships/$it" },
        )
        return combine(paths.map(::serverCopies)) { it.toList() }
            .mapLatest { copies ->
                val answered = copies.filterNotNull()
                if (answered.size < paths.size) return@mapLatest null
                val held = paths.zip(answered).toMap()
                if (held[account] is DocumentRead.Found) judge(user, shown, organizationId, HeldDocuments(held, reader)) else null
            }
            .filterNotNull()
            .first()
    }

    /** The server's latest copy of [path]; null until it has answered. */
    private fun serverCopies(path: String): Flow<DocumentRead?> = listener.listenDocument(path)
        .runningFold<PlannedRows, DocumentRead?>(null) { held, rows ->
            if (rows.fromCache || rows.pendingWrites || rows.failedSources > 0) held
            else rows.documents.firstOrNull()?.let { DocumentRead.Found(it.data.mapValues { (_, value) -> FirestoreValues.convert(value) }, fromCache = false) }
                ?: DocumentRead.Missing
        }
        .distinctUntilChanged()

    /**
     * The gate to show instead of [shown], or null to leave it. Without a rulebook answer the session stays while it is
     * asked again ([RETRY_MILLIS]); then "Couldn't load the rules — try again" shows, as when a session opens.
     */
    private suspend fun judge(user: SignedInUser, shown: SessionGate, organizationId: String?, documents: DocumentReader): SessionGate? {
        var retries = 0
        while (true) {
            val now = reopen(user, organizationId, documents)
            val answered = now != SessionGate.RulesUnavailable && now != SessionGate.Unreadable
            when (if (answered) sameAccess(shown, now) else null) {
                true -> return null
                false -> return now
                null -> Unit
            }
            val wait = RETRY_MILLIS.getOrNull(retries++)
                // Another company's document that still can't be read is no answer: nothing changes.
                ?: return if (now == SessionGate.Unreadable) null else SessionGate.RulesUnavailable
            delay(wait)
        }
    }

    /**
     * Whether [now] is the access [shown] already gives: the same gate with the same words, or a session of the same
     * company in which the rulebook gives the person the same role, toggles and pages. Null when it had no answer.
     */
    private suspend fun sameAccess(shown: SessionGate, now: SessionGate): Boolean? {
        val before = shown.openSession()
        val after = now.openSession()
        if (before == null || after == null) return shown == now
        if (shown::class != now::class || before.organizationId != after.organizationId || before.permissionLevel != after.permissionLevel) return false
        if (shown is SessionGate.LegalTerms && now is SessionGate.LegalTerms && shown.isSuperAdmin != now.isSuperAdmin) return false
        if (before.userDocument == after.userDocument) return true
        return (access(before.userDocument) ?: return null) == (access(after.userDocument) ?: return null)
    }

    /** The rulebook's answers every page's own check is made from, for one copy of the person. */
    private data class Access(val role: JsonElement, val permissions: JsonElement, val pages: List<String>)

    private suspend fun access(user: JsonObject): Access? = Access(
        role = engine.taskViewerRole(user) ?: return null,
        permissions = engine.effectivePermissions(user) ?: return null,
        pages = engine.navigationPages(user) ?: return null,
    )

    private fun SessionGate.openSession(): Session? = when (this) {
        is SessionGate.Open -> session
        is SessionGate.LegalTerms -> session
        else -> null
    }

    /** The server copies held here; any other document is read from the server, never from this phone's cache. */
    private class HeldDocuments(private val held: Map<String, DocumentRead>, private val server: DocumentReader) : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = serverOnly(path)
        override suspend fun serverOnly(path: String): DocumentRead = held[path] ?: server.serverOnly(path)
    }

    companion object {
        /** The waits before asking again, as the live listeners' first retries (`FirestorePlannedListener.retryDelayMs`). */
        internal val RETRY_MILLIS = listOf(2_000L, 4_000L, 8_000L)
    }
}
