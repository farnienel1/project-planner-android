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
import us.projectplanner.android.rulebook.SuperAdminQuestion

/*
 * Delete my account's steps with a stand-in engine and backend. The canned answers copy web lib/canonical
 * (`organizationDeletion.ts`, `accountDeletionOutcome.ts`) for the cases used here only; the real rulebook is tested on
 * the emulator (core/rulebook AccountDeletionRulesTest). The HTTP answers copy web `app/api/account/delete/route.ts`;
 * what they mean is the canned `accountDeletionOutcome` answer each test sets.
 */
class AccountDeleterTest {
    private val handover = "You are the super admin. Make another admin the super admin before you delete your account."
    private val withCompany = "You are the only member of this organisation. Deleting your account also deletes the organisation. Type the company name and DELETE to confirm."
    private val confirm = "Type DELETE and enter your current password."
    private val passwordRejected = "That password was not accepted."
    private val signInAgain = "You need to sign in again."
    private val generic = "The account could not be deleted."
    private val timeout = "The delete timed out. Try again."

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    private fun s(text: String) = JsonPrimitive(text)

    /** The canned `accountDeletionOutcome` answer, and the input it was last asked with. */
    private var outcome: JsonElement = obj("kind" to s("deleted"))
    private var outcomeInput: JsonObject? = null

    private fun answers(path: String? = "delete"): Map<String, (JsonArray) -> JsonElement> = buildMap {
        put("ORGANIZATION_DELETE_CONFIRMATION") { _ -> JsonPrimitive("DELETE") }
        put("ACCOUNT_HANDOVER_REQUIRED_MESSAGE") { _ -> JsonPrimitive(handover) }
        put("ACCOUNT_DELETE_WITH_COMPANY_MESSAGE") { _ -> JsonPrimitive(withCompany) }
        put("ACCOUNT_DELETION_CONFIRM_MESSAGE") { _ -> s(confirm) }
        put("ACCOUNT_DELETION_PASSWORD_REJECTED_MESSAGE") { _ -> s(passwordRejected) }
        put("ACCOUNT_DELETION_SIGN_IN_AGAIN_MESSAGE") { _ -> s(signInAgain) }
        put("ACCOUNT_DELETION_GENERIC_MESSAGE") { _ -> s(generic) }
        put("ACCOUNT_DELETION_TIMEOUT_MESSAGE") { _ -> s(timeout) }
        put("accountDeletionOutcome") { a -> outcomeInput = a[0].jsonObject; outcome }
        if (path != null) put("accountDeletionPath") { _ -> JsonPrimitive(path) }
        // "Change Super Admin" (`SuperAdminTransferTest`): everybody but the viewer may take over.
        put("ownCompanyIsAnother") { a -> a[0].jsonObject.let { JsonPrimitive(it["organizationId"] != it["homeOrganizationId"]) } }
        put("canChangeSuperAdmin") { a -> JsonPrimitive(a[2].jsonObject["creatorUserId"] == a[0].jsonObject["id"]) }
        put("superAdminChangeQuestion") { _ -> obj("title" to s("TITLE"), "message" to s("MESSAGE"), "cancel" to s("NO"), "confirm" to s("YES")) }
        put("rosterPeople") { a -> JsonObject(mapOf("people" to a[0], "aliasToCanonicalId" to JsonObject(emptyMap()))) }
        put("superAdminSuccessors") { a -> JsonArray((a[0] as JsonArray).filter { it.jsonObject["id"] != a[1] }) }
        put("superAdminPromotable") { a -> JsonArray((a[0] as JsonArray).filter { it.jsonObject["promotable"] == JsonPrimitive(true) }) }
        put("SUPER_ADMIN_SUCCESSOR_EMPTY") { _ -> s("NOBODY") }
        put("SUPER_ADMIN_CHANGE_SUBTITLE") { _ -> s("SUBTITLE") }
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
        var gone = false
        var probes = 0
        override suspend fun loginIsGone(): Boolean = gone.also { probes++ }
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

    private suspend fun AccountDeleter.startHere(roster: List<JsonObject> = emptyList(), home: String = "o1") = start(
        uid = "u1",
        viewer = JsonObject(mapOf("firstName" to JsonPrimitive("Ann"))),
        viewerDocument = JsonObject(mapOf("organizationId" to JsonPrimitive("o1"), "homeOrganizationId" to JsonPrimitive(home))),
        roster = roster,
        organizationId = "o1",
        organizationName = "Acme Build",
        organization = JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"), "name" to JsonPrimitive("Acme Build"))),
    )

    @Test fun anyoneElseJustDeletesTheirAccount() = runTest {
        assertEquals(DeletionStart.Delete, deleter("delete").startHere())
    }

    @Test fun aSuperAdminWithOthersHandsOverFirst() = runTest {
        assertEquals(DeletionStart.Handover(handover, SuperAdminChange(emptyList(), "NOBODY", "SUBTITLE")), deleter("handover_required").startHere())
    }

    /** Edit user's own list and checks, asked about the same people. */
    @Test fun theHandoverComesWithWhoMayTakeOver() = runTest {
        val ann = obj("id" to s("u1"), "displayName" to s("Ann"), "email" to s("ann@x.test"))
        val bea = obj("id" to s("u2"), "displayName" to s("Bea Boss"), "email" to s("bea@x.test"))
        assertEquals(
            DeletionStart.Handover(handover, SuperAdminChange(listOf(SuperAdminSuccessor("u2", "Bea Boss", "bea@x.test", SuperAdminQuestion("TITLE", "MESSAGE", "NO", "YES"))), "NOBODY", "SUBTITLE")),
            deleter("handover_required").startHere(listOf(ann, bea)),
        )
        // Their own record is another company's, so it is not passed on from this one: the sentence stands alone, as on Edit user.
        assertEquals(DeletionStart.Handover(handover), deleter("handover_required").startHere(listOf(ann, bea), home = "o2"))
    }

    /** Who may take over is not known: neither a list nor an empty one is shown. */
    @Test fun noAnswerForWhoMayTakeOverIsRulesUnavailable() = runTest {
        for (missing in listOf("ownCompanyIsAnother", "canChangeSuperAdmin", "rosterPeople", "superAdminSuccessors", "superAdminPromotable", "SUPER_ADMIN_SUCCESSOR_EMPTY")) {
            assertEquals(missing, DeletionStart.RulesUnavailable, deleter("handover_required", drop = setOf(missing)).startHere())
        }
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
        assertEquals(DeletionOutcome.Refused(confirm), deleter().press(word = "delete"))
        assertEquals(DeletionOutcome.Refused(confirm), deleter().press(password = "   "))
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
        assertEquals(DeletionOutcome.Refused(passwordRejected), deleter().press())
        backend.check = DeletionPasswordCheck.SignInAgain
        assertEquals(DeletionOutcome.Refused(signInAgain), deleter().press())
        backend.check = DeletionPasswordCheck.Unavailable
        assertEquals(DeletionOutcome.Refused(generic), deleter().press())
        backend.check = DeletionPasswordCheck.Accepted("someone-else")
        assertEquals(DeletionOutcome.Refused(generic), deleter().press())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun noTokenIsSignInAgain() = runTest {
        backend.token = null
        assertEquals(DeletionOutcome.Refused(signInAgain), deleter().press())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun theAnswerIsReadByTheRulebookAfterTheLocalPasswordCheck() = runTest {
        backend.answer = DeletionHttpAnswer.Response(409, """{"error":"Server words.","code":"handover_required","orgId":"o1"}""")
        outcome = obj("kind" to s("handoverRequired"), "message" to s("Server words."), "organizationId" to s("o1"), "organizationName" to JsonNull)
        assertEquals(DeletionOutcome.Handover("Server words.", "o1"), deleter().press())
        assertEquals(
            obj(
                "status" to JsonPrimitive(409),
                "body" to Json.parseToJsonElement("""{"error":"Server words.","code":"handover_required","orgId":"o1"}"""),
                "passwordConfirmedLocally" to JsonPrimitive(true),
                "bearerTokenAttached" to JsonPrimitive(true),
            ),
            outcomeInput,
        )
    }

    @Test fun aBodyThatIsNotJsonGoesAsNull() = runTest {
        backend.answer = DeletionHttpAnswer.Response(502, "not json")
        outcome = obj("kind" to s("error"), "message" to s(generic), "ambiguous" to JsonPrimitive(true))
        assertEquals(DeletionOutcome.Refused(generic), deleter().press())
        assertEquals(JsonNull, outcomeInput!!["body"])
    }

    @Test fun theRulebookNamesTheCompaniesToType() = runTest {
        backend.answer = DeletionHttpAnswer.Response(409, """{"code":"company_delete_required"}""")
        outcome = obj(
            "kind" to s("companyNamesRequired"),
            "message" to s(withCompany),
            "organizations" to JsonArray(listOf(obj("organizationId" to s("o1"), "organizationName" to s("Acme")))),
        )
        assertEquals(DeletionOutcome.CompanyNamesNeeded(withCompany, listOf(CompanyToDelete("o1", "Acme"))), deleter().press())
    }

    @Test fun anErrorShowsTheRulebooksSentence() = runTest {
        backend.answer = DeletionHttpAnswer.Response(429, """{"error":"Too many."}""")
        outcome = obj("kind" to s("error"), "message" to s("Try again later."), "ambiguous" to JsonPrimitive(false))
        assertEquals(DeletionOutcome.Refused("Try again later."), deleter().press())
    }

    @Test fun noOutcomeAnswerIsRulesUnavailable() = runTest {
        assertEquals(DeletionOutcome.RulesUnavailable, deleter(drop = setOf("accountDeletionOutcome")).press())
        // An answer of a shape the wrapper does not know is no answer either.
        outcome = obj("kind" to s("somethingNew"))
        assertEquals(DeletionOutcome.RulesUnavailable, deleter().press())
    }

    @Test fun noClientSentencesIsRulesUnavailableAndSendsNothing() = runTest {
        assertEquals(DeletionOutcome.RulesUnavailable, deleter(drop = setOf("ACCOUNT_DELETION_TIMEOUT_MESSAGE")).press())
        assertTrue(backend.checked.isEmpty())
        assertTrue(backend.posted.isEmpty())
    }

    @Test fun noAnswerFromTheServer() = runTest {
        backend.answer = DeletionHttpAnswer.TimedOut
        assertEquals(DeletionOutcome.Refused(timeout), deleter().press())
        backend.answer = DeletionHttpAnswer.Failed
        assertEquals(DeletionOutcome.Refused(generic), deleter().press())
    }

    /** iOS `promoteIfAuthIsGone`: the server deleted the login but its answer was lost or unclear. */
    @Test fun anUnclearAnswerIsDeletedWhenFirebaseNoLongerHasTheLogin() = runTest {
        backend.gone = true
        for (answer in listOf(DeletionHttpAnswer.TimedOut, DeletionHttpAnswer.Failed)) {
            backend.answer = answer
            assertEquals("$answer", DeletionOutcome.Deleted, deleter().press())
        }
        backend.answer = DeletionHttpAnswer.Response(502, "")
        outcome = obj("kind" to s("error"), "message" to s(generic), "ambiguous" to JsonPrimitive(true))
        assertEquals(DeletionOutcome.Deleted, deleter().press())
        // Firebase still has it: the failure stays on the page.
        backend.gone = false
        assertEquals(DeletionOutcome.Refused(generic), deleter().press())
        assertEquals(4, backend.probes)
    }

    /** Which of their companies must be handed over first is told by name. */
    @Test fun theCompanyToHandOverIsNamed() = runTest {
        backend.answer = DeletionHttpAnswer.Response(409, "")
        outcome = obj("kind" to s("handoverRequired"), "message" to s(handover), "organizationId" to s("o2"), "organizationName" to s("Second Co"))
        assertEquals(DeletionOutcome.Handover(handover, "o2", "Second Co"), deleter().press())
    }

    /** A clear refusal is never turned into a deletion, whatever Firebase says; Firebase is not even asked. */
    @Test fun aClearRefusalIsNotProbed() = runTest {
        backend.gone = true
        backend.answer = DeletionHttpAnswer.Response(429, "")
        outcome = obj("kind" to s("error"), "message" to s("Try again later."), "ambiguous" to JsonPrimitive(false))
        assertEquals(DeletionOutcome.Refused("Try again later."), deleter().press())
        outcome = obj("kind" to s("handoverRequired"), "message" to s(handover), "organizationId" to s("o1"), "organizationName" to JsonNull)
        assertEquals(DeletionOutcome.Handover(handover, "o1"), deleter().press())
        assertEquals(0, backend.probes)
    }

    @Test fun theNamesFieldIsLeftOutWithNoCompany() = runTest {
        deleter().press(names = mapOf("o1" to "Acme"))
        assertNull(Json.parseToJsonElement(backend.posted.single().second).jsonObject["companyNames"])
    }
}
