package us.projectplanner.android.ui.filereport

import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.offline.ActionGate

/** Where the report sheet is. */
sealed interface FileReportPhase {
    data object Loading : FileReportPhase

    /** No rulebook answer for the sheet's words, or for a send: "Couldn't load the rules — try again" with Try again. */
    data object RulesUnavailable : FileReportPhase

    /**
     * The form (iOS `FileReportSheet.form`): the rulebook's reasons, the chosen [reason] code, the [details] typed (at
     * most `FILE_REPORT_DETAILS_MAX`), [sending] while the report is on its way ("Sending…", nothing can be changed),
     * [failed] after a report that was not sent ("The report could not be sent. Try again."), and [offlineMessage] when
     * the rulebook says Send report needs a connection (`OFFLINE_ONLINE_ONLY_MESSAGE`; Send report is greyed out).
     */
    data class Form(
        val form: FileReportForm,
        val reason: String?,
        val details: String,
        val sending: Boolean,
        val failed: Boolean,
        val offlineMessage: String?,
        /** False until the rulebook has said whether Send report may be pressed now. */
        val gateKnown: Boolean,
        /**
         * The report is saved on this phone and waiting for the server (known issue #128): the form is locked, the
         * sheet may be closed, and the server's late answer shows when it comes.
         */
        val serverWait: ServerWaitState? = null,
    ) : FileReportPhase {
        val canSend: Boolean get() = reason != null && !sending && serverWait == null && gateKnown && offlineMessage == null
    }

    /** Sent (iOS: the green tick and `FILE_REPORT_SENT_COPY`); [pending] is "Pending sync" when Firestore still holds it. */
    data class Sent(val copy: String, val pending: String?) : FileReportPhase
}

/**
 * One report sheet's state, the twin of iOS `FileReportSheet`'s `@State` and `send()`. Every word and limit comes from
 * the rulebook through [reports] ([us.projectplanner.android.data.FileReporter]); this class keeps the choice, guards a
 * second press while one is sending (iOS greys Send report out), and says [closed] [closeDelayMillis] after a sent
 * report (iOS `Task.sleep(for: .seconds(1.5))` then `dismiss()`); the sheet closes on it.
 *
 * It lives in a [FileReportViewModel] with that view model's scope, so a rotation while "Sending…" or while the sent
 * message shows keeps this same controller: the write already on its way is not sent twice and the sheet comes back
 * in the same state.
 */
class FileReportController(
    val target: FileReportTarget,
    private val organizationId: String,
    private val uid: String,
    private val reports: FileReports,
    private val scope: CoroutineScope,
    private val closeDelayMillis: Long = CLOSE_DELAY_MILLIS,
) {
    private val _phase = MutableStateFlow<FileReportPhase>(FileReportPhase.Loading)
    val phase: StateFlow<FileReportPhase> = _phase.asStateFlow()

    private val _closed = MutableStateFlow(false)

    /** True once the sent message has shown for [closeDelayMillis]: the sheet closes. */
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    // The choice outlives a reload (Try again after "Couldn't load the rules").
    private var reason: String? = null
    private var details: String = ""
    private var loadJob: Job? = null
    private var gateJob: Job? = null
    private var sendJob: Job? = null

    /** True while a report is on its way: Cancel and Back do nothing (iOS `interactiveDismissDisabled(isSending)`). */
    val sending: Boolean get() = (_phase.value as? FileReportPhase.Form)?.sending == true

    private var started = false

    /** The sheet opened or came back after a rotation: [load] the first time only, so the state on screen is kept. */
    fun start() {
        if (started) return
        started = true
        load()
    }

    /** Asks the rulebook for the sheet's words and starts following the connection. Try again calls it too. */
    fun load() {
        if (sendJob?.isActive == true || _phase.value is FileReportPhase.Sent) return
        loadJob?.cancel()
        gateJob?.cancel()
        _phase.value = FileReportPhase.Loading
        loadJob = scope.launch {
            val form = reports.form()
            if (form == null) {
                _phase.value = FileReportPhase.RulesUnavailable
                return@launch
            }
            // A reason the rulebook no longer lists is dropped; the details are capped at its limit.
            reason = reason?.takeIf { code -> form.reasons.any { it.code == code } }
            details = details.take(form.detailsMax)
            _phase.value = FileReportPhase.Form(form, reason, details, sending = false, failed = false, offlineMessage = null, gateKnown = false)
            gateJob = scope.launch {
                reports.online.collect { online ->
                    val gate = reports.sendGate(online)
                    if (gate == ActionGate.RulesUnavailable) {
                        if (!sending) _phase.value = FileReportPhase.RulesUnavailable
                        return@collect
                    }
                    _phase.update { phase ->
                        if (phase !is FileReportPhase.Form) phase
                        else phase.copy(offlineMessage = (gate as? ActionGate.Disabled)?.message, gateKnown = true)
                    }
                }
            }
        }
    }

    /** A reason row was tapped (iOS: the checkmark moves to it). Ignored while sending. */
    fun choose(code: String) {
        val phase = _phase.value as? FileReportPhase.Form ?: return
        if (phase.sending || phase.form.reasons.none { it.code == code }) return
        reason = code
        _phase.value = phase.copy(reason = code)
    }

    /** The details field changed: kept at most `FILE_REPORT_DETAILS_MAX` characters, as iOS cuts the text. */
    fun editDetails(text: String) {
        val phase = _phase.value as? FileReportPhase.Form ?: return
        if (phase.sending) return
        details = text.take(phase.form.detailsMax)
        _phase.value = phase.copy(details = details)
    }

    /** Send report. Does nothing without a reason, while one is sending, offline or once sent (double-tap guard). */
    fun send() {
        val phase = _phase.value as? FileReportPhase.Form ?: return
        if (!phase.canSend) return
        val chosen = phase.reason ?: return
        _phase.value = phase.copy(sending = true, failed = false)
        sendJob = scope.launch {
            val outcome = reports.send(organizationId, uid, target, chosen, phase.details)
            Feedback.saved(FeedbackOutcomes.fileReport(outcome))
            show(phase, outcome)
        }
    }

    private suspend fun show(phase: FileReportPhase.Form, outcome: FileReportOutcome) {
        when (outcome) {
            FileReportOutcome.Sent, FileReportOutcome.PendingSync -> {
                gateJob?.cancel()
                val pending = if (outcome == FileReportOutcome.PendingSync) phase.form.pendingLabel else null
                _phase.value = FileReportPhase.Sent(phase.form.sentCopy, pending)
                delay(closeDelayMillis)
                _closed.value = true
            }
            is FileReportOutcome.Offline -> _phase.update { current ->
                (current as? FileReportPhase.Form)?.copy(sending = false, offlineMessage = outcome.message) ?: current
            }
            FileReportOutcome.RulesUnavailable -> {
                // Nothing was written; Try again reloads the sheet and keeps the choice.
                gateJob?.cancel()
                _phase.value = FileReportPhase.RulesUnavailable
            }
            is FileReportOutcome.NotSent -> _phase.update { current ->
                (current as? FileReportPhase.Form)?.copy(sending = false, failed = true, serverWait = null) ?: current
            }
            is FileReportOutcome.WaitingForServer -> {
                // Owner decision 17 Nov: say it is saved on this phone and waiting; never "Sending…" for ever.
                _phase.update { current -> (current as? FileReportPhase.Form)?.copy(sending = false, serverWait = ServerWaitState.WAITING) ?: current }
                val late = followServerAnswer(outcome.confirmation) {
                    _phase.update { current ->
                        if (current is FileReportPhase.Form && current.serverWait != null) current.copy(serverWait = ServerWaitState.NOT_CONFIRMED) else current
                    }
                }
                Feedback.saved(FeedbackOutcomes.fileReport(late))
                show(phase, late)
            }
        }
    }

    companion object {
        /** iOS `FileReportSheet.send`: the sheet closes 1.5 s after the sent message shows (a Swift screen timing). */
        const val CLOSE_DELAY_MILLIS = 1_500L
    }
}

/**
 * Keeps one open report sheet's [controller] across a rotation (the sheet's own composition is rebuilt; this is not).
 * One per opening of the sheet: [FileReportDialog] keys it by an id saved for that opening.
 */
class FileReportViewModel(target: FileReportTarget, organizationId: String, uid: String, reports: FileReports) : ViewModel() {
    val controller = FileReportController(target, organizationId, uid, reports, viewModelScope)
}
