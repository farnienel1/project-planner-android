package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.activePaymentRunSummary
import us.projectplanner.android.rulebook.canOpenUserTimesheets
import us.projectplanner.android.rulebook.canViewPayeClaims
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.exportedTimesheetHistorySubjects
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.isPayeAccount
import us.projectplanner.android.rulebook.isTimesheetManagerSigned
import us.projectplanner.android.rulebook.isTimesheetOperativeSigned
import us.projectplanner.android.rulebook.latestTimesheetVersions
import us.projectplanner.android.rulebook.lineManagerLabels
import us.projectplanner.android.rulebook.organizationDayKeys
import us.projectplanner.android.rulebook.overtimeHubAccess
import us.projectplanner.android.rulebook.overtimeLinesTotal
import us.projectplanner.android.rulebook.overtimePersonIds
import us.projectplanner.android.rulebook.overtimeUserSubjects
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.parseOvertimeReviews
import us.projectplanner.android.rulebook.parsePayeClaimReviews
import us.projectplanner.android.rulebook.parsePayeClaims
import us.projectplanner.android.rulebook.parseTimesheetEntries
import us.projectplanner.android.rulebook.parseTimesheetRevisionDocId
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.payeClaimListRows
import us.projectplanner.android.rulebook.payeClaimReviewLabels
import us.projectplanner.android.rulebook.payeClaimsInRange
import us.projectplanner.android.rulebook.payeClaimsTotal
import us.projectplanner.android.rulebook.payeOvertimeLines
import us.projectplanner.android.rulebook.payePastPayruns
import us.projectplanner.android.rulebook.payePaydayBanner
import us.projectplanner.android.rulebook.payePayrunLabel
import us.projectplanner.android.rulebook.payePayrunPeriod
import us.projectplanner.android.rulebook.personIdSets
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.resolveTimesheetPeriod
import us.projectplanner.android.rulebook.rosterPeopleRows
import us.projectplanner.android.rulebook.seesEveryUserTimesheet
import us.projectplanner.android.rulebook.showsMyTimesheets
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.taskViewerRoles
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import us.projectplanner.android.rulebook.timesheetListBucket
import us.projectplanner.android.rulebook.timesheetRevisionLabel
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import us.projectplanner.android.rulebook.timesheetSnapshotTotals
import us.projectplanner.android.rulebook.timesheetStoredDayKeys
import us.projectplanner.android.rulebook.userTimesheetQueue

/** A pay page's data: waiting, no rules ("Couldn't load the rules — try again"), or ready. */
sealed interface PayLoad<out T> {
    data object Loading : PayLoad<Nothing>
    data object RulesUnavailable : PayLoad<Nothing>
    data class Ready<T>(val value: T, val offline: Boolean) : PayLoad<T>
}

/** The pay run containing the organisation's today (`activePaymentRunSummary` over `parseInvoicing`). */
data class PayRun(val startDayKey: String, val endDayKey: String, val label: String)

/** The Timesheets landing (iOS `InvoicingView` landing). */
data class TimesheetsLanding(
    val run: PayRun,
    /** `invoicing.noteToUsers`, as `parseInvoicing` reads it. */
    val note: String?,
    /** `showsMyTimesheets` for the current run: self-employed on a day of it. */
    val showsMine: Boolean,
    /** `canOpenUserTimesheets`. */
    val showsUsers: Boolean,
    /** `seesEveryUserTimesheet`: "User Timesheets" (admins) or "Operative Timesheets". */
    val seesEvery: Boolean,
    /** `overtimeHubAccess`. */
    val overtimeButton: Boolean,
    val overtimeMine: Boolean,
    val overtimeUsers: Boolean,
    val overtimeLabel: String,
    /** The queue counts, null until the sheets have loaded ("–"). */
    val awaiting: Int?,
    val signed: Int?,
    val exported: Int?,
)

/** One sheet on a list: a person and a pay run. */
data class SheetRow(
    val key: String,
    val documentId: String,
    val personId: String,
    val name: String,
    val startDayKey: String,
    val endDayKey: String,
    /** `timesheetListBucket` / `userTimesheetQueue`: `unsigned`, `awaiting`, `signed`, `exported`. */
    val bucket: String,
    /** `timesheetRevisionLabel` ("REV 1"), '' for the original. */
    val revisionLabel: String,
    /** `lineManagerSummary` label (admins only), else null. */
    val lineManager: String? = null,
    /** `parseTimesheetStatusFields.exportedAtMs` on the Exported list. */
    val exportedAtMs: Double? = null,
)

/** User / Operative Timesheets (iOS `OperativeTimesheetsView`). */
data class UserTimesheets(
    /** The organisation's today, for the Exported stamps' year. */
    val todayKey: String,
    val seesEvery: Boolean,
    val awaiting: List<SheetRow>,
    val signed: List<SheetRow>,
    val exported: List<SheetRow>,
)

/** My Timesheets (iOS `MyTimesheetsHubView`): the current run's sheet id and the person's stored sheets. */
data class MyTimesheets(
    val run: PayRun,
    /** `timesheetDocumentId(uid, run start)`: the current period's sheet. */
    val currentDocumentId: String,
    val pending: List<SheetRow>,
    val past: List<SheetRow>,
)

/** A price work or expense entry on a sheet (`parseTimesheetEntries`). */
data class SheetEntry(val id: String, val title: String, val details: String, val dayKey: String?, val amount: String?, val decision: String)

/** One timesheet, read only (iOS own sheet and Review Timesheet, without the actions). */
data class SheetDetail(
    val documentId: String,
    val personName: String,
    val startDayKey: String?,
    val endDayKey: String?,
    val revisionLabel: String,
    val exists: Boolean,
    val bucket: String,
    val operativeSigned: Boolean,
    val operativeSignedBy: String,
    val operativeSignedDayKey: String?,
    val managerSigned: Boolean,
    val managerSignedBy: String,
    val managerSignedDayKey: String?,
    /** `canViewPersonPay(…, timesheetReview)`: whether money is shown at all. */
    val payVisible: Boolean,
    val priceWork: List<SheetEntry>,
    val expenses: List<SheetEntry>,
    /** From the signed snapshot only (`timesheetTotals` source `override`), formatted; null otherwise. */
    val labourTotal: String?,
    val extrasTotal: String?,
    val total: String?,
    val managerNote: String?,
)

/** The Overtime hub (iOS `OvertimeHubView`). */
data class OvertimeHub(
    val mine: Boolean,
    val users: Boolean,
    val banner: String?,
    val hubLabel: String,
    val mineLabel: String,
    val usersLabel: String,
    /** The reader's `adminOutsideOperativeMode`: "Everyone you can see…" instead of "The people you manage." */
    val adminView: Boolean,
)

data class PersonRow(val id: String, val name: String)

/** A range: a PAYE payrun or a custom range. */
data class PayRange(val start: String, val end: String, val label: String)

/** Overtime / Expenses / Price work ranges of one person (iOS `OvertimeRangesView`, `PayeClaimsSectionView`). */
data class PayRanges(
    val personName: String,
    /** `isPayeAccount`: self-employed people get a note instead. */
    val paye: Boolean,
    /** `payePayrunPeriod` of today with its `payePayrunLabel`; null when no PAYE payday is set. */
    val current: PayRange?,
    /** `payePastPayruns`, labelled "Paid {date}" by the screen. */
    val past: List<PayRange>,
    val notSetMessage: String,
)

data class OvertimeLineRow(val id: String, val title: String, val dayLabel: String, val clock: String, val state: String, val stateLabel: String, val figures: String)

/** Overtime lines of one person in a range (iOS `OvertimeLinesView`, read only). */
data class OvertimeLines(val personName: String, val lines: List<OvertimeLineRow>, val total: Double, val totalLabel: String, val emptyMessage: String)

data class ClaimRow(val id: String, val title: String, val figure: String, val subtitle: String, val reviewState: String, val reviewLabel: String)

/** Price work or expenses of one person in a range (iOS `PayeClaimsRangeView`, read only). */
data class PayeClaims(val personName: String, val visible: Boolean, val paye: Boolean, val rows: List<ClaimRow>, val total: String?)

/**
 * Pay, read only (RULEBOOK §4.5, §8, §26): the Timesheets landing, My Timesheets, User Timesheets, one timesheet,
 * Overtime and PAYE price work / expenses. Every decision is the rulebook's; this class only reads what the rulebook
 * names and passes it in. iOS: `InvoicingView`, `UserTimesheetQueueRulebook`, `OvertimeViews`, `PayeClaimsViews`.
 *
 * Not here (writes, later waves): signing, counter-signing, line decisions, exports, PDFs, overtime requests and
 * reports, adding or reviewing claims. Not here (Swift-only on iOS, proposal P22): the 24-period look-back, case
 * variants of UUID ids, the booking-change window that reopens a signed sheet (`SignedTimesheetChangeContext`), the
 * live labour lines of an unsigned sheet (built in Swift from bookings and pay profiles).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PayData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val zone = session.timeZone
    private val orgId = session.organizationId
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(orgId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, zone, nowMs).shareIn(scope, sharing, 1)

    /** What every pay page reads: the organisation, today, the viewer and the roster as the access rules take them. */
    internal data class Base(
        val nowIso: String,
        val today: String,
        val organization: JsonObject,
        val currency: String?,
        val invoicing: JsonObject,
        val run: PayRun,
        val role: JsonObject,
        /** `{ id, formerIds, aliasIds, role }` (`UserTimesheetViewer`). */
        val timesheetViewer: JsonObject,
        /** Parsed users (`parseUserDocument`). */
        val users: List<JsonObject>,
        /** Users with their `StaffAccountRole`, `timesheetSelfSigned` and `sameEmailUserIds` (`UserTimesheetQueueMember`). */
        val members: List<JsonObject>,
        val operatives: List<JsonObject>,
        val offline: Boolean,
    ) {
        fun user(id: String): JsonObject? = users.firstOrNull { it.text("id") == id }
        fun member(id: String): JsonObject? = members.firstOrNull { it.text("id") == id }
    }

    internal val base: Flow<PayLoad<Base>> = combine(org.viewer, org.users, org.operatives, organizationDocument, midnight) { viewer, users, operatives, orgDoc, now ->
        Inputs(viewer, users, operatives, orgDoc, now)
    }.mapLatest { buildBase(it) }.distinctUntilChanged().shareIn(scope, sharing, 1)

    private data class Inputs(val viewer: ViewerState, val users: Live, val operatives: Live, val orgDoc: Live, val now: Long)

    private suspend fun buildBase(input: Inputs): PayLoad<Base> {
        val viewer = input.viewer
        if (viewer is ViewerState.RulesUnavailable || listOf(input.users, input.operatives, input.orgDoc).any { it is Live.RulesUnavailable }) return PayLoad.RulesUnavailable
        if (viewer !is ViewerState.Ready) return PayLoad.Loading
        val users = input.users as Live.Rows
        val operatives = input.operatives as Live.Rows
        val orgDoc = input.orgDoc as Live.Rows
        val unavailable = PayLoad.RulesUnavailable
        val nowIso = DailyOverviewInput.iso(input.now)
        val today = engine.dayKeyInOrganizationZone(nowIso, zone) ?: return unavailable
        // A missing or refused organisation document reads as the defaults, as iOS's `?? .default`.
        val organization = orgDoc.items.firstOrNull() ?: JsonObject(emptyMap())
        val invoicing = engine.parseInvoicing(organization["invoicing"] as? JsonObject) ?: return unavailable
        val summary = engine.activePaymentRunSummary(invoicing, input.now, zone) ?: return unavailable
        val run = PayRun(
            summary.text("start") ?: return unavailable,
            summary.text("end") ?: return unavailable,
            summary.text("label") ?: return unavailable,
        )
        val currency = engine.resolveOrganizationCurrency(organization)
        val role = engine.taskViewerRole(session.userDocument) ?: return unavailable
        val roles = engine.taskViewerRoles(users.items) ?: return unavailable
        val selfSigned = engine.timesheetSelfSignedAll(users.items) ?: return unavailable
        val roster = engine.rosterPeopleRows(users.items) ?: return unavailable
        val sameEmail = roster.associate { (it.text("id") ?: "") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
        val members = users.items.mapIndexed { i, row ->
            JsonObject(row + mapOf(
                "role" to roles[i],
                "timesheetSelfSigned" to JsonPrimitive(selfSigned[i]),
                "sameEmailUserIds" to (sameEmail[row.text("id")] ?: JsonArray(emptyList())),
            ))
        }
        val ids = (viewer.viewer.viewer["ids"] as? JsonArray) ?: JsonArray(emptyList())
        val timesheetViewer = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to ids,
            "role" to role,
        ))
        val operativeRows = operatives.items.map { row -> JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull))) }
        return PayLoad.Ready(
            Base(nowIso, today, organization, currency, invoicing, run, role, timesheetViewer, users.items, members, operativeRows,
                offline = listOf(users, operatives, orgDoc).any { it.failedSources > 0 }),
            offline = listOf(users, operatives, orgDoc).any { it.failedSources > 0 },
        )
    }

    private fun name(row: JsonObject?, fallback: String = ""): String =
        listOf("displayName", "name", "email").firstNotNullOfOrNull { row?.text(it)?.takeIf(String::isNotBlank) } ?: fallback

    private fun <T> Flow<PayLoad<Base>>.then(block: suspend (Base) -> Flow<PayLoad<T>>): Flow<PayLoad<T>> = flatMapLatest { load ->
        when (load) {
            PayLoad.Loading -> flowOf<PayLoad<T>>(PayLoad.Loading)
            PayLoad.RulesUnavailable -> flowOf<PayLoad<T>>(PayLoad.RulesUnavailable)
            is PayLoad.Ready -> flow<PayLoad<T>> { emitAll(block(load.value)) }
        }
    }

    private fun live(collection: String, field: String, values: List<String>, op: String = "=="): List<PlannedQuery> =
        if (op == "in") values.distinct().chunked(10).map { PlannedQuery.Where(collection, field, "in", it) }
        else values.distinct().map { PlannedQuery.Where(collection, field, "==", listOf(it)) }

    // MARK: - Timesheets

    /** A stored sheet as the queue reads it (`UserTimesheetQueueSheet`), with its version. */
    private data class Sheet(val documentId: String, val userId: String, val start: String, val end: String, val revision: Int, val exported: Boolean, val data: JsonObject)

    /** The latest version of each stored pay run among [documents], with its day keys (`timesheetStoredStartDayKey`). */
    private suspend fun sheets(documents: List<StoredDocument>, base: Base): List<Sheet>? {
        // Documents that are not timesheets are left out by the rulebook (`timesheetVersionsForPeriod`).
        val versions = engine.latestTimesheetVersions(documents) ?: return null
        val datas = versions.map { it["data"] as? JsonObject ?: JsonObject(emptyMap()) }
        val starts = engine.timesheetStoredDayKeys(datas.map { it["weekStart"] }, zone) ?: return null
        val ends = engine.timesheetStoredDayKeys(datas.map { it["weekEnd"] }, zone) ?: return null
        return versions.mapIndexedNotNull { i, version ->
            val data = datas[i]
            val start = data.text("weekStartKey")?.takeIf(String::isNotBlank) ?: starts[i].takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
            val storedEnd = data.text("weekEndKey")?.takeIf(String::isNotBlank) ?: ends[i].takeIf(String::isNotBlank)
            val period = engine.resolveTimesheetPeriod(start, storedEnd, base.run.startDayKey, base.run.endDayKey) ?: return null
            Sheet(
                documentId = version.text("documentId") ?: return null,
                userId = data.text("userId").orEmpty(),
                start = period.text("startDayKey") ?: return null,
                end = period.text("endDayKey") ?: return null,
                revision = (version["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
                exported = (version["exported"] as? JsonPrimitive)?.booleanOrNull == true,
                data = data,
            )
        }
    }

    private fun sheetJson(sheet: Sheet) = JsonObject(mapOf(
        "userId" to JsonPrimitive(sheet.userId),
        "startDayKey" to JsonPrimitive(sheet.start),
        "endDayKey" to JsonPrimitive(sheet.end),
        "data" to sheet.data,
        "documentId" to JsonPrimitive(sheet.documentId),
    ))

    /**
     * User Timesheets: `userTimesheetQueue` over the stored sheets of everyone `exportedTimesheetHistorySubjects` lists
     * (it holds every `userTimesheetSubjects` person), read by `userId in` their `personIdSet` ids, as iOS
     * `listTimesheetStates(organizationId:userIds:)`. The Exported list is the exported versions of those people.
     */
    val userTimesheets: Flow<PayLoad<UserTimesheets>> = base.then { b ->
        val input = JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members)))
        val exportedSubjects = engine.exportedTimesheetHistorySubjects(input) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val subjectRows = exportedSubjects.mapNotNull { row -> row.text("userId")?.let { id -> b.user(id) ?: JsonObject(mapOf("id" to JsonPrimitive(id))) } }
        val idSets = engine.personIdSets(subjectRows, b.users) ?: return@then flowOf(PayLoad.RulesUnavailable)
        // The person each id is theirs: the subject the rulebook listed it under (first listed wins).
        val owner = HashMap<String, String>()
        subjectRows.forEachIndexed { i, row -> (idSets[i] + listOfNotNull(row.text("id"))).forEach { id -> owner.putIfAbsent(id.lowercase(), row.text("id")!!) } }
        val seesEvery = engine.seesEveryUserTimesheet(b.role) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val ids = (idSets.flatten() + subjectRows.mapNotNull { it.text("id") }).distinct()
        listener.listen(orgId, live("settings", "userId", ids, op = "in"))
            .distinctUntilChanged()
            .mapLatest { rows -> buildQueue(rows, b, input, owner, seesEvery) }
    }.distinctUntilChanged()

    private suspend fun buildQueue(rows: PlannedRows, b: Base, input: JsonObject, owner: Map<String, String>, seesEvery: Boolean): PayLoad<UserTimesheets> {
        val unavailable = PayLoad.RulesUnavailable
        val sheets = sheets(rows.documents, b) ?: return unavailable
        val queue = engine.userTimesheetQueue(JsonObject(input + mapOf("sheets" to JsonArray(sheets.map(::sheetJson)), "timeZone" to JsonPrimitive(zone))))
            ?: return unavailable
        val labels = HashMap<String, String>()
        if (seesEvery) {
            val people = queue.mapNotNull { it.text("personId") }.distinct()
            val found = engine.lineManagerLabels(people.map { b.user(it) ?: JsonObject(mapOf("id" to JsonPrimitive(it))) }, b.users) ?: return unavailable
            people.forEachIndexed { i, id -> labels[id] = found[i] }
        }
        val listed = queue.mapNotNull { row ->
            val index = (row["sheetIndex"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val sheet = sheets.getOrNull(index) ?: return@mapNotNull null
            val person = row.text("personId") ?: return@mapNotNull null
            SheetRow(
                key = row.text("key") ?: sheet.documentId,
                documentId = sheet.documentId,
                personId = person,
                name = name(b.user(person), person),
                startDayKey = row.text("startDayKey") ?: sheet.start,
                endDayKey = row.text("endDayKey") ?: sheet.end,
                bucket = row.text("bucket") ?: return unavailable,
                revisionLabel = engine.timesheetRevisionLabel(sheet.revision) ?: return unavailable,
                lineManager = labels[person],
            )
        }
        val exported = sheets.filter { it.exported }.mapNotNull { sheet ->
            val subject = (sheet.userId.takeIf(String::isNotBlank) ?: engine.timesheetDocumentSubjectId(sheet.documentId) ?: return unavailable).lowercase()
            val person = owner[subject] ?: return@mapNotNull null
            val fields = engine.parseTimesheetStatusFields(sheet.data) ?: return unavailable
            SheetRow(
                key = sheet.documentId,
                documentId = sheet.documentId,
                personId = person,
                name = name(b.user(person), person),
                startDayKey = sheet.start,
                endDayKey = sheet.end,
                bucket = "exported",
                revisionLabel = engine.timesheetRevisionLabel(sheet.revision) ?: return unavailable,
                exportedAtMs = (fields["exportedAtMs"] as? JsonPrimitive)?.doubleOrNull,
            )
        }.sortedByDescending { it.startDayKey } // Display order only: newest pay run first.
        return PayLoad.Ready(
            UserTimesheets(b.today, seesEvery, listed.filter { it.bucket == "awaiting" }, listed.filter { it.bucket == "signed" }, exported),
            offline = b.offline || rows.failedSources > 0,
        )
    }

    /** The Timesheets landing: the current run, which tiles show (`showsMyTimesheets`, `canOpenUserTimesheets`, `overtimeHubAccess`) and the counts. */
    val landing: Flow<PayLoad<TimesheetsLanding>> = base.then { b ->
        val input = JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members), "rosterLoading" to JsonPrimitive(false)))
        val showsUsers = engine.canOpenUserTimesheets(input)
        val showsMine = engine.showsMyTimesheets(session.user, b.run.startDayKey, b.run.endDayKey, zone)
        val seesEvery = engine.seesEveryUserTimesheet(b.role)
        val overtime = engine.overtimeHubAccess(session.user, b.users)
        val label = engine.textConstant("OVERTIME_HUB_LABEL")
        if (showsUsers == null || showsMine == null || seesEvery == null || overtime == null || label == null) return@then flowOf(PayLoad.RulesUnavailable)
        fun flag(name: String) = overtime.flag(name) == true
        val landing = TimesheetsLanding(
            run = b.run,
            note = b.invoicing.text("noteToUsers")?.takeIf(String::isNotBlank),
            showsMine = showsMine,
            showsUsers = showsUsers,
            seesEvery = seesEvery,
            overtimeButton = flag("showButton"),
            overtimeMine = flag("mine"),
            overtimeUsers = flag("users"),
            overtimeLabel = label,
            awaiting = null, signed = null, exported = null,
        )
        if (!showsUsers) return@then flowOf(PayLoad.Ready(landing, b.offline))
        userTimesheets.map { queue ->
            when (queue) {
                is PayLoad.Ready -> PayLoad.Ready(landing.copy(awaiting = queue.value.awaiting.size, signed = queue.value.signed.size, exported = queue.value.exported.size), queue.offline)
                PayLoad.RulesUnavailable -> PayLoad.RulesUnavailable
                PayLoad.Loading -> PayLoad.Ready(landing, b.offline)
            }
        }
    }.distinctUntilChanged()

    /**
     * My Timesheets: the person's stored sheets under every id they go by (`userId ==` each `personIdSet` id, as iOS
     * `listPersonTimesheetStates`), the latest version of each run, bucketed by `timesheetListBucket`. "Pending" is
     * a sheet waiting for the line manager (`awaiting`); every other stored sheet is "Past".
     */
    val myTimesheets: Flow<PayLoad<MyTimesheets>> = base.then { b ->
        val ids = (b.timesheetViewer["aliasIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        val current = engine.timesheetDocumentId(session.uid, b.run.startDayKey, zone) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val selfSigned = engine.timesheetSelfSignedAll(listOf(session.user))?.single() ?: return@then flowOf(PayLoad.RulesUnavailable)
        listener.listen(orgId, live("settings", "userId", (listOf(session.uid) + ids).distinct()))
            .distinctUntilChanged()
            .mapLatest { rows ->
                val sheets = sheets(rows.documents, b) ?: return@mapLatest PayLoad.RulesUnavailable
                val list = sheets.map { sheet ->
                    val fields = engine.parseTimesheetStatusFields(sheet.data) ?: return@mapLatest PayLoad.RulesUnavailable
                    SheetRow(
                        key = sheet.documentId,
                        documentId = sheet.documentId,
                        personId = session.uid,
                        name = name(session.user),
                        startDayKey = sheet.start,
                        endDayKey = sheet.end,
                        bucket = engine.timesheetListBucket(fields, !selfSigned) ?: return@mapLatest PayLoad.RulesUnavailable,
                        revisionLabel = engine.timesheetRevisionLabel(sheet.revision) ?: return@mapLatest PayLoad.RulesUnavailable,
                    )
                }.sortedByDescending { it.startDayKey } // Display order only: newest first, as iOS.
                PayLoad.Ready(
                    MyTimesheets(b.run, current, list.filter { it.bucket == "awaiting" }, list.filter { it.bucket != "awaiting" }),
                    b.offline || rows.failedSources > 0,
                )
            }
    }.distinctUntilChanged()

    /**
     * One timesheet, read only: `settings/{documentId}` (an id from the rulebook: `timesheetDocumentId` or a listed
     * version), its signatures, its price work and expenses (`parseTimesheetEntries`), and the signed snapshot's totals.
     * Money only where `canViewPersonPay(viewer, person, roster, { context: 'timesheetReview' })` allows.
     */
    fun sheet(documentId: String, personId: String, startDayKey: String?, endDayKey: String?): Flow<PayLoad<SheetDetail>> = base.then { b ->
        val person = b.user(personId) ?: if (personId == session.uid) session.user else JsonObject(mapOf("id" to JsonPrimitive(personId)))
        val payVisible = engine.canViewPersonPay(session.user, person, b.users, "timesheetReview") ?: return@then flowOf(PayLoad.RulesUnavailable)
        val selfSigned = engine.timesheetSelfSignedAll(listOf(person))?.single() ?: return@then flowOf(PayLoad.RulesUnavailable)
        val revision = engine.parseTimesheetRevisionDocId(documentId)?.get("revision")?.let { (it as? JsonPrimitive)?.intOrNull } ?: 0
        val revisionLabel = engine.timesheetRevisionLabel(revision) ?: return@then flowOf(PayLoad.RulesUnavailable)
        listener.listenDocument("organizations/$orgId/settings/$documentId")
            .distinctUntilChanged()
            .mapLatest { rows -> buildSheet(rows, b, documentId, name(person, personId), startDayKey, endDayKey, revisionLabel, payVisible, !selfSigned) }
    }.distinctUntilChanged()

    private suspend fun buildSheet(
        rows: PlannedRows, b: Base, documentId: String, personName: String, start: String?, end: String?, revisionLabel: String,
        payVisible: Boolean, hasLineManager: Boolean,
    ): PayLoad<SheetDetail> {
        val unavailable = PayLoad.RulesUnavailable
        if (rows.fromCache && rows.documents.isEmpty() && rows.failedSources == 0) return PayLoad.Loading
        val data = rows.documents.firstOrNull()?.data ?: JsonObject(emptyMap())
        val stored = sheets(rows.documents.map { StoredDocument(documentId, it.data) }, b)?.firstOrNull()
        val fields = engine.parseTimesheetStatusFields(data) ?: return unavailable
        val entries = engine.parseTimesheetEntries(documentId, data, zone, orgId) ?: return unavailable
        suspend fun money(value: Double?): String? = if (!payVisible || value == null) null else engine.formatMoney(value, b.currency)
        suspend fun entries(name: String, dayField: String): List<SheetEntry>? = (entries[name] as? JsonArray)?.map { raw ->
            val row = raw as? JsonObject ?: return null
            SheetEntry(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                details = row.text("details").orEmpty(),
                dayKey = row.text(dayField),
                amount = money((row["amount"] as? JsonPrimitive)?.doubleOrNull),
                decision = row.text("managerDecision").orEmpty(),
            )
        }
        val totals = engine.timesheetSnapshotTotals(data) ?: return unavailable
        val override = totals.text("source") == "override"
        fun number(name: String) = (totals[name] as? JsonPrimitive)?.doubleOrNull
        suspend fun signedDay(ms: JsonElement?): String? =
            (ms as? JsonPrimitive)?.doubleOrNull?.let { engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(it.toLong()), zone) }
        return PayLoad.Ready(
            SheetDetail(
                documentId = documentId,
                personName = personName,
                startDayKey = stored?.start ?: start,
                endDayKey = stored?.end ?: end,
                revisionLabel = revisionLabel,
                exists = rows.documents.isNotEmpty(),
                bucket = engine.timesheetListBucket(fields, hasLineManager) ?: return unavailable,
                operativeSigned = engine.isTimesheetOperativeSigned(fields) ?: return unavailable,
                operativeSignedBy = fields.text("operativeSignedByName").orEmpty(),
                operativeSignedDayKey = signedDay(fields["operativeSignedAtMs"]),
                managerSigned = engine.isTimesheetManagerSigned(fields) ?: return unavailable,
                managerSignedBy = fields.text("managerSignedByName").orEmpty(),
                managerSignedDayKey = signedDay(fields["managerSignedAtMs"]),
                payVisible = payVisible,
                priceWork = entries("priceWorkEntries", "startDayKey") ?: return unavailable,
                expenses = entries("expenseEntries", "dayKey") ?: return unavailable,
                labourTotal = if (override) money(number("labour")) else null,
                extrasTotal = if (override) money(number("extras")) else null,
                total = if (override) money(number("total")) else null,
                managerNote = data.text("managerNote")?.takeIf(String::isNotBlank),
            ),
            offline = b.offline || rows.failedSources > 0,
        )
    }

    // MARK: - Overtime

    val overtimeHub: Flow<PayLoad<OvertimeHub>> = base.then { b ->
        val access = engine.overtimeHubAccess(session.user, b.users)
        val admin = session.user.flag("adminOutsideOperativeMode") == true
        val bannerAnswer = engine.payePaydayBanner(b.organization, loaded = true, viewerIsAdmin = admin)
        val answered = bannerAnswer != null
        val banner = bannerAnswer?.value
        val labels = listOf("OVERTIME_HUB_LABEL", "OVERTIME_MINE_LABEL", "OVERTIME_USERS_LABEL").map { engine.textConstant(it) }
        if (access == null || !answered || labels.any { it == null }) return@then flowOf(PayLoad.RulesUnavailable)
        flowOf(PayLoad.Ready(OvertimeHub(access.flag("mine") == true, access.flag("users") == true, banner, labels[0]!!, labels[1]!!, labels[2]!!, admin), b.offline))
    }.distinctUntilChanged()

    /** Users' overtime: `overtimeUserSubjects`, in roster order. */
    val overtimePeople: Flow<PayLoad<List<PersonRow>>> = base.then { b ->
        val ids = engine.overtimeUserSubjects(session.user, b.users) ?: return@then flowOf(PayLoad.RulesUnavailable)
        flowOf(PayLoad.Ready(ids.map { PersonRow(it, name(b.user(it), it)) }, b.offline))
    }.distinctUntilChanged()

    private fun personOf(b: Base, personId: String): JsonObject = b.user(personId) ?: if (personId == session.uid) session.user else JsonObject(mapOf("id" to JsonPrimitive(personId)))

    /** The PAYE payruns of one person's overtime, price work or expenses (`payePayrunPeriod`, `payePastPayruns`). */
    fun ranges(personId: String): Flow<PayLoad<PayRanges>> = base.then { b ->
        val person = personOf(b, personId)
        val paye = engine.isPayeAccount(person)
        val period = engine.payePayrunPeriod(b.organization, b.today)
        val answered = period != null
        val current = period?.value
        val past = engine.payePastPayruns(b.organization, b.today)
        val notSet = engine.textConstant("PAYE_PAYDAY_NOT_SET_MESSAGE")
        if (paye == null || !answered || past == null || notSet == null) return@then flowOf(PayLoad.RulesUnavailable)
        suspend fun range(run: JsonObject, label: String?): PayRange? =
            PayRange(run.text("start") ?: return null, run.text("end") ?: return null, label ?: return null)
        val currentRange = current?.let { range(it, engine.payePayrunLabel(it)) ?: return@then flowOf(PayLoad.RulesUnavailable) }
        val pastRanges = past.map { run -> range(run, run.text("payDate")) ?: return@then flowOf(PayLoad.RulesUnavailable) }
        flowOf(PayLoad.Ready(PayRanges(name(person, personId), paye, currentRange, pastRanges, notSet), b.offline))
    }.distinctUntilChanged()

    /**
     * One person's overtime lines in a range (`payeOvertimeLines`): their labour bookings (`operativeId ==`) and manager
     * site bookings (`userId ==`) under every `overtimePersonIds` id, their overtime requests and reviews, as iOS
     * `FirebaseBackend+Overtime`. Each booking goes in as `OvertimeBookingInput` (iOS `OvertimeBookingInputs`: the reader's
     * fields, its organisation day, and the job's number and site name).
     */
    fun overtimeLines(personId: String, start: String, end: String): Flow<PayLoad<OvertimeLines>> = base.then { b ->
        val person = personOf(b, personId)
        val ids = engine.overtimePersonIds(person, b.users, b.operatives)
        val totalLabel = engine.textConstant("OVERTIME_REPORT_TOTAL_LABEL")
        val empty = engine.textConstant("OVERTIME_NO_LINES_MESSAGE")
        if (ids == null || totalLabel == null || empty == null) return@then flowOf(PayLoad.RulesUnavailable)
        combine(
            listener.listen(orgId, live("bookings", "operativeId", ids)),
            listener.listen(orgId, live("managerSiteBookings", "userId", ids)),
            listener.listen(orgId, live("overtimeRequests", "userId", ids)),
            listener.listen(orgId, live("overtimeReviews", "userId", ids)),
            org.jobs,
        ) { bookings, managerBookings, requests, reviews, jobs -> listOf(bookings, managerBookings, requests, reviews) to jobs }
            .distinctUntilChanged()
            .mapLatest { (rows, jobs) ->
                when (jobs) {
                    null -> PayLoad.Loading
                    Live.RulesUnavailable -> PayLoad.RulesUnavailable
                    is Live.Rows -> buildLines(b, person, personId, ids, start, end, rows, jobs.items, totalLabel, empty)
                }
            }
    }.distinctUntilChanged()

    private suspend fun buildLines(
        b: Base, person: JsonObject, personId: String, ids: List<String>, start: String, end: String,
        rows: List<PlannedRows>, jobs: List<JsonObject>, totalLabel: String, empty: String,
    ): PayLoad<OvertimeLines> {
        val unavailable = PayLoad.RulesUnavailable
        val labour = engine.parseBookings(rows[0].documents, zone) ?: return unavailable
        val site = engine.parseManagerSiteBookings(rows[1].documents, zone) ?: return unavailable
        val requests = engine.parseOvertimeRequests(rows[2].documents) ?: return unavailable
        val reviews = engine.parseOvertimeReviews(rows[3].documents) ?: return unavailable
        val all = labour.map { it to "bookings" } + site.map { it to "managerSiteBookings" }
        val dayKeys = engine.organizationDayKeys(all.map { (row, _) -> DailyOverviewInput.iso(((row["dateMs"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toLong()) }, zone)
            ?: return unavailable
        val jobsById = jobs.associateBy { it.text("id")?.lowercase() }
        fun field(row: JsonObject, name: String): JsonElement = row[name] ?: JsonNull
        val inputs = all.mapIndexed { i, (row, collection) ->
            val labourRow = collection == "bookings"
            val jobId = row.text(if (labourRow) "projectId" else "locationId")
            val job = jobId?.lowercase()?.let(jobsById::get)
            JsonObject(mapOf(
                "id" to field(row, "id"),
                "collection" to JsonPrimitive(collection),
                "personId" to field(row, if (labourRow) "operativeId" else "userId"),
                "dayKey" to JsonPrimitive(dayKeys[i]),
                "timeSlot" to field(row, "timeSlot"),
                "workStartTime" to field(row, "workStartTime"),
                "workEndTime" to field(row, "workEndTime"),
                "isBreakRemoved" to JsonPrimitive(row.flag("isBreakRemoved") == true),
                "otMultiplierOverride" to field(row, "otMultiplierOverride"),
                "status" to if (labourRow) field(row, "status") else JsonNull,
                "jobId" to (jobId?.let(::JsonPrimitive) ?: JsonNull),
                "jobNumber" to JsonPrimitive(job?.text("jobNumber").orEmpty()),
                "jobName" to JsonPrimitive(job?.text("siteName").orEmpty()),
            ))
        }
        val names = JsonObject(b.users.mapNotNull { u -> u.text("id")?.let { it to JsonPrimitive(name(u, it)) } }.toMap())
        val lines = engine.payeOvertimeLines(JsonObject(mapOf(
            "personIds" to JsonArray(ids.map(::JsonPrimitive)),
            "bookings" to JsonArray(inputs),
            "organization" to b.organization,
            "timeZone" to JsonPrimitive(zone),
            "range" to JsonObject(mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end))),
            "reviews" to JsonArray(reviews),
            "requests" to JsonArray(requests),
            "names" to names,
            "jobs" to JsonArray(jobs.map { j -> JsonObject(mapOf("id" to field(j, "id"), "jobNumber" to field(j, "jobNumber"), "jobName" to field(j, "siteName"))) }),
        ))) ?: return unavailable
        val total = engine.overtimeLinesTotal(lines) ?: return unavailable
        return PayLoad.Ready(
            OvertimeLines(
                personName = name(person, personId),
                lines = lines.map { line ->
                    OvertimeLineRow(
                        id = "${line.text("collection")}/${line.text("bookingId")}",
                        title = line.text("title").orEmpty(),
                        dayLabel = line.text("dayLabel").orEmpty(),
                        clock = listOfNotNull(line.text("start")?.takeIf(String::isNotBlank), line.text("end")?.takeIf(String::isNotBlank)).joinToString("–"),
                        state = line.text("state").orEmpty(),
                        stateLabel = line.text("stateLabel").orEmpty(),
                        figures = (line["figures"] as? JsonObject)?.text("text").orEmpty(),
                    )
                },
                total = total,
                totalLabel = totalLabel,
                emptyMessage = empty,
            ),
            offline = b.offline || rows.any { it.failedSources > 0 },
        )
    }

    // MARK: - Price work and expenses

    /**
     * One person's price work ([kind] `priceWork`) or expenses (`expense`) in a range: read under every
     * `overtimePersonIds` id (`userId ==`), plus `personUserId ==` their users id when the viewer is someone else, as iOS
     * `listenPersonPayeClaims`; reviews likewise. Shown only when `canViewPayeClaims`.
     */
    fun claims(personId: String, kind: String, start: String, end: String): Flow<PayLoad<PayeClaims>> = base.then { b ->
        val person = personOf(b, personId)
        val visible = engine.canViewPayeClaims(session.user, person, b.users)
        val paye = engine.isPayeAccount(person)
        val ids = engine.overtimePersonIds(person, b.users, b.operatives)
        val collection = engine.textConstant(if (kind == "expense") "EXPENSE_ITEMS_COLLECTION" else "PRICE_WORK_ITEMS_COLLECTION")
        val reviewsCollection = engine.textConstant("PAYE_CLAIM_REVIEWS_COLLECTION")
        if (visible == null || paye == null || ids == null || collection == null || reviewsCollection == null) return@then flowOf(PayLoad.RulesUnavailable)
        val personName = name(person, personId)
        if (!visible || !paye || ids.isEmpty()) return@then flowOf(PayLoad.Ready(PayeClaims(personName, visible, paye, emptyList(), null), b.offline))
        val other = ids.first() != session.uid
        fun queries(target: String) = live(target, "userId", ids) + if (other) live(target, "personUserId", listOf(ids.first())) else emptyList()
        combine(listener.listen(orgId, queries(collection)), listener.listen(orgId, queries(reviewsCollection))) { items, reviews -> items to reviews }
            .distinctUntilChanged()
            .mapLatest { (items, reviews) ->
                val unavailable = PayLoad.RulesUnavailable
                val parsed = engine.parsePayeClaims(kind, items.documents, zone, orgId) ?: return@mapLatest unavailable
                val parsedReviews = engine.parsePayeClaimReviews(reviews.documents) ?: return@mapLatest unavailable
                val inRange = engine.payeClaimsInRange(parsed, start, end) ?: return@mapLatest unavailable
                val listRows = engine.payeClaimListRows(inRange, b.currency) ?: return@mapLatest unavailable
                val states = engine.payeClaimReviewLabels(inRange, parsedReviews) ?: return@mapLatest unavailable
                val total = engine.payeClaimsTotal(inRange)?.let { engine.formatMoney(it, b.currency) } ?: return@mapLatest unavailable
                PayLoad.Ready(
                    PayeClaims(personName, true, true, inRange.mapIndexed { i, item ->
                        ClaimRow(
                            id = item.text("id").orEmpty(),
                            title = listRows[i].text("title").orEmpty(),
                            figure = listRows[i].text("figure").orEmpty(),
                            subtitle = listRows[i].text("subtitle").orEmpty(),
                            reviewState = states[i].text("state").orEmpty(),
                            reviewLabel = states[i].text("label").orEmpty(),
                        )
                    }, total),
                    offline = b.offline || items.failedSources > 0 || reviews.failedSources > 0,
                )
            }
    }.distinctUntilChanged()
}
