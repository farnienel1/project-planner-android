package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.overtimePersonIds
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parsePayRateHistoryDocuments
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.rateHistoryQueryPlan
import us.projectplanner.android.rulebook.text

/** How a person's pay details stand, as `timesheetExportPayWait` and `timesheetExportPayRefusal` take them. */
object ExportPayStatus {
    const val READY = "ready"
    const val LOADING = "loading"
    const val FAILED = "failed"
}

/** One person whose sheet is exported: the inputs behind their labour lines ([OwnLabourInputs]) and how their pay stands. */
data class ExportPerson(
    val id: String,
    /** `personSignatureName`: the name on the file, the PDF and the messages. */
    val name: String,
    /** Every id the person goes by (`personIdSet`). */
    val ownerUserIds: List<String>,
    val inputs: OwnLabourInputs,
    /** [ExportPayStatus]. */
    val pay: String,
    /**
     * Their row with the pay profile's employment laid over (`overlayPayProfile`): the days that count on their timesheet
     * (`timesheetDaysForPerson`). Pay type is private pay, so the users row may not have it.
     */
    val employed: JsonObject = inputs.person,
)

/** What an export reads besides the sheets themselves. */
sealed interface ExportInputs {
    data object RulesUnavailable : ExportInputs

    /** The people, the organisation or the lists every sheet needs did not come from the server in time. */
    data object NotLoaded : ExportInputs

    data class Ready(
        val organization: JsonObject,
        /** `resolveOrganizationCurrency`. */
        val currency: String,
        /** `taskViewerRole` of the signed-in person (`canViewSensitiveProfile`'s `viewerRole`). */
        val viewerRole: JsonObject,
        /** By the person id asked for; a person the organisation no longer lists is not in it. */
        val people: Map<String, ExportPerson>,
    ) : ExportInputs
}

/** Reads an export's inputs. A fake in tests. */
fun interface TimesheetExportSource {
    /**
     * The inputs of [personIds]. With [labour] false the bookings, the rates and their private pay are not read (a PDF drawn
     * from its signed copy uses none of them); [ExportPerson.pay] then says only whether the viewer may see their pay.
     */
    suspend fun read(personIds: List<String>, labour: Boolean): ExportInputs
}

/**
 * Another person's labour inputs, read once from the server (BUILD_PLANS.md "Timesheet export, part 2", step 2; iOS
 * `exportSignedTimesheets` reads its loaded stores behind `PayInputsLoad` and `PrivatePayOverlayReadiness`). The same reads
 * as the person's own sheet ([PayData]): their bookings and manager site bookings under every id `overtimePersonIds` gives,
 * the organisation's people, operatives and jobs, their pay profile while `privatePay` is on ([RosterPayOverlay]) and the
 * pay-rate history `rateHistoryQueryPlan(viewer, [person])` lets the viewer read.
 *
 * Stricter than a page: only answers from the server count as loaded, never the phone's copy, and each read has [waitMs].
 * What did not come is said in the inputs (`bookingsLoaded`, `rateHistoryLoaded`, [ExportPerson.pay]); nothing is guessed.
 */
class TimesheetExportReads(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val pay: PayData,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val waitMs: Long = SERVER_WAIT_MS,
) : TimesheetExportSource {
    private val zone = session.timeZone
    private val orgId = session.organizationId
    private val historyRead = Mutex()

    private data class Lists(val base: PayData.Base, val operatives: List<JsonObject>, val jobs: List<JsonObject>)

    private sealed interface ListsRead {
        data object RulesUnavailable : ListsRead
        data object Waiting : ListsRead
        data class Ready(val lists: Lists) : ListsRead
    }

    override suspend fun read(personIds: List<String>, labour: Boolean): ExportInputs {
        val lists = when (val read = lists()) {
            ListsRead.RulesUnavailable -> return ExportInputs.RulesUnavailable
            ListsRead.Waiting -> return ExportInputs.NotLoaded
            is ListsRead.Ready -> read.lists
        }
        val b = lists.base
        val currency = b.currency ?: return ExportInputs.NotLoaded
        val creator = b.organization.text("creatorUserId")
        val roster = PayrunSnapshotBuilder(engine, zone).people(b.users, null, orgId, creator, organizationAnnualLeaveDefaultsMap(b.organization))
            ?: return ExportInputs.RulesUnavailable
        val viewer = roster.firstOrNull { it.text("id") == session.uid } ?: return ExportInputs.RulesUnavailable
        val profiles = if (labour) profiles(b) else RosterPayProfiles.Off
        if (profiles == RosterPayProfiles.RulesUnavailable) return ExportInputs.RulesUnavailable
        val wholeHistory = CompletableDeferred<PlannedRows?>()
        val limit = Semaphore(PEOPLE_AT_ONCE)
        val people = coroutineScope {
            personIds.distinct().map { id ->
                async { limit.withPermit { id to person(id, b, lists, roster, viewer, profiles, wholeHistory, labour) } }
            }.awaitAll()
        }
        if (people.any { (_, read) -> read is PersonRead.RulesUnavailable }) return ExportInputs.RulesUnavailable
        return ExportInputs.Ready(
            organization = b.organization,
            currency = currency,
            viewerRole = b.role,
            people = people.mapNotNull { (id, read) -> (read as? PersonRead.Read)?.let { id to it.person } }.toMap(),
        )
    }

    private sealed interface PersonRead {
        data object RulesUnavailable : PersonRead
        data object NotListed : PersonRead
        data class Read(val person: ExportPerson) : PersonRead
    }

    /** The people, the organisation, the operatives and the jobs, each as the server has it now. */
    private suspend fun lists(): ListsRead = withTimeoutOrNull(waitMs) {
        combine(pay.base, org.users, org.operatives, org.jobs, listener.listenOrganization(orgId)) { base, users, operatives, jobs, orgDoc ->
            when {
                base is PayLoad.RulesUnavailable || listOf(users, operatives, jobs).any { it is Live.RulesUnavailable } -> ListsRead.RulesUnavailable
                base !is PayLoad.Ready || !fromServer(users) || !fromServer(operatives) || !fromServer(jobs) ||
                    orgDoc.fromCache || orgDoc.failedSources > 0 -> ListsRead.Waiting
                // The page's own copy of the people and the organisation is worked out after they arrive: wait for that one.
                base.value.users != (users as Live.Rows).items || base.value.organization != orgDoc.documents.firstOrNull()?.data -> ListsRead.Waiting
                else -> ListsRead.Ready(Lists(base.value, (operatives as Live.Rows).items, (jobs as Live.Rows).items))
            }
        }.first { it !is ListsRead.Waiting }
    } ?: ListsRead.Waiting

    private fun fromServer(list: Live?): Boolean = list is Live.Rows && !list.fromCache && list.failedSources == 0

    /**
     * The pay profiles the viewer may read ([RosterPayOverlay]), once the `privatePay` switch itself came from the server:
     * without it the overlay reads as "off", and an export would then price people without their private pay.
     */
    private suspend fun profiles(b: PayData.Base): RosterPayProfiles {
        withTimeoutOrNull(waitMs) { platformConfig.first { !it.fromCache && !it.failed } } ?: return RosterPayProfiles.Loading
        var last: RosterPayProfiles = RosterPayProfiles.Loading
        val settled = withTimeoutOrNull(waitMs) {
            RosterPayOverlay(engine, listener, session, platformConfig, waitMs).profiles(b.users, b.organization)
                .onEach { last = it }
                .first { it is RosterPayProfiles.Off || it is RosterPayProfiles.Read || it is RosterPayProfiles.RulesUnavailable }
        }
        return settled ?: last
    }

    private suspend fun person(
        id: String, b: PayData.Base, lists: Lists, roster: List<JsonObject>, viewer: JsonObject, profiles: RosterPayProfiles,
        wholeHistory: CompletableDeferred<PlannedRows?>, labour: Boolean,
    ): PersonRead {
        val stored = b.user(id) ?: return PersonRead.NotListed
        val subject = roster.firstOrNull { it.text("id") == id } ?: return PersonRead.NotListed
        // As iOS `RulebookPeople.person`: the organisation's creator is its Super Admin, which `timesheetSelfSigned` reads.
        val person = engine.withOrganizationSuperAdmins(listOf(stored), orgId, b.organization.text("creatorUserId"))?.single()
            ?: return PersonRead.RulesUnavailable
        val none = PersonRead.RulesUnavailable
        val name = engine.personSignatureName(person)?.ifBlank { null } ?: person.text("email")?.ifBlank { null } ?: return none
        val owners = engine.personIdSet(person, JsonArray(b.users)) ?: return none
        val mayPrice = engine.canViewPersonPay(session.user, person, b.users, "timesheetReview") ?: return none
        // Their private pay, under their own id or else a login id they had before ([OwnPayProfile]). A read the server gives
        // no answer for is never read as "no pay": it stays not loaded.
        var noRule = false
        val own = if (!mayPrice) null else withTimeoutOrNull(waitMs) {
            OwnPayProfile(engine, listener, orgId).read(person, profiles).firstOrNull { read -> if (read == null) { noRule = true; true } else read.loaded }
        }
        if (noRule) return none
        val pay = when {
            // The viewer may not see this person's pay, so it cannot be known here.
            !mayPrice -> ExportPayStatus.FAILED
            own != null -> ExportPayStatus.READY
            profiles is RosterPayProfiles.Loading -> ExportPayStatus.LOADING
            else -> ExportPayStatus.FAILED
        }
        val base = OwnLabourInputs(
            person = person,
            payProfile = own?.profile,
            aliasUserIds = null,
            roster = b.users.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) },
            bookings = emptyList(),
            managerSiteBookings = emptyList(),
            operatives = lists.operatives,
            jobs = lists.jobs,
            payRateHistory = emptyList(),
            organization = b.organization,
            bookingsLoaded = false,
            bookingsFailed = false,
            bookingsFromServer = false,
            payProfileLoaded = labour && pay == ExportPayStatus.READY,
            rateHistoryLoaded = false,
        )
        if (!labour || pay != ExportPayStatus.READY) return PersonRead.Read(ExportPerson(id, name, owners, base, pay))

        val employed = own?.profile?.let { profile ->
            val laid = PayrunSnapshotBuilder(engine, zone).employment(person, mapOf(id to profile), organizationAnnualLeaveDefaultsMap(b.organization))
            JsonObject(person + (laid ?: return none))
        } ?: person
        val ids = engine.overtimePersonIds(person, b.users, b.operatives) ?: return none
        val plan = engine.rateHistoryQueryPlan(viewer, listOf(subject), roster, privatePay = profiles !is RosterPayProfiles.Off) ?: return none
        val rates = when (plan.text("kind")) {
            "all" -> whole(wholeHistory)
            "people" -> server(
                queries("userId", plan.texts("userIds")) + queries("operativeId", plan.texts("operativeIds")),
            )
            else -> return none
        }
        val booked = server(this.pay.live("bookings", "operativeId", ids))
        val site = server(this.pay.live("managerSiteBookings", "userId", ids))
        val loaded = booked != null && site != null
        return PersonRead.Read(ExportPerson(
            id, name, owners,
            base.copy(
                bookings = engine.parseBookings(booked?.documents.orEmpty(), zone) ?: return none,
                managerSiteBookings = engine.parseManagerSiteBookings(site?.documents.orEmpty(), zone) ?: return none,
                payRateHistory = engine.parsePayRateHistoryDocuments(rates?.documents.orEmpty(), zone) ?: return none,
                bookingsLoaded = loaded,
                bookingsFailed = !loaded,
                bookingsFromServer = loaded,
                rateHistoryLoaded = rates != null,
            ),
            pay,
            employed,
        ))
    }

    private fun queries(field: String, ids: List<String>): List<PlannedQuery> = this.pay.live(RATE_HISTORY, field, ids)

    /** The organisation's whole rate history, read once for everyone in the export. */
    private suspend fun whole(once: CompletableDeferred<PlannedRows?>): PlannedRows? {
        historyRead.withLock { if (!once.isCompleted) once.complete(server(listOf(PlannedQuery.All(RATE_HISTORY)))) }
        return once.await()
    }

    /** What the server answers for [queries], or null when it did not answer all of them in time. */
    private suspend fun server(queries: List<PlannedQuery>): PlannedRows? {
        if (queries.isEmpty()) return PlannedRows(emptyList(), fromCache = false, failedSources = 0)
        return withTimeoutOrNull(waitMs) { listener.listen(orgId, queries).first { !it.fromCache && it.failedSources == 0 } }
    }

    private fun JsonObject.texts(name: String): List<String> =
        (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()

    companion object {
        /** How long each read waits for the server before it counts as not loaded. */
        const val SERVER_WAIT_MS = 15_000L

        /** How many people's bookings are read side by side. */
        private const val PEOPLE_AT_ONCE = 4

        /** The pay-rate history collection, as [PayData] reads it (the rulebook names no constant for it). */
        private const val RATE_HISTORY = "operativeDayRateHistory"
    }
}
