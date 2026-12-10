package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/*
 * Delete my account's steps with a stand-in engine and backend. The canned answers copy web lib/canonical
 * (`organizationDeletion.ts`) for the cases used here only; the real rulebook is tested on the emulator (core/rulebook
 * AccountDeletionRulesTest). The HTTP answers copy web `app/api/account/delete/route.ts`.
 */
class AccountDeleterTest {
    private val handover = "You are the super admin. Make another admin the super admin before you delete your account."
    private val withCompany = "You are the only member of this organisation. Deleting your account also deletes the organisation. Type the company name and DELETE to confirm."

    private fun answers(path: String? = "delete"): Map<String, (JsonArray) -> JsonElement> = buildMap {
        put("ORGANIZATION_DELETE_CONFIRMATION") { _ -> JsonPrimitive("DELETE") }
        put("ACCOUNT_HANDOVER_REQUIRED_MESSAGE") { _ -> JsonPrimitive(handover) }
        put("ACCOUNT_DELETE_WITH_COMPANY_MESSAGE") { _ -> JsonPrimitive(withCompany) }
        if (path != null) put("accountDeletionPath") { _ -> JsonPrimitive(path) }
        // Web: the name without case or surrounding spaces, then DELETE.
        put("organizationDeleteConfirmationError") { a ->
            val o = a[0].jsonObject
            val name = o["organizationName"]!!.jsonPrimitive.content.trim().lowercase()
            when {
                name.isEmpty() || o["typedName"]!!.jsonPrimitive.content.trim().lowercase() != name ->
                    JsonPrimitive("Type the company name exactly as it is shown.")
                o["typedConfirmation"]!!.jsonPrimitive.content.trim() != "DELETE" -> JsonPrimitive("Type DELETE to confirm.")
                else -> JsonNull
            }
        }
    }

    private class FakeBackend : AccountDeletionBackend {
        var check: DeletionPasswordCheck = DeletionPasswordCheck.Accepted("u1")
        var token: String? = "token-1"
        var answer: DeletionHttpAnswer = DeletionHttpAnswer.Response(200, """{"ok":true}""")
        val checked = mutableListOf<String>()
        val posted = mutableListOf<Pair<String, String>>()
        override suspend fun checkPassword(password: String): DeletionPasswordCheck = check.also { checked += password }
        override suspend fun idToken(): String? = token
        override suspend fun post(token: String, body: String): DeletionHttpAnswer = answer.also { posted += token to body }
    }

    private val backend = FakeBackend()

    private fun deleter(path: String? = "delete", drop: Set<String> = emptySet()) =
        AccountDeleter(CannedEngine(answers(path) - drop), backend)

    private suspend fun AccountDeleter.press(
        word: String = "DELETE",
        password: String = "secret-1",
        companies: List<CompanyToDelete> = emptyList(),
        names: Map<String, String> = emptyMap(),
    ) = delete("u1", word, password, companies, names)

    // MARK: start (iOS loadDeletionPath)

    private suspend fun AccountDeleter.startHere() = start(
        uid = "u1",
        viewer = JsonObject(mapOf("firstName" to JsonPrimitive("Ann"))),
        viewerDocument = JsonObject(mapOf("organizationId" to JsonPrimitive("o1"))),
        roster = emptyList(),
        organizationId = "o1",
        organizationName = "Acme Build",
        organization = JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"), "name" to JsonPrimitive("Acme Build"))),
    )

    @Test fun anyoneElseJustDeletesTheirAccount() = runTest {
        assertEquals(DeletionStart.Delete, deleter("delete").startHere())
    }

    @Test fun aSuperAdminWithOthersHandsOverFirst() = runTest {
        assertEquals(DeletionStart.Handover(handover), deleter("handover_required").startHere())
    }

    @Test fun theOnlyMemberTypesTheCompanyName() = runTest {
        assertEquals(DeletionStart.WithCompany(withCompany, CompanyToDelete("o1", "Acme Build")), deleter("delete_with_company").startHere())
    }

    @Test fun noPathAnswerIsRulesUnavailableNotDelete() = runTest {
        assertEquals(DeletionStart.RulesUnavailable, deleter(path = null).startHere())
        assertEquals(DeletionStart.RulesUnavailable, deleter("handover_required", drop = setOf("ACCOUNT_HANDOVER_REQUIRED_MESSAGE")).startHere())
    }

    @Test fun thePathIsAskedWithTheViewerIdItsOrganisationAndTheStoredCreator() = runTest {
        var seen: JsonArray? = null
        val engine = CannedEngine(answers() + ("accountDeletionPath" to { a: JsonArray -> seen = a; JsonPrimitive("delete") }))
        AccountDeleter(engine, backend).startHere()
        val args = seen!!
        assertEquals("u1", args[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("o1", args[0].jsonObject["organizationId"]!!.jsonPrimitive.content)
        assertEquals(JsonObject(mapOf("id" to JsonPrimitive("o1"), "creatorUserId" to JsonPrimitive("u1"))), args[2])
    }

    // MARK: delete (iOS deleteAccount / AccountDeletionClient.perform)

    @Test fun aDeleteSendsTheRulebookWordThePasswordAndTheToken() = runTest {
        assertEquals(DeletionOutcome.Deleted, deleter().press())
        val (token, body) = backend.posted.single()
        assertEquals("token-1", token)
        assertEquals(
            JsonObject(mapOf("confirmation" to JsonPrimitive("DELETE"), "password" to JsonPrimitive("secret-1"))),
            Json.parseToJsonElement(body),
        )
        assertEquals(listOf("secret-1"), backend.checked)
    }

    @Test fun aWrongWordOrABlankPasswordSendsNothing() = runTest {
        assertEquals(DeletionOutcome.Refused(AccountDeleter.CONFIRMATION_REJECTED), deleter().press(word = "delete"))
        assertEquals(DeletionOutcome.Refused(AccountDeleter.CONFIRMATION_REJECTED), deleter().press(password = "   "))
        assertTrue(backend.checked.isEmpty())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun noRulebookWordIsRulesUnavailable() = runTest {
        assertEquals(DeletionOutcome.RulesUnavailable, deleter(drop = setOf("ORGANIZATION_DELETE_CONFIRMATION")).press())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun aCompanyNameIsCheckedByTheRulebookFirstAndSentById() = runTest {
        val acme = CompanyToDelete("o1", "Acme Build")
        assertEquals(
            DeletionOutcome.Refused("Type the company name exactly as it is shown."),
            deleter().press(companies = listOf(acme), names = mapOf("o1" to "Acme")),
        )
        assertTrue(backend.checked.isEmpty())
        assertEquals(DeletionOutcome.Deleted, deleter().press(companies = listOf(acme), names = mapOf("o1" to " acme build ", "o9" to "x")))
        val body = Json.parseToJsonElement(backend.posted.single().second).jsonObject
        assertEquals(JsonObject(mapOf("o1" to JsonPrimitive(" acme build "))), body["companyNames"])
    }

    @Test fun noCompanyCheckAnswerIsRulesUnavailable() = runTest {
        val out = deleter(drop = setOf("organizationDeleteConfirmationError"))
            .press(companies = listOf(CompanyToDelete("o1", "Acme Build")), names = mapOf("o1" to "Acme Build"))
        assertEquals(DeletionOutcome.RulesUnavailable, out)
    }

    @Test fun firebasesPasswordAnswersStayOnThePage() = runTest {
        backend.check = DeletionPasswordCheck.WrongPassword
        assertEquals(DeletionOutcome.Refused(AccountDeleter.PASSWORD_NOT_ACCEPTED), deleter().press())
        backend.check = DeletionPasswordCheck.SignInAgain
        assertEquals(DeletionOutcome.Refused(AccountDeleter.SIGN_IN_AGAIN), deleter().press())
        backend.check = DeletionPasswordCheck.Unavailable
        assertEquals(DeletionOutcome.Refused(AccountDeleter.GENERIC_FAILURE), deleter().press())
        backend.check = DeletionPasswordCheck.Accepted("someone-else")
        assertEquals(DeletionOutcome.Refused(AccountDeleter.GENERIC_FAILURE), deleter().press())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun noTokenIsSignInAgain() = runTest {
        backend.token = null
        assertEquals(DeletionOutcome.Refused(AccountDeleter.SIGN_IN_AGAIN), deleter().press())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun theServersHandoverAnswerHidesDelete() = runTest {
        backend.answer = DeletionHttpAnswer.Response(409, """{"error":"Server words.","code":"handover_required","orgId":"o1","orgName":"Acme"}""")
        assertEquals(DeletionOutcome.Handover("Server words."), deleter().press())
        backend.answer = DeletionHttpAnswer.Response(409, """{"code":"handover_required"}""")
        assertEquals(DeletionOutcome.Handover(handover), deleter().press())
    }

    @Test fun theServerNamesTheCompaniesToType() = runTest {
        backend.answer = DeletionHttpAnswer.Response(
            409,
            """{"error":"$withCompany","code":"company_delete_required","orgs":[{"orgId":"o1","orgName":"Acme"},{"orgName":"no id"}]}""",
        )
        assertEquals(DeletionOutcome.CompanyNamesNeeded(withCompany, listOf(CompanyToDelete("o1", "Acme"))), deleter().press())
    }

    @Test fun anyOtherAnswerShowsTheServersOwnSentence() = runTest {
        backend.answer = DeletionHttpAnswer.Response(403, """{"error":"The owner account cannot be deleted."}""")
        assertEquals(DeletionOutcome.Refused("The owner account cannot be deleted."), deleter().press())
        backend.answer = DeletionHttpAnswer.Response(200, """{"ok":false}""")
        assertEquals(DeletionOutcome.Refused(AccountDeleter.GENERIC_FAILURE), deleter().press())
        backend.answer = DeletionHttpAnswer.Response(502, "not json")
        assertEquals(DeletionOutcome.Refused(AccountDeleter.GENERIC_FAILURE), deleter().press())
        backend.answer = DeletionHttpAnswer.Response(409, """{"error":"Other.","code":"sole_admin"}""")
        assertEquals(DeletionOutcome.Refused("Other."), deleter().press())
    }

    @Test fun noAnswerFromTheServer() = runTest {
        backend.answer = DeletionHttpAnswer.TimedOut
        assertEquals(DeletionOutcome.Refused(AccountDeleter.TIMED_OUT), deleter().press())
        backend.answer = DeletionHttpAnswer.Failed
        assertEquals(DeletionOutcome.Refused(AccountDeleter.GENERIC_FAILURE), deleter().press())
    }

    @Test fun theNamesFieldIsLeftOutWithNoCompany() = runTest {
        deleter().press(names = mapOf("o1" to "Acme"))
        assertNull(Json.parseToJsonElement(backend.posted.single().second).jsonObject["companyNames"])
    }
}
