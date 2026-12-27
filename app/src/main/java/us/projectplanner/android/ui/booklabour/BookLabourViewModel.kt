package us.projectplanner.android.ui.booklabour

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.BookLabourData
import us.projectplanner.android.data.BookingSaver
import us.projectplanner.android.data.DailyOverviewData
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askedWhileShown
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Book labour's view model (slice S7): one [BookLabourModel] per page visit over [BookLabourData] and the app's
 * [BookingSaver]. While shown it asks the session for the bookings of the day and the day either side
 * (`SessionDataViewModel.need`), so the list and the save plan see every booking that could overlap. The changes still
 * waiting on this phone are laid over them ([ScheduleSources.bookings]), so nobody is offered or booked twice.
 */
@HiltViewModel
class BookLabourViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val saver: BookingSaver,
    private val connectivity: Connectivity,
    private val outbox: OutboxStore,
    private val lateRefusals: LateRefusals,
) : ViewModel() {
    private val visits = PageVisit(viewModelScope)
    private val _model = MutableStateFlow<BookLabourModel?>(null)
    private val _closed = MutableStateFlow<Boolean?>(null)
    private val days = MutableStateFlow<List<String>>(emptyList())
    private var need: ((List<String>) -> Unit)? = null

    val visit: StateFlow<String?> = visits.visit
    val model: StateFlow<BookLabourModel?> = _model

    /** Set when Book labour closes itself (true: something was booked). */
    val closed: StateFlow<Boolean?> = _closed

    /** The days asked for while shown (the days booked and one either side). */
    val asking: StateFlow<Unit?> = days.askedWhileShown<Unit> { need }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Opens Book labour on [dayKey] (`YYYY-MM-DD`, the organisation's day) for the page visit [visit]; [selfBooking]: My
     * Schedule's "Book yourself in" (the viewer alone, as a manager schedule booking), on every one of [dayKeys] ("Book
     * more than one day"; Book labour books [dayKey] alone).
     */
    fun open(
        session: Session,
        shared: SessionDataViewModel,
        dayKey: String,
        visit: String,
        selfBooking: Boolean = false,
        dayKeys: List<String> = listOf(dayKey),
        focusedUserIds: List<String> = emptyList(),
        pageOpen: Flow<Boolean> = flowOf(true),
    ) {
        val started = visits.start(visit) {
            _model.value = null
            _closed.value = null
        }
        if (!started) return
        val scope = visits.scope
        val stillOpen = pageOpen.stateIn(scope, SharingStarted.Eagerly, true)
        val org = shared.organization(session)
        val sources = ScheduleSources(engine, org, shared.listener, session, scope, queue = outbox.entries, online = connectivity.isOnline)
        val overview = DailyOverviewData(engine, org, shared.listener, session, shared.bankHolidays, scope, buildsOn = Dispatchers.Default)
        val days = if (selfBooking) (dayKeys + dayKey).distinct().sorted() else listOf(dayKey)
        val data = BookLabourData(engine, sources, overview, days.first(), selfBooking = selfBooking, bookDayKeys = days, focusedUserIds = focusedUserIds)
        need = { keys -> shared.need(NEED_OWNER, keys) }
        val model = BookLabourModel(
            engine = engine,
            source = data,
            saver = saver,
            session = session,
            online = connectivity.isOnline,
            scope = scope,
            selfBooking = selfBooking,
            refusedAfterLeaving = { why -> lateRefusals.refusedFor(session, why) },
            pageOpen = { stillOpen.value },
            asked = shared.listener.retryAsks,
            onClose = { booked -> _closed.value = booked },
        )
        model.start()
        _model.value = model
        scope.launch {
            // Every day booked, with the day before the first and after the last (overnight bookings).
            this@BookLabourViewModel.days.value = (listOfNotNull(engine.addCalendarDayKeys(days.first(), -1), engine.addCalendarDayKeys(days.last(), 1)) + days)
                .distinct().sorted()
        }
    }

    fun closeHandled() {
        _closed.value = null
    }

    private companion object {
        const val NEED_OWNER = "bookLabour"
    }
}
