package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.ArrayUnionMarker
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.FormerPersonOffer
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The Add user wizard's writes (parity A57) against canned rulebook answers. `add-user-canned.json` was produced by
 * running the packed `canonical-business.js` (1.125.0; the 1.128.0 calls added with 1.128.0) with node for exactly the
 * calls these tests make: the fake engine answers only a call whose arguments match exactly, so the tests also prove
 * the input Android builds. The tests check that the adder writes what the builders answer (`invitationCreateFields`,
 * `invitePlaceholderUserCreateFields`, `ghostCreateWrites`, `sharedDocumentPayWrite`, `operativeCreatedNotices`), where
 * and in the order web and iOS write them, and nothing when a rule refuses (`inviteDetailsError` first). The real engine
 * is tested on the emulator (`AddUserRulesTest`, `PeopleFormRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserAdderTest {
    private val canned: JsonArray = Json.parseToJsonElement(javaClass.getResource("/add-user-canned.json")!!.readText()).jsonArray

    private class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args, false)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args, it.constant) }
        private fun answer(function: String, args: JsonArray, constant: Boolean): RuleAnswer {
            val hit = calls.firstOrNull {
                it["function"]!!.jsonPrimitive.content == function && (constant || it["args"] == args)
            }
            // What the server's copy says of a save whose answer was lost (1.186.0); the real one is `LostAnswerRulesTest`'s.
            if (hit == null && function == "newRecordSaveOutcome") return RuleAnswer.Value(cannedWriteRules.getValue(function)(args))
            // Why a save was refused (1.200.0); the real one is `FailureReasonRulesTest`'s.
            if (hit == null && (function == "serverErrorReason" || function == "failureMessage")) return RuleAnswer.Value(cannedWriteRules.getValue(function)(args))
            // The rulebook's sentence (1.194.2); the packed one is read on the emulator (`AddUserRulesTest`).
            if (hit == null && constant && function == "EMAIL_ALREADY_USED_MESSAGE") return RuleAnswer.Value(JsonPrimitive(EMAIL_ALREADY_USED))
            // Stand-ins for the two claim rules (1.172.0, P61) with this class's company and emails; the real ones are
            // tested on the emulator (`LinkedRosterRowRulesTest`).
            if (hit == null && function == "userEmailClaimPath") {
                val (organizationId, email) = args.map { it.jsonPrimitive.content }
                return RuleAnswer.Value(if ('/' in email) JsonNull else JsonPrimitive("organizations/$organizationId/userEmails/$email"))
            }
            // Asked at every invitation an admin sends (§11, 1.59.0); the real one is `FormerPeopleRulesTest`'s.
            if (hit == null && function == "DELETED_PEOPLE_COLLECTION") return RuleAnswer.Value(JsonPrimitive("deletedPeople"))
            if (hit == null && function == "parseUserEmailClaim") return RuleAnswer.Value((args[0] as? JsonObject)?.get("userId") ?: JsonNull)
            // Who is on the company's roster, asked before a link; the real ones are `OrganizationRosterRulesTest`'s.
            if (hit == null) roster(function, args)?.let { return RuleAnswer.Value(it) }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function")
            }
            return hit["answer"]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer")
        }
    }

    /** Stand-ins for reading the company's people: who it names and has no document of yet, and a document read as it is stored. */
    private companion object {
        const val EMAIL_ALREADY_USED = "This email has already been used within this organisation."

        fun roster(function: String, args: JsonArray): JsonElement? = when (function) {
            "rosterMembersForOrganization" -> args[0].jsonObject.let { input ->
                val anchored = (input["members"] as? JsonObject)?.keys.orEmpty() + listOfNotNull((input["creatorUserId"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
                val read = input["users"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content } + input["missingIds"]!!.jsonArray.map { it.jsonPrimitive.content }
                JsonObject(mapOf("anchoredIds" to JsonArray(anchored.map(::JsonPrimitive)), "unreadIds" to JsonArray((anchored - read.toSet()).map(::JsonPrimitive))))
            }
            "organizationLineManagerFields" -> JsonObject(mapOf("source" to JsonPrimitive("users")))
            "organizationLevelFor" -> JsonObject(mapOf("level" to JsonPrimitive("operative"), "isSuperAdmin" to JsonPrimitive(false), "source" to JsonPrimitive("users")))
            // As the real reader, which does not give the second logins.
            "parseUserDocument" -> JsonObject(args[1].jsonObject - "sameEmailUserIds" + ("id" to args[0]))
            else -> null
        }
    }

    /** The company's people as the server gives them once ([UserDeleteReads]): its own list, its document, and people by id. */
    private class Company(people: List<JsonObject>) : UserDeleteReads {
        var users: ServerRead<List<StoredDocument>> = ServerRead.Found(people.map { StoredDocument(it["id"]!!.jsonPrimitive.content, it) })
        /** Its Operatives entries. */
        var entries: ServerRead<List<StoredDocument>> = ServerRead.Found(emptyList())
        val documents = mutableMapOf<String, ServerRead<JsonObject?>>()
        val asked = mutableListOf<String>()
        override suspend fun document(path: String): ServerRead<JsonObject?> {
            asked += path
            return documents[path] ?: ServerRead.Found(null)
        }
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked += "$collectionPath $equals"
            return if (collectionPath == "organizations/org1/operatives") entries else users
        }
    }

    /** The organisation's users and the `userEmails` pointer, from the server. */
    private class Server(
        private val users: List<StoredDocument>,
        private val docs: Map<String, StoredDocument>,
        private val unreadable: Set<String> = emptySet(),
        /** What the security rules turn down. */
        private val refused: Set<String> = emptySet(),
    ) : PlannedListener {
        /** A slow connection: when set, the users wait for it. */
        var hold: CompletableDeferred<Unit>? = null
        /** `deletedPeople` of the company. */
        var former: Flow<PlannedRows> = emptyFlow()
        val listened = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            listened += queries.map { "$organizationId/${(it as PlannedQuery.All).collection}" }
            return former
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flow {
            hold?.await()
            emit(PlannedRows(users, fromCache = false, failedSources = 0))
        }
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOfNotNull(docs[path]), fromCache = false, failedSources = if (path in unreadable || path in refused) 1 else 0, refused = path in refused))
    }

    private class Emails : InviteEmailSender {
        val sent = mutableListOf<Triple<String, String, String>>()
        var problem: String? = null
        /** A slow connection: when set, a send waits for it. */
        var hold: CompletableDeferred<Unit>? = null
        /** Who is signed in: the real sender sends nothing under another account. */
        var signedIn: String? = "a1"
        override suspend fun send(invite: UnsentInvite): String? {
            assertEquals("under the sign-in of whoever asked", "a1", invite.senderUid)
            if (signedIn != invite.senderUid) return "sign in again"
            sent += Triple(invite.organizationId, invite.email, invite.invitationId)
            hold?.await()
            return problem
        }
    }

    /** The "Operative added" rows handed to the notices writer. */
    private class Notices : CompanyActivityNotices {
        val rows = mutableListOf<JsonObject>()
        override suspend fun companyActivity(rows: List<JsonObject>, actorUid: String): NoticeReport {
            this.rows += rows
            return NoticeReport(written = rows.size)
        }
    }

    /** What the app is told of an invitation the server answered after the wait. */
    private class Heard : LateInvites {
        val all = mutableListOf<Pair<String, Any>>()
        override fun added(session: Session, person: String, result: AddUserResult) { all += person to result }
        override fun accessGiven(session: Session, person: String, result: AppAccessResult) { all += person to result }
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","email":"a@x.test","firstName":"Ada","surname":"Admin","organizationId":"org1","role":"admin","adminAccess":true,"isActive":true,"passwordSet":true}""")
    private val manager = json("""{"id":"m1","email":"m1@x.test","firstName":"Mia","surname":"Manager","organizationId":"org1","role":"manager","manager":true,"isActive":true,"passwordSet":true}""")
    private val operative = json("""{"id":"o1","email":"o1@x.test","firstName":"Olly","surname":"Operative","organizationId":"org1","role":"operative","operativeMode":true,"isActive":true,"passwordSet":true}""")
    private val roster = listOf(admin, manager, operative)

    private fun session(level: String = "admin") = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = level, user = admin, userDocument = admin,
    )

    private fun context(
        admin: Boolean = true,
        privatePay: Boolean = false,
        operatives: Boolean = true,
        ghostSwitch: Boolean = true,
        operativePay: Boolean = true,
        people: List<JsonObject> = roster,
    ) = AddUserContext(
        roster = people, claimedEmails = listOf("a@x.test", "m1@x.test", "o1@x.test"), viewerIsAdmin = admin,
        canManageOperatives = operatives, canCreateGhost = operatives, ghostAccountsEnabled = ghostSwitch, privatePay = privatePay,
        canEnterTaxIds = admin, canSetOperativePay = operativePay, canSetOtherPay = admin,
        leaveDefaults = LeaveDefaults(25.0, 1, 12, false), sensitiveMax = 20,
    )

    private val leave = NewLeave(enabled = true, daysPerYear = 25.0, startMonth = 1, endMonth = 12, carriesOver = false)

    private val operativeToggles = mapOf(
        "adminAccess" to false, "manager" to false, "operatives" to false, "skills" to false, "qualifications" to false,
        "materials" to false, "projects" to true, "smallWorks" to true, "operativeMode" to true, "siteAudit" to false,
        "subContractors" to false, "wholesalersOrderHistory" to true, "annualLeaveSelfBook" to false,
        "timesheetSelfSign" to false, "weeklyReports" to false, "dailyOverview" to true,
    )

    private fun invite(
        firstName: String = "Nia",
        email: String = "Nia@X.test ",
        level: String = "operative",
        toggles: Map<String, Boolean> = operativeToggles,
        lineManagers: List<String> = listOf("m1"),
        dayRate: Double? = 150.0,
        vat: String = "",
        trade: String = "Electrician",
    ) = NewInvite(
        firstName = firstName, surname = "New", email = email, mobileNumber = "", level = level,
        employmentType = "self_employed", toggles = toggles, lineManagerIds = lineManagers, hasNoLineManager = false,
        rate = dayRate, leave = leave, vatNumber = vat, utrNumber = "", tradeTypePreset = trade,
    )

    private class Setup(
        val engine: Canned,
        val sink: FakeSink,
        val emails: Emails,
        val adder: UserAdder,
        val online: MutableStateFlow<Boolean>,
        val notices: Notices,
        val server: Server,
        val company: Company,
        val heard: Heard,
    )

    private fun setup(
        users: List<StoredDocument> = emptyList(),
        docs: Map<String, StoredDocument> = emptyMap(),
        unreadable: Set<String> = emptySet(),
        refused: Set<String> = emptySet(),
        invitesOn: Boolean = true,
        /** Answers that come before the canned file's (the fake engine takes the first match). */
        first: List<JsonObject> = emptyList(),
        signalBack: (suspend (uid: String) -> Boolean)? = null,
    ): Setup {
        val engine = Canned(first + canned.map { it.jsonObject })
        val sink = FakeSink()
        // As the security rules: nobody reads a person who is not there.
        sink.refusesMissingRead = { it.startsWith("users/") }
        val emails = Emails()
        val online = MutableStateFlow(true)
        val ids = ArrayDeque(listOf("id1", "id2", "id3"))
        val notices = Notices()
        val server = Server(users, docs, unreadable, refused)
        val company = Company(roster)
        company.documents["organizations/org1"] = ServerRead.Found(json("""{"creatorUserId":"a1","members":{"a1":"admin","m1":"manager","o1":"operative"}}"""))
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val heard = Heard()
        val adder = UserAdder(
            engine, writer, server, online, emails, company, NewRecordSaver(engine, writer, CoroutineScope(Dispatchers.Unconfined), signalBack = signalBack),
            { ids.removeFirst() }, readWaitMillis = 1_000, invitesOn = invitesOn, notices = notices,
            late = heard, signedInUid = { emails.signedIn }, afterwards = CoroutineScope(Dispatchers.Unconfined),
        )
        return Setup(engine, sink, emails, adder, online, notices, server, company, heard)
    }

    private fun Map<String, Any?>.text(key: String): String? = this[key] as? String

    @Test
    fun aRefusedPlaceholderIsTheRulesFailureAndNothingIsWritten() = runTest {
        // The invitation as `invitationCreateFields` answers it for `invite()`, from the canned file.
        val invitation = canned.map { it.jsonObject }.first {
            it["function"]!!.jsonPrimitive.content == "invitePlaceholderUserCreateFields" &&
                it["args"]!!.jsonArray[1].jsonObject["userId"]!!.jsonPrimitive.content == "id1" &&
                it["args"]!!.jsonArray[0].jsonObject["email"]!!.jsonPrimitive.content == "nia@x.test" &&
                it["args"]!!.jsonArray[0].jsonObject["dayRate"] != null
        }["args"]!!.jsonArray[0]
        val refusal = json(
            """{"function":"invitePlaceholderUserCreateFields","args":[$invitation,{"userId":"id1"}],"answer":{"ok":false,"errors":["missing_level"]}}""",
        )
        val s = setup(first = listOf(refusal))
        val result = s.adder.invite(session(), context(), invite(), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.RulesUnavailable, result)
        assertTrue(s.sink.batches.isEmpty())
        assertTrue(s.emails.sent.isEmpty())
    }

    @Test
    fun anInviteWritesTheInvitationPlaceholderAndClaimInOneBatchThenSendsTheEmail() = runTest {
        val s = setup()
        val result = s.adder.invite(session(), context(), invite(), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        assertTrue("every call is the rulebook's: ${s.engine.missed}", s.engine.missed.isEmpty())
        assertEquals(1, s.sink.batches.size)
        val ops = s.sink.batches.single().map { it as SinkOp.SetDoc }
        // The placeholder id comes first (`resolveInviteEmailClaim` found none to reuse), then the invitation's.
        assertEquals(listOf("invitations/id2", "users/id1", "organizations/org1/userEmails/nia@x.test"), ops.map { it.path })
        val invitation = ops[0].fields
        assertEquals("nia@x.test", invitation.text("email"))
        assertEquals("operative", invitation.text("role"))
        assertEquals("new_user", invitation.text("inviteType"))
        assertEquals(false, invitation["isUsed"])
        assertEquals("SERVER_TIME", invitation["createdAt"])
        assertEquals(listOf("m1"), invitation["assignedManagerUserIds"])
        assertEquals(150.0, (invitation["dayRate"] as Number).toDouble(), 0.0)
        assertFalse("the invitation never carries tax ids", invitation.containsKey("vatNumber"))
        val placeholder = ops[1].fields
        assertEquals("nia@x.test", placeholder.text("email"))
        assertEquals("org1", placeholder.text("organizationId"))
        assertEquals("operative", placeholder.text("role"))
        assertEquals(false, placeholder["passwordSet"])
        assertEquals(true, placeholder["isActive"])
        assertEquals(false, placeholder["isSuperAdmin"])
        assertEquals(true, placeholder["operativeMode"])
        assertEquals("m1", placeholder.text("assignedManagerUserId"))
        assertEquals("day", placeholder.text("payBasis"))
        assertEquals(25.0, (placeholder["annualLeaveDaysPerYear"] as Number).toDouble(), 0.0)
        assertEquals("SERVER_TIME", placeholder["createdAt"])
        assertEquals("SERVER_TIME", placeholder["updatedAt"])
        assertEquals("Electrician", placeholder.text("tradeTypePreset"))
        assertEquals("Electrician", invitation.text("tradeTypePreset"))
        assertEquals("a1", placeholder.text("lastModifiedBy") ?: placeholder.text("updatedBy"))
        assertEquals(mapOf("userId" to "id1"), ops[2].fields)
        assertEquals(listOf(Triple("org1", "nia@x.test", "id2")), s.emails.sent)
    }

    @Test
    fun aFailedSetUpEmailStillCreatesTheInvitationAndSaysWhy() = runTest {
        val s = setup()
        s.emails.problem = "the email service answered 500"
        val unsent = UnsentInvite("org1", "nia@x.test", "id2", "a1")
        assertEquals(AddUserResult.Created("the email service answered 500", unsent = unsent), s.adder.invite(session(), context(), invite(), nameConfirmed = false))
        assertEquals(1, s.sink.batches.size)

        // Sent again: the same invitation's email, with nothing written.
        s.emails.problem = null
        assertEquals(null, s.adder.resendSetupEmail(unsent))
        assertEquals(List(2) { Triple("org1", "nia@x.test", "id2") }, s.emails.sent)
        assertEquals(1, s.sink.batches.size)
    }

    @Test
    fun anEmailAlreadyInTheOrganisationIsRefusedAndNothingIsWritten() = runTest {
        val s = setup(users = listOf(StoredDocument("o1", JsonObject(operative - "id"))))
        val result = s.adder.invite(session(), context(), invite(email = "o1@x.test"), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Refused(EMAIL_ALREADY_USED), result)
        assertTrue(s.sink.written.isEmpty())
        assertTrue(s.emails.sent.isEmpty())
    }

    @Test
    fun theSameNameWarnsFirstAndAddAnywaySaves() = runTest {
        val s = setup()
        val warned = s.adder.invite(session(), context(), invite(firstName = "Olly").copy(surname = "Operative"), nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), warned is AddUserResult.SameName)
        assertEquals(listOf("o1"), (warned as AddUserResult.SameName).people.map { it.id })
        assertTrue(s.sink.written.isEmpty())
        val saved = s.adder.invite(session(), context(), invite(firstName = "Olly").copy(surname = "Operative"), nameConfirmed = true)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), saved)
    }

    // Somebody invited on the email a deleted person had (§11, 1.59.0; web's Add User).

    private val jane = json("""{"id":"old1","displayName":"Jane Smith","email":"nia@x.test","personIds":["old1","OLD2"],"deletedAtMs":5,"deletedBy":"a1"}""")
    private val janesRecord = StoredDocument("old1", json("""{"displayName":"Jane Smith","email":"nia@x.test"}"""))
    private val offer = FormerPersonOffer(listOf(jane), "TITLE", "Jane Smith used this email", "LINK", "SEPARATE")

    private fun formerRules(write: String? = """{"arrayUnion":{"formerUserIds":["old1","OLD2"]},"set":{"updatedBy":"a1","updatedFrom":"android"}}""", matches: String = "[$jane]", withEntries: String = matches) = listOfNotNull(
        """{"function":"parseFormerPersonDocument","args":["old1",${janesRecord.data}],"answer":$jane}""",
        // Asked without the Operatives entries first, and with them only when somebody matches.
        """{"function":"formerPeopleForEmail","args":[{"email":"Nia@X.test ","formerPeople":[$jane],"roster":${JsonArray(roster)}}],"answer":$matches}""",
        """{"function":"formerPeopleForEmail","args":[{"email":"Nia@X.test ","formerPeople":[$jane],"roster":${JsonArray(roster)},"operatives":[]}],"answer":$withEntries}""",
        """{"function":"formerPersonLinkOfferMessage","args":[[$jane]],"answer":"Jane Smith used this email"}""",
        """{"function":"FORMER_PERSON_LINK_TITLE","args":[],"answer":"TITLE"}""",
        """{"function":"FORMER_PERSON_LINK_ACTION","args":[],"answer":"LINK"}""",
        """{"function":"FORMER_PERSON_LINK_SKIP","args":[],"answer":"SEPARATE"}""",
        """{"function":"editOfMissingDocumentIsRefused","args":[{"isCreate":false,"exists":null,"code":"permission-denied"}],"answer":false}""",
        """{"function":"FORMER_PERSON_LINK_FAILED_NOTE","args":[],"answer":"NOTE"}""",
        write?.let { linkRule(it, roster) },
        linkRule("null", null),
    ).map(::json)

    /** The rule's saves (one, a list, or "null" for none) for exactly these people of the company; [people] null: they were not read whole. */
    private fun linkRule(answer: String, people: List<JsonObject>?, entries: String? = "[]") =
        """{"function":"formerPersonLinkSaves","args":[{"person":{"id":"id1"},"formerPeople":[$jane],"roster":${JsonArray(people.orEmpty())},"rosterUnread":${people == null || entries == null},"actorUserId":"a1","platform":"android"${if (entries == null) "" else ""","operatives":$entries"""}}],"answer":${if (answer.startsWith("[")) answer else listOfNotNull(answer.takeIf { it != "null" })}}"""

    private fun formerSetup(rules: List<JsonObject> = formerRules(), rows: PlannedRows = PlannedRows(listOf(janesRecord), fromCache = false, failedSources = 0)) =
        setup(first = rules).also { it.server.former = flowOf(rows) }

    private suspend fun Setup.press(former: FormerLink? = null, context: AddUserContext = context()) = adder.invite(session(), context, invite(), nameConfirmed = true, former = former)

    /** The link's own write: the only one on the person outside the invitation's batch. */
    private val Setup.links get() = sink.written.filter { "formerUserIds" in it.second }

    @Test
    fun aDeletedPersonsEmailIsAskedAboutBeforeAnythingIsWritten() = runTest {
        val s = formerSetup()
        assertEquals(s.engine.missed.toString(), AddUserResult.FormerPerson(offer), s.press())
        assertEquals("this company's list only", listOf("org1/deletedPeople"), s.server.listened)
        assertTrue(s.sink.written.isEmpty() && s.emails.sent.isEmpty())
    }

    /** One write, exactly the rulebook's, on the new person's own document, after the invitation; no booking is touched. */
    @Test
    fun linkingAddsTheOldIdsToTheNewPersonAfterTheInvitation() = runTest {
        val s = formerSetup()
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.press(FormerLink.Link(offer)))
        assertEquals(listOf("invitations/id2", "users/id1", "organizations/org1/userEmails/nia@x.test", "users/id1"), s.sink.written.map { it.first })
        assertEquals(
            mapOf("formerUserIds" to ArrayUnionMarker(listOf("old1", "OLD2")), "updatedBy" to "a1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            s.links.single().second,
        )
        assertEquals(1, s.emails.sent.size)
        assertEquals(
            "the open company's entries for the check, then its people and entries for the link, from the server",
            listOf("organizations/org1/operatives []", "users [(organizationId, org1)]", "organizations/org1", "organizations/org1/operatives []"), s.company.asked,
        )
    }

    /** An id a colleague goes by since is theirs: the rule is given every account, each its own row, also of somebody whose home is another company. */
    @Test
    fun anOldIdAColleagueGoesByNowIsLeftOut() = runTest {
        val here = json("""{"id":"c1","email":"cal@x.test","organizationId":"org1","formerUserIds":["OLD2"]}""")
        val sameEmail = json("""{"id":"c2","email":"cal@x.test","organizationId":"org1","sameEmailUserIds":["old2"]}""")
        val visitor = json("""{"id":"v1","email":"vic@x.test","organizationId":"org9","formerUserIds":["OLD2"]}""")
        val visiting = ServerRead.Found(json("""{"creatorUserId":"a1","members":{"a1":"admin","v1":"operative","gone":"operative"}}"""))
        val oneLeft = """{"arrayUnion":{"formerUserIds":["old1"]},"set":{"updatedBy":"a1","updatedFrom":"android"}}"""
        for ((listed, others) in listOf(listOf(here, sameEmail) to emptyList(), emptyList<JsonObject>() to listOf(visitor))) {
            val s = formerSetup(formerRules(write = null) + json(linkRule(oneLeft, roster + listed + others)))
            s.company.users = ServerRead.Found((roster + listed).map { StoredDocument(it["id"]!!.jsonPrimitive.content, it) })
            if (others.isNotEmpty()) {
                s.company.documents["organizations/org1"] = visiting
                others.forEach { s.company.documents["users/${it["id"]!!.jsonPrimitive.content}"] = ServerRead.Found(it) }
                // An entry whose document the server says is not there ("gone") is nobody's: the people are whole without it.
            }
            assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.press(FormerLink.Link(offer)))
            assertEquals(ArrayUnionMarker(listOf("old1")), s.links.single().second["formerUserIds"])
        }
    }

    /** 1.192.0: every Operatives entry goes to both rules as stored, with its document's own id. Not read: offered all the same, never linked. */
    @Test
    fun aColleaguesOperativesEntryIsGivenToTheRules() = runTest {
        val given = """[{"email":"cal@x.test","linkedUserId":"c1","id":"OLD2"},{"id":"P3"}]"""
        val oneLeft = """{"arrayUnion":{"formerUserIds":["old1"]},"set":{"updatedBy":"a1","updatedFrom":"android"}}"""
        val matching = """{"function":"formerPeopleForEmail","args":[{"email":"Nia@X.test ","formerPeople":[$jane],"roster":${JsonArray(roster)},"operatives":$given}],"answer":[$jane]}"""
        val s = formerSetup(formerRules(write = null) + json(linkRule(oneLeft, roster, given)) + json(matching))
        s.company.entries = ServerRead.Found(listOf(
            StoredDocument("OLD2", json("""{"id":"other","email":"cal@x.test","linkedUserId":"c1","firstName":"Cal"}""")), StoredDocument("P3", json("{}")),
        ))
        assertEquals(s.engine.missed.toString(), AddUserResult.FormerPerson(offer), s.press())
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.press(FormerLink.Link(offer)))
        assertEquals(ArrayUnionMarker(listOf("old1")), s.links.single().second["formerUserIds"])

        val unread = formerSetup(formerRules() + json(linkRule("null", roster, null)))
        unread.company.entries = ServerRead.Failed("unavailable", "offline")
        assertEquals(unread.engine.missed.toString(), AddUserResult.FormerPerson(offer), unread.press())
        assertEquals(unread.engine.missed.toString(), AddUserResult.Created(null, notLinked = UnlinkedRecords("id1", offer, "NOTE")), unread.press(FormerLink.Link(offer)))
        assertTrue(unread.links.isEmpty())
    }

    /** All of them are somebody's now: nothing to write, and nothing went wrong. */
    @Test
    fun whenEveryOldIdIsAColleaguesNothingIsWrittenAndNothingIsSaid() = runTest {
        val s = formerSetup(formerRules(write = "null"))
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.press(FormerLink.Link(offer)))
        assertTrue(s.links.isEmpty())
    }

    /** People not read whole from the server, one refused person among them: a colleague's id could not be left out, so nothing is linked and it is said. */
    @Test
    fun whenThePeopleAreNotReadWholeNothingIsLinkedAndItIsSaid() = runTest {
        val refused = ServerRead.Failed("permission-denied", "refused")
        val unavailable = ServerRead.Failed("unavailable", "offline")
        val named = ServerRead.Found(json("""{"creatorUserId":"a1","members":{"a1":"admin","v1":"operative"}}"""))
        val broken = mapOf<String, Company.() -> Unit>(
            "the list" to { users = unavailable },
            "the list refused" to { users = refused },
            "the company" to { documents["organizations/org1"] = unavailable },
            "no company" to { documents["organizations/org1"] = ServerRead.Found(null) },
            "the company refused" to { documents["organizations/org1"] = refused },
            "one person, no signal" to { documents["organizations/org1"] = named; documents["users/v1"] = unavailable },
            "one person refused" to { documents["organizations/org1"] = named; documents["users/v1"] = refused },
        )
        for ((what, breaks) in broken) {
            val s = formerSetup()
            val whole = s.company.users to s.company.documents.toMap()
            s.company.breaks()
            val added = s.press(FormerLink.Link(offer)) as AddUserResult.Created
            assertEquals("$what: ${s.engine.missed}", AddUserResult.Created(null, notLinked = UnlinkedRecords("id1", offer, "NOTE")), added)
            assertTrue(what, s.links.isEmpty())
            assertEquals("$what: the invitation and its email go all the same", 1 to 1, s.sink.batches.size to s.emails.sent.size)
            // Read whole on the next press: linked.
            s.company.users = whole.first
            s.company.documents.putAll(whole.second)
            assertNull(what, s.adder.linkOldRecords(session(), added.notLinked!!))
            assertEquals(what, 1, s.links.size)
        }
    }

    @Test
    fun keptSeparateNothingIsLinked() = runTest {
        val s = formerSetup()
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.press(FormerLink.KeepSeparate))
        assertTrue(s.links.isEmpty())
        assertEquals(1, s.sink.batches.size)
    }

    /** The person is added whatever becomes of the link, the email goes, and the page says what is left to do. */
    @Test
    fun aLinkThatDidNotFinishIsToldWithTheSuccessAndCanBePressedAgain() = runTest {
        val s = formerSetup()
        // Only the link is refused: the invitation's batch and the pay are saved.
        s.sink.onUpdate = { path -> s.sink.answerAtOnce = if (path == "users/id1" && s.sink.batches.isNotEmpty()) Result.failure(Refusal("permission-denied")) else Result.success(Unit) }
        val refused = s.press(FormerLink.Link(offer)) as AddUserResult.Created
        assertEquals("the rulebook's words", UnlinkedRecords("id1", offer, "NOTE"), refused.notLinked)
        assertEquals(null, refused.notSaved)
        assertEquals("the invitation's email goes all the same", 1, s.emails.sent.size)

        // No answer in time: it may still arrive, so it is not said to have failed.
        s.sink.onUpdate = null
        s.sink.answerAtOnce = null
        val unsure = s.adder.linkOldRecords(session(), refused.notLinked!!)!!
        assertEquals(UserAdder.NOT_CONFIRMED_MESSAGE, unsure.why)

        s.online.value = false
        assertEquals("offline nothing is sent", unsure, s.adder.linkOldRecords(session(), unsure))
        s.online.value = true
        s.sink.answerAtOnce = Result.success(Unit)
        assertNull(s.adder.linkOldRecords(session(), unsure))
        // The same ids each time, added to the list: a second one changes nothing. Nobody is invited twice.
        assertEquals(listOf("users/id1"), s.links.map { it.first }.distinct())
        assertEquals(List(3) { ArrayUnionMarker(listOf("old1", "OLD2")) }, s.links.map { it.second["formerUserIds"] })
        assertEquals(1, s.sink.batches.size)
    }

    /** 1.196.1: many old ids go in several saves, each after the one before; the first that is refused ends it, and what is linked stays. */
    @Test
    fun manyOldIdsGoInSeveralSavesAndARefusedOneEndsThem() = runTest {
        fun save(vararg ids: String) = """{"arrayUnion":{"formerUserIds":[${ids.joinToString(",") { "\"$it\"" }}]},"set":{"updatedBy":"a1","updatedFrom":"android"}}"""
        val three = "[${save("old1", "OLD2")},${save("old3")},${save("old4")}]"
        suspend fun linked(refusedFrom: Int): Pair<UnlinkedRecords?, List<Any?>> {
            val s = formerSetup(formerRules(write = three))
            s.sink.onUpdate = { path -> s.sink.answerAtOnce = if (path == "users/id1" && s.sink.batches.isNotEmpty() && s.links.size >= refusedFrom) Result.failure(Refusal("permission-denied")) else Result.success(Unit) }
            val added = s.press(FormerLink.Link(offer)) as AddUserResult.Created
            assertEquals(s.engine.missed.toString(), 1, s.sink.batches.size)
            return added.notLinked to s.links.map { it.second["formerUserIds"] }
        }
        val all = listOf(ArrayUnionMarker(listOf("old1", "OLD2")), ArrayUnionMarker(listOf("old3")), ArrayUnionMarker(listOf("old4")))
        assertEquals(null to all, linked(refusedFrom = 99))
        val (note, sent) = linked(refusedFrom = 1)
        assertEquals(UnlinkedRecords("id1", offer, "NOTE"), note)
        assertEquals("the third is not sent", all.take(2), sent)
    }

    /** Another company opened (or signed out) once the invitation is on its way: the old records are linked and the email goes all the same. */
    @Test
    fun leavingTheCompanyAfterTheInvitationStopsNothing() = runTest {
        val s = formerSetup()
        var result: AddUserResult? = null
        s.sink.answerAtOnce = null
        val adding = launch { result = s.press(FormerLink.Link(offer)) }
        runCurrent()
        assertEquals(s.engine.missed.toString(), 1, s.sink.batches.size)
        assertTrue(s.links.isEmpty())
        adding.cancel()
        s.sink.answerAtOnce = Result.success(Unit)
        s.sink.finish!!(null)
        adding.join()
        assertEquals(AddUserResult.Created(null), result)
        assertEquals(1, s.links.size)
        assertEquals(1, s.emails.sent.size)

        // "Link again": its answer is heard all the same.
        var still: UnlinkedRecords? = null
        s.sink.answerAtOnce = null
        val again = launch { still = s.adder.linkOldRecords(session(), UnlinkedRecords("id1", offer, "NOTE")) }
        runCurrent()
        assertEquals(2, s.links.size)
        again.cancel()
        s.sink.finish!!(Refusal("permission-denied"))
        again.join()
        assertEquals("NOTE", still?.why)
    }

    @Test
    fun withoutAnAnswerForTheLinkThePersonIsAddedAndItIsSaid() = runTest {
        val s = formerSetup(formerRules(write = null))
        assertEquals("the rulebook's note, which it does give", UnlinkedRecords("id1", offer, "NOTE"), (s.press(FormerLink.Link(offer)) as AddUserResult.Created).notLinked)
        assertTrue(s.links.isEmpty())
        // Not even the words: "Couldn't load the rules".
        val wordless = formerSetup(formerRules().filter { it["function"] != JsonPrimitive("FORMER_PERSON_LINK_FAILED_NOTE") })
        wordless.company.users = ServerRead.Failed(null, "offline")
        assertEquals(UserAdder.RULES_MESSAGE, (wordless.press(FormerLink.Link(offer)) as AddUserResult.Created).notLinked?.why)
    }

    /** No answer to who had the email: nothing is guessed and nothing is written. */
    @Test
    fun withoutAnAnswerForTheOfferNothingIsWritten() = runTest {
        for (missing in listOf("parseFormerPersonDocument", "formerPeopleForEmail", "formerPersonLinkOfferMessage", "FORMER_PERSON_LINK_TITLE")) {
            val s = formerSetup(formerRules().filter { it["function"] != JsonPrimitive(missing) })
            assertEquals(missing, AddUserResult.RulesUnavailable, s.press())
            assertTrue(missing, s.sink.written.isEmpty())
        }
    }

    /** As web: a list that cannot be read never holds up an invitation, and nobody but an admin is asked. */
    @Test
    fun nobodyIsAskedAboutWithoutAListOrAMatchOrAnAdmin() = runTest {
        val refused = formerSetup(rows = PlannedRows(emptyList(), fromCache = true, failedSources = 1, refused = true))
        val nobody = formerSetup(formerRules(matches = "[]"))
        for (s in listOf(refused, nobody)) assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.press())
        assertEquals("nobody waits for the Operatives list without a match", emptyList<String>(), nobody.company.asked)
        val colleagues = formerSetup(formerRules(withEntries = "[]"))
        assertEquals("every old id is a colleague's entry", AddUserResult.Created(null), colleagues.press())
        assertEquals(listOf("organizations/org1/operatives []"), colleagues.company.asked)
        val silent = formerSetup().also { it.server.former = flow { kotlinx.coroutines.awaitCancellation() } }
        assertEquals("the server did not say in time", AddUserResult.Created(null), silent.press())
        val manager = formerSetup()
        manager.press(context = context(admin = false))
        assertTrue(manager.server.listened.isEmpty())
        // A manager's own answer is not taken either: the security rules would refuse the write.
        manager.press(FormerLink.Link(offer), context(admin = false))
        assertTrue(manager.links.isEmpty())
    }

    @Test
    fun aSelfEmployedInviteWithNoRateIsRefusedUnderTheRateField() = runTest {
        val s = setup()
        val result = s.adder.invite(session(), context(), invite(dayRate = null), nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), result is AddUserResult.Refused && result.rateField)
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun anOperativeWithNoLineManagerIsRefused() = runTest {
        val s = setup()
        val result = s.adder.invite(session(), context(), invite(lineManagers = emptyList()), nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), result is AddUserResult.Refused && !result.rateField)
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun aManagerMayInviteOnlyAnOperative() = runTest {
        val s = setup()
        val managerToggles = operativeToggles + mapOf("operativeMode" to false, "manager" to true)
        val result = s.adder.invite(session("manager"), context(admin = false), invite(level = "manager", toggles = managerToggles), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Refused(UserAdder.OPERATIVES_ONLY_MESSAGE), result)
        assertTrue(s.sink.written.isEmpty())
    }

    @Test
    fun withPrivatePayTheRateGoesToThePayProfileAfterThePlaceholder() = runTest {
        val s = setup()
        val result = s.adder.invite(session(), context(privatePay = true), invite(), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        assertEquals(2, s.sink.batches.size)
        val placeholder = (s.sink.batches[0][1] as SinkOp.SetDoc).fields
        assertFalse(placeholder.containsKey("dayRate"))
        val pay = s.sink.batches[1].single() as SinkOp.SetDoc
        assertEquals("organizations/org1/payProfiles/id1", pay.path)
        assertTrue(pay.merge)
        assertEquals(150.0, (pay.fields["dayRate"] as Number).toDouble(), 0.0)
    }

    private val storedGhost = json("""{"id":"g1","firstName":"Gus","surname":"Ghost","organizationId":"org1","ghost":true,"inviteEmailHint":"old@x.test"}""")

    /** `ghostUpgradeRefusal` and `ghostUpgradeWrites` for [storedGhost], as web's builder answers them (GhostUpgradeRulesTest runs the real one). */
    private fun upgradeAnswers(refusal: String = "null") = listOf(
        """{"function":"ghostUpgradeRefusal","args":[$admin,$storedGhost,"Nia@X.test "],"answer":$refusal}""",
        """{"function":"GHOST_UPGRADE_REFUSAL_MESSAGES","args":[],"answer":{"email_invalid":"NOT AN EMAIL"}}""",
        """{"function":"ghostUpgradeWrites","args":[{"viewer":$admin,"organizationId":"org1","ghostId":"g1","ghost":$storedGhost,"email":"Nia@X.test ","invitationId":"id1","invitedBy":"a1","now":null,"actorUserId":"a1","platform":"android"}],
            "answer":{"user":{"path":"users/g1","set":{"email":"nia@x.test","updatedBy":"a1","updatedFrom":"android"},"remove":["inviteEmailHint"]},
            "invitation":{"path":"invitations/id1","fields":{"email":"nia@x.test","organizationId":"org1","role":"operative","createdAt":null}},
            "claim":{"path":"organizations/org1/userEmails/nia@x.test","fields":{"userId":"g1"}}}}""",
    ).map(::json)

    @Test
    fun appAccessWritesTheEmailInvitationAndClaimInOneBatchThenSendsTheEmail() = runTest {
        val s = setup(first = upgradeAnswers())
        val result = s.adder.giveAppAccess(session(), storedGhost, "Nia@X.test ")
        assertEquals(s.engine.missed.toString(), AppAccessResult.Given("nia@x.test", null, UnsentInvite("org1", "nia@x.test", "id1", "a1")), result)
        val ops = s.sink.batches.single()
        assertEquals(listOf("users/g1", "invitations/id1", "organizations/org1/userEmails/nia@x.test"), ops.map { it.path })
        assertEquals(
            mapOf("email" to "nia@x.test", "updatedBy" to "a1", "updatedFrom" to "android", "inviteEmailHint" to "DELETE", "updatedAt" to "SERVER_TIME"),
            (ops[0] as SinkOp.UpdateDoc).fields,
        )
        assertEquals("SERVER_TIME", (ops[1] as SinkOp.SetDoc).fields["createdAt"])
        assertEquals(mapOf("userId" to "g1"), (ops[2] as SinkOp.SetDoc).fields)
        assertEquals(listOf(Triple("org1", "nia@x.test", "id1")), s.emails.sent)
    }

    /** The box closed, the page opened again and Send pressed again while the first is on its way: one invitation, one email. */
    @Test
    fun appAccessAskedForAgainMeanwhileIsTheFirstOnesAnswer() = runTest {
        val s = setup(first = upgradeAnswers())
        s.emails.hold = CompletableDeferred()
        val passedOn = mutableListOf<String>()
        val first = async { s.adder.giveAppAccess(session(), storedGhost, "Nia@X.test ") { passedOn += "first" } }
        runCurrent()
        val second = async { s.adder.giveAppAccess(session(), storedGhost, "Nia@X.test ") { passedOn += "second" } }
        runCurrent()
        assertEquals("both still wait for the one email", listOf(false, false), listOf(first.isCompleted, second.isCompleted))
        s.emails.hold!!.complete(Unit)
        val given = AppAccessResult.Given("nia@x.test", null, UnsentInvite("org1", "nia@x.test", "id1", "a1"))
        assertEquals(s.engine.missed.toString(), listOf(given, given), listOf(first.await(), second.await()))
        assertEquals("the last to ask tells it", listOf("first"), passedOn)
        assertEquals(1, s.sink.batches.size)
        assertEquals(listOf(Triple("org1", "nia@x.test", "id1")), s.emails.sent)
    }

    /** Asked again with another email while the first is on its way: once that one is refused, this one is sent, not told its refusal. */
    @Test
    fun appAccessAskedForWithAnotherEmailIsSentOnceTheFirstIsRefused() = runTest {
        val taken = "o1@x.test"
        val s = setup(
            users = listOf(StoredDocument("o1", JsonObject(operative - "id"))),
            first = upgradeAnswers() + json("""{"function":"ghostUpgradeRefusal","args":[$admin,$storedGhost,"$taken"],"answer":null}"""),
        )
        s.server.hold = CompletableDeferred()
        val passedOn = mutableListOf<Int>()
        val asked = listOf(taken, "Nia@X.test ", taken).mapIndexed { ask, email -> async { s.adder.giveAppAccess(session(), storedGhost, email) { passedOn += ask } }.also { runCurrent() } }
        assertEquals(listOf(false, false, false), asked.map { it.isCompleted })
        s.server.hold!!.complete(Unit)
        val refused = AppAccessResult.Refused(EMAIL_ALREADY_USED)
        val given = AppAccessResult.Given("nia@x.test", null, UnsentInvite("org1", "nia@x.test", "id1", "a1"))
        assertEquals(s.engine.missed.toString(), listOf(refused, given, refused), asked.awaitAll())
        assertEquals("the first one's refusal is the third one's to tell; the second has its own answer", listOf(0), passedOn)
        assertEquals(1, s.sink.batches.size)
        assertEquals(listOf(Triple("org1", "nia@x.test", "id1")), s.emails.sent)
    }

    /** The first one given, or not confirmed (it may still arrive): another email never goes beside it, or the person is invited twice. */
    @Test
    fun appAccessWithAnotherEmailIsNotSentBesideOneThatWentOrMayHave() = runTest {
        for (confirmed in listOf(true, false)) {
            val s = setup(first = upgradeAnswers())
            if (!confirmed) s.sink.answerAtOnce = null
            s.server.hold = CompletableDeferred()
            val asked = listOf("Nia@X.test ", "other@x.test").map { email -> async { s.adder.giveAppAccess(session(), storedGhost, email) }.also { runCurrent() } }
            s.server.hold!!.complete(Unit)
            val first = if (confirmed) AppAccessResult.Given("nia@x.test", null, UnsentInvite("org1", "nia@x.test", "id1", "a1")) else AppAccessResult.Refused(UserAdder.NOT_CONFIRMED_MESSAGE)
            assertEquals("confirmed $confirmed: ${s.engine.missed}", listOf(first, first), asked.awaitAll())
            assertEquals(1, s.sink.batches.size)
        }
    }

    @Test
    fun appAccessTheRulebookRefusesOrWithNoAnswerWritesNothing() = runTest {
        val refused = setup(first = upgradeAnswers(refusal = "\"email_invalid\""))
        assertEquals(AppAccessResult.Refused("NOT AN EMAIL"), refused.adder.giveAppAccess(session(), storedGhost, "Nia@X.test "))
        val silent = setup()
        assertEquals(AppAccessResult.RulesUnavailable, silent.adder.giveAppAccess(session(), storedGhost, "Nia@X.test "))
        val offline = setup(first = upgradeAnswers())
        offline.online.value = false
        assertEquals(AppAccessResult.Offline, offline.adder.giveAppAccess(session(), storedGhost, "Nia@X.test "))
        listOf(refused, silent, offline).forEach { assertTrue(it.sink.written.isEmpty() && it.sink.batches.isEmpty() && it.emails.sent.isEmpty()) }
    }

    @Test
    fun appAccessForAnEmailInUseIsRefused() = runTest {
        // `resolveInviteEmailClaim` for an email somebody already uses here (canned for the invite test's o1@x.test).
        val email = "o1@x.test"
        val s = setup(
            users = listOf(StoredDocument("o1", JsonObject(operative - "id"))),
            first = listOf(json("""{"function":"ghostUpgradeRefusal","args":[$admin,$storedGhost,"$email"],"answer":null}""")),
        )
        assertEquals(s.engine.missed.toString(), AppAccessResult.Refused(EMAIL_ALREADY_USED), s.adder.giveAppAccess(session(), storedGhost, email))
        assertTrue(s.sink.batches.isEmpty())
    }

    @Test
    fun offlineWritesNothing() = runTest {
        val s = setup()
        s.online.value = false
        assertEquals(AddUserResult.Offline, s.adder.invite(session(), context(), invite(), nameConfirmed = false))
        assertTrue(s.sink.written.isEmpty())
    }

    private val ghost = NewGhost(id = "id1", firstName = "Gus", surname = "Ghost", payBasis = "day", rate = 180.0, lineManagerIds = listOf("m1"), leave = leave)

    @Test
    fun aGhostIsTheRulebooksUsersDocument() = runTest {
        val s = setup()
        val result = s.adder.createGhost(session(), context(), ghost, nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        val (path, written) = s.sink.committed.single().single()
        val fields = written!!
        assertEquals("users/id1", path)
        assertTrue(s.sink.sets.isEmpty())
        assertEquals(true, fields["ghost"])
        assertEquals("", fields["email"])
        assertEquals("operative", fields["role"])
        assertEquals(180.0, (fields["dayRate"] as Number).toDouble(), 0.0)
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertTrue(s.emails.sent.isEmpty())
    }

    @Test
    fun withPrivatePayAGhostsPayGoesToItsPayProfileAfterTheUser() = runTest {
        val s = setup()
        s.sink.onUpdate = { assertEquals("the person first", listOf("users/id1"), s.paths()) }
        val result = s.adder.createGhost(session(), context(privatePay = true), ghost, nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        assertEquals(listOf("users/id1", "organizations/org1/payProfiles/id1"), s.paths())
        assertNull(s.sink.committed.single().single().second!!["dayRate"])
    }

    @Test
    fun aGhostWithNoLineManagerIsRefused() = runTest {
        val s = setup()
        val result = s.adder.createGhost(session(), context(), ghost.copy(lineManagerIds = emptyList()), nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), result is AddUserResult.Refused)
        assertTrue(s.sink.written.isEmpty() && s.sink.transactionRuns == 0)
    }

    @Test
    fun anOperativeOrManagerWithNoTradeIsRefusedBeforeAnythingIsRead() = runTest {
        val s = setup()
        val result = s.adder.invite(session(), context(), invite(trade = ""), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Refused("Trade is required."), result)
        assertTrue(s.sink.written.isEmpty())
        assertTrue(s.emails.sent.isEmpty())
    }

    private val other = json("""{"id":"a2","email":"a2@x.test","firstName":"Abe","surname":"Admin","organizationId":"org1","role":"admin","adminAccess":true,"isActive":true,"passwordSet":true}""")

    @Test
    fun anAddedGhostTellsTheOtherAdmins() = runTest {
        val s = setup()
        val result = s.adder.createGhost(session(), context(people = roster + other), ghost, nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        val row = s.notices.rows.single()
        assertEquals(JsonPrimitive("a2"), row["userId"])
        assertEquals(JsonPrimitive("operative_created"), row["type"])
        assertEquals(JsonPrimitive("Gus Ghost was added as an operative."), row["message"])
        assertEquals(JsonPrimitive("id1"), row["relatedId"])
    }

    private suspend fun Setup.addGhost(ghost: NewGhost = this@UserAdderTest.ghost, people: List<JsonObject> = roster + other, privatePay: Boolean = false) =
        adder.createGhost(session(), context(people = people, privatePay = privatePay), ghost, nameConfirmed = false)

    /** What was written: the ghost, in its transaction, and what followed. */
    private fun Setup.paths() = sink.committed.flatten().map { it.first } + sink.sets.map { it.first }

    private val pay = "organizations/org1/payProfiles/id1"

    /** The rulebook's canned plans of the ghost: with its pay on a pay profile, or on its own document. */
    private fun ghostPlan(privatePay: Boolean): JsonObject = canned.map { it.jsonObject }.first {
        it["function"]!!.jsonPrimitive.content == "ghostCreateWrites" && it["args"]!!.jsonArray[0].jsonObject["privatePay"] == JsonPrimitive(privatePay)
    }

    /** With private pay, and [other] among the people. */
    private fun privateSetup(signalBack: (suspend (uid: String) -> Boolean)? = null): Setup {
        val plan = ghostPlan(privatePay = true)
        val input = JsonObject(plan["args"]!!.jsonArray[0].jsonObject + ("roster" to JsonArray(roster + other)))
        return setup(first = listOf(JsonObject(plan + ("args" to JsonArray(listOf(input))))), signalBack = signalBack)
    }

    /** A slow signal: no answer in time, and the button is pressed again. It is one ghost, told of once. */
    @Test
    fun aGhostWhoseAnswerWasLostIsNeverMadeTwice() = runTest {
        val s = setup()
        s.sink.holdTransactions = true
        assertEquals(UserAdder.GHOST_UNCONFIRMED_MESSAGE, (s.addGhost() as AddUserResult.Unconfirmed).message)
        s.sink.holdTransactions = false
        // The list shows the first try already, from this phone: nobody else has this name.
        val shown = json("""{"id":"id1","email":"","firstName":"Gus","surname":"Ghost","organizationId":"org1","role":"operative","ghost":true,"isActive":true}""")
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.addGhost(people = roster + other + shown))
        // The first try gets through only now, after a colleague changed them: it leaves them as they are.
        s.sink.docs["users/id1"] = JsonObject(ghostFields + ("mobileNumber" to JsonPrimitive("07700900123")))
        s.sink.heldTransaction!!()
        assertEquals(listOf("users/id1"), s.paths())
        assertEquals(JsonPrimitive("07700900123"), s.sink.docs.getValue("users/id1")["mobileNumber"])
        assertEquals(1, s.notices.rows.size)
    }

    /**
     * Known issue 1642: the first press was stored, its answer lost, and a colleague changed the ghost before the second press.
     * Nothing is written over them, and the page says that what is stored is not all as asked. Fails without the fix: the second
     * press wrote the whole person again.
     */
    @Test
    fun aGhostAColleagueChangedIsNotWrittenOverByTheSecondPress() = runTest {
        val s = privateSetup()
        val first = ghostPlan(privatePay = true)["answer"]!!.jsonObject.getValue("user").jsonObject.getValue("fields").jsonObject
        s.sink.holdTransactions = true
        assertTrue(s.addGhost(privatePay = true) is AddUserResult.Unconfirmed)
        s.sink.holdTransactions = false
        val changed = JsonObject(first + ("surname" to JsonPrimitive("Goose")))
        s.sink.docs["users/id1"] = changed
        val result = s.addGhost(privatePay = true) as AddUserResult.Created
        assertEquals(UserAdder.GHOST_EARLIER_SAVED_MESSAGE to "${first.getValue("firstName").jsonPrimitive.content} Goose", result.notSaved to result.savedAs)
        assertEquals(changed, s.sink.docs["users/id1"])
        assertEquals("the pay still follows", listOf(pay), s.paths())
    }

    /** No signal while it is sent: the phone says that it is not confirmed, and the next press adds the same ghost, once. */
    @Test
    fun aGhostSentWithoutASignalIsAddedByTheNextPress() = runTest {
        val s = privateSetup()
        s.sink.transactionErrors += Refusal("unavailable")
        s.sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        assertEquals(UserAdder.GHOST_UNCONFIRMED_MESSAGE, (s.addGhost(privatePay = true) as AddUserResult.Unconfirmed).message)
        assertEquals(emptyList<String>(), s.paths())
        assertEquals(AddUserResult.Created(null), s.addGhost(privatePay = true))
        assertEquals(listOf("users/id1", pay), s.paths())
        assertEquals(1, s.notices.rows.size)
    }

    /**
     * Stored, and every answer lost, the look's too: looked for once more when the signal is back, and the pay and the word to the
     * admins follow by themselves. Not there: that is said. Somebody else signed in by then: nothing is asked or written as them.
     */
    @Test
    fun aGhostWhoseEveryAnswerWasLostIsLookedForWhenTheSignalIsBack() = runTest {
        val stored = ghostPlan(privatePay = true)["answer"]!!.jsonObject.getValue("user").jsonObject.getValue("fields").jsonObject
        for (case in listOf("there", "not there", "signed out")) {
            val signal = CompletableDeferred<Unit>()
            val asked = mutableListOf<String>()
            val s = privateSetup { uid -> asked += uid; signal.await(); case != "signed out" }
            s.sink.transactionErrors += Refusal("unavailable")
            s.sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
            val waiting = s.addGhost(privatePay = true) as AddUserResult.Unconfirmed
            assertEquals(case, emptyList<String>(), s.paths())
            assertEquals(case, listOf("a1"), asked)
            s.sink.serverSays = null
            if (case != "not there") s.sink.onServer["users/id1"] = stored
            signal.complete(Unit)
            assertEquals("$case: with nobody waiting", if (case == "there") listOf(pay) else emptyList(), s.paths())
            assertEquals(case, if (case == "there") 1 else 0, s.notices.rows.size)
            assertEquals(case, if (case == "signed out") 1 else 2, s.sink.looked.size)
            val late = when (case) {
                "there" -> AddUserResult.Created(null)
                "not there" -> AddUserResult.Failed(UserAdder.GHOST_NOT_ADDED_MESSAGE)
                else -> null
            }
            assertEquals(case, late, waiting.later())
        }
    }

    /** The company is left while the ghost is sent: what came of it is still answered, so that the app can say it. */
    @Test
    fun aGhostIsFollowedToItsAnswerWhenTheCompanyIsLeft() = runTest {
        val s = setup()
        s.sink.holdTransactions = true
        s.sink.transactionErrors += Refusal("unavailable")
        var result: AddUserResult? = null
        val adding = launch { result = s.addGhost() }
        runCurrent()
        adding.cancel()
        s.sink.heldTransaction!!()
        runCurrent()
        assertEquals(AddUserResult.Failed(UserAdder.GHOST_NOT_ADDED_MESSAGE), result)
    }

    /** The answer comes after the wait: the pay and the word to the admins follow by themselves, and the form hears of it. */
    @Test
    fun aGhostsLateAnswerBringsItsPayAndTheNotice() = runTest {
        val s = privateSetup()
        s.sink.holdTransactions = true
        val waiting = s.addGhost(privatePay = true) as AddUserResult.Unconfirmed
        assertEquals(emptyList<String>(), s.paths())
        s.sink.heldTransaction!!()
        assertEquals("with nobody waiting", listOf("users/id1", pay), s.paths())
        assertEquals(1, s.notices.rows.size)
        assertEquals(AddUserResult.Created(null), waiting.later())
        // Pressed again without having seen it: that answer, and nothing is written.
        assertEquals(AddUserResult.Created(null), s.addGhost(privatePay = true))
        assertEquals(listOf("users/id1", pay), s.paths())
        assertEquals(1, s.notices.rows.size)
    }

    /** A second send the rules refuse, of a ghost the server has: added. With other details there, that is said. */
    @Test
    fun aRefusedGhostIsLookedForInTheCompanysPeople() = runTest {
        val s = setup()
        val stored = ghostPlan(privatePay = false)["answer"]!!.jsonObject.getValue("user").jsonObject.getValue("fields").jsonObject
        s.sink.transactionErrors += listOf(Refusal("permission-denied"), Refusal("permission-denied"))
        s.sink.onServer["users/id1"] = stored
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.addGhost())
        assertEquals(listOf("users/id1" to LookBy("organizationId", "org1")), s.sink.looked)
        s.sink.onServer["users/id1"] = JsonObject(stored + ("surname" to JsonPrimitive("Goose")))
        // Whoever the server has is who was added, not the name on the form now.
        val first = stored.getValue("firstName").jsonPrimitive.content
        assertEquals(AddUserResult.Created(null, UserAdder.GHOST_EARLIER_SAVED_MESSAGE, savedAs = "$first Goose"), s.addGhost())
    }

    /** The rulebook's answers for the ghost, and for it with [draft] over its draft and [fields] over its document. */
    private fun changedGhostSetup(draft: JsonObject, fields: JsonObject): Setup {
        val plan = ghostPlan(privatePay = false)
        val input = plan["args"]!!.jsonArray[0].jsonObject
        val asked = JsonObject(input.getValue("draft").jsonObject + draft)
        val user = plan["answer"]!!.jsonObject.getValue("user").jsonObject
        val document = JsonObject(user + ("fields" to JsonObject(user.getValue("fields").jsonObject + fields)))
        val allowed = canned.map { it.jsonObject }.first { it["function"]!!.jsonPrimitive.content == "ghostCreateError" && it["args"]!!.jsonArray[0] == input["draft"] && it["answer"] is JsonNull }
        return setup(first = listOf(
            JsonObject(allowed + ("args" to JsonArray(listOf(asked, allowed["args"]!!.jsonArray[1])))),
            JsonObject(plan + ("args" to JsonArray(listOf(JsonObject(input + ("draft" to asked))))) + ("answer" to JsonObject(plan["answer"]!!.jsonObject + ("user" to document)))),
        ))
    }

    private suspend fun Setup.addAlone(ghost: NewGhost) = adder.createGhost(session(), context(), ghost, nameConfirmed = false)

    /** The ghost's own document as the rulebook's canned plan has it. */
    private val ghostFields: JsonObject get() = ghostPlan(privatePay = false)["answer"]!!.jsonObject.getValue("user").jsonObject.getValue("fields").jsonObject

    /** Presses with [first], whose answer is lost, then with [second]. The first is stored: its yes comes late, or ([refused]: a manager's second write of one ghost) the server has it as [refused]. */
    private suspend fun Setup.changedAfterALostAnswer(first: NewGhost, second: NewGhost, refused: JsonObject?): AddUserResult {
        sink.holdTransactions = true
        assertTrue(engine.missed.toString(), addAlone(first) is AddUserResult.Unconfirmed)
        sink.holdTransactions = false
        if (refused == null) sink.heldTransaction!!()
        else {
            sink.onServer["users/id1"] = refused
            sink.transactionErrors += Refusal("permission-denied")
        }
        return addAlone(second).also { assertEquals(emptyList<String>(), engine.missed) }
    }

    private val earlier = AddUserResult.Created(null, UserAdder.GHOST_EARLIER_SAVED_MESSAGE)

    /** The first try was saved after all, and the second asked for one more line manager: that one is not saved, and it is said. */
    @Test
    fun aLineManagerAddedAfterALostAnswerIsNotLostWithoutAWord() = runTest {
        val two = ghost.copy(lineManagerIds = listOf("m1", "m2"))
        fun setup() = changedGhostSetup(json("""{"lineManagerIds":["m1","m2"]}"""), json("""{"assignedManagerUserIds":["m1","m2"]}"""))
        assertEquals("answered late", earlier, setup().changedAfterALostAnswer(ghost, two, refused = null))
        assertEquals("refused", earlier, setup().changedAfterALostAnswer(ghost, two, refused = ghostFields))
    }

    /** A trade cleared before the second press is still on the ghost that was stored. */
    @Test
    fun aTradeClearedAfterALostAnswerIsNotKeptWithoutAWord() = runTest {
        val trade = json("""{"tradeTypePreset":"Electrician"}""")
        val withTrade = ghost.copy(tradeTypePreset = "Electrician")
        fun setup() = changedGhostSetup(trade, trade)
        assertEquals("answered late", earlier, setup().changedAfterALostAnswer(withTrade, ghost, refused = null))
        assertEquals("refused", earlier, setup().changedAfterALostAnswer(withTrade, ghost, refused = JsonObject(ghostFields + trade)))
        assertEquals("the same again: nothing to say", AddUserResult.Created(null), setup().changedAfterALostAnswer(withTrade, withTrade, refused = null))
    }

    @Test
    fun aGhostTheServerDoesNotHaveIsNotAddedAndTheNextTryIsTheSameOne() = runTest {
        val s = privateSetup()
        s.sink.transactionErrors += Refusal("permission-denied")
        assertEquals(AddUserResult.Failed(UserAdder.GHOST_NOT_ADDED_MESSAGE), s.addGhost(privatePay = true))
        assertTrue(s.notices.rows.isEmpty())
        assertEquals(AddUserResult.Created(null), s.addGhost(privatePay = true))
        assertEquals(listOf("users/id1", pay), s.paths())
        assertEquals(1, s.notices.rows.size)
    }

    @Test
    fun aGhostsRefusedPayIsToldWithTheSuccessAndTriedOnce() = runTest {
        val s = privateSetup()
        s.sink.onUpdate = { path -> if (path == pay) s.sink.answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = s.addGhost(privatePay = true) as AddUserResult.Created
        assertEquals(UserAdder.PAY_NOT_SAVED_NOTE, result.notSaved)
        assertEquals(listOf("users/id1", pay), s.paths())
        assertEquals(1, s.notices.rows.size)
    }

    /** A ghost has no VAT or UTR number to check: only the pay is named. */
    @Test
    fun aGhostsPayWithoutAnAnswerIsNotCalledRefused() = runTest {
        val s = privateSetup()
        s.sink.onUpdate = { path -> if (path == pay) s.sink.answerAtOnce = null }
        assertEquals(AddUserResult.Created(null, UserAdder.PAY_UNCONFIRMED_NOTE), s.addGhost(privatePay = true))
    }

    @Test
    fun invitesCanBeSwitchedOff() = runTest {
        val s = setup(invitesOn = false)
        assertEquals(AddUserResult.Refused(UserAdder.INVITES_OFF_MESSAGE), s.adder.invite(session(), context(), invite(), nameConfirmed = false))
        assertTrue(s.sink.written.isEmpty())
        assertTrue(s.emails.sent.isEmpty())
    }

    @Test
    fun aManagerWithoutTheOperativesPermissionMayNotInvite() = runTest {
        val s = setup()
        val result = s.adder.invite(session("manager"), context(admin = false, operatives = false), invite(), nameConfirmed = false)
        assertEquals(AddUserResult.Refused(UserAdder.NOT_ALLOWED_MESSAGE), result)
        assertTrue(s.sink.written.isEmpty())
    }

    // An invitation the server answers only after the wait.

    /** The rulebook's answers for [invite] with a VAT number, with one admin to tell. */
    private fun lateRules() = listOf(
        json("""{"function":"sensitiveProfileDocPath","args":["id1"],"answer":"users/id1/sensitive/private"}"""),
        json("""{"function":"sensitiveProfileWriteFields","args":[{"utrNumber":"","vatNumber":"GB1","updatedByUserId":"a1"}],"answer":{"ok":true,"fields":{"vatNumber":"GB1"}}}"""),
        json("""{"function":"editOfMissingDocumentIsRefused","args":[{"isCreate":false,"exists":null,"code":"permission-denied"}],"answer":false}"""),
        canned.map { it.jsonObject }.first {
            it["function"] == JsonPrimitive("operativeCreatedNotices") && it["args"]!!.jsonArray[0] == json("""{"id":"id1","firstName":"Nia","surname":"New","email":"nia@x.test"}""")
        }.let { JsonObject(it + ("answer" to JsonArray(listOf(json("""{"userId":"a2"}"""))))) },
    )

    /** Presses Add with no answer in time, twice; gives the server's way to answer. From then on it answers [then] at once. */
    private suspend fun Setup.pressWithoutAnAnswer(then: (String) -> Result<Unit> = { Result.success(Unit) }, press: suspend () -> Unit): (Throwable?) -> Unit {
        sink.answerAtOnce = null
        press()
        val answer = sink.finish!!
        // Pressed again meanwhile: still not known, and nothing goes a second time.
        press()
        assertEquals(engine.missed.toString(), 1, sink.batches.size)
        assertTrue("nothing follows before the answer", sink.sets.isEmpty() && emails.sent.isEmpty() && notices.rows.isEmpty() && heard.all.isEmpty())
        sink.onUpdate = { sink.answerAtOnce = then(it) }
        return answer
    }

    private suspend fun Setup.addWithVat(rate: Double = 150.0) {
        val result = adder.invite(session(), context(privatePay = true), invite(dayRate = rate, vat = "GB1"), nameConfirmed = false)
        assertEquals(engine.missed.toString(), AddUserResult.Failed(UserAdder.NOT_CONFIRMED_MESSAGE), result)
    }

    /** Fails without the cure: the person was there with no pay record, no tax numbers, no email, and no admin knew. */
    @Test
    fun anInvitationAnsweredLateGetsItsPayItsTaxNumbersItsEmailAndTheNotice() = runTest {
        // A refusal can be of the second send, when the answer to the first was lost: the server has it.
        for (error in listOf(null, Refusal("permission-denied"))) {
            val s = setup(first = lateRules())
            val answer = s.pressWithoutAnAnswer { s.addWithVat() }
            if (error != null) s.sink.onServer["invitations/id2"] = json("""{"email":"nia@x.test"}""")
            answer(error)
            assertEquals(listOf("organizations/org1/payProfiles/id1"), s.sink.batches.drop(1).flatten().map { it.path })
            assertEquals(listOf("users/id1/sensitive/private"), s.sink.sets.map { it.first })
            assertEquals(listOf(Triple("org1", "nia@x.test", "id2")), s.emails.sent)
            assertEquals(listOf(json("""{"userId":"a2"}""")), s.notices.rows)
            assertEquals(listOf<Pair<String, Any>>("Nia New" to AddUserResult.Created(null)), s.heard.all)
        }
    }

    /** A rate put right at the second press is not saved: that is said. */
    @Test
    fun aRateChangedBeforeTheLateAnswerIsToldAsNotSaved() = runTest {
        val rateRule = json("""{"function":"payRateRequiredError","args":[{"employmentType":"self_employed","payBasis":"day","dayRate":120.0}],"answer":null}""")
        // The rate at each press: changed; changed and put back.
        for ((presses, note) in listOf(listOf(150.0, 120.0) to UserAdder.SAVED_AS_FIRST_TYPED_NOTE, listOf(150.0, 120.0, 150.0) to null)) {
            val s = setup(first = lateRules() + rateRule)
            val rates = presses.iterator()
            val answer = s.pressWithoutAnAnswer { s.addWithVat(rates.next()) }
            while (rates.hasNext()) s.addWithVat(rates.next())
            answer(null)
            val pay = s.sink.batches.drop(1).flatten().single() as SinkOp.SetDoc
            assertEquals("the first press's", "organizations/org1/payProfiles/id1", pay.path)
            assertEquals("the first press's", 150.0, (pay.fields["dayRate"] as Number).toDouble(), 0.0)
            assertEquals(listOf<Pair<String, Any>>("Nia New" to AddUserResult.Created(null, note)), s.heard.all)
        }
    }

    /** Refused late, and the server cannot be asked whether it has them all the same: not known, so never told as refused. */
    @Test
    fun aLateAnswerThatCannotBeCheckedIsToldAsNotConfirmed() = runTest {
        val refusal = Refusal("permission-denied", "NOT ALLOWED")
        val s = setup(first = lateRules())
        val answer = s.pressWithoutAnAnswer { s.addWithVat() }
        s.sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        answer(refusal)
        assertEquals(listOf<Pair<String, Any>>("Nia New" to AddUserResult.Failed(UserAdder.NOT_CONFIRMED_MESSAGE)), s.heard.all)
        assertTrue(s.sink.batches.size == 1 && s.sink.sets.isEmpty() && s.emails.sent.isEmpty() && s.notices.rows.isEmpty())

        val ghost = setup(first = upgradeAnswers() + lateRules())
        val given = ghost.pressWithoutAnAnswer { ghost.adder.giveAppAccess(session(), storedGhost, "Nia@X.test ") }
        ghost.sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        given(refusal)
        assertEquals(listOf<Pair<String, Any>>("Gus Ghost" to AppAccessResult.Refused(UserAdder.NOT_CONFIRMED_MESSAGE)), ghost.heard.all)
        assertTrue(ghost.emails.sent.isEmpty())
    }

    @Test
    fun whatFailsAfterALateAnswerIsToldAsAddUserDoes() = runTest {
        val s = setup(first = lateRules())
        s.emails.problem = "500"
        val refused = Result.failure<Unit>(Refusal("permission-denied"))
        s.pressWithoutAnAnswer(then = { if ("/payProfiles/" in it) refused else Result.success(Unit) }) { s.addWithVat() }.invoke(null)
        val told = AddUserResult.Created("500", UserAdder.PAY_NOT_SAVED_NOTE, UnsentInvite("org1", "nia@x.test", "id2", "a1"))
        assertEquals(listOf<Pair<String, Any>>("Nia New" to told), s.heard.all)
    }

    @Test
    fun anInvitationRefusedLateIsToldAndNothingFollows() = runTest {
        val s = setup(first = lateRules())
        s.pressWithoutAnAnswer { s.addWithVat() }.invoke(Refusal("permission-denied", "NOT ALLOWED"))
        assertEquals(listOf<Pair<String, Any>>("Nia New" to AddUserResult.Failed("Couldn't add this person. The server refused it.")), s.heard.all)
        assertTrue(s.sink.batches.size == 1 && s.sink.sets.isEmpty() && s.emails.sent.isEmpty() && s.notices.rows.isEmpty())
        // The answer is known: the next press is a new try.
        assertNotEquals(AddUserResult.Failed(UserAdder.NOT_CONFIRMED_MESSAGE), s.adder.invite(session(), context(privatePay = true), invite(vat = "GB1"), nameConfirmed = false))
    }

    /** The old records are linked then too; whoever signed in on this phone meanwhile writes nothing for the first person. */
    @Test
    fun aLateAnswerLinksTheOldRecordsButNothingIsWrittenUnderAnotherAccount() = runTest {
        for (now in listOf("a1", "b1", null)) {
            val s = formerSetup()
            val answer = s.pressWithoutAnAnswer { assertEquals(AddUserResult.Failed(UserAdder.NOT_CONFIRMED_MESSAGE), s.press(FormerLink.Link(offer))) }
            s.emails.signedIn = now
            answer(null)
            assertEquals("signed in: $now", if (now == "a1") 1 else 0, s.links.size)
            assertEquals("signed in: $now", if (now == "a1") 1 else 0, s.emails.sent.size)
        }
        val s = setup(first = lateRules())
        val answer = s.pressWithoutAnAnswer { s.addWithVat() }
        s.emails.signedIn = "b1"
        answer(null)
        assertTrue(s.sink.batches.size == 1 && s.sink.sets.isEmpty() && s.emails.sent.isEmpty() && s.notices.rows.isEmpty())
    }

    /** "Give app access": the email goes once the server has the invitation, once, whatever email was asked for meanwhile. */
    @Test
    fun appAccessAnsweredLateSendsItsEmailOrIsToldAsRefused() = runTest {
        suspend fun Setup.ask() {
            for (email in listOf("Nia@X.test ", "other@x.test").take(if (sink.batches.isEmpty()) 1 else 2)) {
                assertEquals(engine.missed.toString(), AppAccessResult.Refused(UserAdder.NOT_CONFIRMED_MESSAGE), adder.giveAppAccess(session(), storedGhost, email))
            }
        }
        for (error in listOf(null, Refusal("permission-denied", "NOT ALLOWED"))) {
            val s = setup(first = upgradeAnswers() + lateRules())
            s.pressWithoutAnAnswer { s.ask() }.invoke(error)
            val told = if (error == null) AppAccessResult.Given("nia@x.test", null, UnsentInvite("org1", "nia@x.test", "id1", "a1")) else AppAccessResult.Refused("Couldn't give app access. The server refused it.")
            assertEquals(listOf<Pair<String, Any>>("Gus Ghost" to told), s.heard.all)
            assertEquals(if (error == null) listOf(Triple("org1", "nia@x.test", "id1")) else emptyList(), s.emails.sent)
            assertEquals(1, s.sink.batches.size)
        }
    }

    @Test
    fun aRateTheAdderMayNotSetIsNotSent() = runTest {
        val s = setup()
        val result = s.adder.invite(session(), context(operativePay = false), invite(), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        val placeholder = (s.sink.batches[0][1] as SinkOp.SetDoc).fields
        assertFalse(placeholder.containsKey("dayRate"))
        assertEquals(1, s.sink.batches.size)
    }

    @Test
    fun aRefusedPayWriteIsReportedWithTheSuccessAndTheEmailStillGoes() = runTest {
        val s = setup()
        s.sink.onUpdate = { path -> if ("/payProfiles/" in path) s.sink.answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = s.adder.invite(session(), context(privatePay = true), invite(), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null, UserAdder.PAY_NOT_SAVED_NOTE), result)
        assertEquals(1, s.emails.sent.size)
    }

    /** The website's two sentences, one for each thing that was not saved; the person is there and their email goes out. */
    @Test
    fun refusedPayAndRefusedTaxNumbersAreEachSaidAndTheEmailStillGoes() = runTest {
        val fine = Result.success(Unit)
        val refused = Result.failure<Unit>(Refusal("permission-denied"))
        suspend fun result(answer: (String) -> Result<Unit>?): AddUserResult {
            val s = setup(first = listOf(
                json("""{"function":"sensitiveProfileDocPath","args":["id1"],"answer":"users/id1/sensitive/private"}"""),
                json("""{"function":"sensitiveProfileWriteFields","args":[{"utrNumber":"","vatNumber":"GB1","updatedByUserId":"a1"}],"answer":{"ok":true,"fields":{"vatNumber":"GB1"}}}"""),
            ))
            s.sink.onUpdate = { path -> s.sink.answerAtOnce = answer(path) }
            return s.adder.invite(session(), context(privatePay = true), invite(vat = "GB1"), nameConfirmed = false).also { assertEquals(s.engine.missed.toString(), 1, s.emails.sent.size) }
        }
        assertEquals(AddUserResult.Created(null, UserAdder.TAX_IDS_NOT_SAVED_NOTE), result { if ("/sensitive/" in it) refused else fine })
        assertEquals(
            AddUserResult.Created(null, "${UserAdder.PAY_NOT_SAVED_NOTE} ${UserAdder.TAX_IDS_NOT_SAVED_NOTE}"),
            result { if ("/sensitive/" in it || "/payProfiles/" in it) refused else fine },
        )
        assertEquals(AddUserResult.Created(null), result { fine })
        assertEquals("no answer is not a refusal", AddUserResult.Created(null, UserAdder.PAY_UNCONFIRMED_NOTE), result { if ("/payProfiles/" in it) null else fine })
        assertEquals(AddUserResult.Created(null, UserAdder.TAX_IDS_UNCONFIRMED_NOTE), result { if ("/sensitive/" in it) null else fine })
        assertEquals(
            AddUserResult.Created(null, "${UserAdder.PAY_UNCONFIRMED_NOTE} ${UserAdder.TAX_IDS_NOT_SAVED_NOTE}"),
            result { if ("/payProfiles/" in it) null else if ("/sensitive/" in it) refused else fine },
        )
    }

    @Test
    fun aPointedUserThatCannotBeReadRefusesTheInvite() = runTest {
        val pointer = StoredDocument("nia@x.test", json("""{"userId":"u9"}"""))
        val s = setup(docs = mapOf("organizations/org1/userEmails/nia@x.test" to pointer), unreadable = setOf("users/u9"))
        val result = s.adder.invite(session(), context(), invite(), nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), result is AddUserResult.Refused)
        assertTrue(s.sink.written.isEmpty())
    }

    /**
     * The security rules hide an account that is gone, so the claim left behind stopped every later invitation of that email. The
     * rulebook is asked with nobody there, as the iPhone asks it. A claim that is itself refused still stops.
     */
    @Test
    fun aClaimOnAnAccountThatIsGoneDoesNotStopTheInvite() = runTest {
        val claim = "organizations/org1/userEmails/nia@x.test"
        val pointer = StoredDocument("nia@x.test", json("""{"userId":"id1"}"""))
        val left = json("""{"function":"resolveInviteEmailClaim","args":[{"inviteEmail":"nia@x.test","existingUsers":[],"emailPointer":{"exists":true,"pointedUserId":"id1","pointedUser":null}}],"answer":{"action":"allow","reuseUserId":"id1"}}""")
        val s = setup(docs = mapOf(claim to pointer), refused = setOf("users/id1"), first = listOf(left))
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.adder.invite(session(), context(), invite(), nameConfirmed = false))
        assertEquals(listOf("users/id1", claim), s.sink.batches.single().map { (it as SinkOp.SetDoc).path }.drop(1))
        val hidden = setup(docs = mapOf(claim to pointer), refused = setOf(claim), first = listOf(left))
        assertEquals(AddUserResult.Refused(UserAdder.claimUnreadMessage("nia@x.test")), hidden.adder.invite(session(), context(), invite(), nameConfirmed = false))
        assertTrue(hidden.sink.batches.isEmpty())
    }

    /** An hourly rate goes as `payBasis` hourly with `hourlyRate`, as the website sends it, and never as a day rate. */
    @Test
    fun anHourlyRateIsInvitedAsOne() = runTest {
        val hourly = canned.map { json(it.toString().replace("\"payBasis\":\"day\"", "\"payBasis\":\"hourly\"").replace("\"dayRate\"", "\"hourlyRate\"")) }
        val s = setup(first = hourly)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), s.adder.invite(session(), context(), invite().copy(payBasis = "hourly"), nameConfirmed = false))
        val invitation = (s.sink.batches.single().first() as SinkOp.SetDoc).fields
        assertEquals(listOf("hourly", null), listOf(invitation["payBasis"], invitation["dayRate"]))
        assertEquals(150.0, (invitation["hourlyRate"] as Number).toDouble(), 0.0)
    }

    /**
     * The claim is somebody's whose own document names another company, so nobody here has the email: asked without the
     * claim the rulebook allows it, and the save would have replaced their claim.
     */
    @Test
    fun aClaimThatCannotBeReadRefusesTheInviteAndAppAccess() = runTest {
        val path = "organizations/org1/userEmails/nia@x.test"
        val withoutTheClaim = json("""{"function":"resolveInviteEmailClaim","args":[{"inviteEmail":"nia@x.test","existingUsers":[],"emailPointer":null}],"answer":{"action":"allow"}}""")
        val s = setup(first = listOf(withoutTheClaim), unreadable = setOf(path))
        assertEquals(AddUserResult.Refused(UserAdder.claimUnreadMessage("nia@x.test")), s.adder.invite(session(), context(), invite(), nameConfirmed = false))
        val access = setup(first = listOf(withoutTheClaim) + upgradeAnswers(), unreadable = setOf(path))
        assertEquals(AppAccessResult.Refused(UserAdder.claimUnreadMessage("nia@x.test")), access.adder.giveAppAccess(session(), storedGhost, "Nia@X.test "))
        listOf(s, access).forEach { assertTrue(it.sink.written.isEmpty() && it.sink.batches.isEmpty() && it.emails.sent.isEmpty()) }
    }

    /** P61: where the claim is and whose it is are the rulebook's; without its answer nothing is written. */
    @Test
    fun withoutTheClaimRulesNobodyIsInvited() = runTest {
        val pointer = StoredDocument("nia@x.test", json("""{"userId":"u9"}"""))
        val path = json("""{"function":"userEmailClaimPath","args":["org1","nia@x.test"]}""")
        val owner = json("""{"function":"parseUserEmailClaim","args":[{"userId":"u9"}]}""")
        for (silent in listOf(path, owner)) {
            val s = setup(docs = mapOf("organizations/org1/userEmails/nia@x.test" to pointer), first = listOf(silent))
            assertEquals(AddUserResult.RulesUnavailable, s.adder.invite(session(), context(), invite(), nameConfirmed = false))
            assertTrue(s.sink.batches.isEmpty() && s.sink.written.isEmpty() && s.emails.sent.isEmpty())
            val access = setup(docs = mapOf("organizations/org1/userEmails/nia@x.test" to pointer), first = listOf(silent) + upgradeAnswers())
            assertEquals(AppAccessResult.RulesUnavailable, access.adder.giveAppAccess(session(), storedGhost, "Nia@X.test "))
            assertTrue(access.sink.batches.isEmpty() && access.emails.sent.isEmpty())
        }
        val none = setup(first = listOf(json("""{"function":"userEmailClaimPath","args":["org1","nia@x.test"],"answer":null}""")))
        assertTrue(none.adder.invite(session(), context(), invite(), nameConfirmed = false) is AddUserResult.Refused)
        assertTrue(none.sink.batches.isEmpty() && none.sink.written.isEmpty())
    }

    @Test
    fun aGhostNeedsTheGhostSwitchAndTheOperativesPermission() = runTest {
        val s = setup()
        val off = s.adder.createGhost(session(), context(ghostSwitch = false), ghost, nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), off is AddUserResult.Refused)
        val noOperatives = s.adder.createGhost(session("manager"), context(admin = false, operatives = false), ghost, nameConfirmed = false)
        assertTrue(s.engine.missed.toString(), noOperatives is AddUserResult.Refused)
        assertTrue(s.sink.written.isEmpty() && s.sink.transactionRuns == 0)
    }

    @Test
    fun aGhostWithNoLeaveFigureStoresNone() = runTest {
        val s = setup()
        val result = s.adder.createGhost(session(), context(), ghost.copy(leave = leave.copy(daysPerYear = null)), nameConfirmed = false)
        assertEquals(s.engine.missed.toString(), AddUserResult.Created(null), result)
        assertFalse(s.sink.committed.single().single().second!!.containsKey("annualLeaveDaysPerYear"))
    }

    @Test
    fun theEmailFunctionsAnswersReadAsIOSReadsThem() {
        assertNull(inviteEmailProblem(200, """{"sentCount":1}"""))
        assertEquals("the email service did not confirm delivery", inviteEmailProblem(200, """{"sentCount":0}"""))
        assertEquals("not allowed", inviteEmailProblem(403, """{"error":"not allowed"}"""))
        assertEquals("the email service answered 500", inviteEmailProblem(500, "oops"))
        assertEquals("this email is already being sent", inviteEmailProblem(409, """{"inProgress":true}"""))
        assertEquals(INVITE_EMAIL_UNCONFIRMED, inviteEmailProblem(200, """{"unconfirmed":true}"""))
    }
}
