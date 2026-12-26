package us.projectplanner.android.ui.warnings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.clash
import us.projectplanner.android.data.NoticeCard
import us.projectplanner.android.data.NoticeDismiss
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WarningDismissing
import us.projectplanner.android.data.WarningsState

/**
 * Warnings' Dismiss on the page (parity A34; iOS `requestRemoveWarning` → `WarningDismissConfirmationSheet` →
 * `confirmRemoveWarning`, and `dismissExpiredQualification`; web `WarningsScreen`'s `askDismiss` / `confirmDismiss`).
 * One question at a time. It stays open while the dismissal runs and when it fails, with the reason (web's; iOS closes
 * it at once and says nothing). An expired qualification is dismissed with no question. The words are the rulebook's.
 *
 * @param message a [WarningsMessage] of a kind, with the rulebook's text where it has one.
 * @param show shows a message at the foot of the page.
 */
class WarningDismissModel(
    private val dismissals: WarningDismissing,
    private val message: suspend (WarningsMessageKind, String?) -> WarningsMessage,
    private val show: (WarningsMessage) -> Unit,
    /** What the dismissal came to and how many other warnings were still active, for the feedback. */
    private val dismissed: (ClashApprovalResult, Int) -> Unit,
    private val qualificationDismissed: (ClashApprovalResult) -> Unit,
) {
    /** The question open, what it dismisses and the list it was asked over. */
    private data class Asked(val ask: NoticeDismiss.Ask, val state: WarningsState.Ready, val question: DismissQuestion)

    private val asked = MutableStateFlow<Asked?>(null)

    /** The expired qualifications being dismissed, by card key. */
    private val running = MutableStateFlow<Set<String>>(emptySet())

    val question: Flow<DismissQuestion?> = asked.map { it?.question }.distinctUntilChanged()
    val busyCards: StateFlow<Set<String>> get() = running

    /** Dismiss pressed on the card [key] ([ClashCard.cardId] or [NoticeCard.key]) of [state]: opens its question, or returns the qualification to dismiss now. */
    fun press(state: WarningsState.Ready, key: String): Pair<NoticeCard, NoticeDismiss.Qualification>? {
        val copy = state.cards.copy ?: return null
        val clash = state.active.clash(key)
        val card = state.cards.byRow.values.firstOrNull { it.key == key }
        when (val dismiss = clash?.dismiss ?: card?.dismiss) {
            null -> return null
            is NoticeDismiss.Qualification -> return card?.to(dismiss)
            is NoticeDismiss.Ask -> asked.compareAndSet(null, Asked(dismiss, state, DismissQuestion(dismiss.title, dismiss.detail, copy)))
        }
        return null
    }

    /** "Keep warning", or the sheet swiped away: nothing is written. Not while the dismissal runs. */
    fun keep() = asked.update { if (it?.question?.busy == true) it else null }

    /** A new visit: no question left over from the last one. A failure it was waiting to say is said on the page. */
    fun reset() {
        asked.getAndUpdate { null }?.question?.problem?.let(show)
    }

    /** The app has said why the question's dismissal failed, once the page had closed: the question goes with it. */
    fun problemTold() = asked.update { if (it?.question?.problem != null) null else it }

    /** "Dismiss permanently" ([latest]: the list now, for its newest approvals and what is left). */
    suspend fun confirm(session: Session, latest: () -> WarningsState.Ready?) {
        val open = asked.value ?: return
        if (open.question.busy) return
        val busy = open.copy(question = open.question.copy(busy = true, problem = null))
        if (!asked.compareAndSet(open, busy)) return
        var after: Asked? = open
        var failure: WarningsMessage? = null
        try {
            val now = latest() ?: open.state
            // The rows left once this card's have gone (iOS counts its list after the dismissal).
            // A clash has gone once every key it writes has: two days' cards can share one of them.
            val remaining = now.active.count { row -> !open.ask.keys.containsAll((row as? ClashCard)?.dismiss?.keys ?: listOf(row.key)) }
            // Without the stored keys an approval could be written over: nothing is written then.
            val result = resolvedKeys(now)?.let { dismissals.dismiss(session, open.ask, it) } ?: ClashApprovalResult.RulesUnavailable
            dismissed(result, remaining)
            val said = WarningsActions.dismissMessage(result)?.let { message(it, open.question.copy.failed) }
            when (result) {
                // Gone from this phone's list at once; a held write is said at the foot of the page.
                ClashApprovalResult.Saved, ClashApprovalResult.PendingSync -> {
                    after = null
                    said?.let(show)
                }
                else -> {
                    failure = said
                    after = open.copy(question = open.question.copy(problem = said))
                }
            }
        } finally {
            // Never left on "Dismissing…". The page was opened again meanwhile: its question is left alone, and a
            // failure with no question left to say it in is said at the foot of the page.
            if (!asked.compareAndSet(busy, after)) failure?.let(show)
        }
    }

    /** An expired qualification's Dismiss: no question and no notice (iOS `dismissExpiredQualification`). */
    suspend fun qualification(session: Session, card: NoticeCard, dismiss: NoticeDismiss.Qualification, failed: String?) {
        while (true) {
            val now = running.value
            if (card.key in now) return
            if (running.compareAndSet(now, now + card.key)) break
        }
        try {
            val result = dismissals.dismissQualification(session, dismiss)
            qualificationDismissed(result)
            WarningsActions.dismissMessage(result)?.let { show(message(it, failed)) }
        } finally {
            running.update { it - card.key }
        }
    }

    /** Every stored `warningResolutions` key (`resolvedWarningKeys`), so an approval is never written over. */
    private fun resolvedKeys(state: WarningsState.Ready): List<String>? =
        (state.decisions?.decisions?.get("resolvedKeys") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
}
