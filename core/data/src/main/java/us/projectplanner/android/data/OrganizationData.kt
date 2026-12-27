package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.KeptReads
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.bookingLoadStart
import us.projectplanner.android.rulebook.bookingQueryPlan
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.jobQueryPlan
import us.projectplanner.android.rulebook.jobReadIds
import us.projectplanner.android.rulebook.leaveQueryPlan
import us.projectplanner.android.rulebook.memberLineManagersCollection
import us.projectplanner.android.rulebook.memberNamesCollection
import us.projectplanner.android.rulebook.membershipTogglesHeld
import us.projectplanner.android.rulebook.operativeOwnLeaveEnabled
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.formerLoginReadIds
import us.projectplanner.android.rulebook.ownDocumentCountsIn
import us.projectplanner.android.rulebook.ownReadIdsForAccount
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseClients
import us.projectplanner.android.rulebook.parseFormerPeople
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseManagers
import us.projectplanner.android.rulebook.parseOperatives
import us.projectplanner.android.rulebook.parseSubcontractorBookings
import us.projectplanner.android.rulebook.parseSubcontractors
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.isActiveHere
import us.projectplanner.android.rulebook.ownStaffRows
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.withMemberNames
import us.projectplanner.android.rulebook.withOrganizationLineManagers
import us.projectplanner.android.rulebook.workDocuments
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** A live list read through a rulebook reader. */
sealed interface Live {
    /** The engine had no answer for the plan or the reader: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : Live

    data class Rows(
        val items: List<JsonObject>,
        /** Not every source has answered from the server yet. */
        val fromCache: Boolean,
        /** Sources that failed and are retrying: the offline "Last updated" state. */
        val failedSources: Int,
        /**
         * The documents as stored ([FirestoreJson.document]), for the lists a screen edits from (the labour, manager
         * schedule and subcontractor bookings: Edit booking's `EditableBooking`, iOS `RowDocuments`), and the projects then
         * the small works, for the job type names still on them (`jobTypesRecoveredFromJobs`). Empty for every other list.
         */
        val stored: List<StoredDocument> = emptyList(),
        /**
         * For the booking lists only: the download these rows came from (`bookingLoadStart`'s start; `From(null)` is the
         * whole collection). Null for every other list. Lets a screen tell rows that cover the days it asked for from
         * the earlier download still shown while the new one starts. [OrganizationData.jobs] carries it too where the
         * bookings name the jobs (an operative's): a job of an earlier day is not among them. Null when it lists every job.
         */
        val window: DownloadStart.From? = null,
        /**
         * [PlannedRows.serverAnswered]: every source has had a server answer since it attached, or failed. False: these
         * are only the rows this phone has saved. Unlike [fromCache], this phone's own unsent change does not turn it off.
         * Carried by the lists made by `read` (the booking lists among them), the people and the jobs; a list built by hand
         * only has the default, which that unsent change does turn off.
         */
        val serverAnswered: Boolean = !fromCache,
        /** [PlannedRows.signalLost], for the lists made by `read` (the booking lists among them); false on any other. */
        val signalLost: Boolean = false,
        /**
         * For [OrganizationData.jobs] only: the small works documents left out of [items] because a project has their id
         * (older builds stored a job in both collections). The project stands for the job wherever it is looked up by id;
         * the Small works list and that small work's own pages still show it ([jobsOfKind]).
         */
        val twinSmallWorks: List<JsonObject> = emptyList(),
        /**
         * For [OrganizationData.jobs] and [OrganizationData.users]; false on every other list. Jobs: a list that names an
         * operative's jobs has said nothing yet, not even from this phone's copy, or names other jobs than the ones read here, or
         * the document of a job it names has said nothing yet. More jobs may come, so a page must not say from these [items] that
         * there is no such job. [fromCache] is true with it. Users: somebody the users list does not give (a visiting member) has
         * not been asked for yet, or it is not known yet whether there is anybody ([OrganizationData.wholeRoster] waits for them);
         * [fromCache] does not say so.
         */
        val moreToCome: Boolean = false,
        /** [PlannedRows.everySourceSpoke], for the lists made by `read` (an operative's jobs are one source each); true on any other. */
        val everySourceSpoke: Boolean = true,
        /** [OrganizationData.users] only: people of this company whose account the server does not show to the person looking. */
        val hiddenIds: Set<String> = emptySet(),
    ) : Live {
        /**
         * [OrganizationData.jobs] only: the jobs of one collection, [kind] `projects` or `smallWorks`, as iOS
         * `ProjectStore.smallWorks` (`ProjectWorksMerge.smallWorksList`) and web's own list of each collection have them.
         */
        fun jobsOfKind(kind: String): List<JsonObject> =
            items.filter { it.text("collection") == kind } + if (kind == SMALL_WORKS) twinSmallWorks else emptyList()

        /**
         * [OrganizationData.jobs] only: [jobsOfKind], then the rest, for a page of a job of [kind] that looks its job up by
         * id: a small work whose id a project has too is found as the small work. Null: a page that knows no kind.
         */
        fun jobsKindFirst(kind: String?): List<JsonObject> = if (kind == null) items else jobsOfKind(kind) + items

        /**
         * [OrganizationData.jobs] only: every stored job, one in both collections twice, the project first (iOS
         * `projectStore.projects + projectStore.smallWorks`): for a rule that sorts them by kind itself. Never for a map by id.
         */
        val everyJob: List<JsonObject> get() = if (twinSmallWorks.isEmpty()) items else items + twinSmallWorks

        private companion object {
            const val SMALL_WORKS = "smallWorks"
        }
    }
}

/**
 * [OrganizationData.jobs] once every list that names a job, and every job it names, has said something
 * ([Live.Rows.moreToCome]): for one look-up by id, which must not miss a job still to be named or read.
 */
fun Flow<Live?>.everyJobNamed(): Flow<Live> = filterNotNull().filter { it !is Live.Rows || !it.moreToCome }

/** The signed-in person as every read plan takes them (`JobAccessViewer`), and their own booking ids. */
data class ReadViewer(
    /** `{ role, toggles, uid, ids, email }`. */
    val viewer: JsonObject,
    /**
     * `ownReadIdsForAccount` over the ids stored on the person's own users document, by the [enforcedReads] switch: what
     * `bookingQueryPlan` is given. The security rules accept exactly these (`callerOwnsBookingId`, for a booking's
     * `operativeId` and for a leave record's `userId` and `operativeId`), and one id they refuse refuses the whole query.
     */
    val ownBookingIds: List<String>,
    /** The users-document email, for `leaveQueryPlan`. */
    val email: String?,
    /** `securitySwitchOn(config, org, "enforcedReads")`. */
    val enforcedReads: Boolean,
    /** `operativeOwnLeaveEnabled(config, org)`. */
    val operativeOwnLeave: Boolean,
    /**
     * `bookingIdsForAccount` over every id the person goes by (`personIdSet` over the roster, a second users document on
     * their email included): for matching rows already read, never for a query.
     */
    val allOwnBookingIds: List<String> = ownBookingIds,
    /** As [ownBookingIds], by the [operativeOwnLeave] switch: what `leaveQueryPlan` is given. */
    val ownLeaveIds: List<String> = ownBookingIds,
    /**
     * As [ownBookingIds], without the email and the Operatives rows: what a manager site booking of theirs can be stored
     * under, so an operative also reads their days from when they were a manager (rulebook 1.183.0, §17; web
     * `readPlan.ts`). What `bookingQueryPlan` is given; null (tests only): it is not asked for them.
     */
    val ownManagerBookingIds: List<String>? = null,
    /**
     * `formerLoginReadIds` by the [enforcedReads] switch (rulebook 1.194.0, point 93): the logins from before that
     * [ownBookingIds] leaves out in another company. `bookingQueryPlan` reads each on its own, and a refused one is no bookings.
     */
    val formerLoginIds: List<String> = emptyList(),
)

/**
 * Everyone on the company's roster as stored ([rows]). [visitingIds]: those whose home is another company, by the
 * rulebook's answer ([personHere]). [whole]: it is everybody the server has, not the phone's copy or a list still coming in.
 */
data class StoredRoster(
    val rows: PlannedRows,
    val visitingIds: Set<String>,
    val whole: Boolean = false,
    /** By id, those of [visitingIds] of whom it is not known for certain whether they are active here ([StatusUnread]). */
    val statusUnread: Map<String, StatusUnread> = emptyMap(),
    /** The ids of those whose account was read and names no company (RULEBOOK §11, 1.197.0), as stored: worked out again on every read. */
    val namingNoCompany: Set<String> = emptySet(),
    /** By id, the toggles stored for each whose account does not name this company ([PersonHere.togglesHeld]), where they were read. */
    val togglesHeld: Map<String, JsonObject> = emptyMap(),
) {
    /** Everyone as a row with their `id`, and with `accountNamesNoCompany` for [namingNoCompany]: what [SuperAdminTransferring] and Change user type take. */
    fun people(): List<JsonObject> = rows.documents.map { namingNoCompany(JsonObject(it.data + ("id" to JsonPrimitive(it.id))), none = it.id in namingNoCompany) }
}

/**
 * Whether somebody of another company is active here could not be read, or has not been yet: what [RulebookEngine.isActiveHere]
 * was asked without. [fromCache] and [failedSources] as [PlannedRows] has them.
 */
data class StatusUnread(val fromCache: Boolean, val failedSources: Int)

/** Where the viewer is. */
sealed interface ViewerState {
    data object Loading : ViewerState
    data object RulesUnavailable : ViewerState
    data class Ready(val viewer: ReadViewer) : ViewerState
}

/** `bookingLoadStart`'s answer as a Firestore bound: null [fromMs] downloads the whole collection. */
sealed interface DownloadStart {
    data object Loading : DownloadStart
    data object RulesUnavailable : DownloadStart
    data class From(val fromMs: Long?) : DownloadStart
}

/**
 * The open organisation's data, live, read the way iOS `FirebaseBackend` and web `subscribeOrgPlan` read it: every
 * query from a rulebook plan (`jobQueryPlan`, `bookingQueryPlan`, `leaveQueryPlan`), every document through a rulebook
 * reader (`parse*Document`). No screen decides what to read.
 *
 * Built once per session (the organisation never changes under it: a switch makes a new [Session] and a new one of
 * these). The lists are shared while anyone collects them and stop 5 s after the last collector goes.
 *
 * @param platformConfig `platformConfig/app`, for the security switches (null: unread, so both switches are off,
 *   which the rulebook's switch functions answer for themselves).
 * @param neededDayKeys the days the screens need bookings for (`YYYY-MM-DD`, organisation days); `bookingLoadStart`
 *   decides where the booking download starts and whether it must restart earlier.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationData(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    platformConfig: Flow<JsonObject?>,
    neededDayKeys: Flow<List<String>>,
    private val scope: CoroutineScope,
    /** The clock for "today" (tests pass a fixed one). */
    nowMs: () -> Long = System::currentTimeMillis,
    /** The server answered with the labour or manager schedule bookings (iOS `BookingStore`, `ManagerScheduleStore`: `markSynced`). */
    private val onBookingsFromServer: () -> Unit = {},
    /** Where the lists are compared, and their documents laid out for the readers: away from the main thread in the app, where [scope] runs. */
    private val readsOn: CoroutineContext = EmptyCoroutineContext,
) {
    private val org = session.organizationId
    private val zone = session.timeZone
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private fun all(collection: String) = listOf<PlannedQuery>(PlannedQuery.All(collection))

    /** Retry and pull to refresh ([ReadRetries]), for a page's own rulebook questions ([mapLatestAgain]). */
    val asked: Flow<Unit>? = listener.retryAsks

    /** Puts the viewer and the read plans to the rulebook again on each ask; the same answer changes nothing. */
    private val askRounds: Flow<Int> = listener.askRounds()

    /**
     * `securitySwitchOn(config, org, "privatePay")`, and true while `platformConfig/app` has not been read, as My Profile
     * passes it ([AccountData]; iOS `SecuritySwitchContext.privatePay || !hasRead`: no pay key is written onto a roster
     * row before the switch is known). Null: no answer.
     */
    val privatePay: Flow<Boolean?> = platformConfig.onStart { emit(null) }
        .map { cfg -> if (cfg == null) true else engine.securitySwitchOn(cfg, org, "privatePay") }
        .distinctUntilChanged()

    /**
     * What each of these listeners holds, for the data check (RULEBOOK §27, [DataParityMonitor]), and the way to reload
     * one. Every list is recorded under its collection name.
     */
    val parity = DataParityLedger()

    /**
     * A plan's rows, live, through [parity] when the plan reads one collection. [notesReader]: the reader's kept ids are
     * noted for the data check (projects and small works, as iOS passes its store's list). [refuseUnread]: the lists
     * whose iOS store passes `rowCount` to `LiveSnapshotMerge.apply` ([readLive]).
     */
    private fun read(
        queries: List<PlannedQuery>?,
        dateFromMs: Long? = null,
        keepStored: Boolean = false,
        notesReader: Boolean = false,
        refuseUnread: Boolean = false,
        parse: suspend (List<StoredDocument>) -> List<JsonObject>?,
    ): Flow<Live> {
        if (queries == null) return flowOf(Live.RulesUnavailable)
        val key = queries.map { it.collection }.distinct().singleOrNull()
        val source = if (key == null) listener.listen(org, queries, dateFromMs)
        else parity.track(key, ParityQuery.Plan(org, queries, dateFromMs)) { listener.listen(org, queries, dateFromMs) }
        return source
            .distinctUntilChanged()
            .readAgain(listener.retryAsks) { snapshots ->
                snapshots.readLive(
                    refuseUnread = refuseUnread,
                    rowCount = { LiveSnapshotMerge.readableRowCount(engine, it.map(StoredDocument::id)) },
                    parse = parse,
                ) { rows, items ->
                    if (notesReader && key != null) parity.noteReader(key, rows.documents.map { it.id }, items.mapNotNull { it.text("id") })
                    Live.Rows(
                        items, rows.fromCache, rows.failedSources, if (keepStored) rows.documents else emptyList(),
                        serverAnswered = rows.serverAnswered, signalLost = rows.signalLost, everySourceSpoke = rows.everySourceSpoke,
                    )
                }
            }
            .distinctUntilChanged()
            // Comparing a large company's list with the one before is work too, at every save (known issue #1734).
            .flowOn(readsOn)
    }

    // MARK: What the readers answered, kept while a document stays as it is ([KeptReads], known issue #1420)

    private val readOperatives = KeptReads()
    private val readManagers = KeptReads()
    private val readUsers = KeptReads()
    private val readBookings = KeptReads()
    private val readManagerBookings = KeptReads()
    private val readSubcontractorBookings = KeptReads()
    private val readProjects = KeptReads()
    private val readSmallWorks = KeptReads()

    // MARK: Lists every staff member reads whole (iOS OperativeStore, ManagerStore, SubcontractorStore, UserStore)

    // A reader that turns a non-empty snapshot into no record keeps the list held (iOS OperativeStore.swift:322-328 and
    // :344-350, SubcontractorStore.swift:55).
    // The stored documents are kept too: a booking save files a new booking under the login account through them
    // (`bookingPersonIdForWrite`'s context, iOS `BookingPersonIdContext`; Schedule booking, S5).
    val operatives: Flow<Live> = read(all("operatives"), keepStored = true, refuseUnread = true) { engine.parseOperatives(it, zone, readOperatives) }.shareIn(scope, sharing, 1)
    val managers: Flow<Live> = read(all("managers"), refuseUnread = true) { engine.parseManagers(it, readManagers) }.shareIn(scope, sharing, 1)
    /** Kept as stored too: a firm's Insurance and RAMS documents are read from it (`parseSubcontractorDocuments`, wave 6 slice 4a). */
    val subcontractors: Flow<Live> = read(all("subcontractors"), keepStored = true, refuseUnread = true) { engine.parseSubcontractors(it) }.shareIn(scope, sharing, 1)

    /**
     * The organisation's clients (`parseClientDocument`), one listener for the session, as iOS `ProjectStore.clients`:
     * the Clients pages, the job form and the More sheet's "N on file" share it. Recorded for the data check (RULEBOOK
     * §27). Client documents that arrived but none could be read keep the clients held (iOS ProjectStore.swift:564-568
     * passes `rowCount`; known issue #85).
     */
    val clients: Flow<Live> = read(all("clients"), refuseUnread = true) { engine.parseClients(it) }.shareIn(scope, sharing, 1)

    /** The organisation's leave defaults map, or null when it stores none (a value, so "no map" is told from "no document"). */
    private data class LeaveDefaultsMap(val map: JsonObject?)

    /**
     * The organisation's `annualLeaveDefaults` map (the document's top-level field, as stored), for the users reader:
     * the session's copy first, then the live organisation document's (iOS `OrganizationRulebookContext.annualLeaveDefaults`,
     * updated from `currentOrganization`). A snapshot with no document (missing, refused, or nothing cached yet) keeps the
     * last map, as iOS keeps `currentOrganization`. Known issue #119.
     */
    private val leaveDefaults: Flow<LeaveDefaultsMap> = listener.listenOrganization(org)
        .map { rows -> rows.documents.firstOrNull()?.let { LeaveDefaultsMap(organizationAnnualLeaveDefaultsMap(it.data)) } }
        .filterNotNull()
        .onStart { emit(LeaveDefaultsMap(session.annualLeaveDefaults)) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /**
     * This company's own names for its people (`organizations/{orgId}/memberNames`, RULEBOOK §11 "Names per organisation"),
     * as stored; null while there are none. The roster never waits for them: until they are read, or while the read is
     * refused, people have the name on their users document, as iOS `UserStore.listenToMemberNames`.
     */
    private val memberNames: Flow<List<StoredDocument>?> = flow {
        emit(null)
        val collection = listener.answerOnAsk { engine.memberNamesCollection() } ?: return@flow
        emitAll(listener.listen(org, all(collection)).map { rows -> rows.documents.ifEmpty { null } })
    }.distinctUntilChanged().shareIn(scope, sharing, 1)

    /**
     * This company's line managers for its visiting members (`organizations/{orgId}/memberLineManagers`, RULEBOOK §8, §11), as
     * stored; null until they are read, none while the read is refused, as iOS `UserStore.listenToMemberLineManagers`.
     */
    private val memberLineManagers: Flow<List<StoredDocument>?> = flow {
        val collection = listener.answerOnAsk { engine.memberLineManagersCollection() } ?: return@flow
        emitAll(listener.listen(org, all(collection)).map { rows -> rows.documents.takeIf { it.isNotEmpty() || rows.serverAnswered } })
    }.distinctUntilChanged()

    /**
     * This company's own details of the people whose own company is another one (`organizations/{orgId}/memberDetails`, RULEBOOK
     * §11, 1.195.0): one listener, asked for only while somebody visiting is on the roster. [MemberDetailsRead.Loading] at first,
     * so nobody waits for it; until it is read they are on the roster without a single one of these details.
     */
    private val memberDetails: Flow<MemberDetailsHeld> = MemberDetailsSource(engine, listener, org).all.shareIn(scope, sharing, 1)

    /** Whom the users list does not give ([who]; null: no answer), worked out from [ask]. */
    private data class UnlistedAnswer(val ask: UnlistedAsk, val who: UnlistedPeople?)

    /** [who], as this company has them ([people]; null: no answer); [whole] once each has been asked for. */
    private data class Unlisted(
        val who: UnlistedPeople?, val people: List<PersonHere>?, val whole: Boolean, val statusUnread: Map<String, StatusUnread> = emptyMap(),
        /** Reads of their status here that failed and are asked again (a refusal is an answer). */
        val failedSources: Int = 0,
        /** As [Visiting] has them. */
        val namingNoCompany: Set<String> = emptySet(),
        val hiddenIds: Set<String> = emptySet(),
    )

    /** The roster as read; [rows] null: the rulebook had no answer. [visitingIds], [whole]: as [StoredRoster] and [wholeRoster] say. */
    private data class RosterRead(
        val rows: PlannedRows?, val visitingIds: Set<String>, val whole: Boolean,
        /** [PersonHere.details] by id. */
        val details: Map<String, MemberDetailsRead> = emptyMap(),
        val statusUnread: Map<String, StatusUnread> = emptyMap(),
        /** As [StoredRoster] has them. */
        val namingNoCompany: Set<String> = emptySet(),
        val togglesHeld: Map<String, JsonObject> = emptyMap(),
        /** As [Visiting] has them. */
        val hiddenIds: Set<String> = emptySet(),
    )

    /**
     * [person] as this company has them. The signed-in person is as their session has them here (`organizationSessionUser`:
     * their membership's level and toggles, RULEBOOK §14); everybody else at the level and with the toggles of their
     * [membership] here, which only this company's admins and its creator may read, else at the level the company's `members`
     * gives ([personHere]). Null: no answer.
     */
    private suspend fun here(person: StoredDocument, unlisted: UnlistedPeople, membership: JsonObject?): PersonHere? =
        if (person.id == session.uid && session.otherCompany != null) {
            engine.sessionUserDocument(session, person.data)?.let { here ->
                val held = if (engine.ownDocumentCountsIn(org, person.data["organizationId"]) ?: return null) engine.togglesOnAccount(person.data, here, session.permissionLevel) ?: return null
                else session.otherCompany?.membership?.let { engine.membershipTogglesHeld(it) ?: return null }
                PersonHere(StoredDocument(person.id, here), visiting = true, togglesHeld = held)
            }
        } else {
            engine.personHere(org, person, unlisted.roles[person.id], unlisted.creatorUserId, membership)
        }

    /** This company's own Operatives and Managers entries and email claims, for whether somebody visiting is active here. */
    private data class StaffRead(val operatives: PlannedRows, val managers: PlannedRows, val claims: PlannedRows) {
        private val all get() = listOf(operatives, managers, claims)
        /** Null: each was read, if only from this phone's copy. */
        val unread: StatusUnread? = all.filter { it.documents.isEmpty() && (!it.serverAnswered || it.failedSources > 0) }.ifEmpty { null }
            ?.let { left -> StatusUnread(fromCache = left.any { it.fromCache }, failedSources = left.sumOf { it.failedSources }) }
        val whole: Boolean get() = all.all { it.documents.isNotEmpty() || it.serverAnswered }
    }

    /**
     * This company's email claims (`organizations/{orgId}/userEmails`) as stored: one listener for the session, while anybody asks
     * (whether somebody visiting is active here, the people lists' pending invitations, and [emailClaims]).
     */
    internal val emailClaimRows: Flow<PlannedRows> = flow { emitAll(listener.listen(org, all(STAFF_EMAIL_CLAIMS))) }.distinctUntilChanged().shareIn(scope, sharing, 1)

    /** Asked for only once somebody visiting has no membership to read. */
    private val staffHere: Flow<StaffRead> = flow {
        emitAll(combine(listener.listen(org, all(STAFF_OPERATIVES)), listener.listen(org, all(STAFF_MANAGERS)), emailClaimRows, ::StaffRead))
    }.distinctUntilChanged().shareIn(scope, sharing, 1)

    /**
     * [emailClaimRows] as the rules take them, from the server only: the phone's own copy may lack one or have an old one. Says
     * [CompanyClaims.Loading] at once, so no page waits for it, and while a read that failed is tried again. Once read they stay: a
     * later read that fails, or is on its way after a while in the background, never makes an entry that was found look as if
     * there were none. An operative's app does not ask for them here: the rule sends an operative without an entry to an admin all the same.
     */
    val emailClaims: StateFlow<CompanyClaims> =
        if (session.permissionLevel == "operative") MutableStateFlow(CompanyClaims.Unread).asStateFlow()
        else emailClaimRows.filter { it.serverAnswered && it.failedSources == 0 }
            .mapLatestAgain<PlannedRows, CompanyClaims>(listener.retryAsks, { it == CompanyClaims.RulesUnavailable }) { rows ->
                engine.emailClaimsOf(rows.documents)?.let { CompanyClaims.Read(it) } ?: CompanyClaims.RulesUnavailable
            }
            .stateIn(scope, sharing, CompanyClaims.Loading)

    /**
     * The visiting people as read ([people]; null: no answer) and [memberships], what was heard of each one's membership here, by
     * id. [namingNoCompany]: the ids of those whose account names no company ([accountsNamingNoCompany]). [hiddenIds]: of those
     * whose account the server refused, with nothing kept of it (web `rosterHiddenIds`).
     */
    private data class Visiting(
        val people: List<PersonHere>?, val memberships: Map<String, PlannedRows>, val whole: Boolean, val namingNoCompany: Set<String> = emptySet(),
        val hiddenIds: Set<String> = emptySet(),
    ) {
        /** Those whose status here is asked for: not the signed-in person ([uid]), whose session has it. */
        fun away(uid: String) = people.orEmpty().filter { it.visiting && it.document.id != uid }
        fun membership(person: PersonHere): JsonObject? = memberships[person.document.id]?.documents?.firstOrNull()?.data
    }

    /**
     * What each of [unlisted]'s own documents gives, live, with this company's line manager and their status here laid over
     * (`isActiveHere`; RULEBOOK §11, 1.191.0): the one on their account is their own company's. It is on their membership here,
     * which only this company's admins and its creator may read; for everybody else, and without one, this company's own entries
     * for them say it ([staffHere], `ownStaffRows`). Their details are this company's own too ([memberDetails]). Nobody is listed before each has answered. A read that failed leaves the
     * rule its answer without it, counts as failed for the page, and is noted ([StatusUnread]).
     */
    private fun listenTo(unlisted: UnlistedPeople, lineManagers: Flow<List<StoredDocument>?>, listed: Flow<PlannedRows>): Flow<Unlisted> {
        val noAnswer = Unlisted(unlisted, null, whole = true)
        val ids = unlisted.roles.keys.toList()
        val readable = if (session.permissionLevel == "admin" || unlisted.creatorUserId == session.uid) ids.filter { it != session.uid } else emptyList()
        val memberships: Flow<Map<String, PlannedRows>> = if (readable.isEmpty()) flowOf(emptyMap())
        else combine(readable.map { id -> listener.listenDocument("users/$id/orgMemberships/$org") }) { readable.zip(it.toList()).toMap() }
        return combine(combine(ids.map { id -> listener.listenDocument("users/$id") }) { it.toList() }, memberships) { answers, held ->
            val people = answers.mapNotNull { it.documents.firstOrNull() }.map { here(it, unlisted, held[it.id]?.documents?.firstOrNull()?.data) ?: return@combine Visiting(null, held, whole = true) }
            // What is kept of a read the server refused since, or that failed, says nothing of the account as it is now.
            val none = engine.accountsNamingNoCompany(answers.filter { !it.refused && it.failedSources == 0 }.flatMap { it.documents }) ?: return@combine Visiting(null, held, whole = true)
            Visiting(people, held, whole = answers.all { it.documents.isNotEmpty() || it.serverAnswered }, namingNoCompany = none, hiddenIds = ids.zip(answers.toList()).filter { (_, it) -> it.refused && it.documents.isEmpty() }.mapTo(LinkedHashSet()) { it.first })
        }.distinctUntilChanged().flatMapLatest { visiting ->
            val status = when {
                visiting.people == null -> flowOf(null)
                visiting.away(session.uid).all { visiting.membership(it) != null } -> flowOf(withStatus(unlisted, visiting, null, emptyList()))
                else -> combine(staffHere, listed.map { it.documents }.distinctUntilChanged()) { staff, own -> withStatus(unlisted, visiting, staff, own) }
            }
            val details = if (visiting.people.orEmpty().any { it.visiting }) memberDetails else flowOf(MemberDetailsHeld())
            combine(status, lineManagers, details) { read, records, held ->
                val people = read?.people ?: return@combine noAnswer
                val laid = engine.withOrganizationLineManagers(people.map { it.document }, org, records.orEmpty()) ?: return@combine noAnswer
                // Last of all, over the level and the pay of this company (RULEBOOK §11, 1.195.0).
                val here = engine.withMemberDetails(org, people.zip(laid) { person, document -> person.copy(document = document) }, held::of) ?: return@combine noAnswer
                read.copy(people = here, whole = read.whole && records != null)
            }
        }
    }

    /** [visiting] with whether each is active here in place of the status on their account. Null: no answer. */
    private suspend fun withStatus(unlisted: UnlistedPeople, visiting: Visiting, staff: StaffRead?, listed: List<StoredDocument>): Unlisted? {
        val people = visiting.people ?: return null
        val away = visiting.away(session.uid)
        val company = staff?.let { read ->
            // This company's own people: those who name it, and those here who name no company at all.
            val own = listed + people.filterNot { it.visiting }.map { it.document }
            engine.companyStaff(read.operatives.documents, read.managers.documents, own, read.claims.documents.takeIf { read.claims.failedSources == 0 || it.isNotEmpty() }) ?: return null
        }
        val unread = LinkedHashMap<String, StatusUnread>()
        var whole = visiting.whole
        val active = away.associate { person ->
            val id = person.document.id
            val membership = visiting.membership(person)
            val asked = visiting.memberships[id]
            if (membership == null) {
                val missed = asked?.takeIf { !it.serverAnswered || it.failedSources > 0 }?.let { StatusUnread(it.fromCache, it.failedSources) } ?: staff?.unread
                missed?.let { unread[id] = it }
                whole = whole && asked?.serverAnswered != false && staff?.whole != false
            }
            val rows = if (membership != null || company == null) emptyList() else engine.ownStaffRows(org, asStaffOf(org, person.document), company) ?: return null
            id to (engine.isActiveHere(org, JsonObject(person.document.data + ("id" to JsonPrimitive(id))), membership, rows.map { it.document.data }) ?: return null)
        }
        return Unlisted(
            unlisted,
            people.map { person ->
                val on = active[person.document.id] ?: return@map person
                person.copy(document = StoredDocument(person.document.id, JsonObject(person.document.data + ("isActive" to JsonPrimitive(on)))))
            },
            whole = whole,
            statusUnread = unread,
            failedSources = away.sumOf { visiting.memberships[it.document.id]?.takeUnless { read -> read.refused }?.failedSources ?: 0 } + (staff?.unread?.failedSources ?: 0),
            namingNoCompany = visiting.namingNoCompany,
            hiddenIds = visiting.hiddenIds,
        )
    }

    /** Null until its first value, so what is combined with it does not wait for it. */
    private fun <T> Flow<T>.orNullFirst(): Flow<T?> = onStart<T?> { emit(null) }

    /**
     * Everyone on the company's roster as stored: the users documents that name it, and, each read by its id, the people
     * who are on it though theirs does not (somebody in two companies who opened the other one last; RULEBOOK §1 "Anchored
     * people", known issue #594), at their level, with their line manager and their status here ([listenTo]). The pages never wait for them, and one the
     * server refuses or whose document is gone is left out, as on web. Whole only for the people listed and the company's
     * document as they now are: somebody who has just opened another company is off the users list and not yet asked for.
     */
    private val roster: Flow<RosterRead> = channelFlow {
        val listed = parity.track("users", ParityQuery.Users(org)) { listener.listenUsers(org) }
            .distinctUntilChanged()
            .shareIn(this, SharingStarted.Lazily, 1)
        val lineManagers = memberLineManagers.stateIn(this, SharingStarted.Eagerly, null)
        val organization = listener.listenOrganization(org).map { it.documents.firstOrNull()?.data }.filterNotNull().distinctUntilChanged()
            .shareIn(this, SharingStarted.Lazily, 1)
        val answers = combine(listed, organization) { rows, document -> unlistedAsk(rows.documents, document) }
            .mapLatestAgain(listener.retryAsks, { it.who == null }) { ask -> UnlistedAnswer(ask, engine.unlistedPeople(org, ask, session.uid)) }
            .distinctUntilChanged()
            .shareIn(this, SharingStarted.Lazily, 1)
        val others = answers.map { it.who }
            .distinctUntilChanged()
            .flatMapLatest { unlisted ->
                when {
                    unlisted == null -> flowOf(Unlisted(null, null, whole = true))
                    unlisted.roles.isEmpty() -> flowOf(Unlisted(unlisted, emptyList(), whole = true))
                    else -> listenTo(unlisted, lineManagers, listed)
                }
            }
            .onStart { emit(Unlisted(null, emptyList(), whole = false)) }
            .distinctUntilChanged()
        combine(listed, organization.orNullFirst(), answers.orNullFirst(), others) { rows, document, answer, unlisted ->
            val people = unlisted.people ?: return@combine RosterRead(null, emptySet(), whole = true)
            val ids = rows.documents.mapTo(HashSet()) { it.id.lowercase() }
            val added = people.filterNot { it.document.id.lowercase() in ids }
            RosterRead(
                if (added.isEmpty()) rows else rows.copy(documents = rows.documents + added.map { it.document }, failedSources = rows.failedSources + unlisted.failedSources),
                added.filter { it.visiting }.mapTo(LinkedHashSet()) { it.document.id },
                unlisted.whole && answer != null && document != null && answer.who == unlisted.who && answer.ask == unlistedAsk(rows.documents, document),
                added.mapNotNull { one -> one.details?.let { one.document.id to it } }.toMap(),
                unlisted.statusUnread.filterKeys { id -> added.any { it.document.id == id } },
                // Those listed were asked for by this company's id, so each of their accounts names it.
                added.map { it.document.id }.filterTo(LinkedHashSet()) { it in unlisted.namingNoCompany },
                added.mapNotNull { one -> one.togglesHeld?.let { one.document.id to it } }.toMap(),
                unlisted.hiddenIds.filterTo(LinkedHashSet()) { it.lowercase() !in ids },
            )
        }.distinctUntilChanged().collect { send(it) }
    }.shareIn(scope, sharing, 1)

    /**
     * Everyone on the roster as stored, for a page that reads [users] or [viewer] as well: nobody while the rulebook had no
     * answer, which those two say ([Live.RulesUnavailable]), so the page never waits for a list that is not coming.
     */
    val storedRoster: Flow<StoredRoster> = roster
        .map {
            val rows = it.rows ?: PlannedRows(emptyList(), fromCache = true, failedSources = 0)
            StoredRoster(rows, it.visitingIds, whole = it.whole && !rows.fromCache && rows.failedSources == 0, it.statusUnread, it.namingNoCompany, it.togglesHeld)
        }
        .distinctUntilChanged()

    /** One reading of the roster: the documents, whether they are [whole], the leave defaults and the company's own names. */
    private data class RosterInput(
        val rows: PlannedRows?, val whole: Boolean, val leaveDefaults: JsonObject?, val names: List<StoredDocument>?, val details: Map<String, MemberDetailsRead>,
        val namingNoCompany: Set<String>, val hiddenIds: Set<String>,
    )

    private fun people(documents: Flow<RosterRead>): Flow<Live> =
        combine(documents.distinctUntilChanged(), leaveDefaults, memberNames) { read, defaults, names -> RosterInput(read.rows, read.whole, defaults.map, names, read.details, read.namingNoCompany, read.hiddenIds) }
            .readAgain(listener.retryAsks) { snapshots ->
                // The same documents are not read again only because the last of the visiting members has been asked for.
                var last: Pair<RosterInput, List<JsonObject>>? = null
                snapshots.readLiveOf(
                    rowsOf = { it.rows ?: PlannedRows(emptyList(), fromCache = true, failedSources = 0) },
                    refuseUnread = true,
                    rowCount = { it.size },
                    parse = { input ->
                        last?.takeIf { (read, _) -> read.copy(whole = input.whole, hiddenIds = input.hiddenIds) == input }?.second ?: run {
                            val people = input.rows?.let { withContext(readsOn) { engine.parseUsers(it.documents, input.leaveDefaults, zone, readUsers) } }
                            val named = if (people == null || input.names == null) people else engine.withMemberNames(people, input.names)
                            named?.let { rows -> withDetailsReads(rows, input.details).map { namingNoCompany(it, none = it.text("id") in input.namingNoCompany) } }
                        }?.also { last = input to it }
                    },
                ) { input, items ->
                    Live.Rows(items, input.rows?.fromCache ?: true, input.rows?.failedSources ?: 0, serverAnswered = input.rows?.serverAnswered ?: false, moreToCome = !input.whole, hiddenIds = input.hiddenIds)
                }
            }
            .distinctUntilChanged()

    /**
     * The company's roster ([roster]; iOS `UserStore`), each person read by `parseUserDocument` with the
     * organisation's leave defaults ([leaveDefaults]) and named as this company names them ([memberNames],
     * `applyMemberNames`), so every page, list and notice shows that name. When the defaults change the roster is read
     * again, as iOS reads its users again on `.organizationAnnualLeaveDefaultsDidChange` (`FirebaseBackend`). People
     * documents that arrived but none could be read keep the roster held: iOS UserStore.swift:1373-1381, whose `rowCount`
     * is every roster document (no placeholder rule for people). Pages show it as it is; [Live.Rows.moreToCome] while somebody
     * visiting is still to be read, for what must not be decided without them. The row of somebody whose account names no
     * company says so (`accountNamesNoCompany`, [StoredRoster.namingNoCompany]).
     */
    val users: Flow<Live> = people(roster).shareIn(scope, sharing, 1)

    /**
     * [users], but nothing until each person the users list does not give has been asked for (read, refused or gone) and the
     * line managers of this company's visiting members have been read: for one answer, as who a notice goes to, where the
     * first list could still lack somebody.
     */
    val wholeRoster: Flow<Live> = people(roster.filter { it.whole })

    /**
     * The names kept of deleted people (`deletedPeople`, RULEBOOK §11 "Former people on old bookings"), for the pages that
     * name who was booked: "Former: Jane Smith" instead of "Unknown person". Read as web's `useFormerPeople`: only for
     * staff (`canScheduleOperatives`, web `canBookWork`; the security rules refuse anyone else), none until they are here,
     * and none when they cannot be read, so no page waits for them or stops without them. Null: the rulebook could not
     * read them. What it had no answer for is put to it again by Try again and a pull.
     */
    val formerPeople: Flow<List<JsonObject>?> = flow {
        emit(emptyList())
        if (listener.answerOnAsk { engine.canScheduleOperatives(session.userDocument) } != true) return@flow
        val collection = listener.answerOnAsk { engine.textConstant("DELETED_PEOPLE_COLLECTION") } ?: return@flow
        emitAll(
            listener.listen(org, listOf(PlannedQuery.All(collection)))
                .map { it.documents }
                .distinctUntilChanged()
                .mapLatestAgain(listener.retryAsks, { it == null }) { engine.parseFormerPeople(it) },
        )
    }.distinctUntilChanged().shareIn(scope, sharing, 1)

    // MARK: The viewer (iOS JobAccessContext)

    /**
     * Loading while the people lists load; RulesUnavailable when a list or a viewer rule had no answer. No plan is ever
     * made on a guess, and the screens can tell "still loading" from "Couldn't load the rules". Worked out again each time
     * the reads start again; until then who it was last stands ([answerStands]), and with it every list planned from it.
     */
    val viewer: Flow<ViewerState> = combine(users, operatives, platformConfig, askRounds) { users, operatives, config, _ ->
        if (users is Live.RulesUnavailable || operatives is Live.RulesUnavailable) return@combine ViewerState.RulesUnavailable
        users as Live.Rows
        operatives as Live.Rows
        buildViewer(users.items, operatives.items, config)?.let(ViewerState::Ready) ?: ViewerState.RulesUnavailable
    }.onStart { emit(ViewerState.Loading) }.answerStands(ViewerState.Loading) { it is ViewerState.Ready }.shareIn(scope, sharing, 1)

    private suspend fun buildViewer(roster: List<JsonObject>, operatives: List<JsonObject>, config: JsonObject?): ReadViewer? {
        val role = engine.taskViewerRole(session.userDocument) ?: return null
        val permissions = engine.effectivePermissions(session.userDocument) ?: return null
        // `parseUserDocument` has no same-email list, so the stored one is passed beside it.
        val person = JsonObject(session.user + mapOf(
            "id" to JsonPrimitive(session.uid),
            "sameEmailUserIds" to (session.userDocument["sameEmailUserIds"] as? JsonArray ?: JsonArray(emptyList())),
        ))
        // Every id the person goes by, any users document on their email included (`personIdSet` over the roster).
        val ids = engine.personIdSet(person, JsonArray(roster)) ?: return null
        // The ids their own users document stores and no others (`personIdSet` with no roster): their own, the logins
        // they had before (`formerUserIds`) and the second logins linked to them (`sameEmailUserIds`).
        val storedIds = engine.personIdSet(person, JsonArray(emptyList())) ?: return null
        val email = session.user.text("email")?.trim()?.ifEmpty { null }
        val rows = JsonArray(operatives.map { row ->
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
        })
        // The company their users document names. In another company the session's copy names the open one there, and
        // `organizationSessionUser` keeps their own beside it.
        val home = session.userDocument[if (session.otherCompany == null) "organizationId" else "homeOrganizationId"]
        fun account(aliasIds: List<String>) = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "email" to (email?.let(::JsonPrimitive) ?: JsonNull),
            "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to JsonArray(aliasIds.map(::JsonPrimitive)),
            "homeOrganizationId" to (home ?: JsonNull),
        ))
        val enforcedReads = engine.securitySwitchOn(config, org, "enforcedReads") ?: return null
        val operativeOwnLeave = engine.operativeOwnLeaveEnabled(config, org) ?: return null
        // The reads: the stored ids and the Operatives rows on their email. A second users document that is not linked is
        // left out, as web leaves it out (`ownReadIdsFor`): the rules refuse it (known issue #722, P721). Which of them
        // count in the open company is the rulebook's, by the switch that governs each read (known issue #730, P727).
        val own = engine.ownReadIdsForAccount(account(storedIds), rows, org, ownReadsOnly = enforcedReads) ?: return null
        val former = engine.formerLoginReadIds(account(storedIds), rows, org, ownReadsOnly = enforcedReads) ?: return null
        val ownLeave = engine.ownReadIdsForAccount(account(storedIds), rows, org, ownReadsOnly = operativeOwnLeave) ?: return null
        // A manager site booking is stored under an account, never under an Operatives row or an email (rulebook 1.183.0).
        val ownManager = engine.ownReadIdsForAccount(
            JsonObject(account(storedIds) + ("email" to JsonNull)), JsonArray(emptyList()), org, ownReadsOnly = enforcedReads,
        ) ?: return null
        val all = engine.bookingIdsForAccount(account(ids), rows) ?: return null
        val viewer = JsonObject(mapOf(
            "role" to role,
            "toggles" to JsonObject(mapOf(
                "projects" to JsonPrimitive(permissions.flag("projects") == true),
                "smallWorks" to JsonPrimitive(permissions.flag("smallWorks") == true),
            )),
            "uid" to JsonPrimitive(session.uid),
            "ids" to JsonArray(ids.map(::JsonPrimitive)),
            // The reader's matching key (`emailKey`: trimmed, lower case), as iOS `buildJobAccessViewer` passes it.
            "email" to (session.user.text("emailKey")?.ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull),
        ))
        return ReadViewer(
            viewer = viewer,
            ownBookingIds = own,
            email = email,
            enforcedReads = enforcedReads,
            operativeOwnLeave = operativeOwnLeave,
            allOwnBookingIds = all,
            ownLeaveIds = ownLeave,
            ownManagerBookingIds = ownManager,
            formerLoginIds = former,
        )
    }

    // MARK: Where the booking download starts (iOS noteScheduleNeedsDate)

    /** The organisation's today, moving on at its midnight (never the phone's zone). */
    private val today: Flow<String?> = organizationMidnights(engine, zone, nowMs)
        .map { now -> engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) }
        .distinctUntilChanged()

    /** Bumped by [retryDownloadStart]: the days needed are put to the rulebook again. */
    private val downloadStartAttempts = MutableStateFlow(0)

    private val downloadStartUnansweredState = MutableStateFlow(false)

    /**
     * True while the screens need a day the download does not hold and the rulebook gave no answer for where it should
     * start (`bookingLoadStart`, or `organizationDayStartMs` for its start): the earlier download stays, as on iOS
     * (`noteScheduleNeedsDate` leaves it as it is), but a screen waiting for that day can say "Couldn't load the rules —
     * try again" instead of loading for ever (known issue #97 a). False again once an answer comes.
     */
    val downloadStartUnanswered: StateFlow<Boolean> = downloadStartUnansweredState.asStateFlow()

    /** "Try again" for [downloadStartUnanswered]: asks `bookingLoadStart` again for the days the screens need. */
    fun retryDownloadStart() {
        downloadStartAttempts.update { it + 1 }
    }

    /** Set by [needWholeBookingHistory]. */
    private val wholeHistoryNeeded = MutableStateFlow(false)

    /**
     * A history screen is open (a job's Active users, or a list of the jobs an operative was ever booked on): the booking
     * download becomes the full archive (RULEBOOK §1 "history screens ask for the full archive"), as web's `loadBookings(…, { fullHistory: true })`. It stays whole for
     * the session, as a download never moves later. Asked again after an unanswered request (the page opened a second
     * time), the rulebook is asked again too, as [retryDownloadStart].
     */
    fun needWholeBookingHistory() {
        if (wholeHistoryNeeded.value && downloadStartUnanswered.value) retryDownloadStart()
        wholeHistoryNeeded.value = true
    }

    /**
     * `bookingLoadStart` over the days the screens need, and always today: a list (Projects, Small works) opened before
     * any day screen still gets its bookings, as on iOS, where the stores start from today. An empty list is skipped:
     * the download never starts unbounded by accident (the whole history is a separate, explicit request,
     * [needWholeBookingHistory]).
     *
     * Each time the reads start again the rulebook is asked again, with nothing downloaded yet, and its answer is what is
     * read. Until it answers the last start stands ([answerStands]), as the bookings downloaded from it do.
     */
    val downloadStart: Flow<DownloadStart> = flow {
        var loadedFrom: String? = null
        var started = false
        downloadStartUnansweredState.value = false
        emit(DownloadStart.Loading)
        combine(neededDayKeys, today, downloadStartAttempts, wholeHistoryNeeded, askRounds) { needed, today, attempt, whole, round ->
            Triple((needed + listOfNotNull(today)).distinct().sorted(), whole, attempt to round)
        }
            .distinctUntilChanged()
            .filter { (needed, whole, _) -> needed.isNotEmpty() || whole }
            .collect { (needed, whole, _) ->
            val start = engine.bookingLoadStart(loadedFrom, needed, fullHistory = whole)
            if (start == null) {
                if (!started) emit(DownloadStart.RulesUnavailable) else downloadStartUnansweredState.value = true
                return@collect
            }
            // The whole collection while the download starts at a day: a move back the rule's `reload` does not flag
            // (its full history answer is `{ startDayKey: null, reload: false }`).
            val toWhole = start.startDayKey == null && loadedFrom != null
            if (started && !start.reload && !toWhole) {
                downloadStartUnansweredState.value = false
                return@collect
            }
            val key = start.startDayKey
            val ms = if (key == null) null else engine.organizationDayStartMs(key, zone)
            if (key != null && ms == null) {
                if (!started) emit(DownloadStart.RulesUnavailable) else downloadStartUnansweredState.value = true
                return@collect
            }
            loadedFrom = key
            started = true
            downloadStartUnansweredState.value = false
            emit(DownloadStart.From(ms))
        }
    }.answerStands(DownloadStart.Loading) { it is DownloadStart.From }.shareIn(scope, sharing, 1)

    // MARK: Bookings (iOS BookingStore, ManagerScheduleStore, SubcontractorBookingStore)

    /** The booking plan and its start; null while loading; a null plan inside means the engine had no answer. */
    private val bookingPlan: Flow<Planned> = combine(viewer, downloadStart, askRounds) { viewer, start, _ ->
        when {
            viewer is ViewerState.RulesUnavailable || start is DownloadStart.RulesUnavailable -> Planned.RulesUnavailable
            viewer !is ViewerState.Ready || start !is DownloadStart.From -> Planned.Loading
            else -> viewer.viewer.let { engine.bookingQueryPlan(it.viewer, it.ownBookingIds, it.enforcedReads, it.ownManagerBookingIds, it.formerLoginIds) }
                ?.let { Planned.Ready(it, start.fromMs) } ?: Planned.RulesUnavailable
        }
    }.distinctUntilChanged()

    private sealed interface Planned {
        data object Loading : Planned
        data object RulesUnavailable : Planned
        data class Ready(val queries: List<PlannedQuery>, val dateFromMs: Long?) : Planned
    }

    /**
     * The rows of the plan's queries that pass [filter]. [heard] when the server has answered them all: never for a plan that
     * asks nothing (an operative's has no subcontractor bookings), as [PlannedListener] answers that by itself, offline too.
     */
    private fun Flow<Planned>.rows(
        filter: (PlannedQuery) -> Boolean,
        keepStored: Boolean = false,
        notesReader: Boolean = false,
        refuseUnread: Boolean = false,
        windowed: Boolean = false,
        heard: () -> Unit = {},
        parse: suspend (List<StoredDocument>) -> List<JsonObject>?,
    ): Flow<Live?> =
        flatMapLatest { planned ->
            when (planned) {
                Planned.Loading -> flowOf(null)
                Planned.RulesUnavailable -> flowOf(Live.RulesUnavailable)
                is Planned.Ready -> {
                    val queries = planned.queries.filter(filter)
                    read(queries, planned.dateFromMs, keepStored, notesReader, refuseUnread, parse)
                        .map { if (windowed && it is Live.Rows) it.copy(window = DownloadStart.From(planned.dateFromMs)) else it }
                        .onEach { if (queries.isNotEmpty() && it is Live.Rows && !it.fromCache && it.failedSources == 0) heard() }
                }
            }
        }

    private fun bookingsOf(
        collection: String,
        keepStored: Boolean = false,
        refuseUnread: Boolean = false,
        heard: () -> Unit = {},
        parse: suspend (List<StoredDocument>) -> List<JsonObject>?,
    ): Flow<Live?> =
        bookingPlan.rows({ it.collection == collection }, keepStored, refuseUnread = refuseUnread, windowed = true, heard = heard, parse = parse)
            .shareIn(scope, sharing, 1)

    /**
     * Labour, manager schedule and subcontractor bookings, with the stored documents (Edit booking). Null while loading.
     * Only subcontractor bookings keep the list when the reader makes nothing of a snapshot (iOS SubcontractorStore.swift:67);
     * iOS `BookingStore.liveBookingsMerge` and `ManagerScheduleStore` pass no `rowCount`.
     */
    val bookings: Flow<Live?> = bookingsOf("bookings", keepStored = true, heard = onBookingsFromServer) { engine.parseBookings(it, zone, readBookings) }
    val managerBookings: Flow<Live?> = bookingsOf("managerSiteBookings", keepStored = true, heard = onBookingsFromServer) { engine.parseManagerSiteBookings(it, zone, readManagerBookings) }
    val subcontractorBookings: Flow<Live?> = bookingsOf("subcontractorBookings", keepStored = true, refuseUnread = true) { engine.parseSubcontractorBookings(it, zone, readSubcontractorBookings) }

    // MARK: Tasks (iOS ProjectTaskStore: one store for the session)

    /**
     * The organisation's tasks (`organizationTasks`: the rulebook's `liveCollection("tasks")` register, each document
     * through `parseTaskDocument`), one listener for the session: Home's active count, the Projects and Small works
     * lists, the Tasks hub, a job's Tasks page, a task's page and the data check all share it (known issue #18), and
     * an operative's job reads are planned from it ([jobs], known issue #11). Each screen still asks the rulebook for its
     * own view of them. It ends with this [OrganizationData], so a sign-out or a company switch never keeps another
     * company's tasks.
     */
    val tasks: Flow<Live> = organizationTasks(engine, listener, session, parity).shareIn(scope, sharing, 1)

    // MARK: Jobs (iOS ProjectStore)

    /** Who [jobs] is read for, by `jobQueryPlan` itself: with no document id at all it still lists every job for staff. */
    private sealed interface JobReads {
        data object Loading : JobReads
        data object RulesUnavailable : JobReads
        data class EveryJob(val queries: List<PlannedQuery>) : JobReads

        /** Only the jobs somebody names: an operative, and an account with no staff role. */
        data object NamedJobs : JobReads
    }

    /** [reads], and what is still open about the lists that name the jobs: until each has answered, more jobs may come. */
    private data class JobPlan(
        val reads: Planned, val fromCache: Boolean = false, val failedSources: Int = 0, val moreToCome: Boolean = false,
        /** Where the bookings that name the jobs start ([Live.Rows.window]); null when they name none. */
        val window: DownloadStart.From? = null,
    )

    /** The jobs whose deadlines name the operative, as `settings/deadlineAssignments` keys them (their ids in capitals). */
    private val deadlineJobKeys: Flow<Live?> = operativeDeadlineJobIds(engine, listener, session, viewer, jobs = null)

    /**
     * What names an operative's jobs beside their bookings: the tasks and the deadlines, then the Operatives list and the
     * managers, by which `jobReadIds` knows a task as theirs. Each is null until it first answers, and keeps its last
     * answer after that, so a page opened again does not go through a shorter list first.
     */
    private val namingLists: List<StateFlow<Live?>> =
        listOf<Flow<Live?>>(tasks, deadlineJobKeys, operatives, managers, managerBookings).map { it.stateIn(scope, sharing, null) }

    /**
     * The reads of projects and small works, from `jobQueryPlan`. Staff list both collections, and the listeners restart only
     * when the plan itself changes, so not while bookings change. An operative reads the jobs they are on (RULEBOOK §21, P26;
     * known issue #11), all from `jobReadIds`, as web `jobDocumentIdsToRead`: the job of every booking, of the days they were
     * booked as a manager, and of the tasks and the deadlines that name them. The security rules let them read both: the whole
     * `tasks` collection and that one settings document, then each job by its own id.
     *
     * Waits for the bookings only: the jobs named so far are read at once, so Up next, My schedule and the person's own
     * timesheet never wait for the tasks. The list is not called whole before the others ([namingLists]) have answered too:
     * while one has said nothing the jobs say more may come ([Live.Rows.moreToCome], [Live.Rows.fromCache]), while one is
     * only this phone's copy they are not up to date, and one that failed, or had no rulebook answer, is a failed source.
     */
    private val jobPlan: Flow<JobPlan> = combine(viewer, askRounds) { viewer, _ ->
        when (viewer) {
            ViewerState.Loading -> JobReads.Loading
            ViewerState.RulesUnavailable -> JobReads.RulesUnavailable
            is ViewerState.Ready -> engine.jobQueryPlan(viewer.viewer.viewer, emptyList(), viewer.viewer.enforcedReads)
                ?.let { plan -> if (plan.any { it is PlannedQuery.All }) JobReads.EveryJob(plan) else JobReads.NamedJobs }
                ?: JobReads.RulesUnavailable
        }
    }.distinctUntilChanged().flatMapLatest { reads ->
        when (reads) {
            JobReads.Loading -> flowOf(JobPlan(Planned.Loading))
            JobReads.RulesUnavailable -> flowOf(JobPlan(Planned.RulesUnavailable))
            is JobReads.EveryJob -> bookings.map { rows ->
                JobPlan(when (rows) {
                    null -> Planned.Loading
                    Live.RulesUnavailable -> Planned.RulesUnavailable
                    is Live.Rows -> Planned.Ready(reads.queries, null)
                })
            }
            JobReads.NamedJobs -> namedJobPlan()
        }
    }.distinctUntilChanged().shareIn(scope, sharing, 1)

    private fun namedJobPlan(): Flow<JobPlan> = combine(viewer, bookings, combine(namingLists) { it.toList() }, askRounds) { viewer, bookings, naming, _ ->
        when {
            viewer is ViewerState.RulesUnavailable || bookings is Live.RulesUnavailable -> JobPlan(Planned.RulesUnavailable)
            viewer !is ViewerState.Ready || bookings !is Live.Rows -> JobPlan(Planned.Loading)
            else -> namedJobPlanOf(viewer.viewer, bookings, naming)
        }
    }

    /** [naming]: [namingLists], as far as each has answered. */
    private suspend fun namedJobPlanOf(viewer: ReadViewer, bookings: Live.Rows, naming: List<Live?>): JobPlan {
        val (tasks, deadlines, operatives, managers, managerDays) = naming.map { (it as? Live.Rows)?.items.orEmpty() }
        // The bookings are the viewer's own already (`bookingQueryPlan`): every one's job is read, a cancelled one's too, for
        // the pages that show it.
        val named = engine.jobReadIds(viewer.viewer, JsonObject(mapOf(
            "operatives" to JsonArray(operatives),
            "managers" to JsonArray(managers),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(managerDays),
            "tasks" to JsonArray(tasks),
            "deadlineJobIds" to JsonArray(deadlines.mapNotNull { it["id"] }),
        ))) ?: return JobPlan(Planned.RulesUnavailable)
        val queries = engine.jobQueryPlan(viewer.viewer, named, viewer.enforcedReads)
            ?: return JobPlan(Planned.RulesUnavailable)
        val answered = naming.filterIsInstance<Live.Rows>() + bookings
        val silent = naming.any { it == null }
        return JobPlan(
            Planned.Ready(queries, null),
            fromCache = silent || answered.any { !it.serverAnswered },
            failedSources = answered.sumOf { it.failedSources } + naming.count { it is Live.RulesUnavailable },
            moreToCome = silent || answered.any { !it.everySourceSpoke },
            window = answered.mapNotNull { it.window }.let { starts -> starts.firstOrNull { it.fromMs != null } ?: starts.firstOrNull() },
        )
    }

    private fun jobRows(reads: Planned, kind: String): Flow<Live?> =
        flowOf(reads).rows({ it.collection == kind }, keepStored = true, notesReader = true, refuseUnread = true) {
            engine.parseJobs(it, kind, zone, if (kind == "projects") readProjects else readSmallWorks)
        }

    /** The two lists `workDocuments` was last asked with, and its answer: asked again only when one of them changes. */
    private class JobsOnce(val projects: List<JsonObject>, val smallWorks: List<JsonObject>, val jobs: List<JsonObject>, val twins: List<JsonObject>)

    @Volatile private var jobsOnce: JobsOnce? = null

    /** `workDocuments` of both collections, and the small works it left out because a project has their id. Null: no answer. */
    private suspend fun onceEach(projects: List<JsonObject>, smallWorks: List<JsonObject>): JobsOnce? {
        jobsOnce?.takeIf { it.projects == projects && it.smallWorks == smallWorks }?.let { return it }
        val jobs = engine.workDocuments(projects, smallWorks) ?: return null
        val kept: MutableSet<JsonObject> = Collections.newSetFromMap(IdentityHashMap())
        kept += jobs
        // Asked on their own, the small works are each listed once and without a placeholder; mostly none is left out.
        val twins = if (smallWorks.all { it in kept }) emptyList() else {
            (engine.workDocuments(emptyList(), smallWorks) ?: return null).filterNot { it in kept }
        }
        return JobsOnce(projects, smallWorks, jobs, twins).also { jobsOnce = it }
    }

    /**
     * The organisation's jobs, each id once, projects first (`workDocuments`; iOS `ProjectStore.projects` through
     * `ProjectWorksMerge.uniqueWorks`): a job older builds stored in both collections under one id is the project, on every
     * page that looks a job up by id. Its small works document is in [Live.Rows.twinSmallWorks], for the Small works list
     * and its own pages. The rule runs once per change of either list. No answer: [Live.RulesUnavailable], asked again on
     * Retry. Each slice keeps its jobs when the reader makes nothing of a snapshot (iOS ProjectStore.swift:552, :685-691).
     * An operative's are the jobs of their bookings, tasks and deadlines ([jobPlan]): not all of them may be here while
     * [Live.Rows.moreToCome], [Live.Rows.fromCache] or [Live.Rows.failedSources] says so.
     */
    val jobs: Flow<Live?> = jobPlan.map { it.reads }.distinctUntilChanged()
        .flatMapLatest { reads ->
            // Null plan: the lists already name other jobs than the ones read here, and their own reads are about to start.
            // Those may start first: then a list that was whole stands as it is until they answer, which puts it right. The
            // first load has no whole list to leave standing.
            combine(jobRows(reads, "projects"), jobRows(reads, "smallWorks"), jobPlan) { a, b, plan -> Triple(a, b, plan.takeIf { it.reads == reads }) }
        }
        .mapLatestAgain(listener.retryAsks, { it is Live.RulesUnavailable }) { (a, b, plan) ->
            when {
                a is Live.RulesUnavailable || b is Live.RulesUnavailable -> Live.RulesUnavailable
                a is Live.Rows && b is Live.Rows -> onceEach(a.items, b.items)?.let { once ->
                    Live.Rows(
                        once.jobs,
                        fromCache = a.fromCache || b.fromCache || plan == null || plan.fromCache,
                        failedSources = a.failedSources + b.failedSources + (plan?.failedSources ?: 0),
                        serverAnswered = a.serverAnswered && b.serverAnswered && plan != null && !plan.fromCache,
                        stored = a.stored + b.stored,
                        twinSmallWorks = once.twins,
                        // A job's document gives a list as it comes, so the first one is a list without the others.
                        moreToCome = plan == null || plan.moreToCome || !a.everySourceSpoke || !b.everySourceSpoke,
                        window = plan?.window,
                    )
                } ?: Live.RulesUnavailable
                else -> null
            }
        }
        .distinctUntilChanged().shareIn(scope, sharing, 1)

    // MARK: Annual leave (iOS HolidayStore)

    /** `leaveQueryPlan`'s reads, with its own `readsEveryLeave` (null until it has answered). */
    private val leavePlan: Flow<Pair<Planned, Boolean?>> = combine(viewer, askRounds) { viewer, _ ->
        when (viewer) {
            ViewerState.Loading -> Planned.Loading to null
            ViewerState.RulesUnavailable -> Planned.RulesUnavailable to null
            is ViewerState.Ready -> engine.leaveQueryPlan(
                viewer.viewer.viewer, viewer.viewer.ownLeaveIds, viewer.viewer.email, viewer.viewer.operativeOwnLeave,
            )?.let { Planned.Ready(it.queries, null) to it.readsEveryLeave } ?: (Planned.RulesUnavailable to null)
        }
    }.distinctUntilChanged()

    /** Leave documents that arrived but none could be read keep the leave held (iOS HolidayStore.swift:452-460). */
    val leave: Flow<Live?> = leavePlan.map { it.first }.distinctUntilChanged().rows({ true }, keepStored = true, refuseUnread = true) { engine.parseHolidays(it, zone) }.shareIn(scope, sharing, 1)

    /**
     * Whether [leave] is everybody's (`leaveQueryPlan`'s `readsEveryLeave`): false for a viewer who may read only their own, null
     * while that is not known.
     */
    val readsEveryLeave: Flow<Boolean?> = leavePlan.map { it.second }.distinctUntilChanged()

    // MARK: Data check (RULEBOOK §27)

    private val clientQueries = all("clients")

    /**
     * The lists of `DATA_PARITY_CHECKS` this session listens to, which [DataParityMonitor] collects while a check runs:
     * with a page open the tabs are not composed and their lists have stopped, while iOS stores stay attached. Each is
     * recorded in [parity] under its collection (projects and small works through [jobs]; clients opens the same query
     * its screen runs; tasks is the session's shared [tasks]). Plumbing only: collecting them reads, never writes.
     */
    val parityHolds: List<Flow<*>> = listOf(
        users, operatives, managers, bookings, managerBookings, jobs, leave,
        parity.track("clients", ParityQuery.Plan(org, clientQueries, null)) { listener.listen(org, clientQueries) },
        tasks,
    )
}

/**
 * Each snapshot's rows through the rulebook reader [parse], made into a [Live] by [rows]. With [refuseUnread], a snapshot
 * whose documents the reader made into no record while rows are held is not passed on, so the list held stays (iOS
 * `LiveSnapshotMerge.apply` with `rowCount`, OrgLiveListeners.swift:147-155, [LiveSnapshotMerge.refusesUnreadSnapshot]).
 * [rowCount] is asked only then, so a list never pays for it otherwise. The reader's "no answer" (null) is still
 * [Live.RulesUnavailable], never a guess. Per collector: the listener's rows ([PlannedSourceStates]) already carry the
 * cache-snapshot rule.
 */
internal fun Flow<PlannedRows>.readLive(
    refuseUnread: Boolean,
    rowCount: suspend (List<StoredDocument>) -> Int,
    parse: suspend (List<StoredDocument>) -> List<JsonObject>?,
    rows: (PlannedRows, List<JsonObject>) -> Live.Rows,
): Flow<Live> = readLiveOf({ it }, refuseUnread, rowCount, { parse(it.documents) }, rows)

/** [readLive] over a snapshot that carries more than the rows (the users' leave defaults): [rowsOf] gives the rows. */
internal fun <T> Flow<T>.readLiveOf(
    rowsOf: (T) -> PlannedRows,
    refuseUnread: Boolean,
    rowCount: suspend (List<StoredDocument>) -> Int,
    parse: suspend (T) -> List<JsonObject>?,
    rows: (T, List<JsonObject>) -> Live.Rows,
): Flow<Live> = flow {
    var held = 0
    collect { value ->
        val snapshot = rowsOf(value)
        val items = parse(value)
        if (items == null) {
            // The rows last read stay held (as an iOS store keeps its list): an unread snapshot next leaves this
            // "Couldn't load the rules" on screen rather than an empty list.
            emit(Live.RulesUnavailable)
            return@collect
        }
        if (refuseUnread && items.isEmpty() && snapshot.documents.isNotEmpty() && held > 0 &&
            LiveSnapshotMerge.refusesUnreadSnapshot(rowCount(snapshot.documents), parsedCount = 0, existingCount = held)
        ) return@collect
        held = items.size
        emit(rows(value, items))
    }
}
