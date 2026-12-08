package us.projectplanner.android.ui.overview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.data.DailyOverviewData
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dailyOverviewStandardHoursLabel
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.leaveHalfDayLabel
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.rulebook.siteMapLeavePeople
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.effectivePermissions
import java.time.Instant
import javax.inject.Inject

/** What the Daily Overview screen and Home's today card show. */
sealed interface OverviewUi {
    data object Loading : OverviewUi
    data object RulesUnavailable : OverviewUi
    data class Ready(val view: OverviewView) : OverviewUi
}

/**
 * Daily Overview for the signed-in session (RULEBOOK §6). One per session: it lives in the session's view-model store
 * (`SessionViewModelScope`), so Home's today card and the Daily Overview screen share one set of live listeners.
 *
 * Every figure and text is the rulebook's (`dailyOverviewDay`, `dailyOverviewStandardHoursLabel`, `leaveHalfDayLabel`,
 * `siteMapLeaveSummary`); the days are the organisation's (`dayKeyInOrganizationZone`, `addCalendarDayKeys`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DailyOverviewViewModel @Inject constructor(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val config: PlatformConfigRepository,
) : ViewModel() {
    private val data = MutableStateFlow<Pair<Session, DailyOverviewData>?>(null)
    private val todayKey = MutableStateFlow<String?>(null)
    private val selectedKey = MutableStateFlow<String?>(null)
    private val neededDays = MutableStateFlow<List<String>>(emptyList())

    /** Today, always (Home's card). */
    val today: StateFlow<OverviewUi> = dayFlow(todayKey)

    /** The day the Daily Overview screen shows. */
    val selected: StateFlow<OverviewUi> = dayFlow(selectedKey)

    /**
     * Whether this person may open Daily Overview: not in operative mode (`taskViewerRole`) and the `dailyOverview`
     * permission in effect (`effectivePermissions`). iOS: `UserStore.canViewDailyOverview`. Null while it is worked out;
     * false when the engine had no answer (the card is hidden rather than guessed).
     */
    private val _canOpen = MutableStateFlow<Boolean?>(null)
    val canOpen: StateFlow<Boolean?> = _canOpen

    private var opened = false

    /** Opens the session's data once. A new session gets a new view model (`SessionViewModelScope`). */
    fun open(session: Session) {
        if (opened) return
        opened = true
        viewModelScope.launch {
            // The engine may be restarting: ask again (1 s, 2 s … 30 s) rather than hide the card for the session.
            var wait = 1_000L
            var allowed: Boolean? = null
            while (allowed == null) {
                val role = engine.taskViewerRole(session.userDocument)
                val permissions = engine.effectivePermissions(session.userDocument)
                if (role != null && permissions != null) {
                    allowed = !role.flag("isOperativeMode") && permissions.flag("dailyOverview")
                } else {
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(30_000)
                }
            }
            _canOpen.value = allowed
            if (!allowed) return@launch
            val platformConfig: Flow<JsonObject?> = flow {
                emit(engine.platformConfigAppPath())
            }.flatMapLatest { path -> if (path.isNullOrBlank()) flowOf(null) else config.config(path) }
            val org = OrganizationData(engine, listener, session, platformConfig, neededDays, viewModelScope)
            // Bank holidays: none until the rulebook shares the region filter (known issue #9, proposal P18).
            data.value = session to DailyOverviewData(engine, org, listener, session, flowOf(emptyList()), viewModelScope)
            days.withLock { goToTodayNow() }
            followMidnight(session)
        }
    }

    /**
     * At each organisation midnight (`organizationDayStartMs` of tomorrow, never the phone's zone) today moves on; the
     * day shown moves with it when it was today.
     */
    private suspend fun followMidnight(session: Session) {
        while (true) {
            val today = todayKey.value
            val tomorrow = today?.let { engine.addCalendarDayKeys(it, 1) }
            val startMs = tomorrow?.let { engine.organizationDayStartMs(it, session.timeZone) }
            val now = System.currentTimeMillis()
            delay(((startMs ?: (now + 60_000)) - now).coerceIn(1_000, 25 * 60 * 60 * 1000L))
            val key = engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone) ?: continue
            days.withLock {
                if (key != todayKey.value) {
                    if (selectedKey.value == todayKey.value) selectedKey.value = key
                    todayKey.value = key
                    need()
                }
            }
        }
    }

    /** Back to today, in the organisation's zone. */
    fun goToToday() {
        viewModelScope.launch { days.withLock { goToTodayNow() } }
    }

    /** Day changes run one after another, so quick taps each move a day. */
    private val days = Mutex()

    private suspend fun goToTodayNow() {
        val session = data.value?.first ?: return
        val key = engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone) ?: return
        todayKey.value = key
        selectedKey.value = key
        need()
    }

    /** The day before (−1) or after (+1) the one shown. */
    fun shift(days: Int) {
        viewModelScope.launch {
            this@DailyOverviewViewModel.days.withLock {
                val current = selectedKey.value ?: return@withLock
                selectedKey.value = engine.addCalendarDayKeys(current, days) ?: return@withLock
                need()
            }
        }
    }

    /** The bookings to download: the day before to the day after each day shown (`bookingLoadStart` picks the start). */
    private suspend fun need() {
        val keys = listOfNotNull(todayKey.value, selectedKey.value).flatMap { key ->
            listOfNotNull(engine.addCalendarDayKeys(key, -1), key, engine.addCalendarDayKeys(key, 1))
        }.distinct().sorted()
        if (keys.isNotEmpty()) neededDays.value = keys
    }

    private fun dayFlow(key: StateFlow<String?>): StateFlow<OverviewUi> =
        combine(data, key) { d, k -> if (d == null || k == null) null else Triple(d.first, d.second, k) }
            .flatMapLatest { triple ->
                if (triple == null) return@flatMapLatest flowOf<OverviewUi>(OverviewUi.Loading)
                val (session, overview, dayKey) = triple
                overview.day(dayKey).map { state -> present(session, state) }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OverviewUi.Loading)

    private suspend fun present(session: Session, state: DailyOverviewState): OverviewUi = when (state) {
        DailyOverviewState.Loading -> OverviewUi.Loading
        DailyOverviewState.RulesUnavailable -> OverviewUi.RulesUnavailable
        is DailyOverviewState.Ready -> {
            val label = engine.dailyOverviewStandardHoursLabel(JsonObject(mapOf(
                "policyOrState" to (state.settings["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: state.settings["payrollPolicy"] ?: JsonNull),
                "dayKey" to JsonPrimitive(state.dayKey),
                "timeZone" to JsonPrimitive(session.timeZone),
                "loaded" to JsonPrimitive(true),
            )))
            // No leave answer: the day still shows, with iOS's "could not be worked out" line in Annual leave.
            val leave = leaveRows(session, state)
            if (label == null) OverviewUi.RulesUnavailable
            else OverviewUi.Ready(OverviewView.from(state, label, leave))
        }
    }

    /**
     * The day's annual leave rows: the records `dailyOverviewDay` lists (`holidayIds`), each with the person's name from
     * `siteMapLeaveSummary` (the readers' names) and the slot from `leaveHalfDayLabel` under the day's working hours.
     */
    private suspend fun leaveRows(session: Session, state: DailyOverviewState.Ready): List<LeaveRow>? {
        val ids = state.day.strings("holidayIds")
        if (ids.isEmpty()) return emptyList()
        val records = state.holidays.filter { it.text("id") in ids }
        // The reader's row whole (former and same-email ids included, for `personIdSet`), with its name as `name`.
        val roster = state.users.map { user -> JsonObject(user + ("name" to (user["displayName"] ?: JsonNull))) }
        val people = engine.siteMapLeavePeople(JsonObject(mapOf(
            "records" to JsonArray(records),
            "dayKey" to JsonPrimitive(state.dayKey),
            "timeZone" to JsonPrimitive(session.timeZone),
            "nonWorkingDayKeys" to JsonArray(emptyList()),
            "roster" to JsonArray(roster),
            "operatives" to JsonArray(state.operatives),
        ))) ?: return null
        val policy = state.settings["payrollPolicy"] ?: JsonNull
        return ids.mapNotNull { id ->
            val record = records.firstOrNull { it.text("id") == id } ?: return@mapNotNull null
            val person = people.firstOrNull { p -> id in p.strings("recordIds") }
            val slot = engine.leaveHalfDayLabel(record.text("timeSlot") ?: "", policy) ?: return null
            LeaveRow(id = id, name = person?.text("name"), slot = slot)
        }
    }
}

/** A rulebook answer's boolean field (true only when the rulebook said true). */
private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"
