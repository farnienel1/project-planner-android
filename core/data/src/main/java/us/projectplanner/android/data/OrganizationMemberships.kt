package us.projectplanner.android.data

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.coalesceOrganizationName
import us.projectplanner.android.rulebook.displayOrganizationName
import us.projectplanner.android.rulebook.hasAccess
import us.projectplanner.android.rulebook.isHomeOrganization
import us.projectplanner.android.rulebook.organizationIdFromValue
import us.projectplanner.android.rulebook.organizationIdsMatch
import us.projectplanner.android.rulebook.parseOrganizationName
import us.projectplanner.android.rulebook.sessionMembershipIds

/** One company on the Switch organisation list (iOS `OrgMembershipSummary`). */
data class MembershipRow(
    val id: String,
    val name: String,
    /** The stored role there as read (`members.{uid}`, "admin" for the creator, the membership's `role`, else "member"). */
    val role: String,
    /** `hasAccess(billing)` for this company (iOS `subscriptionHasAccess`). */
    val subscriptionHasAccess: Boolean,
    /**
     * `isHomeOrganization(users/{uid}, id)`: the person's rights here are their users document's, so Android can open
     * it. Null when the users document couldn't be read. False for another company: the person's rights there are
     * built from their membership in Swift (iOS `loadDeviceSessionProfile`), with no rulebook function yet, so Android
     * doesn't open it (web proposal; [SessionGate.OrganizationNotOnAndroid]).
     */
    val opensOnAndroid: Boolean?,
    /** The organisation open now (`organizationIdsMatch` with it): iOS's "Active" row. */
    val isOpen: Boolean = false,
)

/** The person's companies, or no rulebook answer. */
sealed interface MembershipList {
    data class Ready(val rows: List<MembershipRow>) : MembershipList
    data object RulesUnavailable : MembershipList
}

/** Where the ids of a person's companies come from (iOS `fetchOrganizationsForCurrentUser().map(\.id)`). */
fun interface MembershipIdSource {
    /** Null when the rulebook had no answer. */
    suspend fun membershipIds(session: Session): List<String>?
}

/**
 * The companies a person belongs to, read as iOS `fetchOrganizationsForCurrentUser` reads them: the `members` query,
 * the creator query and the person's `orgMemberships`, joined by the rulebook's `sessionMembershipIds` with the
 * remembered, document and open companies (a failed or short scan never drops a company the phone knows). Names are
 * `parseOrganizationName` / `displayOrganizationName`, access is `hasAccess`. Nothing is written.
 */
class OrganizationMemberships(
    private val engine: RulebookEngine,
    private val reader: DocumentReader,
    private val queries: MembershipQueries,
    /** The organisation this phone remembers (`SessionStore.rememberedOrganizationId`). */
    private val rememberedOrganizationId: suspend () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) : MembershipIdSource {
    private class NoAnswer : Exception()

    private fun <T> T?.orNoAnswer(): T = this ?: throw NoAnswer()

    /** The last list read (iOS `listedOrganizationMemberships`), so a short scan keeps what was known. */
    @Volatile private var listed: Pair<String, List<MembershipRow>>? = null

    override suspend fun membershipIds(session: Session): List<String>? =
        (load(session.uid, session.organizationId, session.organizationName) as? MembershipList.Ready)?.rows?.map { it.id }

    /**
     * iOS `knownOrganizationMembershipsBeforeScan`: the companies this phone already knows (the last list, the remembered
     * and document companies, the open one), with no server read beyond the users document, to paint first.
     */
    suspend fun known(uid: String, openOrganizationId: String?, openOrganizationName: String?): MembershipList = try {
        val previous = previous(uid)
        val user = userDocument(uid)
        val ids = engine.sessionMembershipIds(
            discoveredIds = emptyList(),
            previousIds = previous.map { it.id },
            rememberedOrganizationId = rememberedOrganizationId(),
            documentOrganizationId = user?.let { documentOrganizationId(it) },
            explicitOrganizationId = openOrganizationId,
            discoveryIncomplete = true,
        ) ?: previous.map { it.id }
        val rows = ids.map { id -> previous.matching(id) ?: unknownRow(id, user, openOrganizationId, openOrganizationName) }
        MembershipList.Ready(rows.map { it.copy(isOpen = engine.organizationIdsMatch(it.id, openOrganizationId).orNoAnswer()) })
    } catch (_: NoAnswer) {
        MembershipList.RulesUnavailable
    }

    /** iOS `fetchOrganizationsForCurrentUser`: the full read, the open company first, then by name. */
    suspend fun load(uid: String, openOrganizationId: String?, openOrganizationName: String?): MembershipList = try {
        val previous = previous(uid)
        val user = userDocument(uid)
        // id → (organisation document, role). A membership alone gives no document (iOS `([:], role)`).
        val found = linkedMapOf<String, Pair<Map<String, Any?>, String>>()
        var incomplete = false
        when (val read = queries.listedIn(uid)) {
            is QueryRead.Found -> for ((id, data) in read.documents) {
                // iOS `listedMemberRole`: the `members` entry, trimmed; a blank entry is not a listing.
                val role = ((data["members"] as? Map<*, *>)?.get(uid) as? String)?.trim()?.ifEmpty { null } ?: continue
                found[id] = data to role
            }
            is QueryRead.Failed -> incomplete = true
        }
        when (val read = queries.createdBy(uid)) {
            is QueryRead.Found -> for ((id, data) in read.documents) if (id !in found) found[id] = data to "admin"
            is QueryRead.Failed -> incomplete = true
        }
        when (val read = queries.memberships(uid)) {
            is QueryRead.Found -> for ((id, data) in read.documents) {
                val role = (data["role"] as? String)?.trim()?.ifEmpty { null } ?: "member"
                if (id !in found) found[id] = emptyMap<String, Any?>() to role
            }
            is QueryRead.Failed -> incomplete = true
        }
        val ids = engine.sessionMembershipIds(
            discoveredIds = found.keys.toList(),
            previousIds = previous.map { it.id },
            rememberedOrganizationId = rememberedOrganizationId(),
            documentOrganizationId = user?.let { documentOrganizationId(it) },
            explicitOrganizationId = openOrganizationId,
            discoveryIncomplete = incomplete,
        )
        if (ids == null) {
            MembershipList.RulesUnavailable
        } else {
            val rows = ids.map { id ->
                val match = found.entries.firstOrNull { engine.organizationIdsMatch(it.key, id).orNoAnswer() }
                when {
                    match != null -> discoveredRow(match.key, match.value.first, match.value.second, user)
                    else -> previous.matching(id) ?: unknownRow(id, user, openOrganizationId, openOrganizationName)
                }
            }
            // As iOS: the open company first, then by name (display order only).
            val marked = rows.map { it.copy(isOpen = engine.organizationIdsMatch(it.id, openOrganizationId).orNoAnswer()) }
            val sorted = marked.sortedWith(compareBy<MembershipRow>({ !it.isOpen }, { it.name.lowercase() }))
            listed = uid to sorted
            MembershipList.Ready(sorted)
        }
    } catch (_: NoAnswer) {
        MembershipList.RulesUnavailable
    }

    /** `organizationIdsMatch(a, b)`; false without an answer. */
    suspend fun sameOrganization(a: String?, b: String?): Boolean = engine.organizationIdsMatch(a, b) == true

    private fun previous(uid: String): List<MembershipRow> = listed?.takeIf { it.first == uid }?.second.orEmpty()

    private suspend fun List<MembershipRow>.matching(id: String): MembershipRow? =
        firstOrNull { engine.organizationIdsMatch(it.id, id).orNoAnswer() }

    private suspend fun userDocument(uid: String): JsonObject? = when (val read = reader.serverThenCache("users/$uid")) {
        is DocumentRead.Found -> FirestoreJson.document(read.data)
        DocumentRead.Missing -> JsonObject(emptyMap())
        is DocumentRead.Failed -> null
    }

    private suspend fun documentOrganizationId(user: JsonObject): String? =
        engine.organizationIdFromValue(user["organizationId"] ?: JsonNull).orNoAnswer().ifEmpty { null }

    private suspend fun opensOnAndroid(user: JsonObject?, id: String): Boolean? =
        user?.let { engine.isHomeOrganization(it, id).orNoAnswer() }

    /** iOS `OrganizationTrialPolicy.membershipSummary` (without its Swift-only trial flags: web proposal P13). */
    private suspend fun discoveredRow(id: String, data: Map<String, Any?>, role: String, user: JsonObject?): MembershipRow {
        val parsed = engine.parseOrganizationName(FirestoreJson.document(data)).orNoAnswer()
        return MembershipRow(
            id = id,
            name = engine.displayOrganizationName(parsed).orNoAnswer(),
            role = role,
            subscriptionHasAccess = engine.hasAccess(FirestoreJson.organizationMap(data["billing"]), clock()).orNoAnswer(),
            opensOnAndroid = opensOnAndroid(user, id),
        )
    }

    /** A company known only by its id (iOS: the name the phone knows, else "Organisation"; role "member"; open). */
    private suspend fun unknownRow(id: String, user: JsonObject?, openId: String?, openName: String?): MembershipRow {
        val known = if (engine.organizationIdsMatch(id, openId).orNoAnswer()) openName else null
        val name = engine.coalesceOrganizationName(listOf(known)).orNoAnswer()
        return MembershipRow(
            id = id,
            name = engine.displayOrganizationName(name).orNoAnswer(),
            role = "member",
            subscriptionHasAccess = true,
            opensOnAndroid = opensOnAndroid(user, id),
        )
    }
}
