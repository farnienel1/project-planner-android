package us.projectplanner.android.ui.warnings

import us.projectplanner.android.data.ClashApprovalResult

/** What Warnings says after Approve or Un-approve. Words only: no rule (JVM-tested). */
enum class WarningsMessageKind {
    /** iOS: "Only admins and managers can approve clashes." */
    APPROVE_REFUSED,

    /** Android only (iOS has no failure text for approve): "Could not approve this clash. …" */
    APPROVE_FAILED,

    /** iOS: "Only admins and managers can un-approve clashes." */
    UNAPPROVE_REFUSED,

    /** iOS: "Could not un-approve this clash. Check your connection, or ask an admin." */
    UNAPPROVE_FAILED,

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

    private const val PERMISSION_DENIED = "permission-denied"
}
