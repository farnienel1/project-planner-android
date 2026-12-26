package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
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
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.employmentTypeNotChosen
import us.projectplanner.android.rulebook.employmentTypeNotSetLabel
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.ghostBadgeLabel
import us.projectplanner.android.rulebook.ghostBadgeLabels
import us.projectplanner.android.rulebook.lineManagerSummaryLabel
import us.projectplanner.android.rulebook.mayEditUsers
import us.projectplanner.android.rulebook.normalizeEmploymentType
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.operativeRowsForPerson
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payKeptInCompanyProfile
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.peopleFilterSheet
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.qualificationExpiryRows
import us.projectplanner.android.rulebook.rateNotSetText
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.rosterListFor
import us.projectplanner.android.rulebook.rosterSegment
import us.projectplanner.android.rulebook.rosterSegments
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.staffTradeLabel
import us.projectplanner.android.rulebook.staffTradeLabels
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userLevelLabel
import us.projectplanner.android.rulebook.usersMissingLevel
import us.projectplanner.android.rulebook.usersMissingLineManager

/**
 * One person on a people list, with the rulebook's `rosterSegment`, `ghostBadgeLabel` and `staffTradeLabel` ([trade],
 * "—" for none) for them.
 */
data class RosterRow(val person: JsonObject, val segment: String, val ghostBadge: String, val trade: String)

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
        /** The organisation's people were not read ([NotRead]): nobody on a list is then not known. */
        val unread: NotRead? = null,
        /** People whose user type was only partly saved (`accountTypeSyncState`). */
        val accountTypeSync: AccountTypeSyncNotice = AccountTypeSyncNotice.Loading,
        /** Self-employed people with no pay rate (`organizationUsersMissingPayRate`), once the pay they show is known. */
        val payRate: PayRateNotice = PayRateNotice.Loading,
    ) : PeopleState
}

/** The pay part of a profile: hidden (the viewer may not see it), loading, not read, or shown. */
sealed interface ProfilePay {
    data object Hidden : ProfilePay
    data object Loading : ProfilePay

    /**
     * Their pay is private and could not be read: refused, failed, or no answer from the server within the wait. Never
     * shown as "no rate": Edit user would then save an hourly person's new amount as a day rate.
     */
    data object NotLoaded : ProfilePay

    /**
     * [employmentType] `normalizeEmploymentType` of the stored value (`paye`, `self_employed`); [basis] `day` or `hourly`; [rate]
     * `formatMoney` of the rulebook's `rate`, null when none is set. Of somebody whose own company is another one it is this
     * company's pay (1.189.0): [typeNotSet] is `EMPLOYMENT_TYPE_NOT_SET_LABEL` while nobody has chosen their type here
     * (`employmentTypeNotChosen`), and [rateNotSet] says that they have no rate here. Null: nothing to say.
     */
    data class Shown(val employmentType: String?, val basis: String, val rate: String?, val typeNotSet: String? = null, val rateNotSet: String? = null) : ProfilePay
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
        /** `staffTradeLabel(tradeTypePreset, tradeTypeCustom)` ("—" for none). */
        val trade: String,
        /** `lineManagerSummary(person, roster).label`. */
        val lineManager: String,
        val pay: ProfilePay,
        /** Null when the rules had no answer: "Qualifications could not be loaded. Try again." */
        val qualifications: List<ProfileQualification>?,
        val fromCache: Boolean,
        val failedSources: Int,
        /** A read failed, or the server did not answer within the wait and what shows is the phone's cache: the offline banner. */
        val offline: Boolean,
        /**
         * The profile photo's link as `safeExternalUrl(profilePhotoURL)` answers it (iOS `ProfilePhotoAvatar`); null for
         * none, a link the rulebook refuses, or no answer: the initials show, as iOS before the photo loads.
         */
        val photoUrl: String? = null,
        /** What [pay] was read from, for Edit user's own starting values; null unless [pay] is [ProfilePay.Shown]. */
        val paySource: PaySource? = null,
        /** Of somebody whose own company is another one: why [pay] is [ProfilePay.NotLoaded] (1.189.0). Null for anybody else. */
        val payUnread: OtherCompanyPayUnread? = null,
    ) : PersonState
}

/**
 * The people pages (Manage Users, Managers, Operatives) and the profile summary, read only. iOS: `ManageUsersView`,
 * `ManagersView`, `OperativesView`, `UserProfileSummaryView` through `rosterListFor`, `listedRosterUsers` (inside
 * `rosterListFor`), `rosterSegment`, `ghostBadgeLabel`, `userLevelLabel`, `lineManagerSummary`, `usersMissingLevel`,
 * `usersMissingLineManager`, `canManageOperatives`, `canViewPersonPay`, `payEditorStartingValues`, `formatMoney`,
 * `operativeRowsForPerson`, `personQualifications` and `qualificationExpiryRows`; the pay-rate notice through
 * `organizationUsersMissingPayRate` and `PAY_RATE_REQUIRED_MESSAGE` over the roster and its private pay profiles
 * ([RosterPayOverlay]: `securitySwitchOn`, `payProfileReadPlan`, `parsePayProfileDocument`).
 * Kotlin decides nothing.
 *
 * The search box and the filter sheets are [PeopleFinder]'s. Not here: every write (add, delete, resend invite, password
 * reset, edit).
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
    private val storedDocuments: Flow<List<StoredDocument>> = org.storedRoster
        .map { it.rows.documents }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private val lists: Flow<PeopleState> = combine(org.users, claimedEmails, org.storedRoster) { users, claims, roster -> Triple(users, claims, roster) }
        .mapLatestAgain(org.asked, { it == PeopleState.RulesUnavailable }) { (users, claims, roster) -> buildPeople(users, claims, roster) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /**
     * The three lists without the Manage Users notices, for the Managers and Operatives pages (iOS `ManagersView`,
     * `OperativesView`), which show neither notice. The notices stay at [AccountTypeSyncNotice.Loading] /
     * [PayRateNotice.Loading] and are never worked out: no `accountTypeSyncState` trip, no organisation document or pay
     * profile read for them (known issue #107). Which page shows a notice is the screen's layout, as on iOS; who sees it
     * on Manage Users is still [PeopleState.Ready.viewerIsAdmin].
     */
    val rosterLists: Flow<PeopleState> = lists

    private val finder = PeopleFinder(engine, session.organizationId, session.user)

    /** What the Operatives or Managers page shows for the newest of [asks]: the search box, then the filter sheet ([PeopleFinder]). */
    fun roster(asks: Flow<PeopleAsk>): Flow<PeopleAnswer> = find(rosterLists, asks, manageUsers = false)

    /** What Manage Users shows for the newest of [asks]: its search box. Whoever is not an administrator is on Operatives there, whatever tab is asked for. */
    fun manageUsers(asks: Flow<PeopleAsk>): Flow<PeopleAnswer> = find(people, asks, manageUsers = true)

    private data class Listed(val people: PeopleState, val ask: PeopleAsk, val kind: String, val rows: List<RosterRow>) {
        val needed: FactsNeeded get() = FactsNeeded.of(ask, rows)
    }

    private fun find(source: Flow<PeopleState>, asks: Flow<PeopleAsk>, manageUsers: Boolean): Flow<PeopleAnswer> {
        val listed = combine(source, asks) { state, ask ->
            val ready = state as? PeopleState.Ready
            val kind = if (manageUsers && ready?.viewerIsAdmin == false) OPERATIVES else ask.kind
            Listed(state, ask, kind, ready?.lists?.get(kind).orEmpty().filter { it.segment == ask.segment })
        }
        // What the filter looks at is read once for the tab's people, not again for each letter typed.
        val facts = listed.map { it.needed }.distinctUntilChanged().flatMapLatest { needed -> factsFor(needed).map { needed to it } }
        return combine(listed, facts) { l, f -> l to f }
            .mapLatestAgain(org.asked, { it.unanswered(manageUsers) }) { (l, read) ->
                if (l.people !is PeopleState.Ready) return@mapLatestAgain PeopleAnswer(l.people, l.ask, l.kind, FoundPeople.Loading, null)
                val sheet = if (manageUsers) null else engine.peopleFilterSheet(l.kind)
                // Facts about other people, or for another field, are on their way out.
                PeopleAnswer(l.people, l.ask, l.kind, finder.find(l.rows, l.ask, sheet, if (read.first == l.needed) read.second else FilterFacts.Loading), sheet)
            }
            .distinctUntilChanged()
    }

    private fun PeopleAnswer.unanswered(manageUsers: Boolean): Boolean =
        people is PeopleState.Ready && (found == FoundPeople.RulesUnavailable || (!manageUsers && sheet == null))

    private fun factsFor(needed: FactsNeeded): Flow<FilterFacts> = when (needed.kind) {
        FactsNeeded.Kind.None -> flowOf(FilterFacts.NotNeeded)
        FactsNeeded.Kind.StaffRecords -> combine(org.users, org.operatives) { users, operatives -> users to operatives }
            .mapLatestAgain(org.asked, { it == FilterFacts.RulesUnavailable }) { (users, operatives) -> finder.staffRecords(needed.people, users, operatives) }
            .onStart { emit(FilterFacts.Loading) }
            .distinctUntilChanged()
        // Of the roster the people alone, so that nobody's pay is read again only because somebody visiting has been asked for.
        FactsNeeded.Kind.Rates -> combine(org.users, organizationDocument, storedDocuments) { users, live, stored -> Triple((users as? Live.Rows)?.items, live, stored) }
            .distinctUntilChanged()
            .flatMapLatest { (roster, live, stored) -> rates(needed.people, roster, live, stored) }
            .startedAgain(org.asked) { it == FilterFacts.RulesUnavailable }
            .onStart { emit(FilterFacts.Loading) }
            .distinctUntilChanged()
    }

    /**
     * This company's pay of [roster]: with `privatePay` on everybody's profiles ([RosterPayOverlay]), and with it off those of
     * the people whose own company is another one alone, whom this company pays from its profile all the same ([visitorsPay]).
     * [only]: the ids of the people whose pay is wanted.
     */
    private fun rosterPay(roster: List<JsonObject>, organization: JsonObject, only: Set<String>? = null): Flow<RosterPay> = privatePay.flatMapLatest { switch ->
        when (switch) {
            Waiting -> flowOf(RosterPay(RosterPayProfiles.Loading))
            null -> flowOf(RosterPay(RosterPayProfiles.RulesUnavailable))
            true -> overlay.profiles(roster, organization, only).map { RosterPay(it) }
            else -> visitorsPay(engine, listener, session, if (only == null) roster else roster.filter { it.text("id") in only }, waitMs).map { RosterPay(RosterPayProfiles.Off, it) }
        }
    }.distinctUntilChanged()

    /** [visitors]: only while [profiles] is [RosterPayProfiles.Off]. */
    private data class RosterPay(val profiles: RosterPayProfiles, val visitors: VisitorsPay = VisitorsPay.Loading)

    /** The rates of those of [people] whose pay the viewer may see here; no [roster]: no answer. With nobody left no pay is read at all. */
    private fun rates(people: List<JsonObject>, roster: List<JsonObject>?, live: Live, stored: List<StoredDocument>): Flow<FilterFacts> = flow {
        if (roster == null) { emit(FilterFacts.RulesUnavailable); return@flow }
        val shown = finder.payShown(people, roster) ?: run { emit(FilterFacts.RulesUnavailable); return@flow }
        if (shown.isEmpty()) { emit(FilterFacts.Read(emptyMap())); return@flow }
        val organization = (live as? Live.Rows)?.items?.firstOrNull() ?: JsonObject(emptyMap())
        emitAll(rosterPay(roster, organization, only = shown.mapNotNull { it.text("id") }.toSet()).mapLatest { finder.rates(shown, stored, it.profiles, it.visitors) })
    }

    /** The open organisation's `members` map for the partly saved user type notice ([membersReads]). */
    private val members: Flow<MembersRead> = membersReads(organizationDocument)
    private val accountTypeSyncNotice = AccountTypeSyncNoticeBuilder(engine, session.organizationId)

    private val overlay = RosterPayOverlay(engine, listener, session, platformConfig, waitMs)
    private val payRateNotice = PayRateNoticeBuilder(engine, session)

    /**
     * The roster's pay for the pay-rate notice ([rosterPay]). Admins only (the notice is theirs, as iOS `hasAdminAccess` and
     * web `isAdminViewer`): no profile is read for anyone else.
     */
    private val noticePay: Flow<RosterPay> =
        if (session.permissionLevel != ADMIN_LEVEL) flowOf(RosterPay(RosterPayProfiles.Off))
        else combine(org.users, organizationDocument) { users, live ->
            val orgRows = live as Live.Rows
            (users as? Live.Rows)?.items to (orgRows.items.firstOrNull() ?: JsonObject(emptyMap()))
        }
            .distinctUntilChanged()
            .flatMapLatest { (users, orgDoc) -> if (users == null) flowOf(RosterPay(RosterPayProfiles.RulesUnavailable)) else rosterPay(users, orgDoc) }
            .onStart { emit(RosterPay(RosterPayProfiles.Loading)) }
            .distinctUntilChanged()

    /**
     * What the two async notices wait for; [roster] the organisation's users (`rosterPeople`'s input for the same-email ids of the user type notice), null until
     * everybody on it has been asked for ([wholeUsers]).
     */
    private data class Notices(
        val members: MembersRead,
        val pay: RosterPay,
        val roster: List<JsonObject>?,
    )

    /**
     * The organisation's users once everybody `members` names has been asked for ([OrganizationData.wholeRoster]), null
     * until then: from a list that may still lack somebody, a person whose entry is under a second document on their
     * email would be named on the user type notice for a moment (known issue #392). Admins only, as the notice is.
     */
    private val wholeUsers: Flow<List<JsonObject>?> =
        if (session.permissionLevel != ADMIN_LEVEL) flowOf(null)
        else org.wholeRoster.map { (it as? Live.Rows)?.items }.onStart { emit(null) }.distinctUntilChanged()

    // Starts with both notices loading, so the lists never wait for the organisation document or the pay profiles.
    private val notices: Flow<Notices> = combine(members, noticePay, wholeUsers) { m, p, users -> Notices(m, p, users) }
        .onStart { emit(Notices(MembersRead.Unread, RosterPay(RosterPayProfiles.Loading), null)) }

    val people: Flow<PeopleState> = combine(lists, notices) { state, n -> state to n }
        .mapLatestAgain(org.asked, ::noticeMissing) { (state, n) ->
            if (state is PeopleState.Ready) state.copy(accountTypeSync = accountTypeSyncNotice.notice(state, n.members, n.roster), payRate = payRate(state, n)) else state
        }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The Manage users notices say "Couldn't load the rules — try again" by themselves, over lists that stand. */
    private fun noticeMissing(state: PeopleState): Boolean =
        state is PeopleState.Ready && (state.accountTypeSync == AccountTypeSyncNotice.RulesUnavailable || state.payRate == PayRateNotice.RulesUnavailable)

    /**
     * Whose password reset email the viewer may send from their row on Manage Users (iOS `ManageUserRowView.keyActionButton`),
     * by users id: somebody on the lists with a login who has set a password, whom `editUserAccess(...).canEdit` lets the
     * viewer edit, as Edit user's "Send password reset". Nobody before the organisation is read or without a rulebook
     * answer, which is asked for again as [lists] is.
     */
    val passwordResettable: Flow<Set<String>> = mayEmail { ready ->
        KINDS.flatMap { ready.lists[it].orEmpty() }.filter { it.ghostBadge.isEmpty() && it.passwordSet }
    }

    /**
     * Whose sign-up email the viewer may send again from their row (iOS `ManageUserRowView.signUpActionButton`), by users id:
     * for an administrator, a manager or an operative who has not set a password, whom `editUserAccess(...).canEdit` lets them
     * edit. Somebody given app access has no login until they accept, but an email and an invitation ("No app login · Invited",
     * `isGhostInvited`): they have it too, as on the iPhone, and nowhere else, since Edit user has no such row for them there
     * either (known issue #886 (6)). Edit user offers it to whoever may edit the person, an Operatives manager too. Asked as
     * [passwordResettable] is.
     */
    val signUpResendable: Flow<Set<String>> = mayEmail { ready ->
        if (!ready.viewerIsAdmin) emptyList() else listOf(MANAGERS, OPERATIVES).flatMap { ready.lists[it].orEmpty() }.filterNot { it.passwordSet }
    }

    private val RosterRow.passwordSet: Boolean get() = (person["passwordSet"] as? JsonPrimitive)?.content == "true"

    /** Those of [chosen] with an email whom the viewer may edit; nobody until it is known. */
    private fun mayEmail(chosen: (PeopleState.Ready) -> List<RosterRow>): Flow<Set<String>> =
        combine(lists, storedDocuments, organizationDocument) { state, stored, live -> Triple(state, stored, live) }
            .mapLatestAgain(org.asked, { it == null }) { (state, stored, live) -> mayEmail(state, stored, live, chosen) }
            .map { it.orEmpty() }
            .distinctUntilChanged()

    /** Null: the rulebook gave no answer. */
    private suspend fun mayEmail(state: PeopleState, stored: List<StoredDocument>, organization: Live, chosen: (PeopleState.Ready) -> List<RosterRow>): Set<String>? {
        val ready = state as? PeopleState.Ready ?: return emptySet()
        val company = (organization as? Live.Rows)?.items?.firstOrNull() ?: return emptySet()
        val withEmail = chosen(ready).filterNot { it.person.text("email").isNullOrBlank() }.mapNotNull { it.person.text("id") }.toSet()
        val people = stored.filter { it.id in withEmail }.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        val may = engine.mayEditUsers(viewer, people, company.text("creatorUserId"), session.organizationId) ?: return null
        val editable = people.filterIndexed { index, _ -> may[index] }
        // Whether the security rules take the viewer's changes is about the viewer, the same for each of them: asked once.
        val access = engine.editUserAccessHere(viewer, editable.firstOrNull() ?: return emptySet(), company.text("creatorUserId"), session.organizationId) ?: return null
        return if (access.canEdit) editable.mapNotNull { it.text("id") }.toSet() else emptySet()
    }

    /** The active people on the lists, in list order (as iOS `rosterListed(organizationUsers, segment: .active)`). */
    private fun activePeople(ready: PeopleState.Ready): List<JsonObject> =
        KINDS.flatMap { ready.lists[it].orEmpty() }.filter { it.segment == SEGMENT_ACTIVE }.map { it.person }.distinctBy { it.text("id") }

    /**
     * iOS `ManageUsersView.usersMissingPayRate`: admins only; the active people on the lists, with the pay this company gives
     * them, through `organizationUsersMissingPayRate`. Kotlin decides nothing ([PayRateNoticeBuilder]).
     */
    private suspend fun payRate(ready: PeopleState.Ready, n: Notices): PayRateNotice {
        if (!ready.viewerIsAdmin) return PayRateNotice.Hidden
        return payRateNotice.notice(activePeople(ready), n.pay.profiles, n.pay.visitors)
    }

    private suspend fun buildPeople(users: Live, claims: Claims, roster: StoredRoster): PeopleState {
        val stored = roster.rows.documents.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        if (users is Live.RulesUnavailable) return PeopleState.RulesUnavailable
        users as Live.Rows
        val unavailable = PeopleState.RulesUnavailable
        val lists = KINDS.associateWith { kind ->
            val listed = engine.rosterListFor(kind, users.items, claims.emails) ?: return unavailable
            val segments = engine.rosterSegments(listed) ?: return unavailable
            val badges = engine.ghostBadgeLabels(listed) ?: return unavailable
            val trades = engine.staffTradeLabels(listed) ?: return unavailable
            listed.indices.map { RosterRow(listed[it], segments[it], badges[it], trades[it]) }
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
            unread = users.notRead(),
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
                is PayKey.Read -> payProfile(key.ids, key.visitor)
            }
        }
        val sources: List<Flow<Any?>> = listOf(org.users, org.operatives, organizationDocument, privatePay, profile, waited())
        return combine(sources) { it.toList() }
            .mapLatest { values -> buildPerson(id, values) }
            .startedAgain(org.asked) { it == PersonState.RulesUnavailable }
            .distinctUntilChanged()
    }

    /** What the pay-profile read depends on. */
    private sealed interface PayKey {
        /** Not read: no such person, their pay is on their account (`payKeptInCompanyProfile`), or the viewer may not see it. */
        data object None : PayKey
        data object Waiting : PayKey
        data object RulesUnavailable : PayKey
        data class Read(val ids: List<String>, val visitor: Boolean) : PayKey
    }

    private suspend fun payKey(id: String, users: Live?, switch: Any?): PayKey {
        if (users is Live.RulesUnavailable) return PayKey.RulesUnavailable
        val rows = users as? Live.Rows ?: return PayKey.None
        val subject = rows.items.firstOrNull { it.text("id") == id } ?: return PayKey.None
        if (switch == Waiting) return PayKey.Waiting
        val own = ownCompanyOf(session, subject)
        // Their pay is on this company's profile with the switch off too when their own company is another one (1.189.0).
        val kept = engine.payKeptInCompanyProfile(session.organizationId, own, switch as? Boolean ?: return PayKey.RulesUnavailable)
        return when (if (kept == true) engine.canViewPersonPay(session.user, subject, rows.items, "profile") else kept) {
            null -> PayKey.RulesUnavailable
            false -> PayKey.None
            true -> PayKey.Read(
                (listOfNotNull(subject.text("id")) + ((subject["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()))
                    .filter { it.isNotBlank() }.distinct(),
                visitor = engine.ownCompanyIsAnother(session.organizationId, own) ?: return PayKey.RulesUnavailable,
            )
        }
    }

    private sealed interface PayProfileRead {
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
     * `payProfiles/{id}`, else of a `formerUserIds` id (iOS `payEditorRecord`), live ([listenPayProfiles]: a refusal
     * under an old login means none is stored there); read only when the viewer may see the pay. In order, the first
     * document found, the phone's copy of it included. An id with no document that failed, or that the server has not
     * answered for within [waitMs], is [PayProfileRead.NotLoaded]: an older profile never stands in for it (as
     * [payProfileAnswer]). The listener stays open, so the pay shows once the server answers.
     *
     * [visitor]: their own company is another one. Refused under their current login is then that this viewer may not see their
     * pay here, a copy the phone still holds included, and not a read that failed (1.189.0).
     */
    private fun payProfile(ids: List<String>, visitor: Boolean): Flow<PayProfileRead> = flow {
        val paths = ids.map { pid -> engine.payProfilePath(session.organizationId, pid) ?: run { emit(PayProfileRead.RulesUnavailable); return@flow } }
        if (paths.isEmpty()) { emit(PayProfileRead.Read(null)); return@flow }
        emit(PayProfileRead.Loading)
        combine(listener.listenPayProfiles(paths), waited()) { answers, waited -> answers to waited }.collect { (answers, waited) ->
            for ((index, rows) in answers.withIndex()) {
                if (visitor && index == 0 && rows.refused) { emit(PayProfileRead.NotLoaded(offline = false, refused = true)); return@collect }
                val doc = rows.documents.firstOrNull()
                if (doc != null) {
                    emit(engine.parsePayProfileDocument(ids[index], doc.data)?.let { PayProfileRead.Read(it) } ?: PayProfileRead.RulesUnavailable)
                    return@collect
                }
                // A failure is asked first: the listener reports it as "from the phone's copy" too.
                if (rows.failedSources > 0) { emit(PayProfileRead.NotLoaded(offline = false)); return@collect }
                if (rows.fromCache) { emit(if (waited) PayProfileRead.NotLoaded(offline = true) else PayProfileRead.Loading); return@collect }
            }
            emit(PayProfileRead.Read(null))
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

        var paySource: PaySource? = null
        // Whose account it is (P811): another company's pay is not this one's, and this one's is on its own profile of them,
        // `privatePay` on or off (`payKeptInCompanyProfile`, 1.189.0).
        val own = ownCompanyOf(session, person)
        val visitor = engine.ownCompanyIsAnother(session.organizationId, own) ?: return unavailable
        val pay: ProfilePay = when {
            engine.canViewPersonPay(session.user, person, users.items, "profile") ?: return unavailable -> {
                val switch = if (privatePay == Waiting) null else privatePay as? Boolean ?: return unavailable
                val kept = engine.payKeptInCompanyProfile(session.organizationId, own, switch == true) ?: return unavailable
                if (switch == null || profileRead is PayProfileRead.Loading) ProfilePay.Loading
                else if (kept && profileRead is PayProfileRead.NotLoaded) ProfilePay.NotLoaded
                // The switch has just come on and the profile is not asked for yet: never the shared document's blank.
                else if (kept && profileRead is PayProfileRead.NotRead) ProfilePay.Loading
                else {
                    val profile = (profileRead as? PayProfileRead.Read)?.profile
                    paySource = PaySource(profile, kept)
                    val shown = engine.payEditorStartingValues(namingOwnCompany(person, own), profile, kept, session.organizationId) ?: return unavailable
                    val stored = shown["pay"] as? JsonObject ?: return unavailable
                    // The rate is the rulebook's `rate` (it picks the day or hourly rate by the basis); the basis only
                    // chooses the label.
                    val basis = if (stored.text("payBasis") == "hourly") "hourly" else "day"
                    val amount = shown.number("rate")
                    val currency = engine.resolveOrganizationCurrency(orgDoc.items.firstOrNull()) ?: return unavailable
                    val notChosen = engine.employmentTypeNotChosen(session.organizationId, own, shown.text("employmentType")) ?: return unavailable
                    ProfilePay.Shown(
                        employmentType = engine.normalizeEmploymentType(shown.text("employmentType")) ?: return unavailable,
                        basis = basis,
                        rate = amount?.let { engine.formatMoney(it, currency) ?: return unavailable },
                        typeNotSet = if (notChosen) engine.employmentTypeNotSetLabel() ?: return unavailable else null,
                        rateNotSet = if (visitor && amount == null) engine.rateNotSetText() ?: return unavailable else null,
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
            trade = engine.staffTradeLabel(person.text("tradeTypePreset"), person.text("tradeTypeCustom")) ?: return unavailable,
            lineManager = engine.lineManagerSummaryLabel(person, users.items) ?: return unavailable,
            pay = pay,
            qualifications = qualifications(person, users.items, operatives.items, zone),
            fromCache = lists.any { (it as Live.Rows).fromCache },
            failedSources = lists.sumOf { (it as Live.Rows).failedSources },
            offline = lists.any { (it as Live.Rows).failedSources > 0 } ||
                (waited && lists.any { (it as Live.Rows).fromCache }) ||
                (profileRead as? PayProfileRead.NotLoaded)?.offline == true,
            photoUrl = engine.safeExternalUrl(person.text("profilePhotoURL"))?.value,
            paySource = paySource,
            payUnread = when {
                !visitor || pay != ProfilePay.NotLoaded -> null
                (profileRead as? PayProfileRead.NotLoaded)?.refused == true -> OtherCompanyPayUnread.Refused
                else -> OtherCompanyPayUnread.Failed
            },
        )
    }

    /** iOS `PersonQualifications.rows`: the person's rows, their qualifications, and the Warnings expiry rule's tone. */
    private suspend fun qualifications(person: JsonObject, users: List<JsonObject>, operatives: List<JsonObject>, zone: String): List<ProfileQualification>? {
        val input = StaffRecordInput.of(engine, users, operatives) ?: return null
        val ids = engine.operativeRowsForPerson(StaffRecordInput.person(person), input.operatives, input.roster)?.mapNotNull { it.text("id") }?.toSet() ?: return null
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
        const val MANAGERS = "managers"
        const val OPERATIVES = "operatives"
        val KINDS = listOf("admins", MANAGERS, OPERATIVES)

        /** The `rosterSegment` answer for the Active segment (iOS `UserRosterSegment.active.canonicalSegment`). */
        const val SEGMENT_ACTIVE = "active"

        /** The `permissionLevelOf` answer for an admin (the session's `permissionLevel`). */
        const val ADMIN_LEVEL = "admin"
        const val PROFILE_ROW_ID = "profile"

        /** iOS `FirebaseBackend` organisation claim set: `organizations/{org}/userEmails` (document ids are the claimed addresses). */
        const val CLAIMS_COLLECTION = "userEmails"
    }
}
