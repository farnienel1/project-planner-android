package us.projectplanner.android.ui.people

import us.projectplanner.android.R
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.AppAccessResult
import us.projectplanner.android.data.LateInvites
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UnlinkedRecords
import us.projectplanner.android.data.UserAdder

/**
 * Says over the app what was left of an invitation the server answered only after the wait, in the words of Add user
 * ([AddUserController] once its page has gone) and of "Give app access" ([AccountActionsController]): to whoever sent it, in its
 * company ([LateRefusals.refusedFor], [LateInvitations]). A set-up email that did not go can be sent again from there.
 */
class LateInviteWords(
    private val refusals: LateRefusals,
    private val invitations: LateInvitations,
    private val words: AccountActionWords,
) : LateInvites {
    override fun added(session: Session, person: String, result: AddUserResult) {
        when (result) {
            is AddUserResult.Created -> {
                result.notSaved?.let { refusals.refusedFor(session, LateReason.Own(R.string.add_user_late_not_saved, person, it)) }
                result.notLinked?.let { refusals.refusedFor(session, reason(it.why, person)) }
                result.unsent?.let { invitations.failed(session, person, words.emailNotSent(result.emailProblem.orEmpty()), it) }
            }
            // May well be added: not under "Change not saved".
            is AddUserResult.Failed if result.message == UserAdder.NOT_CONFIRMED_MESSAGE -> invitations.failed(session, person, result.message, null)
            is AddUserResult.Failed -> refusals.refusedFor(session, LateReason.Words(result.message, person))
            else -> refusals.refusedFor(session, LateReason.NoRules(person))
        }
    }

    override fun accessGiven(session: Session, person: String, result: AppAccessResult) {
        val (why, unsent) = when (result) {
            is AppAccessResult.Given -> words.emailNotSent(result.emailProblem ?: return) to result.invite
            is AppAccessResult.Refused -> result.message to null
            else -> words.rules to null
        }
        invitations.failed(session, person, why, unsent)
    }

    /** [UnlinkedRecords.why] is [UserAdder.RULES_MESSAGE] when the rulebook did not give its note. */
    private fun reason(why: String, person: String) = if (why == UserAdder.RULES_MESSAGE) LateReason.NoRules(person) else LateReason.Words(why, person)
}
