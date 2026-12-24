package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.assignedQualificationExpiries
import us.projectplanner.android.rulebook.qualificationExpiryRows
import us.projectplanner.android.rulebook.withoutDismissedQualificationRows
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookingOccupiesDay
import us.projectplanner.android.rulebook.clashManagerIds
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.isClashApproved
import us.projectplanner.android.rulebook.isClashGroupApproved
import us.projectplanner.android.rulebook.isWarningActive
import us.projectplanner.android.rulebook.isWarningRowInScope
import us.projectplanner.android.rulebook.managerClashGroups
import us.projectplanner.android.rulebook.materialCutOffWarningRows
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.parseMaterialLines
import us.projectplanner.android.rulebook.parseMaterialSendRecords
import us.projectplanner.android.rulebook.resolveMaterialCutOffClock
import us.projectplanner.android.rulebook.unverifiedOperativeRows
import us.projectplanner.android.rulebook.operativeClashGroups
import us.projectplanner.android.rulebook.parseWarningDetection
import us.projectplanner.android.rulebook.scheduleRowPerson
import us.projectplanner.android.rulebook.sortWarningsByDate
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.warningLookaheadFallbackNotice
import us.projectplanner.android.rulebook.warningScopeFor
import us.projectplanner.android.rulebook.WarningSeverityCounts
import us.projectplanner.android.rulebook.warningSeverityCounts
import us.projectplanner.android.rulebook.warningsEmptyPriorityText
import us.projectplanner.android.rulebook.warningsEmptyTitle
import us.projectplanner.android.rulebook.warningsPriorityLegendText

/** One booking in a clash card. [start] and [end] are null when the rulebook gives the slot no times that day. */
data class ClashBooking(
    val id: String,
    val place: String,
    val start: String?,
    val end: String?,
    val hoursLabel: String,
)

/** One overlapping pair of a clash: what an approval writes and an un-approve deletes. */
data class ClashPair(
    val bookingAId: String,
    val bookingBId: String,
    /** The pair's `clashResolutionKey` as `operativeClashGroups` gave it; null for a manager clash's own pair. */
    val resolutionKey: String?,
)

/** One active warning row of the list, clash or not, sorted together by `sortWarningsByDate`. */
sealed interface WarningRow {
    /** The row's `resolutionKey` (its `warningResolutions` key). */
    val key: String
    val dayKey: String

    /**
     * The row's priority as the rulebook gave it (`severity`: "high", "medium" or "low"; RULEBOOK §5 "Priorities",
     * 1.137.0, P380), as iOS `Warning.severity`. Null when the row carried none: no badge, and
     * `warningSeverityCounts` does not count it.
     */
    val severity: String?
}

/** One clash warning: an operative cluster (`operativeClashGroups`) or a manager / admin clash (`managerClashGroups`). */
data class ClashCard(
    /** The group's `resolutionKey`. */
    override val key: String,
    /** "operative" or "manager". */
    val kind: String,
    override val dayKey: String,
    val personName: String,
    val bookings: List<ClashBooking>,
    /**
     * The pairs an approval writes and an un-approve deletes (iOS `clashApprovalPairs`): every overlapping pair of an
     * operative cluster (`operativeClashGroups(...).pairs`), else the manager clash's own pair.
     */
    val pairs: List<ClashPair> = emptyList(),
    /** A manager clash's own `mgr-clash-…` key (`clashApprovalWrites`' `resolutionKey`); null for an operative cluster. */
    val ownKey: String? = null,
    /** The group's `severity` (`operativeClashGroups` "high", `managerClashGroups` "medium"). */
    override val severity: String? = null,
) : WarningRow

/**
 * A warning row other than a clash, with the rulebook's own [title] and [message]; the page shows it as the rulebook's
 * card ([NoticeCard], built from [rule]): qualification expiry rows (`qualificationExpiryRows`, `withoutDismissedQualificationRows`),
 * unverified accounts (`unverifiedOperativeRows`, no day: [dayKey] is empty, as iOS sorts them undated), material
 * cut-off rows (`materialCutOffWarningRows`, dated tomorrow), unbooked labour (`unbookedLabourRows`, one row per
 * person and day, with no title: the rule gives none, known issue #108) and annual leave (`leaveCoverageRowsForDays`:
 * "Booked during annual leave" and "Half-day unbooked", with the rule's title).
 */
data class NoticeRow(
    override val key: String,
    /** [QUALIFICATION], [UNVERIFIED], [MATERIALS], [UNBOOKED] or [LEAVE]. */
    val kind: String,
    override val dayKey: String,
    val title: String,
    val message: String,
    /** A material row's job (`projectLabel`, the rulebook's "{job number} {site name}"); null for the other kinds. */
    val detail: String? = null,
    /** The row's `severity` ("low" for all three kinds, as the rulebook gives it). */
    override val severity: String? = null,
    /** The rule's own row, whole: what `warningCard`, `warningDismissRequest` and `unbookedWarningDays` take back. */
    val rule: JsonObject? = null,
) : WarningRow {
    companion object {
        const val QUALIFICATION = "qualification"
        const val UNVERIFIED = "unverified"
        const val MATERIALS = "materials"
        /** Unbooked labour (`unbookedLabourRows`, [UnbookedWarningRows]): no title; the rulebook's `message`. */
        const val UNBOOKED = "unbooked"
        /** Annual leave (`leaveCoverageRowsForDays`, [LeaveWarningRows]): the rulebook's `title` and `message`. */
        const val LEAVE = "leave"
    }
}

/** The material lines and send records of tomorrow's booked jobs (iOS `WarningsMaterialCutOffLoad`). */
internal sealed interface MaterialReads {
    data object Loading : MaterialReads
    data object RulesUnavailable : MaterialReads
    data class Ready(
        /** Each line with the job (its `projects` row id) it was read for. */
        val lines: List<Pair<String, JsonObject>>,
        val records: List<JsonObject>,
        /** The jobs whose lines were read; the others get no cut-off row this time, as iOS (`loadedProjectIds`). */
        val loadedJobIds: Set<String>,
        /** Only this phone's cache has answered some job's lines or send records so far (Warnings waits for the server). */
        val fromCache: Boolean = false,
    ) : MaterialReads
}

sealed interface WarningsState {
    data object Loading : WarningsState

    /**
     * An input every check needs could not be read, or a rule every check needs had no answer: "Couldn't load the
     * rules — try again". [failed] names it in developer words ("organisation document", "warningScopeFor"), for the
     * page's small "Details" line and the log, so the cause can be found without a device log.
     */
    data class RulesUnavailable(val failed: String) : WarningsState
    data class Ready(
        /** Active rows (clashes and qualification rows), sorted by `sortWarningsByDate`. */
        val active: List<WarningRow>,
        /** Approved clashes ("Approved clashes": noted on the weekly report). */
        val approved: List<ClashCard>,
        /** `warningLookaheadFallbackNotice`, when the saved number of days could not be used. */
        val fallbackNotice: String?,
        val fromCache: Boolean,
        val failedSources: Int,
        /** The stored approval documents, for an un-approve ([ClashApprovals.unapprove]). */
        val decisions: DecisionsState.Ready? = null,
        /**
         * The checks that could not run this time (their rule had no answer), in developer words
         * ([WarningsData.CHECK_QUALIFICATIONS] …): their rows are left out, never guessed, and the page says some checks
         * could not run. iOS leaves such a family out too (`WarningsComputation.generate`).
         */
        val skipped: List<String> = emptyList(),
        /**
         * Shown before any server answer: only this phone's cache had answered and the phone was offline, or the wait
         * for the server ran out ([WarningsData.waitForServer]). The page shows its offline label; Home never says
         * "All clear" on it.
         */
        val cacheOnly: Boolean = false,
        /**
         * `warningSeverityCounts` over [active] (the hero's High / Medium / Low and its total, iOS `WarningsService.totals`
         * over `uniqueActive`: a row repeating a key counts once). Null only on a list made without the last step
         * ([WarningsData.withCounts]); the page and Home then count [active].
         */
        val counts: WarningSeverityCounts? = null,
        /** The rulebook's words for the hero legend and the empty state ([WarningsWords]). */
        val words: WarningsWords? = null,
        /**
         * The checks still loading their own inputs ([WarningsData.CHECK_UNBOOKED], [WarningsData.CHECK_ANNUAL_LEAVE]:
         * the leave records or the bank holidays): the rest of the list is shown, these chips show "–" and Home shows
         * no figure until they have run.
         */
        val waiting: List<String> = emptyList(),
        /** The rulebook's cards for [active]'s rows other than clashes ([WarningCards]), when the page asked for them. */
        val cards: NoticeCards = NoticeCards(),
    ) : WarningsState
}

/** The rulebook's Warnings words (1.137.0, P380): the hero legend and the empty state's title and line. */
data class WarningsWords(
    /** `WARNINGS_PRIORITY_LEGEND_TEXT`. */
    val legend: String,
    /** `WARNINGS_EMPTY_TITLE`. */
    val emptyTitle: String,
    /** `WARNINGS_EMPTY_PRIORITY_TEXT`. */
    val emptyText: String,
)

/**
 * Warnings, read only, booking clashes (RULEBOOK §5, §10, §17). iOS: `WarningsDetailView` over
 * `WarningsComputation` (operative and manager clash rows) and `WarningResolutionStore`.
 *
 * The days are today's Warnings clash days (`clashScanDays` over the organisation's warning detection and invoicing
 * settings and the booked days). Operative clusters: `operativeClashGroups`, hidden once every pair is approved,
 * dismissed or accepted (`isClashGroupApproved` over the resolved keys), approved with `isClashGroupApproved` over the
 * approved keys. Manager / admin clashes: `managerClashGroups` with `clashManagerIds`, `isWarningActive` and
 * `isClashApproved`. A manager sees the rows in their scope (`warningScopeFor`, `isWarningRowInScope`). Rows are sorted
 * with `sortWarningsByDate`. People are named from `scheduleRowPerson` (the account's or catalogue row's name).
 *
 * Qualification rows (wave 4 slice 2): each operatives row's `assignedQualificationExpiries`, then
 * `qualificationExpiryRows` in the viewer's scope, without the expired rows dismissed in `dismissedWarnings`
 * (`withoutDismissedQualificationRows`) and without rows resolved in `warningResolutions` (`isWarningActive`), as iOS
 * `WarningsComputation.qualificationRows`. Listed with the rulebook's title and message only.
 *
 * Unverified accounts (wave 8, known issue #109): `unverifiedOperativeRows` over the `operatives` rows and the
 * `users` rows as their readers give them, in the viewer's scope, without rows resolved in `warningResolutions`, as iOS
 * `WarningsComputation.unverifiedRows`. Material cut-off rows: `materialCutOffWarningRows` over tomorrow's booked jobs'
 * material lines and send records (read per job, as iOS `WarningsMaterialCutOffLoad`), the labour bookings from today to
 * the day after tomorrow, the jobs and the organisation's cut-off clock (`resolveMaterialCutOffClock`), as iOS
 * `WarningsComputation.materialCutOffRows`. The rule reads the clock, so it is asked again each minute
 * ([cutOffTicks]); everything else waits for a data change or midnight. Both are listed with the rulebook's title and
 * message, whether or not clashes are detected (as iOS).
 *
 * Unbooked labour ([UnbookedWarningRows]): `unbookedScanDays` with the region's bank holidays, then
 * `unbookedLabourInputFromRecords` and `unbookedLabourRows` over the folded roster (`rosterPeople`), the labour and
 * manager bookings, the leave records and the viewer's scope, without dismissed rows (`isWarningActive`). It needs the
 * leave records and the bank holidays: while either loads the family waits ([WarningsState.Ready.waiting]: the rest is
 * listed, its chip shows "–"); when either can't be read, or a rule has no
 * answer, the family is left out and named ([WarningsState.Ready.skipped]), never a 0.
 *
 * Annual leave ([LeaveWarningRows], 1.148.0, P166): `leaveCoverageRowsForDays` over the clash window's days (the
 * coverage window, as iOS and web scan leave) with the folded roster (`rosterPeople`), the leave records
 * (`labourHolidayInput`), the bookings with their `dayKey`, the jobs and the region's bank holidays, then
 * `isWarningRowInScope` and `isWarningActive`. Like unbooked labour it waits for the leave records and the bank
 * holidays and is named as not run when either can't be read.
 *
 * Each row keeps the rulebook's `severity` and the list's High / Medium / Low figures are `warningSeverityCounts`
 * (1.137.0, P380). For the page, the rows other than clashes are drawn as the rulebook's cards with their Dismiss
 * ([WarningCards], 1.149.0, P63 / P64); [WarningDismissals] writes it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    /**
     * [BankHolidays.watch]: the region's bank holidays for the organisation document and the years asked. Nobody is
     * unbooked on one (RULEBOOK §5, 1.120.0). No default: without them the unbooked rows would list everyone.
     */
    private val watchHolidays: (Flow<JsonObject?>, Flow<Set<Int>>) -> Flow<BankHolidayYears>,
) {
    private val listener get() = sources.listener
    private val org = sources.org
    private val zone get() = sources.zone

    /**
     * The jobs (their `projects` row ids) with a labour booking tomorrow that takes the day (`bookingOccupiesDay`), as
     * iOS picks the jobs whose lines it reads. `materialCutOffWarningRows` still decides which of them warn.
     */
    private suspend fun tomorrowJobIds(labour: Live?, jobs: Live?, now: Long): ReadState<List<String>> {
        val unavailable = ReadState.RulesUnavailable
        if (labour is Live.RulesUnavailable || jobs is Live.RulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(labour, jobs) ?: return ReadState.Loading
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val tomorrow = engine.addCalendarDayKeys(today, 1) ?: return unavailable
        val onTomorrow = sources.onDays(rows[0].items, tomorrow, tomorrow) ?: return unavailable
        val keys = jobKeys(rows[1].items) ?: return unavailable
        val ids = LinkedHashSet<String>()
        for (booking in onTomorrow) {
            if (!(engine.bookingOccupiesDay(booking["status"]) ?: return unavailable)) continue
            val job = jobRowOf(booking, keys) ?: return unavailable
            job.value?.let(ids::add)
        }
        return ReadState.Ready(ids.sorted())
    }

    /**
     * The jobs' row ids by the key the rulebook compares ids on (`normalizeDocumentIds`, one trip for all of them, as
     * `HomeOverviewData.jobsByKey`). The first job wins when two share a key. Null: no answer.
     */
    private suspend fun jobKeys(jobs: List<JsonObject>): Map<String, String>? {
        val ids = jobs.mapNotNull { it.text("id")?.takeIf(String::isNotBlank) }
        val keys = engine.normalizeDocumentIds(ids) ?: return null
        val byKey = LinkedHashMap<String, String>()
        keys.forEachIndexed { i, key -> if (key.isNotEmpty() && key !in byKey) byKey[key] = ids[i] }
        return byKey
    }

    /** The `projects` row id of a labour booking's job (`bookingJobId`, `normalizeDocumentId`); null value: none read. */
    private suspend fun jobRowOf(booking: JsonObject, jobKeys: Map<String, String>): Maybe<String>? {
        val jobId = (sources.jobIdOf(booking, "bookings") ?: return null).value?.takeIf(String::isNotBlank) ?: return Maybe(null)
        val key = engine.normalizeDocumentId(jobId) ?: return null
        return Maybe(jobKeys[key])
    }

    /** Each job's `materials` and `materialSendRecords` (`projectId in jobIdQueryValues([job])`), through their readers. */
    private fun materialReads(jobIds: List<String>): Flow<MaterialReads> {
        if (jobIds.isEmpty()) return flowOf(MaterialReads.Ready(emptyList(), emptyList(), emptySet()))
        val organizationId = sources.session.organizationId
        val perJob = jobIds.map { id ->
            combine(
                listener.readRows(organizationId, jobQueries(engine, "materials", id)) { engine.parseMaterialLines(it, zone) },
                listener.readRows(organizationId, jobQueries(engine, "materialSendRecords", id)) { engine.parseMaterialSendRecords(it, zone) },
            ) { lines, records -> Triple(id, lines, records) }
        }
        return combine(perJob) { reads ->
            if (reads.any { it.second is Live.RulesUnavailable || it.third is Live.RulesUnavailable }) return@combine MaterialReads.RulesUnavailable
            val lines = ArrayList<Pair<String, JsonObject>>()
            val records = ArrayList<JsonObject>()
            val loaded = LinkedHashSet<String>()
            var cached = false
            for ((id, l, r) in reads) {
                l as Live.Rows
                r as Live.Rows
                if ((l.fromCache && l.failedSources == 0) || (r.fromCache && r.failedSources == 0)) cached = true
                // A job whose lines could not be read gets no row: a failed read is never "nothing ordered" (iOS).
                if (l.failedSources > 0) continue
                loaded += id
                l.items.forEach { lines += id to it }
                if (r.failedSources == 0) records += r.items
            }
            MaterialReads.Ready(lines, records, loaded, cached)
        }
    }

    private val materials: Flow<MaterialReads> =
        combine(org.bookings, org.jobs, sources.midnight) { labour, jobs, now -> Triple(labour, jobs, now) }
            .mapLatest { (labour, jobs, now) -> tomorrowJobIds(labour, jobs, now) }
            .distinctUntilChanged()
            .flatMapLatest { asked ->
                when (asked) {
                    ReadState.Loading -> flowOf(MaterialReads.Loading)
                    ReadState.RulesUnavailable -> flowOf(MaterialReads.RulesUnavailable)
                    is ReadState.Ready -> materialReads(asked.value)
                }
            }
            .distinctUntilChanged()

    /**
     * The time now and again each minute, for `materialCutOffWarningRows` (its rows start at the organisation's cut-off
     * clock; the rule decides, with the organisation's zone). Real time even under a test dispatcher.
     */
    private val cutOffTicks: Flow<Long> = flow {
        while (true) {
            emit(sources.nowMs())
            delay(60_000)
        }
    }.flowOn(Dispatchers.Default)

    /**
     * The unbooked scan's window without the bank holidays (`unbookedScanDays`; its first and last day do not depend on
     * them), at each organisation midnight. Null while the organisation document loads or without an answer.
     */
    private val unbookedWindow: Flow<JsonObject?> = combine(sources.organizationDocument, sources.midnight) { doc, now -> doc to now }
        .mapLatest { (doc, now) ->
            val orgData = (doc as? Live.Rows)?.items?.firstOrNull() ?: return@mapLatest null
            val detection = engine.parseWarningDetection(detectionOf(orgData)) ?: return@mapLatest null
            UnbookedWarningRows.window(engine, orgData, detection, now, zone, null)
        }
        .distinctUntilChanged()

    /** The rulebook's coverage window (`coverageWindow`, iOS and web the same), which the leave rows scan. */
    private val leaveWindow: Flow<JsonObject?> = combine(sources.organizationDocument, sources.midnight) { doc, now -> doc to now }
        .mapLatest { (doc, now) ->
            val orgData = (doc as? Live.Rows)?.items?.firstOrNull() ?: return@mapLatest null
            coverageWindowFor(engine, orgData, now, zone)
        }
        .distinctUntilChanged()

    /** The region's bank holidays for the years of the unbooked and leave windows. */
    private val bankHolidays: Flow<BankHolidayYears> = watchHolidays(
        sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() },
        combine(unbookedWindow, leaveWindow) { unbooked, leave ->
            listOfNotNull(unbooked, leave).flatMap { UnbookedWarningRows.years(it) ?: emptySet() }.toSet()
        }.distinctUntilChanged(),
    )

    /**
     * The organisation days the scan reads (the day before the clash window to its last day, and the unbooked window),
     * for `SessionDataViewModel.need`. Null while the organisation document loads or when the rulebook does not answer.
     */
    fun scanWindow(): Flow<List<String>?> = combine(sources.organizationDocument, sources.midnight) { doc, now -> doc to now }
        .mapLatest { (doc, now) ->
            val orgData = (doc as? Live.Rows)?.items?.firstOrNull() ?: return@mapLatest null
            val window = clashScanDaysFor(engine, orgData, null, now, zone) ?: return@mapLatest null
            val first = window.text("startDayKey") ?: return@mapLatest null
            val last = window.text("endDayKey") ?: return@mapLatest null
            var day = engine.addCalendarDayKeys(first, -1) ?: return@mapLatest null
            val days = mutableListOf<String>()
            while (day <= last && days.size < MAX_SCAN_DAYS) {
                days += day
                day = engine.addCalendarDayKeys(day, 1) ?: return@mapLatest null
            }
            // The unbooked window's days (`unbookedScanDays`), so every booking it reads is downloaded.
            val detection = engine.parseWarningDetection(detectionOf(orgData)) ?: return@mapLatest null
            val unbooked = UnbookedWarningRows.window(engine, orgData, detection, now, zone, null) ?: return@mapLatest null
            var unbookedDay = unbooked.text("startDayKey") ?: return@mapLatest null
            val unbookedLast = unbooked.text("endDayKey") ?: return@mapLatest null
            while (unbookedDay <= unbookedLast && days.size < 2 * MAX_SCAN_DAYS) {
                if (unbookedDay !in days) days += unbookedDay
                unbookedDay = engine.addCalendarDayKeys(unbookedDay, 1) ?: return@mapLatest null
            }
            // The material cut-off reads today's to the day after tomorrow's labour bookings (iOS `materialCutOffBookings`).
            val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return@mapLatest null
            var extra = today
            repeat(3) {
                if (extra !in days) days += extra
                extra = engine.addCalendarDayKeys(extra, 1) ?: return@mapLatest null
            }
            days.sorted()
        }
        .distinctUntilChanged()

    /**
     * The warnings, published only once every input has a server answer or has failed ([untilServerAnswers], as iOS
     * `scanWhenInputsHaveLoaded` waits for `WarningInputsReadiness`): never a count or an all-clear from this phone's
     * cache while the server may still answer. [online] is the phone's connection
     * ([us.projectplanner.android.data.offline.Connectivity.isOnline]); offline, the cached list is shown with the
     * page's offline label, as iOS shows its "Last updated" label over a scan of what its stores hold; so it is when
     * the server has not answered within [WAIT_FOR_SERVER_MS] (iOS shows its saved list and "Weak signal" then).
     * [online] has no default: a caller that left it out would be treated as always online.
     * [cards]: also build the page's cards and their Dismiss ([WarningCards]); Home only counts, so it does not ask.
     */
    fun clashes(direction: String, online: Flow<Boolean>, cards: Boolean = false): Flow<WarningsState> {
        val inputs: List<Flow<Any?>> = listOf(
            org.viewer, sources.organizationDocument, org.users, org.operatives, org.managers, org.bookings,
            org.managerBookings, org.jobs, sources.decisions, sources.midnight, sources.dismissedWarnings, materials,
            org.leave, bankHolidays,
        )
        val scan = combine(inputs) { it.toList() }
            .mapLatest { values -> build(direction, values) }
            // A large organisation's scan (hundreds of people over a payment run) stays off the main thread.
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .flatMapLatest { built -> withMaterialRows(built, direction) }
            .distinctUntilChanged()
            .mapLatest { state -> withCounts(engine, state) }
            .mapLatest { state -> 
                // Off the main thread: a payment run of a large organisation can list a thousand unbooked rows.
                if (cards && state is WarningsState.Ready) state.copy(cards = withContext(Dispatchers.Default) { WarningCards.of(engine, state.active) }) else state
            }
            .distinctUntilChanged()
        return waitForServer(scan, online)
    }

    /** What [build] made, and `materialCutOffWarningRows`' input without `now` (null: nothing to ask). */
    private data class Built(val state: WarningsState, val materialInput: JsonObject? = null, val decisions: JsonObject? = null)

    /**
     * The built list with the material cut-off rows added, asked again each minute ([cutOffTicks]), then sorted with
     * the others (`sortWarningsByDate`). Rows resolved in `warningResolutions` are left out (`isWarningActive`). When
     * the rule has no answer the other rows stay and the check is named in [WarningsState.Ready.skipped], as iOS
     * (`WarningsComputation.generate` adds no material rows when `materialCutOffWarningRows` is nil).
     */
    private fun withMaterialRows(built: Built, direction: String): Flow<WarningsState> {
        val state = built.state
        val input = built.materialInput
        val decisions = built.decisions
        if (state !is WarningsState.Ready || input == null || decisions == null) return flowOf(state)
        return cutOffTicks
            .mapLatest { now -> materialRows(input, decisions, now) }
            .distinctUntilChanged()
            .mapLatest { rows ->
                rows ?: return@mapLatest state.copy(skipped = state.skipped + CHECK_MATERIALS)
                if (rows.isEmpty()) return@mapLatest state
                val merged = sorted((state.active + rows).map { it to it }, direction)
                    ?: return@mapLatest WarningsState.RulesUnavailable("sortWarningsByDate")
                state.copy(active = merged)
            }
    }

    /** `materialCutOffWarningRows` at [now], as rows, without the resolved ones. Null without an answer. */
    private suspend fun materialRows(input: JsonObject, decisions: JsonObject, now: Long): List<NoticeRow>? {
        val rows = engine.materialCutOffWarningRows(WarningNoticeInputs.withNow(input, now)) ?: return null
        return rows.mapNotNull { row ->
            val key = (row.text("resolutionKey") ?: row.text("id"))?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val dayKey = row.text("dayKey") ?: return@mapNotNull null
            if (!(engine.isWarningActive(JsonObject(mapOf("resolutionKey" to JsonPrimitive(key))), decisions) ?: return null)) return@mapNotNull null
            NoticeRow(key, NoticeRow.MATERIALS, dayKey, row.text("title").orEmpty(), row.text("message").orEmpty(), row.text("projectLabel"), row.text("severity"), rule = row)
        }
    }

    /**
     * The scan. The inputs every check needs (as iOS `WarningInputsReadiness`: the viewer, the organisation document,
     * the people, both kinds of booking, the jobs) and the approvals are waited for; one that can't be read, or a rule
     * every check needs with no answer, is "Couldn't load the rules — try again" naming what failed
     * ([WarningsState.RulesUnavailable.failed]). Each family of rows (qualifications, unverified accounts, operative
     * clashes, manager clashes, material cut-off) stands on its own, as iOS `WarningsComputation.generate` adds a family
     * only when its rule answered: a family with no answer is left out and named in [WarningsState.Ready.skipped].
     * Nothing is ever guessed.
     */
    private suspend fun build(direction: String, values: List<Any?>): Built {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 8).map { it as Live? }
        val decisions = values[8] as DecisionsState
        val now = values[9] as Long
        val dismissed = values[10] as PlannedRows
        val materialReads = values[11] as MaterialReads
        val leave = values[12] as Live?
        val holidays = values[13] as BankHolidayYears
        fun fail(what: String) = Built(WarningsState.RulesUnavailable(what))
        val loading = Built(WarningsState.Loading)
        missingInput(viewer, lists, decisions)?.let { return fail(it) }
        if (viewer !is ViewerState.Ready || decisions !is DecisionsState.Ready) return loading
        val approvals: DecisionsState.Ready = decisions
        if (materialReads is MaterialReads.Loading) return loading
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]
        val labour = rows[4]; val schedule = rows[5]; val jobs = rows[6]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) fail(INPUTS[0]) else loading
        val read = viewer.viewer
        // Every input the scan read, the approvals, the dismissals and tomorrow's material reads included: until each
        // has a server answer (or failed), the list is only the cache's and is not shown online ([untilServerAnswers]).
        val leaveRows = leave as? Live.Rows
        val fromCache = rows.any { it.fromCache } || approvals.fromCache ||
            (dismissed.fromCache && dismissed.failedSources == 0) || (materialReads as? MaterialReads.Ready)?.fromCache == true ||
            (leaveRows != null && leaveRows.fromCache && leaveRows.failedSources == 0)
        val failed = rows.sumOf { it.failedSources }
        val skipped = ArrayList<String>()
        // Families still loading their own inputs (the leave records, the bank holidays): the rest of the list is shown
        // and these show "–" meanwhile, never a 0 (review of #373, L1).
        val waiting = ArrayList<String>()

        val detection = engine.parseWarningDetection(detectionOf(orgData)) ?: return fail("parseWarningDetection")
        // The window first (every weekend day counted), then the days that hold bookings (`bookedDayKeys`).
        val window = clashScanDaysFor(engine, orgData, null, now, zone) ?: return fail("clashScanDays")
        val first = window.text("startDayKey") ?: return fail("clashScanDays")
        val last = window.text("endDayKey") ?: return fail("clashScanDays")
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return fail("dayKeyInOrganizationZone")
        // The day before too: an overnight booking runs into the first morning.
        val dayBefore = engine.addCalendarDayKeys(first, -1) ?: return fail("addCalendarDayKeys")
        val labourRows = (sources.onDays(labour.items, dayBefore, last) ?: return fail("bookings days"))
            .filter { engine.bookingOccupiesDay(it["status"]) ?: return fail("bookingOccupiesDay") }
        val scheduleRows = sources.onDays(schedule.items, dayBefore, last) ?: return fail("manager bookings days")
        val booked = (labourRows + scheduleRows).mapNotNull { it.text("dayKey") }.distinct().sorted()
        val scan = clashScanDaysFor(engine, orgData, booked, now, zone) ?: return fail("clashScanDays")
        val scanDays = (scan["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet() ?: return fail("clashScanDays")
        // As iOS `warningScanWindow`: the window's own reason, else why the saved number of days could not be used.
        val reason = scan.text("fallbackReason") ?: detection.text("clashLookaheadDaysFallback")
        val notice = reason?.let { why -> (engine.warningLookaheadFallbackNotice(why) ?: return fail("warningLookaheadFallbackNotice")).value }

        val people = sources.people(users.items, operatives.items, managers.items) ?: return fail("people")
        val scope = engine.warningScopeFor(scopeInputFor(read, users.items, people, jobs.items, managers.items)) ?: return fail("warningScopeFor")
        val all = decisions.decisions
        // iOS reads the dismissals once per scan and treats a failed read as none (a refused read hides nothing).
        val dismissedKeys = if (dismissed.failedSources > 0) emptyList() else dismissed.documents.map { it.id }
        val qualifications = qualificationRows(operatives.items, scope, dismissedKeys, all, now) ?: emptyList<NoticeRow>().also { skipped += CHECK_QUALIFICATIONS }
        val unverified = unverifiedRows(operatives.items, users.items, scope, all, now) ?: emptyList<NoticeRow>().also { skipped += CHECK_UNVERIFIED }
        val unbooked = when (val family = unbookedRows(orgData, detection, now, today, users.items, operatives.items, labour.items, schedule.items, leave, holidays, scope, all)) {
            RowFamily.Waiting -> emptyList<NoticeRow>().also { waiting += CHECK_UNBOOKED }
            RowFamily.Skipped -> emptyList<NoticeRow>().also { skipped += CHECK_UNBOOKED }
            is RowFamily.Rows -> family.rows
        }
        val onLeave = when (val family = leaveRows(detection, orgData, now, today, users.items, operatives.items, jobs.items, labour.items, schedule.items, leave, holidays, scope, all)) {
            RowFamily.Waiting -> emptyList<NoticeRow>().also { waiting += CHECK_ANNUAL_LEAVE }
            RowFamily.Skipped -> emptyList<NoticeRow>().also { skipped += CHECK_ANNUAL_LEAVE }
            is RowFamily.Rows -> family.rows
        }
        val notices = qualifications + unverified + unbooked + onLeave
        // Tomorrow's material lines could not be read through the rulebook: no material rows, as iOS.
        val materialInput = (materialReads as? MaterialReads.Ready)?.let { materialInput(orgData, jobs.items, labour.items, it, scope, today) }
        if (materialInput == null) skipped += CHECK_MATERIALS

        fun ready(active: List<WarningRow>, approved: List<ClashCard>) =
            Built(WarningsState.Ready(active, approved, notice, fromCache, failed, approvals, skipped.toList(), waiting = waiting.toList()), materialInput, all)

        if (detection.flag("detectClashes") == false) {
            val sortedNotices = sorted(notices.map { it to it }, direction) ?: return fail("sortWarningsByDate")
            return ready(sortedNotices, emptyList())
        }

        val active = ArrayList<Pair<WarningRow, WarningRow>>()
        val approved = ArrayList<Pair<ClashCard, ClashCard>>()
        notices.forEach { active += it to it }
        val clashes = clashRows(labourRows, scheduleRows, scanDays, today, orgData, now, people, scope, all, users.items, operatives.items, managers.items, jobs.items)
        if (clashes.operative == null) skipped += CHECK_OPERATIVE_CLASHES
        if (clashes.manager == null) skipped += CHECK_MANAGER_CLASHES
        for (family in listOfNotNull(clashes.operative, clashes.manager)) {
            family.active.forEach { active += it to it }
            family.approved.forEach { approved += it to it }
        }
        val sortedActive = sorted(active, direction) ?: return fail("sortWarningsByDate")
        val sortedApproved = sorted(approved, direction) ?: return fail("sortWarningsByDate")
        return ready(sortedActive, sortedApproved)
    }

    /** Where the unbooked-labour or annual-leave family stands for one scan. */
    private sealed interface RowFamily {
        /**
         * The leave records or the bank holidays are still loading: this family waits ([WarningsState.Ready.waiting]),
         * never a list that names everyone on a bank holiday or on leave.
         */
        data object Waiting : RowFamily

        /** An input could not be read or a rule had no answer: left out and named. */
        data object Skipped : RowFamily
        data class Rows(val rows: List<NoticeRow>) : RowFamily
    }

    /**
     * The annual-leave rows ([LeaveWarningRows]) over the rulebook's coverage window (`coverageWindow`, as iOS
     * `leaveRows(coverageStart:coverageEnd:)` and web `computeWarningCoverageWindow`), with today's working hours
     * (`dailyOverviewSettings`) and the region's bank holidays. The leave records and the bank holidays must have loaded
     * (the family waits while they load); one that can't be read, or a rule with no answer, leaves the family out.
     */
    private suspend fun leaveRows(
        detection: JsonObject,
        orgData: JsonObject,
        now: Long,
        today: String,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        jobs: List<JsonObject>,
        labour: List<JsonObject>,
        schedule: List<JsonObject>,
        leave: Live?,
        holidays: BankHolidayYears,
        scope: JsonObject,
        decisions: JsonObject,
    ): RowFamily {
        if (leave == null) return RowFamily.Waiting
        val records = (leave as? Live.Rows)?.takeIf { it.failedSources == 0 } ?: return RowFamily.Skipped
        // The rulebook's coverage window (iOS and web `coverageWindow`): in "Full week" mode Monday to Friday, where the
        // clash window without booked days counts the weekend too (review of #382, M1).
        val window = coverageWindowFor(engine, orgData, now, zone) ?: return RowFamily.Skipped
        val first = window.text("startDayKey") ?: return RowFamily.Skipped
        val last = window.text("endDayKey") ?: return RowFamily.Skipped
        val years = UnbookedWarningRows.years(window) ?: return RowFamily.Skipped
        if (holidays.rulesUnavailable) return RowFamily.Skipped
        when (holidays.status(years)) {
            HolidayStatus.Loading -> return RowFamily.Waiting
            HolidayStatus.Missing -> return RowFamily.Skipped
            HolidayStatus.Loaded -> Unit
        }
        val daySettings = sources.settings(orgData, listOf(today), now)?.get(today) ?: return RowFamily.Skipped
        val labourInWindow = sources.onDays(labour, first, last) ?: return RowFamily.Skipped
        val scheduleInWindow = sources.onDays(schedule, first, last) ?: return RowFamily.Skipped
        val rows = LeaveWarningRows(engine, zone).rows(
            startDayKey = first,
            endDayKey = last,
            detection = detection,
            daySettings = daySettings,
            users = users,
            operatives = operatives,
            jobs = jobs,
            labour = labourInWindow,
            managerBookings = scheduleInWindow,
            holidays = records.items,
            scope = scope,
            bankHolidayDayKeys = holidays.dayKeys,
            decisions = decisions,
            jobIdOf = sources::jobIdOf,
        ) ?: return RowFamily.Skipped
        return RowFamily.Rows(rows)
    }

    /**
     * The unbooked-labour rows ([UnbookedWarningRows]) over the scan window with the region's bank holidays
     * (`unbookedScanDays`) and today's working hours (`dailyOverviewSettings`). The leave records and the bank holidays
     * of the window's years must have loaded; one that can't be read leaves the family out.
     */
    private suspend fun unbookedRows(
        orgData: JsonObject,
        detection: JsonObject,
        now: Long,
        today: String,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        labour: List<JsonObject>,
        schedule: List<JsonObject>,
        leave: Live?,
        holidays: BankHolidayYears,
        scope: JsonObject,
        decisions: JsonObject,
    ): RowFamily {
        if (leave == null) return RowFamily.Waiting
        val records = (leave as? Live.Rows)?.takeIf { it.failedSources == 0 } ?: return RowFamily.Skipped
        val plain = UnbookedWarningRows.window(engine, orgData, detection, now, zone, null) ?: return RowFamily.Skipped
        val years = UnbookedWarningRows.years(plain) ?: return RowFamily.Skipped
        if (holidays.rulesUnavailable) return RowFamily.Skipped
        when (holidays.status(years)) {
            HolidayStatus.Loading -> return RowFamily.Waiting
            HolidayStatus.Missing -> return RowFamily.Skipped
            HolidayStatus.Loaded -> Unit
        }
        val bankDays = holidays.dayKeys
        val window = UnbookedWarningRows.window(engine, orgData, detection, now, zone, bankDays) ?: return RowFamily.Skipped
        val start = window.text("startDayKey") ?: return RowFamily.Skipped
        val end = window.text("endDayKey") ?: return RowFamily.Skipped
        val daySettings = sources.settings(orgData, listOf(today), now)?.get(today) ?: return RowFamily.Skipped
        // Only the window's bookings are passed (the rule keeps the same days itself); a large organisation's other
        // bookings never cross into the engine for this.
        val labourInWindow = sources.onDays(labour, start, end) ?: return RowFamily.Skipped
        val scheduleInWindow = sources.onDays(schedule, start, end) ?: return RowFamily.Skipped
        val rows = UnbookedWarningRows(engine, zone).rows(
            window = window,
            detection = detection,
            daySettings = daySettings,
            users = users,
            operatives = operatives,
            labour = labourInWindow,
            managerBookings = scheduleInWindow,
            holidays = records.items,
            scope = scope,
            bankHolidayDayKeys = bankDays,
            decisions = decisions,
        ) ?: return RowFamily.Skipped
        return RowFamily.Rows(rows)
    }

    /** One family of clash rows: the active cards and the approved ones. */
    private class ClashFamily(val active: List<ClashCard>, val approved: List<ClashCard>)

    /** The operative and manager clash families; null: that family's rules had no answer (left out, as iOS). */
    private class Clashes(val operative: ClashFamily?, val manager: ClashFamily?)

    /**
     * Booking clashes, each family on its own. Operative clusters: `operativeClashGroups`, hidden once every pair is
     * approved, dismissed or accepted, approved with `isClashGroupApproved`. Manager / admin clashes: `managerClashGroups`
     * with `clashManagerIds`, `isWarningActive` and `isClashApproved`. A family with any unanswered rule is null: iOS
     * adds no rows for a family whose script gave no answer ("No Swift fallback").
     */
    private suspend fun clashRows(
        labourRows: List<JsonObject>,
        scheduleRows: List<JsonObject>,
        scanDays: Set<String>,
        today: String,
        orgData: JsonObject,
        now: Long,
        people: JsonObject,
        scope: JsonObject,
        all: JsonObject,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        managers: List<JsonObject>,
        jobs: List<JsonObject>,
    ): Clashes {
        val none = Clashes(null, null)
        val settings = sources.settings(orgData, listOf(today) + scanDays.toList(), now) ?: return none
        val state = settings.getValue(today)["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: settings.getValue(today)["payrollPolicy"] ?: JsonNull
        fun policyOn(key: String) = settings[key]?.get("payrollPolicy") ?: settings.getValue(today)["payrollPolicy"] ?: JsonNull

        val managerIds = engine.clashManagerIds(users) ?: return none

        fun clock(b: JsonObject) = buildMap {
            put("id", b["id"] ?: JsonNull)
            put("dayKey", b["dayKey"] ?: JsonNull)
            put("timeSlot", b["timeSlot"] ?: JsonNull)
            put("workStartTime", b["workStartTime"] ?: JsonNull)
            put("workEndTime", b["workEndTime"] ?: JsonNull)
        }
        val operativeInput = labourRows.map { b -> JsonObject(clock(b) + mapOf("operativeId" to (b["operativeId"] ?: JsonNull), "status" to (b["status"] ?: JsonNull))) }
        val managerInput = scheduleRows.map { b -> JsonObject(clock(b) + ("userId" to (b["userId"] ?: JsonNull))) }
        val groupInput = JsonObject(mapOf(
            "operativeBookings" to JsonArray(operativeInput),
            "managerBookings" to JsonArray(managerInput),
            "people" to people,
            "managerIds" to JsonArray(managerIds.map(::JsonPrimitive)),
            "day" to state,
        ))
        val hiding = JsonObject(mapOf("resolvedKeys" to (all["resolvedKeys"] ?: JsonArray(emptyList())), "acceptedClashes" to (all["acceptedClashes"] ?: JsonArray(emptyList()))))
        val labourById = labourRows.associateBy { it.text("id") }
        val scheduleById = scheduleRows.associateBy { it.text("id") }

        suspend fun operativeFamily(): ClashFamily? {
            val groups = engine.operativeClashGroups(groupInput) ?: return null
            val active = ArrayList<ClashCard>()
            val approved = ArrayList<ClashCard>()
            for (group in groups) {
                val dayKey = group.text("dayKey") ?: continue
                if (dayKey !in scanDays) continue
                val ids = group.strings("bookingIds")
                val bookings = ids.mapNotNull { labourById[it] }
                val jobIds = bookings.map { b -> (sources.jobIdOf(b, "bookings") ?: return null).value?.let(::JsonPrimitive) ?: JsonNull }
                val personIds = listOfNotNull(group.text("personKey")) + bookings.mapNotNull { it.text("operativeId") }
                if (!(engine.isWarningRowInScope(scope, JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(personIds.map(::JsonPrimitive))))) ?: return null)) continue
                val pairs = (group["pairs"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.mapNotNull { pair ->
                    val a = pair.text("bookingAId") ?: return@mapNotNull null
                    val b = pair.text("bookingBId") ?: return@mapNotNull null
                    ClashPair(a, b, pair.text("clashResolutionKey")?.takeIf { it.isNotEmpty() })
                }.orEmpty()
                val card = card(group, "operative", dayKey, group.text("operativeId").orEmpty(), bookings, "bookings", people, users, operatives, managers, jobs, ::policyOn)
                    ?.copy(pairs = pairs)
                    ?: return null
                val isApproved = engine.isClashGroupApproved(group, all) ?: return null
                val hidden = engine.isClashGroupApproved(group, hiding) ?: return null
                when {
                    isApproved -> approved += card
                    !hidden -> active += card
                }
            }
            return ClashFamily(active, approved)
        }

        suspend fun managerFamily(): ClashFamily? {
            val groups = engine.managerClashGroups(groupInput) ?: return null
            val active = ArrayList<ClashCard>()
            val approved = ArrayList<ClashCard>()
            for (group in groups) {
                val dayKey = group.text("dayKey") ?: continue
                if (dayKey.isNotEmpty() && dayKey !in scanDays) continue
                val items = (group["items"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: continue
                if (items.size < 2) continue
                val bookings = items.mapNotNull { item ->
                    val id = item.text("bookingId")
                    if (item.text("kind") == "manager") scheduleById[id] else labourById[id]
                }
                val jobIds = items.mapNotNull { item ->
                    val id = item.text("bookingId")
                    val manager = item.text("kind") == "manager"
                    val booking = (if (manager) scheduleById[id] else labourById[id]) ?: return@mapNotNull null
                    (sources.jobIdOf(booking, if (manager) "managerSiteBookings" else "bookings") ?: return null).value?.let(::JsonPrimitive)
                }
                val userId = group.text("userId").orEmpty()
                if (!(engine.isWarningRowInScope(scope, JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(listOf(JsonPrimitive(userId)))))) ?: return null)) continue
                val own = group.text("resolutionKey")
                val pair = listOfNotNull(group.text("bookingAId"), group.text("bookingBId"))
                    .takeIf { it.size == 2 }?.let { (a, b) -> ClashPair(a, b, null) }
                val card = card(group, "manager", dayKey, userId, bookings, null, people, users, operatives, managers, jobs, ::policyOn)
                    ?.copy(pairs = listOfNotNull(pair), ownKey = own)
                    ?: return null
                val isApproved = engine.isClashApproved(group, all) ?: return null
                val isActive = engine.isWarningActive(group, all) ?: return null
                when {
                    isApproved -> approved += card
                    isActive -> active += card
                }
            }
            return ClashFamily(active, approved)
        }

        return Clashes(operativeFamily(), managerFamily())
    }

    /**
     * iOS `WarningsComputation.unverifiedRows`: `unverifiedOperativeRows` over the `operatives` and `users` rows as their
     * readers give them ([WarningNoticeInputs.unverified]), at now, in the organisation's zone and the viewer's scope,
     * then only the rows `isWarningActive` keeps. Undated (an empty day key). Null without an answer.
     */
    private suspend fun unverifiedRows(
        operatives: List<JsonObject>,
        users: List<JsonObject>,
        scope: JsonObject,
        decisions: JsonObject,
        now: Long,
    ): List<NoticeRow>? {
        val rows = engine.unverifiedOperativeRows(WarningNoticeInputs.unverified(operatives, users, now, zone, scope)) ?: return null
        return rows.mapNotNull { row ->
            val key = row.text("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val message = row.text("message") ?: return@mapNotNull null
            if (!(engine.isWarningActive(JsonObject(mapOf("resolutionKey" to JsonPrimitive(key))), decisions) ?: return null)) return@mapNotNull null
            NoticeRow(key, NoticeRow.UNVERIFIED, "", row.text("title").orEmpty(), message, severity = row.text("severity"), rule = row)
        }
    }

    /**
     * `materialCutOffWarningRows`' input without `now` (iOS `WarningsComputation.materialCutOffRows`): the cut-off clock
     * (`resolveMaterialCutOffClock` over the organisation's `settings`), the jobs, the labour bookings from [today] to the
     * day after tomorrow of the jobs whose lines were read, those lines and the jobs' send records. Null without an answer.
     */
    private suspend fun materialInput(
        orgData: JsonObject,
        jobs: List<JsonObject>,
        labour: List<JsonObject>,
        reads: MaterialReads.Ready,
        scope: JsonObject,
        today: String,
    ): JsonObject? {
        val clock = engine.resolveMaterialCutOffClock(orgData["settings"] as? JsonObject) ?: return null
        val last = engine.addCalendarDayKeys(today, 2) ?: return null
        val keys = jobKeys(jobs) ?: return null
        val bookings = (sources.onDays(labour, today, last) ?: return null).mapNotNull { booking ->
            val jobId = (jobRowOf(booking, keys) ?: return null).value ?: return@mapNotNull null
            if (jobId !in reads.loadedJobIds) return@mapNotNull null
            WarningNoticeInputs.MaterialBooking(jobId, booking["status"] ?: JsonNull, booking.text("dayKey") ?: return@mapNotNull null)
        }
        return WarningNoticeInputs.materialCutOff(zone, clock, jobs, bookings, reads.lines, reads.records, scope)
    }

    /**
     * iOS `WarningsComputation.qualificationRows`: each operatives row's `assignedQualificationExpiries`, then
     * `qualificationExpiryRows` (the reference is now, the organisation's zone, the viewer's scope), then
     * `withoutDismissedQualificationRows` over the `dismissedWarnings` ids, then only the rows `isWarningActive` keeps
     * (a key resolved in `warningResolutions`). Null without an answer.
     */
    private suspend fun qualificationRows(
        operatives: List<JsonObject>,
        scope: JsonObject,
        dismissedKeys: List<String>,
        decisions: JsonObject,
        now: Long,
    ): List<NoticeRow>? {
        val input = operatives.map { row ->
            val expiries = engine.assignedQualificationExpiries(row) ?: return null
            JsonObject(mapOf(
                "id" to (row["id"] ?: JsonNull),
                "isActive" to (row["isActive"] ?: JsonPrimitive(true)),
                "email" to JsonPrimitive(row.text("email").orEmpty().lowercase()),
                "name" to (row["name"] ?: JsonPrimitive("")),
                "expiries" to JsonArray(expiries),
            ))
        }
        val rows = engine.qualificationExpiryRows(JsonObject(mapOf(
            "referenceIso" to JsonPrimitive(DailyOverviewInput.iso(now)),
            "timeZone" to JsonPrimitive(zone),
            "operatives" to JsonArray(input),
            "scope" to scope,
        ))) ?: return null
        val visible = engine.withoutDismissedQualificationRows(rows, dismissedKeys) ?: return null
        return visible.mapNotNull { row ->
            val key = row.text("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val dayKey = row.text("dayKey") ?: return@mapNotNull null
            val active = engine.isWarningActive(JsonObject(mapOf("resolutionKey" to JsonPrimitive(key))), decisions) ?: return null
            if (!active) return@mapNotNull null
            NoticeRow(key, NoticeRow.QUALIFICATION, dayKey, row.text("title").orEmpty(), row.text("message").orEmpty(), severity = row.text("severity"), rule = row)
        }
    }

    /** `sortWarningsByDate` over the rows (keyed by `dayKey`), mapped back to their cards. */
    private suspend fun <T : WarningRow> sorted(rows: List<Pair<T, T>>, direction: String): List<T>? {
        if (rows.isEmpty()) return emptyList()
        val tagged = rows.mapIndexed { i, (row, _) -> JsonObject(mapOf("dayKey" to JsonPrimitive(row.dayKey), "index" to JsonPrimitive(i))) }
        val order = engine.sortWarningsByDate(tagged, direction) ?: return null
        return order.map { rows[(it["index"] as JsonPrimitive).content.toInt()].second }
    }

    private suspend fun card(
        group: JsonObject,
        kind: String,
        dayKey: String,
        personId: String,
        bookings: List<JsonObject>,
        collection: String?,
        people: JsonObject,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        managers: List<JsonObject>,
        jobs: List<JsonObject>,
        policyOn: (String) -> kotlinx.serialization.json.JsonElement,
    ): ClashCard? {
        val person = engine.scheduleRowPerson(personId, people) ?: return null
        val name = person.text("accountId")?.let { id -> users.firstOrNull { it.text("id") == id }?.text("displayName") }
            ?: person.text("operativeId")?.let { id -> operatives.firstOrNull { it.text("id") == id }?.text("name") }
            ?: person.text("managerId")?.let { id -> managers.firstOrNull { it.text("id") == id }?.text("name") }
            ?: person.text("label")
            ?: personId
        val rows = bookings.map { b ->
            // Labour rows carry `operativeId`; manager schedule rows `userId`.
            val isSchedule = collection == null && !b.containsKey("operativeId")
            val coll = if (isSchedule) "managerSiteBookings" else "bookings"
            val priced = sources.price(b, b.text("dayKey") ?: dayKey, policyOn(b.text("dayKey") ?: dayKey)) ?: return null
            val jobId = (sources.jobIdOf(b, coll) ?: return null).value
            val job = jobId?.let { id -> jobs.firstOrNull { sources.sameId(it.text("id"), id) ?: return null } }
            val place = job?.let(MyScheduleData::jobLabel) ?: if (isSchedule) MyScheduleData.locationLabel(b) else MyScheduleData.PROJECT_BOOKING
            ClashBooking(b.text("id").orEmpty(), place, priced.start, priced.end, priced.hoursLabel)
        }
        return ClashCard(group.text("resolutionKey").orEmpty(), kind, dayKey, name, rows, severity = group.text("severity"))
    }

    companion object {
        /** A guard on the download list only; the window itself is `clashScanDays`'. */
        private const val MAX_SCAN_DAYS = 400

        /** The families of rows that can be left out on their own ([WarningsState.Ready.skipped]). */
        const val CHECK_QUALIFICATIONS = "qualification expiry"
        const val CHECK_UNVERIFIED = "unverified accounts"
        const val CHECK_OPERATIVE_CLASHES = "operative clashes"
        const val CHECK_MANAGER_CLASHES = "manager clashes"
        const val CHECK_MATERIALS = "material cut-off"

        /**
         * The last step: the High / Medium / Low figures (`warningSeverityCounts` over every active row with its `severity`
         * and key, as iOS `WarningsService.totals(for: uniqueActive)`) and the rulebook's words (`WARNINGS_PRIORITY_LEGEND_TEXT`,
         * `WARNINGS_EMPTY_TITLE`, `WARNINGS_EMPTY_PRIORITY_TEXT`). No answer: "Couldn't load the rules — try again", naming
         * the rule; never a count of Kotlin's own.
         */
        internal suspend fun withCounts(engine: RulebookEngine, state: WarningsState): WarningsState {
            if (state !is WarningsState.Ready) return state
            val counts = engine.warningSeverityCounts(severityRows(state.active)) ?: return WarningsState.RulesUnavailable("warningSeverityCounts")
            // The words only label the page: without them the rows and figures still show (the hero has no legend, the
            // empty state Android's own title and no line), never "Couldn't load the rules" for the whole page.
            val legend = engine.warningsPriorityLegendText()
            val emptyTitle = engine.warningsEmptyTitle()
            val emptyText = engine.warningsEmptyPriorityText()
            val words = if (legend != null && emptyTitle != null && emptyText != null) WarningsWords(legend, emptyTitle, emptyText) else null
            return state.copy(counts = counts, words = words)
        }

        /** Unbooked labour, named in [WarningsState.Ready.skipped] when it could not run. */
        const val CHECK_UNBOOKED = "unbooked labour"

        /** Annual leave: clash and half-day cover ([LeaveWarningRows], 1.148.0). */
        const val CHECK_ANNUAL_LEAVE = "annual leave"

        /** The stored warning detection settings (top level, else under `settings`), for `parseWarningDetection`. */
        internal fun detectionOf(orgData: JsonObject): JsonObject? =
            (orgData["warningDetection"] as? JsonObject) ?: ((orgData["settings"] as? JsonObject)?.get("warningDetection") as? JsonObject)

        /**
         * `warningSeverityCounts`' rows for [active]: each row's `severity` and its key as `resolutionKey` (the rule
         * counts a repeated key once). Shape only.
         */
        internal fun severityRows(active: List<WarningRow>): List<JsonObject> = active.map { row ->
            JsonObject(mapOf(
                "severity" to (row.severity?.let(::JsonPrimitive) ?: JsonNull),
                "resolutionKey" to JsonPrimitive(row.key),
            ))
        }

        /**
         * Data readiness, not a rule (iOS `WarningInputsReadiness`, `WarningsDisplayPhase.loading`): a list built while
         * some input has only this phone's cache, none has failed and the phone is online is [WarningsState.Loading]
         * ("Loading warnings…" on the page, the rulebook's "Scanning…" on Home's chip), so a cached or empty first
         * snapshot never shows as "0" or "No active warnings" before the server answers. A failed input keeps the list
         * (the page's offline label, as before). Offline, or after [WAIT_FOR_SERVER_MS], the cached list is shown
         * marked [WarningsState.Ready.cacheOnly] (the offline label). The wait happens once per collection.
         */
        internal fun waitForServer(
            scan: Flow<WarningsState>,
            online: Flow<Boolean>,
            waitMs: Long = WAIT_FOR_SERVER_MS,
        ): Flow<WarningsState> = flow {
            // As iOS `hasCompletedLiveDetection`: once a list with every input's server answer (or a failure) has been
            // published, later lists are shown as they come. This phone's own unconfirmed write (an approve, a booking)
            // or a new job's material listener marks a list as cached again, and must not blank the page.
            var answered = false
            val waited = flow {
                emit(false)
                delay(waitMs)
                emit(true)
            }
            emitAll(
                combine(scan, online.distinctUntilChanged(), waited) { state, isOnline, timedOut ->
                    // Not while a family still waits for its own inputs: its first rows could come from the cache (review of #382).
                    if (state is WarningsState.Ready && state.waiting.isEmpty() && (!state.fromCache || state.failedSources > 0)) answered = true
                    untilServerAnswers(state, isOnline, answered, timedOut)
                },
            )
        }.distinctUntilChanged()

        /**
         * [waitForServer] for one list: [WarningsState.Loading] while it is only the cache's, no list has had the
         * server's answer yet, the phone is online and the wait has not run out. Offline, or once the wait runs out
         * (iOS `WarningsWeakSignal.waitSeconds`), the cached list is shown marked [WarningsState.Ready.cacheOnly].
         */
        internal fun untilServerAnswers(state: WarningsState, online: Boolean, answered: Boolean = false, timedOut: Boolean = false): WarningsState {
            if (state !is WarningsState.Ready || answered || !state.fromCache || state.failedSources > 0) return state
            return if (online && !timedOut) WarningsState.Loading else state.copy(cacheOnly = true)
        }

        /** iOS `WarningsWeakSignal.waitSeconds` (10 s): how long Warnings waits on the server before showing the cache. */
        internal const val WAIT_FOR_SERVER_MS = 10_000L

        /** The lists [clashes] reads, in its order, as [WarningsState.RulesUnavailable.failed] names them. */
        internal val INPUTS = listOf("organisation document", "users", "operatives", "managers", "bookings", "manager bookings", "jobs")

        /**
         * The input every check needs that could not be read, named for [WarningsState.RulesUnavailable.failed]; null
         * when none failed (some may still be loading). [lists] are in [INPUTS] order. When the approvals can't be read
         * no clash is shown as active on a guess, so they fail the page too.
         */
        internal fun missingInput(viewer: ViewerState, lists: List<Live?>, decisions: DecisionsState): String? {
            if (viewer is ViewerState.RulesUnavailable) return "viewer"
            lists.forEachIndexed { i, live -> if (live is Live.RulesUnavailable) return INPUTS.getOrElse(i) { "input $i" } }
            return when (decisions) {
                DecisionsState.RulesUnavailable -> "approvals (warningResolutionRecords)"
                DecisionsState.Failed -> "approvals (warningResolutions / acceptedBookingClashes read)"
                else -> null
            }
        }
    }
}

private fun JsonObject.strings(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
