package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.bookingChanges
import us.projectplanner.android.data.offline.withPendingBookings
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.READ_EACH_PER_TRIP
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.approvedWarningKeys
import us.projectplanner.android.rulebook.bookingHoursLabel
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingJobIdEach
import us.projectplanner.android.rulebook.bookingJobIds
import us.projectplanner.android.rulebook.bookingStandardDayOn
import us.projectplanner.android.rulebook.bookingsOccupyDay
import us.projectplanner.android.rulebook.dailyOverviewSettingsBatch
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.formatClockMinutes
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.payrollHoursResult
import us.projectplanner.android.rulebook.payrollMultipliedHours
import us.projectplanner.android.rulebook.resolvedWarningKeys
import us.projectplanner.android.rulebook.slotInterval
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.warningResolutionRecords

/** The clash approvals (`warningResolutions` and `acceptedBookingClashes`) as the rulebook's `WarningDecisions`. */
sealed interface DecisionsState {
    /** A listener has not answered, or was refused: nothing reads as approved (iOS `clashMarkerDecisions()` nil). */
    data object NotLoaded : DecisionsState

    /**
     * A listener was refused or failed and is retrying: still nothing reads as approved. Screens that wait for the
     * approvals (Warnings) say so instead of waiting for ever.
     */
    data object Failed : DecisionsState
    data object RulesUnavailable : DecisionsState

    /**
     * `{ resolvedKeys, approvedKeys, acceptedClashes }`: `resolvedWarningKeys` and `approvedWarningKeys` over
     * `warningResolutionRecords`, and the accepted pairs as stored (`isClashAccepted` reads them whole).
     * [resolutionDocuments] are the `warningResolutions` documents as stored, for an un-approve
     * (`clashDocumentsToRemove` over `parseWarningResolutionDocument`, iOS `storedResolutionRows`).
     */
    data class Ready(
        val decisions: JsonObject,
        val resolutionDocuments: List<StoredDocument> = emptyList(),
        /** Only this phone's cache has answered one of the two listeners so far (Warnings waits for the server). */
        val fromCache: Boolean = false,
    ) : DecisionsState {
        /** The `acceptedBookingClashes` rows `{ id, bookingAId, bookingBId, … }` as stored. */
        val acceptedClashes: List<JsonObject>
            get() = (decisions["acceptedClashes"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    }
}

/**
 * The rulebook's `WarningDecisions` from the stored approvals: `resolvedWarningKeys` and `approvedWarningKeys` over
 * `warningResolutionRecords`, and the accepted pairs as stored. `acceptedBookingClashes/{clashPairKey}` holds
 * `bookingAId` / `bookingBId`: `isClashAccepted` reads the row whole (its id, or its two ids), so the stored fields go in
 * as they are, with the document id. Null: no answer.
 */
internal suspend fun warningDecisions(engine: RulebookEngine, resolutions: List<StoredDocument>, accepted: List<StoredDocument>, zone: String): JsonObject? {
    val records = engine.warningResolutionRecords(resolutions, zone) ?: return null
    val resolved = engine.resolvedWarningKeys(records) ?: return null
    val approved = engine.approvedWarningKeys(records) ?: return null
    return JsonObject(mapOf(
        "resolvedKeys" to JsonArray(resolved.map(::JsonPrimitive)),
        "approvedKeys" to JsonArray(approved.map(::JsonPrimitive)),
        "acceptedClashes" to JsonArray(accepted.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }),
    ))
}

/** One booking priced for a row: `payrollHoursResult` and what the screens show from it. */
data class PricedBooking(
    /** The reader's row, with `dayKey` added (`dayKeyInOrganizationZone` of its `dateMs`). */
    val booking: JsonObject,
    val dayKey: String,
    /** `payrollHoursResult`. */
    val result: JsonObject,
    /** `bookingHoursLabel(result).label`. */
    val hoursLabel: String,
    /** `payrollMultipliedHours(result)`, or null when no hours are at a multiplier. */
    val overtime: JsonObject?,
    /**
     * "07:30" / "16:00": the stored custom times, else `slotInterval` under the day's working hours. Both null when the
     * rulebook says the slot has no times that day (`slotInterval` null: an evening or overtime slot when the day ends
     * at 20:00 or later); the row then shows its hours without a time range.
     */
    val start: String?,
    val end: String?,
)

/**
 * What My Schedule, the job's week grid and Warnings share: the organisation document, the clash approvals, each
 * booking's organisation day and its hours, and the people the rulebook resolves bookings to. Every answer is the
 * rulebook's; this class only gathers inputs. iOS: the stores (`BookingStore`, `ManagerScheduleStore`,
 * `WarningResolutionStore`) and `PayrollHoursEngine`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSources(
    private val engine: RulebookEngine,
    val org: OrganizationData,
    /** The organisation's live reads, for a page's own extra collections (Warnings' material lines). */
    val listener: PlannedListener,
    val session: Session,
    /** The page's scope: what the pages built on these sources share their own flows in (My Schedule's bank holidays). */
    val scope: CoroutineScope,
    val nowMs: () -> Long = System::currentTimeMillis,
    /**
     * This phone's queue (`OutboxStore.entries`), for the pages that decide who is free or whether a booking may be saved:
     * Book labour, Schedule booking, Quick add, Book yourself in and a job's Scheduling, and for My Schedule, which shows the person's own waiting
     * bookings (RULEBOOK §2, 1.190.0). Null for the pages that show what is synced (Daily Overview, Warnings, the weekly
     * report).
     */
    private val queue: Flow<List<OutboxEntry>>? = null,
    /** Whether this phone has a signal (`Connectivity.isOnline`), for the pages that check a booking for clashes ([bookingsWait]). */
    private val online: Flow<Boolean> = flowOf(true),
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    val zone: String get() = session.timeZone

    val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    /**
     * The labour and the manager schedule bookings, with this phone's waiting changes laid over the server's
     * (`offlinePendingBookingOverlay`; iOS `BookingStore.overlayingPendingOutbox`); without a [queue] the server's lists.
     */
    val bookings: Flow<Live?> = withQueue(org.bookings, BookingCollection.LABOUR) { engine.parseBookings(it, zone) }
    val managerBookings: Flow<Live?> = withQueue(org.managerBookings, BookingCollection.MANAGER_SCHEDULE) { engine.parseManagerSiteBookings(it, zone) }

    /** Whether the bookings above are still waited for before somebody is said to be free ([BookingsWait]). */
    internal val stillAwaited: Flow<BookingsWait> get() = bookingsWait(online, listOf(bookings, managerBookings))

    private fun withQueue(server: Flow<Live?>, collection: String, parse: suspend (List<StoredDocument>) -> List<JsonObject>?): Flow<Live?> {
        val waiting = queue?.map { it.bookingChanges() }?.distinctUntilChanged() ?: return server
        return combine(server, waiting) { live, entries -> live to entries }
            .mapLatestAgain(listener.retryAsks, { it is Live.RulesUnavailable }) { (live, entries) ->
                if (live !is Live.Rows) live
                else engine.withPendingBookings(live, entries, collection, session.organizationId, session.uid, parse) ?: Live.RulesUnavailable
            }
            .distinctUntilChanged().shareIn(scope, sharing, 1)
    }

    /** The organisation's today and each midnight after it (never the phone's zone). */
    val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs).shareIn(scope, sharing, 1)

    /**
     * iOS `WarningResolutionStore`: both collections read whole, live. Until both have answered (or when one is
     * refused) nothing is approved, so a clash never reads grey on a guess. Read again after a while away, the ones last
     * read stand until then ([answerStands]). With no answer from the rulebook, Try again asks it again.
     */
    val decisions: Flow<DecisionsState> = combine(
        listener.listen(session.organizationId, listOf(PlannedQuery.All("warningResolutions"))),
        listener.listen(session.organizationId, listOf(PlannedQuery.All("acceptedBookingClashes"))),
        ::Pair,
    ).mapLatestAgain<Pair<PlannedRows, PlannedRows>, DecisionsState>(listener.retryAsks, { it == DecisionsState.RulesUnavailable }) { (resolutions, accepted) ->
        if (resolutions.failedSources > 0 || accepted.failedSources > 0) return@mapLatestAgain DecisionsState.Failed
        DecisionsState.Ready(
            warningDecisions(engine, resolutions.documents, accepted.documents, zone) ?: return@mapLatestAgain DecisionsState.RulesUnavailable,
            resolutions.documents,
            fromCache = resolutions.fromCache || accepted.fromCache,
        )
    }.onStart { emit(DecisionsState.NotLoaded) }.answerStands(DecisionsState.NotLoaded) { it is DecisionsState.Ready }.shareIn(scope, sharing, 1)

    /**
     * The `dismissedWarnings` documents, live (RULEBOOK §5: their ids are the qualification dismissals'
     * `qualificationDismissKey`s). iOS `loadDismissedQualificationKeys` + `startDismissedWarningsListener`. Started only
     * while a screen collects it (Warnings).
     */
    val dismissedWarnings: Flow<PlannedRows> =
        listener.listen(session.organizationId, listOf(PlannedQuery.All("dismissedWarnings"))).shareIn(scope, sharing, 1)

    /**
     * The working hours in effect on each day (`dailyOverviewSettings(...).payrollPolicy`) and the organisation's
     * working-hours state (`payrollPolicyState`, which the clash rules read per booking day). Null when the engine had
     * no answer, or (the rulebook's own answer) the organisation document is not loaded.
     */
    suspend fun settings(orgData: JsonObject, dayKeys: List<String>, now: Long): Map<String, JsonObject>? {
        val wanted = dayKeys.distinct()
        // The answer depends on the organisation document, the day and `now` only: kept until the document or the
        // organisation's day changes, and the missing days asked in trips of 250 (`dailyOverviewSettingsBatch`).
        val known = synchronized(settingsLock) {
            if (settingsNow != now || (settingsOrg !== orgData && settingsOrg != orgData)) {
                settingsOrg = orgData
                settingsNow = now
                settingsByDay.clear()
            }
            HashMap(settingsByDay)
        }
        val missing = wanted.filter { it !in known }
        val answers = engine.dailyOverviewSettingsBatch(missing.map { key ->
            JsonObject(mapOf(
                "organizationId" to JsonPrimitive(session.organizationId),
                "liveOrganizationId" to JsonPrimitive(session.organizationId),
                "data" to orgData,
                "dayKey" to JsonPrimitive(key),
                "timeZone" to JsonPrimitive(zone),
                "now" to JsonPrimitive(DailyOverviewInput.iso(now)),
            ))
        }) ?: return null
        val found = missing.zip(answers).toMap()
        synchronized(settingsLock) {
            if (settingsOrg === orgData && settingsNow == now) settingsByDay.putAll(found)
        }
        return wanted.associateWith { known[it] ?: found.getValue(it) }
    }

    private val settingsLock = Any()
    private var settingsOrg: JsonObject? = null
    private var settingsNow: Long? = null
    private val settingsByDay = HashMap<String, JsonObject>()

    /**
     * The rows whose stored instant falls on one of the organisation days [firstDayKey]…[lastDayKey], each with its
     * `dayKey`. The instant bounds are the rulebook's (`organizationDayStartMs`); the day is `dayKeyInOrganizationZone`.
     */
    suspend fun onDays(rows: List<JsonObject>, firstDayKey: String, lastDayKey: String): List<JsonObject>? {
        val fromMs = engine.organizationDayStartMs(firstDayKey, zone) ?: return null
        val after = engine.addCalendarDayKeys(lastDayKey, 1) ?: return null
        val toMs = engine.organizationDayStartMs(after, zone) ?: return null
        val inRange = rows.filter { row ->
            val dayKey = row.text("dayKey")
            if (dayKey != null) dayKey in firstDayKey..lastDayKey else dateMs(row)?.let { it in fromMs until toMs } == true
        }
        val missing = inRange.filter { it.text("dayKey") == null }
        val keys = engine.dayKeysInOrganizationZone(missing.map { DailyOverviewInput.iso(dateMs(it)!!) }, zone) ?: return null
        val byRow = missing.zip(keys).toMap()
        return inRange.mapNotNull { row ->
            val key = row.text("dayKey") ?: byRow[row] ?: return null
            if (key < firstDayKey || key > lastDayKey) null else JsonObject(row + ("dayKey" to JsonPrimitive(key)))
        }
    }

    /** True when [a] and [b] name the same document (`normalizeDocumentId` on both). Null when the engine had no answer. */
    suspend fun sameId(a: String?, b: String?): Boolean? {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val left = engine.normalizeDocumentId(a) ?: return null
        val right = engine.normalizeDocumentId(b) ?: return null
        return left.isNotEmpty() && left == right
    }

    /** True when [id] is one of [ids] (`normalizeDocumentId`). */
    suspend fun idIn(id: String?, ids: Collection<String>): Boolean? {
        for (candidate in ids) if (sameId(id, candidate) ?: return null) return true
        return false
    }

    /**
     * `normalizeDocumentId` of each of [ids], in one batch. An id's answer depends on nothing but the id, so those asked for
     * before are kept ([MAX_ID_KEYS]) and a page that is worked out again does not ask for its jobs' ids again. Null when any
     * had no answer.
     */
    suspend fun idKeys(ids: Collection<String>): Map<String, String>? {
        val keys = HashMap<String, String>()
        val missing = synchronized(idKeysKept) {
            ids.distinct().filter { id -> idKeysKept[id]?.let { keys[id] = it } == null }
        }
        val found = missing.zip(engine.normalizeDocumentIds(missing) ?: return null).toMap()
        synchronized(idKeysKept) {
            if (idKeysKept.size + found.size > MAX_ID_KEYS) idKeysKept.clear()
            if (found.size <= MAX_ID_KEYS) idKeysKept.putAll(found)
        }
        return keys + found
    }

    private val idKeysKept = HashMap<String, String>()

    /**
     * For each of [ids], the first of [rows] whose `id` is the same document's, exactly as `rows.firstOrNull { sameId(it.id, id) }`
     * finds it, but asked for all at once. An id no row has, and a blank one, is left out. The rows are asked about in trips of
     * [READ_EACH_PER_TRIP], no further than the last row looked for. Null when the engine had no answer.
     */
    suspend fun rowsWithIds(rows: List<JsonObject>, ids: Collection<String>): Map<String, JsonObject>? {
        val wanted = ids.filterTo(LinkedHashSet()) { it.isNotBlank() }
        val named = rows.mapNotNull { row -> row.text("id")?.takeIf(String::isNotBlank)?.let { it to row } }
        if (wanted.isEmpty() || named.isEmpty()) return emptyMap()
        val found = HashMap<String, JsonObject>()
        for (part in named.chunked(READ_EACH_PER_TRIP)) {
            val keys = idKeys(wanted + part.map { (id, _) -> id }) ?: return null
            val firsts = HashMap<String, JsonObject>()
            for ((id, row) in part) keys.getValue(id).takeIf(String::isNotEmpty)?.let { firsts.putIfAbsent(it, row) }
            for (id in wanted) if (id !in found) firsts[keys.getValue(id)]?.let { found[id] = it }
            if (found.size == wanted.size) break
        }
        return found
    }

    /** The [rows] whose [field] is one of [ids], as [idIn] finds them one at a time. Null when the engine had no answer. */
    suspend fun rowsOf(rows: List<JsonObject>, field: String, ids: Collection<String>): List<JsonObject>? {
        val wanted = ids.filter(String::isNotBlank)
        val named = rows.mapNotNull { row -> row.text(field)?.takeIf(String::isNotBlank)?.let { it to row } }
        if (wanted.isEmpty() || named.isEmpty()) return emptyList()
        val keys = idKeys(wanted + named.map { (id, _) -> id }) ?: return null
        val mine = wanted.mapNotNullTo(HashSet()) { keys.getValue(it).takeIf(String::isNotEmpty) }
        return named.mapNotNull { (id, row) -> row.takeIf { keys.getValue(id) in mine } }
    }

    /** The [rows] that occupy their day (`bookingOccupiesDay` of their `status`). Null when the engine had no answer. */
    suspend fun occupying(rows: List<JsonObject>): List<JsonObject>? {
        val occupies = engine.bookingsOccupyDay(rows.map { it["status"] }) ?: return null
        return rows.filterIndexed { at, _ -> occupies[at] }
    }

    /** `bookingJobId` of a labour (`bookings`) or manager schedule (`managerSiteBookings`) row. */
    suspend fun jobIdOf(booking: JsonObject, collection: String): Maybe<String>? =
        engine.bookingJobId(inCollection(booking, collection))

    /** [jobIdOf] each of [bookings], in one batch and in their order. */
    suspend fun jobIdsOf(bookings: List<JsonObject>, collection: String): List<Maybe<String>>? =
        engine.bookingJobIds(bookings.map { inCollection(it, collection) })

    /** [jobIdOf] each booking and its collection of [bookings], in order and all at once: null for one that had no answer, the others keep theirs. */
    suspend fun jobIdOfEach(bookings: List<Pair<JsonObject, String>>): List<Maybe<String>?> =
        engine.bookingJobIdEach(bookings.map { (booking, collection) -> inCollection(booking, collection) })

    private fun inCollection(booking: JsonObject, collection: String) = JsonObject(booking + ("collection" to JsonPrimitive(collection)))

    /**
     * The booking priced under [policy] (the working hours on its day): `payrollHoursResult`, `bookingHoursLabel`,
     * `payrollMultipliedHours`, and its times (`slotInterval` on `bookingStandardDayOn`, `formatClockMinutes`). iOS: `PayrollHoursEngine`,
     * `managerBookingClockSubtitle`, `managerBookingOtChipText`.
     */
    suspend fun price(booking: JsonObject, dayKey: String, policy: JsonElement): PricedBooking? {
        val input = JsonObject(buildMap {
            put("timeSlot", booking["timeSlot"] ?: JsonNull)
            put("isBreakRemoved", booking["isBreakRemoved"] ?: JsonPrimitive(false))
            booking["workStartTime"]?.takeUnless { it is JsonNull }?.let { put("workStartTime", it) }
            booking["workEndTime"]?.takeUnless { it is JsonNull }?.let { put("workEndTime", it) }
            booking["otMultiplierOverride"]?.takeUnless { it is JsonNull }?.let { put("otMultiplierOverride", it) }
        })
        val result = engine.payrollHoursResult(input, dayKey, policy, zone) ?: return null
        val label = engine.bookingHoursLabel(result)?.text("label") ?: return null
        val overtime = engine.payrollMultipliedHours(result) ?: return null
        val storedStart = booking.text("workStartTime")?.trim()?.ifEmpty { null }
        val storedEnd = booking.text("workEndTime")?.trim()?.ifEmpty { null }
        val (start, end) = if (storedStart != null && storedEnd != null) {
            storedStart to storedEnd
        } else {
            // A JSON null is the rulebook's own answer (no times for this slot that day), not a missing answer.
            val ownDay = engine.bookingStandardDayOn(policy, dayKey) ?: return null
            val interval = (engine.slotInterval(input, ownDay) ?: return null).value
            if (interval == null) {
                null to null
            } else {
                val s = (interval["start"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return null
                val e = (interval["end"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return null
                (engine.formatClockMinutes(s) ?: return null) to (engine.formatClockMinutes(e) ?: return null)
            }
        }
        return PricedBooking(booking, dayKey, result, label, overtime.value, start, end)
    }

    /**
     * The roster and catalogue as the clash and person rules take them (`BookingPersonInput`): accounts with their
     * former and same-email ids (`rosterPeople`), and the `operatives` rows (id, email). iOS: `myScheduleClashMarkerMap`
     * `people`, `ScheduleLeaveMarksInput.roster`.
     */
    suspend fun people(users: List<JsonObject>, operatives: List<JsonObject>, managers: List<JsonObject> = emptyList()): JsonObject? =
        engine.bookingPersonInput(users, operatives, managers)

    companion object {
        /** How many ids [idKeys] keeps the answers for: about 1 MB. */
        private const val MAX_ID_KEYS = 5_000

        /** The reader's stored instant (`dateMs`, UTC milliseconds). */
        fun dateMs(row: JsonObject): Long? = (row["dateMs"] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }

        /** A list's rows when every list has answered, else Loading / RulesUnavailable (for `combine` builders). */
        fun ready(vararg lists: Live?): List<Live.Rows>? = if (lists.any { it !is Live.Rows }) null else lists.map { it as Live.Rows }

        /**
         * True when the organisation document will not arrive as things stand: its read failed (and is retrying), or
         * the server answered that there is none. The screen then says "Couldn't load the rules — try again" instead of
         * waiting for ever. While only the cache has answered it may still come, so the screen keeps loading.
         */
        fun organizationDocumentMissing(doc: Live.Rows): Boolean = doc.items.isEmpty() && (doc.failedSources > 0 || !doc.fromCache)
    }
}
