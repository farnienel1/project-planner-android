package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.dailyOverviewDay
import us.projectplanner.android.rulebook.dailyOverviewSettings
import us.projectplanner.android.rulebook.rosterUserIdAliases

/** Daily Overview for one day. */
sealed interface DailyOverviewState {
    /** A list has not answered yet. Unbooked people are never shown from a half-loaded list (web `dailyOverviewMayPublish`). */
    data object Loading : DailyOverviewState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : DailyOverviewState

    data class Ready(
        val dayKey: String,
        /** `dailyOverviewDay`'s answer, as the rulebook gave it. */
        val day: JsonObject,
        /** `dailyOverviewSettings`' answer for the day (the working hours in effect, for the screen's labels). */
        val settings: JsonObject,
        /** The rows the day was built from that the screen names people from (leave records and the roster). */
        val holidays: List<JsonObject>,
        val users: List<JsonObject>,
        val operatives: List<JsonObject>,
        /** Not every source has answered from the server yet. */
        val fromCache: Boolean,
        /** Sources that failed and are retrying: the offline "Last updated" state. */
        val failedSources: Int,
    ) : DailyOverviewState
}

/**
 * The open organisation's Daily Overview (RULEBOOK §6): the live lists of [OrganizationData] and the organisation
 * document, handed to `dailyOverviewSettings` and `dailyOverviewDay`. iOS: `DailyOverviewView` through
 * `CanonicalBusinessEngine.dailyOverviewDay` (web P16 hand-off). Kotlin decides nothing about the day.
 *
 * The caller puts the day shown, with the day before and after, into [OrganizationData]'s `neededDayKeys`, so its
 * bookings are downloaded (`bookingLoadStart`); otherwise a day before the download start would look unbooked.
 *
 * Known issue #10: web folds same-email `users` documents (`dedupeUsersByEmail`, the roster's `admin` / `listed` marks)
 * before `rosterPeople`; the readers do not give those marks, so Android passes every document (proposal P18).
 *
 * @param bankHolidayDayKeys the region's bank holidays. Known issue #9: until the rulebook shares the region filter
 *   (proposal P18) Android passes none, so a bank holiday inside multi-day leave still counts as a leave day.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DailyOverviewData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val bankHolidayDayKeys: Flow<List<String>>,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .mapLatest { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /**
     * Ticks now and at each organisation midnight (the rulebook's `organizationDayStartMs` of tomorrow, never the
     * phone's zone), so `isToday` and the working hours in effect move on at midnight with no data change.
     */
    private val midnight: Flow<Long> = flow {
        while (true) {
            val now = nowMs()
            emit(now)
            val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), session.timeZone)
            val next = today?.let { engine.addCalendarDayKeys(it, 1) }?.let { engine.organizationDayStartMs(it, session.timeZone) }
            // No answer: look again in a minute rather than never.
            delay(((next ?: (now + 60_000)) - now).coerceIn(1_000, 25 * 60 * 60 * 1000L))
        }
    }.shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The day [dayKey] (`YYYY-MM-DD`, an organisation day), live. */
    fun day(dayKey: String): Flow<DailyOverviewState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.subcontractors, org.jobs,
            org.bookings, org.managerBookings, org.subcontractorBookings, org.leave, bankHolidayDayKeys, midnight,
        )
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(dayKey, values) }
            .distinctUntilChanged()
    }

    private suspend fun build(dayKey: String, values: List<Any?>): DailyOverviewState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 10).map { it as Live? }
        @Suppress("UNCHECKED_CAST")
        val bankHolidays = values[10] as List<String>
        val now = values[11] as Long
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return DailyOverviewState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return DailyOverviewState.Loading
        val rows = lists.map { it as Live.Rows }
        val (orgDoc, users, operatives, subcontractors, jobs) = rows
        val (bookings, managerBookings, subcontractorBookings, leave) = rows.drop(5)
        // The organisation document has not arrived yet (it exists: the session gates read it; an error retries).
        val orgData = orgDoc.items.firstOrNull() ?: return DailyOverviewState.Loading
        // Unbooked people are "nobody in either booking list": never from a list still empty in the phone's cache
        // (web `dailyOverviewMayPublish`; proposal P18 asks for it in the rulebook).
        if ((bookings.fromCache && bookings.items.isEmpty()) || (managerBookings.fromCache && managerBookings.items.isEmpty())) {
            return DailyOverviewState.Loading
        }

        val settings = engine.dailyOverviewSettings(JsonObject(mapOf(
            "organizationId" to JsonPrimitive(session.organizationId),
            "liveOrganizationId" to JsonPrimitive(session.organizationId),
            "data" to orgData,
            "dayKey" to JsonPrimitive(dayKey),
            "timeZone" to JsonPrimitive(session.timeZone),
            "now" to JsonPrimitive(DailyOverviewInput.iso(now)),
        ))) ?: return DailyOverviewState.RulesUnavailable
        val aliases = engine.rosterUserIdAliases(users.items) ?: return DailyOverviewState.RulesUnavailable

        val input = DailyOverviewInput.build(
            dayKey = dayKey,
            nowMs = now,
            timeZone = session.timeZone,
            jobs = jobs.items,
            bookings = bookings.items,
            managerSiteBookings = managerBookings.items,
            holidays = leave.items,
            users = users.items,
            userIdAliases = aliases,
            operatives = operatives.items,
            subcontractorBookings = subcontractorBookings.items,
            subcontractors = subcontractors.items,
            settings = settings,
            bankHolidayDayKeys = bankHolidays,
            viewer = viewer.viewer.viewer,
            enforcedReads = viewer.viewer.enforcedReads,
        )
        val day = engine.dailyOverviewDay(input) ?: return DailyOverviewState.RulesUnavailable
        return DailyOverviewState.Ready(
            dayKey = dayKey,
            day = day,
            settings = settings,
            holidays = leave.items,
            users = users.items,
            operatives = operatives.items,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
        )
    }
}
