package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.hasAnnualLeaveAllowance
import us.projectplanner.android.rulebook.memberDetailsFromInvitation
import us.projectplanner.android.rulebook.memberDetailsFromInvitationMessage
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.text

/** [details], by the names `users/{uid}` has for them, and what the page says of them (`MEMBER_DETAILS_FROM_INVITATION_MESSAGE`). */
data class InvitationFill(val details: JsonObject, val message: String)

/** Edit user's view of [InvitationDetails], so its controller is tested with a fake. */
interface InvitationFilling {
    suspend fun read(session: Session, loaded: EditUserState.Ready): InvitationFill?
    suspend fun filledIn(session: Session, loaded: EditUserState.Ready, fill: InvitationFill): EditUserState.Ready?
}

/**
 * What an admin typed on Add user about somebody who already had an account in another company (RULEBOOK §11, 1.195.0
 * `memberDetailsFromInvitation`; web `invitationDetailsHere.ts`). The person may not write it on this company's record when they
 * accept, so it stays on the invitation, which their membership here names. Edit user opens with it filled in, and the admin's
 * own Save puts it on the record ([UserEdit.fromInvitation]); nothing is written by itself.
 */
class InvitationDetails(private val engine: RulebookEngine, private val reads: UserDeleteReads) : InvitationFilling {
    /**
     * The details to fill in, for somebody who may save them; null when there are none. Read from the server; whatever could not
     * be read, or has no rulebook answer, fills nothing in. Nobody of this company's own is looked up.
     */
    override suspend fun read(session: Session, loaded: EditUserState.Ready): InvitationFill? {
        val org = session.organizationId
        if (!loaded.canEdit || !loaded.sections.adminMembershipWrite || engine.detailsKeptHere(org, homeOrganizationOf(loaded.stored)) != true) return null
        val id = loaded.stored.text("id").orEmpty()
        val here = readMemberDetails(engine, reads, org, id)?.takeIf { it.read == MemberDetailsRead.Loaded } ?: return null
        val invitationId = document("users/$id/orgMemberships/$org")?.text("invitationId").orEmpty()
        if (invitationId.isEmpty() || '/' in invitationId) return null
        val typed = engine.memberDetailsFromInvitation(org, document("invitations/$invitationId"), here.record) ?: return null
        // Those of the record are there already.
        val missing = typed.filter { (field, value) -> here.record?.get(field) != value }
        return if (missing.isEmpty()) null else InvitationFill(JsonObject(missing), engine.memberDetailsFromInvitationMessage() ?: return null)
    }

    /** [loaded] as the page shows it with [fill] in its boxes, read as any account is (`parseUserDocument`). Null: no answer. */
    override suspend fun filledIn(session: Session, loaded: EditUserState.Ready, fill: InvitationFill): EditUserState.Ready? {
        suspend fun parsed(stored: JsonObject) = engine.parseUserDocument(loaded.stored.text("id").orEmpty(), stored, loaded.leaveDefaults, session.timeZone)
        // What the details change of the account as it is, and of one that says nothing of them: the page may start from either.
        val without = listOf(parsed(loaded.stored) ?: return null, parsed(JsonObject(loaded.stored - fill.details.keys)) ?: return null)
        val after = parsed(JsonObject(loaded.stored + fill.details)) ?: return null
        val person = JsonObject(loaded.person + after.filter { (key, value) -> without.any { it[key] != value } })
        // The page has the carry-over of somebody who has none set from this company, not from the person.
        val entitlement = loaded.entitlement?.let { had ->
            (LeaveEntitlement.of(person) ?: return null).let { if (CARRIES_OVER in fill.details) it else it.copy(carriesOver = had.carriesOver) }
        }
        return loaded.copy(
            person = person,
            tradePreset = person.text("tradeTypePreset").orEmpty(),
            tradeCustom = person.text("tradeTypeCustom").orEmpty(),
            allowance = loaded.allowance.copy(on = engine.hasAnnualLeaveAllowance(person.flag("annualLeaveEnabled")) ?: return null),
            entitlement = entitlement,
            fromInvitation = fill,
        )
    }

    private suspend fun document(path: String): JsonObject? = (reads.document(path) as? ServerRead.Found)?.value

    private companion object {
        const val CARRIES_OVER = "annualLeaveCarriesOver"
    }
}
