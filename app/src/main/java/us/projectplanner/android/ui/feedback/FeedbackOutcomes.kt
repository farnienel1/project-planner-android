package us.projectplanner.android.ui.feedback

import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.data.ClientSave
import us.projectplanner.android.data.ComplianceOutcome
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DocumentOutcome
import us.projectplanner.android.data.ExportOutcome
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.JobTypeSave
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerSaveOutcome
import us.projectplanner.android.data.MaterialLineSave
import us.projectplanner.android.data.OvertimeWriteResult
import us.projectplanner.android.data.OwnEntryOutcome
import us.projectplanner.android.data.OwnRevisionOutcome
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.data.PasswordChangeResult
import us.projectplanner.android.data.PersonalAuditOutcome
import us.projectplanner.android.data.RevisionOutcome
import us.projectplanner.android.data.SettingsSave
import us.projectplanner.android.data.SignOutcome
import us.projectplanner.android.data.SiteAuditSubmit
import us.projectplanner.android.data.SubcontractorFirmSave
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.data.IssueRemoveOutcome
import us.projectplanner.android.data.ToolboxIssueOutcome
import us.projectplanner.android.data.ToolboxRemindOutcome
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.data.TrackerChange
import us.projectplanner.android.data.TrackerUnlockResult
import us.projectplanner.android.data.VariationSave
import us.projectplanner.android.data.WholesalerSave

/**
 * Each Android save's own result read as iOS reads its result (`Feedback.saved(_:)`, `saved(_:pendingSync:)`,
 * `saved(refusal:)`, `saved(error:)`). Pure and JVM-tested. Nothing is decided here: "saved", "kept for sync",
 * "nothing to save" and "not saved" are the results' own answers. Mapping rules, the same for every type:
 * - went through → the success haptic ([SaveFeedback.SavedHaptic]), or the named event where iOS plays one;
 * - Pending sync / queued on this phone, or saved on this phone and waiting for the server (#128) → `SAVED_OFFLINE`;
 * - nothing to save → nothing (iOS owner decision 4);
 * - online only while offline, refused, invalid, failed, or no rulebook answer → `ACTION_REFUSED`.
 */
object FeedbackOutcomes {
    private val saved: SaveFeedback = SaveFeedback.SavedHaptic
    private val offline: SaveFeedback = SaveFeedback.Event(FeedbackEvent.SAVED_OFFLINE)
    private val refused: SaveFeedback = SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED)

    /** My Profile, My notifications, Change password's own fields, My list picks ([OwnSave]). */
    fun own(result: OwnSave): SaveFeedback? = when (result) {
        OwnSave.Saved -> saved
        OwnSave.PendingSync, OwnSave.Queued -> offline
        OwnSave.NothingToSave -> null
        is OwnSave.OnlineOnly, is OwnSave.Invalid, OwnSave.RulesUnavailable, is OwnSave.Failed, OwnSave.NotSent -> refused
    }

    /**
     * One Save that wrote several own fields (My Profile's mobile number, then the billing details): one feedback for
     * the whole Save (guide §1.3, iOS `saveProfile`). A refusal wins, then "kept for sync", then saved.
     */
    fun own(results: List<OwnSave>): SaveFeedback? {
        val each = results.mapNotNull(::own)
        return each.firstOrNull { it == refused } ?: each.firstOrNull { it == offline } ?: each.firstOrNull()
    }

    fun password(result: PasswordChangeResult): SaveFeedback = when (result) {
        PasswordChangeResult.Changed -> saved
        else -> refused
    }

    fun compliance(result: ComplianceOutcome): SaveFeedback = when (result) {
        ComplianceOutcome.Saved -> saved
        else -> refused
    }

    /** A firm's document; a save that kept the file but could not tidy an old one still saved. */
    fun document(result: DocumentOutcome): SaveFeedback = when (result) {
        DocumentOutcome.Saved, is DocumentOutcome.SavedFileKept -> saved
        else -> refused
    }

    fun personalAudit(result: PersonalAuditOutcome): SaveFeedback = when (result) {
        is PersonalAuditOutcome.Saved -> saved
        // Saved on this phone, waiting for the server (known issue #128); the late answer plays its own.
        is PersonalAuditOutcome.WaitingForServer, PersonalAuditOutcome.Kept -> offline
        else -> refused
    }

    /** A new site audit on a job is kept on the phone first (iOS `Feedback.saved(true, pendingSync: true)`), then sent; a changed one is saved. */
    fun siteAudit(result: SiteAuditSubmit): SaveFeedback = when (result) {
        SiteAuditSubmit.Kept -> offline
        SiteAuditSubmit.Saved, is SiteAuditSubmit.SavedExcept -> saved
        else -> refused
    }

    fun fileReport(result: FileReportOutcome): SaveFeedback? = when (result) {
        FileReportOutcome.Sent -> saved
        FileReportOutcome.PendingSync -> offline
        // Nobody can tell yet: neither saved nor refused.
        FileReportOutcome.Unknown -> null
        else -> refused
    }

    fun orgSettings(result: SettingsSave): SaveFeedback? = when (result) {
        SettingsSave.Saved -> saved
        SettingsSave.NothingToSave -> null
        is SettingsSave.WaitingForServer -> offline
        else -> refused
    }

    fun catalogue(result: CatalogueSave): SaveFeedback? = when (result) {
        CatalogueSave.Saved -> saved
        CatalogueSave.PendingSync, is CatalogueSave.WaitingForServer -> offline
        CatalogueSave.NothingToSave -> null
        else -> refused
    }

    /** A job's material lines, Add material, Edit material and Delete (iOS `MaterialsAddWithCatalogueSheet` / the line's
     * Delete: `Feedback.saved(true)` / `saved(false)`). */
    fun materialLine(result: MaterialLineSave): SaveFeedback? = when (result) {
        MaterialLineSave.Saved -> saved
        MaterialLineSave.PendingSync, is MaterialLineSave.WaitingForServer -> offline
        MaterialLineSave.NothingToSave -> null
        else -> refused
    }

    /** Add, Edit and Delete Wholesaler (iOS `WholesalerEditorSheet`: `Feedback.saved(true)` / `saved(false)`). */
    fun wholesaler(result: WholesalerSave): SaveFeedback? = when (result) {
        WholesalerSave.Saved -> saved
        WholesalerSave.PendingSync, is WholesalerSave.WaitingForServer -> offline
        WholesalerSave.NothingToSave -> null
        is WholesalerSave.OnlineOnly, WholesalerSave.RulesUnavailable, is WholesalerSave.Failed, is WholesalerSave.Incomplete -> refused
    }

    /** New, Edit and Delete Client (iOS `CreateClientView` / `EditClientView`: `Feedback.saved(true)`). */
    fun client(result: ClientSave): SaveFeedback? = when (result) {
        is ClientSave.Saved -> saved
        is ClientSave.WaitingForServer -> offline
        ClientSave.NothingToSave -> null
        is ClientSave.OnlineOnly, ClientSave.RulesUnavailable, is ClientSave.Failed -> refused
    }

    /** A job type added or removed (iOS `Feedback.saved(true)`); adding one that is there already is refused. */
    fun jobType(result: JobTypeSave, adding: Boolean): SaveFeedback? = when (result) {
        JobTypeSave.Saved -> saved
        JobTypeSave.NothingToSave -> if (adding) refused else null
        is JobTypeSave.OnlineOnly, JobTypeSave.RulesUnavailable, is JobTypeSave.Failed, is JobTypeSave.Stays -> refused
    }

    /** A sub contractor firm or its operative saved (iOS `SubcontractorFirmEditorView.save`, `SubcontractorFirmDetailView.save`). */
    fun subcontractorFirm(result: SubcontractorFirmSave): SaveFeedback? = when (result) {
        SubcontractorFirmSave.Saved -> saved
        SubcontractorFirmSave.PendingSync, is SubcontractorFirmSave.WaitingForServer -> offline
        SubcontractorFirmSave.NothingToSave -> null
        is SubcontractorFirmSave.OnlineOnly, SubcontractorFirmSave.RulesUnavailable, is SubcontractorFirmSave.Failed -> refused
    }

    /** Add, edit and status of a variation (iOS `VariationEditorSheet.save`, `VariationDetailView.applyStatus`). */
    fun variation(result: VariationSave): SaveFeedback? = when (result) {
        is VariationSave.Saved -> saved
        VariationSave.Unchanged -> null
        is VariationSave.Offline, is VariationSave.Refused, VariationSave.NoName, VariationSave.RulesUnavailable, is VariationSave.Failed -> refused
    }

    /** A new order, a changed number and Reopen on the Tracker (iOS `VariationTrackerView`); a question is not an outcome yet. */
    fun variationTracker(result: TrackerChange): SaveFeedback? = when (result) {
        is TrackerChange.Saved -> saved
        is TrackerChange.Ask, TrackerChange.Unchanged -> null
        is TrackerChange.NotSaved, TrackerChange.NoName, TrackerChange.RulesUnavailable -> refused
    }

    /** Unlock order (iOS `VariationTrackerView.unlockOrder`). */
    fun variationTracker(result: TrackerUnlockResult): SaveFeedback =
        if (result is TrackerUnlockResult.Unlocked) saved else refused

    /**
     * Signing a toolbox talk or RAMS (parity A54): iOS `Feedback.saved(signed, pendingSync: queued)` after `signTalk`.
     */
    fun toolboxSign(result: ToolboxSignOutcome): SaveFeedback? = when (result) {
        ToolboxSignOutcome.Saved -> saved
        is ToolboxSignOutcome.PendingSync -> offline
        is ToolboxSignOutcome.Offline, ToolboxSignOutcome.RulesUnavailable, ToolboxSignOutcome.Invalid, is ToolboxSignOutcome.Failed, is ToolboxSignOutcome.PageFull,
        is ToolboxSignOutcome.LateFailed -> refused
        ToolboxSignOutcome.AlreadySigning -> null
    }

    /** Issuing a toolbox talk or sending it to more people (parity A54): iOS `Feedback.saved(issued)` after `issueTalk`. */
    fun toolboxIssue(result: ToolboxIssueOutcome): SaveFeedback? = when (result) {
        is ToolboxIssueOutcome.Saved -> saved
        // Another talk had gone out: the one picked now was not sent.
        is ToolboxIssueOutcome.AlreadySent -> if (result.sameTalk) saved else refused
        ToolboxIssueOutcome.NobodyNew -> null
        is ToolboxIssueOutcome.Refused, is ToolboxIssueOutcome.Offline, ToolboxIssueOutcome.RulesUnavailable, is ToolboxIssueOutcome.Failed,
        ToolboxIssueOutcome.Unconfirmed -> refused
    }

    /** "Remind pending" on an issued talk (parity A54): iOS `if reminded > 0 { Feedback.saved(reminder.saved) }`. */
    fun toolboxRemind(result: ToolboxRemindOutcome): SaveFeedback? = when (result) {
        // Nobody's notification was written: no reminder went out.
        is ToolboxRemindOutcome.Sent -> if (result.notTold < result.people) saved else refused
        ToolboxRemindOutcome.NobodyPending -> null
        ToolboxRemindOutcome.Gone, is ToolboxRemindOutcome.Offline, ToolboxRemindOutcome.RulesUnavailable, is ToolboxRemindOutcome.PageFull, is ToolboxRemindOutcome.Failed -> refused
    }

    /** Removing an issued toolbox talk or RAMS (parity A54): iOS `Feedback.saved(removed)` after `removeIssue`. */
    fun issueRemove(result: IssueRemoveOutcome): SaveFeedback? = when (result) {
        IssueRemoveOutcome.Saved -> saved
        IssueRemoveOutcome.NothingToRemove -> null
        is IssueRemoveOutcome.Refused, IssueRemoveOutcome.RulesUnavailable, is IssueRemoveOutcome.Failed -> refused
    }

    /** A new RAMS, H&S document or company talk (parity A54): iOS `Feedback.saved(saved)` after `addRams` and the others. */
    fun healthSafetyUpload(result: HsUploadOutcome): SaveFeedback = when (result) {
        HsUploadOutcome.Saved, HsUploadOutcome.AlreadySaved -> saved
        else -> refused
    }

    /** The task writes (parity A42): iOS `ProjectTaskStore` saves play `Feedback.saved(true / false)`. */
    fun task(result: TaskSave): SaveFeedback? = when (result) {
        TaskSave.Saved, is TaskSave.SavedWith -> saved
        TaskSave.PendingSync -> offline
        TaskSave.NothingToSave -> null
        else -> refused
    }

    /** The deadline writes (parity A43): iOS `ProjectDeadlinesView.persistDeadlines` plays `Feedback.saved(true / false)`. */
    fun deadline(result: DeadlineSave): SaveFeedback? = when (result) {
        is DeadlineSave.Saved -> saved
        DeadlineSave.NothingToSave -> null
        is DeadlineSave.OnlineOnly, DeadlineSave.NotAllowed, DeadlineSave.RulesUnavailable, is DeadlineSave.Refused, is DeadlineSave.Failed, is DeadlineSave.Unconfirmed -> refused
    }

    /** iOS `DeleteMyAccountView`: `Feedback.saved(refusal: result.failureMessage)`. */
    fun accountDeletion(result: DeletionOutcome): SaveFeedback = when (result) {
        DeletionOutcome.Deleted -> saved
        else -> refused
    }

    /**
     * The person started their update to an exported timesheet (parity A65; iOS `MyTimesheetView.createRevisionAndOpen`:
     * `Feedback.saved(true)` when it was made, `actionRefused` for a refusal). An update that was open already is only opened.
     */
    fun ownRevision(result: OwnRevisionOutcome): SaveFeedback? = when (result) {
        is OwnRevisionOutcome.Open -> saved.takeIf { result.created }
        OwnRevisionOutcome.AlreadyRunning -> null
        is OwnRevisionOutcome.Offline, OwnRevisionOutcome.RulesUnavailable, is OwnRevisionOutcome.Refused, is OwnRevisionOutcome.Failed -> refused
    }

    /** Signing your own timesheet (iOS `MyTimesheetView.markTimesheetSigned` → `timesheetSigned`); a second press plays nothing. */
    fun timesheetSign(result: SignOutcome): FeedbackEvent? = when (result) {
        SignOutcome.Signed -> FeedbackEvent.TIMESHEET_SIGNED
        SignOutcome.AlreadySigning -> null
        is SignOutcome.Offline, SignOutcome.RulesUnavailable, is SignOutcome.NotLoaded, is SignOutcome.Refused, is SignOutcome.Changed,
        SignOutcome.NotNow, is SignOutcome.Failed, SignOutcome.Unconfirmed -> FeedbackEvent.ACTION_REFUSED
    }

    /**
     * A reviewer's save on somebody's timesheet: signing off or counter-signing again → `timesheetSigned` (iOS
     * `OperativeTimesheetReviewView`'s sign sheet), ✓ ✕ ⚙ → the saved haptic (iOS `playSaved`); a second press plays nothing,
     * nor does a signed copy built again, which nobody pressed. [lost] (`timesheetSavePlan`'s `notSaved`, 1.190.0 point 41):
     * somebody else changed the same thing, so what was pressed was not kept; refused, never saved.
     */
    fun timesheetReview(action: ManagerAction, result: ManagerSaveOutcome, lost: Boolean = false): SaveFeedback? = if (action == ManagerAction.RebuildSignedCopy) null else when (result) {
        ManagerSaveOutcome.Saved, ManagerSaveOutcome.AlreadySaved -> when {
            action is ManagerAction.SignOff -> SaveFeedback.Event(FeedbackEvent.TIMESHEET_SIGNED)
            lost -> refused
            else -> saved
        }
        is ManagerSaveOutcome.BookingChanged -> saved
        ManagerSaveOutcome.Busy -> null
        else -> refused
    }

    /**
     * What a reviewer changed behind the lines: ✕ and ⚙ on a line's booking and Cancel changes (iOS `confirmReviewRemoval`,
     * `saveReviewBookingEdit`, `cancelReviewerChanges`). Refused when Cancel changes left something; nothing for a second
     * press, or for ⚙ with the hours as they were, which writes nothing.
     */
    fun reviewBookings(result: ManagerSaveOutcome): SaveFeedback? = when (result) {
        is ManagerSaveOutcome.BookingChanged -> if (result.complete) saved else refused
        ManagerSaveOutcome.Saved, ManagerSaveOutcome.AlreadySaved, ManagerSaveOutcome.Busy -> null
        else -> refused
    }

    /**
     * A revision made, sent or cancelled (iOS `createRevisionForPerson`, `sendDraftRevision`, `cancelDraftRevision`). One that
     * was open already is only opened: nothing. A draft that had to stay is refused.
     */
    fun timesheetRevision(result: RevisionOutcome): SaveFeedback? = when (result) {
        is RevisionOutcome.Open -> if (result.alreadyOpen) null else saved
        is RevisionOutcome.Told -> if (result.kept) refused else saved
        is RevisionOutcome.Stopped -> if (result.outcome == ManagerSaveOutcome.Busy) null else refused
    }

    /**
     * Email and export (iOS `OperativeTimesheetsView`): one haptic for the run, refused when a sheet could not be marked as
     * exported; saved when sheets were, though their email failed (the message says so); nothing when no sheet was exported.
     */
    fun timesheetExport(result: ExportOutcome): SaveFeedback? = when (result) {
        is ExportOutcome.Done -> if (result.stampFailed) refused else if (result.stamped > 0) saved else null
        is ExportOutcome.Stopped, ExportOutcome.RulesUnavailable, ExportOutcome.AlreadyRunning -> null
    }

    /** A price work or expense line saved by its owner (iOS `PayeClaimsViews` → `timesheetSaved`). [lost]: as [timesheetReview]'s. */
    fun claimLine(result: ClaimOutcome, lost: Boolean = false): FeedbackEvent = when (result) {
        ClaimOutcome.Saved, is ClaimOutcome.SavedWithMessage -> if (lost) FeedbackEvent.ACTION_REFUSED else FeedbackEvent.TIMESHEET_SAVED
        else -> FeedbackEvent.ACTION_REFUSED
    }

    /** A price work or expense line deleted by its owner on their own timesheet, as [claimLine]. */
    fun entryDeleted(result: OwnEntryOutcome, lost: Boolean): FeedbackEvent =
        if (result is OwnEntryOutcome.Saved && !lost) FeedbackEvent.TIMESHEET_SAVED else FeedbackEvent.ACTION_REFUSED

    /** A claims review Approve (iOS `claimsReviewed(approvedCount:)`), or `ACTION_REFUSED` when it did not save. */
    fun claimsReview(result: ClaimOutcome, approvedCount: Int): FeedbackEvent = when (result) {
        ClaimOutcome.Saved, is ClaimOutcome.SavedWithMessage -> FeedbackDecision.claimsReviewed(approvedCount)
        else -> FeedbackEvent.ACTION_REFUSED
    }

    /** Any other claims save (iOS `Feedback.saved(_:)`). */
    fun claim(result: ClaimOutcome): SaveFeedback = when (result) {
        ClaimOutcome.Saved, is ClaimOutcome.SavedWithMessage -> saved
        else -> refused
    }

    /** An overtime action with a named event (send, return, generate): saved → [success]. */
    fun overtime(result: OvertimeWriteResult, success: FeedbackEvent): FeedbackEvent? = when (result) {
        is OvertimeWriteResult.Saved -> success
        OvertimeWriteResult.PendingSync -> FeedbackEvent.SAVED_OFFLINE
        // Nobody can tell yet: neither saved nor refused.
        is OvertimeWriteResult.Unknown -> null
        else -> FeedbackEvent.ACTION_REFUSED
    }

    /** Any other overtime save (iOS `Feedback.saved(_:)`). */
    fun overtimeSave(result: OvertimeWriteResult): SaveFeedback = when (result) {
        is OvertimeWriteResult.Saved -> saved
        OvertimeWriteResult.PendingSync -> offline
        else -> refused
    }

    /**
     * A clash approved for the weekly report (iOS `WarningsDetailView` :1302–1313): `warningResolved(remaining)` /
     * `ALL_WARNINGS_CLEAR`, Pending sync → `SAVED_OFFLINE`, anything else → `ACTION_REFUSED`.
     */
    fun clashApproval(result: ClashApprovalResult, remainingActiveCount: Int): FeedbackEvent = when (result) {
        ClashApprovalResult.Saved -> FeedbackDecision.warningResolved(remainingActiveCount)
        ClashApprovalResult.PendingSync -> FeedbackEvent.SAVED_OFFLINE
        else -> FeedbackEvent.ACTION_REFUSED
    }

    /** A warning dismissed (iOS `confirmRemoveWarning`): as an approved clash, `warningResolved(remaining)`. */
    fun warningDismissal(result: ClashApprovalResult, remainingActiveCount: Int): FeedbackEvent = clashApproval(result, remainingActiveCount)

    /** An expired qualification dismissed (iOS `dismissExpiredQualification`, `Feedback.saved(true / false)`). */
    fun qualificationDismissal(result: ClashApprovalResult): SaveFeedback = clashUnapproval(result)

    /** "Un-approve" (iOS `Feedback.saved(error:)`). */
    fun clashUnapproval(result: ClashApprovalResult): SaveFeedback = when (result) {
        ClashApprovalResult.Saved -> saved
        ClashApprovalResult.PendingSync -> offline
        else -> refused
    }
}
