package us.projectplanner.android.ui.warnings

import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.rulebook.WarningDismissCopy
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason

/** What Warnings says after Approve, Un-approve or Dismiss. Words only: no rule (JVM-tested). */
enum class WarningsMessageKind {
    /** iOS: "Only admins and managers can approve clashes." */
    APPROVE_REFUSED,

    /** Android only (iOS has no failure text for approve): "Could not approve this clash. …" */
    APPROVE_FAILED,

    /** iOS: "Only admins and managers can un-approve clashes." */
    UNAPPROVE_REFUSED,

    /** iOS: "Could not un-approve this clash. Check your connection, or ask an admin." */
    UNAPPROVE_FAILED,

    /** The trash on a clash's booking was refused: why ([WarningsMessage.text]), else "This booking could not be deleted." */
    BOOKING_NOT_DELETED,

    /** The rulebook's `WARNING_DISMISS_COPY.failed` ([WarningsMessage.text]): "Could not dismiss this warning. Try again." */
    DISMISS_FAILED,

    /** The server did not confirm in time: Firestore sends it when it can. */
    PENDING_SYNC,

    /** The rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE` ([WarningsMessage.text]). */
    ONLINE_ONLY,

    /** "Couldn't load the rules — try again". */
    RULES_UNAVAILABLE,

    /** Refresh is done; iOS: "Updated · 3 active · Full week · 7 Dec–11 Dec" ([WarningsMessage.updated]). */
    UPDATED,

    /** Refresh has no server answer yet; iOS: "Still loading. Warnings will appear when ready." */
    STILL_LOADING,
}

/**
 * One message; a new [id] each time, so the same words twice show twice. [ofRefresh]: Refresh said it, about the list on screen
 * then. [about]: whose card and which day ("Pat Lee, Tue 17 Nov"), for the app to say with it once the page has closed.
 */
data class WarningsMessage(
    val id: Long, val kind: WarningsMessageKind, val text: String? = null, val updated: WarningsUpdated? = null, val ofRefresh: Boolean = false,
    val about: String? = null,
) {
    /** What a new visit of the page still says: what an approve or a dismissal came to, never the last visit's Refresh (iOS `refreshMessage` goes with its page). */
    fun forNextVisit(): WarningsMessage? = takeUnless { ofRefresh }

    /**
     * What the app says of it once the page has closed, in the words the page has for it ([warningsMessageText]). Null: nothing
     * was refused, or Refresh said it, about a list nobody looks at any more.
     */
    fun lateReason(): LateReason? = if (ofRefresh) null else when (kind) {
        WarningsMessageKind.APPROVE_REFUSED -> LateReason.Own(R.string.warnings_approve_refused, about)
        WarningsMessageKind.APPROVE_FAILED -> LateReason.Own(R.string.warnings_approve_failed, about)
        WarningsMessageKind.UNAPPROVE_REFUSED -> LateReason.Own(R.string.warnings_unapprove_refused, about)
        WarningsMessageKind.UNAPPROVE_FAILED -> LateReason.Own(R.string.warnings_unapprove_failed, about)
        WarningsMessageKind.BOOKING_NOT_DELETED -> text?.let { LateReason.Words(it, about) } ?: LateReason.Own(R.string.booking_not_deleted_fallback, about)
        WarningsMessageKind.DISMISS_FAILED, WarningsMessageKind.ONLINE_ONLY -> text?.let { LateReason.Words(it, about) } ?: LateReason.NoRules(about)
        WarningsMessageKind.RULES_UNAVAILABLE -> LateReason.NoRules(about)
        WarningsMessageKind.PENDING_SYNC, WarningsMessageKind.UPDATED, WarningsMessageKind.STILL_LOADING -> null
    }
}

object WarningsActions {
    /** Approve's message (iOS `approveClash`): none when it was saved. */
    fun approveMessage(result: ClashApprovalResult): WarningsMessageKind? = when (result) {
        ClashApprovalResult.Saved -> null
        ClashApprovalResult.PendingSync -> WarningsMessageKind.PENDING_SYNC
        ClashApprovalResult.NotAllowed -> WarningsMessageKind.APPROVE_REFUSED
        ClashApprovalResult.OnlineOnly -> WarningsMessageKind.ONLINE_ONLY
        ClashApprovalResult.RulesUnavailable -> WarningsMessageKind.RULES_UNAVAILABLE
        // The server's rules refused it: the person is not staff there (iOS's own refusal words).
        is ClashApprovalResult.Failed ->
            if (result.code == PERMISSION_DENIED) WarningsMessageKind.APPROVE_REFUSED else WarningsMessageKind.APPROVE_FAILED
    }

    /** Un-approve's message (iOS `unapproveClash`): any error is "Could not un-approve this clash. …". */
    fun unapproveMessage(result: ClashApprovalResult): WarningsMessageKind? = when (result) {
        ClashApprovalResult.Saved -> null
        ClashApprovalResult.PendingSync -> WarningsMessageKind.PENDING_SYNC
        ClashApprovalResult.NotAllowed -> WarningsMessageKind.UNAPPROVE_REFUSED
        ClashApprovalResult.OnlineOnly -> WarningsMessageKind.ONLINE_ONLY
        ClashApprovalResult.RulesUnavailable -> WarningsMessageKind.RULES_UNAVAILABLE
        is ClashApprovalResult.Failed -> WarningsMessageKind.UNAPPROVE_FAILED
    }

    /** Dismiss's message: any refusal or failure is the rulebook's `failed`, as web (iOS shows none, only its refusal haptic). */
    fun dismissMessage(result: ClashApprovalResult): WarningsMessageKind? = when (result) {
        ClashApprovalResult.Saved -> null
        ClashApprovalResult.PendingSync -> WarningsMessageKind.PENDING_SYNC
        ClashApprovalResult.OnlineOnly -> WarningsMessageKind.ONLINE_ONLY
        ClashApprovalResult.RulesUnavailable -> WarningsMessageKind.RULES_UNAVAILABLE
        ClashApprovalResult.NotAllowed, is ClashApprovalResult.Failed -> WarningsMessageKind.DISMISS_FAILED
    }

    private const val PERMISSION_DENIED = "permission-denied"
}

/**
 * The Dismiss question on screen (iOS `WarningDismissConfirmationSheet`): the rulebook's [copy], the warning's own
 * [title] and [detail] (`warningDismissRequest`), and what the last try came to ([problem]) with the question still open.
 */
data class DismissQuestion(
    val title: String,
    val detail: String,
    val copy: WarningDismissCopy,
    /** Being dismissed: "Dismissing…", both buttons off. */
    val busy: Boolean = false,
    val problem: WarningsMessage? = null,
)
