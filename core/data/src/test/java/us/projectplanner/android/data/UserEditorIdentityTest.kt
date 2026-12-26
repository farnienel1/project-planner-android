package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Another person's email on Edit user, and what a name, email or mobile takes with it (RULEBOOK §11, 1.182.0, 1.186.0, P776):
 * [UserEditor] reads who else is on the address, asks `personIdentityWrites` and sends its answer in the save's one batch.
 */
class UserEditorIdentityTest {
    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private class Rows : LinkedRowReads {
        val claimsAsked = mutableListOf<List<String>>()
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims {
            claimsAsked += emails
            return LinkedRowClaims.Read(emptyMap())
        }
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = StoredRowRead.Found(JsonObject(emptyMap()))
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun doc(id: String, text: String) = StoredDocument(id, json(text))

    private var asked: JsonObject? = null
    private val previousEmails = mutableListOf<JsonElement?>()
    private val rowUsers = mutableListOf<JsonObject>()

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedAccountRules + mapOf(
        "lineManagerRequiredError" to { _ -> JsonNull },
        "memberNameValidationError" to { _ -> JsonNull },
        "memberNameWriterManagesOperative" to { _ -> JsonPrimitive(false) },
        "personIdentityWrites" to { a ->
            asked = a.single().jsonObject
            cannedPersonIdentityWrites().invoke(a)
        },
        "userProfileWriteFields" to { a -> JsonObject(mapOf("set" to a[1], "remove" to JsonArray(emptyList()))) },
        "linkedRosterRowFor" to { a ->
            previousEmails += a[0].jsonObject["previousEmail"]
            json("""{"id":"op1","data":{}}""")
        },
        "linkedRosterRowProfileFields" to { a ->
            rowUsers += a[0].jsonObject.getValue("user").jsonObject
            json("""{"set":{"email":"sam.lee@x.test"},"remove":[]}""")
        },
    )

    private val sam = json(
        """{"id":"U1","firstName":"Sam","surname":"Lee","lastName":"Lee","name":"Sam Lee","displayName":"Sam Lee","email":"sam@x.test","mobileNumber":"07700 900001",
            "isActive":true,"role":"operative","organizationId":"org1","permissions":{"operativeMode":true},"formerUserIds":["old-sam"]}""",
    )
    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)

    private fun loaded(canChangeEmail: Boolean = true, linkedRow: LinkedRowInputs? = LinkedRowInputs(sam, listOf(sam), listOf(json("""{"id":"op1","email":"sam@x.test"}""")), privatePay = true)) =
        EditUserState.Ready(
            summary = PersonState.Ready(sam, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = sam, person = sam, roster = listOf(sam), storedRoster = listOf(sam), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(true, true, true, true, true, true, true, trade = true),
            canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = emptyList(), hasNoLineManager = true,
            lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null,
            allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
            lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "", pendingSyncLabel = "", offline = false, linkedRow = linkedRow, canChangeMobile = true, canChangeEmail = canChangeEmail,
        )

    private val sink = FakeSink()
    private val rows = Rows()
    /**
     * Kim is on the address Sam gets, an invitation that was taken back (never signed in, no claim: it refuses nobody, 1.186.0);
     * Pat on the one he had; an Operatives and a Managers row on each.
     */
    private val reads = AddressReads(
        users = listOf(
            doc("U1", """{"organizationId":"org1","email":"sam@x.test"}"""),
            doc("kim", """{"organizationId":"org1","email":"sam.lee@x.test","passwordSet":false}"""),
            doc("pat", """{"organizationId":"org1","email":"sam@x.test","passwordSet":true}"""),
            doc("elsewhere", """{"organizationId":"org2","email":"sam.lee@x.test","passwordSet":true}"""),
        ),
        operatives = listOf(doc("op1", """{"email":"sam@x.test"}"""), doc("op2", """{"email":"Sam.Lee@x.test"}""")),
        managers = listOf(doc("m1", """{"email":"sam.lee@x.test"}"""), doc("m2", """{"email":"sam@x.test"}"""), doc("m3", "{}")),
    )

    private suspend fun save(edit: UserEdit, rules: Map<String, (JsonArray) -> JsonElement> = answers, reads: UserDeleteReads? = this.reads, online: Boolean = true): UserEditSave {
        val engine = CannedEngine(rules)
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return UserEditor(
            engine, writer, NoListener, MutableStateFlow(online), readWaitMillis = 1_000,
            rowCopier = LinkedRowCopier(engine, writer, rows), nowMs = { 1_798_110_000_000L }, reads = reads,
        ).save(session, edit)
    }

    private fun fields(path: String): Map<String, Any?> = when (val op = sink.batches.single().single { it.path == path }) {
        is SinkOp.UpdateDoc -> op.fields
        is SinkOp.SetDoc -> op.fields
        else -> error("$path is deleted")
    }

    /** The person's record, the claim on the new address and the names of whoever is on it, in one batch; nobody on the old one. */
    @Test fun aNewEmailGoesEverywhereItChangesAtOnce() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), email = " Sam.Lee@x.test ")))
        assertEquals(
            listOf("users/U1", "organizations/org1/userEmails/sam.lee@x.test", "users/kim", "organizations/org1/operatives/op2", "organizations/org1/managers/m1"),
            sink.batches.single().map { it.path },
        )
        assertEquals(mapOf("email" to "sam.lee@x.test", "updatedBy" to "a1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), fields("users/U1"))
        assertEquals("whose it is, and nothing else", mapOf("userId" to "U1"), fields("organizations/org1/userEmails/sam.lee@x.test"))
        // Written as the rule says, no write metadata beside it: the time is an SDK Timestamp, never the number.
        val names = mapOf("firstName" to "Sam", "surname" to "Lee", "lastName" to "Lee", "name" to "Sam Lee", "displayName" to "Sam Lee", "updatedAt" to "TIMESTAMP(1798110000000)")
        for (path in listOf("users/kim", "organizations/org1/operatives/op2", "organizations/org1/managers/m1")) assertEquals(path, names, fields(path))
    }

    /** What the rule is told: only the others on the new address, with what tells them apart (1.186.0), every row, the person as the page opened them. */
    @Test fun theRuleIsGivenWhoIsOnTheNewAddress() = runTest {
        save(UserEdit(loaded(), email = "Sam.Lee@x.test"))
        assertEquals("every account of the company", listOf("organizationId" to "org1"), reads.asked.first { it.first == "users" }.second)
        val input = asked!!
        val name = """{"firstName":"Sam","surname":"Lee","lastName":"Lee","name":"Sam Lee","displayName":"Sam Lee"}"""
        assertEquals(json("""{"id":"U1","formerUserIds":["old-sam"],"ghost":null,"accountName":$name}"""), input["person"])
        assertEquals(json("""{"firstName":"Sam","surname":"Lee","email":"sam@x.test","mobileNumber":"07700 900001"}"""), input["opened"])
        assertEquals(json("""{"firstName":"Sam","surname":"Lee","email":"Sam.Lee@x.test","mobileNumber":"07700 900001"}"""), input["next"])
        assertEquals(json("""{"userId":"a1","isAdmin":true,"managesOperative":false,"platform":"android"}"""), input["writer"])
        assertEquals(JsonPrimitive("org1") to JsonPrimitive("org1"), input["organizationId"] to input["homeOrganizationId"])
        assertEquals(JsonArray(listOf(json("""{"id":"kim","email":"sam.lee@x.test","formerUserIds":[],"passwordSet":false,"companyName":null}"""))), input["sameEmailAccounts"])
        assertEquals("nobody has the claim on it", JsonNull, input["emailClaimUserId"])
        assertFalse("emailUnread" in input)
        assertEquals(5, input.getValue("staffRows").jsonArray.size)
    }

    /** Their own Operatives row is found by the address they had, and gets the new one. */
    @Test fun theirRowIsFoundOnTheOldAddress() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), email = "Sam.Lee@x.test")))
        assertEquals(listOf<JsonElement?>(JsonPrimitive("sam@x.test")), previousEmails)
        assertEquals(listOf(listOf("sam.lee@x.test", "sam@x.test")), rows.claimsAsked)
        assertEquals(JsonPrimitive("sam.lee@x.test"), rowUsers.single()["email"])
        assertEquals("organizations/org1/operatives/op1", sink.written.last().first)

        // Copied again after a save that left it behind: the page then has the new address, the row may not.
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), retryRow = true, retryEmail = "sam@x.test")))
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), retryRow = true)))
        assertEquals(listOf(JsonPrimitive("sam@x.test"), JsonNull), previousEmails.drop(1))
    }

    private val claim = "organizations/org1/userEmails/sam.lee@x.test"
    /** Kim as she is on the address Sam asks for: [data] beside it. */
    private fun kim(data: String) = doc("kim", """{"organizationId":"org1","email":"sam.lee@x.test",$data}""")

    /** 1.186.0: one email belongs to one user of the company. The rule is told who has it with their names and links, and its words are shown. */
    @Test fun aColleaguesEmailIsRefusedInTheRulesWords() = runTest {
        val taken = AddressReads(
            users = listOf(kim(""""passwordSet":true,"firstName":"Kim","surname":"Roe","formerUserIds":["old-kim"]""")),
            operatives = listOf(doc("op2", """{"email":"sam.lee@x.test","linkedUserId":"kim","firstName":"Kim","lastName":"Roe","dayRate":100}""")),
            documents = mapOf(claim to json("""{"userId":"kim"}"""), "organizations/org1/memberNames/old-kim" to json("""{"firstName":"Kimberley","surname":"Roe"}""")),
        )
        assertEquals(
            UserEditSave.Refused("A user with email sam.lee@x.test already exists in this organisation."),
            save(UserEdit(loaded(), email = "Sam.Lee@x.test", annualLeaveEnabled = false), reads = taken),
        )
        assertTrue(sink.written.isEmpty())
        val input = asked!!
        assertEquals(
            JsonArray(listOf(json("""{"id":"kim","email":"sam.lee@x.test","firstName":"Kim","surname":"Roe","formerUserIds":["old-kim"],"passwordSet":true,"companyName":{"firstName":"Kimberley","surname":"Roe"}}"""))),
            input["sameEmailAccounts"],
        )
        assertEquals(JsonPrimitive("kim"), input["emailClaimUserId"])
        assertEquals(JsonArray(listOf(json("""{"collection":"operatives","id":"op2","email":"sam.lee@x.test","linkedUserId":"kim","firstName":"Kim","lastName":"Roe"}"""))), input["staffRows"])
    }

    /** Their own second login, which names this one as its old id, is no colleague. */
    @Test fun theirOwnOtherLoginRefusesNothing() = runTest {
        val own = AddressReads(users = listOf(kim(""""passwordSet":true,"formerUserIds":["U1"]""")), documents = mapOf(claim to json("""{"userId":"kim"}""")))
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), email = "Sam.Lee@x.test"), reads = own))
        assertEquals(JsonArray(listOf(JsonPrimitive("U1"))), asked!!.getValue("sameEmailAccounts").jsonArray.single().jsonObject["formerUserIds"])
    }

    /** The company's people whose own company is another one, and the one the claim names, are on no list of it: read one by one. */
    @Test fun aMemberOfAnotherCompanyWithTheEmailRefusesItToo() = runTest {
        val company = "organizations/org1" to json("""{"members":{"U1":"operative","kim":"manager","gone":"operative"},"creatorUserId":"boss"}""")
        val account = json("""{"organizationId":"org2","email":"Sam.Lee@x.test","passwordSet":true}""")
        val edit = UserEdit(loaded(), email = "Sam.Lee@x.test")
        val words = UserEditSave.Refused("A user with email sam.lee@x.test already exists in this organisation.")
        val member = AddressReads(documents = mapOf(company, "users/kim" to account))
        assertEquals(words, save(edit, reads = member))
        assertTrue("${member.opened}", member.opened.containsAll(listOf("users/U1", "users/kim", "users/gone", "users/boss")))
        assertEquals("the claim names somebody no list has", words, save(edit, reads = AddressReads(documents = mapOf("users/kim" to account, claim to json("""{"userId":"kim"}""")))))
        // The rules do not show the member: nobody knows their email, unless the claim says it is this one.
        val hidden = setOf("users/kim")
        assertEquals(words, save(edit, reads = AddressReads(documents = mapOf(company, claim to json("""{"userId":"kim"}""")), refused = hidden)))
        assertEquals(json("""{"id":"kim","email":"sam.lee@x.test","companyName":null}"""), asked!!.getValue("sameEmailAccounts").jsonArray.single())
        assertTrue(sink.written.isEmpty())
        assertEquals("a refused read is no failure", UserEditSave.Saved(), save(edit, reads = AddressReads(documents = mapOf(company), refused = hidden)))
        assertEquals(JsonArray(emptyList()), asked!!["sameEmailAccounts"])
    }

    /**
     * 1.186.0: who has the address could not be read. The rule refuses a new one. 1.188.0: any other change goes on, with the name
     * on this person's own rows only, never on that of a colleague who shares the address; who has the address stays as it is.
     */
    @Test fun anAddressThatCouldNotBeCheckedIsRefusedByTheRule() = runTest {
        val documents = mapOf(claim to json("""{"userId":"kim"}"""), "organizations/org1" to json("""{"members":{"far":"manager"}}"""))
        val kims = listOf(kim(""""passwordSet":true"""))
        for (failing in listOf("users", "organizations/org1", claim, "users/far", "organizations/org1/memberNames/kim")) {
            val unread = AddressReads(users = kims, documents = documents, failing = setOf(failing))
            assertEquals(failing, UserEditSave.Refused(EMAIL_UNREAD), save(UserEdit(loaded(), email = "Sam.Lee@x.test"), reads = unread))
            assertEquals(failing, JsonPrimitive(true) to null, asked!!["emailUnread"] to asked!!["emailClaimUserId"])
        }
        assertTrue(sink.written.isEmpty() && sink.batches.isEmpty())
        val rows = listOf(
            doc("op1", """{"email":"sam@x.test","firstName":"Sam","surname":"Lee"}"""), doc("op2", """{"email":"sam@x.test","linkedUserId":"U1"}"""),
            doc("op3", """{"email":"sam@x.test","firstName":"Kim","surname":"Lee"}"""),
        )
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), name = NameEdit("Samuel", "Lee")), reads = AddressReads(operatives = rows, failing = setOf("users"))))
        assertEquals(JsonPrimitive(true), asked!!["emailUnread"])
        assertEquals(listOf("op1", "op2"), sink.batches.single().map { it.path }.filter { "/operatives/" in it }.map { it.substringAfterLast('/') })
        assertTrue("whose the address is stays as it is", sink.batches.single().none { "/userEmails/" in it.path })
    }

    /** A read that fails is never "nobody": nothing at all is saved, and the page says so. */
    @Test fun whoIsOnTheAddressUnreadSavesNothing() = runTest {
        val all = UserEdit(loaded(), email = "Sam.Lee@x.test", annualLeaveEnabled = false)
        // Who has the address: the rule's own refusal since 1.186.0.
        assertEquals(UserEditSave.Refused(EMAIL_UNREAD), save(all, reads = AddressReads(failing = setOf("users"))))
        for (failing in listOf("operatives", "managers")) {
            assertEquals(failing, UserEditSave.Failed(UserEditor.ADDRESS_UNREAD), save(all, reads = AddressReads(failing = setOf(failing))))
        }
        assertEquals(UserEditSave.Failed(UserEditor.ADDRESS_UNREAD), save(all, reads = null))
        assertEquals(
            "a roster row left behind before is still left behind",
            UserEditSave.Failed(UserEditor.ADDRESS_UNREAD, rowNotUpdated = true), save(all.copy(retryRow = true, retryEmail = "sam@x.test"), reads = null),
        )
        assertTrue(sink.written.isEmpty())
    }

    /**
     * Review of one-email: a colleague's delete waits in Firestore's queue (from before a restart too), so every read says that they
     * are gone. Who is on the address is not known, as for a failed read: nothing of theirs is taken. With no signal nothing waits.
     */
    @Test fun aWriteStillInTheQueueLeavesTheAddressUnread() = runTest {
        sink.answerAtOnce = null
        sink.update("users/kim", emptyMap()) {}
        sink.answerAtOnce = Result.success(Unit)
        sink.written.clear()
        assertEquals(UserEditSave.Offline, save(UserEdit(loaded(), name = NameEdit("Samuel", "Lee")), online = false))
        assertEquals("at once", 0L, testScheduler.currentTime)
        assertEquals(UserEditSave.Refused(EMAIL_UNREAD), save(UserEdit(loaded(), email = "Sam.Lee@x.test")))
        assertTrue(sink.written.isEmpty() && sink.batches.isEmpty() && reads.opened.isEmpty())
        assertEquals("a name goes on, as the address unread", UserEditSave.Saved(), save(UserEdit(loaded(), name = NameEdit("Samuel", "Lee"))))
        assertEquals(JsonPrimitive(true), asked!!["emailUnread"])
        assertTrue("no colleague's account", sink.batches.single().none { it.path == "users/kim" || it.path == "users/pat" })
        sink.batches.clear()
        sink.deliverHeld()
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), email = "Sam.Lee@x.test")))
    }

    /** The rulebook's refusal is shown in its own words, and nothing of the save is written. */
    @Test fun aRefusalWritesNothing() = runTest {
        val refuse = "personIdentityWrites" to { _: JsonArray -> json("""{"refusal":"NOT THAT ONE","account":{"set":{},"remove":[]},"writes":[]}""") }
        assertEquals(UserEditSave.Refused("NOT THAT ONE"), save(UserEdit(loaded(), email = "Sam.Lee@x.test", annualLeaveEnabled = false), answers + refuse))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noAnswerOrAViewerWhoMayNotWritesNothing() = runTest {
        val edit = UserEdit(loaded(), email = "Sam.Lee@x.test")
        for (missing in listOf("memberNameWriterManagesOperative", "personIdentityWrites") + cannedAccountRules.keys) assertEquals(missing, UserEditSave.RulesUnavailable, save(edit, answers - missing))
        // An answer this app does not know is no answer.
        val odd = "personIdentityWrites" to { _: JsonArray -> json("""{"refusal":null,"account":{"set":{},"remove":[]},"writes":[{"op":"merge","path":"users/kim"}]}""") }
        assertEquals(UserEditSave.RulesUnavailable, save(edit, answers + odd))
        assertEquals("the page never offers it", UserEditSave.RulesUnavailable, save(UserEdit(loaded(canChangeEmail = false), email = "Sam.Lee@x.test")))
        assertTrue(sink.written.isEmpty())
    }

    /** No address: nobody shares one, so nobody is looked for, and the rule refuses it (1.186.0; it was saved before). */
    @Test fun withNoAddressNobodyIsLookedFor() = runTest {
        assertEquals(UserEditSave.Refused("Email cannot be empty."), save(UserEdit(loaded(), email = " ")))
        assertTrue(reads.asked.none { it.first == "users" } && reads.opened.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    /** One update of their record, whatever else the save changes on it. */
    @Test fun theRestOfTheSaveGoesInTheSameUpdate() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), email = "Sam.Lee@x.test", mobile = "", annualLeaveEnabled = false)))
        assertEquals(1, sink.batches.single().count { it.path == "users/U1" })
        assertEquals(listOf("sam.lee@x.test", "DELETE", false), fields("users/U1").let { listOf(it["email"], it["mobileNumber"], it["annualLeaveEnabled"]) })
    }
}
