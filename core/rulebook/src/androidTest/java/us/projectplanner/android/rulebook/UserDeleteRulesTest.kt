package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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
 * Delete user wrappers (UserDeleteRules.kt, parity A55, A56; RULEBOOK §11) against the real packed rulebook 1.133.0.
 * Expected values are node's answers for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class UserDeleteRulesTest {
    private val engine get() = TestEngine.engine

    private val admin = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
    private val operativeRole = objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true}""")

    private fun person(id: String, email: String, role: JsonObject, home: String? = null) =
        userDeletePerson(objOf("""{"id":"$id","email":"$email"}"""), role, home?.let(::JsonPrimitive))

    @Test fun whoMayDeleteIsTheRulebooks() = runTest {
        val a = person("a1", "a@x.test", admin)
        assertEquals(Answered<String>(null), engine.userDeleteRefusal(a, person("o1", "o1@x.test", operativeRole), emptyList(), "a1", false, "org1"))
        assertEquals(Answered("self"), engine.userDeleteRefusal(a, a, emptyList(), "zz", false, "org1"))
        assertEquals(Answered("creator"), engine.userDeleteRefusal(a, person("c1", "c@x.test", operativeRole), emptyList(), "c1", false, "org1"))
        assertEquals("You cannot delete your own account here.", engine.userDeleteRefusalText("self", "Ada"))
        // 1.179.0 (P796): the account names another company; the open one, as before.
        suspend fun olly(home: String) = engine.userDeleteRefusal(a, person("o1", "o1@x.test", operativeRole, home), emptyList(), "a1", false, "org1")
        assertEquals(Answered("other_company"), olly("organizations/org2"))
        assertEquals(Answered<String>(null), olly("org1"))
    }

    /** `userDeleteRefusal` and `userDeleteRefusalText` (1.179.0, P796): the contract's samples through the wrappers. */
    @Test fun somebodyOfAnotherCompanyIsDeletedThereOnly() = runTest {
        for (call in contract("userDeleteRefusal")) {
            val (actor, target, options) = call.getValue("args").jsonArray.map { it.jsonObject }
            val answer = engine.userDeleteRefusal(
                actor, userDeletePerson(target, target.getValue("role").jsonObject, target["homeOrganizationId"]), emptyList(), options.text("creatorUserId"),
                actorManagesOperatives = options["actorManagesOperatives"] == JsonPrimitive(true), organizationId = options.text("organizationId").orEmpty(),
            )
            assertEquals("${call["name"]}", Answered(call.getValue("expected").jsonPrimitive.contentOrNull), answer)
        }
        for (call in contract("userDeleteRefusalText")) {
            val (code, name) = call.getValue("args").jsonArray.map { it.jsonPrimitive.content }
            assertEquals("${call["name"]}", call.text("expected"), engine.userDeleteRefusalText(code, name))
        }
    }

    /** `staffAccountRoleOf` (P775): every contract sample through the wrapper. */
    @Test fun theStaffRolesAreTheContracts() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("staffAccountRoleOf") }
        assertTrue(calls.isNotEmpty())
        for (call in calls) assertEquals("${call["name"]}", call["expected"], engine.staffAccountRoleOf(call.getValue("input").jsonObject))
    }

    /**
     * `deleteUserQuestion` (1.178.0, 1.181.0, 1.201.0, P483): every contract case through the wrapper, what an Operatives manager is
     * asked too, and of somebody whose own company is another one.
     */
    @Test fun theDeleteQuestionIsTheContracts() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("deleteUserQuestion") }
        assertTrue(calls.isNotEmpty())
        for (call in calls) {
            fun words(name: String) = call.getValue("expected").jsonObject.getValue(name).jsonPrimitive.content
            val given = call["args"]?.jsonArray ?: JsonArray(listOf(call.getValue("input")))
            fun told(option: String) = (given.getOrNull(1) as? JsonObject)?.get(option) == JsonPrimitive(true)
            assertEquals("${call["name"]}", DeleteUserQuestion(words("title"), words("message"), words("cancel"), words("confirm")), engine.deleteUserQuestion(given[0].jsonObject, told("actorManagesOperatives"), told("ownCompanyIsAnother")))
        }
        val elsewhere = engine.textConstant("DELETE_USER_OTHER_COMPANIES_SENTENCE")!!
        for (another in listOf(false, true)) {
            assertEquals(!another, elsewhere in engine.deleteUserQuestion(objOf("""{"firstName":"Sam"}"""), actorManagesOperatives = false, ownCompanyIsAnother = another)!!.message)
        }
    }

    /** An Operatives manager deletes operatives only: with `staffAccountRoleOf` a manager who works as an operative is not one. */
    @Test fun aManagerWhoWorksAsAnOperativeIsNotAnOperativesManagersToDelete() = runTest {
        suspend fun role(user: String) = answered(engine.staffAccountRoleOf(objOf(user)))
        val mia = person("m1", "m@x.test", role("""{"id":"m1","role":"manager","permissions":{"manager":true,"operatives":true}}"""))
        suspend fun refusal(role: JsonObject) = engine.userDeleteRefusal(mia, person("t1", "t@x.test", role), emptyList(), "c1", actorManagesOperatives = true, organizationId = "org1")
        val max = """{"id":"t1","role":"manager","permissions":{"manager":true,"operativeMode":true}}"""
        assertEquals(Answered("operatives_only"), refusal(role(max)))
        assertEquals("the role Android passed before", Answered<String>(null), refusal(answered(engine.taskViewerRole(objOf(max)))))
        assertEquals(Answered<String>(null), refusal(role("""{"id":"t1","role":"operative","permissions":{"operativeMode":true}}""")))
        // The Manager permission left on an operative: this role does not say so, so `editUserAccess` is still asked beside it (#462).
        assertEquals(Answered<String>(null), refusal(role("""{"id":"t1","role":"operative","permissions":{"operativeMode":true,"manager":true}}""")))
    }

    @Test fun thePlanStartsWithTheAccountBatch() = runTest {
        val input = objOf(
            """{"orgId":"org1","user":{"id":"o1","email":"o1@x.test","role":{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true},"formerUserIds":[],"sameEmailUserIds":[],"ghost":false},
               "actorUserId":"a1","platform":"android","roster":[],"bookings":[],"managerSiteBookings":[],"operativeRows":[],"managerRows":[],
               "invitations":[{"id":"inv1","email":"o1@x.test"}],"listedInMembers":true,"actorManagesOperatives":false,
               "nowIso":"2026-12-21T10:00:00.000Z","tz":"Europe/London","formerPerson":null,"formerRows":{}}""",
        )
        val steps = answered(engine.userDeleteWrites(input))
        // What this company keeps of them goes first and by itself (1.195.0).
        assertEquals(listOf("account", "account", "invitations"), steps.map { it.step })
        assertEquals(listOf(Triple(UserDeleteWrite.DELETE, "organizations/org1/memberDetails/o1", true)), steps[0].writes.map { Triple(it.op, it.path, it.optional) })
        val account = steps[1].writes
        assertEquals("users/o1", account[0].path)
        assertEquals(UserDeleteWrite.DELETE, account[0].op)
        val members = account.single { it.op == UserDeleteWrite.UPDATE }
        assertEquals(listOf("members.o1"), members.deleteFields)
        assertTrue(account.single { it.path == "organizations/org1/memberNames/o1" }.optional)
        assertEquals("invitations/inv1", steps[2].writes.single().path)
    }

    /** 1.182.0 (P812): a claim on a shared email goes only with the person it names: every contract sample through the wrapper. */
    @Test fun aClaimOnASharedEmailIsTheContracts() = runTest {
        for (call in contract("userDeleteWrites")) {
            val expected = call.getValue("expected").jsonArray.map { it.jsonObject }
            val steps = answered(engine.userDeleteWrites(call.getValue("args").jsonArray.single().jsonObject))
            assertEquals("${call["name"]}", expected.map { it.text("step") }, steps.map { it.step })
            assertEquals(
                "${call["name"]}",
                expected.map { step -> step.getValue("writes").jsonArray.map { it.jsonObject.text("op") to it.jsonObject.text("path") } },
                steps.map { step -> step.writes.map { it.op to it.path } },
            )
        }
        assertTrue(engine.textConstant("USER_DELETE_EMAIL_UNREAD_MESSAGE").orEmpty().startsWith("Nothing was deleted"))
        // 1.188.0, point 81: when their Operatives or Managers rows could not be read.
        assertTrue(!engine.textConstant("USER_DELETE_ROWS_UNREAD_MESSAGE").isNullOrBlank())
    }

    @Test fun formerPersonRecords() = runTest {
        assertEquals(true, engine.formerPersonRecordNeeded(mapOf("bookings" to 0, "leaveRecords" to null)))
        assertEquals(false, engine.formerPersonRecordNeeded(mapOf("bookings" to 0, "leaveRecords" to 0)))
        val record = answered(engine.formerPersonRecordFields(formerPersonUserSource("o1", objOf("""{"firstName":"Olly","surname":"Operative","email":"O1@x.test"}""")), "a1")).value!!
        val fields = record["fields"] as JsonObject
        assertEquals(JsonPrimitive("Olly Operative"), fields["displayName"])
        assertEquals(JsonPrimitive("o1@x.test"), fields["email"])
        assertEquals(JsonArray(listOf(JsonPrimitive("deletedAt"))), record["serverTimestampFields"])
        assertNull(answered(engine.formerPersonRecordFields(formerPersonRowSource("r1", objOf("{}")), "")).value)
        val row = formerPersonRowSource("r1", objOf("""{"email":"x@y.test","userId":"u1"}"""))
        assertEquals(JsonArray(listOf(JsonNull, JsonPrimitive("u1"), JsonNull)), row["linkedIds"])
    }

    @Test fun invitationLookups() = runTest {
        assertEquals(
            listOf(listOf("organizationId" to "org1", "email" to "O1@x.test"), listOf("organizationId" to "org1", "email" to "o1@x.test")),
            engine.invitationListConstraints("org1", "O1@x.test", listOf("a1"), actorManagesOperatives = false),
        )
        assertEquals(true, engine.invitationReadErrorIsSkippable("permission-denied"))
        assertFalse(answered(engine.invitationReadErrorIsSkippable("unavailable")))
    }

    private fun contract(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive(function) }.also { assertTrue(function, it.isNotEmpty()) }

    private fun texts(value: JsonElement?): List<String> = (value as JsonArray).map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content.orEmpty() }

    private fun row(value: JsonElement) = value.jsonObject.let { StoredDocument(it.text("id")!!, it.getValue("data").jsonObject) }

    /** P480: which rows are read, which are theirs, and the account a row is linked to: every contract sample through the wrappers. */
    @Test fun theirRowsAreTheContracts() = runTest {
        for (call in contract("personRosterRowsReadPlan")) {
            val input = call.getValue("input").jsonObject
            val expected = call.getValue("expected").jsonObject
            assertEquals(
                "${call["name"]}",
                PersonRosterRowsReadPlan(
                    expected.getValue("queries").jsonArray.map { PersonRosterRowsQuery(it.jsonObject.text("field")!!, texts(it.jsonObject["values"])) },
                    texts(expected["documentIds"]),
                ),
                engine.personRosterRowsReadPlan(texts(input["ids"]), texts(input["emails"])),
            )
        }
        for (call in contract("personRosterRowBelongs")) {
            val (candidate, person) = call.getValue("args").jsonArray
            val onEmail = (person.jsonObject["accounts"] as? JsonArray)?.let { accounts ->
                AccountsOnEmail(accounts.map { it.jsonObject }, person.jsonObject.text("emailClaimUserId"))
            }
            val own = person.jsonObject["ownAccountDelete"] == JsonPrimitive(true)
            val answer = engine.personRosterRowBelongs(row(candidate), texts(person.jsonObject["ids"]), person.jsonObject.text("email")!!, onEmail, own)
            assertEquals("${call["name"]}", call["expected"], JsonPrimitive(answer))
        }
        for (call in contract("personRosterRowLink")) {
            assertEquals("${call["name"]}", call["expected"], JsonPrimitive(engine.personRosterRowLink(row(call.getValue("input")))))
        }
    }

    private fun write(value: JsonElement) = value.jsonObject.let { w ->
        UserDeleteWrite(
            w.text("op")!!, w.text("path")!!, w["fields"] as? JsonObject ?: JsonObject(emptyMap()), texts(w["serverTimestampFields"] ?: JsonArray(emptyList())),
            texts(w["deleteFields"] ?: JsonArray(emptyList())), optional = w["optional"] == JsonPrimitive(true),
        )
    }

    /** 1.186.0: a step whose answer was lost: what is looked at, what it came to, and what is said. Every contract sample through the wrappers. */
    @Test fun aLostAnswerIsTheContracts() = runTest {
        for (call in contract("userDeleteLookBack")) {
            val looks = engine.userDeleteLookBack(call.getValue("input").jsonArray.map(::write))
            assertEquals("${call["name"]}", call.getValue("expected").jsonArray.map(::write), looks)
        }
        val outcomes = mutableSetOf<UserDeleteStepOutcome>()
        for (call in contract("userDeleteStepOutcome")) {
            val looked = call.getValue("input").jsonArray.map { it.jsonObject }.map { look ->
                val read = look.getValue("read").jsonObject
                UserDeleteLook(write(look.getValue("write")), UserDeleteLook.State.entries.single { it.token == read.text("state") }, read["fields"] as? JsonObject, unsent = read["unsent"] == JsonPrimitive(true))
            }
            val outcome = answered(engine.userDeleteStepOutcome(looked))
            assertEquals("${call["name"]}", call.text("expected"), outcome.token)
            outcomes += outcome
        }
        assertEquals("each of the three", UserDeleteStepOutcome.entries.toSet(), outcomes)
        // This phone's own delete, not sent yet, reads as gone: nobody knows.
        val gone = UserDeleteLook(UserDeleteWrite(UserDeleteWrite.DELETE, "users/o1"), UserDeleteLook.State.MISSING)
        assertEquals(UserDeleteStepOutcome.DONE, engine.userDeleteStepOutcome(listOf(gone)))
        assertEquals(UserDeleteStepOutcome.UNKNOWN, engine.userDeleteStepOutcome(listOf(gone.copy(unsent = true))))
        assertEquals(UserDeleteStepOutcome.UNKNOWN, engine.userDeleteStepOutcome(listOf(gone.copy(state = UserDeleteLook.State.UNREACHED, unsent = true))))
        for (call in contract("userDeleteLeftMessage")) {
            val input = call.getValue("input").jsonObject
            val said = engine.userDeleteLeftMessage(
                input.text("name")!!, input["gone"] == JsonPrimitive(true), texts(input["left"]), UserDeleteStepOutcome.entries.single { it.token == input.text("outcome") },
                input.text("reason"), input["canPressAgain"] == JsonPrimitive(true),
            )
            assertEquals("${call["name"]}", Answered(call.getValue("expected").jsonPrimitive.contentOrNull), said)
        }
    }

    /** A person with no email is never matched to the rows that have none. */
    @Test fun aBlankEmailMatchesNobodysRow() = runTest {
        val none = StoredDocument("r9", objOf("""{"email":"","firstName":"Kim"}"""))
        assertEquals(false, engine.personRosterRowBelongs(none, listOf("o1"), ""))
        assertEquals(true, engine.personRosterRowBelongs(StoredDocument("r9", objOf("""{"email":"","userId":"o1"}""")), listOf("o1"), ""))
    }

    /** P481: an operative, a manager, an administrator, no name: every contract sample through the wrapper. */
    @Test fun theDeletedNoticeIsTheContracts() = runTest {
        for (call in contract("operativeDeletedNotice")) {
            val input = call.getValue("input").jsonObject
            val answer = answered(engine.operativeDeletedNotice(
                input.getValue("person").jsonObject, input.getValue("actor").jsonObject, input.getValue("roster").jsonArray.map { it.jsonObject },
            )).value
            val expected = (call["expected"] as? JsonObject)?.let { e ->
                OperativeDeletedNotice(
                    e.text("type")!!, e.text("title")!!, e.text("message")!!, e.text("relatedId"),
                    e.getValue("rows").jsonArray.map {
                        assertEquals("${call["name"]}: every deletion is a new notice (1.188.0)", JsonNull, it.jsonObject["id"])
                        it.jsonObject.text("userId")!!
                    },
                )
            }
            assertEquals("${call["name"]}", expected, answer)
        }
    }
}
