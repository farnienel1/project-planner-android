package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Add user wizard's wrappers (AddUserRules.kt, parity A57) against the real packed rulebook 1.124.0. Expected
 * values are node's answers for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class AddUserRulesTest {
    private val engine get() = TestEngine.engine

    private val roster = objsOf(
        """[{"id":"m1","firstName":"Ann","surname":"Boss","email":"a@x.com","role":"manager","manager":true,"isActive":true,"passwordSet":true,"organizationId":"o1"},
           {"id":"o9","firstName":"Joe","surname":"Bloggs","email":"j@x.com","role":"operative","operativeMode":true,"isActive":true,"passwordSet":true,"organizationId":"o1"}]""",
    )

    @Test fun anOperativeStartsWithTheRulebooksDefaults() = runTest {
        val defaults = answered(engine.addUserPermissionDefaults("operative"))
        assertEquals(true, defaults["operativeMode"])
        assertEquals(false, defaults["adminAccess"])
        assertEquals(false, defaults["materials"])
    }

    @Test fun theGhostToggleNeedsThePermissionAndTheSwitch() = runTest {
        assertEquals(true, engine.ghostAccountsEnabled(objOf("""{"ghostAccounts":true}"""), "o1"))
        assertEquals(false, engine.ghostAccountsEnabled(null, "o1"))
        assertEquals(false, engine.ghostToggleVisible(canCreateGhost = true, ghostAccountsEnabled = false))
        val rows = answered(engine.ghostAddFormRows(ghost = true, canCreateGhost = true, ghostAccountsEnabled = true))
        assertFalse(rows.first { it.field == "email" }.visible)
        assertTrue(rows.first { it.field == "pay" }.required)
    }

    @Test fun aGhostIsCheckedAndPlannedByTheRulebook() = runTest {
        val draft = objOf("""{"firstName":"G","surname":"H","payBasis":"day","dayRate":200,"lineManagerIds":["m1"]}""")
        assertNull(answered(engine.ghostCreateError(draft, roster)).value)
        assertEquals("First name and surname are required.", answered(engine.ghostCreateError(objOf("""{"firstName":"G"}"""), roster)).value)
        val plan = answered(engine.ghostCreateWrites("o1", "g1", draft, "me", privatePay = true, roster = roster))
        assertEquals("users/g1", plan.user.path)
        assertEquals(JsonPrimitive(true), plan.user.fields["ghost"])
        assertNull(plan.user.fields["dayRate"])
        assertEquals("organizations/o1/payProfiles/g1", plan.payProfile?.path)
    }

    @Test fun theSameNameIsFound() = runTest {
        val people = answered(engine.usersWithSameName(roster, "joe", "bloggs", listOf("j@x.com")))
        assertEquals(listOf("o9"), people.map { it.id })
        assertEquals("No app login", engine.sameNamePersonContactLabel("", ghost = true))
    }

    @Test fun anInvitationIsTheRulebooksAndAnEmailInUseIsBlocked() = runTest {
        val invitation = answered(
            engine.invitationCreateFields(
                objOf("""{"email":"N@x.com ","organizationId":"o1","invitedBy":"me","firstName":"N","surname":"M","employmentType":"self_employed","permissions":{"operativeMode":true},"role":"operative","createdAt":null,"assignedManagerUserIds":["m1"],"hasNoLineManager":false,"payBasis":"day","dayRate":150}"""),
            ),
        )
        assertEquals(JsonPrimitive("n@x.com"), invitation["email"])
        assertEquals(true, engine.invitationIsOperativeOnly(invitation))
        assertEquals(JsonPrimitive("m1"), answered(engine.invitationProfileFields(invitation))["assignedManagerUserId"])
        assertEquals(JsonPrimitive(false), answered(engine.invitePlaceholderUserWriteFields())["passwordSet"])
        val taken = objOf("""{"userId":"o9","email":"j@x.com","passwordSet":true,"isActive":true}""")
        assertEquals("block", answered(engine.resolveInviteEmailClaim("J@x.com", listOf(taken), objOf("""{"exists":false,"pointedUser":null}"""))).action)
        assertEquals("allow", answered(engine.resolveInviteEmailClaim("n@x.com", emptyList(), null)).action)
        // A claim left by an account that is gone: whoever is added takes its place.
        val left = answered(engine.resolveInviteEmailClaim("n@x.com", emptyList(), objOf("""{"exists":true,"pointedUserId":"u9","pointedUser":null}""")))
        assertEquals("allow" to "u9", left.action to left.reuseUserId)
        assertEquals("o1" to "n@x.com", engine.inviteEmailOrgLookup(" o1 ", "N@x.com"))
        assertEquals(false, engine.userCreateRequiresAgeConfirmation("me", "u2"))
    }

    @Test fun payAndLeaveAreTheRulebooks() = runTest {
        assertEquals(
            "Set a day rate or hourly rate — self-employed people are paid from it.",
            answered(engine.payRateRequiredError("self_employed", "day", null)).value,
        )
        assertEquals("by the hour too", answered(engine.payRateRequiredError("self_employed", "day", null)).value, answered(engine.payRateRequiredError("self_employed", "hourly", null)).value)
        assertNull(answered(engine.payRateRequiredError("self_employed", "hourly", 18.5)).value)
        // 1.181.0 (P811): somebody of another company with no rate here is refused only once their pay or type is touched.
        val required = "Set a day rate or hourly rate — self-employed people are paid from it."
        fun opened(home: String?, amount: Double? = null, type: String = "self_employed") = RateVisitor("org1", home?.let(::JsonPrimitive), type, "day", amount)
        suspend fun saved(visitor: RateVisitor, amount: Double? = null, basis: String = "day") = answered(engine.payRateRequiredError("self_employed", basis, amount, visitor)).value
        assertNull("a new name", saved(opened("org2")))
        assertEquals("their type", required, saved(opened("org2", type = "paye")))
        assertEquals("their basis", required, saved(opened("org2"), basis = "hourly"))
        assertEquals("their rate, cleared", required, saved(opened("org2", amount = 150.0)))
        assertNull("their first rate here", saved(opened("org2"), amount = 150.0))
        for (home in listOf("org1", null)) assertEquals("at home: $home", required, saved(opened(home)))
        assertNull(answered(engine.validateLeaveYearMonths(1, 12)).value)
        assertEquals(3, engine.leaveYearEndMonth(4))
        val subject = answered(engine.inviteDraftLineManagerSubject("N@x.com", "operative"))
        assertEquals(JsonPrimitive("invite-draft"), subject["id"])
        val after = answered(engine.lineManagerSelectionAfterLevelChange(listOf("m1"), false, "admin", roster, subject))
        assertEquals(listOf("m1") to false, after)
        assertEquals(true, engine.defaultTimesheetsEnabled(operativeMode = true, employmentType = "paye"))
        assertEquals(JsonObject(mapOf("a" to JsonPrimitive(1))), engine.sharedDocumentPayWrite(objOf("""{"a":1,"dayRate":2,"payBasis":"day"}"""), privatePay = true))
    }

    /** `pickOpenInvitation` (1.178.0, P694): every contract case through the wrapper. */
    @Test fun theInvitationSentAgainIsTheContracts() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("pickOpenInvitation") }
        assertTrue(calls.isNotEmpty())
        for (call in calls) {
            val rows = call.getValue("input").jsonArray.map { it.jsonObject }.map { StoredDocument(it.getValue("id").jsonPrimitive.content, it.getValue("data").jsonObject) }
            val expected = (call.getValue("expected") as? JsonObject)?.let { e ->
                fun field(name: String) = e.getValue(name).jsonPrimitive.content
                OpenInvitation(field("id"), field("role"), field("firstName"))
            }
            assertEquals("${call["name"]}", Answered(expected), engine.pickOpenInvitation(rows))
        }
    }

    @Test fun noInvitationToSendAgainIsSaidInTheRulebooksWords() = runTest {
        assertEquals(
            "No open invitation was found for this email. Delete the pending user and add them again to send a new one.",
            engine.resendNoOpenInvitationMessage(),
        )
    }

    /** 1.194.2: one sentence for an email somebody in the company already has, for Add user and app access alike. */
    @Test fun anEmailAlreadyUsedIsSaidInTheRulebooksWords() = runTest {
        assertEquals("This email has already been used within this organisation.", engine.constantText("EMAIL_ALREADY_USED_MESSAGE"))
    }
}
