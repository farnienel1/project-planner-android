package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.OrganizationSwitcherText
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SwitcherOrganization
import us.projectplanner.android.rulebook.organizationIdFromValue
import us.projectplanner.android.rulebook.organizationIdsMatch
import us.projectplanner.android.rulebook.organizationSwitcherRows
import us.projectplanner.android.rulebook.organizationSwitcherText
import us.projectplanner.android.rulebook.sessionMembershipIds

/**
 * One company on the Switch organisation list (iOS `OrgMembershipSummary`): a row of the rulebook's
 * `organizationSwitcherRows` (P47). Any company the rulebook lets in opens on Android, the home one or another (P46).
 */
data class MembershipRow(
    val id: String,
    val name: String,
    /** The role as shown, the rulebook's ("Admin", "Manager", "Member", else the stored word capitalised). */
    val role: String,
    /** `hasAccess(billing)` for this company (iOS `subscriptionHasAccess`). */
    val subscriptionHasAccess: Boolean,
    /** The rulebook's `canEnter`: the trial is not blocked and the subscription is open (iOS `canEnter`). */
    val canEnter: Boolean,
    /** The open company (the rulebook's `current`): iOS's "Active" row. */
    val isOpen: Boolean = false,
    /** The "Trial" pill (iOS `isTrial`). */
    val isTrial: Boolean = false,
    /** The "Locked" pill (iOS `trialAccessBlocked`). */
    val trialAccessBlocked: Boolean = false,
    /** The rulebook's line under the name ("subscription is not active"), or null. */
    val note: String? = null,
    /** When the company was made, as stored (iOS `createdAt`), for the one-trial rule; null when not read. */
    val createdAt: JsonElement? = null,
)

/** The person's companies, or no rulebook answer. */
sealed interface MembershipList {
    /**
     * [rows] in the order `organizationSwitcherRows` gives them (the open company first, then by name); [text] the
     * page's words (`ORGANIZATION_SWITCHER_TEXT`). [complete] is false when any of the three server reads
     * failed or took too long (or for [OrganizationMemberships.known], which reads none): a company may be missing.
     */
    data class Ready(val rows: List<MembershipRow>, val text: OrganizationSwitcherText, val complete: Boolean = true) : MembershipList
    data object RulesUnavailable : MembershipList
}

/** The ids of a person's companies; [complete] false when a read failed and a company may be missing. */
data class MembershipIds(val ids: List<String>, val complete: Boolean)

/** Where the ids of a person's companies come from (iOS `fetchOrganizationsForCurrentUser().map(\.id)`). */
fun interface MembershipIdSource {
    /** Null when the rulebook had no answer. */
    suspend fun membershipIds(session: Session): MembershipIds?
}

/**
 * The companies a person belongs to, read as iOS `fetchOrganizationsForCurrentUser` reads them: the `members` query,
 * the creator query and the person's `orgMemberships`, joined by the rulebook's `sessionMembershipIds` with the
 * remembered, document and open companies (a failed or short scan never drops a company the phone knows). The rows are
 * the rulebook's `organizationSwitcherRows` (P47: name, role, order, trial, lock, access, note). Nothing is
 * written.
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

    /** What the last list was built from (iOS `listedOrganizationMemberships`), so a short scan keeps what was known. */
    @Volatile private var listed: Pair<String, List<SwitcherOrganization>>? = null

    override suspend fun membershipIds(session: Session): MembershipIds? =
        (load(session.uid, session.organizationId, session.organizationName) as? MembershipList.Ready)
            ?.let { list -> MembershipIds(list.rows.map { it.id }, list.complete) }

    /**
     * iOS `knownOrganizationMembershipsBeforeScan`: the companies this phone already knows (the last list, the remembered
     * and document companies, the open one), with no server read beyond the users document, to paint first.
     */
    suspend fun known(uid: String, openOrganizationId: String?, openOrganizationName: String?): MembershipList = try {
        val previous = previous(uid)
        val user = userDocument(uid)
        val ids = engine.sessionMembershipIds(
            discoveredIds = emptyList(),
            previousIds = previous.map { it.organizationId },
            rememberedOrganizationId = rememberedOrganizationId(),
            documentOrganizationId = user?.let { documentOrganizationId(it) },
            explicitOrganizationId = openOrganizationId,
            discoveryIncomplete = true,
        ).orNoAnswer()
        val inputs = ids.map { id -> previous.matching(id) ?: unknownCompany(id, openOrganizationId, openOrganizationName) }
        MembershipList.Ready(rows(uid, openOrganizationId, inputs), text(), complete = false)
    } catch (_: NoAnswer) {
        MembershipList.RulesUnavailable
    }

    /**
     * iOS `fetchOrganizationsForCurrentUser`: the full read. The account and the three queries are read together, each with
     * its own limit. The rows, their order (the open company first, then by name) and their words are `organizationSwitcherRows`.
     */
    suspend fun load(uid: String, openOrganizationId: String?, openOrganizationName: String?): MembershipList = try {
        val previous = previous(uid)
        val (user, listedRead, createdRead, membershipsRead) = coroutineScope {
            val account = async { userDocument(uid) }
            val listedIn = async { queries.listedIn(uid) }
            val createdBy = async { queries.createdBy(uid) }
            val memberships = async { queries.memberships(uid) }
            Reads(account.await(), listedIn.await(), createdBy.await(), memberships.await())
        }
        // id → (organisation document, membership document). A membership alone gives no organisation document.
        val documents = linkedMapOf<String, Map<String, Any?>>()
        val memberships = linkedMapOf<String, Map<String, Any?>>()
        var incomplete = false
        when (val read = listedRead) {
            is QueryRead.Found -> for ((id, data) in read.documents) {
                // iOS `listedMemberRole`: a blank `members` entry is not a listing.
                if (((data["members"] as? Map<*, *>)?.get(uid) as? String)?.trim().isNullOrEmpty()) continue
                documents[id] = data
            }
            is QueryRead.Failed -> incomplete = true
        }
        when (val read = createdRead) {
            is QueryRead.Found -> for ((id, data) in read.documents) if (id !in documents) documents[id] = data
            is QueryRead.Failed -> incomplete = true
        }
        when (val read = membershipsRead) {
            is QueryRead.Found -> for ((id, data) in read.documents) memberships[id] = data
            is QueryRead.Failed -> incomplete = true
        }
        val discovered = (documents.keys + memberships.keys).toList()
        val ids = engine.sessionMembershipIds(
            discoveredIds = discovered,
            previousIds = previous.map { it.organizationId },
            rememberedOrganizationId = rememberedOrganizationId(),
            documentOrganizationId = user?.let { documentOrganizationId(it) },
            explicitOrganizationId = openOrganizationId,
            discoveryIncomplete = incomplete,
        )
        if (ids == null) {
            MembershipList.RulesUnavailable
        } else {
            val inputs = ids.map { id ->
                val match = discovered.firstOrNull { engine.organizationIdsMatch(it, id).orNoAnswer() }
                when {
                    match != null -> SwitcherOrganization(
                        organizationId = match,
                        data = documents[match]?.let(::organizationJson),
                        membership = memberships[match]?.let { FirestoreJson.document(it) },
                    )
                    else -> previous.matching(id) ?: unknownCompany(id, openOrganizationId, openOrganizationName)
                }
            }
            val rows = rows(uid, openOrganizationId, inputs)
            val text = text()
            listed = uid to inputs
            MembershipList.Ready(rows, text, complete = !incomplete)
        }
    } catch (_: NoAnswer) {
        MembershipList.RulesUnavailable
    }

    /**
     * Whether [list] has a company other than [organizationId], so a gate offers Switch organisation (iOS
     * `hasAnotherOrganisation`).
     */
    suspend fun hasAnotherToOpen(list: MembershipList.Ready, organizationId: String?): Boolean =
        list.rows.any { !sameOrganization(it.id, organizationId) }

    /**
     * Whether they belong to a company other than [organizationId], as the Switch organisation list has them ([load],
     * [hasAnotherToOpen]); false without a rulebook answer.
     */
    suspend fun belongsElsewhere(uid: String, organizationId: String): Boolean {
        val list = load(uid, organizationId, null)
        return list is MembershipList.Ready && hasAnotherToOpen(list, organizationId)
    }

    /** `organizationIdsMatch(a, b)`; false without an answer. */
    suspend fun sameOrganization(a: String?, b: String?): Boolean = engine.organizationIdsMatch(a, b) == true

    /** What [load] reads: the account (null when it could not be read) and the three queries. */
    private data class Reads(val user: JsonObject?, val listed: QueryRead, val created: QueryRead, val memberships: QueryRead)

    private fun previous(uid: String): List<SwitcherOrganization> = listed?.takeIf { it.first == uid }?.second.orEmpty()

    private suspend fun List<SwitcherOrganization>.matching(id: String): SwitcherOrganization? =
        firstOrNull { engine.organizationIdsMatch(it.organizationId, id).orNoAnswer() }

    /** `organizationSwitcherRows` over [inputs]. */
    private suspend fun rows(uid: String, openId: String?, inputs: List<SwitcherOrganization>): List<MembershipRow> =
        engine.organizationSwitcherRows(uid, openId, inputs, clock()).orNoAnswer().map { row ->
            MembershipRow(
                id = row.organizationId,
                name = row.name,
                role = row.role,
                subscriptionHasAccess = row.subscriptionHasAccess,
                canEnter = row.canEnter,
                isOpen = row.current,
                isTrial = row.isTrial,
                trialAccessBlocked = row.trialAccessBlocked,
                note = row.note,
                createdAt = inputs.firstOrNull { it.organizationId == row.organizationId }?.data?.get("createdAt"),
            )
        }

    private suspend fun text(): OrganizationSwitcherText = engine.organizationSwitcherText().orNoAnswer()

    private suspend fun userDocument(uid: String): JsonObject? = when (val read = reader.serverThenCacheEvenRefused("users/$uid")) {
        is DocumentRead.Found -> FirestoreJson.document(read.data)
        DocumentRead.Missing -> JsonObject(emptyMap())
        is DocumentRead.Failed -> null
    }

    private suspend fun documentOrganizationId(user: JsonObject): String? =
        engine.organizationIdFromValue(user["organizationId"] ?: JsonNull).orNoAnswer().ifEmpty { null }

    /**
     * A company known only by its id (iOS: the name the phone knows for the open one, else none). Only the name the
     * phone already holds is passed; the rulebook gives the fallback name, the role ("Member") and access (open).
     */
    private suspend fun unknownCompany(id: String, openId: String?, openName: String?): SwitcherOrganization {
        val known = openName?.takeIf { engine.organizationIdsMatch(id, openId).orNoAnswer() }
        return SwitcherOrganization(id, known?.let { JsonObject(mapOf("name" to JsonPrimitive(it))) }, null)
    }

    /** The organisation document as JSON, its `billing` map as iOS `OrganizationBillingMap` sends it (as `hasAccess` read it). */
    private fun organizationJson(data: Map<String, Any?>): JsonObject {
        val document = FirestoreJson.document(data)
        val billing = FirestoreJson.organizationMap(data["billing"])
        return JsonObject(document - "billing" + (billing?.let { mapOf("billing" to it) } ?: emptyMap()))
    }
}
