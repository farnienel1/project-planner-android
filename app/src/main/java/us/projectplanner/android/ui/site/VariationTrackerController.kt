package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TrackerUnlockResult
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationNumberAsk
import us.projectplanner.android.data.VariationRenumber
import us.projectplanner.android.data.VariationRenumbering
import us.projectplanner.android.data.VariationSave
import us.projectplanner.android.data.VariationSaving
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.reorderedRows
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.VariationRenumberText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationReopenedMessage
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes

/**
 * A banner under the info card (iOS `TrackerMessage`). [text] null is worded by the screen: "Couldn't load the rules —
 * try again" ([Fallback.RulesUnavailable]), or that the order was not unlocked ([Fallback.NotSaved]). [reopenId]: the
 * pinned variation its Reopen button reopens.
 */
internal data class TrackerMessage(
    val text: String?,
    val tone: Tone,
    val fallback: Fallback = Fallback.RulesUnavailable,
    val reopenId: String? = null,
) {
    enum class Tone { Ok, Warn, Locked }
    enum class Fallback { RulesUnavailable, NotSaved }
}

/** The Change number sheet (iOS `VariationNumberChangeSheet`). */
internal data class NumberSheet(
    val id: String,
    /** The number it has now: the field's grey text. */
    val number: String,
    val typed: String,
    /** The rulebook's refusal, under the field. */
    val error: String? = null,
    /** No rulebook answer: "Couldn't load the rules — try again" there instead. */
    val rulesUnavailable: Boolean = false,
    /** The rulebook's question before a number another variation had is used again. */
    val question: String? = null,
    val saving: Boolean = false,
)

/** The rulebook's words of the page's buttons. */
internal data class TrackerWords(val changeNumber: String, val useAgain: String, val reopen: String)

/** What the Tracker page shows beside the job's own data. */
internal data class TrackerUi(
    /** The rows while a new order is on screen and not saved; null: the stored order. */
    val pendingRows: List<VariationTrackerRow>? = null,
    val dragging: String? = null,
    val busy: Boolean = false,
    val message: TrackerMessage? = null,
    val sheet: NumberSheet? = null,
    val words: TrackerWords? = null,
)

/** Everything a person can do on the Tracker page. */
internal interface VariationTrackerPageActions {
    fun unlockOrder()
    fun showPinned(row: VariationTrackerRow)
    fun dismissMessage()
    fun reopen(id: String)

    /** A long press picked up row [id]. */
    fun startDrag(id: String)

    /** The finger is over row [id]: the picked-up row takes its place. A pinned row is never a target. */
    fun dragOver(id: String)

    /** The finger was lifted: [inside] the list saves the order; outside, it stays on screen, not saved. */
    fun endDrag(inside: Boolean)

    /** ↑ (-1) and ↓ (1): swap with the next Open variation and save. */
    fun moveBy(id: String, delta: Int)
    fun undoOrder()
    fun saveOrder()
    fun openNumber(id: String)
    fun setNumber(typed: String)
    fun saveNumber()

    /** "Use it again", the answer to the sheet's question. */
    fun useNumberAgain()
    fun dismissQuestion()
    fun closeNumber()
}

/**
 * The Tracker page's order, numbers, lock and Reopen (iOS `VariationTrackerView`). It keeps the order on screen; the
 * numbers of that order are `variationRenumberPlan`'s, the same plan the save uses, and every write and message is
 * [VariationRenumbering]'s, [VariationSaving]'s or the rulebook's.
 */
internal class VariationTrackerController(
    private val engine: RulebookEngine,
    private val renumbering: VariationRenumbering,
    private val saving: VariationSaving,
    private val unlock: suspend (String) -> TrackerUnlockResult,
    private val session: Session,
    private val scope: CoroutineScope,
) : VariationTrackerPageActions {
    private val _ui = MutableStateFlow(TrackerUi())
    val ui: StateFlow<TrackerUi> = _ui

    private var page: VariationsPage? = null
    private var gate: ActionGate? = null

    /** The Open variations as they stand on screen, not saved (iOS `order`). */
    private var order: List<String>? = null

    /** The variations as they were when the change started: the save refuses when they changed since (iOS `baseRows`). */
    private var base: List<JsonObject>? = null
    private var previewing: Job? = null

    init {
        scope.launch {
            val words = TrackerWords(
                changeNumber = engine.textConstant(VariationRenumberText.CHANGE_NUMBER_BUTTON_LABEL) ?: return@launch,
                useAgain = engine.textConstant(VariationRenumberText.REUSE_CONFIRM_BUTTON_LABEL) ?: return@launch,
                reopen = engine.textConstant(VariationRenumberText.REOPEN_BUTTON_LABEL) ?: return@launch,
            )
            _ui.update { it.copy(words = words) }
        }
    }

    fun setPage(value: VariationsPage) {
        page = value
        if (order != null) preview()
    }

    fun setGate(value: ActionGate?) {
        gate = value
    }

    private val tracker: VariationTracker? get() = page?.tracker
    private val busy: Boolean get() = _ui.value.busy

    /** Rows may be moved now, and nothing is saving. */
    private fun movable(): VariationTracker? = tracker?.takeIf { canMove(it, gate) && !busy }

    // MARK: The lock and pinned rows

    override fun unlockOrder() {
        val job = page?.job?.id ?: return
        work {
            show(
                when (val result = unlock(job)) {
                    is TrackerUnlockResult.Unlocked -> TrackerMessage(result.message, TrackerMessage.Tone.Ok)
                    is TrackerUnlockResult.OnlineOnly -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
                    is TrackerUnlockResult.Failed -> TrackerMessage(result.message?.takeIf { it.isNotBlank() }, TrackerMessage.Tone.Warn, TrackerMessage.Fallback.NotSaved)
                    TrackerUnlockResult.RulesUnavailable -> TrackerMessage(null, TrackerMessage.Tone.Warn)
                },
            )
        }
    }

    /** A pinned row was tapped: its `variationPinnedMoveText`, with Reopen while the order can be changed (iOS `showPinned`). */
    override fun showPinned(row: VariationTrackerRow) {
        val text = row.pinnedText ?: return
        show(TrackerMessage(text, TrackerMessage.Tone.Locked, reopenId = row.id.takeIf { movable() != null }))
    }

    override fun dismissMessage() = show(null)

    /** Reopen: the status control's own save, back to Open, so the variation can then be moved. */
    override fun reopen(id: String) {
        val row = movable()?.rows?.firstOrNull { it.id == id } ?: return
        // Reopened on another phone meanwhile: nothing to do.
        if (!row.pinned) return show(null)
        val number = tracker?.stored(id)?.text("voNumber") ?: row.number
        work {
            val done = engine.variationReopenedMessage(number) ?: return@work show(TrackerMessage(null, TrackerMessage.Tone.Warn))
            val result = saving.setStatus(session, id, OPEN)
            show(
                when (result) {
                    is VariationSave.Saved -> TrackerMessage(done, TrackerMessage.Tone.Ok)
                    VariationSave.Unchanged -> null
                    is VariationSave.Offline -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
                    is VariationSave.Refused -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
                    is VariationSave.Failed -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
                    VariationSave.RulesUnavailable -> TrackerMessage(null, TrackerMessage.Tone.Warn)
                },
            )
            Feedback.saved(FeedbackOutcomes.variation(result))
        }
    }

    // MARK: The order

    override fun startDrag(id: String) {
        val now = movable() ?: return
        if (id !in now.openIds) return
        // An order left on screen by an earlier drag goes: this one starts from the stored order.
        clearOrder()
        base = now.variations
        _ui.update { it.copy(dragging = id) }
    }

    override fun dragOver(id: String) {
        val dragged = _ui.value.dragging ?: return
        val ids = (order ?: tracker?.openIds ?: return).toMutableList()
        val from = ids.indexOf(dragged)
        val to = ids.indexOf(id)
        if (from < 0 || to < 0 || from == to) return
        ids.add(to, ids.removeAt(from))
        order = ids
        preview()
    }

    override fun endDrag(inside: Boolean) {
        if (_ui.value.dragging == null) return
        _ui.update { it.copy(dragging = null) }
        val next = order
        if (next == null || next == tracker?.openIds) return clearOrder()
        if (inside) save(next)
    }

    override fun moveBy(id: String, delta: Int) {
        val now = movable() ?: return
        val ids = (order ?: now.openIds).toMutableList()
        val from = ids.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        base = now.variations
        show(null)
        save(ids)
    }

    override fun undoOrder() {
        if (!busy) clearOrder()
    }

    override fun saveOrder() {
        if (movable() == null) return
        order?.let(::save)
    }

    private fun clearOrder() {
        previewing?.cancel()
        order = null
        base = null
        _ui.update { it.copy(pendingRows = null, dragging = null) }
    }

    /** The rows of the order on screen, numbered as saving it would number them. */
    private fun preview() {
        val ids = order ?: return
        val now = tracker ?: return clearOrder()
        previewing?.cancel()
        previewing = scope.launch {
            val rows = engine.reorderedRows(now, ids)
            if (order != ids) return@launch
            if (rows != null) _ui.update { it.copy(pendingRows = rows) }
            else {
                // Without the plan's numbers the order cannot be shown, so it is not offered to save either.
                clearOrder()
                show(TrackerMessage(null, TrackerMessage.Tone.Warn))
            }
        }
    }

    private fun save(ids: List<String>) {
        val job = page?.let { VariationJob(it.job.id, it.job.kind, jobLine(it.job.jobNumber, it.job.siteName)) } ?: return
        val from = base ?: tracker?.variations ?: return
        work {
            try {
                val result = renumbering.saveOrder(session, job, ids, from)
                show(message(result))
                Feedback.saved(FeedbackOutcomes.variationRenumber(result))
            } finally {
                clearOrder()
            }
        }
    }

    private fun message(result: VariationRenumber): TrackerMessage = when (result) {
        is VariationRenumber.Saved -> TrackerMessage(result.message, TrackerMessage.Tone.Ok)
        is VariationRenumber.Refused -> TrackerMessage(result.message, if (result.pinned) TrackerMessage.Tone.Locked else TrackerMessage.Tone.Warn)
        is VariationRenumber.Offline -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
        is VariationRenumber.Question -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
        VariationRenumber.RulesUnavailable -> TrackerMessage(null, TrackerMessage.Tone.Warn)
    }

    // MARK: Change number

    override fun openNumber(id: String) {
        val now = movable() ?: return
        // iOS `offersNumberChange`: an Open row, with no order waiting to be saved.
        if (id !in now.openIds || order != null) return
        val number = now.stored(id)?.text("voNumber").orEmpty()
        _ui.update { it.copy(message = null, sheet = NumberSheet(id, number, typed = number)) }
    }

    override fun setNumber(typed: String) = sheet { if (it.saving) it else it.copy(typed = typed) }

    override fun saveNumber() = sendNumber(confirmed = false)

    override fun useNumberAgain() = sendNumber(confirmed = true)

    override fun dismissQuestion() = sheet { it.copy(question = null) }

    override fun closeNumber() {
        if (_ui.value.sheet?.saving != true) _ui.update { it.copy(sheet = null) }
    }

    private fun sendNumber(confirmed: Boolean) {
        val open = _ui.value.sheet ?: return
        val shown = page ?: return
        val now = shown.tracker ?: return
        if (busy) return
        sheet { it.copy(saving = true, error = null, rulesUnavailable = false, question = null) }
        work {
            val job = VariationJob(shown.job.id, shown.job.kind, jobLine(shown.job.jobNumber, shown.job.siteName))
            val ask = VariationNumberAsk(open.id, open.typed, confirmed, now.variations, now.role, now.managesJob)
            val result = renumbering.changeNumber(session, job, ask)
            when (result) {
                is VariationRenumber.Saved -> _ui.update { it.copy(sheet = null, message = message(result)) }
                is VariationRenumber.Refused -> sheet { it.copy(saving = false, error = result.message) }
                is VariationRenumber.Offline -> sheet { it.copy(saving = false, error = result.message) }
                is VariationRenumber.Question -> sheet { it.copy(saving = false, question = result.message) }
                VariationRenumber.RulesUnavailable -> sheet { it.copy(saving = false, rulesUnavailable = true) }
            }
            Feedback.saved(FeedbackOutcomes.variationRenumber(result))
        }
    }

    private fun sheet(change: (NumberSheet) -> NumberSheet) = _ui.update { ui -> ui.copy(sheet = ui.sheet?.let(change)) }

    private fun show(message: TrackerMessage?) = _ui.update { it.copy(message = message) }

    /** One save at a time: `busy` is set before it starts, so a second drop or tap while it runs does nothing. */
    private fun work(body: suspend () -> Unit) {
        if (busy) return
        _ui.update { it.copy(busy = true) }
        scope.launch {
            try {
                // To its end even when the page is left (iOS).
                withContext(NonCancellable) { body() }
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    private fun VariationTracker.stored(id: String): JsonObject? = variations.firstOrNull { it.text("id").equals(id, ignoreCase = true) }

    companion object {
        private const val OPEN = "open"

        /** iOS `canDrag` without `busy`: people who may reorder, an order that is not locked, and online. */
        fun canMove(tracker: VariationTracker, gate: ActionGate?): Boolean = tracker.canReorder && !tracker.orderLocked && gate == ActionGate.Enabled
    }
}
