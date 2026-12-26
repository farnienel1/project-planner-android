package us.projectplanner.android.ui.pay

import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.OvertimeActions
import us.projectplanner.android.data.OvertimeChoiceStep
import us.projectplanner.android.data.OvertimeChoices
import us.projectplanner.android.data.OvertimeCogStart
import us.projectplanner.android.data.OvertimeLineItem
import us.projectplanner.android.data.OvertimePage
import us.projectplanner.android.data.OvertimeView
import us.projectplanner.android.data.OvertimeWork
import us.projectplanner.android.data.OvertimeWriteResult
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.OvertimeEarlyWarning
import us.projectplanner.android.rulebook.OvertimeOfflineAction
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.formatPayePayrunDay
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/** The page's button words, all the rulebook's (`OVERTIME_*_LABEL`). */
data class OvertimeLabels(
    val send: String,
    val generate: String,
    val returnLabel: String,
    val outOfDate: String,
    val total: String,
)

/** What the line's ⚙ sheet edits: the person's own choice, or a decider's choice on a request line. */
data class OvertimeCogTarget(
    val booking: JsonObject,
    val bookingId: String,
    /** The person's line, when it is their own choice; null for a decider's line. */
    val item: OvertimeLineItem?,
    val start: OvertimeCogStart,
    /** The booking's day (`formatPayePayrunDay`) and job, over the sheet (iOS `bookingCard`). */
    val day: String = "",
    val job: String = "",
    /** A decider's line: what the person sent, whose times may stay as they are; null for their own choice. */
    val requestLine: JsonObject? = null,
)

/** The ✕ that removes the whole booking, waiting for "Remove booking" (`OVERTIME_DELETE_WARNING`). */
data class OvertimeConfirm(
    val warning: JsonObject,
    val bookingId: String,
    val choice: kotlinx.serialization.json.JsonElement?,
    /** The line, when "Remove booking" removes it at once ([OvertimeWork.DIRECT]); null for a choice kept until it is sent. */
    val direct: OvertimeLineItem? = null,
)

/** A message under the buttons. The screen words the [Kind]s that iOS words in Swift (chrome, `strings_overtime.xml`). */
sealed interface OvertimeMessage {
    /** The rulebook's words (or the server's). */
    data class Text(val text: String) : OvertimeMessage
    enum class Kind : OvertimeMessage { Sent, ReportSaved, PendingSync, NothingOutside, NotAllowed, RulesUnavailable }
}

/** One overtime page on screen: the rulebook's page and view, the screen's choices and what is running. */
data class OvertimeUi(
    val page: PayLoad<OvertimePage> = PayLoad.Loading,
    /** Null until the rulebook answers for these choices (or when it does not: [rulesMissing]). */
    val view: OvertimeView? = null,
    val labels: OvertimeLabels? = null,
    /** The rulebook did not answer for the view or the words: "Couldn't load the rules — try again". */
    val rulesMissing: Boolean = false,
    val busy: Boolean = false,
    val message: OvertimeMessage? = null,
    val confirm: OvertimeConfirm? = null,
    /** "This period hasn't ended yet", waiting for "Generate anyway" (`overtimeReportEarlyWarning`). */
    val early: OvertimeEarlyWarning? = null,
    val cog: OvertimeCogTarget? = null,
    /** `offlineAvailability(id)` of each online-only action ([OvertimeOfflineAction]). */
    val gates: Map<String, ActionGate> = emptyMap(),
    /** A report to draw and share, until the screen has handed it to the share sheet. */
    val share: OvertimeReportShare? = null,
) {
    fun enabled(actionId: String): Boolean = !busy && gates[actionId] == ActionGate.Enabled

    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while any action is held offline. */
    val offlineMessage: String? get() = gates.values.firstNotNullOfOrNull { (it as? ActionGate.Disabled)?.message }
}

/**
 * What the overtime page's buttons ask for: [OvertimeController] in the app, a recording stand-in in the screen tests
 * (`OvertimeLinesContentTest`). Every answer behind them is the controller's, i.e. the rulebook's.
 */
interface OvertimePageActions {
    fun retry()
    fun tick(item: OvertimeLineItem)
    fun cross(item: OvertimeLineItem)
    fun confirmDelete()
    fun dismissConfirm()
    fun openCog(item: OvertimeLineItem)
    fun openDeciderCog(booking: JsonObject, requestLine: JsonObject)
    suspend fun preview(target: OvertimeCogTarget, start: String, end: String, multiplier: Double?): JsonObject?
    fun saveCog(start: String, end: String, multiplier: Double?)
    fun cancelCog()
    fun decide(bookingId: String, kind: String)
    fun send()
    fun withdraw(requestId: String)
    fun returnRequest(requestId: String)
    fun generate()
    fun generateAnyway()
    fun dismissEarly()
    fun share(rows: JsonObject)
}

/**
 * The overtime page's state and actions (wave 5 slice 3, parity A68), the twin of iOS `OvertimeLinesView`'s `@State`
 * (`choices`, `deciderChoices`, `cog`, `confirmDelete`, `busy`, `message`, `shareURL`) and its actions. Plain Kotlin so
 * it can be driven without Android; every decision is [OvertimeChoices] / [OvertimeActions], i.e. the rulebook's.
 * Choices live here only until sent or returned (RULEBOOK §25), as iOS keeps them in the view.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OvertimeController(
    private val engine: RulebookEngine,
    private val choices: OvertimeChoices,
    private val actions: OvertimeActions,
    private val scope: CoroutineScope,
    pageFlow: Flow<PayLoad<OvertimePage>>,
    online: StateFlow<Boolean>,
) : OvertimePageActions {
    private val personChoices = MutableStateFlow(JsonObject(emptyMap()))
    private val deciderChoices = MutableStateFlow(JsonObject(emptyMap()))
    private val retries = MutableStateFlow(0)
    private val local = MutableStateFlow(OvertimeUi())
    /** One ✓ ✕ ⚙ step at a time: each reads the choices as the last step left them (quick taps never overwrite). */
    private val marks = Mutex()
    /** Counts the visits of the page ([startAgain]). */
    private var visits = 0

    /** Busy only with asking whether the range has ended ([generate]): nothing is being saved yet. */
    private var askingEarly = false

    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val page: StateFlow<PayLoad<OvertimePage>> = pageFlow.stateIn(scope, sharing, PayLoad.Loading)

    private val labels = retries.mapLatest { Asked(labels(), true) }.stateIn(scope, sharing, Asked<OvertimeLabels>(null, false))

    private val gates = combine(online, retries) { _, _ -> Unit }.mapLatest {
        OvertimeOfflineAction.ALL.associateWith { actions.gate(it) }
    }.stateIn(scope, sharing, emptyMap())

    private val view = combine(page, personChoices, deciderChoices, retries) { p, mine, theirs, _ -> Triple(p, mine, theirs) }
        .mapLatest { (p, mine, theirs) ->
            when (p) {
                is PayLoad.Ready -> if (p.value.visible) Asked(choices.view(p.value, mine, theirs), true) else Asked(null, false)
                else -> Asked(null, false)
            }
        }.stateIn(scope, sharing, Asked<OvertimeView>(null, false))

    /** A rulebook answer, and whether it was asked yet (null after asking: no answer). */
    private data class Asked<T>(val value: T?, val asked: Boolean) {
        val missing: Boolean get() = asked && value == null
    }

    val state: StateFlow<OvertimeUi> = combine(local, page, view, labels, gates) { l, p, v, words, g ->
        l.copy(
            page = p,
            view = v.value,
            labels = words.value,
            rulesMissing = v.missing || (p is PayLoad.Ready && words.missing),
            gates = g,
        )
    }.stateIn(scope, sharing, OvertimeUi())

    private suspend fun labels(): OvertimeLabels? = OvertimeLabels(
        send = engine.textConstant("OVERTIME_SEND_FOR_APPROVAL_LABEL") ?: return null,
        generate = engine.textConstant("OVERTIME_GENERATE_REPORT_LABEL") ?: return null,
        returnLabel = engine.textConstant("OVERTIME_RETURN_LABEL") ?: return null,
        outOfDate = engine.textConstant("OVERTIME_REPORT_OUT_OF_DATE_LABEL") ?: return null,
        total = engine.textConstant("OVERTIME_REPORT_TOTAL_LABEL") ?: return null,
    )

    /** "Try again" after "Couldn't load the rules": asks the rulebook again for the words, gates and view. */
    override fun retry() {
        local.update { it.copy(message = null) }
        retries.update { it + 1 }
    }

    /**
     * The page has closed: the marks not sent, an open ⚙ or question and what was said go, as the iPhone's `@State` does. While
     * something is being saved the marks stay until its answer has come, and the next visit shows that: saved, they go too; not
     * saved, they are there to try again ([run]).
     */
    fun startAgain() {
        visits++
        if (local.value.busy && !askingEarly) return local.update { it.copy(cog = null, confirm = null, early = null, share = null) }
        askingEarly = false
        clearMarks()
        local.value = OvertimeUi()
    }

    private fun clearMarks() {
        personChoices.value = JsonObject(emptyMap())
        deciderChoices.value = JsonObject(emptyMap())
    }

    private fun ready(): OvertimePage? = (page.value as? PayLoad.Ready)?.value

    /** One save at a time; [save] gives what came of it (null: there was nothing to save). The marks cannot be tapped meanwhile. */
    private fun run(save: suspend () -> OvertimeWriteResult?) {
        if (local.value.busy) return
        local.update { it.copy(busy = true, message = null) }
        val visit = visits
        scope.launch {
            try {
                val result = save()
                if (result.saved && visit != visits) marks.withLock { clearMarks() }
            } finally {
                local.update { it.copy(busy = false) }
            }
        }
    }

    private val OvertimeWriteResult?.saved: Boolean get() = this is OvertimeWriteResult.Saved || this is OvertimeWriteResult.PendingSync

    /**
     * [write] is carried through with what follows it on the server, its notices and "Booking cancelled", also when the person
     * signs out or changes company before the answer. Only the write: nothing that reads the page is kept going for it.
     */
    private suspend fun toItsEnd(write: suspend () -> OvertimeWriteResult): OvertimeWriteResult = withContext(NonCancellable) { write() }

    private fun say(message: OvertimeMessage?) = local.update { it.copy(message = message) }

    // MARK: - The person's ✓ ✕ ⚙

    /** ✓ (iOS `onTick` → `choose(line, .tick)`). */
    override fun tick(item: OvertimeLineItem) {
        if (item.mode == OvertimeWork.DIRECT) return direct(item, APPROVE)
        val visit = visits
        scope.launch { marks.withLock { apply(choices.tick(item, personChoices.value), visit) } }
    }

    /** ✕ (iOS `onCross`): a whole-booking delete asks first. */
    override fun cross(item: OvertimeLineItem) {
        if (item.mode == OvertimeWork.DIRECT) return directCross(item)
        val visit = visits
        scope.launch {
            val p = ready() ?: return@launch
            marks.withLock { apply(choices.cross(p, item, personChoices.value), visit, item.bookingId) }
        }
    }

    /** "Remove booking" on the delete warning: the ✕ is kept (iOS `prompt.apply()`). */
    override fun confirmDelete() {
        val confirm = local.value.confirm ?: return
        local.update { it.copy(confirm = null) }
        confirm.direct?.let { return direct(it, STRIKE) }
        val visit = visits
        scope.launch {
            marks.withLock {
                val choice = confirm.choice?.takeIf { visit == visits } ?: return@withLock
                personChoices.value = JsonObject(personChoices.value + (confirm.bookingId to choice))
            }
        }
    }

    /** "Go back" on the delete warning: nothing changes. */
    override fun dismissConfirm() = local.update { it.copy(confirm = null) }

    /** The rulebook's answer to a tap on the visit [visit]: nothing is marked, asked or said once that page has closed. */
    private fun apply(step: OvertimeChoiceStep, visit: Int, bookingId: String? = null) {
        if (visit != visits) return
        when (step) {
            is OvertimeChoiceStep.Updated -> personChoices.value = step.choices
            is OvertimeChoiceStep.Confirm -> {
                val id = bookingId ?: return
                local.update { it.copy(confirm = OvertimeConfirm(step.warning, id, step.choices[id])) }
            }
            is OvertimeChoiceStep.Message -> say(OvertimeMessage.Text(step.message))
            OvertimeChoiceStep.NothingOutside -> say(OvertimeMessage.Kind.NothingOutside)
            OvertimeChoiceStep.RulesUnavailable -> say(OvertimeMessage.Kind.RulesUnavailable)
        }
    }

    // MARK: - A line changed at once (iOS `direct`)

    private fun direct(item: OvertimeLineItem, decision: JsonObject) = run {
        val p = ready() ?: return@run null
        val result = toItsEnd { actions.direct(p, item, decision) }
        Feedback.saved(FeedbackOutcomes.overtimeSave(result))
        say(message(result, null))
        result
    }

    /** ✕ that saves at once: on a page that closed meanwhile it is still saved, or said why not; only its question goes with the page. */
    private fun directCross(item: OvertimeLineItem) {
        val visit = visits
        scope.launch {
            val p = ready() ?: return@launch
            when (val stop = choices.directCross(p, item)) {
                null -> direct(item, STRIKE)
                is OvertimeChoiceStep.Confirm -> local.update { if (visit == visits) it.copy(confirm = OvertimeConfirm(stop.warning, item.bookingId, null, direct = item)) else it }
                else -> apply(stop, visits)
            }
        }
    }

    // MARK: - The ⚙ sheet

    /** Opens ⚙ for the person's own line (iOS `cog = OvertimeCogTarget(booking:, kind: .choice)`). */
    override fun openCog(item: OvertimeLineItem) {
        openCog(item.booking, item.bookingId, item, null)
    }

    /** Opens ⚙ for a decider's line (`kind: .decision`). */
    override fun openDeciderCog(booking: JsonObject, requestLine: JsonObject) {
        openCog(booking, requestLine.text("bookingId").orEmpty(), null, requestLine)
    }

    private fun openCog(booking: JsonObject?, bookingId: String, item: OvertimeLineItem?, requestLine: JsonObject?) {
        val visit = visits
        scope.launch {
            val p = ready() ?: return@launch
            val b = booking ?: return@launch
            val start = choices.cogStart(p, b, requestLine)
            val day = if (start == null) null else engine.formatPayePayrunDay(b.text("dayKey").orEmpty())
            // The page closed meanwhile: no sheet opens by itself at the next visit.
            if (visit != visits) return@launch
            if (start == null || day == null) return@launch say(OvertimeMessage.Kind.RulesUnavailable)
            val job = listOfNotNull(b.text("jobNumber"), b.text("jobName")).filter(String::isNotBlank).joinToString(" ")
            local.update { it.copy(cog = OvertimeCogTarget(b, bookingId, item, start, day, job, requestLine)) }
        }
    }

    /** The sheet's before / after (`overtimeCogPreview`: `{ beforeText, afterText, changed, error }`). */
    override suspend fun preview(target: OvertimeCogTarget, start: String, end: String, multiplier: Double?): JsonObject? {
        val p = ready() ?: return null
        return choices.cogPreview(p, target.booking, target.requestLine, start, end, multiplier)
    }

    /**
     * Save on the sheet: the ⚙ choice (iOS `onSave` → `choose` / `overtimeChoiceAfter` on `deciderChoices`), or the change at
     * once ([OvertimeWork.DIRECT]). A time the rulebook refuses (quarter hours, 1.167.0) is said in its words first:
     * `overtimeDirectWrites` answers it with no reason. On a page that closed meanwhile a change that saves at once is still
     * saved, or said why not; a mark goes with the page.
     */
    override fun saveCog(start: String, end: String, multiplier: Double?) {
        val target = local.value.cog ?: return
        local.update { it.copy(cog = null) }
        val visit = visits
        scope.launch {
            val answer = choices.cogError(target.booking, target.requestLine, start, end, multiplier)
            if (visit != visits && target.item?.mode != OvertimeWork.DIRECT) return@launch
            val stop = answer ?: return@launch say(OvertimeMessage.Kind.RulesUnavailable)
            stop.value?.let { return@launch say(OvertimeMessage.Text(it)) }
            if (target.item?.mode == OvertimeWork.DIRECT) {
                return@launch direct(target.item, JsonObject(mapOf(
                    "action" to JsonPrimitive("edit"), "start" to JsonPrimitive(start), "end" to JsonPrimitive(end),
                    "multiplier" to (multiplier?.let(::JsonPrimitive) ?: JsonNull),
                )))
            }
            marks.withLock {
                if (target.item != null) {
                    apply(choices.cog(target.item, personChoices.value, start, end, multiplier), visit)
                } else {
                    decided(choices.decideCog(deciderChoices.value, target.bookingId, target.booking, target.requestLine, start, end, multiplier), visit)
                }
            }
        }
    }

    override fun cancelCog() = local.update { it.copy(cog = null) }

    // MARK: - The decider's ✓ ✕

    /** ✓ / ✕ on a request line (iOS `decide(line.bookingId, event:)`); [kind] is "tick" or "cross". */
    override fun decide(bookingId: String, kind: String) {
        val visit = visits
        scope.launch { marks.withLock { decided(choices.decide(deciderChoices.value, bookingId, kind), visit) } }
    }

    /** As [apply], for the decider's marks: [next], or no answer (null). */
    private fun decided(next: JsonObject?, visit: Int) {
        if (visit != visits) return
        if (next == null) say(OvertimeMessage.Kind.RulesUnavailable) else deciderChoices.value = next
    }

    // MARK: - Writes

    /** Send for approval (iOS `sendForApproval`). The choices are cleared once it is sent, as iOS. */
    override fun send() = run {
        val p = ready() ?: return@run null
        val fallback = state.value.view?.submit?.message
        val sent = personChoices.value
        val result = toItsEnd { actions.send(p, sent, fallback) }
        // Guide v1.1 §4 (owner decision 2): "Send for approval" plays `overtimeSent` (iOS `sendForApproval`).
        Feedback.play(FeedbackOutcomes.overtime(result, FeedbackEvent.OVERTIME_SENT))
        if (result.saved) marks.withLock { personChoices.value = JsonObject(emptyMap()) }
        say(message(result, OvertimeMessage.Kind.Sent))
        result
    }

    /** Withdraw request (iOS `withdrawOvertimeRequest`; iOS shows no message once withdrawn). */
    override fun withdraw(requestId: String) = run {
        val p = ready() ?: return@run null
        val result = toItsEnd { actions.withdraw(p, requestId) }
        Feedback.saved(FeedbackOutcomes.overtimeSave(result))
        say(message(result, null))
        result
    }

    /** Return overtime (iOS `returnRequest`), with the card's finished decisions; the message is the rulebook's. */
    override fun returnRequest(requestId: String) = run {
        val p = ready() ?: return@run null
        val card = state.value.view?.cards?.firstOrNull { it.card.id == requestId } ?: return@run null
        val result = toItsEnd { actions.returnRequest(p, requestId, card.decisions) }
        // Guide v1.1 §4 (owner decision 2): the Return plays `overtimeReturned` (iOS `returnRequest`).
        Feedback.play(FeedbackOutcomes.overtime(result, FeedbackEvent.OVERTIME_RETURNED))
        if (result.saved) {
            val done = card.card.lines.map { it.bookingId }.toSet()
            marks.withLock { deciderChoices.value = JsonObject(deciderChoices.value.filterKeys { it !in done }) }
        }
        say(message(result, null))
        result
    }

    /**
     * Generate overtime report: a range that is still running asks first (`overtimeReportEarlyWarning`), and nothing is saved until
     * [generateAnyway]; no answer saves nothing. The question goes with the page ([startAgain]), so another range or person never gets it.
     */
    override fun generate() {
        val p = ready() ?: return
        if (local.value.busy) return
        // Not theirs to make: said at once, with nothing to ask first.
        if (!p.mine) return saveReport()
        val visit = visits
        askingEarly = true
        local.update { it.copy(busy = true) }
        scope.launch {
            val early = actions.earlyWarning(p)
            if (visit != visits) return@launch
            askingEarly = false
            local.update { it.copy(busy = false, early = early?.value) }
            when {
                early == null -> say(OvertimeMessage.Kind.RulesUnavailable)
                early.value == null -> saveReport()
            }
        }
    }

    /** "Generate anyway": the question goes first, so a second press finds nothing to save. */
    override fun generateAnyway() {
        if (local.value.early == null) return
        dismissEarly()
        saveReport()
    }

    /** "Cancel": the page stays as it was. */
    override fun dismissEarly() = local.update { it.copy(early = null) }

    /** The report is saved, then its PDF goes to the share sheet (iOS `generateReport`). */
    private fun saveReport() = run {
        val p = ready() ?: return@run null
        val visit = visits
        val made = actions.generateReport(p, personChoices.value, onScreen = { visit == visits })
        // Guide §4 `timesheetSaved`: the overtime report is saved (iOS `generateReport`).
        Feedback.play(FeedbackOutcomes.overtime(made.result, FeedbackEvent.TIMESHEET_SAVED))
        say(message(made.result, OvertimeMessage.Kind.ReportSaved))
        // The page was closed meanwhile: the report is saved and listed, but no share sheet opens by itself at the next visit.
        if (visit == visits) made.rows?.let(::share)
        made.result
    }

    /** A saved report's row: its PDF to the share sheet (iOS `share(report)`). */
    override fun share(rows: JsonObject) {
        val p = ready() ?: return
        local.update { it.copy(share = OvertimeReportShare(rows, p.rangeStart, p.rangeEnd)) }
    }

    /** The screen has handed the PDF to the share sheet. */
    fun shared() = local.update { it.copy(share = null) }

    /** The PDF could not be drawn from the rows (no rulebook answer) or written: "Couldn't load the rules — try again". */
    fun shareFailed() = local.update { it.copy(share = null, message = OvertimeMessage.Kind.RulesUnavailable) }

    private fun message(result: OvertimeWriteResult, saved: OvertimeMessage.Kind?): OvertimeMessage? = when (result) {
        is OvertimeWriteResult.Saved -> result.message?.let(OvertimeMessage::Text) ?: saved
        OvertimeWriteResult.PendingSync -> OvertimeMessage.Kind.PendingSync
        is OvertimeWriteResult.OnlineOnly -> OvertimeMessage.Text(result.message)
        is OvertimeWriteResult.Refused -> OvertimeMessage.Text(result.message)
        OvertimeWriteResult.NotAllowed -> OvertimeMessage.Kind.NotAllowed
        OvertimeWriteResult.RulesUnavailable -> OvertimeMessage.Kind.RulesUnavailable
        is OvertimeWriteResult.Failed -> OvertimeMessage.Text(result.message)
        is OvertimeWriteResult.Unknown -> OvertimeMessage.Text(result.message)
    }

    private companion object {
        val APPROVE = JsonObject(mapOf("action" to JsonPrimitive("approve")))
        val STRIKE = JsonObject(mapOf("action" to JsonPrimitive("strike")))
    }
}
