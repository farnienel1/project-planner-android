package us.projectplanner.android.ui.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.SubcontractorSaveReport
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.data.IssueRemoveOutcome
import us.projectplanner.android.data.AskedBooking
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.data.ComplianceOutcome
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DocumentOutcome
import us.projectplanner.android.data.ExportOutcome
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.LeaveRequestResult
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerSaveOutcome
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
import us.projectplanner.android.data.ToolboxRemindOutcome
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.data.write.WriteResult

/**
 * The event table (guide §4, iOS `FeedbackEvent.sound` / `.haptic`) and every result → feedback choice (iOS
 * `FeedbackDecision`). Each choice reads a result the app already has.
 */
class FeedbackDecisionTest {
    private val savedHaptic: SaveFeedback = SaveFeedback.SavedHaptic
    private val offline: SaveFeedback = SaveFeedback.Event(FeedbackEvent.SAVED_OFFLINE)
    private val refused: SaveFeedback = SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED)

    @Test fun eventTableMatchesTheGuide() {
        val expected = mapOf(
            FeedbackEvent.BOOKING_SAVED to (FeedbackSound.SUCCESS to FeedbackHaptic.SUCCESS),
            FeedbackEvent.BOOKING_EDITED to (FeedbackSound.SUCCESS to FeedbackHaptic.SUCCESS),
            FeedbackEvent.BOOKING_REQUESTED to (FeedbackSound.SENT to FeedbackHaptic.SENT),
            FeedbackEvent.BOOKING_APPROVED to (FeedbackSound.APPROVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.BOOKING_DECLINED to (FeedbackSound.REMOVED to FeedbackHaptic.REMOVED),
            FeedbackEvent.BOOKING_DELETED to (FeedbackSound.REMOVED to FeedbackHaptic.REMOVED),
            FeedbackEvent.LEAVE_REQUESTED to (FeedbackSound.SENT to FeedbackHaptic.SENT),
            FeedbackEvent.LEAVE_BOOKED to (FeedbackSound.SUCCESS to FeedbackHaptic.SUCCESS),
            FeedbackEvent.LEAVE_APPROVED to (FeedbackSound.APPROVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.LEAVE_DECLINED to (FeedbackSound.REMOVED to FeedbackHaptic.REMOVED),
            FeedbackEvent.WARNING_RESOLVED to (FeedbackSound.RESOLVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.ALL_WARNINGS_CLEAR to (FeedbackSound.APPROVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.TIMESHEET_SIGNED to (FeedbackSound.APPROVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.TIMESHEET_SAVED to (FeedbackSound.SUCCESS to FeedbackHaptic.SUCCESS),
            FeedbackEvent.USER_INVITED to (FeedbackSound.SENT to FeedbackHaptic.SENT),
            FeedbackEvent.SAVED_OFFLINE to (FeedbackSound.QUEUED to FeedbackHaptic.SENT),
            FeedbackEvent.LEAVE_EDITED to (FeedbackSound.SUCCESS to FeedbackHaptic.SUCCESS),
            FeedbackEvent.LEAVE_REMOVED to (FeedbackSound.REMOVED to FeedbackHaptic.REMOVED),
            FeedbackEvent.OVERTIME_SENT to (FeedbackSound.SENT to FeedbackHaptic.SENT),
            FeedbackEvent.OVERTIME_RETURNED to (FeedbackSound.APPROVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.CLAIMS_APPROVED to (FeedbackSound.APPROVED to FeedbackHaptic.SUCCESS),
            FeedbackEvent.CLAIMS_DECLINED to (FeedbackSound.REMOVED to FeedbackHaptic.REMOVED),
            FeedbackEvent.ACTION_REFUSED to (FeedbackSound.ERROR to FeedbackHaptic.ERROR),
            FeedbackEvent.WARNING_SHOWN to (null to FeedbackHaptic.WARN),
        )
        assertEquals(FeedbackEvent.entries.toSet(), expected.keys)
        expected.forEach { (event, pair) -> assertEquals(event.name, pair, event.sound to event.haptic) }
    }

    @Test fun everySoundHasItsFile() {
        assertEquals(FeedbackSound.entries.toSet(), SoundPoolFeedbackOutput.FILES.keys)
    }

    @Test fun bookingResults() {
        val e = FeedbackEvent.BOOKING_EDITED
        assertEquals(e, FeedbackDecision.booking(BookingEditResult.Confirmed, e))
        assertEquals(FeedbackEvent.BOOKING_DELETED, FeedbackDecision.booking(BookingEditResult.DroppedLocal, FeedbackEvent.BOOKING_DELETED))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackDecision.booking(BookingEditResult.PendingSync, e))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackDecision.booking(BookingEditResult.Queued, e))
        assertNull(FeedbackDecision.booking(BookingEditResult.NothingToSave, e))
        assertNull("the account that asked is gone: no sound for the one signed in now", FeedbackDecision.booking(BookingEditResult.AccountChanged, e))
        listOf(
            BookingEditResult.NotAllowed("not yours"),
            BookingEditResult.RulesUnavailable,
            BookingEditResult.Refused("no"),
            BookingEditResult.OnlineOnly("offline"),
            BookingEditResult.Invalid("bad"),
            BookingEditResult.WaitsForUpdate("later"),
        ).forEach { assertEquals(it.toString(), FeedbackEvent.ACTION_REFUSED, FeedbackDecision.booking(it, e)) }
    }

    @Test fun withFeedbackPlaysAndHandsTheResultBack() {
        val played = mutableListOf<FeedbackEvent>()
        val before = Feedback.player
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { played += event }
            override fun playHaptic(haptic: FeedbackHaptic) = Unit
            override fun soundsEnabled() = true
        }
        try {
            assertEquals(BookingEditResult.Confirmed, BookingEditResult.Confirmed.withFeedback(FeedbackEvent.BOOKING_DELETED))
            assertEquals(BookingEditResult.NothingToSave, BookingEditResult.NothingToSave.withFeedback(FeedbackEvent.BOOKING_EDITED))
        } finally {
            Feedback.player = before
        }
        assertEquals(listOf(FeedbackEvent.BOOKING_DELETED), played)
    }

    @Test fun writeResults() {
        val e = FeedbackEvent.TIMESHEET_SIGNED
        assertEquals(e, FeedbackDecision.write(WriteResult.Saved, e))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackDecision.write(WriteResult.PendingSync, e))
        assertNull(FeedbackDecision.write(WriteResult.NothingToWrite, e))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackDecision.write(WriteResult.Refused("no"), e))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackDecision.write(WriteResult.Failed("x"), e))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackDecision.write(WriteResult.RulesUnavailable, e))
        assertEquals(savedHaptic, FeedbackDecision.save(WriteResult.Saved))
        assertEquals(offline, FeedbackDecision.save(WriteResult.PendingSync))
        assertNull(FeedbackDecision.save(WriteResult.NothingToWrite))
        assertEquals(refused, FeedbackDecision.save(WriteResult.NotAllowed))
    }

    @Test fun iosHelpers() {
        assertEquals(FeedbackEvent.ALL_WARNINGS_CLEAR, FeedbackDecision.warningResolved(0))
        assertEquals(FeedbackEvent.WARNING_RESOLVED, FeedbackDecision.warningResolved(2))
        assertEquals(FeedbackEvent.CLAIMS_APPROVED, FeedbackDecision.claimsReviewed(1))
        assertEquals(FeedbackEvent.CLAIMS_DECLINED, FeedbackDecision.claimsReviewed(0))
        assertEquals(FeedbackEvent.USER_INVITED, FeedbackDecision.refusal(null, FeedbackEvent.USER_INVITED))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackDecision.refusal("no", FeedbackEvent.USER_INVITED))
        assertEquals(savedHaptic, FeedbackDecision.save(true))
        assertEquals(refused, FeedbackDecision.save(false))
        assertEquals(offline, FeedbackDecision.save(succeeded = true, pendingSync = true))
        assertEquals(refused, FeedbackDecision.save(succeeded = false, pendingSync = true))
    }

    @Test fun ownSaves() {
        assertEquals(savedHaptic, FeedbackOutcomes.own(OwnSave.Saved))
        assertEquals(offline, FeedbackOutcomes.own(OwnSave.PendingSync))
        assertEquals(offline, FeedbackOutcomes.own(OwnSave.Queued))
        assertNull(FeedbackOutcomes.own(OwnSave.NothingToSave))
        assertEquals(refused, FeedbackOutcomes.own(OwnSave.Failed("x")))
        assertEquals(refused, FeedbackOutcomes.own(OwnSave.Invalid("TOO_LONG")))
        assertEquals(refused, FeedbackOutcomes.own(OwnSave.OnlineOnly("offline")))
        assertEquals(refused, FeedbackOutcomes.own(OwnSave.RulesUnavailable))
        // One Save, several writes: a refusal wins, then "kept for sync", then saved; nothing written plays nothing.
        assertEquals(refused, FeedbackOutcomes.own(listOf(OwnSave.Saved, OwnSave.Failed("x"))))
        assertEquals(offline, FeedbackOutcomes.own(listOf(OwnSave.Saved, OwnSave.Queued)))
        assertEquals(savedHaptic, FeedbackOutcomes.own(listOf(OwnSave.NothingToSave, OwnSave.Saved)))
        assertNull(FeedbackOutcomes.own(listOf(OwnSave.NothingToSave)))
        assertNull(FeedbackOutcomes.own(emptyList()))
    }

    @Test fun toolboxSignatures() {
        assertEquals(savedHaptic, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.Saved))
        assertEquals(offline, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.PendingSync("Signed — will sync when online")))
        assertEquals(refused, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.Offline("offline")))
        assertEquals(refused, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.RulesUnavailable))
        assertEquals(refused, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.Invalid))
        assertEquals(null, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.AlreadySigning))
        assertEquals(refused, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.Failed("x")))
        assertEquals(refused, FeedbackOutcomes.toolboxSign(ToolboxSignOutcome.LateFailed(null)))
    }

    @Test fun toolboxReminders() {
        assertEquals(savedHaptic, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.Sent(2)))
        assertEquals(savedHaptic, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.Sent(2, notTold = 1)))
        assertEquals(refused, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.Sent(2, notTold = 2)))
        assertNull(FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.NobodyPending))
        assertEquals(refused, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.Gone))
        assertEquals(refused, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.Offline("offline")))
        assertEquals(refused, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.RulesUnavailable))
        assertEquals(refused, FeedbackOutcomes.toolboxRemind(ToolboxRemindOutcome.Failed("x")))
    }

    @Test fun issueRemovals() {
        assertEquals(savedHaptic, FeedbackOutcomes.issueRemove(IssueRemoveOutcome.Saved))
        assertNull(FeedbackOutcomes.issueRemove(IssueRemoveOutcome.NothingToRemove))
        assertEquals(refused, FeedbackOutcomes.issueRemove(IssueRemoveOutcome.Refused("SIGNED")))
        assertEquals(refused, FeedbackOutcomes.issueRemove(IssueRemoveOutcome.RulesUnavailable))
        assertEquals(refused, FeedbackOutcomes.issueRemove(IssueRemoveOutcome.Failed("x")))
        for (it in listOf(HsUploadOutcome.Saved, HsUploadOutcome.AlreadySaved)) assertEquals(savedHaptic, FeedbackOutcomes.healthSafetyUpload(it))
        for (it in listOf(HsUploadOutcome.Offline("x"), HsUploadOutcome.PdfNeeded, HsUploadOutcome.UploadFailed, HsUploadOutcome.Failed(null), HsUploadOutcome.Unconfirmed)) {
            assertEquals("$it", refused, FeedbackOutcomes.healthSafetyUpload(it))
        }
    }

    @Test fun otherSaves() {
        assertEquals(savedHaptic, FeedbackOutcomes.password(PasswordChangeResult.Changed))
        assertEquals(refused, FeedbackOutcomes.password(PasswordChangeResult.Offline))
        assertEquals(savedHaptic, FeedbackOutcomes.compliance(ComplianceOutcome.Saved))
        assertEquals(refused, FeedbackOutcomes.compliance(ComplianceOutcome.Failed(null)))
        assertEquals(savedHaptic, FeedbackOutcomes.document(DocumentOutcome.SavedFileKept(null)))
        assertEquals(refused, FeedbackOutcomes.document(DocumentOutcome.DocumentGone("gone")))
        assertEquals(savedHaptic, FeedbackOutcomes.personalAudit(PersonalAuditOutcome.Saved("a1")))
        assertEquals(refused, FeedbackOutcomes.personalAudit(PersonalAuditOutcome.NotSaveable))
        assertEquals(offline, FeedbackOutcomes.siteAudit(SiteAuditSubmit.Kept))
        assertEquals(refused, FeedbackOutcomes.siteAudit(SiteAuditSubmit.NotKept))
        assertEquals(savedHaptic, FeedbackOutcomes.siteAudit(SiteAuditSubmit.Saved))
        assertEquals(savedHaptic, FeedbackOutcomes.siteAudit(SiteAuditSubmit.SavedExcept("lost")))
        assertEquals(refused, FeedbackOutcomes.siteAudit(SiteAuditSubmit.NotSaved(null)))
        assertEquals(savedHaptic, FeedbackOutcomes.fileReport(FileReportOutcome.Sent))
        assertEquals(offline, FeedbackOutcomes.fileReport(FileReportOutcome.PendingSync))
        assertEquals(refused, FeedbackOutcomes.fileReport(FileReportOutcome.NotSent(null)))
        assertNull("nobody can tell yet", FeedbackOutcomes.fileReport(FileReportOutcome.Unknown))
        assertNull(FeedbackOutcomes.overtime(OvertimeWriteResult.Unknown("x"), FeedbackEvent.TIMESHEET_SAVED))
        assertEquals(savedHaptic, FeedbackOutcomes.orgSettings(SettingsSave.Saved))
        assertNull(FeedbackOutcomes.orgSettings(SettingsSave.NothingToSave))
        assertEquals(refused, FeedbackOutcomes.orgSettings(SettingsSave.Invalid("x")))
        assertEquals(savedHaptic, FeedbackOutcomes.catalogue(CatalogueSave.Saved))
        assertEquals(offline, FeedbackOutcomes.catalogue(CatalogueSave.PendingSync))
        assertNull(FeedbackOutcomes.catalogue(CatalogueSave.NothingToSave))
        assertEquals(refused, FeedbackOutcomes.catalogue(CatalogueSave.Invalid("x")))
        assertEquals(savedHaptic, FeedbackOutcomes.accountDeletion(DeletionOutcome.Deleted))
        assertEquals(refused, FeedbackOutcomes.accountDeletion(DeletionOutcome.Refused("no")))
    }

    @Test fun claimsAndOvertime() {
        assertEquals(FeedbackEvent.TIMESHEET_SAVED, FeedbackOutcomes.claimLine(ClaimOutcome.Saved))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.claimLine(ClaimOutcome.Offline("offline")))
        assertEquals("written, but the line was not kept", FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.claimLine(ClaimOutcome.Saved, lost = true))
        assertEquals(FeedbackEvent.TIMESHEET_SAVED, FeedbackOutcomes.entryDeleted(OwnEntryOutcome.Saved(null), lost = false))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.entryDeleted(OwnEntryOutcome.Saved(null), lost = true))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.entryDeleted(OwnEntryOutcome.Unconfirmed, lost = false))
        assertEquals(FeedbackEvent.CLAIMS_APPROVED, FeedbackOutcomes.claimsReview(ClaimOutcome.SavedWithMessage("Approved 1 of 2."), 1))
        assertEquals(FeedbackEvent.CLAIMS_DECLINED, FeedbackOutcomes.claimsReview(ClaimOutcome.SavedWithMessage("Nothing was approved"), 0))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.claimsReview(ClaimOutcome.Failed(null), 3))
        assertEquals(savedHaptic, FeedbackOutcomes.claim(ClaimOutcome.Saved))
        assertEquals(refused, FeedbackOutcomes.claim(ClaimOutcome.RulesUnavailable))
        assertEquals(FeedbackEvent.OVERTIME_SENT, FeedbackOutcomes.overtime(OvertimeWriteResult.Saved(), FeedbackEvent.OVERTIME_SENT))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackOutcomes.overtime(OvertimeWriteResult.PendingSync, FeedbackEvent.OVERTIME_SENT))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.overtime(OvertimeWriteResult.NotAllowed, FeedbackEvent.OVERTIME_RETURNED))
        assertEquals(savedHaptic, FeedbackOutcomes.overtimeSave(OvertimeWriteResult.Saved("x")))
        assertEquals(refused, FeedbackOutcomes.overtimeSave(OvertimeWriteResult.Refused("no")))
    }

    /** iOS `MyTimesheetView.createRevisionAndOpen`: an update that was made, one that was open already, and one that was not made. */
    @Test fun startingAnUpdateToAnExportedTimesheet() {
        assertEquals(savedHaptic, FeedbackOutcomes.ownRevision(OwnRevisionOutcome.Open("sheet_rev1", created = true)))
        assertNull(FeedbackOutcomes.ownRevision(OwnRevisionOutcome.Open("sheet_rev1", created = false)))
        assertNull(FeedbackOutcomes.ownRevision(OwnRevisionOutcome.AlreadyRunning))
        listOf(OwnRevisionOutcome.Offline("offline"), OwnRevisionOutcome.RulesUnavailable, OwnRevisionOutcome.Refused("no"), OwnRevisionOutcome.Failed("x")).forEach {
            assertEquals("$it", refused, FeedbackOutcomes.ownRevision(it))
        }
    }

    /** iOS `playTimesheetFeedback(_:success: .timesheetSigned)` for the person, the sign sheet's own call for the line manager. */
    @Test fun timesheetSigning() {
        assertEquals(FeedbackEvent.TIMESHEET_SIGNED, FeedbackOutcomes.timesheetSign(SignOutcome.Signed))
        assertNull(FeedbackOutcomes.timesheetSign(SignOutcome.AlreadySigning))
        listOf(SignOutcome.Offline("offline"), SignOutcome.RulesUnavailable, SignOutcome.NotLoaded("wait"), SignOutcome.Refused("no"), SignOutcome.Changed("changed"), SignOutcome.NotNow, SignOutcome.Failed("x"), SignOutcome.Unconfirmed).forEach {
            assertEquals("$it", FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.timesheetSign(it))
        }
        val sign = ManagerAction.SignOff("png")
        val decide = ManagerAction.Decide("expenseEntries", "e1", "approve")
        assertEquals(SaveFeedback.Event(FeedbackEvent.TIMESHEET_SIGNED), FeedbackOutcomes.timesheetReview(sign, ManagerSaveOutcome.Saved))
        assertEquals(savedHaptic, FeedbackOutcomes.timesheetReview(decide, ManagerSaveOutcome.Saved))
        assertEquals("it was so already", savedHaptic, FeedbackOutcomes.timesheetReview(decide, ManagerSaveOutcome.AlreadySaved))
        for (result in listOf(ManagerSaveOutcome.Saved, ManagerSaveOutcome.AlreadySaved)) {
            assertEquals("the decision was not kept: never \"saved\"", refused, FeedbackOutcomes.timesheetReview(decide, result, lost = true))
        }
        assertEquals("the signature is there all the same", SaveFeedback.Event(FeedbackEvent.TIMESHEET_SIGNED), FeedbackOutcomes.timesheetReview(sign, ManagerSaveOutcome.Saved, lost = true))
        assertEquals("the sheet changed since", refused, FeedbackOutcomes.timesheetReview(sign, ManagerSaveOutcome.Changed("changed")))
        assertNull(FeedbackOutcomes.timesheetReview(sign, ManagerSaveOutcome.Busy))
        for (result in listOf(ManagerSaveOutcome.Saved, ManagerSaveOutcome.AlreadySaved, ManagerSaveOutcome.Offline("offline"))) {
            assertNull("nobody pressed anything: $result", FeedbackOutcomes.timesheetReview(ManagerAction.RebuildSignedCopy, result))
        }
        assertEquals(refused, FeedbackOutcomes.timesheetReview(sign, ManagerSaveOutcome.DecisionsPending))
        assertEquals(refused, FeedbackOutcomes.timesheetReview(sign, ManagerSaveOutcome.Offline("offline")))
        assertEquals(refused, FeedbackOutcomes.timesheetReview(decide, ManagerSaveOutcome.Unconfirmed))
    }

    /** ✕ on a labour line (iOS `confirmReviewRemoval`): saved once the booking is changed, refused when it was not. */
    @Test fun aBookingRemovedFromATimesheet() {
        assertEquals(savedHaptic, FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.BookingChanged("Booking updated.")))
        for (kept in listOf(ManagerSaveOutcome.Refused("no"), ManagerSaveOutcome.Changed("changed"), ManagerSaveOutcome.NotNow, ManagerSaveOutcome.Failed("x"), ManagerSaveOutcome.Unconfirmed)) {
            assertEquals("$kept", refused, FeedbackOutcomes.reviewBookings(kept))
        }
        assertNull("a second press", FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.Busy))
    }

    /** ⚙ on a labour line (iOS `saveReviewBookingEdit`): hours nobody changed write nothing and play nothing. */
    @Test fun aBookingsHoursChangedOnATimesheet() {
        assertEquals(savedHaptic, FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.BookingChanged("Booking updated.")))
        assertNull(FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.Saved))
        assertEquals(refused, FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.Refused("The booking was deleted.")))
    }

    /** iOS `cancelReviewerChanges`: `Feedback.saved(result.refused.isEmpty)`. */
    @Test fun cancellingTheChangesOnATimesheet() {
        assertEquals(savedHaptic, FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.BookingChanged("Changes cancelled.")))
        assertEquals(refused, FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.BookingChanged("Changes cancelled. One was changed again.", complete = false)))
        assertEquals(refused, FeedbackOutcomes.reviewBookings(ManagerSaveOutcome.Failed("x")))
    }

    /** iOS `createRevisionForPerson`: one that was open already is simply opened. Sent and cancelled play as they went. */
    @Test fun revisions() {
        assertEquals(savedHaptic, FeedbackOutcomes.timesheetRevision(RevisionOutcome.Open("t_rev1")))
        assertNull(FeedbackOutcomes.timesheetRevision(RevisionOutcome.Open("t_rev1", alreadyOpen = true)))
        assertEquals(refused, FeedbackOutcomes.timesheetRevision(RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow)))
        assertNull(FeedbackOutcomes.timesheetRevision(RevisionOutcome.Stopped(ManagerSaveOutcome.Busy)))
        assertEquals("sent", savedHaptic, FeedbackOutcomes.timesheetRevision(RevisionOutcome.Told("Sent.")))
        assertEquals("cancelled", savedHaptic, FeedbackOutcomes.timesheetRevision(RevisionOutcome.Open("t", "Revision cancelled.")))
        assertEquals("the draft stays", refused, FeedbackOutcomes.timesheetRevision(RevisionOutcome.Told("Kept.", kept = true)))
    }

    /** iOS: saved when sheets were stamped and none failed, refused when one failed, nothing when every sheet was skipped. */
    @Test fun timesheetExports() {
        assertEquals(savedHaptic, FeedbackOutcomes.timesheetExport(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true)))
        assertEquals(refused, FeedbackOutcomes.timesheetExport(ExportOutcome.Done("exported 1", listOf("Ann"), 1, allSent = false, stampFailed = true)))
        assertEquals("only the email failed", savedHaptic, FeedbackOutcomes.timesheetExport(ExportOutcome.Done("exported 2, not emailed", emptyList(), 2, allSent = false)))
        assertNull(FeedbackOutcomes.timesheetExport(ExportOutcome.Done("exported 0", listOf("Ann"), 0, allSent = true)))
        assertNull(FeedbackOutcomes.timesheetExport(ExportOutcome.Stopped("why")))
        assertNull(FeedbackOutcomes.timesheetExport(ExportOutcome.AlreadyRunning))
    }

    /** Dismiss plays as an approve (iOS `confirmRemoveWarning`); an expired qualification only saves (iOS `Feedback.saved`). */
    @Test fun warningDismissals() {
        assertEquals(FeedbackEvent.ALL_WARNINGS_CLEAR, FeedbackOutcomes.warningDismissal(ClashApprovalResult.Saved, 0))
        assertEquals(FeedbackEvent.WARNING_RESOLVED, FeedbackOutcomes.warningDismissal(ClashApprovalResult.Saved, 2))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.warningDismissal(ClashApprovalResult.Failed("x", null), 0))
        assertEquals(savedHaptic, FeedbackOutcomes.qualificationDismissal(ClashApprovalResult.Saved))
        assertEquals(refused, FeedbackOutcomes.qualificationDismissal(ClashApprovalResult.OnlineOnly))
    }

    @Test fun clashApprovals() {
        assertEquals(FeedbackEvent.ALL_WARNINGS_CLEAR, FeedbackOutcomes.clashApproval(ClashApprovalResult.Saved, 0))
        assertEquals(FeedbackEvent.WARNING_RESOLVED, FeedbackOutcomes.clashApproval(ClashApprovalResult.Saved, 3))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackOutcomes.clashApproval(ClashApprovalResult.PendingSync, 0))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackOutcomes.clashApproval(ClashApprovalResult.OnlineOnly, 0))
        assertEquals(savedHaptic, FeedbackOutcomes.clashUnapproval(ClashApprovalResult.Saved))
        assertEquals(refused, FeedbackOutcomes.clashUnapproval(ClashApprovalResult.Failed("x", null)))
    }

    /** Book time off (iOS `leaveEvent(pendingSync:success:)`): booked, requested, waiting for the server, or not saved. */
    @Test fun leaveRequestResultsPickTheIPhonesEvents() {
        assertEquals(FeedbackEvent.LEAVE_BOOKED, FeedbackDecision.leave(LeaveRequestResult.Sent(selfBooked = true, pendingSync = false)))
        assertEquals(FeedbackEvent.LEAVE_REQUESTED, FeedbackDecision.leave(LeaveRequestResult.Sent(selfBooked = false, pendingSync = false)))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackDecision.leave(LeaveRequestResult.Sent(selfBooked = false, pendingSync = true)))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackDecision.leave(LeaveRequestResult.Sent(selfBooked = true, pendingSync = true)))
        listOf(
            LeaveRequestResult.Refused("taken"),
            LeaveRequestResult.OnlineOnly("Connect to the internet to change this"),
            LeaveRequestResult.RulesUnavailable,
            LeaveRequestResult.LeaveNotRead,
            LeaveRequestResult.Failed("x"),
            LeaveRequestResult.PartlySent(selfBooked = false, pendingSync = false, savedDayKeys = setOf("2026-12-14"), problem = LeaveRequestResult.Failed("x")),
        ).forEach { assertEquals(it.toString(), FeedbackEvent.ACTION_REFUSED, FeedbackDecision.leave(it)) }
    }

    @Test fun aBookingSavePlaysOneEventFromItsOwnOutcome() {
        // The kinds are the rulebook's `bookingSaveOutcome` (1.125.0, P187); words here are placeholders.
        fun finished(kind: String) = BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, "t", "m", true, true))
        assertEquals(FeedbackEvent.BOOKING_SAVED, FeedbackDecision.bookingSave(finished(BookingSaveOutcomeText.CONFIRMED)))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, FeedbackDecision.bookingSave(finished(BookingSaveOutcomeText.PENDING_SYNC)))
        listOf(
            finished(BookingSaveOutcomeText.SAVED_WITH_PROBLEM), finished(BookingSaveOutcomeText.NOT_SAVED),
            BookingSaveOutcome.RulesUnavailable,
        ).forEach { assertEquals(it.toString(), FeedbackEvent.ACTION_REFUSED, FeedbackDecision.bookingSave(it)) }
        assertNull(FeedbackDecision.bookingSave(finished(BookingSaveOutcomeText.NOTHING_TO_SAVE)))
        assertNull(FeedbackDecision.bookingSave(BookingSaveOutcome.Unworded))
        val stopped = BookingSaveReport(finished(BookingSaveOutcomeText.NOT_SAVED))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackDecision.bookingSave(stopped))
        assertNull("the account that asked is gone", FeedbackDecision.bookingSave(stopped.copy(accountChanged = true)))
        val firm = SubcontractorSaveReport(finished(BookingSaveOutcomeText.NOT_SAVED))
        assertEquals(FeedbackEvent.ACTION_REFUSED, FeedbackDecision.bookingSave(firm))
        assertNull("a sub contractor's booking too", FeedbackDecision.bookingSave(firm.copy(accountChanged = true)))
        assertNull("not known yet: neither saved nor refused", FeedbackDecision.bookingSave(firm.copy(notKnown = "NOT KNOWN")))
        val another = firm.copy(notKnown = "NOT KNOWN", notSaved = listOf(AskedBooking("Acme Roofing", "2026-12-15")))
        assertEquals("another day was refused, and the page says so", FeedbackEvent.ACTION_REFUSED, FeedbackDecision.bookingSave(another))
    }
}
