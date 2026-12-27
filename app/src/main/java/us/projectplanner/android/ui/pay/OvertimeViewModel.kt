package us.projectplanner.android.ui.pay

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import us.projectplanner.android.R
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.BookingCancelledNotifier
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.OvertimeActions
import us.projectplanner.android.data.OvertimeChoices
import us.projectplanner.android.data.OvertimeWork
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SavedOvertimeReads
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel

/**
 * One overtime page (one person, one range): the live page ([OvertimeWork]), the choices ([OvertimeChoices]) and the
 * writes ([OvertimeActions]) behind one [OvertimeController]. iOS: `OvertimeLinesView`'s state and listeners.
 */
@HiltViewModel
class OvertimeViewModel @Inject constructor(
    private val writer: FirestoreWriter,
    private val records: NewRecordSaver,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val cancelled: BookingCancelledNotifier,
    private val savedReports: SavedOvertimeReads,
    private val fetcher: StoredFileFetcher,
    private val auth: AuthRepository,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain {
    private var opened: String? = null
    private var made: OvertimeController? = null
    /** The current controller's own scope: a new person or range cancels the old page's listeners and work. */
    private var pageScope: CoroutineScope? = null
    private var reports: OvertimeReportMaker? = null

    /** The controller for [person]'s [start]–[end] page, made once per session, person and range. */
    fun open(session: Session, shared: SessionDataViewModel, person: String, start: String, end: String): OvertimeController {
        val key = "${session.uid}/${session.organizationId}/$person/$start/$end"
        made?.takeIf { opened == key }?.let { return it }
        pageScope?.cancel()
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
        pageScope = scope
        val engine = shared.engine
        val org = shared.organization(session)
        reports = OvertimeReportMaker(
            engine,
            brand = PayReportBrands.overtime(engine, fetcher, shared.listener, session.organizationId),
            folder = { OvertimeReportPdf.folder(context) },
        )
        val pay = PayData(engine, org, shared.listener, session, scope, platformConfig = shared.platformConfigSnapshots)
        val work = OvertimeWork(engine, pay, org, shared.listener, session)
        val actions = OvertimeActions(
            engine, session, writer, records, offlineGate, connectivity.isOnline, cancelled = cancelled, savedReports = savedReports,
            late = { why -> shared.lateRefusals.refusedFor(session, why) },
            // Not under "Change not saved": it may well be saved.
            lateUnconfirmed = { about ->
                shared.lateRefusals.refusedFor(session, LateReason.Warning(R.string.pay_overtime, "$about\n${context.getString(R.string.server_wait_not_confirmed)}"))
            },
            signedInUid = { auth.currentUid },
        )
        return OvertimeController(engine, OvertimeChoices(engine), actions, scope, work.page(person, start, end), connectivity.isOnline)
            .also {
                opened = key
                made = it
            }
    }

    override fun startAgain() {
        made?.startAgain()
    }

    /** The PDF of a report of the open page; null when it could not be made ([OvertimeReportMaker.make]). */
    suspend fun reportPdf(report: OvertimeReportShare): File? = reports?.make(report)
}
