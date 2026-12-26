package us.projectplanner.android.ui.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.MaterialSendResult
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.rulebook.FormerPersonOffer

/** What a job, person or material email result plays, as iOS plays it (known issue #127, part 3). */
class JobAndPeopleFeedbackTest {
    private val saved: SaveFeedback = SaveFeedback.SavedHaptic
    private val offline: SaveFeedback = SaveFeedback.Event(FeedbackEvent.SAVED_OFFLINE)
    private val refused: SaveFeedback = SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED)

    @Test fun aJobSave() {
        assertEquals(saved, FeedbackOutcomes.job(JobSaveOutcome.Saved))
        assertEquals(offline, FeedbackOutcomes.job(JobSaveOutcome.PendingSync("Pending sync")))
        assertNull("nothing changed: nothing plays", FeedbackOutcomes.job(JobSaveOutcome.NothingChanged))
        listOf(
            JobSaveOutcome.Incomplete("Please select a client"), JobSaveOutcome.Offline("x"), JobSaveOutcome.RulesUnavailable,
            JobSaveOutcome.Refused("x"), JobSaveOutcome.Failed("x"),
        ).forEach { assertEquals("$it", refused, FeedbackOutcomes.job(it)) }
    }

    @Test fun aPersonSaveAndDelete() {
        assertEquals(saved, FeedbackOutcomes.person(UserEditSave.Saved()))
        assertEquals(offline, FeedbackOutcomes.person(UserEditSave.PendingSync))
        assertNull(FeedbackOutcomes.person(UserEditSave.NothingToSave))
        listOf(UserEditSave.Offline, UserEditSave.RulesUnavailable, UserEditSave.Refused("x"), UserEditSave.SavedRowNotUpdated(null))
            .forEach { assertEquals("$it", refused, FeedbackOutcomes.person(it)) }
        assertEquals(saved, FeedbackOutcomes.personDelete(UserDeleteResult.Deleted("kept without a record")))
        listOf(UserDeleteResult.Offline, UserDeleteResult.RulesUnavailable, UserDeleteResult.Unknown("x"), UserDeleteResult.Deleted("stopped part-way", complete = false))
            .forEach { assertEquals("$it", refused, FeedbackOutcomes.personDelete(it)) }
    }

    /** An added person whose set-up email failed was still added; "someone has this name" is a question. */
    @Test fun anAddedPerson() {
        val invited: SaveFeedback = SaveFeedback.Event(FeedbackEvent.USER_INVITED)
        assertEquals(invited, FeedbackOutcomes.addUser(AddUserResult.Created(null)))
        assertEquals(invited, FeedbackOutcomes.addUser(AddUserResult.Created("the address was refused")))
        assertNull(FeedbackOutcomes.addUser(AddUserResult.SameName(emptyList())))
        assertNull(FeedbackOutcomes.addUser(AddUserResult.FormerPerson(FormerPersonOffer(emptyList(), "", "", "", ""))))
        assertNull(FeedbackOutcomes.addUser(AddUserResult.Unconfirmed("x") { null }))
        listOf(AddUserResult.Offline, AddUserResult.RulesUnavailable, AddUserResult.Refused("x"), AddUserResult.Failed("x", partly = true))
            .forEach { assertEquals("$it", refused, FeedbackOutcomes.addUser(it)) }
    }

    /** Only an email that was sent counts: one that may have gone ([MaterialSendResult.Unconfirmed]) does not. */
    @Test fun aMaterialEmail() {
        assertEquals(saved, FeedbackOutcomes.materialEmail(MaterialSendResult.Sent(1, 2)))
        listOf(
            MaterialSendResult.Refused("x"), MaterialSendResult.OnlineOnly("x"), MaterialSendResult.EmailRefused("x"),
            MaterialSendResult.Unconfirmed(null), MaterialSendResult.StillSending, MaterialSendResult.NotSignedIn,
        ).forEach { assertEquals("$it", refused, FeedbackOutcomes.materialEmail(it)) }
    }
}
