package us.projectplanner.android.ui.feedback

import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.LeaveRequestResult
import us.projectplanner.android.data.SubcontractorSaveReport
import us.projectplanner.android.data.write.WriteResult

/*
 * Feedback sounds and haptics: the Android twin of iOS `Core/Feedback/FeedbackCenter.swift` and the shared guide
 * (web and iOS `docs/design/feedback/feedback-sounds-haptics-guide.md`, v1.3). Not a business rule and not in the
 * rulebook (RULEBOOK §15 "Platform-specific (not synced)"): a short sound and a haptic played AFTER an action this
 * person took on this phone has been saved, kept for sync, or refused. It never changes what the action does, and it
 * never decides whether an action succeeded: every choice below reads a result the app already has.
 */

/** The seven sounds shared with web and iOS (guide §2): `res/raw/pp_<name>.wav`, byte-identical to web's masters. */
enum class FeedbackSound {
    SUCCESS,
    SENT,
    APPROVED,
    RESOLVED,
    REMOVED,
    ERROR,
    QUEUED,
}

/** The outcome haptics (guide §3; iOS `FeedbackHaptic`). Android's closest system haptic is in `ViewHapticOutput`. */
enum class FeedbackHaptic {
    SUCCESS,
    SENT,
    REMOVED,
    ERROR,
    WARN,
}

/**
 * Guide §4: one named event per kind of outcome (iOS `FeedbackEvent`). The event alone decides the sound and the haptic;
 * screens never pick them. Events with no Android feature yet are kept so the table matches iOS line for line.
 */
enum class FeedbackEvent(val sound: FeedbackSound?, val haptic: FeedbackHaptic) {
    BOOKING_SAVED(FeedbackSound.SUCCESS, FeedbackHaptic.SUCCESS),
    BOOKING_EDITED(FeedbackSound.SUCCESS, FeedbackHaptic.SUCCESS),
    BOOKING_REQUESTED(FeedbackSound.SENT, FeedbackHaptic.SENT),
    BOOKING_APPROVED(FeedbackSound.APPROVED, FeedbackHaptic.SUCCESS),
    BOOKING_DECLINED(FeedbackSound.REMOVED, FeedbackHaptic.REMOVED),
    BOOKING_DELETED(FeedbackSound.REMOVED, FeedbackHaptic.REMOVED),
    LEAVE_REQUESTED(FeedbackSound.SENT, FeedbackHaptic.SENT),
    LEAVE_BOOKED(FeedbackSound.SUCCESS, FeedbackHaptic.SUCCESS),
    LEAVE_APPROVED(FeedbackSound.APPROVED, FeedbackHaptic.SUCCESS),
    LEAVE_DECLINED(FeedbackSound.REMOVED, FeedbackHaptic.REMOVED),
    WARNING_RESOLVED(FeedbackSound.RESOLVED, FeedbackHaptic.SUCCESS),
    ALL_WARNINGS_CLEAR(FeedbackSound.APPROVED, FeedbackHaptic.SUCCESS),
    TIMESHEET_SIGNED(FeedbackSound.APPROVED, FeedbackHaptic.SUCCESS),
    TIMESHEET_SAVED(FeedbackSound.SUCCESS, FeedbackHaptic.SUCCESS),
    USER_INVITED(FeedbackSound.SENT, FeedbackHaptic.SENT),
    SAVED_OFFLINE(FeedbackSound.QUEUED, FeedbackHaptic.SENT),
    LEAVE_EDITED(FeedbackSound.SUCCESS, FeedbackHaptic.SUCCESS),
    LEAVE_REMOVED(FeedbackSound.REMOVED, FeedbackHaptic.REMOVED),
    OVERTIME_SENT(FeedbackSound.SENT, FeedbackHaptic.SENT),
    OVERTIME_RETURNED(FeedbackSound.APPROVED, FeedbackHaptic.SUCCESS),
    CLAIMS_APPROVED(FeedbackSound.APPROVED, FeedbackHaptic.SUCCESS),
    CLAIMS_DECLINED(FeedbackSound.REMOVED, FeedbackHaptic.REMOVED),
    ACTION_REFUSED(FeedbackSound.ERROR, FeedbackHaptic.ERROR),
    WARNING_SHOWN(null, FeedbackHaptic.WARN),
}

/**
 * iOS `SaveFeedback` (owner decision 7 Dec, "It should be on anything you save"): a save with no named §4 event plays
 * the success haptic and no sound when it went through, or a named event (`ACTION_REFUSED`, `SAVED_OFFLINE`).
 */
sealed interface SaveFeedback {
    data object SavedHaptic : SaveFeedback
    data class Event(val event: FeedbackEvent) : SaveFeedback
}

/**
 * Which event an outcome the app has ALREADY decided plays (iOS `FeedbackDecision`). Pure and JVM-tested. Each function
 * reads an existing result (saved / Pending sync / refused); none decides anything about the data.
 */
object FeedbackDecision {
    /**
     * A booking edit or delete ([BookingEditResult], iOS `event(for: BookingSaveResult, success:)`): done → [success];
     * Pending sync or queued → `SAVED_OFFLINE`; nothing changed, or the account that asked is gone → nothing; anything else
     * that did not happen → `ACTION_REFUSED`.
     * A booking created offline and deleted before it was sent ([BookingEditResult.DroppedLocal]) is a delete that went
     * ahead, so it plays [success].
     */
    fun booking(result: BookingEditResult, success: FeedbackEvent): FeedbackEvent? = when (result) {
        BookingEditResult.Confirmed, BookingEditResult.DroppedLocal -> success
        BookingEditResult.PendingSync, BookingEditResult.Queued -> FeedbackEvent.SAVED_OFFLINE
        BookingEditResult.NothingToSave, BookingEditResult.AccountChanged -> null
        else -> FeedbackEvent.ACTION_REFUSED
    }

    /**
     * One [WriteResult] with a named event (iOS `event(refusal:success:)` plus the queued case of `event(for:)`): saved →
     * [success]; Pending sync → `SAVED_OFFLINE`; nothing written → nothing; refused, failed or no rules → `ACTION_REFUSED`.
     */
    fun write(result: WriteResult, success: FeedbackEvent): FeedbackEvent? = when (result) {
        WriteResult.Saved -> success
        WriteResult.PendingSync -> FeedbackEvent.SAVED_OFFLINE
        WriteResult.NothingToWrite -> null
        is WriteResult.Refused, is WriteResult.Failed, WriteResult.RulesUnavailable, WriteResult.NotAllowed ->
            FeedbackEvent.ACTION_REFUSED
    }

    /**
     * A booking save ([BookingSaveOutcome], iOS `Feedback.play(outcome, success: .bookingSaved)`), by the kind the
     * rulebook's `bookingSaveOutcome` gave: confirmed → [success]; Pending sync → `SAVED_OFFLINE`; some or all not
     * saved (online only included) or no rules → `ACTION_REFUSED`; nothing to save, not ready (the sheet is still asking) or no
     * words for the outcome → nothing.
     */
    fun bookingSave(outcome: BookingSaveOutcome, success: FeedbackEvent = FeedbackEvent.BOOKING_SAVED): FeedbackEvent? = when (outcome) {
        is BookingSaveOutcome.Finished -> when (outcome.text.kind) {
            BookingSaveOutcomeText.CONFIRMED -> success
            BookingSaveOutcomeText.PENDING_SYNC -> FeedbackEvent.SAVED_OFFLINE
            BookingSaveOutcomeText.SAVED_WITH_PROBLEM, BookingSaveOutcomeText.NOT_SAVED -> FeedbackEvent.ACTION_REFUSED
            else -> null
        }
        BookingSaveOutcome.RulesUnavailable -> FeedbackEvent.ACTION_REFUSED
        is BookingSaveOutcome.NotReady, BookingSaveOutcome.Unworded -> null
    }

    /** The same for a whole save: nothing once the account that asked for it is gone. */
    fun bookingSave(report: BookingSaveReport): FeedbackEvent? = if (report.accountChanged) null else bookingSave(report.outcome)

    /** Nothing either while the server has not said whether it was saved, unless it refused another day: the page says that. */
    fun bookingSave(report: SubcontractorSaveReport): FeedbackEvent? =
        if (report.accountChanged || (report.notKnown != null && report.notSaved.isEmpty())) null else bookingSave(report.outcome)

    /** iOS `warningResolved(remainingActiveCount:)`: the person's own list now empty → `ALL_WARNINGS_CLEAR`. */
    fun warningResolved(remainingActiveCount: Int): FeedbackEvent =
        if (remainingActiveCount == 0) FeedbackEvent.ALL_WARNINGS_CLEAR else FeedbackEvent.WARNING_RESOLVED

    /**
     * Book time off (iOS `leaveEvent(pendingSync:success:)` after `submitHoliday`): saved approved → `LEAVE_BOOKED`, a
     * request → `LEAVE_REQUESTED`; any part waiting for the server (Pending sync or queued) → `SAVED_OFFLINE`; anything
     * that was not saved → `ACTION_REFUSED`.
     */
    fun leave(result: LeaveRequestResult): FeedbackEvent = when (result) {
        is LeaveRequestResult.Sent -> when {
            result.pendingSync -> FeedbackEvent.SAVED_OFFLINE
            result.selfBooked -> FeedbackEvent.LEAVE_BOOKED
            else -> FeedbackEvent.LEAVE_REQUESTED
        }
        else -> FeedbackEvent.ACTION_REFUSED
    }

    /** iOS `event(refusal:success:)`: no refusal text → [success], else `ACTION_REFUSED`. */
    fun refusal(refusal: String?, success: FeedbackEvent): FeedbackEvent =
        if (refusal == null) success else FeedbackEvent.ACTION_REFUSED

    /** iOS `claimsReviewed(approvedCount:)`: at least one item approved → `CLAIMS_APPROVED`, else `CLAIMS_DECLINED`. */
    fun claimsReviewed(approvedCount: Int): FeedbackEvent =
        if (approvedCount > 0) FeedbackEvent.CLAIMS_APPROVED else FeedbackEvent.CLAIMS_DECLINED

    /** iOS `save(succeeded:)`: saved → the success haptic; failed or refused → `ACTION_REFUSED`. */
    fun save(succeeded: Boolean): SaveFeedback =
        if (succeeded) SaveFeedback.SavedHaptic else SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED)

    /** iOS `save(succeeded:pendingSync:)`: kept on this phone for sync → `SAVED_OFFLINE`; a refusal still wins. */
    fun save(succeeded: Boolean, pendingSync: Boolean): SaveFeedback =
        if (succeeded && pendingSync) SaveFeedback.Event(FeedbackEvent.SAVED_OFFLINE) else save(succeeded)

    /**
     * Any other save's [WriteResult] (owner decision 7 Dec): saved → the success haptic; Pending sync → `SAVED_OFFLINE`;
     * nothing written → nothing (iOS plays nothing for "Nothing to save"); anything else → `ACTION_REFUSED`.
     */
    fun save(result: WriteResult): SaveFeedback? = when (result) {
        WriteResult.Saved -> save(succeeded = true)
        WriteResult.PendingSync -> save(succeeded = true, pendingSync = true)
        WriteResult.NothingToWrite -> null
        else -> save(succeeded = false)
    }
}

/**
 * Plays a booking edit's or delete's feedback once its result is known (iOS `Feedback.play(result, success:)`) and gives
 * the result back unchanged, so a call wraps the editor's answer without touching what the screen does with it.
 */
fun BookingEditResult.withFeedback(success: FeedbackEvent): BookingEditResult =
    also { Feedback.play(FeedbackDecision.booking(it, success)) }
