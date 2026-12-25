package us.projectplanner.android.ui.report

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ReportRange
import us.projectplanner.android.data.WeeklyReportResult

/** Where Generate Report stands. */
sealed interface ReportGenerate {
    data object Idle : ReportGenerate
    data object Working : ReportGenerate

    /** No report, and why in the rulebook's words, with Try again. */
    data class Stopped(val message: String) : ReportGenerate

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : ReportGenerate

    /** Both files, to share. [notice]: `weeklyReportUnreadNotice`, whose details the report has not got, or null. */
    data class Made(val files: ReportFiles, val notice: String? = null) : ReportGenerate

    /** The files are closed; [notice] stays on the page, as the iPhone's message does. */
    data class Closed(val notice: String) : ReportGenerate
}

/**
 * One report at a time: gathering and working it out ([generate]), then its files ([files]). Choosing another range
 * ([clear]) stops the work; an answer for a range no longer chosen never shows.
 */
class ReportGeneration(
    private val scope: CoroutineScope,
    private val generate: suspend (startDayKey: String, endDayKey: String) -> WeeklyReportResult,
    private val files: WeeklyReportFileMaker,
) {
    /** The range a [step] is for. */
    data class State(val startDayKey: String?, val endDayKey: String?, val step: ReportGenerate) {
        fun isFor(range: ReportRange) = startDayKey == range.startDayKey && endDayKey == range.endDayKey
    }

    private val mutable = MutableStateFlow(NONE)
    val state: StateFlow<State> = mutable
    private var job: Job? = null

    /** Starts [range]'s report; a tap while it is being made does nothing. [onLocked]: the person may not open it now. */
    fun start(range: ReportRange, onLocked: () -> Unit) {
        val now = mutable.value
        if (now.step == ReportGenerate.Working && now.isFor(range)) return
        job?.cancel()
        fun show(step: ReportGenerate) {
            mutable.value = State(range.startDayKey, range.endDayKey, step)
        }
        show(ReportGenerate.Working)
        job = scope.launch {
            when (val result = generate(range.startDayKey, range.endDayKey)) {
                is WeeklyReportResult.Ready -> show(ReportGenerate.Made(files.make(result.report), result.report.unreadNotice))
                is WeeklyReportResult.Stopped -> show(ReportGenerate.Stopped(result.message))
                WeeklyReportResult.RulesUnavailable -> show(ReportGenerate.RulesUnavailable)
                WeeklyReportResult.Locked -> {
                    mutable.value = NONE
                    onLocked()
                }
            }
        }
    }

    /** The finished report's files were closed. Whose details it has not got stays until another report or range. */
    fun close() {
        val now = mutable.value
        val notice = (now.step as? ReportGenerate.Made)?.notice ?: return clear()
        mutable.value = now.copy(step = ReportGenerate.Closed(notice))
    }

    fun clear() {
        job?.cancel()
        mutable.value = NONE
    }

    private companion object {
        val NONE = State(null, null, ReportGenerate.Idle)
    }
}
