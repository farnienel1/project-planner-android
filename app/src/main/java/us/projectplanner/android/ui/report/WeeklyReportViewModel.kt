package us.projectplanner.android.ui.report

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ComplianceData
import us.projectplanner.android.data.ReportRange
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.UserDeleteReads
import us.projectplanner.android.data.WeeklyReportData
import us.projectplanner.android.data.WeeklyReportGenerator
import us.projectplanner.android.data.WeeklyReportLists
import us.projectplanner.android.data.WeeklyReportState
import us.projectplanner.android.data.organizationLogoUrl
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canOpenWeeklyReport
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.SiteAuditReportController
import us.projectplanner.android.ui.site.SiteAuditReportImages
import java.io.File
import javax.inject.Inject
import us.projectplanner.android.rulebook.PaymentRunRow

/** Which quick range is picked, if any. */
enum class QuickRange { ThisWeek, LastWeek, Invoicing, Custom }

/** The page's heading (iOS `brandHeader`): the company's name, and its logo once loaded (null: WEEKLY REPORT stands there). */
data class ReportHeading(val organizationName: String = "", val logo: Bitmap? = null)

sealed interface WeeklyReportUi {
    data object Loading : WeeklyReportUi
    data object RulesUnavailable : WeeklyReportUi

    /** `canOpenWeeklyReport` false: the page closes. */
    data object Locked : WeeklyReportUi

    data class Ready(
        val thisWeek: ReportRange,
        val lastWeek: ReportRange,
        val invoicingPeriod: ReportRange,
        val quick: QuickRange,
        /** The chosen range, its text from `weeklyReportDatesText`. */
        val selected: ReportRange,
        val offline: Boolean,
        /** `PAYRUN_SNAPSHOT_LABEL` for the Payrun card's row; null until the rulebook answered (the screen's own words then, as iOS's fallback). */
        val payrunLabel: String? = null,
        /** Where Generate Report stands for [selected]. */
        val generate: ReportGenerate = ReportGenerate.Idle,
        val heading: ReportHeading = ReportHeading(),
        /** The payment runs of the Invoicing Period card. */
        val paymentRuns: List<PaymentRunRow> = emptyList(),
    ) : WeeklyReportUi
}

/** The Weekly report's page: quick ranges, a custom range, and Generate Report ([ReportGeneration]). Writes nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WeeklyReportViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val reads: UserDeleteReads,
    private val fetcher: StoredFileFetcher,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<WeeklyReportData?>(null)
    private val quick = MutableStateFlow(QuickRange.ThisWeek)
    private val custom = MutableStateFlow<ReportRange?>(null)
    private val payrunLabel = MutableStateFlow<String?>(null)
    private val heading = MutableStateFlow(ReportHeading())
    private val generation = MutableStateFlow<ReportGeneration?>(null)
    private val visits = PageVisit(viewModelScope)

    /** Try again and a pull ([us.projectplanner.android.data.PlannedListener.retryAsks]), for a custom range with no answer. */
    private var retryAsks: Flow<Unit>? = null

    /** The custom range being worked out; a newer choice replaces it. */
    private var picking: Job? = null

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    val ui: StateFlow<WeeklyReportUi> = combine(gate, data, quick, custom, payrunLabel) { g, d, q, c, l -> Pick(g, d, q, c, l) }
        .flatMapLatest { p ->
            when (p.gate) {
                Gate.Asking -> flowOf(WeeklyReportUi.Loading)
                Gate.Unanswered -> flowOf(WeeklyReportUi.RulesUnavailable)
                Gate.Locked -> flowOf(WeeklyReportUi.Locked)
                Gate.Open -> p.data?.ranges()?.map { present(it, p.quick, p.custom, p.payrunLabel) } ?: flowOf(WeeklyReportUi.Loading)
            }
        }
        .combine(generation.flatMapLatest { it?.state ?: flowOf(null) }) { ui, run ->
            // Only the chosen range's report: one for another range (after midnight, "this week") never shows.
            if (ui is WeeklyReportUi.Ready && run != null && run.isFor(ui.selected)) ui.copy(generate = run.step) else ui
        }
        .combine(heading) { ui, h -> if (ui is WeeklyReportUi.Ready) ui.copy(heading = h) else ui }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeeklyReportUi.Loading)

    private data class Pick(val gate: Gate, val data: WeeklyReportData?, val quick: QuickRange, val custom: ReportRange?, val payrunLabel: String?)

    /** Opens the page for the visit [visit] (a token the page keeps with `rememberSaveable`); a new visit starts on this week. */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            quick.value = QuickRange.ThisWeek
            custom.value = null
            payrunLabel.value = null
            heading.value = ReportHeading(session.organizationName)
            generation.value = null
        }
        if (!started) return
        retryAsks = shared.listener.retryAsks
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }, shared.listener.retryAsks) { engine.canOpenWeeklyReport(session.userDocument) }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            val sources = ScheduleSources(engine, shared.organization(session), shared.listener, session, scope)
            data.value = WeeklyReportData(engine, sources)
            val logo = WeeklyReportLogo(engine, SiteAuditReportImages(engine, fetcher)) {
                organizationLogoUrl(engine, shared.listener, session.organizationId, SiteAuditReportController.LOGO_TIMEOUT_MS)
            }
            val files = CacheWeeklyReportFiles(brand = { logo.brand(it.organizationName) }) { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) }
            generation.value = ReportGeneration(scope, generator(session, shared, sources)::generate, files)
            gate.value = Gate.Open
            // The iPhone loads the logo at the first Generate, to spare memory; here it comes as soon as the page is open.
            launch { heading.value = ReportHeading(session.organizationName, logo.heading()) }
            payrunLabel.value = engine.textConstant("PAYRUN_SNAPSHOT_LABEL")
        }
    }

    private fun generator(session: Session, shared: SessionDataViewModel, sources: ScheduleSources) = WeeklyReportGenerator(
        engine = engine,
        lists = WeeklyReportLists(sources, shared.listener, session.organizationId),
        reads = reads,
        holidays = shared.bankHolidays,
        platformConfig = shared.platformConfigSnapshots,
        session = session,
        needDays = { shared.need(NEEDED_DAYS, it) },
        waitMs = { if (shared.isOnline.first()) ONLINE_WAIT_MS else ComplianceData.OFFLINE_WAIT_MS },
    )

    /** Generate Report (and Try again) for the chosen range. Not permitted any more: the page closes. */
    fun generate() {
        val range = (ui.value as? WeeklyReportUi.Ready)?.selected ?: return
        generation.value?.start(range) { gate.value = Gate.Locked }
    }

    /** The finished report was put away (iOS closes its sheet). */
    fun reportClosed() {
        generation.value?.close()
    }

    fun pick(range: QuickRange) {
        if (range == QuickRange.Custom) {
            val (start, end) = customStart(ui.value) ?: return
            pickCustom(start, end)
            return
        }
        picking?.cancel()
        generation.value?.clear()
        quick.value = range
        gate.compareAndSet(Gate.Unanswered, Gate.Open)
    }

    /**
     * A custom range from the date pickers (organisation day keys); the text is the rulebook's. With no answer the page
     * says "Couldn't load the rules — try again" and the range is asked for again, at once on Try again
     * ([askCustomRange]); the page comes back with it.
     */
    fun pickCustom(startDayKey: String, endDayKey: String) {
        val source = data.value ?: return
        picking?.cancel()
        picking = visits.scope.launch {
            val range = askCustomRange(startDayKey, endDayKey, onMiss = { gate.compareAndSet(Gate.Open, Gate.Unanswered) }, asked = retryAsks) { start, end -> source.text(start, end) }
            generation.value?.clear()
            custom.value = range
            quick.value = QuickRange.Custom
            gate.compareAndSet(Gate.Unanswered, Gate.Open)
        }
    }

    companion object {
        private const val NEEDED_DAYS = "weeklyReport"

        /** How long each list the report needs may take from the server while the phone is online. */
        private const val ONLINE_WAIT_MS = 30_000L

        /**
         * The custom range as iOS `WeeklyReportView` keeps it: a start after the end moves the end to the start (the end
         * picker only offers days on or after the start). Day keys (`YYYY-MM-DD`) compare as text.
         */
        internal fun customRange(startDayKey: String, endDayKey: String): Pair<String, String> =
            startDayKey to (if (endDayKey < startDayKey) startDayKey else endDayKey)

        /** The custom range with its [text], asked for until the rulebook answers ([askUntilAnswered]); never a range without it. */
        internal suspend fun askCustomRange(
            startDayKey: String,
            endDayKey: String,
            onMiss: () -> Unit,
            asked: Flow<Unit>?,
            text: suspend (start: String, end: String) -> String?,
        ): ReportRange {
            val (start, end) = customRange(startDayKey, endDayKey)
            return ReportRange(start, end, askUntilAnswered(onMiss, asked) { text(start, end) })
        }

        /**
         * The days Custom range opens with: the ones [ui] shows, as iOS `applyQuickRange(.custom)`, which leaves the two dates
         * as they are. Null: nothing to change (a custom range already, or no page yet).
         */
        internal fun customStart(ui: WeeklyReportUi): Pair<String, String>? =
            (ui as? WeeklyReportUi.Ready)?.takeIf { it.quick != QuickRange.Custom }?.selected?.let { it.startDayKey to it.endDayKey }
    }

    private fun present(state: WeeklyReportState, q: QuickRange, c: ReportRange?, payrun: String?): WeeklyReportUi = when (state) {
        WeeklyReportState.Loading -> WeeklyReportUi.Loading
        WeeklyReportState.RulesUnavailable -> WeeklyReportUi.RulesUnavailable
        is WeeklyReportState.Ready -> WeeklyReportUi.Ready(
            thisWeek = state.thisWeek,
            lastWeek = state.lastWeek,
            invoicingPeriod = state.invoicingPeriod,
            quick = if (q == QuickRange.Custom && c == null) QuickRange.ThisWeek else q,
            selected = when (q) {
                QuickRange.ThisWeek -> state.thisWeek
                QuickRange.LastWeek -> state.lastWeek
                QuickRange.Invoicing -> state.invoicingPeriod
                QuickRange.Custom -> c ?: state.thisWeek
            },
            offline = state.offline,
            payrunLabel = payrun,
            paymentRuns = state.paymentRuns,
        )
    }
}
