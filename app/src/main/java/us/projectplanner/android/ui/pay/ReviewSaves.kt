package us.projectplanner.android.ui.pay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerSaveOutcome
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.shownToReviewer
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.SaveFeedback

/** What a reviewer's save came to on the screen. [wrote]: the sheet changed on the server. [closes]: the box or page it was pressed in goes ([SheetReviewUi.closed]). */
internal class ReviewAnswer(
    val message: String?,
    val wrote: Boolean = false,
    val closes: Boolean = message == null,
    val asksWhetherSaved: Boolean = false,
    val feedback: SaveFeedback? = FeedbackDecision.save(succeeded = message == null),
)

/**
 * Nobody pressed anything, so a signed copy built again whose answer never came back says nothing, as on the person's own page
 * ([us.projectplanner.android.data.OwnTimesheetSaver.rebuildSignedCopy]): the page shows the live figures either way, and the
 * next visit looks again.
 */
internal fun isLeftUnsaid(action: ManagerAction, outcome: ManagerSaveOutcome): Boolean =
    action == ManagerAction.RebuildSignedCopy && outcome == ManagerSaveOutcome.Unconfirmed

/**
 * The saves on Review Timesheet, one after the other. A save is compared with the sheet as the page showed it
 * (`timesheetSavePlan`, RULEBOOK §8 1.171.0), so after one that wrote something that sheet's buttons wait until its page shows
 * it ([nextPageAfter]): else a quick second press would be refused for the reviewer's own first one. Used on the main thread.
 */
internal class ReviewSaves(private val scope: CoroutineScope, private val feedback: (SaveFeedback?) -> Unit) {
    val state = MutableStateFlow(SheetReviewUi())

    /** The page last opened on each sheet, by its document id. */
    private val pages = HashMap<String, StateFlow<PageState<SheetDetail>>>()

    /** The state of a save that is done and only waits for its page: it holds back nothing on another sheet. */
    private var waitsForPage: SheetReviewUi? = null

    fun page(documentId: String, page: StateFlow<PageState<SheetDetail>>) {
        pages[documentId] = page
    }

    /** Another person or organisation: nothing of before is shown or waited for. */
    fun clear() {
        pages.clear()
        state.value = SheetReviewUi()
    }

    /** Whether a save on [documentId] must wait: one is under way on any sheet, or the last one here is not on the page yet. */
    fun busy(documentId: String): Boolean = state.value.let { it.busy != null && (it.documentId == documentId || it !== waitsForPage) }

    fun save(documentId: String, key: String, save: suspend () -> ReviewAnswer) {
        if (busy(documentId)) return
        var saving = SheetReviewUi(documentId = documentId, busy = key)
        state.value = saving
        val page = pages[documentId]
        val before = page?.value?.shownToReviewer()
        scope.launch {
            val answer = save()
            feedback(answer.feedback)
            // Another person took its place meanwhile.
            if (state.value !== saving) return@launch
            if (answer.closes) {
                saving = saving.copy(closed = key)
                state.value = saving
            }
            if (answer.wrote && page != null && before != null) {
                waitsForPage = saving
                nextPageAfter(page.map { it.shownToReviewer() }, before)
            }
            // Unless another sheet's save, or another person, took its place while this one waited.
            if (state.value === saving) state.value = saving.copy(busy = null, message = answer.message, entryKey = key, asksWhetherSaved = answer.asksWhetherSaved)
        }
    }

    private fun PageState<SheetDetail>.shownToReviewer(): JsonObject? = (this as? PageState.Ready)?.value?.shownToReviewer
}

/** How long a save waits for its page, so a listener that lost the signal does not hold the buttons for ever. */
internal const val NEXT_PAGE_LIMIT_MS = 10_000L

/**
 * Waits until [pages] (the sheet as its open page shows it; null: not shown just now) shows another sheet than [sent], at
 * most [limitMs]. Whether it did. When it did not, the next save is still compared with what the page shows, so nothing is
 * lost: at worst the rulebook refuses it ("This timesheet changed after you opened it").
 */
internal suspend fun nextPageAfter(pages: Flow<JsonObject?>, sent: JsonObject, limitMs: Long = NEXT_PAGE_LIMIT_MS): Boolean =
    withTimeoutOrNull(limitMs) { pages.first { it != null && it != sent } } != null
