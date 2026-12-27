package us.projectplanner.android.ui.schedulesub

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.ScheduleSubcontractorData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorBookingSaver
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Schedule subcontractor's view model (slice S8): one [ScheduleSubcontractorModel] per page visit (a new visit starts
 * afresh, rotation keeps it), over [ScheduleSubcontractorData] and the app's [SubcontractorBookingSaver].
 */
@HiltViewModel
class ScheduleSubcontractorViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val saver: SubcontractorBookingSaver,
    private val gate: OfflineGate,
    private val connectivity: Connectivity,
    private val lateRefusals: LateRefusals,
) : ViewModel() {
    private val visits = PageVisit(viewModelScope)
    private val _model = MutableStateFlow<ScheduleSubcontractorModel?>(null)
    private val _closed = MutableStateFlow<List<String>?>(null)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    /** This visit's screen. */
    val model: StateFlow<ScheduleSubcontractorModel?> = _model

    /** Set when the screen closes itself: the days kept (the job's week moves to the first), or empty. */
    val closed: StateFlow<List<String>?> = _closed

    /** Opens the screen on [jobId] (`kind` "smallWorks" for a small works job) for the page visit [visit]. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String?, visit: String, pageOpen: Flow<Boolean> = flowOf(true)) {
        val started = visits.start(visit) {
            _model.value = null
            _closed.value = null
        }
        if (!started) return
        val scope = visits.scope
        val stillOpen = pageOpen.stateIn(scope, SharingStarted.Eagerly, true)
        val sources = ScheduleSources(engine, shared.organization(session), shared.listener, session, scope)
        val collection = if (kind == SMALL_WORKS) SMALL_WORKS else PROJECTS
        val data = ScheduleSubcontractorData(engine, sources, shared.bankHolidays, jobId, collection)
        val model = ScheduleSubcontractorModel(
            engine = engine,
            source = data,
            saver = saver,
            session = session,
            calendar = OrganizationCalendar(engine, session.timeZone),
            online = connectivity.isOnline,
            scope = scope,
            gate = gate,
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
        const val SMALL_WORKS = "smallWorks"
        const val PROJECTS = "projects"
    }
}
