package us.projectplanner.android.ui.people

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.AppAccessResult
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UnlinkedRecords
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.rulebook.FormerPersonOffer

/** What is said over the app of an invitation the server answered late: Add user's own words, only to whoever sent it. */
class LateInviteWordsTest {
    private val ada = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val unsent = UnsentInvite("org1", "nia@x.test", "i1", "a1")
    private var signedIn = "a1"
    private val refusals = LateRefusals(signedInUid = { signedIn })
    private val invitations = LateInvitations()
    private val late = LateInviteWords(refusals, invitations, AccountActionsControllerTest.Words)

    private suspend fun emails(session: Session = ada) = invitations.first(session).first()?.let { Triple(it.person, it.message, it.unsent) }

    @Test
    fun eachThingLeftUndoneIsSaidOnce() = runTest {
        late.added(ada, "Nia New", AddUserResult.Created(null))
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        assertNull(emails())

        fun unlinked(why: String) = UnlinkedRecords("p1", FormerPersonOffer(emptyList(), "", "", "", ""), why)
        late.added(ada, "Nia New", AddUserResult.Created("500", "PAY NOTE", unsent, unlinked("NOTE")))
        late.added(ada, "Nia New", AddUserResult.Created(null, notLinked = unlinked(UserAdder.RULES_MESSAGE)))
        late.added(ada, "Moe New", AddUserResult.Failed("NOT ALLOWED"))
        assertEquals(
            listOf(
                LateReason.Own(R.string.add_user_late_not_saved, "Nia New", "PAY NOTE"), LateReason.Words("NOTE", "Nia New"),
                LateReason.NoRules("Nia New"), LateReason.Words("NOT ALLOWED", "Moe New"),
            ),
            refusals.pending.value,
        )
        assertEquals("with the invitation, to send its email again", Triple("Nia New", "email not sent: 500", unsent), emails())
    }

    /** The alert's title is "Invitation" and the person: "Change not saved" would say more than is known. */
    @Test
    fun whatIsNotKnownIsNotSaidAsNotSaved() = runTest {
        late.added(ada, "Nia New", AddUserResult.Failed(UserAdder.NOT_CONFIRMED_MESSAGE))
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        assertEquals(Triple("Nia New", UserAdder.NOT_CONFIRMED_MESSAGE, null), emails())
    }

    @Test
    fun nobodyElseIsTold() = runTest {
        signedIn = "b1"
        late.added(ada, "Nia New", AddUserResult.Created("sign in again", "PAY NOTE", unsent))
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        assertNull(emails(ada.copy(uid = "b1")))
        assertEquals("kept for whoever sent it", Triple("Nia New", "email not sent: sign in again", unsent), emails())
    }

    @Test
    fun appAccessIsSaidInEditUsersWords() = runTest {
        late.accessGiven(ada, "Gus Ghost", AppAccessResult.Given("gus@x.test", null, unsent))
        assertNull(emails())
        val said = listOf(
            AppAccessResult.Given("gus@x.test", "500", unsent) to Triple("Gus Ghost", "email not sent: 500", unsent),
            AppAccessResult.Refused("NOT ALLOWED") to Triple("Gus Ghost", "NOT ALLOWED", null),
            AppAccessResult.RulesUnavailable to Triple("Gus Ghost", "RULES", null),
        )
        for ((result, words) in said) {
            late.accessGiven(ada, "Gus Ghost", result)
            assertEquals(words, emails())
            invitations.told(invitations.first(ada).first()!!.id)
        }
    }
}
