package us.projectplanner.android.ui.schedulewizard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.BookingSaver
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ScheduleBookingData
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askedWhileShown
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * The Schedule booking wizard's view model (slice S5): one [ScheduleBookingModel] per page visit (a new visit starts
 * afresh, rotation keeps it), over [ScheduleBookingData] and the app's [BookingSaver]. While shown it asks the session
 * for the bookings of the chosen days and the day either side (`SessionDataViewModel.need`), so the save plan sees
 * every booking that could overlap (overnight ones included), the changes still waiting on this phone laid over them
 * ([ScheduleSources.bookings]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ScheduleBookingViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val saver: BookingSaver,
    private val connectivity: Connectivity,
    private val outbox: OutboxStore,
    private val lateRefusals: LateRefusals,
) : ViewModel() {
    private val visits = PageVisit(viewModelScope)
    private val _model = MutableStateFlow<ScheduleBookingModel?>(null)
    private val _closed = MutableStateFlow<List<String>?>(null)
    private var need: ((List<String>) -> Unit)? = null

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    /** This visit's wizard. */
    val model: StateFlow<ScheduleBookingModel?> = _model

    /** Set when the wizard closes itself: the days just booked (the job's week moves to the first), or empty. */
    val closed: StateFlow<List<String>?> = _closed

    /** The days whose bookings the plan reads (the chosen days and one day either side), asked for while shown. */
    val asking: StateFlow<Unit?> = _model.filterNotNull()
        .flatMapLatest { it.ui }
        .map { (it as? ScheduleBookingUi.Ready)?.selectedDays.orEmpty() }
        .distinctUntilChanged()
        .mapLatest { days ->
            if (days.isEmpty()) emptyList() else {
                listOfNotNull(engine.addCalendarDayKeys(days.first(), -1)) + days + listOfNotNull(engine.addCalendarDayKeys(days.last(), 1))
            }
        }
        .askedWhileShown<Unit> { need }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Opens the wizard on [jobId] (`kind` "smallWorks" for a small works job) for the page visit [visit]. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String?, visit: String, pageOpen: Flow<Boolean> = flowOf(true)) {
        val started = visits.start(visit) {
            _model.value = null
            _closed.value = null
        }
        if (!started) return
        val scope = visits.scope
        val stillOpen = pageOpen.stateIn(scope, SharingStarted.Eagerly, true)
        val sources = ScheduleSources(engine, shared.organization(session), shared.listener, session, scope, queue = outbox.entries, online = connectivity.isOnline)
        val collection = if (kind == SMALL_WORKS) SMALL_WORKS else PROJECTS
        val data = ScheduleBookingData(engine, sources, shared.bankHolidays, jobId, collection)
        need = { days -> shared.need(NEED_OWNER, days) }
        val model = ScheduleBookingModel(
            engine = engine,
            source = data,
            saver = saver,
            session = session,
            calendar = OrganizationCalendar(engine, session.timeZone),
            online = connectivity.isOnline,
            scope = scope,
            asked = shared.listener.retryAsks,
            refusedAfterLeaving = { why -> lateRefusals.refusedFor(session, why) },
            pageOpen = { stillOpen.value },
            onClose = { days -> _closed.value = days },
        )
        model.start()
        _model.value = model
    }

    /** The screen has acted on [closed]. */
    fun closeHandled() {
        _closed.value = null
    }

    private companion object {
        const val NEED_OWNER = "scheduleBooking"
        const val SMALL_WORKS = "smallWorks"
        const val PROJECTS = "projects"
    }
}
