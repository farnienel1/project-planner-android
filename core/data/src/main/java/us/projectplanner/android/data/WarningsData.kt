package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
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
import us.projectplanner.android.rulebook.operativeClashGroups
import us.projectplanner.android.rulebook.parseWarningDetection
import us.projectplanner.android.rulebook.scheduleRowPerson
import us.projectplanner.android.rulebook.sortWarningsByDate
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.warningLookaheadFallbackNotice
import us.projectplanner.android.rulebook.warningScopeFor

/**
 * One booking in a clash card. [start] and [end] are null when the rulebook gives the slot no times that day.
 * [collection] (`bookings` or `managerSiteBookings`), [stored] (the document as stored, null when not loaded) and [job]
 * (the stored job it names, if loaded) are what the row's trash needs ([BookingEditor.removeAction], `delete`).
 */
data class ClashBooking(
    val id: String,
    val place: String,
    val start: String?,
    val end: String?,
    val hoursLabel: String,
    val collection: String = BookingCollection.LABOUR,
    val stored: JsonObject? = null,
    val job: JsonObject? = null,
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
) : WarningRow

/**
 * A warning row other than a clash, listed plainly with the rulebook's own [title] and [message] (no Dismiss yet,
 * known issue #23). Today: qualification expiry rows (`qualificationExpiryRows`, `withoutDismissedQualificationRows`).
 */
data class NoticeRow(
    override val key: String,
    /** `qualification`. */
    val kind: String,
    override val dayKey: String,
    val title: String,
    val message: String,
) : WarningRow {
    companion object {
        const val QUALIFICATION = "qualification"
    }
}

/** Who is asking, for a clash row's trash ([BookingEditor]) and the signed-timesheet warning after a delete. */
data class ClashAccess(
    /** The read plans' `JobAccessViewer` ([ReadViewer.viewer]). */
    val viewer: JsonObject,
    val managers: List<JsonObject>,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
)

sealed interface WarningsState {
    data object Loading : WarningsState
    data object RulesUnavailable : WarningsState
    data class Ready(
        /** Active rows (clashes and qualification rows), sorted by `sortWarningsByDate`. */
        val active: List<WarningRow>,
        /** Approved clashes ("Approved clashes": noted on the weekly report). */
        val approved: List<ClashCard>,
        /** `warningLookaheadFallbackNotice`, when the saved number of days could not be used. */
        val fallbackNotice: String?,
        val fromCache: Boolean,
        val failedSources: Int,
        /** Who is asking (the trash); null while the people are not loaded. */
        val access: ClashAccess? = null,
        /** The stored approval documents, for an un-approve ([ClashApprovals.unapprove]). */
        val decisions: DecisionsState.Ready? = null,
    ) : WarningsState
}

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
 * Not here: unbooked labour, annual leave (clash and half-day cover) and materials cards. iOS builds their inputs in
 * Swift (`WarningsComputation.unbookedRows` / `unbookedPeopleOnePerEmail` with Swift placeholder and profile-weight
 * tests, `leaveRows` with its people fold, `materialCutOffRows` over two more organisation-wide reads), so they wait
 * (known issue #23, proposal P64). Severity (high / medium / low) and card words are also Swift.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WarningsData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
) {
    private val org = sources.org
    private val zone get() = sources.zone

    /**
     * The organisation days the scan reads (the day before the clash window to its last day), for
     * `SessionDataViewModel.need`. Null while the organisation document loads or when the rulebook does not answer.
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
            days.toList()
        }
        .distinctUntilChanged()

    fun clashes(direction: String): Flow<WarningsState> {
        val inputs: List<Flow<Any?>> = listOf(
            org.viewer, sources.organizationDocument, org.users, org.operatives, org.managers, org.bookings,
            org.managerBookings, org.jobs, sources.decisions, sources.midnight, sources.dismissedWarnings,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(direction, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(direction: String, values: List<Any?>): WarningsState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 8).map { it as Live? }
        val decisions = values[8] as DecisionsState
        val now = values[9] as Long
        val dismissed = values[10] as PlannedRows
        val unavailable = WarningsState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || decisions is DecisionsState.RulesUnavailable) return unavailable
        // The scan waits for every input (iOS `WarningInputsReadiness`), the approvals included. When the approvals
        // can't be read, no clash is shown as active on a guess: "Couldn't load the rules — try again" until they can.
        if (decisions is DecisionsState.Failed) return unavailable
        if (viewer !is ViewerState.Ready || decisions !is DecisionsState.Ready) return WarningsState.Loading
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return WarningsState.Loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]
        val labour = rows[4]; val schedule = rows[5]; val jobs = rows[6]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else WarningsState.Loading
        val read = viewer.viewer
        val fromCache = rows.any { it.fromCache }
        val failed = rows.sumOf { it.failedSources }

        val raw = (orgData["warningDetection"] as? JsonObject) ?: ((orgData["settings"] as? JsonObject)?.get("warningDetection") as? JsonObject)
        val detection = engine.parseWarningDetection(raw) ?: return unavailable
        // The window first (every weekend day counted), then the days that hold bookings (`bookedDayKeys`).
        val window = clashScanDaysFor(engine, orgData, null, now, zone) ?: return unavailable
        val first = window.text("startDayKey") ?: return unavailable
        val last = window.text("endDayKey") ?: return unavailable
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // The day before too: an overnight booking runs into the first morning.
        val dayBefore = engine.addCalendarDayKeys(first, -1) ?: return unavailable
        val labourRows = (sources.onDays(labour.items, dayBefore, last) ?: return unavailable).filter { engine.bookingOccupiesDay(it["status"]) ?: return unavailable }
        val scheduleRows = sources.onDays(schedule.items, dayBefore, last) ?: return unavailable
        val booked = (labourRows + scheduleRows).mapNotNull { it.text("dayKey") }.distinct().sorted()
        val scan = clashScanDaysFor(engine, orgData, booked, now, zone) ?: return unavailable
        val scanDays = (scan["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet() ?: return unavailable
        // As iOS `warningScanWindow`: the window's own reason, else why the saved number of days could not be used.
        val reason = scan.text("fallbackReason") ?: detection.text("clashLookaheadDaysFallback")
        val notice = reason?.let { why -> (engine.warningLookaheadFallbackNotice(why) ?: return unavailable).value }

        val people = sources.people(users.items, operatives.items, managers.items) ?: return unavailable
        val scope = engine.warningScopeFor(scopeInputFor(read, users.items, people, jobs.items, managers.items)) ?: return unavailable
        val all = decisions.decisions
        val access = ClashAccess(read.viewer, managers.items, users.items, operatives.items)
        // iOS reads the dismissals once per scan and treats a failed read as none (a refused read hides nothing).
        val dismissedKeys = if (dismissed.failedSources > 0) emptyList() else dismissed.documents.map { it.id }
        val qualifications = qualificationRows(operatives.items, scope, dismissedKeys, all, now) ?: return unavailable

        if (detection.flag("detectClashes") == false) {
            val rows = sorted(qualifications.map { it to it }, direction) ?: return unavailable
            return WarningsState.Ready(rows, emptyList(), notice, fromCache, failed, access, decisions)
        }

        val settings = sources.settings(orgData, listOf(today) + scanDays.toList(), now) ?: return unavailable
        val state = settings.getValue(today)["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: settings.getValue(today)["payrollPolicy"] ?: JsonNull
        fun policyOn(key: String) = settings[key]?.get("payrollPolicy") ?: settings.getValue(today)["payrollPolicy"] ?: JsonNull

        val managerIds = engine.clashManagerIds(users.items) ?: return unavailable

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
        val operativeGroups = engine.operativeClashGroups(groupInput) ?: return unavailable
        val managerGroups = engine.managerClashGroups(groupInput) ?: return unavailable
        val hiding = JsonObject(mapOf("resolvedKeys" to (all["resolvedKeys"] ?: JsonArray(emptyList())), "acceptedClashes" to (all["acceptedClashes"] ?: JsonArray(emptyList()))))
        val labourById = labourRows.associateBy { it.text("id") }
        val scheduleById = scheduleRows.associateBy { it.text("id") }
        val stored = StoredBookings(labour.stored.associate { it.id to it.data }, schedule.stored.associate { it.id to it.data })

        val active = ArrayList<Pair<WarningRow, WarningRow>>()
        val approved = ArrayList<Pair<ClashCard, ClashCard>>()
        qualifications.forEach { active += it to it }
        for (group in operativeGroups) {
            val dayKey = group.text("dayKey") ?: continue
            if (dayKey !in scanDays) continue
            val ids = group.strings("bookingIds")
            val bookings = ids.mapNotNull { labourById[it] }
            val jobIds = bookings.map { b -> (sources.jobIdOf(b, "bookings") ?: return unavailable).value?.let(::JsonPrimitive) ?: JsonNull }
            val personIds = listOfNotNull(group.text("personKey")) + bookings.mapNotNull { it.text("operativeId") }
            if (!(engine.isWarningRowInScope(scope, JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(personIds.map(::JsonPrimitive))))) ?: return unavailable)) continue
            val pairs = (group["pairs"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.mapNotNull { pair ->
                val a = pair.text("bookingAId") ?: return@mapNotNull null
                val b = pair.text("bookingBId") ?: return@mapNotNull null
                ClashPair(a, b, pair.text("clashResolutionKey")?.takeIf { it.isNotEmpty() })
            }.orEmpty()
            val card = card(group, "operative", dayKey, group.text("operativeId").orEmpty(), bookings, "bookings", people, users.items, operatives.items, managers.items, jobs.items, stored, ::policyOn)
                ?.copy(pairs = pairs)
                ?: return unavailable
            val isApproved = engine.isClashGroupApproved(group, all) ?: return unavailable
            val hidden = engine.isClashGroupApproved(group, hiding) ?: return unavailable
            when {
                isApproved -> approved += card to card
                !hidden -> active += card to card
            }
        }
        for (group in managerGroups) {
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
                (sources.jobIdOf(booking, if (manager) "managerSiteBookings" else "bookings") ?: return unavailable).value?.let(::JsonPrimitive)
            }
            val userId = group.text("userId").orEmpty()
            if (!(engine.isWarningRowInScope(scope, JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(listOf(JsonPrimitive(userId)))))) ?: return unavailable)) continue
            val own = group.text("resolutionKey")
            val pair = listOfNotNull(group.text("bookingAId"), group.text("bookingBId"))
                .takeIf { it.size == 2 }?.let { (a, b) -> ClashPair(a, b, null) }
            val card = card(group, "manager", dayKey, userId, bookings, null, people, users.items, operatives.items, managers.items, jobs.items, stored, ::policyOn)
                ?.copy(pairs = listOfNotNull(pair), ownKey = own)
                ?: return unavailable
            val isApproved = engine.isClashApproved(group, all) ?: return unavailable
            val isActive = engine.isWarningActive(group, all) ?: return unavailable
            when {
                isApproved -> approved += card to card
                isActive -> active += card to card
            }
        }
        val sortedActive = sorted(active, direction) ?: return unavailable
        val sortedApproved = sorted(approved, direction) ?: return unavailable
        return WarningsState.Ready(sortedActive, sortedApproved, notice, fromCache, failed, access, decisions)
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
            NoticeRow(key, NoticeRow.QUALIFICATION, dayKey, row.text("title").orEmpty(), row.text("message").orEmpty())
        }
    }

    /** `sortWarningsByDate` over the rows (keyed by `dayKey`), mapped back to their cards. */
    private suspend fun <T : WarningRow> sorted(rows: List<Pair<T, T>>, direction: String): List<T>? {
        if (rows.isEmpty()) return emptyList()
        val tagged = rows.mapIndexed { i, (row, _) -> JsonObject(mapOf("dayKey" to JsonPrimitive(row.dayKey), "index" to JsonPrimitive(i))) }
        val order = engine.sortWarningsByDate(tagged, direction) ?: return null
        return order.map { rows[(it["index"] as JsonPrimitive).content.toInt()].second }
    }

    /** The stored booking documents by id: labour (`bookings`) and manager schedule (`managerSiteBookings`). */
    private class StoredBookings(val labour: Map<String, JsonObject>, val schedule: Map<String, JsonObject>)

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
        stored: StoredBookings,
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
            val id = b.text("id").orEmpty()
            ClashBooking(
                id, place, priced.start, priced.end, priced.hoursLabel,
                collection = if (isSchedule) BookingCollection.MANAGER_SCHEDULE else BookingCollection.LABOUR,
                stored = if (isSchedule) stored.schedule[id] else stored.labour[id],
                job = job,
            )
        }
        return ClashCard(group.text("resolutionKey").orEmpty(), kind, dayKey, name, rows)
    }

    private companion object {
        /** A guard on the download list only; the window itself is `clashScanDays`'. */
        const val MAX_SCAN_DAYS = 400
    }
}

private fun JsonObject.strings(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
