package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.TrackerChange
import us.projectplanner.android.data.TrackerUnlockResult
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerBase
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationTrackerSaving
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes

/**
 * A banner under the info card (iOS `TrackerMessage`). [text] null is worded by the screen ([fallback]). [reopen]: the
 * Submitted or Closed row its Reopen button opens again. [saved]: a warning about a change that did go through.
 */
internal data class TrackerMessage(
    val text: String?,
    val tone: Tone,
    val fallback: Fallback = Fallback.RulesUnavailable,
    val reopen: VariationTrackerRow? = null,
    val saved: Boolean = false,
) {
    enum class Tone { Ok, Warn, Locked }

    /** "Couldn't load the rules — try again"; the order was not unlocked; the person has no name to store. */
    enum class Fallback { RulesUnavailable, NotSaved, NoName }
}

/** The Change number sheet (iOS `VariationNumberChangeSheet`) for one open variation. */
internal data class NumberChangeUi(
    val row: VariationTrackerRow,
    val typed: String,
    val saving: Boolean = false,
    val error: TrackerMessage? = null,
    /** `needsConfirm`: asked before anything is written. */
    val question: String? = null,
)

/**
 * What the Tracker page does (iOS `VariationTrackerView`'s drag, ↑ ↓, Change number, Reopen and Unlock order): one save at
 * a time, each saved to its end even when the page is left. The rulebook decides every order, number and word
 * ([VariationTrackerSaving]); this only holds what is on screen.
 */
internal class VariationTrackerController(private val scope: CoroutineScope, private val jobId: String, private val saving: VariationTrackerSaving) {
    private val tracker = MutableStateFlow<VariationTracker?>(null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _message = MutableStateFlow<TrackerMessage?>(null)
    val message: StateFlow<TrackerMessage?> = _message

    /** The rows in the order being saved, with the numbers it gives them; null when nothing is being moved. */
    private val _moving = MutableStateFlow<List<VariationTrackerRow>?>(null)
    val moving: StateFlow<List<VariationTrackerRow>?> = _moving

    private val _number = MutableStateFlow<NumberChangeUi?>(null)
    val number: StateFlow<NumberChangeUi?> = _number

    /** The page as it is now. */
    fun setTracker(value: VariationTracker?) {
        tracker.value = value
    }

    /** ↑ (-1), ↓ (1), or a drag dropped at [index] among the open variations. */
    fun moveBy(id: String, delta: Int) {
        val at = tracker.value?.openIds?.indexOf(id) ?: return
        if (at >= 0) moveTo(id, at + delta)
    }

    fun moveTo(id: String, index: Int) {
        val now = tracker.value ?: return
        val base = now.base ?: return
        val open = now.openIds
        if (id !in open || index !in open.indices || open[index] == id) return
        val order = (open - id).toMutableList().apply { add(index, id) }
        run {
            _message.value = null
            _moving.value = saving.preview(now, order)
            val result = saving.saveOrder(base, order)
            show(result)
            arrived(base, result)
            _moving.value = null
        }
    }

    /** A Submitted or Closed row was tapped (iOS `showPinned`); [mayReopen]: with Reopen, while the order can be changed. */
    fun showPinned(row: VariationTrackerRow, mayReopen: Boolean) {
        row.pinnedText?.let { _message.value = TrackerMessage(it, TrackerMessage.Tone.Locked, reopen = row.takeIf { mayReopen }) }
    }

    fun reopen(row: VariationTrackerRow) {
        val now = tracker.value ?: return
        // Removed, or open again, since the banner came up.
        if (now.rows.none { it.id == row.id && it.pinned }) return dismissMessage()
        run {
            val result = saving.reopen(row)
            show(result)
            now.base?.let { arrived(it, result) }
        }
    }

    fun unlockOrder() = run {
        val result = saving.unlockOrder(jobId)
        Feedback.saved(FeedbackOutcomes.variationTracker(result))
        _message.value = when (result) {
            is TrackerUnlockResult.Unlocked -> TrackerMessage(result.message, TrackerMessage.Tone.Ok)
            is TrackerUnlockResult.OnlineOnly -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
            is TrackerUnlockResult.Failed -> TrackerMessage(result.message?.takeIf { it.isNotBlank() }, TrackerMessage.Tone.Warn, TrackerMessage.Fallback.NotSaved)
            TrackerUnlockResult.RulesUnavailable -> TrackerMessage(null, TrackerMessage.Tone.Warn)
        }
    }

    fun dismissMessage() {
        _message.value = null
    }

    // MARK: - Change number

    fun openNumber(row: VariationTrackerRow) {
        if (_busy.value || row.pinned || tracker.value?.base == null) return
        _message.value = null
        _number.value = NumberChangeUi(row, typed = row.number)
    }

    fun typeNumber(text: String) = _number.update { it?.copy(typed = text, error = null) }

    fun closeNumber() {
        if (_number.value?.saving != true) _number.value = null
    }

    /** Cancel on the reuse question: back to the number. */
    fun keepNumber() = _number.update { it?.copy(question = null) }

    /** Save, then "Use it again" ([confirmed]). */
    fun saveNumber(confirmed: Boolean = false) {
        val sheet = _number.value ?: return
        val base = tracker.value?.base ?: return
        if (sheet.saving) return
        run {
            _number.value = sheet.copy(saving = true, error = null, question = null)
            val result = saving.changeNumber(base, sheet.row.id, sheet.typed, confirmed)
            when (result) {
                is TrackerChange.Saved -> {
                    _number.value = null
                    show(result)
                    arrived(base, result)
                }
                is TrackerChange.Ask -> _number.value = sheet.copy(question = result.question)
                else -> {
                    Feedback.saved(FeedbackOutcomes.variationTracker(result))
                    _number.value = sheet.copy(error = words(result))
                }
            }
        }
    }

    // MARK: - One save at a time

    private fun run(work: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        scope.launch {
            try {
                withContext(NonCancellable) { work() }
            } finally {
                _busy.value = false
            }
        }
    }

    private fun show(result: TrackerChange) {
        Feedback.saved(FeedbackOutcomes.variationTracker(result))
        _message.value = words(result)
    }

    /**
     * Waits for the saved change to come back on the page before the next one may start: a second ↑ pressed in between
     * would be worked out from the old order and refused as changed by someone else.
     */
    private suspend fun arrived(base: VariationTrackerBase, result: TrackerChange) {
        if (result is TrackerChange.Saved) withTimeoutOrNull(ARRIVES_MS) { tracker.first { it?.base?.rows != base.rows } }
    }

    private fun words(result: TrackerChange): TrackerMessage? = when (result) {
        is TrackerChange.Saved -> TrackerMessage(result.message, if (result.copiesFailed) TrackerMessage.Tone.Warn else TrackerMessage.Tone.Ok, saved = result.copiesFailed)
        is TrackerChange.NotSaved -> TrackerMessage(result.message, if (result.pinned) TrackerMessage.Tone.Locked else TrackerMessage.Tone.Warn)
        TrackerChange.NoName -> TrackerMessage(null, TrackerMessage.Tone.Warn, TrackerMessage.Fallback.NoName)
        TrackerChange.RulesUnavailable -> TrackerMessage(null, TrackerMessage.Tone.Warn)
        is TrackerChange.Ask, TrackerChange.Unchanged -> null
    }

    companion object {
        const val ARRIVES_MS = 3_000L
    }
}
