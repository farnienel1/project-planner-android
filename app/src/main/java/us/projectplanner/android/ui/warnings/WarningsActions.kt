package us.projectplanner.android.ui.warnings

import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditRouting

/** What Warnings says after Approve, Un-approve or a clash row's trash. Words only: no rule (JVM-tested). */
enum class WarningsMessageKind {
    /** iOS: "Only admins and managers can approve clashes." */
    APPROVE_REFUSED,

    /** Android only (iOS has no failure text for approve): "Could not approve this clash. …" */
    APPROVE_FAILED,

    /** iOS: "Only admins and managers can un-approve clashes." */
    UNAPPROVE_REFUSED,

    /** iOS: "Could not un-approve this clash. Check your connection, or ask an admin." */
    UNAPPROVE_FAILED,

    /** The booking was deleted but the clash's dismissal was not saved (Android only: iOS says nothing). */
    DISMISS_FAILED,

    /** The server did not confirm in time: Firestore sends it when it can. */
    PENDING_SYNC,

    /** The rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE` ([WarningsMessage.text]). */
    ONLINE_ONLY,

    /** "Couldn't load the rules — try again". */
    RULES_UNAVAILABLE,
}

/** One message; a new [id] each time, so the same words twice show twice. */
data class WarningsMessage(val id: Long, val kind: WarningsMessageKind, val text: String? = null)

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

    /** The dismissal after a trash: silent when saved or waiting to sync (as iOS), otherwise said. */
    fun dismissMessage(result: ClashApprovalResult): WarningsMessageKind? = when (result) {
        ClashApprovalResult.Saved, ClashApprovalResult.PendingSync -> null
        ClashApprovalResult.RulesUnavailable -> WarningsMessageKind.RULES_UNAVAILABLE
        else -> WarningsMessageKind.DISMISS_FAILED
    }

    /**
     * A clash row's trash (owner Q15): the booking delete, then, only when the delete went ahead (deleted, or queued
     * as Pending sync), the clash's permanent dismissal. iOS dismisses whatever the delete came to
     * (`removeOperativeBooking` ignores its result); Android does not dismiss a clash whose booking is still there.
     *
     * @return the delete's outcome, and the dismissal's result (null when it was not tried).
     */
    suspend fun removeThenDismiss(
        delete: suspend () -> BookingEditRouting.Outcome,
        dismiss: suspend () -> ClashApprovalResult,
    ): Pair<BookingEditRouting.Outcome, ClashApprovalResult?> {
        val outcome = delete()
        if (!wentAhead(outcome)) return outcome to null
        return outcome to dismiss()
    }

    /** A delete that went ahead: done, queued, or done with the signed-timesheet warning. */
    fun wentAhead(outcome: BookingEditRouting.Outcome): Boolean =
        outcome is BookingEditRouting.Outcome.DeletedWithWarning || BookingDeleteWarning.warnsAfter(outcome)

    private const val PERMISSION_DENIED = "permission-denied"
}
