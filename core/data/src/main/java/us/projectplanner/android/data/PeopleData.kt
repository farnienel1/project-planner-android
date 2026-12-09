package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.ghostBadgeLabel
import us.projectplanner.android.rulebook.ghostBadgeLabels
import us.projectplanner.android.rulebook.lineManagerSummaryLabel
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.operativeRowsForPerson
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.qualificationExpiryRows
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.rosterListFor
import us.projectplanner.android.rulebook.rosterPeopleRows
import us.projectplanner.android.rulebook.rosterSegment
import us.projectplanner.android.rulebook.rosterSegments
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userLevelLabel
import us.projectplanner.android.rulebook.usersMissingLevel
import us.projectplanner.android.rulebook.usersMissingLineManager
import us.projectplanner.android.rulebook.valueOrNull

/** One person on a people list, with the rulebook's `rosterSegment` and `ghostBadgeLabel` for them. */
data class RosterRow(val person: JsonObject, val segment: String, val ghostBadge: String)

/** The three people lists (Admins, Managers, Operatives) and the Manage Users notices, read only. */
sealed interface PeopleState {
    data object Loading : PeopleState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : PeopleState

    data class Ready(
        /** `rosterListFor(kind)` for "admins", "managers", "operatives", each person with their segment. */
        val lists: Map<String, List<RosterRow>>,
        /** `permissionLevelOf(viewer) == "admin"`: the full Manage Users page and its notices. */
        val viewerIsAdmin: Boolean,
        /** `canManageOperatives(viewer)`: the Manage Operatives mode of Manage Users for a non-admin. */
        val viewerManagesOperatives: Boolean,
        /** `usersMissingLineManager(roster)`, as rows. */
        val missingLineManager: List<JsonObject>,
        /** `usersMissingLevel(roster)`. */
        val missingLevel: List<JsonObject>,
        /** `USER_MISSING_LEVEL_MESSAGE`. */
        val missingLevelMessage: String,
        /** No `users` document of the organisation at all (iOS "No Users Yet"). */
        val organizationHasNoUsers: Boolean,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : PeopleState
}

/** The pay part of a profile: hidden (the viewer may not see it), loading, or shown. */
sealed interface ProfilePay {
    data object Hidden : ProfilePay
    data object Loading : ProfilePay

    /** [employmentType] the stored code (`paye`, `self_employed`); [basis] `day` or `hourly`; [rate] `formatMoney`, null when none is set. */
    data class Shown(val employmentType: String?, val basis: String, val rate: String?) : ProfilePay
}

/** One qualification on a profile (`personQualifications`), its expiry day and `qualificationExpiryRows` tone. */
data class ProfileQualification(
    val id: String,
    val name: String,
    /** The expiry as an organisation day (`YYYY-MM-DD`), null when it has none. */
    val expiryDayKey: String?,
    /** "expired", "expiringSoon", or null. */
    val tone: String?,
    /** `safeExternalUrl` of the certificate link, null when none or not https. */
    val certificateUrl: String?,
)

/** A person's read-only profile summary (iOS `UserProfileSummaryView`). */
sealed interface PersonState {
    data object Loading : PersonState
    data object RulesUnavailable : PersonState

    /** The person is not (or no longer) in the organisation's roster. */
    data object NotFound : PersonState

    data class Ready(
        val person: JsonObject,
        /** `userLevelLabel`. */
        val levelLabel: String,
        /** `ghostBadgeLabel` ("" for anyone who is not a ghost). */
        val ghostBadge: String,
        /** `rosterSegment`. */
        val segment: String,
        /** `lineManagerSummary(person, roster).label`. */
        val lineManager: String,
        val pay: ProfilePay,
        /** Null when the rules had no answer: "Qualifications could not be loaded. Try again." */
        val qualifications: List<ProfileQualification>?,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : PersonState
}

/**
 * The people pages (Manage Users, Managers, Operatives) and the profile summary, read only. iOS: `ManageUsersView`,
 * `ManagersView`, `OperativesView`, `UserProfileSummaryView` through `rosterListFor`, `listedRosterUsers` (inside
 * `rosterListFor`), `rosterSegment`, `ghostBadgeLabel`, `userLevelLabel`, `lineManagerSummary`, `usersMissingLevel`,
 * `usersMissingLineManager`, `canManageOperatives`, `canViewPersonPay`, `payEditorStartingValues`, `formatMoney`,
 * `operativeRowsForPerson`, `personQualifications` and `qualificationExpiryRows`. Kotlin decides nothing.
 *
 * Not here: the operative search and the Managers / Operatives filters (Swift-only on iPhone, proposal P21); every
 * write (add, delete, resend invite, password reset, edit).
 *
 * @param platformConfig `platformConfig/app`, for the `privatePay` switch (`securitySwitchOn`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PeopleData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val platformConfig: Flow<JsonObject?>,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /**
     * The organisation's claimed emails (`organizations/{org}/userEmails` document ids), as iOS
     * `UserStore.organizationUserEmailClaims`. Null when the read failed: `listedRosterUsers` then keeps a pending
     * invite with an email, as the rulebook says.
     */
    private val claimedEmails: Flow<Claims> = listener.listen(session.organizationId, listOf(PlannedQuery.All(CLAIMS_COLLECTION)))
        .map { rows -> Claims(if (rows.failedSources > 0) null else rows.documents.map { it.id }.sorted(), rows.fromCache) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private data class Claims(val emails: List<String>?, val fromCache: Boolean)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    /**
     * The stored `users` documents as they are, for `usersMissingLevel`: iOS passes the level flags exactly as stored
     * (`RulebookRosterLists.storedLevelRow`), not as the reader fills them in.
     */
    private val storedUsers: Flow<List<JsonObject>> = listener.listenUsers(session.organizationId)
        .map { rows -> rows.documents.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) } }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    val people: Flow<PeopleState> = combine(org.users, claimedEmails, storedUsers) { users, claims, stored -> Triple(users, claims, stored) }
        .mapLatest { (users, claims, stored) -> buildPeople(users, claims, stored) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private suspend fun buildPeople(users: Live, claims: Claims, stored: List<JsonObject>): PeopleState {
        if (users is Live.RulesUnavailable) return PeopleState.RulesUnavailable
        users as Live.Rows
        val unavailable = PeopleState.RulesUnavailable
        val lists = KINDS.associateWith { kind ->
            val listed = engine.rosterListFor(kind, users.items, claims.emails) ?: return unavailable
            val segments = engine.rosterSegments(listed) ?: return unavailable
            val badges = engine.ghostBadgeLabels(listed) ?: return unavailable
            listed.indices.map { RosterRow(listed[it], segments[it], badges[it]) }
        }
        val manages = engine.canManageOperatives(session.userDocument) ?: return unavailable
        val missingIds = engine.usersMissingLineManager(users.items) ?: return unavailable
        val byId = users.items.associateBy { it.text("id") }
        return PeopleState.Ready(
            lists = lists,
            viewerIsAdmin = session.permissionLevel == "admin",
            viewerManagesOperatives = manages,
            missingLineManager = missingIds.mapNotNull { byId[it] },
            missingLevel = (engine.usersMissingLevel(stored) ?: return unavailable).mapNotNull { byId[it.text("id")] },
            missingLevelMessage = engine.textConstant("USER_MISSING_LEVEL_MESSAGE") ?: return unavailable,
            organizationHasNoUsers = users.items.isEmpty() && !users.fromCache,
            fromCache = users.fromCache || claims.fromCache,
            failedSources = users.failedSources,
        )
    }

    /** One person's profile summary. [id] is the `users` document id. */
    fun person(id: String): Flow<PersonState> {
        val privatePay: Flow<Boolean?> = platformConfig.map { engine.securitySwitchOn(it, session.organizationId, "privatePay") }.distinctUntilChanged()
        val base = combine(listOf(org.users, org.operatives, organizationDocument, privatePay)) { it.toList() }
        return base.flatMapLatest { values ->
            val users = values[0] as Live
            val switch = values[3] as Boolean?
            val subject = (users as? Live.Rows)?.items?.firstOrNull { it.text("id") == id }
            // The pay profile is read only while `privatePay` is on and the viewer may see this person's pay.
            val profileFlow: Flow<PayProfileRead> = if (subject == null || switch != true) flowOf(PayProfileRead.NotRead) else payProfile(subject, users as Live.Rows)
            profileFlow.mapLatest { profile -> buildPerson(id, values, profile) }
        }.distinctUntilChanged()
    }

    private sealed interface PayProfileRead {
        data object NotRead : PayProfileRead
        data object Loading : PayProfileRead
        data object RulesUnavailable : PayProfileRead

        /** [profile] the parsed pay profile, null when none (or refused): the stored document then shows. */
        data class Read(val profile: JsonObject?) : PayProfileRead
    }

    /**
     * `payProfiles/{id}`, else of a `formerUserIds` id (iOS `payEditorRecord`), live; read only when the viewer may see
     * the pay, so a refused read is never asked for.
     */
    private fun payProfile(subject: JsonObject, users: Live.Rows): Flow<PayProfileRead> = kotlinx.coroutines.flow.flow {
        val viewer = session.user
        val may = engine.canViewPersonPay(viewer, subject, users.items, "profile")
        if (may == null) { emit(PayProfileRead.RulesUnavailable); return@flow }
        if (!may) { emit(PayProfileRead.NotRead); return@flow }
        val ids = (listOfNotNull(subject.text("id")) + ((subject["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()))
            .filter { it.isNotBlank() }.distinct()
        val paths = ids.map { pid -> pid to (engine.payProfilePath(session.organizationId, pid) ?: run { emit(PayProfileRead.RulesUnavailable); return@flow }) }
        emit(PayProfileRead.Loading)
        val reads = paths.map { (pid, path) -> listener.listenDocument(path).map { pid to it } }
        combine(reads) { it.toList() }.collect { answers ->
            // In order: the person's own id first, then each former id (iOS `payEditorRecord`).
            for ((pid, rows) in answers) {
                val doc = rows.documents.firstOrNull()
                if (doc != null) {
                    emit(engine.parsePayProfileDocument(pid, doc.data)?.let { PayProfileRead.Read(it) } ?: PayProfileRead.RulesUnavailable)
                    return@collect
                }
                if (rows.fromCache && rows.failedSources == 0) { emit(PayProfileRead.Loading); return@collect }
            }
            emit(PayProfileRead.Read(null))
        }
    }

    private suspend fun buildPerson(id: String, values: List<Any?>, profileRead: PayProfileRead): PersonState {
        val lists = values.subList(0, 3).map { it as Live? }
        val privatePay = values[3] as Boolean?
        if (lists.any { it is Live.RulesUnavailable } || profileRead is PayProfileRead.RulesUnavailable) return PersonState.RulesUnavailable
        if (lists.any { it == null }) return PersonState.Loading
        val (users, operatives, orgDoc) = lists.map { it as Live.Rows }
        val person = users.items.firstOrNull { it.text("id") == id } ?: return if (users.fromCache) PersonState.Loading else PersonState.NotFound
        val unavailable = PersonState.RulesUnavailable
        val zone = session.timeZone

        val pay: ProfilePay = when {
            engine.canViewPersonPay(session.user, person, users.items, "profile") ?: return unavailable -> when {
                privatePay == null -> return unavailable
                profileRead is PayProfileRead.Loading -> ProfilePay.Loading
                else -> {
                    val profile = (profileRead as? PayProfileRead.Read)?.profile
                    val shown = engine.payEditorStartingValues(person, profile, privatePay) ?: return unavailable
                    val stored = shown["pay"] as? JsonObject ?: return unavailable
                    val basis = if (stored.text("payBasis") == "hourly") "hourly" else "day"
                    val amount = stored.number(if (basis == "hourly") "hourlyRate" else "dayRate")
                    val currency = engine.resolveOrganizationCurrency(orgDoc.items.firstOrNull()) ?: return unavailable
                    ProfilePay.Shown(
                        employmentType = shown.text("employmentType"),
                        basis = basis,
                        rate = amount?.let { engine.formatMoney(it, currency) ?: return unavailable },
                    )
                }
            }
            else -> ProfilePay.Hidden
        }

        return PersonState.Ready(
            person = person,
            levelLabel = engine.userLevelLabel(person) ?: return unavailable,
            ghostBadge = engine.ghostBadgeLabel(person) ?: return unavailable,
            segment = engine.rosterSegment(person) ?: return unavailable,
            lineManager = engine.lineManagerSummaryLabel(person, users.items) ?: return unavailable,
            pay = pay,
            qualifications = qualifications(person, users.items, operatives.items, zone),
            fromCache = lists.any { (it as Live.Rows).fromCache },
            failedSources = lists.sumOf { (it as Live.Rows).failedSources },
        )
    }

    /** iOS `PersonQualifications.rows`: the person's rows, their qualifications, and the Warnings expiry rule's tone. */
    private suspend fun qualifications(person: JsonObject, users: List<JsonObject>, operatives: List<JsonObject>, zone: String): List<ProfileQualification>? {
        val folded = engine.rosterPeopleRows(users) ?: return null
        val sameEmail = folded.associate { it.text("id") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
        fun rosterRow(row: JsonObject) = JsonObject(mapOf(
            "id" to (row["id"] ?: JsonNull),
            "email" to (row["email"] ?: JsonPrimitive("")),
            "formerUserIds" to (row["formerUserIds"] ?: JsonArray(emptyList())),
            "sameEmailUserIds" to (sameEmail[row.text("id")] ?: JsonArray(emptyList())),
            "ghost" to (row["ghost"] ?: JsonPrimitive(false)),
        ))
        val input = JsonObject(mapOf(
            "person" to JsonObject(mapOf("id" to (person["id"] ?: JsonNull), "email" to (person["email"] ?: JsonPrimitive("")))),
            "operatives" to JsonArray(operatives.map { row ->
                JsonObject(buildMap {
                    put("id", row["id"] ?: JsonNull)
                    put("email", row["email"] ?: JsonPrimitive(""))
                    put("firstName", row["firstName"] ?: JsonPrimitive(""))
                    put("lastName", row["lastName"] ?: JsonPrimitive(""))
                    row.text("linkedUserId")?.takeIf { it.isNotEmpty() }?.let { put("linkedUserId", JsonPrimitive(it)) }
                })
            }),
            "roster" to JsonArray(users.map(::rosterRow)),
        ))
        val ids = engine.operativeRowsForPerson(input["person"] as JsonObject, (input["operatives"] as JsonArray).map { it as JsonObject }, (input["roster"] as JsonArray).map { it as JsonObject })?.mapNotNull { it.text("id") }?.toSet() ?: return null
        val own = operatives.filter { it.text("id") in ids }
        if (own.isEmpty()) return emptyList()
        val chosen = engine.personQualifications(own, null) ?: return null
        val expiries = chosen.mapNotNull { item ->
            val iso = item.text("expiryIso") ?: return@mapNotNull null
            JsonObject(mapOf(
                "qualificationId" to (item["id"] ?: JsonNull),
                "name" to JsonPrimitive(item.text("name")?.ifEmpty { null } ?: item.text("id").orEmpty()),
                "expiryIso" to JsonPrimitive(iso),
            ))
        }
        val tones = if (expiries.isEmpty()) emptyMap() else {
            val rows = engine.qualificationExpiryRows(JsonObject(mapOf(
                "referenceIso" to JsonPrimitive(DailyOverviewInput.iso(nowMs())),
                "timeZone" to JsonPrimitive(zone),
                "operatives" to JsonArray(listOf(JsonObject(mapOf(
                    "id" to JsonPrimitive(PROFILE_ROW_ID),
                    "isActive" to JsonPrimitive(true),
                    "email" to JsonPrimitive(""),
                    "name" to JsonPrimitive("Profile"),
                    "expiries" to JsonArray(expiries),
                )))),
            ))) ?: return null
            rows.filter { it.text("operativeId") == PROFILE_ROW_ID }.associate { row ->
                row.text("qualificationId").orEmpty().trim().lowercase() to if ((row.number("daysUntilExpiry") ?: 0.0) < 0) "expired" else "expiringSoon"
            }
        }
        return chosen.map { item ->
            val qid = item.text("id").orEmpty()
            val day = item.text("expiryIso")?.let { engine.dayKeyInOrganizationZone(it, zone) ?: return null }
            val link = item.text("certificateUrl")?.let { url ->
                (engine.safeExternalUrl(url) ?: return null).value
            }
            ProfileQualification(qid, item.text("name").orEmpty(), day, tones[qid.trim().lowercase()], link)
        }
    }

    private companion object {
        val KINDS = listOf("admins", "managers", "operatives")
        const val PROFILE_ROW_ID = "profile"

        /** iOS `FirebaseBackend` organisation claim set: `organizations/{org}/userEmails` (document ids are the claimed addresses). */
        const val CLAIMS_COLLECTION = "userEmails"
    }
}
