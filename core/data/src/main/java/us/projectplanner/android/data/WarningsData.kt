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
import us.projectplanner.android.rulebook.RulebookEngine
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

/** One booking in a clash card. [start] and [end] are null when the rulebook gives the slot no times that day. */
data class ClashBooking(val id: String, val place: String, val start: String?, val end: String?, val hoursLabel: String)

/** One clash warning: an operative cluster (`operativeClashGroups`) or a manager / admin clash (`managerClashGroups`). */
data class ClashCard(
    /** The group's `resolutionKey`. */
    val key: String,
    /** "operative" or "manager". */
    val kind: String,
    val dayKey: String,
    val personName: String,
    val bookings: List<ClashBooking>,
)

sealed interface WarningsState {
    data object Loading : WarningsState
    data object RulesUnavailable : WarningsState
    data class Ready(
        /** Active clashes, sorted by `sortWarningsByDate`. */
        val active: List<ClashCard>,
        /** Approved clashes ("Approved clashes": noted on the weekly report). */
        val approved: List<ClashCard>,
        /** `warningLookaheadFallbackNotice`, when the saved number of days could not be used. */
        val fallbackNotice: String?,
        val fromCache: Boolean,
        val failedSources: Int,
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
 * Not here: unbooked labour, annual leave (clash and half-day cover), materials and qualification cards. iOS builds
 * their inputs in Swift (`WarningsComputation.unbookedRows`/`unbookedPeopleOnePerEmail`, `leaveRows`,
 * `qualificationRows`, `materialCutOffRows`), so they wait for a rulebook function that assembles them from the
 * readers' rows (web proposal). Severity (high / medium / low) is also assigned in Swift.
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
            org.managerBookings, org.jobs, sources.decisions, sources.midnight,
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

        if (detection.flag("detectClashes") == false) {
            return WarningsState.Ready(emptyList(), emptyList(), notice, fromCache, failed)
        }

        val settings = sources.settings(orgData, listOf(today) + scanDays.toList(), now) ?: return unavailable
        val state = settings.getValue(today)["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: settings.getValue(today)["payrollPolicy"] ?: JsonNull
        fun policyOn(key: String) = settings[key]?.get("payrollPolicy") ?: settings.getValue(today)["payrollPolicy"] ?: JsonNull

        val people = sources.people(users.items, operatives.items, managers.items) ?: return unavailable
        val managerIds = engine.clashManagerIds(users.items) ?: return unavailable
        val scope = engine.warningScopeFor(scopeInputFor(read, users.items, people, jobs.items, managers.items)) ?: return unavailable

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
        val all = decisions.decisions
        val hiding = JsonObject(mapOf("resolvedKeys" to (all["resolvedKeys"] ?: JsonArray(emptyList())), "acceptedClashes" to (all["acceptedClashes"] ?: JsonArray(emptyList()))))
        val labourById = labourRows.associateBy { it.text("id") }
        val scheduleById = scheduleRows.associateBy { it.text("id") }

        val active = ArrayList<Pair<JsonObject, ClashCard>>()
        val approved = ArrayList<Pair<JsonObject, ClashCard>>()
        for (group in operativeGroups) {
            val dayKey = group.text("dayKey") ?: continue
            if (dayKey !in scanDays) continue
            val ids = group.strings("bookingIds")
            val bookings = ids.mapNotNull { labourById[it] }
            val jobIds = bookings.map { b -> (sources.jobIdOf(b, "bookings") ?: return unavailable).value?.let(::JsonPrimitive) ?: JsonNull }
            val personIds = listOfNotNull(group.text("personKey")) + bookings.mapNotNull { it.text("operativeId") }
            if (!(engine.isWarningRowInScope(scope, JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(personIds.map(::JsonPrimitive))))) ?: return unavailable)) continue
            val card = card(group, "operative", dayKey, group.text("operativeId").orEmpty(), bookings, "bookings", people, users.items, operatives.items, managers.items, jobs.items, ::policyOn)
                ?: return unavailable
            val isApproved = engine.isClashGroupApproved(group, all) ?: return unavailable
            val hidden = engine.isClashGroupApproved(group, hiding) ?: return unavailable
            when {
                isApproved -> approved += group to card
                !hidden -> active += group to card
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
            val card = card(group, "manager", dayKey, userId, bookings, null, people, users.items, operatives.items, managers.items, jobs.items, ::policyOn)
                ?: return unavailable
            val isApproved = engine.isClashApproved(group, all) ?: return unavailable
            val isActive = engine.isWarningActive(group, all) ?: return unavailable
            when {
                isApproved -> approved += group to card
                isActive -> active += group to card
            }
        }
        val sortedActive = sorted(active, direction) ?: return unavailable
        val sortedApproved = sorted(approved, direction) ?: return unavailable
        return WarningsState.Ready(sortedActive, sortedApproved, notice, fromCache, failed)
    }

    /** `sortWarningsByDate` over the rows (keyed by `dayKey`), mapped back to their cards. */
    private suspend fun sorted(rows: List<Pair<JsonObject, ClashCard>>, direction: String): List<ClashCard>? {
        if (rows.isEmpty()) return emptyList()
        val tagged = rows.mapIndexed { i, (_, card) -> JsonObject(mapOf("dayKey" to JsonPrimitive(card.dayKey), "index" to JsonPrimitive(i))) }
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
        return ClashCard(group.text("resolutionKey").orEmpty(), kind, dayKey, name, rows)
    }

    private companion object {
        /** A guard on the download list only; the window itself is `clashScanDays`'. */
        const val MAX_SCAN_DAYS = 400
    }
}

private fun JsonObject.strings(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
