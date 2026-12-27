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
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreValues
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.navigationPages
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userDocumentKeys
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin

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
 * - A person taken off the company is refused its document (web `firestore.rules`, `organizations/{orgId}` `allow get`:
 *   the home company, a `members` entry or the creator), so the copy held here still lists them. Once the server has
 *   refused it and says there is no membership either, that entry is left out of the copy before the rulebook is asked.
 * - Without a rulebook answer the open session stays and it is asked again, as iOS keeps its last answer.
 * - The gate is worked out by [SessionRepository.reopen]: the same steps and the same rulebook answers as when the
 *   session opened, from the copies held here, for the company already open.
 * - The session is replaced only when the answer gives other access ([sameAccess]). Everything else in those documents
 *   (the heartbeat's `lastSeenAt`, push tokens) leaves the open session, its pages and typed text alone.
 * - A corrected name, a new photo or phone number gives no other access: the open session takes it over in place
 *   ([takeOwnDetails]), so what the person signs or sends next carries it, as on the iPhone, whose pages read
 *   `userStore.currentUser`. Known issue #1164. So does the company's new name.
 * - A company moved to another country has another time zone, and every day and time on every page is worked out in it: the
 *   session is replaced, as the iPhone changes its zone with each copy of the company (`OrganizationRulebookContext`).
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
                val held = buildMap<String, DocumentRead> {
                    paths.zip(copies) { path, copy -> copy.read?.let { put(path, it) } }
                    if (organizationId != null) {
                        val (_, company, membership) = copies
                        // A page that says they are not in it stays until they tap Try again: an older copy tells nothing more.
                        if (company.refused && membership.read == DocumentRead.Missing && shown !is SessionGate.OrganizationRefused) company.last?.let { put(paths[1], notListing(user.uid, it)) }
                    }
                }
                if (held.size == paths.size && held[account] is DocumentRead.Found) judge(user, shown, organizationId, HeldDocuments(held, reader)) else null
            }
            .filterNotNull()
            .first()
    }

    /**
     * What the server last said of one document: its latest copy ([read], null until it answered). [refused]: its rules
     * have since refused the document, and [last] is the copy the person had until then.
     */
    private data class Copy(val read: DocumentRead? = null, val refused: Boolean = false, val last: DocumentRead.Found? = null)

    private fun serverCopies(path: String): Flow<Copy> = listener.listenDocument(path)
        .runningFold(Copy()) { held, rows ->
            val found = rows.documents.firstOrNull()
                ?.let { DocumentRead.Found(it.data.mapValues { (_, value) -> FirestoreValues.convert(value) }, fromCache = false) }
            when {
                rows.refused -> held.copy(refused = true, last = held.read as? DocumentRead.Found ?: held.last ?: found)
                rows.fromCache || rows.pendingWrites || rows.failedSources > 0 -> held
                else -> Copy(found ?: DocumentRead.Missing)
            }
        }
        .distinctUntilChanged()

    /** [company] without what the refusal says is no longer so: [uid] in its `members`, or as its creator. */
    private fun notListing(uid: String, company: DocumentRead.Found) = company.copy(
        data = company.data
            .filterNot { (key, value) -> key == "creatorUserId" && (value as? String)?.trim() == uid }
            .mapValues { (key, value) -> if (key == "members" && value is Map<*, *>) value.filterKeys { it != uid } else value },
    )

    /**
     * The gate to show instead of [shown], or null to leave it. While the rulebook gives no answer, or another company's
     * document can't be read, [shown] stays and it is asked again after the live listeners' waits (2, 4, 8 … 60 seconds).
     */
    private suspend fun judge(user: SignedInUser, shown: SessionGate, organizationId: String?, documents: DocumentReader): SessionGate? {
        var retries = 0
        while (true) {
            val now = reopen(user, organizationId, documents)
            val answered = now != SessionGate.RulesUnavailable && now !is SessionGate.Unreadable
            when (if (answered) sameAccess(shown, now) else null) {
                true -> return null.also { takeOwnDetails(shown.openSession(), now.openSession()) }
                false -> return now
                null -> delay(FirestorePlannedListener.retryDelayMs(retries++))
            }
        }
    }

    /**
     * How the company is named, and how the person is named, pictured and reached, as [now] has it, put into the [open]
     * session. Which fields of the person those are is the rulebook's (`USER_DOCUMENT_KEYS`); without its answer the session keeps what it has, until the next change.
     */
    private suspend fun takeOwnDetails(open: Session?, now: Session?) {
        if (open == null || now == null) return
        open.organizationName = now.organizationName
        if (open.user == now.user && open.userDocument == now.userDocument) return
        open.takeOwnDetails(now, engine.userDocumentKeys() ?: return)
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
        if (before.timeZone != after.timeZone) return false
        if (shown is SessionGate.LegalTerms && now is SessionGate.LegalTerms && shown.isSuperAdmin != now.isSuperAdmin) return false
        if (before.userDocument == after.userDocument && before.organizationCreatorUserId == after.organizationCreatorUserId) return true
        return (engine.access(before) ?: return null) == (engine.access(after) ?: return null)
    }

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
}

/** The rulebook's answers every page's own check is made from, for one copy of the person. */
private data class Access(val role: JsonElement, val permissions: JsonObject, val pages: List<String>)

/** The pages are asked as the menu asks them: the company's creator has them all, with no mark of their own (1.188.0, point 73). */
private suspend fun RulebookEngine.access(session: Session): Access? {
    val user = session.userDocument
    val superAdmin = isOrganizationSuperAdmin(
        viewerId = session.uid,
        viewerIsSuperAdmin = session.user.flag("isSuperAdmin") == true,
        viewerOrganizationId = session.user.text("organizationId"),
        organizationId = session.organizationId,
        creatorUserId = session.organizationCreatorUserId,
    ) ?: return null
    return Access(
        role = taskViewerRole(user) ?: return null,
        permissions = effectivePermissions(user) ?: return null,
        pages = navigationPages(withOrganizationSuperAdmin(user, superAdmin)) ?: return null,
    )
}

/**
 * Whether [after] gives the person less than [before], from the same rulebook answers [SessionAccessWatch] compares:
 * another level or role, a toggle that was on and is not now, or a page that is gone. Null without an answer. Only for
 * whether the tab and pages they had open come back; what each page shows is that page's own question to the rulebook.
 */
suspend fun RulebookEngine.accessTakenAway(before: Session, after: Session): Boolean? {
    if (before.uid != after.uid || before.organizationId != after.organizationId || before.permissionLevel != after.permissionLevel) return true
    val had = access(before) ?: return null
    val has = access(after) ?: return null
    val on = JsonPrimitive(true)
    return had.role != has.role || !has.pages.containsAll(had.pages) || had.permissions.any { (toggle, value) -> value == on && has.permissions[toggle] != on }
}
