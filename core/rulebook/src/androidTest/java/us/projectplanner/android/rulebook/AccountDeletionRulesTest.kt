package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Delete my account's rules (AccountDeletionRules.kt, parity A22) answer from the real packed rulebook: RULEBOOK §11
 * "Delete my account" (`accountDeletionPath`), §20 (`organizationDeleteConfirmationError`, the constants) and §36
 * (`accountDeletionOutcome`, the `ACCOUNT_DELETION_*_MESSAGE` constants).
 */
@RunWith(AndroidJUnit4::class)
class AccountDeletionRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is JsonObject -> v
            else -> JsonPrimitive(v as String?)
        }
    })

    private val viewer = obj("id" to "u1", "email" to "ann@example.com", "organizationId" to "o1", "firstName" to "Ann")
    private val activeOther = obj(
        "id" to "u2", "email" to "bob@example.com", "firstName" to "Bob", "surname" to "Builder",
        "passwordSet" to true, "isActive" to true, "organizationId" to "o1",
    )
    private val pendingOther = obj("id" to "u3", "email" to "cat@example.com", "firstName" to "Cat", "passwordSet" to false, "organizationId" to "o1")
    private val createdByViewer = obj("id" to "o1", "creatorUserId" to "u1")

    @Test fun theCreatorWithAnotherActiveMemberHandsOverFirst() = runTest {
        assertEquals(AccountDeletionPath.HANDOVER_REQUIRED, engine.accountDeletionPath(viewer, listOf(viewer, activeOther), createdByViewer))
    }

    @Test fun theCreatorAloneDeletesTheCompanyWithTheAccount() = runTest {
        assertEquals(AccountDeletionPath.DELETE_WITH_COMPANY, engine.accountDeletionPath(viewer, listOf(viewer), createdByViewer))
        // A pending invite is not an active member.
        assertEquals(AccountDeletionPath.DELETE_WITH_COMPANY, engine.accountDeletionPath(viewer, listOf(viewer, pendingOther), createdByViewer))
    }

    @Test fun aFlaggedSuperAdminOfThisOrganisationCounts() = runTest {
        val flagged = JsonObject(viewer + ("isSuperAdmin" to JsonPrimitive(true)))
        val org = obj("id" to "o1", "creatorUserId" to "someone")
        assertEquals(AccountDeletionPath.HANDOVER_REQUIRED, engine.accountDeletionPath(flagged, listOf(flagged, activeOther), org))
        // The flag counts only for the organisation the users document names (1.65.0).
        val elsewhere = JsonObject(flagged + ("organizationId" to JsonPrimitive("o2")))
        assertEquals(AccountDeletionPath.DELETE, engine.accountDeletionPath(elsewhere, listOf(elsewhere, activeOther), org))
    }

    @Test fun everyoneElseDeletesOnlyTheirAccount() = runTest {
        assertEquals(AccountDeletionPath.DELETE, engine.accountDeletionPath(viewer, listOf(viewer, activeOther), obj("id" to "o1", "creatorUserId" to "u2")))
    }

    @Test fun anOrganisationAlreadyBeingDeletedIsJustTheAccount() = runTest {
        val scheduled = JsonObject(createdByViewer + ("deletion" to obj("status" to "scheduled", "eraseAfter" to 4_102_444_800_000L)))
        assertEquals(AccountDeletionPath.DELETE, engine.accountDeletionPath(viewer, listOf(viewer, activeOther), scheduled))
    }

    @Test fun theCompanyNameAndDeleteAreCheckedByTheRulebook() = runTest {
        assertEquals(Answered<String>(null), engine.organizationDeleteConfirmationError("Acme Build", "  acme build ", "DELETE"))
        assertEquals(Answered("Type the company name exactly as it is shown."), engine.organizationDeleteConfirmationError("Acme Build", "Acme", "DELETE"))
        assertEquals(Answered("Type DELETE to confirm."), engine.organizationDeleteConfirmationError("Acme Build", "Acme Build", "delete"))
    }

    @Test fun theConstantsAreTheRulebooks() = runTest {
        assertEquals("DELETE", engine.organizationDeleteConfirmation())
        assertEquals(
            "You are the super admin. Make another admin the super admin before you delete your account.",
            engine.accountHandoverRequiredMessage(),
        )
        assertEquals(
            "You are the only member of this organisation. Deleting your account also deletes the organisation. Type the company name and DELETE to confirm.",
            engine.accountDeleteWithCompanyMessage(),
        )
    }

    @Test fun deletingTheAccountIsOnlineOnly() = runTest {
        // `account.delete` is not listed in OFFLINE_ACTIONS: an unknown id is online only (proposal P77 lists it).
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("account.delete"))
    }

    // MARK: accountDeletionOutcome (§36, P48)

    private suspend fun outcome(status: Int, body: String?, local: Boolean = true, token: Boolean = true) =
        engine.accountDeletionOutcome(status, body?.let { Json.parseToJsonElement(it) } ?: JsonNull, local, token)

    private val generic = "The account could not be deleted."

    @Test fun okTrueIsDeletedAndAnythingElseIsAnError() = runTest {
        assertEquals(AccountDeletionAnswer.Deleted, outcome(200, """{"ok":true}"""))
        assertEquals(AccountDeletionAnswer.Error(generic, true), outcome(200, """{"ok":false}"""))
        assertEquals(AccountDeletionAnswer.Error(generic, true), outcome(200, null))
    }

    @Test fun theHandoverAnswerKeepsTheServersWordsAndOrganisation() = runTest {
        assertEquals(
            AccountDeletionAnswer.HandoverRequired("Server words.", "o1", "Acme"),
            outcome(409, """{"error":"Server words.","code":"handover_required","orgId":"o1","orgName":"Acme"}"""),
        )
        assertEquals(
            AccountDeletionAnswer.HandoverRequired(
                "You are the super admin. Make another admin the super admin before you delete your account.", null, null,
            ),
            outcome(409, """{"code":"handover_required"}"""),
        )
    }

    @Test fun theCompanyAnswerListsOnlyOrganisationsWithAnId() = runTest {
        assertEquals(
            AccountDeletionAnswer.CompanyNamesRequired(
                "You are the only member of this organisation. Deleting your account also deletes the organisation. Type the company name and DELETE to confirm.",
                listOf(AccountDeletionOrganization("o1", "Acme")),
            ),
            outcome(409, """{"code":"company_delete_required","orgs":[{"orgId":"o1","orgName":"Acme"},{"orgName":"no id"}]}"""),
        )
    }

    @Test fun a401AfterTheLocalPasswordCheckIsTheGenericSentence() = runTest {
        assertEquals(AccountDeletionAnswer.Error(generic, true), outcome(401, """{"error":"Password is incorrect."}"""))
        assertEquals(AccountDeletionAnswer.Error(generic, true), outcome(401, """{"error":"Sign in required"}"""))
        // Without the local check or the token, iOS's own sentences.
        assertEquals(
            AccountDeletionAnswer.Error("That password was not accepted.", true),
            outcome(401, """{"error":"Password is incorrect."}""", local = false),
        )
        assertEquals(
            AccountDeletionAnswer.Error("You need to sign in again.", false),
            outcome(401, """{"error":"Sign in required"}""", local = false, token = false),
        )
    }

    @Test fun otherStatusesUseTheServersSentenceOrTheRulebooks() = runTest {
        assertEquals(AccountDeletionAnswer.Error("The owner account cannot be deleted.", false), outcome(403, """{"error":"The owner account cannot be deleted."}"""))
        assertEquals(AccountDeletionAnswer.Error("Try again later.", false), outcome(429, """{"error":"Too many."}"""))
        assertEquals(AccountDeletionAnswer.Error("The delete could not be completed.", false), outcome(501, null))
        assertEquals(AccountDeletionAnswer.Error(generic, true), outcome(502, null))
        assertEquals(AccountDeletionAnswer.Error("That request was not accepted.", false), outcome(400, "{}"))
        assertEquals(AccountDeletionAnswer.Error("Other.", false), outcome(409, """{"error":"Other.","code":"sole_admin"}"""))
    }

    @Test fun theClientSentencesAreTheRulebooks() = runTest {
        assertEquals(
            AccountDeletionMessages(
                confirm = "Type DELETE and enter your current password.",
                passwordRejected = "That password was not accepted.",
                signInAgain = "You need to sign in again.",
                generic = generic,
                timeout = "The delete timed out. Try again.",
            ),
            engine.accountDeletionMessages(),
        )
    }
}
