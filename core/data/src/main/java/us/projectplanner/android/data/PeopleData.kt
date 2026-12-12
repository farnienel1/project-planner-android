package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.accountTypeOutOfSyncMessage
import us.projectplanner.android.rulebook.accountTypeSyncStates
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.ghostBadgeLabel
import us.projectplanner.android.rulebook.ghostBadgeLabels
import us.projectplanner.android.rulebook.lineManagerSummaryLabel
import us.projectplanner.android.rulebook.normalizeEmploymentType
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.operativeRowsForPerson
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.qualificationExpiryRows
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.rosterListFor
import us.projectplanner.android.rulebook.rosterPeople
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

/**
 * The Manage Users notice of people whose user type was only partly saved (parity A55; RULEBOOK §11 1.12.2
 * `accountTypeSyncState`, `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`; iOS `ManageUsersView.accountTypeOutOfSyncNotice`).
 * Its own state, so the people lists never wait for it or fail with it.
 */
sealed interface AccountTypeSyncNotice {
    /** The organisation document (its `members` map) has not answered yet. iOS shows nothing meanwhile. */
    data object Loading : AccountTypeSyncNotice

    /** The engine had no answer: the notice says "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : AccountTypeSyncNotice

    /** Nobody is out of sync, the viewer is not an admin, or there is no `members` map to compare with. */
    data object Hidden : AccountTypeSyncNotice

    /** [people] the active people the rulebook says are out of sync, in list order; [message] `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`. */
    data class Shown(val people: List<JsonObject>, val message: String) : AccountTypeSyncNotice
}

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
        /** People whose user type was only partly saved (`accountTypeSyncState`). */
        val accountTypeSync: AccountTypeSyncNotice = AccountTypeSyncNotice.Loading,
        /** Self-employed people with no pay rate (`usersMissingPayRate`), once the pay they show is known. */
        val payRate: PayRateNotice = PayRateNotice.Loading,
    ) : PeopleState
}

/** The pay part of a profile: hidden (the viewer may not see it), loading, or shown. */
sealed interface ProfilePay {
    data object Hidden : ProfilePay
    data object Loading : ProfilePay

    /** [employmentType] `normalizeEmploymentType` of the stored value (`paye`, `self_employed`); [basis] `day` or `hourly`; [rate] `formatMoney` of the rulebook's `rate`, null when none is set. */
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

    /**
     * The person is not (or no longer) in the organisation's roster. [offline]: only the phone's cache was read (the
     * server did not answer within the wait), so the page shows the offline banner.
     */
    data class NotFound(val offline: Boolean = false) : PersonState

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
        /** A read failed, or the server did not answer within the wait and what shows is the phone's cache: the offline banner. */
        val offline: Boolean,
    ) : PersonState
}

/**
 * The people pages (Manage Users, Managers, Operatives) and the profile summary, read only. iOS: `ManageUsersView`,
 * `ManagersView`, `OperativesView`, `UserProfileSummaryView` through `rosterListFor`, `listedRosterUsers` (inside
 * `rosterListFor`), `rosterSegment`, `ghostBadgeLabel`, `userLevelLabel`, `lineManagerSummary`, `usersMissingLevel`,
 * `usersMissingLineManager`, `canManageOperatives`, `canViewPersonPay`, `payEditorStartingValues`, `formatMoney`,
 * `operativeRowsForPerson`, `personQualifications` and `qualificationExpiryRows`; the pay-rate notice through
 * `usersMissingPayRate` and `PAY_RATE_REQUIRED_MESSAGE` over the roster with its private-pay overlay
 * ([RosterPayOverlay]: `securitySwitchOn`, `payProfileReadPlan`, `parsePayProfileDocument`, `overlayPayProfile`).
 * Kotlin decides nothing.
 *
 * Not here: the operative search and the Managers / Operatives filters (Swift-only on iPhone, proposal P21); every
 * write (add, delete, resend invite, password reset, edit).
 *
 * @param platformConfig `platformConfig/app` with where each answer came from ([PlatformConfigRepository.configSnapshots]),
 *   for the `privatePay` switch (`securitySwitchOn`).
 * @param waitMs how long a cache-only answer (the switch, the person, the pay profile) waits for the server before the
 *   page shows what is cached with the offline banner (iOS waits 5 s for `platformConfig/app` too).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PeopleData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    platformConfig: Flow<PlatformConfigSnapshot>,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val waitMs: Long = 5_000,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** False, then true once [waitMs] has passed: how long a cache-only answer waits for the server. */
    private fun waited(): Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    /**
     * `securitySwitchOn(config, org, "privatePay")`: true / false, null with no answer; [Waiting] before the read. As
     * [LeaveReportData]: a "no document" from the phone's cache only, or a failed read, is not a read, so the switch is
     * never read as off before the server had its [waitMs]; after that it reads as off.
     */
    private val privatePay: Flow<Any?> = combine(
        platformConfig
            .map<PlatformConfigSnapshot, ConfigRead?> { snap -> if (snap.failed || (snap.config == null && snap.fromCache)) null else ConfigRead.Read(snap.config) }
            .filterNotNull()
            .onStart { emit(ConfigRead.Unread) },
        waited(),
    ) { read, waited ->
        when {
            read is ConfigRead.Read -> read.config to true
            waited -> null to true
            else -> null to false
        }
    }.distinctUntilChanged()
        .mapLatest { (config, known) -> if (!known) Waiting else engine.securitySwitchOn(config, session.organizationId, "privatePay") }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private sealed interface ConfigRead {
        data object Unread : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    private data object Waiting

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
     * The stored `users` documents as they are: for `usersMissingLevel` (iOS passes the level flags exactly as stored,
     * `RulebookRosterLists.storedLevelRow`, not as the reader fills them in) and for the pay-rate notice's overlay.
     */
    private val storedDocuments: Flow<List<StoredDocument>> = listener.listenUsers(session.organizationId)
        .map { rows -> rows.documents }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private val storedUsers: Flow<List<JsonObject>> = storedDocuments
        .map { docs -> docs.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) } }

    private val lists: Flow<PeopleState> = combine(org.users, claimedEmails, storedUsers) { users, claims, stored -> Triple(users, claims, stored) }
        .mapLatest { (users, claims, stored) -> buildPeople(users, claims, stored) }
        .distinctUntilChanged()

    /**
     * The open organisation's `members` map ([AccountTypeSyncInput.members]), as iOS `organizationMembersSnapshot`:
     * [MembersRead.Unread] until the organisation document answers; null members when there is no document or the
     * read failed (iOS keeps no snapshot then, and shows nothing).
     */
    private val members: Flow<MembersRead> = organizationDocument
        .map<Live, MembersRead> { live ->
            val rows = live as Live.Rows
            MembersRead.Read(if (rows.failedSources > 0) null else AccountTypeSyncInput.members(rows.items.firstOrNull()))
        }
        .onStart { emit(MembersRead.Unread) }
        .distinctUntilChanged()

    private sealed interface MembersRead {
        data object Unread : MembersRead
        data class Read(val members: Map<String, String>?) : MembersRead
    }

    private val overlay = RosterPayOverlay(engine, listener, session, platformConfig, waitMs)
    private val payRateNotice = PayRateNoticeBuilder(engine, session.timeZone)

    /**
     * The roster's pay profiles for the pay-rate notice ([RosterPayOverlay], the reader the Payrun Snapshot uses).
     * Admins only (the notice is theirs, as iOS `hasAdminAccess` and web `isAdminViewer`): no profile is read for
     * anyone else.
     */
    private val rosterPay: Flow<RosterPayProfiles> =
        if (session.permissionLevel != ADMIN_LEVEL) flowOf(RosterPayProfiles.Off)
        else combine(org.users, organizationDocument) { users, live ->
            val orgRows = live as Live.Rows
            (users as? Live.Rows)?.items to (orgRows.items.firstOrNull() ?: JsonObject(emptyMap()))
        }
            .distinctUntilChanged()
            .flatMapLatest { (users, orgDoc) -> if (users == null) flowOf(RosterPayProfiles.RulesUnavailable) else overlay.profiles(users, orgDoc) }
            .onStart { emit(RosterPayProfiles.Loading) }
            .distinctUntilChanged()

    /** What the two async notices wait for; [organization] the organisation document, null when none or not read. */
    private data class Notices(val members: MembersRead, val pay: RosterPayProfiles, val stored: List<StoredDocument>, val organization: JsonObject?)

    // Starts with both notices loading, so the lists never wait for the organisation document or the pay profiles.
    private val notices: Flow<Notices> = combine(members, rosterPay, storedDocuments, organizationDocument) { m, p, docs, live ->
        Notices(m, p, docs, (live as Live.Rows).items.firstOrNull())
    }.onStart { emit(Notices(MembersRead.Unread, RosterPayProfiles.Loading, emptyList(), null)) }

    val people: Flow<PeopleState> = combine(lists, notices) { state, n -> state to n }
        .mapLatest { (state, n) ->
            if (state is PeopleState.Ready) state.copy(accountTypeSync = accountTypeSync(state, n.members), payRate = payRate(state, n)) else state
        }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The active people on the lists, in list order (as iOS `rosterListed(organizationUsers, segment: .active)`). */
    private fun activePeople(ready: PeopleState.Ready): List<JsonObject> =
        KINDS.flatMap { ready.lists[it].orEmpty() }.filter { it.segment == SEGMENT_ACTIVE }.map { it.person }.distinctBy { it.text("id") }

    /**
     * iOS `ManageUsersView.usersMissingPayRate`: admins only; the active people on the lists, with the pay they show
     * (the private-pay overlay once read), through `usersMissingPayRate`. Kotlin decides nothing ([PayRateNoticeBuilder]).
     */
    private suspend fun payRate(ready: PeopleState.Ready, n: Notices): PayRateNotice {
        if (!ready.viewerIsAdmin) return PayRateNotice.Hidden
        return payRateNotice.notice(activePeople(ready), n.stored, n.pay, organizationAnnualLeaveDefaultsMap(n.organization))
    }

    /**
     * iOS `ManageUsersView.usersWithAccountTypeOutOfSync`: admins only; the active people on the lists
     * (`rosterListFor` then `rosterSegment` "active", as iOS `rosterListed(organizationUsers, segment: .active)`), each
     * asked `accountTypeSyncState` against the open organisation's `members` map. Kotlin decides nothing.
     */
    private suspend fun accountTypeSync(ready: PeopleState.Ready, read: MembersRead): AccountTypeSyncNotice {
        if (!ready.viewerIsAdmin) return AccountTypeSyncNotice.Hidden
        val members = when (read) {
            MembersRead.Unread -> return AccountTypeSyncNotice.Loading
            is MembersRead.Read -> read.members ?: return AccountTypeSyncNotice.Hidden
        }
        val active = KINDS.flatMap { ready.lists[it].orEmpty() }.filter { it.segment == SEGMENT_ACTIVE }.map { it.person }
        if (active.isEmpty()) return AccountTypeSyncNotice.Hidden
        val states = engine.accountTypeSyncStates(active.map(AccountTypeSyncInput::subject), session.organizationId, members)
            ?: return AccountTypeSyncNotice.RulesUnavailable
        val out = active.filterIndexed { i, _ -> !states[i].inSync }
        if (out.isEmpty()) return AccountTypeSyncNotice.Hidden
        val message = engine.accountTypeOutOfSyncMessage() ?: return AccountTypeSyncNotice.RulesUnavailable
        return AccountTypeSyncNotice.Shown(out, message)
    }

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
            viewerIsAdmin = session.permissionLevel == ADMIN_LEVEL,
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
        // The pay profile is keyed on what decides its read (the person's ids, the switch, `canViewPersonPay`), so a
        // roster change that leaves those alone never restarts it (no flicker of the pay row).
        val payKey: Flow<PayKey> = combine(org.users, privatePay) { users, switch -> users to switch }
            .mapLatest { (users, switch) -> payKey(id, users, switch) }
            .distinctUntilChanged()
        val profile: Flow<PayProfileRead> = payKey.flatMapLatest { key ->
            when (key) {
                PayKey.None -> flowOf(PayProfileRead.NotRead)
                PayKey.Waiting -> flowOf(PayProfileRead.Loading)
                PayKey.RulesUnavailable -> flowOf(PayProfileRead.RulesUnavailable)
                is PayKey.Read -> payProfile(key.ids)
            }
        }
        val sources: List<Flow<Any?>> = listOf(org.users, org.operatives, organizationDocument, privatePay, profile, waited())
        return combine(sources) { it.toList() }
            .mapLatest { values -> buildPerson(id, values) }
            .distinctUntilChanged()
    }

    /** What the pay-profile read depends on. */
    private sealed interface PayKey {
        /** Not read: no such person, private pay off, or the viewer may not see their pay. */
        data object None : PayKey
        data object Waiting : PayKey
        data object RulesUnavailable : PayKey
        data class Read(val ids: List<String>) : PayKey
    }

    private suspend fun payKey(id: String, users: Live?, switch: Any?): PayKey {
        if (users is Live.RulesUnavailable) return PayKey.RulesUnavailable
        val rows = users as? Live.Rows ?: return PayKey.None
        val subject = rows.items.firstOrNull { it.text("id") == id } ?: return PayKey.None
        return when (switch) {
            Waiting -> PayKey.Waiting
            null -> PayKey.RulesUnavailable
            false -> PayKey.None
            else -> when (engine.canViewPersonPay(session.user, subject, rows.items, "profile")) {
                null -> PayKey.RulesUnavailable
                false -> PayKey.None
                true -> PayKey.Read(
                    (listOfNotNull(subject.text("id")) + ((subject["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()))
                        .filter { it.isNotBlank() }.distinct(),
                )
            }
        }
    }

    private sealed interface PayProfileRead {
        data object NotRead : PayProfileRead
        data object Loading : PayProfileRead
        data object RulesUnavailable : PayProfileRead

        /**
         * [profile] the parsed pay profile, null when none (or refused): the stored document then shows. [offline]: an
         * id had only the phone's cache when the wait ran out.
         */
        data class Read(val profile: JsonObject?, val offline: Boolean = false) : PayProfileRead
    }

    /**
     * `payProfiles/{id}`, else of a `formerUserIds` id (iOS `payEditorRecord`), live; read only when the viewer may see
     * the pay, so a refused read is never asked for. In order, the first document found. An id with only the phone's
     * cache and no document waits up to [waitMs] for the server; after that it counts as missing (offline) and the next
     * id is looked at, so a cached former-id profile still shows.
     */
    private fun payProfile(ids: List<String>): Flow<PayProfileRead> = flow {
        val paths = ids.map { pid -> pid to (engine.payProfilePath(session.organizationId, pid) ?: run { emit(PayProfileRead.RulesUnavailable); return@flow }) }
        if (paths.isEmpty()) { emit(PayProfileRead.Read(null)); return@flow }
        emit(PayProfileRead.Loading)
        val reads = combine(paths.map { (pid, path) -> listener.listenDocument(path).map { pid to it } }) { it.toList() }
        combine(reads, waited()) { answers, waited -> answers to waited }.collect { (answers, waited) ->
            var offline = false
            for ((pid, rows) in answers) {
                val doc = rows.documents.firstOrNull()
                if (doc != null) {
                    emit(engine.parsePayProfileDocument(pid, doc.data)?.let { PayProfileRead.Read(it, offline) } ?: PayProfileRead.RulesUnavailable)
                    return@collect
                }
                if (rows.fromCache && rows.failedSources == 0) {
                    if (!waited) { emit(PayProfileRead.Loading); return@collect }
                    offline = true
                }
            }
            emit(PayProfileRead.Read(null, offline))
        }
    }

    private suspend fun buildPerson(id: String, values: List<Any?>): PersonState {
        val lists = values.subList(0, 3).map { it as Live? }
        val privatePay = values[3]
        val profileRead = values[4] as PayProfileRead
        val waited = values[5] as Boolean
        if (lists.any { it is Live.RulesUnavailable } || profileRead is PayProfileRead.RulesUnavailable) return PersonState.RulesUnavailable
        if (lists.any { it == null }) return PersonState.Loading
        val (users, operatives, orgDoc) = lists.map { it as Live.Rows }
        // Not in the roster: while the roster is the phone's cache only, wait for the server; after the wait, "not
        // found" with the offline banner.
        val person = users.items.firstOrNull { it.text("id") == id } ?: return when {
            users.fromCache && users.failedSources == 0 && !waited -> PersonState.Loading
            else -> PersonState.NotFound(offline = users.fromCache || users.failedSources > 0)
        }
        val unavailable = PersonState.RulesUnavailable
        val zone = session.timeZone

        val pay: ProfilePay = when {
            engine.canViewPersonPay(session.user, person, users.items, "profile") ?: return unavailable -> when {
                privatePay == null -> return unavailable
                privatePay == Waiting || profileRead is PayProfileRead.Loading -> ProfilePay.Loading
                else -> {
                    val profile = (profileRead as? PayProfileRead.Read)?.profile
                    val shown = engine.payEditorStartingValues(person, profile, privatePay == true) ?: return unavailable
                    val stored = shown["pay"] as? JsonObject ?: return unavailable
                    // The rate is the rulebook's `rate` (it picks the day or hourly rate by the basis); the basis only
                    // chooses the label.
                    val basis = if (stored.text("payBasis") == "hourly") "hourly" else "day"
                    val amount = shown.number("rate")
                    val currency = engine.resolveOrganizationCurrency(orgDoc.items.firstOrNull()) ?: return unavailable
                    ProfilePay.Shown(
                        employmentType = engine.normalizeEmploymentType(shown.text("employmentType")) ?: return unavailable,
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
            offline = lists.any { (it as Live.Rows).failedSources > 0 } ||
                (waited && lists.any { (it as Live.Rows).fromCache }) ||
                (profileRead as? PayProfileRead.Read)?.offline == true,
        )
    }

    /** iOS `PersonQualifications.rows`: the person's rows, their qualifications, and the Warnings expiry rule's tone. */
    private suspend fun qualifications(person: JsonObject, users: List<JsonObject>, operatives: List<JsonObject>, zone: String): List<ProfileQualification>? {
        val folded = engine.rosterPeople(users)?.people ?: return null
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

        /** The `rosterSegment` answer for the Active segment (iOS `UserRosterSegment.active.canonicalSegment`). */
        const val SEGMENT_ACTIVE = "active"

        /** The `permissionLevelOf` answer for an admin (the session's `permissionLevel`). */
        const val ADMIN_LEVEL = "admin"
        const val PROFILE_ROW_ID = "profile"

        /** iOS `FirebaseBackend` organisation claim set: `organizations/{org}/userEmails` (document ids are the claimed addresses). */
        const val CLAIMS_COLLECTION = "userEmails"
    }
}
