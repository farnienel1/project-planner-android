package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Delete my account's rules (AccountDeletionRules.kt, parity A22) answer from the real packed rulebook: RULEBOOK §11
 * "Delete my account" (`accountDeletionPath`) and §20 (`organizationDeleteConfirmationError`, the constants).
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
}
