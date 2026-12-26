package us.projectplanner.android.ui.feedback

import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.MaterialSendResult
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserEditSave

/*
 * The job, people and material email results read as iOS reads its own, by the rules in [FeedbackOutcomes]. In their own
 * file so a new result type does not touch the shared table.
 */

private val saved: SaveFeedback = SaveFeedback.SavedHaptic
private val offline: SaveFeedback = SaveFeedback.Event(FeedbackEvent.SAVED_OFFLINE)
private val refused: SaveFeedback = SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED)

/** Create project, Create small works and Edit job (iOS `Feedback.saved(true / false)`, `saved(refusal: errorMessage)`). */
fun FeedbackOutcomes.job(result: JobSaveOutcome): SaveFeedback? = when (result) {
    JobSaveOutcome.Saved -> saved
    JobSaveOutcome.NothingChanged -> null
    is JobSaveOutcome.PendingSync -> offline
    else -> refused
}

/** Edit user's Save, Deactivate / Reactivate and Change user type (iOS `EditUserView`, `Feedback.saved(ok)`). */
fun FeedbackOutcomes.person(result: UserEditSave): SaveFeedback? = when (result) {
    is UserEditSave.Saved -> saved
    UserEditSave.NothingToSave -> null
    UserEditSave.PendingSync -> offline
    // Part of the save did not go through and the page stays open to retry it (iOS: every step must succeed).
    else -> refused
}

/** Delete user, from Edit user or Manage users (iOS `Feedback.saved(true / false)`: false too when it stopped part-way). */
fun FeedbackOutcomes.personDelete(result: UserDeleteResult): SaveFeedback = when (result) {
    is UserDeleteResult.Deleted -> if (result.complete) saved else refused
    else -> refused
}

/**
 * Add user: added (also when only the set-up email failed) → `USER_INVITED`, as iOS `AddUserView` (guide §4, owner
 * decision 10). "Someone has this name" and "a former person had this email" are questions, not outcomes: nothing.
 * Nor for a ghost that may or may not have been added.
 */
fun FeedbackOutcomes.addUser(result: AddUserResult): SaveFeedback? = when (result) {
    is AddUserResult.Created -> SaveFeedback.Event(FeedbackEvent.USER_INVITED)
    is AddUserResult.SameName, is AddUserResult.FormerPerson, is AddUserResult.Unconfirmed -> null
    else -> refused
}

/** A quote or order email (iOS `MaterialsSendListSheet`: `Feedback.saved(true, pendingSync:)` / `saved(false)`). */
fun FeedbackOutcomes.materialEmail(result: MaterialSendResult): SaveFeedback = when (result) {
    is MaterialSendResult.Sent -> saved
    else -> refused
}
