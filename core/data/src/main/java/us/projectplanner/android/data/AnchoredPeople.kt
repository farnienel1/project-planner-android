package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.CompanyStaff
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.RosterAnchors
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.accountTypePermissions
import us.projectplanner.android.rulebook.documentOrganizationIds
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.isActiveHere
import us.projectplanner.android.rulebook.memberDetailsPath
import us.projectplanner.android.rulebook.memberNamesCollection
import us.projectplanner.android.rulebook.isSuperAdminHere
import us.projectplanner.android.rulebook.membershipWithLevel
import us.projectplanner.android.rulebook.membershipTogglesHeld
import us.projectplanner.android.rulebook.organizationLevelFor
import us.projectplanner.android.rulebook.organizationPayPeople
import us.projectplanner.android.rulebook.ownDocumentCountsIn
import us.projectplanner.android.rulebook.ownStaffRows
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.rosterAnchors
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weeklyReportWords
import us.projectplanner.android.rulebook.withMemberNames

/** What [AnchoredPeople.read] came to. */
sealed interface AnchoredPeopleRead {
    /** The users documents of the anchored people the company's own list does not hold, at their level in this company. */
    data class Read(val documents: List<StoredDocument>) : AnchoredPeopleRead

    /** Somebody could not be read: who is on the roster is not known, and this is what to say. */
    data class Stopped(val message: String) : AnchoredPeopleRead

    data object RulesUnavailable : AnchoredPeopleRead
}

/** Somebody of the company whose users document could not be read; [refused]: the server turned the read down, so it always will. */
data class UnreadPerson(val id: String, val refused: Boolean)

/** The anchored people as [AnchoredPeople.readEach] found them: [documents] as in [AnchoredPeopleRead.Read], and who could not be read. */
class AnchoredPeopleFound(val documents: List<StoredDocument>, val unread: List<UnreadPerson>)

/**
 * RULEBOOK §1 "Anchored people": everyone a company's `members` lists and its creator are on its roster, also while their
 * users document names another company (somebody in two companies who opened the other one last), so
 * [PlannedListener.listenUsers], which asks by `organizationId`, does not give them. Who is missing is the rulebook's
 * (`rosterMembersForOrganization`); each is read by id from the server, as web (`siteAuditStore.ts`) and iPhone
 * (`Rulebook+OrgRoster.swift`) do. A person whose document is confirmed missing is left out. So is one the server refuses,
 * as on web, which has no earlier row of them either: the security rules let an admin read these people only for the
 * admin's own home company, so no retry could help. Any other read that fails stops the page ([AnchoredPeopleRead.Stopped]).
 * The Weekly report asks [readEach] instead and names both (§7, `weeklyReportUnreadNames`, `weeklyReportUnreadNotice`).
 *
 * Their document is given on as stored, with their level replaced by this company's and their other company's pay taken off
 * ([personHere]: with the toggles of their membership here, where it could be read), and with whether they are active here in
 * place of the status on their account (`isActiveHere`, 1.191.0; [withStatus]). Each page lays this company's own pay profile over it, as over
 * everybody's. For the Weekly report and the Payrun Snapshot, which must be whole; the other pages have these people live
 * from [OrganizationData.users].
 *
 * One instance is one opening of a page: what was read is kept, so a live change reads only new people and refused ones.
 */
class AnchoredPeople(
    private val engine: RulebookEngine,
    private val reads: UserDeleteReads,
    private val organizationId: String,
    /**
     * False: this page asks neither who is active nor for their toggles, so their membership here is not read: `isActive` is the
     * account's own, and their level and toggles are the ones this company's list gives.
     */
    private val readsStatus: Boolean = true,
    /** True: this page shows or sends something of `memberDetails`, so each visitor's record is read too. False: none of it is on their documents. */
    private val readsDetails: Boolean = true,
) {
    /** By id; null for a document that is not there. */
    private val answered = mutableMapOf<String, JsonObject?>()

    /** Their memberships here by id: null for one that is not there, or not this viewer's to read. */
    private val memberships = mutableMapOf<String, JsonObject?>()

    /** This company's own details of them by id (RULEBOOK §11, 1.195.0), as read. */
    private val details = mutableMapOf<String, MemberDetailsHere>()

    /** This company's own `operatives` and `managers` entries and email claims, once read. */
    private var staff: List<List<StoredDocument>>? = null

    /** [readEach], for a page that stops when a read failed and goes on without somebody the server refuses. */
    suspend fun read(listed: List<JsonObject>, organization: JsonObject, signedInUserId: String): AnchoredPeopleRead {
        val found = readEach(listed, organization, signedInUserId) ?: return AnchoredPeopleRead.RulesUnavailable
        if (found.unread.any { !it.refused }) {
            return engine.weeklyReportWords(WeeklyReportWords.GenerateFailed)?.let(AnchoredPeopleRead::Stopped) ?: AnchoredPeopleRead.RulesUnavailable
        }
        return AnchoredPeopleRead.Read(found.documents)
    }

    /**
     * Reads everyone the company's own list does not hold. Null: no answer from the rulebook.
     *
     * @param listed the users the company's own list holds, stored or parsed, each with its `id`.
     * @param organization the organisation's document as stored.
     */
    suspend fun readEach(listed: List<JsonObject>, organization: JsonObject, signedInUserId: String): AnchoredPeopleFound? {
        val members = organization["members"] as? JsonObject
        val creator = organization.text("creatorUserId")
        suspend fun anchors(people: List<JsonObject>, missing: List<String>): RosterAnchors? =
            engine.rosterAnchors(organizationId, people.map(::rosterFields), members, creator, signedInUserId, missing)

        // An id that cannot be a document's is nobody's.
        val wanted = anchors(listed, emptyList())?.unreadIds?.filterNot { '/' in it } ?: return null
        if (wanted.isEmpty()) return AnchoredPeopleFound(emptyList(), emptyList())
        val refused = mutableSetOf<String>()
        coroutineScope {
            wanted.filterNot(answered::containsKey).map { id -> async { id to reads.document("users/$id") } }.awaitAll()
        }.forEach { (id, answer) ->
            when (answer) {
                is ServerRead.Found -> answered[id] = answer.value
                is ServerRead.Failed -> if (answer.refused) refused += id
            }
        }

        val found = wanted.mapNotNull { id -> answered[id]?.let { StoredDocument(id, it) } }
        val missing = wanted.filter { it in answered && answered[it] == null }
        val left = anchors(listed + found.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }, missing) ?: return null
        val visiting = found.filterNot { engine.ownDocumentCountsIn(organizationId, it.data["organizationId"]) ?: return null }.map { it.id }
        if (readsDetails) readDetails(visiting) ?: return null
        val membershipUnread = if (readsStatus) readMemberships(visiting) else emptySet()
        val levelled = found.map { engine.personHere(organizationId, it, members?.text(it.id), creator, memberships[it.id]) ?: return null }
        // Without a read the details are not known, which is said by none of them being there: never the account's.
        val here = engine.withMemberDetails(organizationId, levelled) { details[it] ?: MemberDetailsHere.Loading } ?: return null
        val status = if (!readsStatus) AnchoredPeopleFound(here.map { it.document }, emptyList())
        else withStatus(here, membershipUnread, listed.mapNotNull { row -> row.text("id")?.let { StoredDocument(it, row) } }) ?: return null
        return AnchoredPeopleFound(
            documents = status.documents,
            unread = left.unreadIds.filterNot { '/' in it }.map { UnreadPerson(it, refused = it in refused) } + status.unread,
        )
    }

    /** Reads what this company keeps of each of [ids]; one that failed is asked again the next time. Null: no answer. */
    private suspend fun readDetails(ids: List<String>): Unit? {
        val wanted = ids.filter { details[it]?.read != MemberDetailsRead.Loaded }
        val paths = wanted.map { (engine.memberDetailsPath(organizationId, it) ?: return null).value }
        coroutineScope { paths.map { path -> async { path?.let { reads.document(it) } } }.awaitAll() }.zip(wanted) { answer, id ->
            details[id] = if (answer is ServerRead.Found) MemberDetailsHere(answer.value, MemberDetailsRead.Loaded) else MemberDetailsHere.Failed
        }
        return Unit
    }

    /**
     * Reads each of [ids]'s membership of this company; one that was read or refused is not asked for again. Answers with the ids of
     * those that failed otherwise, which are.
     */
    private suspend fun readMemberships(ids: List<String>): Set<String> {
        val unread = mutableSetOf<String>()
        coroutineScope {
            ids.filterNot(memberships::containsKey).map { id -> async { id to reads.document("users/$id/orgMemberships/$organizationId") } }.awaitAll()
        }.forEach { (id, answer) ->
            when (answer) {
                is ServerRead.Found -> memberships[id] = answer.value
                is ServerRead.Failed -> if (answer.refused) memberships[id] = null else unread += id
            }
        }
        return unread
    }

    /**
     * [people] with whether each whose own company is another one is active here (`isActiveHere`): from their membership of this
     * company, or without one, or when it is refused, from this company's own entries for them (`ownStaffRows`; [listed]: the
     * company's own people). Anything else that could not be read, [membershipUnread] among it, leaves them among
     * [AnchoredPeopleFound.unread]: nobody is paid, or left out, on a guess. Null: no answer.
     */
    private suspend fun withStatus(people: List<PersonHere>, membershipUnread: Set<String>, listed: List<StoredDocument>): AnchoredPeopleFound? {
        val away = people.filter { it.visiting }.map { it.document }
        val unread = membershipUnread.toMutableSet()
        val without = away.filter { it.id !in unread && memberships[it.id] == null }
        var company: CompanyStaff? = null
        if (without.isNotEmpty()) {
            val lists = staff ?: coroutineScope {
                listOf(STAFF_OPERATIVES, STAFF_MANAGERS, STAFF_EMAIL_CLAIMS).map { name -> async { reads.collection(organizationId, name) } }.awaitAll()
            }.takeIf { lists -> lists.all { it != null } }?.filterNotNull()?.also { staff = it }
            if (lists == null) unread += without.map { it.id }
            else company = engine.companyStaff(lists[0], lists[1], listed + people.filterNot { it.visiting }.map { it.document }, lists[2]) ?: return null
        }
        val documents = people.mapNotNull { person ->
            val document = person.document
            if (!person.visiting) return@mapNotNull document
            if (document.id in unread) return@mapNotNull null
            val membership = memberships[document.id]
            val rows = company?.takeIf { membership == null }?.let { engine.ownStaffRows(organizationId, asStaffOf(organizationId, document), it) ?: return null }.orEmpty()
            val active = engine.isActiveHere(organizationId, JsonObject(document.data + ("id" to JsonPrimitive(document.id))), membership, rows.map { it.document.data }) ?: return null
            StoredDocument(document.id, JsonObject(document.data + ("isActive" to JsonPrimitive(active))))
        }
        return AnchoredPeopleFound(documents, unread.map { UnreadPerson(it, refused = false) })
    }
}

/**
 * A person on the company's roster whom its own list does not give, as this company has them; [visiting]: their home is another
 * company. [details]: how far the read of what this company keeps of them is ([withMemberDetails]); null: they are on the account.
 * [togglesHeld]: the toggles stored for them, not as their level reads them: those their membership here holds
 * (`membershipTogglesHeld`), or, where their account names no company, the account's ([togglesOnAccount]); null: this company is
 * the one their account names, or no membership was read.
 */
internal data class PersonHere(val document: StoredDocument, val visiting: Boolean, val details: MemberDetailsRead? = null, val togglesHeld: JsonObject? = null)

/**
 * The toggles stored on [account], which names no company, of somebody at [level] here (`accountTypePermissions`: each as it is
 * stored, else the rule's own default; the level's flags are [level]'s). [here]: them as this company has them, whose level is the
 * one on its own list and not the account's. Null: no answer.
 */
internal suspend fun RulebookEngine.togglesOnAccount(account: JsonObject, here: JsonObject, level: String): JsonObject? =
    accountTypePermissions(level, JsonObject(account + here.filterKeys { it == "role" || it == "isSuperAdmin" }))

/**
 * [stored], somebody whose account does not name this company as this company has them ([personHere]), with no toggles but [held],
 * those stored for them: what Change user type starts from (`accountTypePermissions`, `accountTypeChangeWrites`), which keeps the
 * toggles as they are stored. Theirs read as their level has them, an admin's all on, and the ones this level does not
 * use off; neither is to be stored as their own. Web `storedPermissionSubject`.
 */
internal fun holdingOnly(stored: JsonObject, held: JsonObject): JsonObject {
    val level = stored.filterKeys { it == "role" || it == "isSuperAdmin" }
    return JsonObject(stored - (stored["permissions"] as? JsonObject).orEmpty().keys + level + held + ("permissions" to held))
}

/**
 * [person] at `organizationLevelFor`'s level in [organizationId], as web's `withOrganizationLevel`: the role, the Super Admin
 * flag and that level's `effectivePermissions` over the stored ones. The toggles go in both places a document can hold them,
 * because the rules read the top one first. A document that names this company keeps its own level. One that names no company at
 * all is this company's too ([ownDocumentCountsIn]), but its level is the one on this company's own list (1.189.0), never the
 * flags on the account. Asked anew for every live change of the account, so a save never brings the other level back. Null: no
 * answer.
 *
 * Everybody else's pay basis, rates and employment type are their other company's and never this one's (RULEBOOK "Somebody in
 * two companies"; owner, 26 Dec 2026), so `organizationPayPerson` takes them off here, before any reader sees them: this is
 * the one way another company's document comes into the app. A page that reads pay profiles lays this company's own over the
 * result (`overlayPayProfile`), which is what the function answers when it is given the profile itself.
 *
 * With [membership], their `orgMemberships/{organizationId}` as read, the level and the toggles are the ones it holds, as they
 * have them when they sign in here (RULEBOOK §11 "Level and toggles", 1.195.0); a toggle it does not hold goes by the level. A
 * membership whose role names no level, with no toggle that says one, leaves the level to this company's own list, as without one
 * (`membershipWithLevel`, as when they sign in). A mark on it makes nobody Super Admin: that is only whoever made this company
 * (RULEBOOK §14, `isSuperAdminHere`, told of no mark).
 *
 * @param membersRole the company's `members[id]` as stored.
 */
internal suspend fun RulebookEngine.personHere(
    organizationId: String,
    person: StoredDocument,
    membersRole: String?,
    creatorUserId: String?,
    membership: JsonObject? = null,
): PersonHere? {
    val home = person.data["organizationId"]
    val own = ownDocumentCountsIn(organizationId, home) ?: return null
    val there = membership?.takeUnless { own }
    val togglesHeld = there?.let { membershipTogglesHeld(it) ?: return null }
    val held = there?.let { membershipWithLevel(organizationId, person.id, it, membersRole) ?: return null }
    val level = organizationLevelFor(organizationId, person.id, JsonObject(mapOf("organizationId" to (home ?: JsonNull))), membersRole, creatorUserId, held) ?: return null
    val here = if (own) person.data else organizationPayPeople(organizationId, listOf(person.data to null))?.single() ?: return null
    if (level.source == "users") return PersonHere(StoredDocument(person.id, here), visiting = !own, togglesHeld = togglesHeld)
    val unmarked = JsonObject(mapOf("id" to JsonPrimitive(person.id), "organizationId" to (home ?: JsonNull)))
    val superAdmin = level.isSuperAdmin && (isSuperAdminHere(organizationId, creatorUserId, unmarked) ?: return null)
    val role = JsonObject(mapOf("role" to JsonPrimitive(level.level), "isSuperAdmin" to JsonPrimitive(superAdmin)))
    val toggles = if (togglesHeld == null) effectivePermissions(role) ?: return null
    else effectivePermissions(JsonObject(role + ("permissions" to togglesHeld)), level.level) ?: return null
    val stored = here["permissions"] as? JsonObject ?: JsonObject(emptyMap())
    return PersonHere(
        StoredDocument(person.id, JsonObject(here + role + toggles + ("permissions" to JsonObject(stored + toggles)))),
        visiting = !own,
        togglesHeld = if (own) togglesOnAccount(person.data, role, level.level) ?: return null else togglesHeld,
    )
}

/**
 * [people] (`parseUserDocument` rows) as [organizationId] names them (RULEBOOK §11, `applyMemberNames`), as the roster's own
 * rows are. Somebody with no entry, and everybody when the entries could not be read, keeps the name on their account. Null:
 * no answer.
 */
internal suspend fun RulebookEngine.namedHere(reads: UserDeleteReads, organizationId: String, people: List<JsonObject>): List<JsonObject>? {
    val entries = reads.collection(organizationId, memberNamesCollection() ?: return null)
    return if (entries.isNullOrEmpty()) people else withMemberNames(people, entries)
}

/**
 * On a person's row: their account was read and names no company (RULEBOOK §11, 1.197.0, P950). Never there with another value,
 * nor on the row of somebody whose account was not read, was refused or is gone: that alone says nothing of the company.
 */
private const val NAMES_NO_COMPANY = "accountNamesNoCompany"

/** [row] with [NAMES_NO_COMPANY] when [none], and without it otherwise, whatever is stored under that name. */
internal fun namingNoCompany(row: JsonObject, none: Boolean): JsonObject = when {
    none -> JsonObject(row + (NAMES_NO_COMPANY to JsonPrimitive(true)))
    NAMES_NO_COMPANY in row -> JsonObject(row - NAMES_NO_COMPANY)
    else -> row
}

/** Whether [row] says that ([NAMES_NO_COMPANY]). */
internal fun namesNoCompany(row: JsonObject): Boolean = row[NAMES_NO_COMPANY] == JsonPrimitive(true)

/**
 * The ids of those of [read] whose account names no company, by `documentOrganizationId` of the `organizationId` as stored. [read]:
 * users documents just read, before the open company is filled in for anybody. Null: no answer.
 */
internal suspend fun RulebookEngine.accountsNamingNoCompany(read: List<StoredDocument>): Set<String>? {
    val named = documentOrganizationIds(read.map { it.data["organizationId"] }) ?: return null
    return read.filterIndexed { i, _ -> named[i] == null }.mapTo(LinkedHashSet()) { it.id }
}

/** [parseUsers] of [people], each saying of their account what their document here says ([NAMES_NO_COMPANY]): the reader leaves it out. */
internal suspend fun RulebookEngine.parseAccounts(people: List<StoredDocument>, timeZone: String): List<JsonObject>? {
    val none = people.filter { namesNoCompany(it.data) }.mapTo(HashSet()) { it.id }
    return parseUsers(people, null, timeZone)?.map { namingNoCompany(it, it.text("id") in none) }
}

/**
 * [roster] (`parseUserDocument` rows, every account of the company) as `superAdminSuccessors` and `superAdminPromotable` take it
 * (RULEBOOK §11, 1.197.0): the people list (`rosterPeople`) first, then every other account, each once. Of several accounts on one
 * email the first of this company decides, so those left over never stand in the database's order: `rosterPeople` ranks them
 * among themselves too. Null: no answer.
 */
internal suspend fun RulebookEngine.peopleListFirst(roster: List<JsonObject>): List<JsonObject>? {
    fun id(row: JsonObject) = row.text("id")?.lowercase()
    val ordered = mutableListOf<JsonObject>()
    var left = roster
    while (true) {
        val kept = rosterPeople(left)?.people ?: return null
        val ids = kept.mapTo(HashSet(), ::id)
        val rest = left.filterNot { id(it) in ids }
        if (rest.size == left.size) return ordered
        ordered += kept
        left = rest
        if (left.isEmpty()) return ordered
    }
}

/** The people on a company's roster whom its own list does not give: [roles] is their `members` entry by id. */
internal data class UnlistedPeople(val roles: Map<String, String?>, val creatorUserId: String?)

/** All that [unlistedPeople] looks at: of the people listed ([rosterFields]) and of the company's document. */
internal data class UnlistedAsk(val listed: List<JsonObject>, val members: JsonObject?, val creatorUserId: String?)

internal fun unlistedAsk(listed: List<StoredDocument>, organization: JsonObject) = UnlistedAsk(
    listed.map { rosterFields(JsonObject(it.data + ("id" to JsonPrimitive(it.id)))) },
    organization["members"] as? JsonObject,
    organization.text("creatorUserId"),
)

/**
 * `rosterMembersForOrganization`'s `unreadIds`: everyone the company's `members` lists and its creator, less those
 * listed. Null: no answer. Nobody is asked about while the company's document names no one.
 */
internal suspend fun RulebookEngine.unlistedPeople(organizationId: String, ask: UnlistedAsk, signedInUserId: String?): UnlistedPeople? {
    val (listed, members, creator) = ask
    if (members.isNullOrEmpty() && creator.isNullOrBlank()) return UnlistedPeople(emptyMap(), null)
    val anchors = rosterAnchors(organizationId, listed, members, creator, signedInUserId, emptyList()) ?: return null
    // An id that cannot be a document's is nobody's.
    return UnlistedPeople(anchors.unreadIds.filterNot { '/' in it }.associateWith { members?.text(it) }, creator)
}

/** What `rosterMembersForOrganization` reads of a person: nobody's pay is passed. */
internal fun rosterFields(person: JsonObject) =
    JsonObject(listOf("id", "organizationId", "email", "formerUserIds").associateWith { person[it] ?: JsonNull })
